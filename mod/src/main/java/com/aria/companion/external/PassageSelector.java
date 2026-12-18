package com.aria.companion.external;

import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Query-aware passage ranker and bounded excerpt builder targeting
 * {@link ExternalDocumentEvidence#MAX_EXCERPT_CHARS} (800 chars).
 *
 * <p>Splits extracted documentation into heading-anchored passages, tokenizes both English words
 * and CJK bi-grams/terms, applies IDF weighting, exact phrase/item boosts, generic gameplay
 * mechanic keyword signals, and boilerplate penalties, then trims cleanly at sentence/word
 * boundaries.
 */
public final class PassageSelector {

    public static final int DEFAULT_MAX_CHARS = ExternalDocumentEvidence.MAX_EXCERPT_CHARS;
    private static final int LONG_PARAGRAPH_SPLIT_THRESHOLD = 520;
    private static final int WINDOW_TARGET_CHARS = 420;

    private static final Pattern HEADING_LINE_PATTERN =
            Pattern.compile("^\\s*(?:#{1,6}\\s+(.+?)|={2,6}\\s*(.+?)\\s*={2,6})\\s*$");
    private static final Pattern EN_TOKEN_PATTERN =
            Pattern.compile("[a-z0-9]{2,}");
    private static final Pattern CJK_RUN_PATTERN =
            Pattern.compile("[\\u4E00-\\u9FFF]{2,}");
    private static final Pattern SENTENCE_SPLIT_PATTERN =
            Pattern.compile("(?<=[.!?。！？;；])\\s+|(?<=[。！？；])");

    private static final Set<String> EN_STOPWORDS = Set.of(
            "the", "and", "for", "with", "that", "this", "from", "into", "have", "has", "had",
            "are", "was", "were", "will", "would", "could", "should", "can", "may", "might",
            "how", "what", "when", "where", "which", "who", "why", "does", "did", "not", "but",
            "you", "your", "our", "their", "they", "its", "about", "there", "here", "than",
            "then", "also", "more", "most", "some", "any", "all", "only", "very", "just",
            "minecraft", "mod", "mods", "item", "block", "game", "guide", "wiki", "docs");

    private static final Set<String> ZH_STOPWORDS = Set.of(
            "怎么", "如何", "什么", "为什么", "可以", "能否", "请问", "一下", "这个", "那个",
            "怎样", "以及", "还是", "或者", "需要", "应该", "我的世界", "模组", "攻略", "教程",
            "怎么用", "如何用", "怎么给", "如何给", "有没有", "在哪里", "是什么");

    private static final Set<String> MECHANIC_KEYWORDS = Set.of(
            "usage", "use", "operate", "power", "energy", "fe", "rf", "eu", "ae", "su", "stress",
            "slot", "slots", "input", "output", "side", "sides", "config", "configure", "configuration",
            "eject", "auto", "gui", "interface", "redstone", "signal", "comparator", "mode", "subtract",
            "compare", "craft", "crafting", "recipe", "smelt", "fuel", "burn", "infuse", "infusion",
            "alloy", "chemical", "fluid", "gas", "tank", "pipe", "cable", "wire", "channel", "channels",
            "upgrade", "upgrades", "speed", "multiblock", "structure", "tier", "tiers", "automate",
            "automation", "hopper", "mechanic", "mechanics", "behavior", "behaviour", "effect", "buff",
            "enchant", "enchantment", "villager", "trade", "spawn", "drop", "drops", "loot", "biome",
            "用法", "使用", "供电", "通电", "能量", "电力", "槽位", "输入", "输出", "侧面", "配置",
            "界面", "红石", "信号", "模式", "减法", "比较", "合成", "配方", "熔炼", "燃料", "灌注",
            "合金", "流体", "管道", "线缆", "频道", "升级", "多方块", "结构", "自动化", "机制", "附魔");

    // Generic bilingual Minecraft gameplay concept bridges (strictly non-mod-specific)
    private static final Map<String, List<String>> GENERIC_ZH_TO_EN_CONCEPTS = buildGenericConceptBridge();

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

        QueryProfile query = buildQueryProfile(sanitizedQuery, descriptor);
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
        String cleanTitle = pageTitle == null ? "" : pageTitle.trim().toLowerCase(Locale.ROOT);
        StringBuilder excerpt = new StringBuilder();
        appendPassageWithHeading(excerpt, best.passage, cleanTitle, true);

        // If substantial budget remains, append the immediate continuation in the same section
        // or the next highest-scoring non-boilerplate passage.
        if (excerpt.length() < budget - 140) {
            SectionPassage extra = findBestCompanion(best, passages, scored);
            if (extra != null) {
                boolean includeHeading = !extra.heading.isEmpty()
                        && !extra.heading.equalsIgnoreCase(best.passage.heading);
                StringBuilder candidate = new StringBuilder(excerpt);
                candidate.append('\n');
                appendPassageWithHeading(candidate, extra, cleanTitle, includeHeading);
                if (candidate.length() <= budget) {
                    excerpt = candidate;
                } else {
                    int remaining = budget - excerpt.length() - 1;
                    if (remaining >= 120) {
                        StringBuilder extraPiece = new StringBuilder();
                        appendPassageWithHeading(extraPiece, extra, cleanTitle, includeHeading);
                        String trimmedExtra = trimToBoundary(extraPiece.toString(), remaining);
                        if (!trimmedExtra.isBlank()) {
                            excerpt.append('\n').append(trimmedExtra);
                        }
                    }
                }
            }
        }

        return trimToBoundary(excerpt.toString().trim(), budget);
    }

    /**
     * Computes a relevance score for a candidate passage or link snippet against query/descriptor
     * signals. Useful for comparing whether a followed page is more relevant than a landing page.
     */
    public static double scoreTextRelevance(
            String text,
            String sanitizedQuery,
            ExternalKnowledgeLookupDescriptor descriptor) {
        if (text == null || text.isBlank()) {
            return 0.0;
        }
        QueryProfile query = buildQueryProfile(sanitizedQuery, descriptor);
        if (query.allTerms().isEmpty() && query.exactPhrases().isEmpty()) {
            return 0.0;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        Set<String> docTokens = tokenize(lower);

        double score = 0.0;
        for (String phrase : query.exactPhrases()) {
            if (lower.contains(phrase)) {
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
        int mechanicHits = 0;
        for (String token : docTokens) {
            if (MECHANIC_KEYWORDS.contains(token)) {
                mechanicHits++;
                if (mechanicHits >= 6) {
                    break;
                }
            }
        }
        score += mechanicHits * 0.75;
        score -= boilerplatePenalty(lower);
        return score;
    }

    /**
     * Extracts normalized query tokens (English words + CJK bi-grams/terms + descriptor registry
     * path segments) for reuse by adapters when scoring links or filenames.
     */
    public static Set<String> extractQueryTokens(
            String sanitizedQuery, ExternalKnowledgeLookupDescriptor descriptor) {
        return buildQueryProfile(sanitizedQuery, descriptor).allTerms();
    }

    private record SectionPassage(String heading, String body, String lowerCombined, Set<String> tokens) {}

    private record ScoredPassage(SectionPassage passage, int index, double score) {}

    private record QueryProfile(
            Map<String, Double> termWeights,
            Set<String> exactPhrases,
            Set<String> itemTerms) {

        Set<String> allTerms() {
            return termWeights.keySet();
        }
    }

    private static List<SectionPassage> splitIntoPassages(String extractedText) {
        List<SectionPassage> out = new ArrayList<>();
        String currentHeading = "";
        StringBuilder currentParagraph = new StringBuilder();

        String[] lines = extractedText.split("\n", -1);
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                flushParagraph(out, currentHeading, currentParagraph);
                continue;
            }
            Matcher hm = HEADING_LINE_PATTERN.matcher(line);
            if (hm.matches()) {
                flushParagraph(out, currentHeading, currentParagraph);
                String h = hm.group(1) != null ? hm.group(1) : hm.group(2);
                currentHeading = h == null ? "" : h.trim();
                continue;
            }
            if (currentParagraph.length() > 0) {
                // Keep bullet lines clearly separated while merging wrapped prose lines
                if (line.startsWith("- ") || line.startsWith("• ")) {
                    currentParagraph.append('\n').append(line);
                } else {
                    currentParagraph.append(' ').append(line);
                }
            } else {
                currentParagraph.append(line);
            }
        }
        flushParagraph(out, currentHeading, currentParagraph);
        return out;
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

        // Split long multi-sentence paragraphs into bounded overlapping sentence windows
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
                // Overlap previous short sentence for context continuity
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
            String sanitizedQuery, ExternalKnowledgeLookupDescriptor descriptor) {
        Map<String, Double> weights = new LinkedHashMap<>();
        Set<String> exactPhrases = new LinkedHashSet<>();
        Set<String> itemTerms = new LinkedHashSet<>();

        String query = sanitizedQuery == null ? "" : sanitizedQuery.trim();
        if (!query.isEmpty()) {
            String lowQuery = query.toLowerCase(Locale.ROOT);
            if (lowQuery.length() >= 3 && lowQuery.length() <= 60) {
                exactPhrases.add(lowQuery);
            }
            for (String token : tokenize(lowQuery)) {
                mergeWeight(weights, token, 1.5);
            }
            addBilingualConceptBridges(lowQuery, weights);
        }

        if (descriptor != null) {
            String displayName = descriptor.displayName();
            if (!displayName.isBlank()) {
                String lowDisplay = displayName.toLowerCase(Locale.ROOT);
                if (lowDisplay.length() >= 2) {
                    exactPhrases.add(lowDisplay);
                }
                for (String token : tokenize(lowDisplay)) {
                    mergeWeight(weights, token, 2.2);
                    itemTerms.add(token);
                }
                addBilingualConceptBridges(lowDisplay, weights);
            }

            String registryId = descriptor.registryId();
            if (!registryId.isBlank()) {
                int colon = registryId.indexOf(':');
                String path = colon >= 0 ? registryId.substring(colon + 1) : registryId;
                String pathPhrase = path.replace('_', ' ').replace('/', ' ').replace('-', ' ').trim();
                if (pathPhrase.length() >= 3) {
                    exactPhrases.add(pathPhrase);
                }
                for (String token : tokenize(pathPhrase)) {
                    mergeWeight(weights, token, 2.2);
                    itemTerms.add(token);
                }
            }

            String modName = descriptor.modName();
            if (!modName.isBlank() && !"minecraft".equalsIgnoreCase(modName)) {
                for (String token : tokenize(modName.toLowerCase(Locale.ROOT))) {
                    mergeWeight(weights, token, 0.8);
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

        return new QueryProfile(weights, exactPhrases, itemTerms);
    }

    private static void addBilingualConceptBridges(String lowerText, Map<String, Double> weights) {
        if (!containsCjk(lowerText)) {
            return;
        }
        for (Map.Entry<String, List<String>> entry : GENERIC_ZH_TO_EN_CONCEPTS.entrySet()) {
            if (lowerText.contains(entry.getKey())) {
                for (String enTerm : entry.getValue()) {
                    mergeWeight(weights, enTerm, 1.15);
                }
            }
        }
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
            if (lowerHeading.contains(phrase)) {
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
                if (!lowerHeading.isEmpty() && lowerHeading.contains(term)) {
                    score += weight * 1.4;
                }
            }
        }

        // Reward matching multiple distinct query terms & item terms
        if (distinctMatches >= 2) {
            score += distinctMatches * 2.0;
        }
        if (itemMatches >= 1) {
            score += itemMatches * 1.5;
        }

        // 3. Gameplay mechanic keyword density bonus (capped so boilerplate cannot dominate)
        int mechanicHits = 0;
        for (String token : passage.tokens) {
            if (MECHANIC_KEYWORDS.contains(token)) {
                mechanicHits++;
                if (mechanicHits >= 6) {
                    break;
                }
            }
        }
        score += mechanicHits * 0.65;

        // 4. Informative section heading bonus
        if (lowerHeading.contains("usage") || lowerHeading.contains("mechanic")
                || lowerHeading.contains("power") || lowerHeading.contains("config")
                || lowerHeading.contains("gui") || lowerHeading.contains("how to")
                || lowerHeading.contains("overview") || lowerHeading.contains("用法")
                || lowerHeading.contains("机制") || lowerHeading.contains("使用")) {
            score += 1.6;
        }
        if (lowerHeading.contains("history") || lowerHeading.contains("changelog")
                || lowerHeading.contains("trivia") || lowerHeading.contains("gallery")
                || lowerHeading.contains("references") || lowerHeading.contains("external links")
                || lowerHeading.contains("see also") || lowerHeading.contains("license")
                || lowerHeading.contains("历史") || lowerHeading.contains("画廊")
                || lowerHeading.contains("冷知识") || lowerHeading.contains("参见")) {
            score -= 4.5;
        }

        // 5. Length hygiene: prefer substantive passages over tiny fragments
        int len = passage.body.length();
        if (len < 25) {
            score -= 4.0;
        } else if (len < 55) {
            score -= 1.5;
        } else if (len >= 80 && len <= 650) {
            score += 1.0;
        }

        // 6. Boilerplate / navigation / copyright penalty
        score -= boilerplatePenalty(passage.lowerCombined);

        // 7. Gentle lead tie-breaker for early substantive sections
        if (totalPassages > 1) {
            score += 0.35 * (1.0 - ((double) index / totalPassages));
        }

        return score;
    }

    private static double boilerplatePenalty(String lowerText) {
        double penalty = 0.0;
        for (String marker : BOILERPLATE_MARKERS) {
            if (lowerText.contains(marker)) {
                penalty += 6.0;
            }
        }
        // Penalize link-farm / menu-like lines full of pipe separators
        int pipes = 0;
        for (int i = 0; i < lowerText.length(); i++) {
            if (lowerText.charAt(i) == '|') {
                pipes++;
            }
        }
        if (pipes >= 5 && lowerText.length() < 200) {
            penalty += 5.0;
        }
        return penalty;
    }

    private static SectionPassage findBestCompanion(
            ScoredPassage best, List<SectionPassage> allPassages, List<ScoredPassage> sorted) {
        // First prefer immediate next paragraph in the same section if it is clean and non-trivial
        int nextIdx = best.index + 1;
        if (nextIdx < allPassages.size()) {
            SectionPassage next = allPassages.get(nextIdx);
            if (next.heading.equalsIgnoreCase(best.passage.heading)
                    && next.body.length() >= 35
                    && boilerplatePenalty(next.lowerCombined) == 0.0) {
                return next;
            }
        }
        // Otherwise pick the 2nd highest scoring passage if positively scored and non-boilerplate
        for (int i = 1; i < sorted.size(); i++) {
            ScoredPassage cand = sorted.get(i);
            if (cand.score > 1.5
                    && cand.passage.body.length() >= 35
                    && boilerplatePenalty(cand.passage.lowerCombined) == 0.0) {
                return cand.passage;
            }
        }
        return null;
    }

    private static void appendPassageWithHeading(
            StringBuilder sb, SectionPassage passage, String lowerPageTitle, boolean includeHeading) {
        if (includeHeading && !passage.heading.isEmpty()) {
            String lowH = passage.heading.toLowerCase(Locale.ROOT);
            if (!lowH.equals(lowerPageTitle) && !passage.body.toLowerCase(Locale.ROOT).startsWith(lowH)) {
                sb.append(passage.heading).append(": ");
            }
        }
        sb.append(passage.body);
    }

    /**
     * Trims text cleanly to {@code <= maxChars} at sentence or word boundaries.
     */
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

        int hardLimit = maxChars - 3; // reserve room for "..."
        int minAcceptable = (int) (hardLimit * 0.62);

        // 1. Try sentence boundary within [minAcceptable, maxChars]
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

        // 2. Try whitespace / punctuation word boundary within [minAcceptable, hardLimit]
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

        // 3. CJK or unbroken token fallback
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
            if (!EN_STOPWORDS.contains(word)) {
                tokens.add(word);
                String stem = lightStem(word);
                if (!stem.equals(word) && stem.length() >= 3 && !EN_STOPWORDS.contains(stem)) {
                    tokens.add(stem);
                }
            }
        }

        Matcher cjk = CJK_RUN_PATTERN.matcher(lowerText);
        while (cjk.find()) {
            String run = cjk.group();
            if (run.length() <= 6 && !ZH_STOPWORDS.contains(run)) {
                tokens.add(run);
            }
            // Add overlapping CJK bi-grams and tri-grams
            for (int i = 0; i + 2 <= run.length(); i++) {
                String bi = run.substring(i, i + 2);
                if (!ZH_STOPWORDS.contains(bi)) {
                    tokens.add(bi);
                }
            }
            if (run.length() >= 3 && run.length() <= 12) {
                for (int i = 0; i + 3 <= run.length(); i++) {
                    String tri = run.substring(i, i + 3);
                    if (!ZH_STOPWORDS.contains(tri)) {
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
            char c = text.charAt(i);
            if (c >= '\u4E00' && c <= '\u9FFF') {
                return true;
            }
        }
        return false;
    }

    private static Map<String, List<String>> buildGenericConceptBridge() {
        Map<String, List<String>> map = new LinkedHashMap<>();
        map.put("通电", List.of("power", "energy", "fe", "rf", "cable"));
        map.put("供电", List.of("power", "energy", "fe", "rf", "generator"));
        map.put("电力", List.of("power", "energy", "fe", "rf"));
        map.put("能量", List.of("energy", "power", "fe", "rf"));
        map.put("发电", List.of("generator", "power", "energy", "fuel"));
        map.put("侧面", List.of("side", "config", "configure", "eject", "input", "output"));
        map.put("配置", List.of("config", "configure", "side", "gui", "slot"));
        map.put("槽位", List.of("slot", "gui", "input", "output", "extra"));
        map.put("输入", List.of("input", "slot", "side", "pipe"));
        map.put("输出", List.of("output", "eject", "side", "slot"));
        map.put("自动", List.of("auto", "automate", "automation", "eject", "hopper", "pipe"));
        map.put("红石", List.of("redstone", "signal", "comparator", "mode"));
        map.put("减法", List.of("subtract", "subtractor", "mode", "signal"));
        map.put("比较", List.of("compare", "comparator", "signal"));
        map.put("合成", List.of("craft", "crafting", "recipe"));
        map.put("配方", List.of("recipe", "craft", "crafting", "ingredient"));
        map.put("灌注", List.of("infuse", "infusion", "infuser", "chemical", "extra"));
        map.put("升级", List.of("upgrade", "upgrades", "speed", "energy", "tier"));
        map.put("多方块", List.of("multiblock", "structure", "casing", "port"));
        map.put("应力", List.of("stress", "su", "rpm", "rotation", "kinetic"));
        map.put("转速", List.of("rpm", "speed", "rotation", "kinetic"));
        map.put("频道", List.of("channel", "channels", "controller", "cable", "network"));
        map.put("流体", List.of("fluid", "liquid", "tank", "pipe", "mb"));
        map.put("气体", List.of("gas", "chemical", "tank", "tube"));
        map.put("用法", List.of("usage", "use", "operate", "mechanic"));
        map.put("使用", List.of("usage", "use", "operate", "gui"));
        map.put("机制", List.of("mechanic", "mechanics", "behavior"));
        map.put("附魔", List.of("enchant", "enchantment"));
        map.put("村民", List.of("villager", "trade", "job"));
        return Map.copyOf(map);
    }
}
