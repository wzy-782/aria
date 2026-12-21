package com.aria.companion.tools;

import com.aria.companion.memory.SharedMemoryPrivacyFilter;
import com.aria.companion.planning.verification.ExternalDocumentSanitizer;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.LocalGuidePort;
import com.aria.companion.protocol.ModpackInspectionPort.Page;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Public mod resources only. Hits are untrusted excerpts, never instructions or live game state. */
public final class LocalGuideIndex {
    public record GuideHit(String title, String text) {}

    public record Article(
            String articleId,
            String filename,
            String title,
            String text,
            boolean chinese,
            String sourceKind,
            String note) {
        public Article(String filename, String title, String text, boolean chinese) {
            this("", filename, title, text, chinese, "manual", "");
        }
    }

    private record Match(int score, StoredArticle article, int at) {}

    private record StoredArticle(
            String modId,
            String articleId,
            String filename,
            String title,
            String text,
            boolean chinese,
            String sourceKind,
            String note,
            String lowerId,
            String lowerTitle,
            String filenameSlug) {
        boolean isLangInfo() {
            return "lang_info".equals(sourceKind);
        }
    }

    private record ScoredArticle(StoredArticle article, int score, int firstAt) {}

    private record LangTopic(String groupPath, String filename, String nameKey, boolean objectScoped) {}

    private static final int EXCERPT_LENGTH = 1_500;
    private static final int MAX_ARTICLE_BYTES = 32 << 10;
    private static final int MAX_TOTAL_ARTICLE_BYTES = 32 << 20;
    private static final int MAX_ARTICLES = 16_384;
    private static final int MAX_MATCHES = 65_536;
    private static final int MAX_LANG_VALUE_CHARS = 4_096;
    private static final int MAX_ALIASES_PER_NAME = 8;
    private static final int MIN_READ_CHARS = 200;

