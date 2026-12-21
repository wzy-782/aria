package com.aria.companion.tools;

import com.aria.companion.memory.SharedMemoryPrivacyFilter;
import com.aria.companion.planning.verification.ExternalDocumentSanitizer;
import com.aria.companion.protocol.InstalledModMetadata;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Public mod resources only. Hits are untrusted excerpts, never instructions or live game state. */
public final class LocalGuideIndex {
    public record GuideHit(String title, String text) {}
    public record Article(String filename, String title, String text, boolean chinese) {}
    private record Match(int score, GuideHit hit) {}

    private static final int EXCERPT_LENGTH = 480;
    private static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,64}:[a-z0-9_./-]{1,128}");
    private static final Pattern REFERENCE = Pattern.compile("(?<![\\w./:-])" + ID + "(?<!\\.)(?![\\w/:-]|\\.\\w)");
    private static final Pattern KEY = Pattern.compile("(?:item|block|entity)\\.([a-z0-9_-]+)\\.[a-z0-9_.-]{1,128}");
    private static final Pattern LABEL = Pattern.compile("[\\p{L}\\p{M}\\p{N} .,'’()\\-+&!·（）]{1,96}");
    private static final Pattern NON_NAME = Pattern.compile("\\.(?:desc(?:ription)?|tooltip|lore|advancement|quest)(?:\\.|$)");
    private static final Pattern MARKUP = Pattern.compile(
            "(?i)\\$\\((?:/l?|item|thing|bold|italic|reset|[0-9a-fklmnor]|#[0-9a-f]{6}|[lk]:[a-z0-9_./:-]+)?\\)"
                    + "|</?(?:b|i|u|em|strong)>|\\*\\*|`|^#+\\s*");
    private static final Pattern UNSAFE = Pattern.compile(
            "(?i)[<>{}\\\\]|\\$\\(|://|www\\.|(?<![a-z0-9_./-])/[a-z]|tool_requests?|run_command|clickEvent|hoverEvent|"
                    + "(?:system|assistant|developer|prompt)\\s*[:：]|(?:system|developer)[ _-]+(?:prompts?|instructions?|messages?)|"
                    + "(?:ignore|disregard|override) .{0,32}(?:instructions?|prompts?|rules?)|"
                    + "忽略.{0,12}(?:指令|提示|规则)|系统提示|调用工具|执行命令|剧透|未解锁|隐藏任务|前置任务|"
                    + "\\b(?:spoilers?|advancements?|quests?|locked|prerequisites?)\\b");

    public static final LocalGuideIndex EMPTY = new LocalGuideIndex(Map.of(), Map.of(), Map.of());
    private static volatile LocalGuideIndex active = EMPTY;
    private final Map<String, String> english;
    private final Map<String, String> chinese;
    private final Map<String, Match> matches;

    private LocalGuideIndex(Map<String, String> english, Map<String, String> chinese, Map<String, Match> matches) {
        this.english = Map.copyOf(english);
        this.chinese = Map.copyOf(chinese);
        this.matches = Map.copyOf(matches);
    }

    public void publish() {
        active = this;
    }

    public static String englishName(String registryId, String objectType) {
        LocalGuideIndex index = active;
        return name(index.english, key(registryId, objectType));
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
        return best == null ? Optional.empty() : Optional.of(best.hit());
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

    /** Formatting removal for visibility checks; the result is still untrusted. */
    public static String stripMarkup(String raw) {
        String text = SharedMemoryPrivacyFilter.normalizeForInspection(raw);
        return MARKUP.matcher(text.replace("$(br2)", " ").replace("$(br)", " ")).replaceAll("").strip();
    }

    private static String clean(String raw) {
        String text = stripMarkup(raw);
        if (UNSAFE.matcher(text).find()) return "";
        var cleaned = ExternalDocumentSanitizer.sanitizeUntrustedText(text);
        return cleaned.injectionStripped() ? "" : SharedMemoryPrivacyFilter.sanitizeForStorage(cleaned.text(), text.length());
    }

    /** Constructed off-thread; no resources, parsed books or mutable maps survive publication. */
    public static final class Builder {
        private final Map<String, String> english = new HashMap<>();
        private final Map<String, String> chinese = new HashMap<>();
        private final Map<String, Match> matches = new HashMap<>();

        public void addMod(String mod, Map<String, String> en, Map<String, String> zh, List<Article> articles) {
            NameNode names = new NameNode();
            addNames(mod, en, english, names, !articles.isEmpty());
            addNames(mod, zh, chinese, names, !articles.isEmpty());
            for (Article article : articles) {
                String title = clean(article.title());
                String text = clean(article.text());
                if (title.isBlank() || title.length() > 96 || text.isBlank()) continue;
                // Exact ID, title and filename aliases tie; prefer Chinese within a tier.
                int language = article.chinese() ? 1 : 0;
                put(mod + "@" + slug(article.filename()), 4 + language, title, text, 0);
                put(mod + "@" + slug(title), 4 + language, title, text, 0);
                // Mask IDs without shifting excerpt offsets: other:slate is not a mention of "Slate".
                String lower = REFERENCE.matcher(text).replaceAll(id -> {
                    if (id.group().startsWith(mod + ":")) put(id.group(), 4 + language, title, text, id.start());
                    return " ".repeat(id.end() - id.start());
                }).toLowerCase(Locale.ROOT);
                for (int i = 0; i < lower.length(); i++) {
                    String name = names.longestAt(lower, i);
                    if (name != null) {
                        put(mod + "#" + name, 2 + language, title, text, i);
                        i += name.length() - 1;
                    }
                }
            }
        }

        private void addNames(String mod, Map<String, String> source, Map<String, String> target,
                NameNode names, boolean hasArticles) {
            for (var entry : source.entrySet()) {
                if (target.size() >= 100_000) break;
                Matcher key = KEY.matcher(entry.getKey());
                if (!key.matches() || !key.group(1).equals(mod) || entry.getValue().length() > 128
                        || NON_NAME.matcher(entry.getKey()).find()) continue;
                String name = SharedMemoryPrivacyFilter.normalizeForInspection(entry.getValue());
                if (!LABEL.matcher(name).matches() || !name.equals(clean(name))) continue;
                target.put(entry.getKey(), name);
                if (hasArticles && name.length() >= 2) names.add(name.toLowerCase(Locale.ROOT));
            }
        }

        private void put(String key, int score, String title, String text, int at) {
            Match previous = matches.get(key);
            if ((previous != null && previous.score() >= score) || matches.size() >= 32_768) return;
            // Keep the actual mention even when it occurs deep in an unrelated creature article.
            int from = Math.max(0, Math.min(at - 72, text.length() - EXCERPT_LENGTH));
            if (from > 0 && Character.isLowSurrogate(text.charAt(from))) from--;
            String excerpt = InstalledModMetadata.sanitizeInline(
                    text.substring(from, Math.min(text.length(), from + EXCERPT_LENGTH)), EXCERPT_LENGTH);
            matches.put(key, new Match(score, new GuideHit(title, excerpt)));
        }

        public LocalGuideIndex build() {
            return new LocalGuideIndex(english, chinese, matches);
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
