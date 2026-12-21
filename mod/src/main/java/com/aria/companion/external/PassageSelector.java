package com.aria.companion.external;

import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Unbiased, query-aware passage ranker, relevance gate, and bounded excerpt builder targeting
 * {@link ExternalDocumentEvidence#MAX_EXCERPT_CHARS} (2,400 chars).
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Zero domain/mod/mechanic word bias: ranks passages strictly by query terms, subject
 *       phrase/words, generic page structure (lead paragraph, generic headings), and boilerplate
 *       penalties so magic, farming, exploration, and tech mods are treated equally.</li>
 *   <li>First-paragraph rule: when the query adds no content words beyond the subject/title,
 *       excerpts always start with the article's first substantive paragraph.</li>
 *   <li>Strict whole-word (ASCII) / substring (CJK) relevance gate dropping off-topic pages.</li>
 * </ul>
 */
public final class PassageSelector {

    public static final int DEFAULT_MAX_CHARS = ExternalDocumentEvidence.MAX_EXCERPT_CHARS;
    public static final int MAX_TITLE_CHARS = 160;
    private static final int LONG_PARAGRAPH_SPLIT_THRESHOLD = 520;
    private static final int WINDOW_TARGET_CHARS = 420;
    private static final int MAX_EXCERPT_PASSAGES = 6;
    private static final int MIN_SUBSTANTIVE_ALNUM_CHARS = 15;
    private static final int MIN_SUBSTANTIVE_WORDS = 3;
    private static final int MIN_SUBSTANTIVE_CJK_CHARS = 6;
    private static final int MAX_WIKI_BOILERPLATE_LINE_CHARS = 240;

    private static final Pattern EN_TOKEN_PATTERN =
            Pattern.compile("[a-z0-9]{2,}");
    private static final Pattern CJK_RUN_PATTERN =
            Pattern.compile("[\\u4E00-\\u9FFF]{2,}");
    private static final Pattern SENTENCE_SPLIT_PATTERN =
            Pattern.compile("(?<=[.!?。！？;；])\\s+|(?<=[。！？；])");
    private static final Pattern WIKI_PAGES_COUNT_PATTERN =
            Pattern.compile("^pages\\s*:?\\s*\\d+$");
    private static final Pattern WIKI_REVISIONS_PATTERN =
            Pattern.compile("\\b\\d+\\s+revisions?\\b");
    private static final Pattern WIKI_REVISIONS_ONLY_PATTERN =
            Pattern.compile("^\\d+\\s+revisions?$");

    /**
     * Short language-specific English question/stop words only (zero item/mechanic vocabulary).
     */
    static final Set<String> EN_QUESTION_STOPWORDS = Set.of(
            "the", "and", "for", "with", "that", "this", "these", "those", "from", "into",
            "have", "has", "had", "are", "was", "were", "will", "would", "could", "should",
            "can", "may", "might", "how", "what", "when", "where", "which", "who", "why",
            "does", "did", "not", "but", "you", "your", "our", "their", "they", "them",
            "its", "about", "there", "here", "than", "then", "also", "more", "most", "some",
            "any", "all", "only", "very", "just", "been", "being", "please", "tell", "explain",
            "work", "works", "working", "minecraft", "vanilla", "mod", "mods", "item", "block",
            "game", "guide", "wiki", "docs");

    /**
     * Short language-specific Chinese question/particle stop words only (zero item/mechanic vocabulary).
     */
    static final Set<String> ZH_QUESTION_STOPWORDS = Set.of(
            "怎么", "怎样", "如何", "什么", "为什么", "为何", "可以", "能否", "能不能", "是否",
            "请问", "一下", "这个", "那个", "这是", "那是", "是什么", "有什么", "哪里", "在哪",
            "在哪里", "哪个", "哪些", "以及", "还是", "或者", "需要", "应该", "我的世界", "原版",
            "模组", "攻略", "教程", "怎么用", "如何用", "怎么给", "如何给", "有没有", "怎么玩");

    private static final Set<String> NON_ARTICLE_WIKI_NAMESPACES = Set.of(
            "talk", "special", "file", "image", "category", "template", "help",
            "user", "module", "mediawiki", "minecraft_wiki", "project", "portal",
            "forum", "draft", "gadget", "timedtext", "translations");

    private static final List<String> BOILERPLATE_MARKERS = List.of(
            "cookie policy", "privacy policy", "terms of service", "terms of use",
            "all rights reserved", "copyright ©", "skip to content", "skip to main",
            "jump to navigation", "jump to search", "table of contents", "navigation menu",
            "view history", "edit source", "retrieved from", "powered by mediawiki",
            "permission is hereby granted", "the software is provided \"as is\"",
            "mit license", "apache license", "gnu general public license",
            "sign in", "log in", "create account", "pull requests", "issue tracker",
            "report a bug", "join our discord", "support us on patreon", "ko-fi",
            "last edited on", "this page was last edited", "categories:", "navigation",
            "edited this page", "jump to bottom", "clone this wiki locally",
            "跳转到导航", "跳转到搜索", "目录", "隐私政策", "免责声明", "版权所有");

    private PassageSelector() {}

    public static String selectBestPassage(
            String extractedText,
            String pageTitle,
            String sanitizedQuery,
            ExternalKnowledgeLookupDescriptor descriptor) {
        return selectBestPassage(extractedText, pageTitle, sanitizedQuery, descriptor, DEFAULT_MAX_CHARS);
    }

    public static String selectBestPassage(
            String extractedText,
            String pageTitle,
            String sanitizedQuery,
            ExternalKnowledgeLookupDescriptor descriptor,
            int maxChars) {
        if (extractedText == null || extractedText.isBlank()) {
            return "";
        }
        int budget = Math.max(80, Math.min(maxChars, DEFAULT_MAX_CHARS));

        List<SectionPassage> passages = splitIntoPassages(extractedText);
        if (passages.isEmpty()) {
            return trimToBoundary(extractedText.trim(), budget);
        }

        String cleanTitle = pageTitle == null ? "" : pageTitle.trim().toLowerCase(Locale.ROOT);

        // B3 first-paragraph rule: when query has no content words besides the subject/title,
        // the excerpt MUST start with the article's first substantive paragraph.
        if (isQueryBareSubject(pageTitle, sanitizedQuery, descriptor)) {
            String lead = buildLeadFirstExcerpt(passages, cleanTitle, budget);
            // A guide about a different subject can describe the requested object much further down.
            if (extractedText.length() <= budget || !hasSpecificObject(descriptor)
                    || isDocumentRelevant(pageTitle, lead, sanitizedQuery, descriptor)) {
                return lead;
            }
        }

        QueryProfile query = buildQueryProfile(sanitizedQuery, pageTitle, descriptor);
        Map<String, Double> idf = computeIdf(passages, query.allTerms());

        List<ScoredPassage> scored = new ArrayList<>(passages.size());
        for (int i = 0; i < passages.size(); i++) {
            SectionPassage passage = passages.get(i);
            double score = scorePassage(passage, i, passages.size(), query, idf);
            scored.add(new ScoredPassage(passage, i, score));
        }
        scored.sort((a, b) -> {
            int cmp = Double.compare(b.score, a.score);
            return cmp != 0 ? cmp : Integer.compare(a.index, b.index);
        });

        ScoredPassage best = scored.get(0);
        StringBuilder excerpt = new StringBuilder();
        appendPassageWithHeading(excerpt, best.passage, cleanTitle, true);
        Set<Integer> included = new LinkedHashSet<>();
        included.add(best.index);
        Set<String> includedBodies = new LinkedHashSet<>();
        includedBodies.add(best.passage.body);
        String lastHeading = best.passage.heading;
        int nextContinuationIdx = best.index + 1;

        // Fill remaining budget with immediate same-section continuations first, then the next
        // highest-scoring non-boilerplate passages, without duplicates.
        while (excerpt.length() < budget - 140 && included.size() < MAX_EXCERPT_PASSAGES) {
            int extraIdx = -1;
            while (nextContinuationIdx < passages.size()) {
                SectionPassage next = passages.get(nextContinuationIdx);
                if (!next.heading.equalsIgnoreCase(best.passage.heading)) {
                    nextContinuationIdx = passages.size();
                    break;
                }
                int idx = nextContinuationIdx++;
                if (!included.contains(idx)
                        && !includedBodies.contains(next.body)
                        && next.body.length() >= 35
                        && boilerplatePenalty(next.lowerCombined) == 0.0) {
                    extraIdx = idx;
                    break;
                }
            }
            if (extraIdx < 0) {
                extraIdx = findNextScoredCompanion(scored, included, includedBodies);
            }
            if (extraIdx < 0) {
                break;
            }
            SectionPassage extra = passages.get(extraIdx);
            included.add(extraIdx);
            includedBodies.add(extra.body);
            boolean includeHeading = !extra.heading.isEmpty()
                    && !extra.heading.equalsIgnoreCase(lastHeading);
            StringBuilder extraPiece = new StringBuilder();
            appendPassageWithHeading(extraPiece, extra, cleanTitle, includeHeading);
            if (excerpt.length() + 1 + extraPiece.length() <= budget) {
                excerpt.append('\n').append(extraPiece);
                lastHeading = extra.heading;
            } else {
                int remaining = budget - excerpt.length() - 1;
                if (remaining >= 120) {
                    String trimmedExtra = trimToBoundary(extraPiece.toString(), remaining);
                    if (!trimmedExtra.isBlank()) {
                        excerpt.append('\n').append(trimmedExtra);
                    }
                }
                break;
            }
        }

        return trimToBoundary(excerpt.toString().trim(), budget);
    }

    /**
     * Computes an unbiased relevance score for a candidate text snippet against query/descriptor
     * signals.
     */
    public static double scoreTextRelevance(
            String text,
            String sanitizedQuery,
            ExternalKnowledgeLookupDescriptor descriptor) {
        if (text == null || text.isBlank()) {
            return 0.0;
        }
        QueryProfile query = buildQueryProfile(sanitizedQuery, "", descriptor);
        if (query.allTerms().isEmpty() && query.exactPhrases().isEmpty()) {
            return 0.0;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        Set<String> docTokens = tokenize(lower);

        double score = 0.0;
        for (String phrase : query.exactPhrases()) {
            if (containsPhraseMatch(text, phrase)) {
                score += 6.0;
            }
        }
        int matched = 0;
        for (Map.Entry<String, Double> term : query.termWeights().entrySet()) {
            if (matchesToken(docTokens, lower, term.getKey())) {
                score += term.getValue() * 2.0;
                matched++;
            }
        }
        if (matched >= 2) {
            score += matched * 1.5;
        }
        if (text.length() >= 80) {
            score += 1.0;
        }
        score -= boilerplatePenalty(lower);
        return score;
    }

    /**
     * Extracts normalized query tokens (English words + CJK bi-grams/terms + descriptor registry
     * path segments) for reuse by adapters.
     */
    public static Set<String> extractQueryTokens(
            String sanitizedQuery, ExternalKnowledgeLookupDescriptor descriptor) {
        return buildQueryProfile(sanitizedQuery, "", descriptor).allTerms();
    }

    /**
     * B2/B3 subject derivation:
     * <ul>
     *   <li>With descriptor: {@code displayName} if non-blank; else {@code registryId} path with
     *       {@code _} read as spaces.</li>
     *   <li>Without descriptor: {@code sanitizedQuery} with short language-specific question words
     *       removed (zero item/mechanic word lists).</li>
     * </ul>
     */
    public static String deriveSubject(
            String sanitizedQuery, ExternalKnowledgeLookupDescriptor descriptor) {
        if (hasSpecificObject(descriptor)) {
            if (!descriptor.displayName().isBlank()) {
                return descriptor.displayName().trim();
            }
            String regPath = extractRegistryPathPhrase(descriptor.registryId());
            if (!regPath.isEmpty()) {
                return regPath;
            }
        }
        String fromQuery = stripQuestionWordsFromQuery(sanitizedQuery);
        if (!fromQuery.isEmpty()) {
            return fromQuery;
        }
        return (descriptor != null && !descriptor.displayName().isBlank())
                ? descriptor.displayName().trim()
                : "";
    }

    /**
     * Rejects empty, heading-only, title-repeating, and GitHub Wiki boilerplate-only stub excerpts.
     */
    public static boolean hasSubstantiveBody(String title, String excerpt) {
        if (excerpt == null || excerpt.isBlank()) {
            return false;
        }
        String safeTitle = title == null ? "" : title.trim();
        String baseTitle = stripSiteTitleSuffix(safeTitle);
        String normTitle = normalizeForStubCompare(safeTitle);
        String normBaseTitle = normalizeForStubCompare(baseTitle);
        Set<String> titleTokens = new LinkedHashSet<>();
        if (!normTitle.isEmpty()) {
            for (String tok : normTitle.split(" ")) {
                if (!tok.isEmpty()) {
                    titleTokens.add(tok);
                }
            }
        }
        String lowerBaseTitlePrefix = baseTitle.isEmpty() ? "" : (baseTitle.toLowerCase(Locale.ROOT) + ":");

        int alnumChars = 0;
        int cjkChars = 0;
        int wordCount = 0;
        for (String rawLine : excerpt.split("\n", -1)) {
            String line = rawLine.trim();
            if (line.isEmpty() || parseHeadingLine(line) != null) {
                continue;
            }
            if (!lowerBaseTitlePrefix.isEmpty()
                    && line.toLowerCase(Locale.ROOT).startsWith(lowerBaseTitlePrefix)) {
                line = line.substring(lowerBaseTitlePrefix.length()).trim();
                if (line.isEmpty()) {
                    continue;
                }
            }
            if (isWikiBoilerplateLine(line)) {
                continue;
            }
            String normLine = normalizeForStubCompare(line);
            if (normLine.isEmpty()) {
                continue;
            }
            if (!normTitle.isEmpty() && (normLine.equals(normTitle)
                    || normLine.equals(normBaseTitle)
                    || isTitleWithSiteSuffix(line, normBaseTitle)
                    || (containsCjk(normLine) && normTitle.contains(normLine))
                    || isTokenSubsetOf(normLine, titleTokens))) {
                continue;
            }
            boolean inWord = false;
            boolean wordHasAlnum = false;
            for (int i = 0; i < line.length(); i++) {
                char c = line.charAt(i);
                if (Character.isWhitespace(c)) {
                    if (inWord && wordHasAlnum) {
                        wordCount++;
                    }
                    inWord = false;
                    wordHasAlnum = false;
                } else {
                    inWord = true;
                    if (isCjkChar(c)) {
                        cjkChars++;
                        wordHasAlnum = true;
                    } else if (Character.isLetterOrDigit(c)) {
                        alnumChars++;
                        wordHasAlnum = true;
                    }
                }
            }
            if (inWord && wordHasAlnum) {
                wordCount++;
            }
            if (cjkChars >= MIN_SUBSTANTIVE_CJK_CHARS
                    || (alnumChars >= MIN_SUBSTANTIVE_ALNUM_CHARS && wordCount >= MIN_SUBSTANTIVE_WORDS)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isTitleWithSiteSuffix(String line, String normBaseTitle) {
        if (normBaseTitle.isEmpty()) {
            return false;
        }
        String lineBase = stripSiteTitleSuffix(line);
        if (lineBase.length() == line.length() || line.length() - lineBase.length() > 60) {
            return false;
        }
        if (!normalizeForStubCompare(lineBase).equals(normBaseTitle)) {
            return false;
        }
        // Only strip site-title suffixes so table rows like "Fire | Nether | Magma" stay intact.
        String lower = line.toLowerCase(Locale.ROOT);
        return lower.endsWith("wiki")
                || lower.endsWith("github")
                || lower.endsWith("docs")
                || lower.endsWith("documentation");
    }

    private static boolean isWikiBoilerplateLine(String trimmedLine) {
        if (trimmedLine.length() > MAX_WIKI_BOILERPLATE_LINE_CHARS) {
            return false;
        }
        String lower = trimmedLine.toLowerCase(Locale.ROOT);
        if (lower.contains("edited this page")
                || lower.contains("jump to bottom")
                || lower.contains("clone this wiki locally")
                || lower.endsWith(".wiki.git")) {
            return true;
        }
        if (WIKI_PAGES_COUNT_PATTERN.matcher(lower).matches()) {
            return true;
        }
        return lower.length() <= 80 && WIKI_REVISIONS_PATTERN.matcher(lower).find()
                && (WIKI_REVISIONS_ONLY_PATTERN.matcher(lower).matches() || lower.contains("·"));
    }

    private static String normalizeForStubCompare(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        boolean prevSpace = true;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isCjkChar(c) || Character.isLetterOrDigit(c)) {
                sb.append(Character.toLowerCase(c));
                prevSpace = false;
            } else if (!prevSpace) {
                sb.append(' ');
                prevSpace = true;
            }
        }
        int len = sb.length();
        if (len > 0 && sb.charAt(len - 1) == ' ') {
            sb.setLength(len - 1);
        }
        return sb.toString();
    }

    private static boolean isTokenSubsetOf(String normLine, Set<String> titleTokens) {
        if (titleTokens.isEmpty()) {
            return false;
        }
        int start = 0;
        int len = normLine.length();
        while (start < len) {
            int sp = normLine.indexOf(' ', start);
            int end = sp < 0 ? len : sp;
            if (end > start && !titleTokens.contains(normLine.substring(start, end))) {
                return false;
            }
            start = end + 1;
        }
        return true;
    }

    /**
     * B3 strict relevance gate:
     * <ul>
     *   <li>With descriptor (displayName or registryId present): {@code title} OR {@code excerpt}
     *       contains a localized name, installed English name, registry path or ALL of one name's
     *       content words (whole-word case-insensitive; Chinese by substring; excluding mod-name
     *       words and {@code <= 2}-letter ASCII words).</li>
     *   <li>Without descriptor (or mod-only descriptor with no item subject): {@code title} /
     *       {@code excerpt} contains at least {@code ceil(N / 2)} of the query's content words
     *       AND at least 1 content word (excluding question/stop words, mod-name words, and
     *       {@code <= 2}-letter ASCII words).</li>
     * </ul>
     */
    public static boolean isDocumentRelevant(
            String title,
            String excerpt,
            String sanitizedQuery,
            ExternalKnowledgeLookupDescriptor descriptor) {
        String lowTitle = title == null ? "" : title.trim().toLowerCase(Locale.ROOT);
        String lowBase = stripSiteTitleSuffix(title).toLowerCase(Locale.ROOT);
        boolean landing = isAlwaysLandingTitle(lowTitle) || isAlwaysLandingTitle(lowBase);
        return isDocumentRelevant(title, excerpt, sanitizedQuery, descriptor, landing);
    }

    static boolean isDocumentRelevant(
            String title,
            String excerpt,
            String sanitizedQuery,
            ExternalKnowledgeLookupDescriptor descriptor,
            boolean landingPage) {
        if (!hasSubstantiveBody(title, excerpt)) {
            return false;
        }
        String safeTitle = title == null ? "" : title.trim();
        return matchesSubjectOrQuery(safeTitle, excerpt.trim(), sanitizedQuery, descriptor, landingPage);
    }

    private static boolean matchesSubjectOrQuery(
            String safeTitle,
            String safeExcerpt,
            String sanitizedQuery,
            ExternalKnowledgeLookupDescriptor descriptor,
            boolean landingPage) {
        Set<String> modNameWords = extractModNameWords(descriptor);

        if (hasSpecificObject(descriptor)) {
            for (String name : DocumentAliases.subjects(descriptor)) {
                if (containsPhraseMatch(safeTitle, name) || containsPhraseMatch(safeExcerpt, name)) {
                    return true;
                }
                List<String> words = extractContentWordsForRelevance(name, modNameWords, false);
                if (containsAllContentWords(safeTitle, words) || containsAllContentWords(safeExcerpt, words)) {
                    return true;
                }
            }
            // Repeating a guessed translation in the title and body adds no independent evidence.
            if (containsCjk(descriptor.displayName()) && DocumentAliases.englishName(descriptor).isEmpty()
                    && DocumentAliases.isArticleTitle(sanitizedQuery, descriptor)
                    && containsPhraseMatch(safeExcerpt, sanitizedQuery)) {
                for (String word : extractContentWordsForRelevance(
                        extractRegistryPathPhrase(descriptor.registryId()), modNameWords, false)) {
                    if (containsContentWord(safeTitle, word) || containsContentWord(safeExcerpt, word)) {
                        return true;
                    }
                }
            }
            return false;
        }

        List<String> queryWords = extractContentWordsForRelevance(sanitizedQuery, modNameWords, true);
        if (queryWords.isEmpty()) {
            // Mod-level descriptor with a generic/stopword-only query: require mod name/id match
            if (descriptor != null && !modNameWords.isEmpty()) {
                for (String mw : modNameWords) {
                    if (containsContentWord(safeTitle, mw) || containsContentWord(safeExcerpt, mw)) {
                        return true;
                    }
                }
            }
            return false;
        }

        // Require at least 2 matched words on landing/README pages for multi-word queries.
        int minRequired = (landingPage && queryWords.size() >= 2) ? 2 : 1;
        int required = Math.max(minRequired, (queryWords.size() + 1) / 2);
        String combined = safeTitle.isEmpty() ? safeExcerpt : (safeTitle + "\n" + safeExcerpt);
        int cjkWordCount = 0;
        for (String word : queryWords) {
            if (containsCjk(word)) {
                cjkWordCount++;
            }
        }
        int matched = 0;
        for (String word : queryWords) {
            if (containsContentWord(combined, word)
                    || (cjkWordCount == 1 && matchesLongCjkBigramCoverage(combined, word))) {
                matched++;
            }
        }
        return matched >= required;
    }

    /**
     * Returns {@code true} when the query contains no content words beyond the subject/title
     * itself, triggering the B3 first-paragraph rule.
     */
    static boolean isQueryBareSubject(
            String pageTitle,
            String sanitizedQuery,
            ExternalKnowledgeLookupDescriptor descriptor) {
        Set<String> modNameWords = extractModNameWords(descriptor);
        List<String> queryContentWords = extractContentWordsForRelevance(sanitizedQuery, modNameWords, true);
        if (queryContentWords.isEmpty()) {
            return true;
        }

        // Collect known subject words and article title prefix.
        Set<String> subjectWords = new LinkedHashSet<>(extractSubjectOrQueryContentWords("", descriptor));
        String baseTitle = stripSiteTitleSuffix(pageTitle);
        if (!baseTitle.isEmpty()) {
            subjectWords.addAll(extractContentWordsForRelevance(baseTitle, modNameWords, false));
        }
        if (subjectWords.isEmpty()) {
            return false;
        }

        for (String qw : queryContentWords) {
            if (!matchesAnyWordSet(qw, subjectWords)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Extracts content words for B3/B5/B6 matching: excludes question/stop words (when requested),
     * mod-name words, and {@code <= 2}-letter ASCII words; preserves CJK terms of length {@code >= 2}.
     */
    public static List<String> extractContentWords(
            String text, ExternalKnowledgeLookupDescriptor descriptor, boolean stripQuestionWords) {
        return extractContentWordsForRelevance(text, extractModNameWords(descriptor), stripQuestionWords);
    }

    /**
     * Extracts public subject words (or query when no subject is present) for B5/B6 link and file filtering.
     */
    public static List<String> extractSubjectOrQueryContentWords(
            String sanitizedQuery, ExternalKnowledgeLookupDescriptor descriptor) {
        Set<String> modNameWords = extractModNameWords(descriptor);
        if (hasSpecificObject(descriptor)) {
            Set<String> out = new LinkedHashSet<>();
            for (String name : DocumentAliases.subjects(descriptor)) {
                out.addAll(extractContentWordsForRelevance(name, modNameWords, false));
            }
            if (!out.isEmpty()) {
                return List.copyOf(out);
            }
        }
        return extractContentWordsForRelevance(sanitizedQuery, modNameWords, true);
    }

    /**
     * B5 whole-word matcher for ASCII (never matches {@code "do"} inside {@code "/docs/"}),
     * with clean singular/plural matching for words {@code >= 5} chars, and substring matching for CJK.
     */
    public static boolean containsWholeWordIgnoreCase(String text, String word) {
        if (text == null || text.isEmpty() || word == null || word.isEmpty()) {
            return false;
        }
        String trimmed = word.trim();
        if (trimmed.isEmpty()) {
            return false;
        }
        if (containsCjk(trimmed)) {
            return text.contains(trimmed);
        }
        if (trimmed.length() <= 2) {
            return false;
        }
        String lowerText = text.toLowerCase(Locale.ROOT);
        String lowerWord = trimmed.toLowerCase(Locale.ROOT);
        if (containsExactAsciiWholeWord(lowerText, lowerWord)) {
            return true;
        }
        String singular = singularizeEnglish(lowerWord);
        if (!singular.equals(lowerWord) && singular.length() >= 3
                && containsExactAsciiWholeWord(lowerText, singular)) {
            return true;
        }
        if (!lowerWord.endsWith("s") && lowerWord.length() >= 3
                && containsExactAsciiWholeWord(lowerText, lowerWord + "s")) {
            return true;
        }
        return false;
    }

    private static final Set<String> INDEX_OR_HOME_SEGMENTS = Set.of(
            "index", "index.html", "index.htm", "index.md", "index.php",
            "home", "home.html", "home.htm", "home.md");

    static boolean hasSpecificObject(ExternalKnowledgeLookupDescriptor descriptor) {
        return descriptor != null
                && !"MOD".equalsIgnoreCase(descriptor.objectType())
                && (!descriptor.displayName().isBlank() || !descriptor.registryId().isBlank());
    }

    static boolean titleMatchesSubject(
            String title, String sanitizedQuery, ExternalKnowledgeLookupDescriptor descriptor) {
        String base = stripSiteTitleSuffix(title);
        return !base.isEmpty() && matchesSubjectOrQuery(base, base, sanitizedQuery, descriptor, false);
    }

    /**
     * B3 landing/index page classifier so a landing/index page is never returned alongside a
     * dedicated subject page.
     */
    public static boolean isLandingOrIndexUrl(String rawUrl, String title) {
        return isLandingOrIndexUrl(rawUrl, title, null);
    }

    static boolean isLandingOrIndexUrl(
            String rawUrl, String title, ExternalKnowledgeLookupDescriptor descriptor) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return false;
        }
        boolean conditionalIndexOrHome = false;
        try {
            URI uri = URI.create(rawUrl.trim());
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            String path = uri.getPath() == null ? "" : uri.getPath().toLowerCase(Locale.ROOT);
            while (path.length() > 1 && path.endsWith("/")) {
                path = path.substring(0, path.length() - 1);
            }
            if (path.isEmpty() || "/".equals(path)
                    || "/wiki".equals(path) || "/w".equals(path)
                    || "/docs".equals(path) || "/doc".equals(path)
                    || "/overview".equals(path) || "/docs/overview".equals(path) || "/wiki/overview".equals(path)
                    || "/readme".equals(path) || "/readme.md".equals(path)) {
                return true;
            }
            if (path.endsWith("/main_page") || path.endsWith("/readme.md") || path.endsWith("/readme")) {
                return true;
            }
            if ("github.com".equals(host) || "www.github.com".equals(host)) {
                List<String> segs = splitNonEmptyPath(path);
                if (segs.size() <= 2) {
                    return true;
                }
                if (segs.size() == 3 && "wiki".equals(segs.get(2))) {
                    return true;
                }
                if (segs.size() == 4 && "wiki".equals(segs.get(2)) && "home".equals(segs.get(3))) {
                    return true;
                }
            }
            int lastSlash = path.lastIndexOf('/');
            if (lastSlash >= 0) {
                String parent = path.substring(0, lastSlash);
                String lastSeg = path.substring(lastSlash + 1);
                if (isIndexOrHomeSegment(lastSeg)) {
                    boolean hasQuery = uri.getRawQuery() != null && !uri.getRawQuery().isEmpty();
                    if (!hasQuery && (parent.isEmpty() || "/docs".equals(parent) || "/doc".equals(parent))) {
                        return true;
                    }
                    conditionalIndexOrHome = true;
                }
            }
        } catch (IllegalArgumentException ignored) {
            // Fall through to title check
        }
        String lowTitle = title == null ? "" : title.trim().toLowerCase(Locale.ROOT);
        String lowBaseTitle = stripSiteTitleSuffix(title).toLowerCase(Locale.ROOT);
        if (isAlwaysLandingTitle(lowTitle) || isAlwaysLandingTitle(lowBaseTitle)) {
            return true;
        }
        if (conditionalIndexOrHome || isIndexOrHomeTitle(lowTitle) || isIndexOrHomeTitle(lowBaseTitle)) {
            return !(hasSpecificObject(descriptor) && titleMatchesSubject(title, "", descriptor));
        }
        return false;
    }

    private static boolean isIndexOrHomeSegment(String segment) {
        return INDEX_OR_HOME_SEGMENTS.contains(segment);
    }

    private static boolean isAlwaysLandingTitle(String lowTitle) {
        return lowTitle.equals("main page") || lowTitle.endsWith(" readme");
    }

    private static boolean isIndexOrHomeTitle(String lowTitle) {
        return lowTitle.equals("index") || lowTitle.equals("home");
    }

    /**
     * B5 check rejecting non-article MediaWiki namespaces ({@code Talk:}, {@code Special:},
     * {@code File:}, {@code Image:}, {@code Category:}, {@code Template:}, {@code Help:},
     * {@code User:}, {@code Module:}, {@code MediaWiki:}, {@code Minecraft_Wiki:}, {@code *_talk:}).
     */
    public static boolean isNonArticleMediaWikiPath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            return false;
        }
        String decoded = decodePathSafe(rawPath);
        List<String> segments = splitNonEmptyPath(decoded);
        for (String seg : segments) {
            int colon = seg.indexOf(':');
            if (colon > 0) {
                String prefix = seg.substring(0, colon).trim().toLowerCase(Locale.ROOT).replace(' ', '_');
                if (NON_ARTICLE_WIKI_NAMESPACES.contains(prefix) || prefix.endsWith("_talk")) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * P3 unified {@code docId} generator across all adapters and cache hits ({@code ext-doc-*}).
     */
    public static String buildUnifiedDocId(String canonicalUrl) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((canonicalUrl == null ? "" : canonicalUrl).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(18);
            hex.append("ext-doc-");
            for (int i = 0; i < 4; i++) {
                hex.append(String.format("%02x", digest[i]));
            }
            return hex.toString();
        } catch (Exception ex) {
            return "ext-doc-" + Integer.toHexString(Objects.hashCode(canonicalUrl));
        }
    }

    /**
     * P3 title cap ({@code <= 160} chars).
     */
    public static String capTitle(String rawTitle) {
        if (rawTitle == null || rawTitle.isBlank()) {
            return "";
        }
        String trimmed = rawTitle.trim();
        return trimmed.length() <= MAX_TITLE_CHARS ? trimmed : trimmed.substring(0, MAX_TITLE_CHARS).trim();
    }

    static String extractRegistryPathPhrase(String registryId) {
        if (registryId == null || registryId.isBlank()) {
            return "";
        }
        int colon = registryId.indexOf(':');
        String path = colon >= 0 ? registryId.substring(colon + 1) : registryId;
        return path.replace('_', ' ').replace('/', ' ').replace('-', ' ').replaceAll("\\s+", " ").trim();
    }

    static String stripQuestionWordsFromQuery(String sanitizedQuery) {
        if (sanitizedQuery == null || sanitizedQuery.isBlank()) {
            return "";
        }
        String trimmed = sanitizedQuery.trim();
        if (containsCjk(trimmed)) {
            String cleaned = trimmed.replaceAll("[?？!！。，,、:：;；\"'“”‘’()（）\\[\\]【】]+", " ").trim();
            for (String stop : sortedByLengthDesc(ZH_QUESTION_STOPWORDS)) {
                cleaned = cleaned.replace(stop, " ");
            }
            cleaned = cleaned.replaceAll("[吗呢啊吧呀的了在和与对把给让被]+", " ");
            return cleaned.replaceAll("\\s+", " ").trim();
        }
        String cleaned = trimmed.replaceAll("[?!.,:;\"'()\\[\\]{}]+", " ").replace('_', ' ').trim();
        String[] parts = cleaned.split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            String low = p.toLowerCase(Locale.ROOT);
            if (low.isEmpty() || EN_QUESTION_STOPWORDS.contains(low) || isShortEnglishStopword(low)) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(p);
        }
        return sb.toString().trim();
    }

    static String singularizeEnglish(String lowerWord) {
        if (lowerWord == null || lowerWord.length() < 5) {
            return lowerWord == null ? "" : lowerWord;
        }
        if (lowerWord.endsWith("ies") && lowerWord.length() >= 6) {
            return lowerWord.substring(0, lowerWord.length() - 3) + "y";
        }
        if (lowerWord.endsWith("s")
                && !lowerWord.endsWith("ss")
                && !lowerWord.endsWith("us")
                && !lowerWord.endsWith("is")) {
            return lowerWord.substring(0, lowerWord.length() - 1);
        }
        return lowerWord;
    }

    private static String buildLeadFirstExcerpt(
            List<SectionPassage> passages, String lowerPageTitle, int budget) {
        int startIdx = 0;
        for (int i = 0; i < passages.size(); i++) {
            SectionPassage p = passages.get(i);
            if (boilerplatePenalty(p.lowerCombined) == 0.0 && p.body.length() >= 15) {
                startIdx = i;
                break;
            }
        }
        SectionPassage first = passages.get(startIdx);
        StringBuilder excerpt = new StringBuilder();
        // Lead paragraph starts directly with its text (omit heading when it is empty or repeats pageTitle)
        boolean includeFirstHeading = !first.heading.isEmpty()
                && !first.heading.equalsIgnoreCase(lowerPageTitle)
                && !stripSiteTitleSuffix(lowerPageTitle).equalsIgnoreCase(first.heading)
                && !first.body.toLowerCase(Locale.ROOT).startsWith(first.heading.toLowerCase(Locale.ROOT));
        appendPassageWithHeading(excerpt, first, lowerPageTitle, includeFirstHeading);

        // Fill remaining budget cleanly with following non-boilerplate paragraphs in document order
        for (int i = startIdx + 1; i < passages.size() && excerpt.length() < budget - 100; i++) {
            SectionPassage next = passages.get(i);
            if (boilerplatePenalty(next.lowerCombined) > 0.0 || next.body.length() < 20) {
                continue;
            }
            String lowH = next.heading.toLowerCase(Locale.ROOT);
            if (isNonOperationalHeading(lowH)) {
                continue;
            }
            boolean includeHeading = !next.heading.isEmpty()
                    && !next.heading.equalsIgnoreCase(passages.get(i - 1).heading);
            StringBuilder piece = new StringBuilder();
            appendPassageWithHeading(piece, next, lowerPageTitle, includeHeading);
            if (excerpt.length() + 1 + piece.length() <= budget) {
                excerpt.append('\n').append(piece);
            } else {
                int remaining = budget - excerpt.length() - 1;
                if (remaining >= 100) {
                    String trimmed = trimToBoundary(piece.toString(), remaining);
                    if (!trimmed.isBlank()) {
                        excerpt.append('\n').append(trimmed);
                    }
                }
                break;
            }
        }
        return trimToBoundary(excerpt.toString().trim(), budget);
    }

    private static boolean containsPhraseMatch(String text, String phrase) {
        if (text == null || text.isBlank() || phrase == null || phrase.isBlank()) {
            return false;
        }
        String cleanPhrase = phrase.trim();
        if (containsCjk(cleanPhrase)) {
            return text.contains(cleanPhrase);
        }
        // Normalize spaces/underscores/hyphens when checking multi-word English phrase boundaries
        String normText = normalizeAsciiSeparators(text);
        String normPhrase = normalizeAsciiSeparators(cleanPhrase);
        if (normPhrase.length() <= 2) {
            return false;
        }
        return containsExactAsciiWholeWord(normText, normPhrase);
    }

    private static String normalizeAsciiSeparators(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        boolean prevSpace = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '_' || c == '-' || Character.isWhitespace(c)) {
                if (!prevSpace) {
                    sb.append(' ');
                    prevSpace = true;
                }
            } else {
                sb.append(Character.toLowerCase(c));
                prevSpace = false;
            }
        }
        return sb.toString().trim();
    }

    private static boolean containsAllContentWords(String text, List<String> words) {
        if (words.isEmpty()) {
            return false;
        }
        for (String w : words) {
            if (!containsContentWord(text, w)) {
                return false;
            }
        }
        return true;
    }

    private static boolean containsContentWord(String text, String word) {
        return containsWholeWordIgnoreCase(text, word);
    }

    private static boolean containsExactAsciiWholeWord(String lowerText, String lowerWord) {
        int wordLen = lowerWord.length();
        int textLen = lowerText.length();
        int idx = 0;
        while ((idx = lowerText.indexOf(lowerWord, idx)) >= 0) {
            boolean startOk = idx == 0 || !isAsciiAlnum(lowerText.charAt(idx - 1));
            int end = idx + wordLen;
            boolean endOk = end >= textLen || !isAsciiAlnum(lowerText.charAt(end));
            if (startOk && endOk) {
                return true;
            }
            idx += 1;
        }
        return false;
    }

    private static boolean isAsciiAlnum(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
    }

    private static boolean isShortEnglishStopword(String lower) {
        return lower.length() <= 2 && isPureAscii(lower);
    }

    private static boolean isPureAscii(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) > 127) {
                return false;
            }
        }
        return true;
    }

    private static Set<String> extractModNameWords(ExternalKnowledgeLookupDescriptor descriptor) {
        if (descriptor == null) {
            return Set.of();
        }
        Set<String> words = new LinkedHashSet<>();
        addRawWords(descriptor.modId(), words);
        addRawWords(descriptor.modName(), words);
        if ("MOD".equalsIgnoreCase(descriptor.objectType())) {
            addRawWords(descriptor.displayName(), words);
        }
        words.remove("minecraft");
        return words;
    }

    private static void addRawWords(String text, Set<String> out) {
        if (text == null || text.isBlank()) {
            return;
        }
        String low = text.trim().toLowerCase(Locale.ROOT);
        Matcher en = EN_TOKEN_PATTERN.matcher(low);
        while (en.find()) {
            String w = en.group();
            if (w.length() >= 3) {
                out.add(w);
            }
        }
        Matcher cjk = CJK_RUN_PATTERN.matcher(low);
        while (cjk.find()) {
            out.add(cjk.group());
        }
    }

    private static List<String> extractContentWordsForRelevance(
            String rawText, Set<String> modNameWords, boolean stripQuestionWords) {
        if (rawText == null || rawText.isBlank()) {
            return List.of();
        }
        String cleaned = rawText.trim();
        Set<String> out = new LinkedHashSet<>();

        // 1. ASCII words >= 3 chars
        String lower = cleaned.toLowerCase(Locale.ROOT);
        Matcher en = EN_TOKEN_PATTERN.matcher(lower);
        while (en.find()) {
            String w = en.group();
            if (w.length() <= 2) {
                continue;
            }
            if (stripQuestionWords && EN_QUESTION_STOPWORDS.contains(w)) {
                continue;
            }
            if (modNameWords.contains(w)) {
                continue;
            }
            out.add(w);
        }

        // 2. CJK segments >= 2 chars (split around question/stop words if requested)
        if (containsCjk(cleaned)) {
            String cjkWorking = cleaned;
            if (stripQuestionWords) {
                for (String stop : sortedByLengthDesc(ZH_QUESTION_STOPWORDS)) {
                    cjkWorking = cjkWorking.replace(stop, " ");
                }
                cjkWorking = cjkWorking.replaceAll("[吗呢啊吧呀的了在和与对把给让被]+", " ");
            }
            Matcher cjk = CJK_RUN_PATTERN.matcher(cjkWorking);
            while (cjk.find()) {
                String run = cjk.group();
                if (stripQuestionWords && ZH_QUESTION_STOPWORDS.contains(run)) {
                    continue;
                }
                if (modNameWords.contains(run)) {
                    continue;
                }
                out.add(run);
            }
        }

        // If excluding mod-name words left nothing on an item literally named after its mod, keep raw subject words
        if (out.isEmpty() && !stripQuestionWords && !modNameWords.isEmpty()) {
            return extractContentWordsForRelevance(rawText, Set.of(), false);
        }
        return List.copyOf(out);
    }

    private static boolean matchesLongCjkBigramCoverage(String combined, String cjkWord) {
        if (combined == null || combined.isEmpty()
                || cjkWord == null || cjkWord.length() < 5 || !containsCjk(cjkWord)) {
            return false;
        }
        Set<String> bigrams = new LinkedHashSet<>();
        for (int i = 0; i + 2 <= cjkWord.length(); i++) {
            char c0 = cjkWord.charAt(i);
            char c1 = cjkWord.charAt(i + 1);
            if (!isCjkChar(c0) || !isCjkChar(c1)) {
                continue;
            }
            String bi = cjkWord.substring(i, i + 2);
            if (!ZH_QUESTION_STOPWORDS.contains(bi)) {
                bigrams.add(bi);
            }
        }
        if (bigrams.size() < 2) {
            return false;
        }
        int matchedBigrams = 0;
        for (String bi : bigrams) {
            if (combined.contains(bi)) {
                matchedBigrams++;
            }
        }
        return matchedBigrams >= 2 && matchedBigrams * 2 >= bigrams.size();
    }

    private static boolean matchesAnyWordSet(String queryWord, Set<String> targetWords) {
        if (targetWords.contains(queryWord)) {
            return true;
        }
        if (containsCjk(queryWord)) {
            for (String tw : targetWords) {
                if (tw.contains(queryWord)) {
                    return true;
                }
            }
            boolean containsShorterTarget = false;
            for (String tw : targetWords) {
                if (containsCjk(tw) && queryWord.length() > tw.length() && queryWord.contains(tw)) {
                    containsShorterTarget = true;
                    break;
                }
            }
            if (containsShorterTarget) {
                return extractUnmatchedCjkRemainders(queryWord, targetWords).isEmpty();
            }
            return false;
        }
        String singular = singularizeEnglish(queryWord);
        for (String tw : targetWords) {
            if (tw.equals(singular) || singularizeEnglish(tw).equals(singular)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Strips matched shorter CJK subject words from an unspaced compound CJK query word
     * (e.g., {@code "红石比较器合成配方"} with subject {@code "红石比较器"} -> {@code ["合成配方"]}),
     * returning substantive remainders of {@code >= 2} CJK characters after trimming stop words
     * and leading/trailing stop particles.
     */
    private static List<String> extractUnmatchedCjkRemainders(String queryWord, Set<String> targetWords) {
        if (queryWord == null || queryWord.isEmpty() || targetWords == null || targetWords.isEmpty()) {
            return List.of();
        }
        List<String> cjkTargets = new ArrayList<>();
        for (String tw : targetWords) {
            if (tw != null && tw.length() >= 2 && containsCjk(tw) && queryWord.length() > tw.length()) {
                cjkTargets.add(tw);
            }
        }
        if (cjkTargets.isEmpty()) {
            return List.of();
        }
        cjkTargets.sort((a, b) -> Integer.compare(b.length(), a.length()));

        String working = queryWord;
        boolean strippedAny = false;
        for (String tw : cjkTargets) {
            if (working.contains(tw)) {
                working = working.replace(tw, " ");
                strippedAny = true;
            }
        }
        if (!strippedAny) {
            return List.of();
        }

        for (String stop : sortedByLengthDesc(ZH_QUESTION_STOPWORDS)) {
            if (working.contains(stop)) {
                working = working.replace(stop, " ");
            }
        }

        List<String> remainders = new ArrayList<>();
        int len = working.length();
        int i = 0;
        while (i < len) {
            while (i < len && !isCjkChar(working.charAt(i))) {
                i++;
            }
            int runStart = i;
            while (i < len && isCjkChar(working.charAt(i))) {
                i++;
            }
            int runEnd = i;
            while (runStart < runEnd && isZhStopChar(working.charAt(runStart))) {
                runStart++;
            }
            while (runEnd > runStart && isZhStopChar(working.charAt(runEnd - 1))) {
                runEnd--;
            }
            if (runEnd - runStart >= 2) {
                String rem = working.substring(runStart, runEnd);
                if (!ZH_QUESTION_STOPWORDS.contains(rem)) {
                    remainders.add(rem);
                }
            }
        }
        return remainders;
    }

    private static void addCjkFocusBigrams(String cjkTerm, Set<String> out) {
        if (cjkTerm == null || cjkTerm.length() < 3) {
            return;
        }
        for (int i = 0; i + 2 <= cjkTerm.length(); i++) {
            char c0 = cjkTerm.charAt(i);
            char c1 = cjkTerm.charAt(i + 1);
            if (!isCjkChar(c0) || !isCjkChar(c1)) {
                continue;
            }
            String bi = cjkTerm.substring(i, i + 2);
            if (!ZH_QUESTION_STOPWORDS.contains(bi)) {
                out.add(bi);
            }
        }
    }

    private static boolean isStrictCjkSubstringOfAny(String token, Set<String> subjectWords) {
        if (token == null || token.isEmpty() || !containsCjk(token)) {
            return false;
        }
        for (String sw : subjectWords) {
            if (sw != null && sw.length() > token.length() && containsCjk(sw) && sw.contains(token)) {
                return true;
            }
        }
        return false;
    }

    private static String stripSiteTitleSuffix(String title) {
        if (title == null || title.isBlank()) {
            return "";
        }
        String t = title.trim();
        int bestIdx = -1;
        for (String sep : List.of(" - ", " – ", " — ", " | ", " · ")) {
            int idx = t.indexOf(sep);
            if (idx > 0 && (bestIdx < 0 || idx < bestIdx)) {
                bestIdx = idx;
            }
        }
        return bestIdx > 0 ? t.substring(0, bestIdx).trim() : t;
    }

    private static List<String> sortedByLengthDesc(Set<String> words) {
        List<String> list = new ArrayList<>(words);
        list.sort((a, b) -> Integer.compare(b.length(), a.length()));
        return list;
    }

    private record SectionPassage(String heading, String body, String lowerCombined, Set<String> tokens) {}

    private record ScoredPassage(SectionPassage passage, int index, double score) {}

    private record QueryProfile(
            Map<String, Double> termWeights,
            Set<String> exactPhrases,
            Set<String> itemTerms,
            Set<String> focusTerms) {

        Set<String> allTerms() {
            return termWeights.keySet();
        }
    }

    private static List<SectionPassage> splitIntoPassages(String extractedText) {
        List<SectionPassage> out = new ArrayList<>();
        String currentHeading = "";
        StringBuilder currentParagraph = new StringBuilder();

        String[] lines = extractedText.split("\n", -1);
        boolean prevStructured = false;
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                flushParagraph(out, currentHeading, currentParagraph);
                prevStructured = false;
                continue;
            }
            String heading = parseHeadingLine(line);
            if (heading != null) {
                flushParagraph(out, currentHeading, currentParagraph);
                currentHeading = heading;
                prevStructured = false;
                continue;
            }
            boolean structured = isStructuredLine(line);
            if (currentParagraph.length() > 0) {
                currentParagraph.append((structured || prevStructured) ? '\n' : ' ').append(line);
            } else {
                currentParagraph.append(line);
            }
            prevStructured = structured;
        }
        flushParagraph(out, currentHeading, currentParagraph);
        return out;
    }

    private static boolean isStructuredLine(String line) {
        return line.startsWith("- ")
                || line.startsWith("• ")
                || line.startsWith("* ")
                || line.contains(" | ");
    }

    /**
     * Linear-time heading parser replacing regex backtracking:
     * supports Markdown ATX headings ({@code #..###### title [##]}) and MediaWiki headings
     * ({@code ==..====== title ==..======}).
     */
    static String parseHeadingLine(String trimmedLine) {
        if (trimmedLine == null || trimmedLine.isEmpty()) {
            return null;
        }
        int len = trimmedLine.length();
        int start = 0;
        while (start < len && Character.isWhitespace(trimmedLine.charAt(start))) {
            start++;
        }
        int end = len;
        while (end > start && Character.isWhitespace(trimmedLine.charAt(end - 1))) {
            end--;
        }
        if (start >= end) {
            return null;
        }

        char first = trimmedLine.charAt(start);
        if (first == '#') {
            int i = start;
            int hashes = 0;
            while (i < end && trimmedLine.charAt(i) == '#' && hashes < 7) {
                hashes++;
                i++;
            }
            if (hashes < 1 || hashes > 6 || i >= end || !Character.isWhitespace(trimmedLine.charAt(i))) {
                return null;
            }
            while (i < end && Character.isWhitespace(trimmedLine.charAt(i))) {
                i++;
            }
            if (i >= end) {
                return null;
            }
            int contentEnd = end;
            int hashEnd = contentEnd;
            while (hashEnd > i && trimmedLine.charAt(hashEnd - 1) == '#') {
                hashEnd--;
            }
            if (hashEnd < contentEnd && hashEnd > i && Character.isWhitespace(trimmedLine.charAt(hashEnd - 1))) {
                contentEnd = hashEnd;
                while (contentEnd > i && Character.isWhitespace(trimmedLine.charAt(contentEnd - 1))) {
                    contentEnd--;
                }
            }
            return contentEnd > i ? collapseHeadingWhitespace(trimmedLine, i, contentEnd) : null;
        }

        if (first == '=' && trimmedLine.charAt(end - 1) == '=') {
            int left = 0;
            while (start + left < end && trimmedLine.charAt(start + left) == '=' && left < 7) {
                left++;
            }
            if (left < 2 || left > 6) {
                return null;
            }
            int right = 0;
            while (end - right > start + left && trimmedLine.charAt(end - 1 - right) == '=' && right < 7) {
                right++;
            }
            if (right < 2 || right > 6) {
                return null;
            }
            int innerStart = start + left;
            while (innerStart < end - right && Character.isWhitespace(trimmedLine.charAt(innerStart))) {
                innerStart++;
            }
            int innerEnd = end - right;
            while (innerEnd > innerStart && Character.isWhitespace(trimmedLine.charAt(innerEnd - 1))) {
                innerEnd--;
            }
            return innerEnd > innerStart ? collapseHeadingWhitespace(trimmedLine, innerStart, innerEnd) : null;
        }

        return null;
    }

    private static String collapseHeadingWhitespace(String s, int start, int end) {
        boolean needCollapse = false;
        boolean prevSpace = false;
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                if (c != ' ' || prevSpace) {
                    needCollapse = true;
                    break;
                }
                prevSpace = true;
            } else {
                prevSpace = false;
            }
        }
        if (!needCollapse) {
            return s.substring(start, end);
        }
        StringBuilder sb = new StringBuilder(Math.min(end - start, 128));
        prevSpace = false;
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                if (!prevSpace) {
                    sb.append(' ');
                    prevSpace = true;
                }
            } else {
                sb.append(c);
                prevSpace = false;
            }
        }
        return sb.toString();
    }

    private static void flushParagraph(
            List<SectionPassage> out, String heading, StringBuilder paragraphBuf) {
        if (paragraphBuf.length() == 0) {
            return;
        }
        String text = paragraphBuf.toString().trim();
        paragraphBuf.setLength(0);
        if (text.isEmpty()) {
            return;
        }

        if (text.length() <= LONG_PARAGRAPH_SPLIT_THRESHOLD) {
            addPassage(out, heading, text);
            return;
        }

        if (text.indexOf('\n') >= 0) {
            // Split multi-line tables and bullet lists on row boundaries without overlapping rows.
            StringBuilder chunk = new StringBuilder();
            for (String rawRow : text.split("\n")) {
                String row = rawRow.trim();
                if (row.isEmpty()) {
                    continue;
                }
                if (row.length() > LONG_PARAGRAPH_SPLIT_THRESHOLD) {
                    if (chunk.length() > 0) {
                        addPassage(out, heading, chunk.toString());
                        chunk.setLength(0);
                    }
                    splitLongProse(out, heading, row);
                    continue;
                }
                if (chunk.length() > 0 && chunk.length() + 1 + row.length() > LONG_PARAGRAPH_SPLIT_THRESHOLD) {
                    addPassage(out, heading, chunk.toString());
                    chunk.setLength(0);
                }
                if (chunk.length() > 0) {
                    chunk.append('\n');
                }
                chunk.append(row);
            }
            if (chunk.length() > 0) {
                addPassage(out, heading, chunk.toString());
            }
            return;
        }

        splitLongProse(out, heading, text);
    }

    private static void splitLongProse(List<SectionPassage> out, String heading, String text) {
        String[] sentences = SENTENCE_SPLIT_PATTERN.split(text);
        if (sentences.length <= 1) {
            for (int start = 0; start < text.length(); start += WINDOW_TARGET_CHARS) {
                int end = Math.min(text.length(), start + LONG_PARAGRAPH_SPLIT_THRESHOLD);
                addPassage(out, heading, text.substring(start, end).trim());
                if (end >= text.length()) {
                    break;
                }
            }
            return;
        }

        StringBuilder window = new StringBuilder();
        for (int i = 0; i < sentences.length; i++) {
            String sentence = sentences[i].trim();
            if (sentence.isEmpty()) {
                continue;
            }
            if (window.length() > 0 && window.length() + sentence.length() + 1 > WINDOW_TARGET_CHARS) {
                addPassage(out, heading, window.toString().trim());
                window.setLength(0);
                String prev = sentences[i - 1].trim();
                if (!prev.isEmpty() && prev.length() <= 140) {
                    window.append(prev).append(' ');
                }
            }
            if (window.length() > 0) {
                window.append(' ');
            }
            window.append(sentence);
        }
        if (window.length() > 0) {
            addPassage(out, heading, window.toString().trim());
        }
    }

    private static void addPassage(List<SectionPassage> out, String heading, String body) {
        if (body == null || body.isBlank()) {
            return;
        }
        String combined = (heading == null || heading.isEmpty())
                ? body.toLowerCase(Locale.ROOT)
                : (heading + "\n" + body).toLowerCase(Locale.ROOT);
        out.add(new SectionPassage(heading == null ? "" : heading, body, combined, tokenize(combined)));
    }

    private static QueryProfile buildQueryProfile(
            String sanitizedQuery, String pageTitle, ExternalKnowledgeLookupDescriptor descriptor) {
        Map<String, Double> weights = new LinkedHashMap<>();
        Set<String> exactPhrases = new LinkedHashSet<>();
        Set<String> itemTerms = new LinkedHashSet<>();
        Set<String> focusTerms = new LinkedHashSet<>();

        Set<String> titleAndSubjectWords = new LinkedHashSet<>();
        Set<String> modNameWords = extractModNameWords(descriptor);
        String baseTitle = stripSiteTitleSuffix(pageTitle);
        if (!baseTitle.isEmpty()) {
            titleAndSubjectWords.addAll(extractContentWordsForRelevance(baseTitle, modNameWords, false));
        }
        List<String> subjects = DocumentAliases.subjects(descriptor);
        for (String name : subjects) {
            titleAndSubjectWords.addAll(extractContentWordsForRelevance(name, modNameWords, false));
        }

        String query = sanitizedQuery == null ? "" : sanitizedQuery.trim();
        if (!query.isEmpty()) {
            String lowQuery = query.toLowerCase(Locale.ROOT);
            if (lowQuery.length() >= 3 && lowQuery.length() <= 60) {
                exactPhrases.add(lowQuery);
            }
            for (String cw : extractContentWordsForRelevance(query, modNameWords, true)) {
                if (!titleAndSubjectWords.isEmpty() && !matchesAnyWordSet(cw, titleAndSubjectWords)) {
                    List<String> cjkRemainders = containsCjk(cw)
                            ? extractUnmatchedCjkRemainders(cw, titleAndSubjectWords)
                            : List.of();
                    if (!cjkRemainders.isEmpty()) {
                        for (String rem : cjkRemainders) {
                            focusTerms.add(rem);
                            addCjkFocusBigrams(rem, focusTerms);
                        }
                    } else {
                        focusTerms.add(cw);
                        if (containsCjk(cw) && cw.length() >= 3) {
                            addCjkFocusBigrams(cw, focusTerms);
                        }
                    }
                }
            }
            boolean hasFocusNow = !focusTerms.isEmpty();
            for (String token : tokenize(lowQuery)) {
                if (hasFocusNow && !focusTerms.contains(token)
                        && isStrictCjkSubstringOfAny(token, titleAndSubjectWords)) {
                    continue;
                }
                double w = focusTerms.contains(token) ? 3.0 : 1.5;
                mergeWeight(weights, token, w);
            }
            for (String ft : focusTerms) {
                mergeWeight(weights, ft, 3.0);
            }
        }

        boolean hasFocus = !focusTerms.isEmpty();
        double subjectWeight = hasFocus ? 1.4 : 2.2;

        if (hasFocus) {
            for (String sw : titleAndSubjectWords) {
                if (containsCjk(sw)) {
                    mergeWeight(weights, sw, subjectWeight);
                }
            }
        }

        if (descriptor != null) {
            for (String displayName : subjects) {
                String lowDisplay = displayName.toLowerCase(Locale.ROOT);
                if (lowDisplay.length() >= 2 && !hasFocus) {
                    exactPhrases.add(lowDisplay);
                }
                for (String token : tokenize(lowDisplay)) {
                    if (hasFocus && !focusTerms.contains(token)
                            && isStrictCjkSubstringOfAny(token, titleAndSubjectWords)) {
                        continue;
                    }
                    mergeWeight(weights, token, subjectWeight);
                    itemTerms.add(token);
                }
                if (hasFocus && containsCjk(lowDisplay)) {
                    for (String sw : extractContentWordsForRelevance(lowDisplay, modNameWords, false)) {
                        if (containsCjk(sw)) {
                            mergeWeight(weights, sw, subjectWeight);
                            itemTerms.add(sw);
                        }
                    }
                }
            }

            String modName = descriptor.modName();
            if (!modName.isBlank() && !"minecraft".equalsIgnoreCase(modName)) {
                for (String token : tokenize(modName.toLowerCase(Locale.ROOT))) {
                    mergeWeight(weights, token, 0.5);
                }
            }

            String hint = descriptor.lookupHint();
            if (!hint.isBlank() && !hint.startsWith("lookup_") && !hint.startsWith("search_")
                    && !hint.startsWith("retrieve_")) {
                for (String token : tokenize(hint.toLowerCase(Locale.ROOT))) {
                    mergeWeight(weights, token, 0.9);
                }
            }
        }

        return new QueryProfile(weights, exactPhrases, itemTerms, focusTerms);
    }

    private static void mergeWeight(Map<String, Double> map, String token, double weight) {
        if (token == null || token.isBlank()) {
            return;
        }
        Double prev = map.get(token);
        if (prev == null || weight > prev) {
            map.put(token, weight);
        }
    }

    private static Map<String, Double> computeIdf(List<SectionPassage> passages, Set<String> terms) {
        Map<String, Double> idf = new HashMap<>();
        int total = passages.size();
        for (String term : terms) {
            int df = 0;
            for (SectionPassage p : passages) {
                if (matchesToken(p.tokens, p.lowerCombined, term)) {
                    df++;
                }
            }
            double value = Math.log((total + 1.0) / (df + 1.0)) + 1.0;
            idf.put(term, value);
        }
        return idf;
    }

    private static double scorePassage(
            SectionPassage passage,
            int index,
            int totalPassages,
            QueryProfile query,
            Map<String, Double> idf) {
        double score = 0.0;
        String lowerBody = passage.body.toLowerCase(Locale.ROOT);
        String lowerHeading = passage.heading.toLowerCase(Locale.ROOT);

        // 1. Exact phrase match bonus
        for (String phrase : query.exactPhrases()) {
            if (!lowerHeading.isEmpty() && lowerHeading.contains(phrase)) {
                score += 8.0;
            }
            if (lowerBody.contains(phrase)) {
                score += 6.5;
            }
        }

        // 2. Distinct query-term coverage with IDF weighting + heading bonus
        int distinctMatches = 0;
        int itemMatches = 0;
        for (Map.Entry<String, Double> entry : query.termWeights().entrySet()) {
            String term = entry.getKey();
            double weight = entry.getValue();
            if (matchesToken(passage.tokens, passage.lowerCombined, term)) {
                double termIdf = idf.getOrDefault(term, 1.0);
                int tf = countOccurrences(passage.lowerCombined, term);
                double tfFactor = 1.0 + Math.log(Math.max(1, tf));
                score += weight * termIdf * tfFactor;
                distinctMatches++;
                if (query.itemTerms().contains(term)) {
                    itemMatches++;
                }
                if (!lowerHeading.isEmpty() && containsWholeWordOrCjk(lowerHeading, term)) {
                    score += weight * 2.5;
                }
            }
        }

        if (distinctMatches >= 2) {
            score += distinctMatches * 2.0;
        }
        if (itemMatches >= 1) {
            score += itemMatches * 1.5;
        }

        // 2b. Query-focus terms (terms differentiating the requested aspect from the article title/subject):
        //     strongly reward matching section headings and body so "<title> usage" picks ## Usage
        //     even if another section repeats "<title>" multiple times or ## Usage spans many paragraphs.
        if (!query.focusTerms().isEmpty()) {
            int focusHeadingHits = 0;
            int focusBodyHits = 0;
            for (String ft : query.focusTerms()) {
                if (!lowerHeading.isEmpty() && containsWholeWordIgnoreCase(lowerHeading, ft)) {
                    focusHeadingHits++;
                }
                if (containsWholeWordIgnoreCase(lowerBody, ft)
                        || matchesToken(passage.tokens, lowerBody, ft)) {
                    focusBodyHits++;
                }
            }
            if (focusHeadingHits > 0) {
                score += 12.0 + (focusHeadingHits - 1) * 4.0;
            }
            if (focusBodyHits > 0) {
                score += 4.5 * focusBodyHits;
            }
        }

        // 3. Strictly generic page-structure heading signals (no mod/domain/mechanic bias)
        if (isGenericInformativeHeading(lowerHeading)) {
            score += 1.4;
        }
        if (isNonOperationalHeading(lowerHeading)) {
            score -= 4.5;
        }

        // 4. Length hygiene: prefer substantive paragraphs over tiny fragments
        int len = passage.body.length();
        if (len < 25) {
            score -= 4.0;
        } else if (len < 55) {
            score -= 1.5;
        } else if (len >= 80 && len <= 650) {
            score += 1.0;
        }

        // 5. Boilerplate / navigation / copyright penalty
        score -= boilerplatePenalty(passage.lowerCombined);

        // 6. Lead-paragraph structural preference
        if (index == 0 && passage.heading.isEmpty() && len >= 40) {
            score += 1.2;
        } else if (totalPassages > 1) {
            score += 0.35 * (1.0 - ((double) index / totalPassages));
        }

        return score;
    }

    private static boolean containsWholeWordOrCjk(String lowerText, String lowerTerm) {
        if (containsCjk(lowerTerm)) {
            return lowerText.contains(lowerTerm);
        }
        return containsExactAsciiWholeWord(lowerText, lowerTerm);
    }

    private static boolean isGenericInformativeHeading(String lowerHeading) {
        return lowerHeading.contains("usage")
                || lowerHeading.contains("overview")
                || lowerHeading.contains("obtaining")
                || lowerHeading.contains("mechanics")
                || lowerHeading.contains("behavior")
                || lowerHeading.contains("behaviour")
                || lowerHeading.contains("description")
                || lowerHeading.contains("features")
                || lowerHeading.contains("getting started")
                || lowerHeading.contains("introduction")
                || lowerHeading.contains("how to")
                || lowerHeading.contains("用法")
                || lowerHeading.contains("使用")
                || lowerHeading.contains("概述")
                || lowerHeading.contains("获取")
                || lowerHeading.contains("机制")
                || lowerHeading.contains("简介")
                || lowerHeading.contains("介绍");
    }

    private static boolean isNonOperationalHeading(String lowerHeading) {
        return lowerHeading.contains("history")
                || lowerHeading.contains("changelog")
                || lowerHeading.contains("trivia")
                || lowerHeading.contains("gallery")
                || lowerHeading.contains("references")
                || lowerHeading.contains("external links")
                || lowerHeading.contains("see also")
                || lowerHeading.contains("license")
                || lowerHeading.contains("contributing")
                || lowerHeading.contains("历史")
                || lowerHeading.contains("更新日志")
                || lowerHeading.contains("画廊")
                || lowerHeading.contains("冷知识")
                || lowerHeading.contains("参见")
                || lowerHeading.contains("参考");
    }

    private static double boilerplatePenalty(String lowerText) {
        double penalty = 0.0;
        for (String marker : BOILERPLATE_MARKERS) {
            if (lowerText.contains(marker)) {
                penalty += 6.0;
            }
        }
        int pipes = 0;
        int pipeLines = 0;
        boolean lineHasPipe = false;
        for (int i = 0; i < lowerText.length(); i++) {
            char c = lowerText.charAt(i);
            if (c == '|') {
                pipes++;
                if (!lineHasPipe) {
                    lineHasPipe = true;
                    pipeLines++;
                }
            } else if (c == '\n') {
                lineHasPipe = false;
            }
        }
        // Penalize single-line pipe nav bars, not multi-row tables.
        if (pipes >= 5 && pipeLines <= 1 && lowerText.length() < 200) {
            penalty += 5.0;
        }
        return penalty;
    }

    private static int findNextScoredCompanion(
            List<ScoredPassage> sorted, Set<Integer> included, Set<String> includedBodies) {
        for (int i = 1; i < sorted.size(); i++) {
            ScoredPassage cand = sorted.get(i);
            if (!included.contains(cand.index)
                    && !includedBodies.contains(cand.passage.body)
                    && cand.score > 1.5
                    && cand.passage.body.length() >= 35
                    && boilerplatePenalty(cand.passage.lowerCombined) == 0.0) {
                return cand.index;
            }
        }
        return -1;
    }

    private static void appendPassageWithHeading(
            StringBuilder sb, SectionPassage passage, String lowerPageTitle, boolean includeHeading) {
        if (includeHeading && !passage.heading.isEmpty()) {
            String lowH = passage.heading.toLowerCase(Locale.ROOT);
            if (!lowH.equals(lowerPageTitle)
                    && !stripSiteTitleSuffix(lowerPageTitle).equals(lowH)
                    && !passage.body.toLowerCase(Locale.ROOT).startsWith(lowH)) {
                int nl = passage.body.indexOf('\n');
                String firstLine = nl >= 0 ? passage.body.substring(0, nl) : passage.body;
                sb.append(passage.heading).append(isStructuredLine(firstLine) ? ":\n" : ": ");
            }
        }
        sb.append(passage.body);
    }

    static String trimToBoundary(String text, int maxChars) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String trimmed = text.trim();
        if (trimmed.length() <= maxChars) {
            return trimmed;
        }
        if (maxChars <= 6) {
            return trimmed.substring(0, maxChars);
        }

        int hardLimit = maxChars - 3;
        int minAcceptable = (int) (hardLimit * 0.62);

        int bestSentenceEnd = -1;
        for (int i = Math.min(trimmed.length() - 1, maxChars - 1); i >= minAcceptable; i--) {
            char c = trimmed.charAt(i);
            if (c == '。' || c == '！' || c == '？' || c == '\n') {
                bestSentenceEnd = i + 1;
                break;
            }
            if ((c == '.' || c == '!' || c == '?')
                    && (i + 1 >= trimmed.length() || Character.isWhitespace(trimmed.charAt(i + 1)))) {
                bestSentenceEnd = i + 1;
                break;
            }
        }
        if (bestSentenceEnd > 0 && bestSentenceEnd <= maxChars) {
            return trimmed.substring(0, bestSentenceEnd).trim();
        }

        int bestWordEnd = -1;
        for (int i = hardLimit; i >= minAcceptable; i--) {
            char c = trimmed.charAt(i);
            if (Character.isWhitespace(c) || c == '，' || c == '、' || c == ';' || c == '；' || c == ',') {
                bestWordEnd = i;
                break;
            }
        }
        if (bestWordEnd > 0) {
            return trimmed.substring(0, bestWordEnd).trim() + "...";
        }

        return trimmed.substring(0, hardLimit).trim() + "...";
    }

    static Set<String> tokenize(String lowerText) {
        Set<String> tokens = new LinkedHashSet<>();
        if (lowerText == null || lowerText.isEmpty()) {
            return tokens;
        }

        Matcher en = EN_TOKEN_PATTERN.matcher(lowerText);
        while (en.find()) {
            String word = en.group();
            if (!EN_QUESTION_STOPWORDS.contains(word)) {
                tokens.add(word);
                String stem = lightStem(word);
                if (!stem.equals(word) && stem.length() >= 3 && !EN_QUESTION_STOPWORDS.contains(stem)) {
                    tokens.add(stem);
                }
            }
        }

        Matcher cjk = CJK_RUN_PATTERN.matcher(lowerText);
        while (cjk.find()) {
            String run = cjk.group();
            if (run.length() <= 6 && !ZH_QUESTION_STOPWORDS.contains(run)) {
                tokens.add(run);
            }
            for (int i = 0; i + 2 <= run.length(); i++) {
                String bi = run.substring(i, i + 2);
                if (!ZH_QUESTION_STOPWORDS.contains(bi)) {
                    tokens.add(bi);
                }
            }
            if (run.length() >= 3 && run.length() <= 12) {
                for (int i = 0; i + 3 <= run.length(); i++) {
                    String tri = run.substring(i, i + 3);
                    if (!ZH_QUESTION_STOPWORDS.contains(tri)) {
                        tokens.add(tri);
                    }
                }
            }
        }

        return tokens;
    }

    private static boolean matchesToken(Set<String> docTokens, String lowerText, String term) {
        if (docTokens.contains(term)) {
            return true;
        }
        if (term.length() >= 4 && !containsCjk(term)) {
            String stem = lightStem(term);
            if (docTokens.contains(stem)) {
                return true;
            }
        }
        return containsCjk(term) && lowerText.contains(term);
    }

    private static String lightStem(String word) {
        if (word.length() <= 4) {
            return word;
        }
        if (word.endsWith("ing") && word.length() > 5) {
            return word.substring(0, word.length() - 3);
        }
        if (word.endsWith("ies") && word.length() > 4) {
            return word.substring(0, word.length() - 3) + "y";
        }
        if (word.endsWith("es") && word.length() > 4) {
            return word.substring(0, word.length() - 2);
        }
        if (word.endsWith("ed") && word.length() > 4) {
            return word.substring(0, word.length() - 2);
        }
        if (word.endsWith("s") && !word.endsWith("ss") && word.length() > 3) {
            return word.substring(0, word.length() - 1);
        }
        return word;
    }

    private static int countOccurrences(String haystack, String needle) {
        if (needle.isEmpty()) {
            return 0;
        }
        int count = 0;
        int idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
            if (count >= 8) {
                break;
            }
        }
        return count;
    }

    static boolean containsCjk(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (isCjkChar(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isCjkChar(char c) {
        return c >= '\u4E00' && c <= '\u9FFF';
    }

    private static boolean isZhStopChar(char c) {
        return c == '吗' || c == '呢' || c == '啊' || c == '吧' || c == '呀'
                || c == '的' || c == '了' || c == '在' || c == '和' || c == '与'
                || c == '对' || c == '把' || c == '给' || c == '让' || c == '被';
    }

    private static List<String> splitNonEmptyPath(String path) {
        List<String> out = new ArrayList<>();
        if (path == null || path.isBlank()) {
            return out;
        }
        for (String seg : path.split("/")) {
            if (!seg.isEmpty()) {
                out.add(seg);
            }
        }
        return out;
    }

    private static String decodePathSafe(String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) {
            return "";
        }
        try {
            return URLDecoder.decode(rawPath, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return rawPath;
        }
    }
}