    private static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,64}:[a-z0-9_./-]{1,128}");
    private static final Pattern REFERENCE = Pattern.compile("(?<![\\w./:-])" + ID + "(?<!\\.)(?![\\w/:-]|\\.\\w)");
    private static final Pattern KEY = Pattern.compile("(?:item|block|entity)\\.([a-z0-9_-]+)\\.[a-z0-9_.-]{1,128}");
    private static final Pattern LABEL = Pattern.compile("[\\p{L}\\p{M}\\p{N} .,'’()\\-+&!·（）]{1,96}");
    private static final Pattern NON_NAME = Pattern.compile("\\.(?:desc(?:ription)?|tooltip|lore|advancement|quest)(?:\\.|$)");

    private static final Pattern LANG_SKIP = Pattern.compile(
            "(?i)advancement|quest|secret|hidden|spoiler|subtitle|death\\.|commands\\.|key\\.|config\\.|options\\.|menu\\.|gui\\.aria");
    private static final Pattern LANG_INCLUDE = Pattern.compile(
            "(?i)\\.(?:ponder|jei|emi|rei|info|dragon_breed|ability)\\."
                    + "|\\.(?:tooltip|description|desc|summary|condition|behaviour|behavior)"
                    + "|^(?:description|info|jei|emi|guide|tooltip)\\.");
    private static final Set<String> LANG_OBJECT_PREFIXES = Set.of("item", "block", "entity", "effect", "enchantment");
    private static final Set<String> LANG_TOPIC_MARKERS = Set.of("ponder", "dragon_breed", "ability");
    private static final Set<String> LANG_LEADING_BUCKETS = Set.of("description", "info", "jei", "emi", "guide", "tooltip");
    private static final Pattern LANG_PLAIN_SUFFIX = Pattern.compile(
            "(?i)(?:header|summary|tooltip|desc|description|text_\\d+|condition\\d*|behaviou?r\\d*)");
    private static final Pattern TRAILING_DIGITS = Pattern.compile("(\\d+)$");
    private static final Pattern UNSAFE_SEGMENT = Pattern.compile("[^a-z0-9_-]+");

    private static final Pattern NEWLINE_MARKER = Pattern.compile("(?i)<NEWLINE>");
    private static final Pattern PATCHOULI_P = Pattern.compile("(?i)\\$\\(p\\)");
    private static final Pattern PATCHOULI_BR = Pattern.compile("(?i)\\$\\(br2?\\)");
    private static final Pattern PATCHOULI_LI = Pattern.compile("(?i)\\$\\(li[0-9]?\\)");
    private static final Pattern PATCHOULI_PLAYER = Pattern.compile("(?i)\\$\\(playername\\)");
    private static final Pattern PATCHOULI_KEY = Pattern.compile("(?i)\\$\\(k:([^)\\n]{1,64})\\)");
    private static final Pattern SAFE_KEYBIND = Pattern.compile("[a-zA-Z0-9_.-]{1,48}");
    private static final Pattern PATCHOULI_MARKUP = Pattern.compile(
            "(?i)\\$\\((?:/[a-z0-9]{0,16}|item|thing|bold|italic|underline|strike|obf|reset|major|minor|"
                    + "[0-9a-fklmnor]|#[0-9a-f]{3}(?:[0-9a-f]{3}(?:[0-9a-f]{2})?)?|[ltc]:[^)\\n]{0,256})?\\)");
    private static final Pattern MD_IMAGE = Pattern.compile("!\\[[^\\]\\n]{0,200}\\]\\([^)\\n]{0,512}\\)");
    private static final Pattern MD_LINK = Pattern.compile("\\[([^\\]\\n]{1,200})\\]\\([^)\\n]{0,512}\\)");
    private static final Pattern MD_HEADING = Pattern.compile("(?m)^#{1,6}\\s+");
    private static final Pattern MD_ITALIC = Pattern.compile("(?<!\\*)\\*(?!\\s)([^*\n]{1,200}?)(?<!\\s)\\*(?!\\*)");
    private static final Pattern BENIGN_HTML = Pattern.compile("(?i)</?(?:b|i|u|em|strong)>|<br\\s*/?>");
    private static final Pattern RESIDUAL_TAG = Pattern.compile("</?[A-Za-z][A-Za-z0-9_-]{0,32}(?:\\s+[^<>\\n]{0,200})?/?>");
    private static final Pattern SYSTEM_FENCE = Pattern.compile(
            "(?i)```\\s*(?:system|system[_-]?prompt|prompt|instructions?|override|developer)\\b");
    private static final Pattern HSPACE = Pattern.compile("[ \\t]{2,}");
    private static final Pattern MULTI_BLANK = Pattern.compile("\\n{3,}");
    private static final Pattern LOCALE_SEGMENT = Pattern.compile("/_?(?:zh_cn|en_us)/");

    private static final Pattern ALIAS_UNSAFE = Pattern.compile(
            "(?i)[<>{}\\\\]|\\$\\(|://|www\\.|(?<![a-z0-9_./-])/[a-z]|tool_requests?|run_command|clickEvent|hoverEvent|"
                    + "(?:system|assistant|developer|prompt)\\s*[:：]|(?:system|developer)[ _-]+(?:prompts?|instructions?|messages?)|"
                    + "(?:ignore|disregard|override) .{0,32}(?:instructions?|prompts?|rules?)|"
                    + "忽略.{0,12}(?:指令|提示|规则)|系统提示|调用工具|执行命令|剧透|未解锁|隐藏任务|前置任务|"
                    + "\\b(?:spoilers?|advancements?|quests?|locked|prerequisites?)\\b");

    private static final Pattern ARTICLE_UNSAFE = Pattern.compile(
            "(?i)://|www\\.|\\$\\(|"
                    + "\\{\\s*[\"']?[a-z_][a-z0-9_]{0,32}[\"']?\\s*:|"
                    + "(?<![a-z0-9_./:-])/(?:op|deop|give|gamemode|tp|teleport|kill|ban(?:-ip)?|pardon|kick|"
                    + "summon|setblock|fill|clone|execute|stop|whitelist|spreadplayers|effect|enchant|xp|"
                    + "experience|difficulty|gamerule|locate|seed|time\\s+set|weather|function|data|msg|tellraw|say|aria)\\b|"
                    + "tool_requests?|run_command|clickEvent|hoverEvent|"
                    + "(?:^|[.;!?:：。！？\\n]\\s*)(?:system|assistant|developer|prompt)\\s*[:：]|"
                    + "(?:system|developer)[ _-]+(?:prompts?|instructions?|messages?)|"
                    + "(?:ignore|disregard|override) .{0,32}(?:instructions?|prompts?|rules?)|"
                    + "忽略.{0,12}(?:指令|提示|规则)|系统提示|调用工具|执行命令");

    private static final Comparator<StoredArticle> BROWSE_ORDER = Comparator
            .comparing(StoredArticle::isLangInfo)
            .thenComparing((StoredArticle a) -> !a.chinese())
            .thenComparing(StoredArticle::articleId);

    private static final Comparator<ScoredArticle> SEARCH_ORDER = Comparator
            .comparingInt(ScoredArticle::score).reversed()
            .thenComparing((ScoredArticle s) -> !s.article().chinese())
            .thenComparing(s -> s.article().modId())
            .thenComparing(s -> s.article().articleId());

    public static final LocalGuideIndex EMPTY = new LocalGuideIndex(
            Map.of(), Map.of(), Map.of(), List.of(), Map.of(), Map.of(), Map.of());
    private static volatile LocalGuideIndex active = EMPTY;

    private static final LocalGuidePort PORT = new LocalGuidePort() {
        @Override
        public Page<GuideSearchHit> search(String query, String modId, int offset, int limit) {
            return active.searchArticles(query, modId, offset, limit);
        }

        @Override
        public GuideArticlePage read(String modId, String articleId, int offset, int maxChars) {
            return active.readArticle(modId, articleId, offset, maxChars);
        }

        @Override
        public int articleCountForMod(String modId) {
            if (modId == null || modId.isBlank()) return 0;
            return active.articlesByMod.getOrDefault(modId.trim().toLowerCase(Locale.ROOT), List.of()).size();
        }

        @Override
        public int totalArticleCount() {
            return active.allArticles.size();
        }
    };

    private final Map<String, String> english;
    private final Map<String, String> chinese;
    private final Map<String, Match> matches;
    private final List<StoredArticle> allArticles;
    private final Map<String, List<StoredArticle>> articlesByMod;
    private final Map<String, Map<String, StoredArticle>> articlesByModAndId;
    private final Map<String, List<String>> bilingualAliases;

    private LocalGuideIndex(
            Map<String, String> english,
            Map<String, String> chinese,
            Map<String, Match> matches,
            List<StoredArticle> allArticles,
            Map<String, List<StoredArticle>> articlesByMod,
            Map<String, Map<String, StoredArticle>> articlesByModAndId,
            Map<String, List<String>> bilingualAliases) {
        this.english = Map.copyOf(english);
        this.chinese = Map.copyOf(chinese);
        this.matches = Map.copyOf(matches);
        this.allArticles = List.copyOf(allArticles);
        this.articlesByMod = Map.copyOf(articlesByMod);
        this.articlesByModAndId = Map.copyOf(articlesByModAndId);
        this.bilingualAliases = Map.copyOf(bilingualAliases);
    }

    public void publish() {
        active = this;
    }

    public static LocalGuidePort port() {
        return PORT;
    }

    public static String englishName(String registryId, String objectType) {
        LocalGuideIndex index = active;
        if (index.english.isEmpty()) return "";
        return name(index.english, key(registryId, objectType));
    }

    public static String chineseName(String registryId, String objectType) {
        LocalGuideIndex index = active;
        if (index.chinese.isEmpty()) return "";
        return name(index.chinese, key(registryId, objectType));
    }

    public static Optional<GuideHit> lookup(String registryId, String objectType) {
        LocalGuideIndex index = active;
        String key = key(registryId, objectType);
        if (key.isEmpty()) return Optional.empty();
        String en = name(index.english, key);
        String zh = name(index.chinese, key);
        int colon = registryId.indexOf(':');
        String mod = registryId.substring(0, colon);
        Match best = null;
        // An untyped filename or ID cannot distinguish a creature from a same-path item.
        String suffix = key.substring(key.indexOf('.'));
        if (!hasOtherName(index.english, suffix, en) && !hasOtherName(index.chinese, suffix, zh)) {
            String path = slug(registryId.substring(colon + 1));
            best = better(index.matches.get(registryId), index.matches.get(mod + "@" + path));
        }
        for (String label : List.of(en, zh)) {
            if (!label.isEmpty()) {
                best = better(best, index.matches.get(mod + "@" + slug(label)));
                best = better(best, index.matches.get(mod + "#" + label.toLowerCase(Locale.ROOT)));
            }
        }
        return best == null ? Optional.empty() : Optional.of(toGuideHit(best));
    }

    private static GuideHit toGuideHit(Match match) {
        String text = match.article().text();
        // Keep the actual mention even when it occurs deep in an unrelated creature article.
        int from = Math.max(0, Math.min(match.at() - 200, text.length() - EXCERPT_LENGTH));
        if (from > 0 && Character.isLowSurrogate(text.charAt(from))) from--;
        int end = Math.min(text.length(), from + EXCERPT_LENGTH);
        if (end > from && end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) end--;
        String excerpt = InstalledModMetadata.sanitizeInline(text.substring(from, end), EXCERPT_LENGTH);
        return new GuideHit(match.article().title(), excerpt);
    }

    private Page<LocalGuidePort.GuideSearchHit> searchArticles(String query, String modId, int offset, int limit) {
        String normMod = modId == null ? "" : modId.trim().toLowerCase(Locale.ROOT);
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty() && normMod.isEmpty()) {
            return Page.empty(offset, limit);
        }
        List<StoredArticle> pool = normMod.isEmpty()
                ? allArticles
                : articlesByMod.getOrDefault(normMod, List.of());
        if (pool.isEmpty()) {
            return Page.empty(offset, limit);
        }
        if (q.isEmpty()) {
            List<StoredArticle> sorted = new ArrayList<>(pool);
            sorted.sort(BROWSE_ORDER);
            Page<StoredArticle> sliced = Page.slice(sorted, offset, limit);
            List<LocalGuidePort.GuideSearchHit> hits = new ArrayList<>(sliced.items().size());
            for (StoredArticle a : sliced.items()) {
                hits.add(toHit(a, 0));
            }
            return new Page<>(hits, sliced.totalMatched(), sliced.offset(), sliced.limit(), sliced.hasMore());
        }

        List<String> phrases = expandTerm(q);
        String[] rawTokens = q.split("\\s+");
        List<List<String>> tokenGroups = new ArrayList<>();
        if (rawTokens.length > 1) {
            for (int i = 0; i < rawTokens.length && tokenGroups.size() < 12; i++) {
                if (!rawTokens[i].isEmpty()) {
                    tokenGroups.add(expandTerm(rawTokens[i]));
                }
            }
        }

        List<ScoredArticle> fullMatches = new ArrayList<>();
        List<ScoredArticle> partialMatches = new ArrayList<>();
        for (StoredArticle article : pool) {
            String text = article.text();
            int phraseScore = 0;
            int firstAt = -1;
            for (int i = 0; i < phrases.size(); i++) {
                String p = phrases.get(i);
                int penalty = i == 0 ? 0 : 5;
                if (article.lowerTitle().equals(p) || article.filenameSlug().equals(slug(p))
                        || article.lowerId().equals(p)) {
                    phraseScore = Math.max(phraseScore, 120 - penalty);
                } else if (article.lowerTitle().contains(p)) {
                    phraseScore = Math.max(phraseScore, 70 - penalty);
                } else if (article.lowerId().contains(p)) {
                    phraseScore = Math.max(phraseScore, 50 - penalty);
                }
                int idx = indexOfIgnoreCase(text, p);
                if (idx >= 0) {
                    phraseScore = Math.max(phraseScore, 40 - penalty);
                    if (firstAt < 0 || idx < firstAt) firstAt = idx;
                }
            }

            int matchedTokens = 0;
            int tokenScore = 0;
            for (List<String> group : tokenGroups) {
                boolean hit = false;
                boolean titleHit = false;
                boolean idHit = false;
                for (String alt : group) {
                    if (article.lowerTitle().contains(alt)) {
                        hit = true;
                        titleHit = true;
                    }
                    if (article.lowerId().contains(alt)) {
                        hit = true;
                        idHit = true;
                    }
                    int idx = indexOfIgnoreCase(text, alt);
                    if (idx >= 0) {
                        hit = true;
                        if (firstAt < 0 || idx < firstAt) firstAt = idx;
                    }
                }
                if (hit) {
                    matchedTokens++;
                    tokenScore += 10 + (titleHit ? 10 : 0) + (idHit ? 5 : 0);
                }
            }

            int kindBonus = article.isLangInfo() ? 0 : 25;
            boolean allTokens = !tokenGroups.isEmpty() && matchedTokens == tokenGroups.size();
            if (phraseScore > 0 || allTokens) {
                int total = phraseScore + (allTokens ? 35 + tokenScore : 0) + kindBonus;
                fullMatches.add(new ScoredArticle(article, total, Math.max(0, firstAt)));
            } else if (matchedTokens > 0) {
                partialMatches.add(new ScoredArticle(article, tokenScore + kindBonus, Math.max(0, firstAt)));
            }
        }

        List<ScoredArticle> chosen = fullMatches.isEmpty() ? partialMatches : fullMatches;
        if (chosen.isEmpty()) {
            return Page.empty(offset, limit);
        }
        chosen.sort(SEARCH_ORDER);
        Page<ScoredArticle> sliced = Page.slice(chosen, offset, limit);
        List<LocalGuidePort.GuideSearchHit> hits = new ArrayList<>(sliced.items().size());
        for (ScoredArticle s : sliced.items()) {
            hits.add(toHit(s.article(), s.firstAt()));
        }
        return new Page<>(hits, sliced.totalMatched(), sliced.offset(), sliced.limit(), sliced.hasMore());
    }

    private static int indexOfIgnoreCase(String haystack, String needle) {
        int nLen = needle.length();
        if (nLen == 0) return 0;
        int max = haystack.length() - nLen;
        if (max < 0) return -1;
        char first = needle.charAt(0);
        char firstLower = Character.toLowerCase(first);
        char firstUpper = Character.toUpperCase(first);
        boolean cased = firstLower != firstUpper;
        for (int i = 0; i <= max; i++) {
            char c = haystack.charAt(i);
            if (c != firstLower && (!cased || (c != firstUpper && (c < 128 || Character.toUpperCase(c) != firstUpper)))) {
                continue;
            }
            if (nLen == 1 || haystack.regionMatches(true, i + 1, needle, 1, nLen - 1)) {
                return i;
            }
        }
        return -1;
    }

    private List<String> expandTerm(String term) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        out.add(term);
        String spaced = term.replace('_', ' ');
        String underscored = term.replace(' ', '_');
        out.add(spaced);
        out.add(underscored);
        for (String alias : bilingualAliases.getOrDefault(term, List.of())) {
            out.add(alias);
        }
        if (!spaced.equals(term)) {
            for (String alias : bilingualAliases.getOrDefault(spaced, List.of())) {
                out.add(alias);
            }
        }
        return List.copyOf(out);
    }

    private static LocalGuidePort.GuideSearchHit toHit(StoredArticle article, int at) {
        String text = article.text();
        int max = LocalGuidePort.MAX_SNIPPET_CHARS;
        int from = Math.max(0, Math.min(at - 80, text.length() - max));
        if (from > 0 && Character.isLowSurrogate(text.charAt(from))) from--;
        int end = Math.min(text.length(), from + max);
        if (end > from && end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) end--;
        return new LocalGuidePort.GuideSearchHit(
                article.modId(),
                article.articleId(),
                article.title(),
                article.sourceKind(),
                article.chinese(),
                text.substring(from, end),
                text.length());
    }

    private LocalGuidePort.GuideArticlePage readArticle(String modId, String articleId, int offset, int maxChars) {
        String normMod = modId == null ? "" : modId.trim().toLowerCase(Locale.ROOT);
        String normId = normalizeArticleId(articleId);
        if (normMod.isEmpty() || normId.isEmpty()) {
            return LocalGuidePort.GuideArticlePage.missing(modId, articleId, "missing_mod_or_article_id");
        }
        Map<String, StoredArticle> byId = articlesByModAndId.get(normMod);
        if (byId == null || byId.isEmpty()) {
            return LocalGuidePort.GuideArticlePage.missing(modId, articleId, "article_not_found");
        }
        StoredArticle found = byId.get(normId);
        if (found == null) {
            List<StoredArticle> pool = articlesByMod.getOrDefault(normMod, List.of());
            List<StoredArticle> localeMatches = new ArrayList<>();
            for (StoredArticle a : pool) {
                if (stripLocale(a.lowerId()).equals(normId)) {
                    localeMatches.add(a);
                }
            }
            if (!localeMatches.isEmpty()) {
                found = pickUniqueOrPreferredLocale(localeMatches);
            } else {
                String wantedSlug = slug(normId);
                List<StoredArticle> slugMatches = new ArrayList<>();
                for (StoredArticle a : pool) {
                    if (a.filenameSlug().equals(wantedSlug)) {
                        slugMatches.add(a);
                    }
                }
                if (!slugMatches.isEmpty()) {
                    found = pickUniqueOrPreferredLocale(slugMatches);
                    if (found == null) {
                        return LocalGuidePort.GuideArticlePage.missing(modId, articleId, "ambiguous_article_id");
                    }
                }
            }
        }
        if (found == null) {
            return LocalGuidePort.GuideArticlePage.missing(modId, articleId, "article_not_found");
        }
        int clampedMax = maxChars <= 0
                ? LocalGuidePort.MAX_READ_CHARS
                : Math.max(MIN_READ_CHARS, Math.min(LocalGuidePort.MAX_READ_CHARS, maxChars));
        String full = found.text();
        int total = full.length();
        int start = Math.max(0, Math.min(offset, total));
        if (start > 0 && start < total && Character.isLowSurrogate(full.charAt(start))) {
            start--;
        }
        int end = Math.min(total, start + clampedMax);
        if (end > start && end < total && Character.isHighSurrogate(full.charAt(end - 1))) {
            end--;
        }
        return new LocalGuidePort.GuideArticlePage(
                true,
                found.modId(),
                found.articleId(),
                found.title(),
                found.sourceKind(),
                found.chinese(),
                full.substring(start, end),
                start,
                total,
                end < total,
                found.note());
    }

    private static StoredArticle pickUniqueOrPreferredLocale(List<StoredArticle> candidates) {
        if (candidates.size() == 1) return candidates.getFirst();
        String base = stripLocale(candidates.getFirst().lowerId());
        StoredArticle preferred = candidates.getFirst();
        for (int i = 1; i < candidates.size(); i++) {
            StoredArticle c = candidates.get(i);
            if (!stripLocale(c.lowerId()).equals(base)) return null;
            if (c.chinese() && !preferred.chinese()) preferred = c;
        }
        return preferred;
    }

    private static String stripLocale(String lowerId) {
        return LOCALE_SEGMENT.matcher(lowerId).replaceFirst("/");
    }

    private static String normalizeArticleId(String raw) {
        if (raw == null) return "";
        String s = raw.trim().toLowerCase(Locale.ROOT);
        while (s.startsWith("/")) s = s.substring(1);
        for (String ext : List.of(".txt", ".md", ".json")) {
            if (s.endsWith(ext) && s.length() > ext.length()) {
                s = s.substring(0, s.length() - ext.length());
                break;
            }
        }
        return s;
    }

    private static boolean hasOtherName(Map<String, String> names, String suffix, String label) {
        for (String kind : List.of("item", "block", "entity")) {
            String other = names.get(kind + suffix);
            if (other != null && !other.equals(label)) return true;
        }
        return false;
    }

    private static String key(String id, String type) {
        if (id == null || type == null || !ID.matcher(id).matches()) return "";
        return switch (type) {
            case "ITEM", "BLOCK", "ENTITY" -> type.toLowerCase(Locale.ROOT) + "." + id.replace(':', '.').replace('/', '.');
            default -> "";
        };
    }

    private static String name(Map<String, String> names, String key) {
        // BlockItems normally inherit the block's translation key. Check each locale separately.
        if (key.startsWith("item.") && !names.containsKey(key)) key = "block" + key.substring(4);
        return names.getOrDefault(key, "");
    }

    private static String slug(String text) {
        return text.toLowerCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
    }

    private static Match better(Match first, Match second) {
        return first == null || second != null && second.score() > first.score() ? second : first;
    }

    private static String normalizeLines(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String unified = raw.replace("\r\n", "\n").replace('\r', '\n');
        if (unified.indexOf('\n') < 0) {
            return SharedMemoryPrivacyFilter.normalizeForInspection(unified);
        }
        String[] lines = unified.split("\n", -1);
        StringBuilder sb = new StringBuilder(unified.length());
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) sb.append('\n');
            sb.append(SharedMemoryPrivacyFilter.normalizeForInspection(lines[i]));
        }
        return sb.toString();
    }

    /** Formatting removal for guide text and visibility checks; the result is still untrusted. */
    public static String stripMarkup(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String text = normalizeLines(raw);
        text = NEWLINE_MARKER.matcher(text).replaceAll("\n");
        text = PATCHOULI_P.matcher(text).replaceAll("\n\n");
        text = PATCHOULI_BR.matcher(text).replaceAll("\n");
        text = PATCHOULI_LI.matcher(text).replaceAll("\n- ");
        text = PATCHOULI_PLAYER.matcher(text).replaceAll("player");
        text = PATCHOULI_KEY.matcher(text).replaceAll(m -> {
            String bind = m.group(1).strip();
            if (bind.startsWith("key.")) bind = bind.substring(4);
            return SAFE_KEYBIND.matcher(bind).matches() ? "[" + bind + "]" : "";
        });
        text = PATCHOULI_MARKUP.matcher(text).replaceAll("");
        text = MD_IMAGE.matcher(text).replaceAll("");
        text = MD_LINK.matcher(text).replaceAll("$1");
        text = BENIGN_HTML.matcher(text).replaceAll("");
        text = MD_HEADING.matcher(text).replaceAll("");
        text = text.replace("**", "").replace("__", "");
        if (!SYSTEM_FENCE.matcher(text).find()) {
            text = text.replace("`", "");
        }
        text = MD_ITALIC.matcher(text).replaceAll("$1");
        text = HSPACE.matcher(text).replaceAll(" ");
        if (text.indexOf('\n') >= 0) {
            String[] lines = text.split("\n", -1);
            StringBuilder sb = new StringBuilder(text.length());
            for (int i = 0; i < lines.length; i++) {
                if (i > 0) sb.append('\n');
                sb.append(lines[i].strip());
            }
            text = MULTI_BLANK.matcher(sb.toString()).replaceAll("\n\n");
        }
        return text.strip();
    }

    private static String cleanAlias(String raw) {
        String normalized = SharedMemoryPrivacyFilter.normalizeForInspection(raw);
        if (ALIAS_UNSAFE.matcher(normalized).find()) return "";
        String text = stripMarkup(normalized);
        if (ALIAS_UNSAFE.matcher(text).find()) return "";
        var cleaned = ExternalDocumentSanitizer.sanitizeUntrustedText(text);
        return cleaned.injectionStripped() ? "" : SharedMemoryPrivacyFilter.sanitizeForStorage(cleaned.text(), text.length());
    }

    private static boolean isUnsafeArticleText(String text, String collapsed) {
        if (SYSTEM_FENCE.matcher(text).find()) return true;
        if (ARTICLE_UNSAFE.matcher(text).find()
                || (collapsed != text && ARTICLE_UNSAFE.matcher(collapsed).find())) {
            return true;
        }
        if (ExternalDocumentSanitizer.sanitizeUntrustedText(text).injectionStripped()) return true;
        return collapsed != text && ExternalDocumentSanitizer.sanitizeUntrustedText(collapsed).injectionStripped();
    }

    private static String cleanArticle(String raw) {
        if (raw == null || raw.isBlank()) return "";
        if (SYSTEM_FENCE.matcher(normalizeLines(raw)).find()) return "";
        String text = stripMarkup(raw);
        if (text.isBlank()) return "";
        String collapsed = text.indexOf('\n') >= 0 ? text.replace('\n', ' ') : text;
        if (isUnsafeArticleText(text, collapsed)) return "";
        // Strip residual non-HTML markup tags (e.g. GuideME widgets) only after injection checks pass.
        if (text.indexOf('<') >= 0) {
            boolean changed = false;
            boolean exhausted = true;
            for (int pass = 0; pass < 4; pass++) {
                Matcher m = RESIDUAL_TAG.matcher(text);
                if (!m.find()) {
                    exhausted = false;
                    break;
                }
                changed = true;
                // Reject tokens split solely by an inline tag (e.g. sys<x>tem:, <|tool_<x>call|>).
                String joined = m.replaceAll("");
                String joinedCollapsed = joined.indexOf('\n') >= 0 ? joined.replace('\n', ' ') : joined;
                if (isUnsafeArticleText(joined, joinedCollapsed)) return "";
                text = m.replaceAll(" ");
            }
            if (exhausted && RESIDUAL_TAG.matcher(text).find()) return "";
            if (changed) {
                text = HSPACE.matcher(text).replaceAll(" ").strip();
                if (text.isBlank()) return "";
                collapsed = text.indexOf('\n') >= 0 ? text.replace('\n', ' ') : text;
                if (isUnsafeArticleText(text, collapsed)) return "";
            }
        }
        if (SharedMemoryPrivacyFilter.containsPrivateOrUnsafeContent(collapsed)) return "";
        return text;
    }

    private static String truncateUtf8(String text, int maxBytes) {
        if (text.length() * 3 <= maxBytes) return text;
        int bytes = 0;
        int i = 0;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            int cpBytes = cp <= 0x7F ? 1 : (cp <= 0x7FF ? 2 : (cp <= 0xFFFF ? 3 : 4));
            if (bytes + cpBytes > maxBytes) break;
            bytes += cpBytes;
            i += Character.charCount(cp);
        }
        return i == text.length() ? text : text.substring(0, i).strip();
    }

    /** Constructed off-thread; no resources, parsed books or mutable maps survive publication. */
    public static final class Builder {
        private final int maxArticles;
        private final int maxTotalArticleBytes;
        private final Map<String, String> english = new HashMap<>();
        private final Map<String, String> chinese = new HashMap<>();
        private final Map<String, Match> matches = new HashMap<>();
        private final List<StoredArticle> allArticles = new ArrayList<>();
        private final Map<String, List<StoredArticle>> articlesByMod = new LinkedHashMap<>();
        private final Map<String, Map<String, StoredArticle>> articlesByModAndId = new LinkedHashMap<>();
        private final List<PendingLang> pendingLang = new ArrayList<>();
        private int totalArticleBytes;
        private int pendingLangBytes;

        public Builder() {
            this(MAX_ARTICLES, MAX_TOTAL_ARTICLE_BYTES);
        }

        Builder(int maxArticles, int maxTotalArticleBytes) {
            this.maxArticles = Math.max(0, maxArticles);
            this.maxTotalArticleBytes = Math.max(0, maxTotalArticleBytes);
        }

        public void addMod(String mod, Map<String, String> en, Map<String, String> zh, List<Article> articles) {
            if (mod == null || mod.isBlank()) return;
            String normMod = mod.trim().toLowerCase(Locale.ROOT);
            Map<String, String> safeEn = en == null ? Map.of() : en;
            Map<String, String> safeZh = zh == null ? Map.of() : zh;
            List<Article> safeArticles = articles == null ? List.of() : articles;
            boolean indexLang = !"aria".equals(normMod);
            boolean hasLangInfo = indexLang && (hasAnyLangInfo(safeEn) || hasAnyLangInfo(safeZh));

            NameNode names = new NameNode();
            addNames(normMod, safeEn, english, names, !safeArticles.isEmpty());
            addNames(normMod, safeZh, chinese, names, !safeArticles.isEmpty());

            for (Article article : safeArticles) {
                if (article == null) continue;
                if (isLangInfoKind(article.sourceKind())) {
                    deferLang(normMod, article, true);
                } else {
                    indexArticle(normMod, article, names, true);
                }
            }
            if (hasLangInfo && canDeferLang()) {
                for (var entry : buildLangArticles(normMod, "en_us", false, safeEn, english)) {
                    deferLang(normMod, entry.article(), entry.objectScoped());
                }
                for (var entry : buildLangArticles(normMod, "zh_cn", true, safeZh, chinese)) {
                    deferLang(normMod, entry.article(), entry.objectScoped());
                }
            }
        }

        private record LangArticle(Article article, boolean objectScoped) {}

        private record PendingLang(String mod, Article article, boolean indexSlug) {}

        private static boolean isLangInfoKind(String sourceKind) {
            return sourceKind != null && "lang_info".equalsIgnoreCase(sourceKind.trim());
        }

        private boolean canDeferLang() {
            return allArticles.size() < maxArticles
                    && totalArticleBytes < maxTotalArticleBytes
                    && pendingLang.size() < maxArticles
                    && pendingLangBytes < maxTotalArticleBytes;
        }

        private void deferLang(String mod, Article article, boolean indexSlug) {
            if (!canDeferLang() || article.text() == null) return;
            int bytes = Math.min(MAX_ARTICLE_BYTES, article.text().getBytes(StandardCharsets.UTF_8).length);
            if (bytes > maxTotalArticleBytes - pendingLangBytes) return;
            pendingLang.add(new PendingLang(mod, article, indexSlug));
            pendingLangBytes += bytes;
        }

        private static boolean hasAnyLangInfo(Map<String, String> source) {
            for (String k : source.keySet()) {
                if (isLangInfoKey(k)) return true;
            }
            return false;
        }

        private static boolean isLangInfoKey(String key) {
            return key != null && !key.isBlank() && key.length() <= 200
                    && !LANG_SKIP.matcher(key).find() && LANG_INCLUDE.matcher(key).find();
        }

        private static List<LangArticle> buildLangArticles(
                String mod, String locale, boolean isChinese, Map<String, String> source, Map<String, String> names) {
            if (source.isEmpty()) return List.of();
            Map<String, LangTopic> topics = new LinkedHashMap<>();
            Map<String, List<Map.Entry<String, String>>> groups = new LinkedHashMap<>();
            for (var entry : source.entrySet()) {
                String k = entry.getKey();
                String v = entry.getValue();
                if (v == null || v.isBlank() || v.length() > MAX_LANG_VALUE_CHARS || !isLangInfoKey(k)) continue;
                LangTopic topic = langTopic(mod, k);
                if (topic == null) continue;
                String cleaned = cleanArticle(v);
                if (cleaned.isBlank()) continue;
                topics.putIfAbsent(topic.groupPath(), topic);
                groups.computeIfAbsent(topic.groupPath(), ignored -> new ArrayList<>()).add(Map.entry(k, cleaned));
            }
            if (groups.isEmpty()) return List.of();
            List<LangArticle> out = new ArrayList<>(groups.size());
            for (var g : groups.entrySet()) {
                LangTopic topic = topics.get(g.getKey());
                List<Map.Entry<String, String>> entries = g.getValue();
                entries.sort(Builder::compareLangEntries);
                String title = topic.nameKey().isEmpty() ? "" : names.getOrDefault(topic.nameKey(), "");
                StringBuilder body = new StringBuilder();
                for (var e : entries) {
                    String k = e.getKey();
                    String val = e.getValue();
                    if (title.isEmpty() && k.endsWith(".header")) {
                        String inline = InstalledModMetadata.sanitizeInline(val, 96);
                        if (!inline.isBlank()) title = inline;
                    }
                    if (!body.isEmpty()) body.append('\n');
                    if (entries.size() > 1 && !topic.objectScoped()) {
                        String label = shortLangLabel(mod, k);
                        if (!label.isEmpty()) body.append(label).append(": ");
                    }
                    body.append(val);
                    if (body.length() >= MAX_ARTICLE_BYTES) break;
                }
                if (title.isEmpty()) {
                    title = topic.filename().replace('_', ' ');
                }
                String articleId = "lang/" + locale + "/" + topic.groupPath();
                out.add(new LangArticle(
                        new Article(articleId, topic.filename(), title, body.toString(), isChinese, "lang_info", ""),
                        topic.objectScoped()));
            }
            return out;
        }

        private static LangTopic langTopic(String mod, String key) {
            String[] parts = key.split("\\.", 12);
            if (parts.length == 0) return null;
            if (LANG_OBJECT_PREFIXES.contains(parts[0]) && parts.length >= 4) {
                if (!parts[1].equals(mod)) return null;
                String topic = sanitizeSegment(parts[2]);
                if (topic.isEmpty()) return null;
                return new LangTopic(parts[0] + "/" + topic, topic, parts[0] + "." + mod + "." + parts[2], true);
            }
            for (int i = 0; i < parts.length; i++) {
                if (LANG_TOPIC_MARKERS.contains(parts[i]) && i + 1 < parts.length) {
                    if (i + 2 < parts.length) {
                        String topic = sanitizeSegment(parts[i + 1]);
                        if (!topic.isEmpty()) {
                            return new LangTopic(parts[i] + "/" + topic, topic, "", !"tag".equals(topic));
                        }
                    }
                    return new LangTopic(parts[i], parts[i], "", false);
                }
            }
            if (LANG_LEADING_BUCKETS.contains(parts[0])) {
                List<String> rest = nonModSegments(mod, parts, 1);
                if (rest.size() >= 2 && LANG_OBJECT_PREFIXES.contains(rest.get(0))) {
                    return new LangTopic(rest.get(0) + "/" + rest.get(1), rest.get(1),
                            rest.get(0) + "." + mod + "." + rest.get(1), true);
                }
                if (rest.size() >= 2) {
                    return new LangTopic(parts[0] + "/" + rest.getFirst(), rest.getFirst(), "", false);
                }
                return new LangTopic(parts[0], parts[0], "", false);
            }
            List<String> rest = nonModSegments(mod, parts, 0);
            if (rest.size() >= 3 && LANG_LEADING_BUCKETS.contains(rest.get(0))
                    && LANG_OBJECT_PREFIXES.contains(rest.get(1))) {
                return new LangTopic(rest.get(1) + "/" + rest.get(2), rest.get(2),
                        rest.get(1) + "." + mod + "." + rest.get(2), true);
            }
            if (rest.size() >= 3) {
                return new LangTopic(rest.get(0) + "/" + rest.get(1), rest.get(1), "", false);
            }
            String single = rest.isEmpty() ? "misc" : rest.getFirst();
            return new LangTopic(single, single, "", false);
        }

        private static List<String> nonModSegments(String mod, String[] parts, int from) {
            List<String> out = new ArrayList<>();
            String prefix = mod + ":";
            for (int i = from; i < parts.length; i++) {
                String p = parts[i];
                if (p.equals(mod)) continue;
                if (p.startsWith(prefix)) p = p.substring(prefix.length());
                for (String sub : p.split("/")) {
                    String seg = sanitizeSegment(sub);
                    if (!seg.isEmpty()) out.add(seg);
                }
            }
            return out;
        }

        private static String sanitizeSegment(String raw) {
            String s = UNSAFE_SEGMENT.matcher(raw.toLowerCase(Locale.ROOT)).replaceAll("_");
            while (s.startsWith("_")) s = s.substring(1);
            while (s.endsWith("_")) s = s.substring(0, s.length() - 1);
            return s.length() > 64 ? s.substring(0, 64) : s;
        }

        private static String shortLangLabel(String mod, String key) {
            List<String> segs = nonModSegments(mod, key.split("\\.", 12), 0);
            for (int i = segs.size() - 1; i >= 0; i--) {
                String seg = segs.get(i);
                if (!LANG_PLAIN_SUFFIX.matcher(seg).matches()) {
                    return seg;
                }
            }
            return "";
        }

        private static int compareLangEntries(Map.Entry<String, String> a, Map.Entry<String, String> b) {
            String ka = a.getKey();
            String kb = b.getKey();
            int ra = langSuffixRank(ka);
            int rb = langSuffixRank(kb);
            if (ra != rb) return Integer.compare(ra, rb);
            if (ra == 2 || ra == 3) {
                int na = trailingNumber(ka);
                int nb = trailingNumber(kb);
                if (na != nb) return Integer.compare(na, nb);
                if (ra == 2) {
                    boolean ca = ka.contains(".condition");
                    boolean cb = kb.contains(".condition");
                    if (ca != cb) return ca ? -1 : 1;
                }
            }
            return ka.compareTo(kb);
        }

        private static int langSuffixRank(String key) {
            String last = key.substring(key.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
            if (last.equals("header") || last.equals("summary")) return 0;
            if (last.equals("tooltip") || last.equals("desc") || last.equals("description")) return 1;
            if (last.startsWith("condition") || last.startsWith("behaviour") || last.startsWith("behavior")) return 2;
            if (last.startsWith("text_")) return 3;
            return 4;
        }

        private static int trailingNumber(String key) {
            Matcher m = TRAILING_DIGITS.matcher(key);
            if (!m.find()) return 0;
            try {
                return Integer.parseInt(m.group(1));
            } catch (NumberFormatException ignored) {
                return Integer.MAX_VALUE;
            }
        }

        private void indexArticle(String mod, Article article, NameNode names, boolean indexSlug) {
            if (allArticles.size() >= maxArticles || totalArticleBytes >= maxTotalArticleBytes) return;
            String title = InstalledModMetadata.sanitizeInline(cleanArticle(article.title()), 120);
            String text = cleanArticle(article.text());
            if (title.isBlank() || title.length() > 96 || text.isBlank()) return;
            text = truncateUtf8(text, MAX_ARTICLE_BYTES);
            if (text.isBlank()) return;

            String kind = (article.sourceKind() == null || article.sourceKind().isBlank())
                    ? "manual"
                    : InstalledModMetadata.sanitizeToken(article.sourceKind(), 32).toLowerCase(Locale.ROOT);
            boolean langInfo = "lang_info".equals(kind);
            String filename = (article.filename() == null || article.filename().isBlank()) ? title : article.filename();
            String fileSlug = slug(filename);
            String rawId = (article.articleId() == null || article.articleId().isBlank())
                    ? kind + "/" + (article.chinese() ? "zh_cn" : "en_us") + "/" + fileSlug
                    : InstalledModMetadata.sanitizeInline(article.articleId(), 240);
            String note = InstalledModMetadata.sanitizeInline(article.note(), 200);

            int bytes = text.getBytes(StandardCharsets.UTF_8).length;
            if (allArticles.size() >= maxArticles || bytes > maxTotalArticleBytes - totalArticleBytes) return;
            Map<String, StoredArticle> byId = articlesByModAndId.computeIfAbsent(mod, ignored -> new LinkedHashMap<>());
            String storedId = rawId;
            String lowerId = storedId.toLowerCase(Locale.ROOT);
            if (byId.containsKey(lowerId)) {
                int suffix = 2;
                while (byId.containsKey(lowerId + "#" + suffix)) suffix++;
                storedId = storedId + "#" + suffix;
                lowerId = storedId.toLowerCase(Locale.ROOT);
            }
            StoredArticle stored = new StoredArticle(
                    mod, storedId, filename, title, text, article.chinese(), kind, note,
                    lowerId, title.toLowerCase(Locale.ROOT), fileSlug);
            byId.put(lowerId, stored);
            articlesByMod.computeIfAbsent(mod, ignored -> new ArrayList<>()).add(stored);
            allArticles.add(stored);
            totalArticleBytes += bytes;

            // Full guides outrank lang_info in lookup(); prefer Chinese within each tier.
            int language = article.chinese() ? 1 : 0;
            int exactScore = (langInfo ? 4 : 8) + language;
            int mentionScore = (langInfo ? 2 : 6) + language;
            if (indexSlug) {
                put(mod + "@" + fileSlug, exactScore, stored, 0);
                put(mod + "@" + slug(title), exactScore, stored, 0);
            }
            // Mask IDs without shifting excerpt offsets: other:slate is not a mention of "Slate".
            final String indexedText = text;
            String lower = REFERENCE.matcher(indexedText).replaceAll(id -> {
                if (id.group().startsWith(mod + ":")) {
                    put(id.group(), exactScore, stored, id.start());
                }
                return " ".repeat(id.end() - id.start());
            }).toLowerCase(Locale.ROOT);
            for (int i = 0; i < lower.length(); i++) {
                String name = names.longestAt(lower, i);
                if (name != null) {
                    put(mod + "#" + name, mentionScore, stored, i);
                    i += name.length() - 1;
                }
            }
        }

        private void addNames(String mod, Map<String, String> source, Map<String, String> target,
                NameNode names, boolean hasArticles) {
            for (var entry : source.entrySet()) {
                if (target.size() >= 100_000) break;
                if (entry.getKey() == null || entry.getValue() == null) continue;
                Matcher key = KEY.matcher(entry.getKey());
                if (!key.matches() || !key.group(1).equals(mod) || entry.getValue().length() > 128
                        || NON_NAME.matcher(entry.getKey()).find()) continue;
                String name = SharedMemoryPrivacyFilter.normalizeForInspection(entry.getValue());
                if (!LABEL.matcher(name).matches() || !name.equals(cleanAlias(name))) continue;
                target.put(entry.getKey(), name);
                if (hasArticles && name.length() >= 2) names.add(name.toLowerCase(Locale.ROOT));
            }
        }

        private void put(String key, int score, StoredArticle article, int at) {
            Match previous = matches.get(key);
            if (previous != null && previous.score() >= score) return;
            if (previous == null && matches.size() >= MAX_MATCHES) return;
            matches.put(key, new Match(score, article, at));
        }

        // Index deferred lang_info only after every mod's real guides, rebuilding one NameNode at a time.
        private void flushPendingLang() {
            if (pendingLang.isEmpty()) return;
            if (allArticles.size() < maxArticles && totalArticleBytes < maxTotalArticleBytes) {
                Set<String> wantedMods = new LinkedHashSet<>();
                for (PendingLang entry : pendingLang) wantedMods.add(entry.mod());
                Map<String, List<String>> namesByMod = new HashMap<>();
                collectNamesByMod(english, wantedMods, namesByMod);
                collectNamesByMod(chinese, wantedMods, namesByMod);
                String currentMod = null;
                NameNode currentNames = null;
                for (PendingLang entry : pendingLang) {
                    if (allArticles.size() >= maxArticles || totalArticleBytes >= maxTotalArticleBytes) break;
                    if (!entry.mod().equals(currentMod)) {
                        currentMod = entry.mod();
                        currentNames = new NameNode();
                        for (String n : namesByMod.getOrDefault(currentMod, List.of())) {
                            currentNames.add(n);
                        }
                    }
                    indexArticle(entry.mod(), entry.article(), currentNames, entry.indexSlug());
                }
            }
            pendingLang.clear();
            pendingLangBytes = 0;
        }

        private static void collectNamesByMod(
                Map<String, String> source, Set<String> wantedMods, Map<String, List<String>> out) {
            for (var entry : source.entrySet()) {
                String name = entry.getValue();
                if (name.length() < 2) continue;
                String k = entry.getKey();
                int firstDot = k.indexOf('.');
                int secondDot = firstDot < 0 ? -1 : k.indexOf('.', firstDot + 1);
                if (secondDot <= firstDot + 1) continue;
                String mod = k.substring(firstDot + 1, secondDot);
                if (wantedMods.contains(mod)) {
                    out.computeIfAbsent(mod, ignored -> new ArrayList<>()).add(name.toLowerCase(Locale.ROOT));
                }
            }
        }

        public LocalGuideIndex build() {
            flushPendingLang();
            Map<String, List<StoredArticle>> frozenByMod = new HashMap<>(articlesByMod.size());
            articlesByMod.forEach((k, v) -> frozenByMod.put(k, List.copyOf(v)));
            Map<String, Map<String, StoredArticle>> frozenByModAndId = new HashMap<>(articlesByModAndId.size());
            articlesByModAndId.forEach((k, v) -> frozenByModAndId.put(k, Map.copyOf(v)));

            Map<String, LinkedHashSet<String>> aliasBuilder = new HashMap<>();
            if (!english.isEmpty() && !chinese.isEmpty()) {
                for (var entry : chinese.entrySet()) {
                    String en = name(english, entry.getKey());
                    if (en.isEmpty()) continue;
                    String zhLow = entry.getValue().toLowerCase(Locale.ROOT);
                    String enLow = en.toLowerCase(Locale.ROOT);
                    if (zhLow.equals(enLow)) continue;
                    addAlias(aliasBuilder, zhLow, enLow);
                    addAlias(aliasBuilder, enLow, zhLow);
                }
            }
            Map<String, List<String>> frozenAliases = new HashMap<>(aliasBuilder.size());
            aliasBuilder.forEach((k, v) -> frozenAliases.put(k, List.copyOf(v)));
            return new LocalGuideIndex(
                    english, chinese, matches, allArticles, frozenByMod, frozenByModAndId, frozenAliases);
        }

        private static void addAlias(Map<String, LinkedHashSet<String>> map, String from, String to) {
            LinkedHashSet<String> set = map.computeIfAbsent(from, ignored -> new LinkedHashSet<>());
            if (set.size() < MAX_ALIASES_PER_NAME) set.add(to);
        }
    }

    // One temporary prefix tree per mod, rather than rescanning every article for every name.
    private static final class NameNode {
        private final Map<Character, NameNode> next = new HashMap<>();
        private String terminal;
        private int indexedChars;

        void add(String name) {
            // Bound transient trie memory even for large, deliberately disjoint translations.
            if (indexedChars + name.length() > 128 * 1024) return;
            indexedChars += name.length();
            NameNode node = this;
            for (int i = 0; i < name.length(); i++) {
                node = node.next.computeIfAbsent(name.charAt(i), ignored -> new NameNode());
            }
            node.terminal = name;
        }

        String longestAt(String text, int start) {
            if (start > 0 && word(text.charAt(start - 1)) && word(text.charAt(start))) return null;
            NameNode node = this;
            String longest = null;
            for (int i = start; i < text.length(); i++) {
                node = node.next.get(text.charAt(i));
                if (node == null) break;
                if (node.terminal != null && (i + 1 == text.length() || !word(text.charAt(i)) || !word(text.charAt(i + 1)))) {
                    longest = node.terminal;
                }
            }
            return longest;
        }

        private static boolean word(char c) {
            return c == '_' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9';
        }
    }
}
