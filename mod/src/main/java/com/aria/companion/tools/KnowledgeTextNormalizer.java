package com.aria.companion.tools;

import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pure-Java normalization, tokenization (EN + CJK), untrusted text sanitization,
 * and component-matching helpers for local modpack indexing and question analysis.
 */
final class KnowledgeTextNormalizer {
    private static final Pattern SEPARATOR_PATTERN = Pattern.compile("[\\s_\\-/:.,'\"()\\[\\]{}#]+");

    private KnowledgeTextNormalizer() {}

    static String normalizeId(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    static String normalizeLookup(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String sanitized = sanitizeSingleLine(raw, 256).toLowerCase(Locale.ROOT);
        return SEPARATOR_PATTERN.matcher(sanitized).replaceAll(" ").trim();
    }

    static String sanitizeSingleLine(String raw, int maxLen) {
        if (raw == null || raw.isEmpty() || maxLen <= 0) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(raw.length(), maxLen));
        boolean prevSpace = false;
        int len = raw.length();
        for (int i = 0; i < len && out.length() < maxLen; i++) {
            char ch = raw.charAt(i);
            if (ch == '\u00A7') {
                if (i + 1 < len) {
                    i++;
                }
                continue;
            }
            if (isBidiOrUnsafeControl(ch)) {
                continue;
            }
            if (Character.isWhitespace(ch)) {
                if (!prevSpace && !out.isEmpty()) {
                    out.append(' ');
                    prevSpace = true;
                }
                continue;
            }
            out.append(ch);
            prevSpace = false;
        }
        return out.toString().trim();
    }

    private static boolean isBidiOrUnsafeControl(char ch) {
        if (ch < 0x20 || ch == 0x7F) {
            return ch != '\n' && ch != '\r' && ch != '\t';
        }
        return (ch >= 0x202A && ch <= 0x202E) || (ch >= 0x2066 && ch <= 0x2069);
    }

    /**
     * Generates inverted-index tokens supporting exact IDs, namespaces, paths,
     * snake_case / camelCase English words, and CJK unigrams/bigrams/runs.
     */
    static Set<String> indexTokens(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return Set.of();
        }
        String clean = sanitizeSingleLine(rawText, 256).toLowerCase(Locale.ROOT);
        if (clean.isEmpty()) {
            return Set.of();
        }
        LinkedHashSet<String> tokens = new LinkedHashSet<>();
        String normalized = normalizeLookup(clean);
        if (!normalized.isEmpty()) {
            tokens.add(normalized);
        }
        for (String part : SEPARATOR_PATTERN.split(clean)) {
            if (part.isEmpty()) {
                continue;
            }
            tokens.add(part);
            addCamelSplitTokens(part, tokens);
            addCjkRunTokens(part, tokens);
        }
        return Set.copyOf(tokens);
    }

    /**
     * Generates query lookup tokens prioritizing CJK multi-character grams when present
     * so inverted-index candidate lookup avoids noisy 1-character fan-out when possible.
     */
    static List<String> queryTokens(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return List.of();
        }
        String clean = sanitizeSingleLine(rawQuery, 200).toLowerCase(Locale.ROOT);
        if (clean.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> tokens = new LinkedHashSet<>();
        for (String part : SEPARATOR_PATTERN.split(clean)) {
            if (part.isEmpty()) {
                continue;
            }
            addCjkQueryTokens(part, tokens);
        }
        if (tokens.isEmpty()) {
            String norm = normalizeLookup(clean);
            if (!norm.isEmpty()) {
                tokens.add(norm);
            }
        }
        return List.copyOf(tokens);
    }

    private static void addCamelSplitTokens(String part, Set<String> out) {
        if (part.length() <= 1) {
            return;
        }
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < part.length(); i++) {
            char ch = part.charAt(i);
            if (isCjk(ch)) {
                if (!current.isEmpty()) {
                    out.add(current.toString());
                    current.setLength(0);
                }
                continue;
            }
            current.append(ch);
        }
        if (!current.isEmpty()) {
            out.add(current.toString());
        }
    }

    private static void addCjkRunTokens(String part, Set<String> out) {
        StringBuilder run = new StringBuilder();
        for (int i = 0; i < part.length(); i++) {
            char ch = part.charAt(i);
            if (isCjk(ch)) {
                run.append(ch);
            } else if (!run.isEmpty()) {
                emitCjkNgrams(run.toString(), out);
                run.setLength(0);
            }
        }
        if (!run.isEmpty()) {
            emitCjkNgrams(run.toString(), out);
        }
    }

    private static void emitCjkNgrams(String run, Set<String> out) {
        out.add(run);
        int len = run.length();
        for (int i = 0; i < len; i++) {
            out.add(run.substring(i, i + 1));
            if (i + 2 <= len) {
                out.add(run.substring(i, i + 2));
            }
            if (i + 3 <= len) {
                out.add(run.substring(i, i + 3));
            }
        }
    }

    private static void addCjkQueryTokens(String part, Set<String> out) {
        StringBuilder asciiRun = new StringBuilder();
        StringBuilder cjkRun = new StringBuilder();
        for (int i = 0; i < part.length(); i++) {
            char ch = part.charAt(i);
            if (isCjk(ch)) {
                if (!asciiRun.isEmpty()) {
                    out.add(asciiRun.toString());
                    asciiRun.setLength(0);
                }
                cjkRun.append(ch);
            } else {
                if (!cjkRun.isEmpty()) {
                    emitCjkQueryNgrams(cjkRun.toString(), out);
                    cjkRun.setLength(0);
                }
                asciiRun.append(ch);
            }
        }
        if (!asciiRun.isEmpty()) {
            out.add(asciiRun.toString());
        }
        if (!cjkRun.isEmpty()) {
            emitCjkQueryNgrams(cjkRun.toString(), out);
        }
    }

    private static void emitCjkQueryNgrams(String run, Set<String> out) {
        int len = run.length();
        if (len == 1) {
            out.add(run);
            return;
        }
        out.add(run);
        for (int i = 0; i + 2 <= len; i++) {
            out.add(run.substring(i, i + 2));
        }
    }

    static boolean isCjk(char ch) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(ch);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_B
                || block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS
                || block == Character.UnicodeBlock.HIRAGANA
                || block == Character.UnicodeBlock.KATAKANA
                || block == Character.UnicodeBlock.HANGUL_SYLLABLES;
    }

    static int scoreItemMatch(String rawQuery, ItemIdentity item) {
        if (item == null || rawQuery == null || rawQuery.isBlank()) {
            return 0;
        }
        String qRaw = sanitizeSingleLine(rawQuery, 200).toLowerCase(Locale.ROOT);
        String qNorm = normalizeLookup(qRaw);
        String qTag = qRaw.startsWith("#") ? ItemIdentity.normalizeTagId(qRaw) : "";

        String id = item.itemId();
        String path = item.path();
        String ns = item.namespace();
        String name = sanitizeSingleLine(item.displayName(), 200).toLowerCase(Locale.ROOT);
        String nameNorm = normalizeLookup(name);
        String pathNorm = normalizeLookup(path);

        if (!qTag.isEmpty()) {
            return item.tags().contains(qTag) ? 850 : 0;
        }
        if (id.equals(qRaw)) {
            return 1000;
        }
        if ((!name.isEmpty() && name.equals(qRaw)) || (!nameNorm.isEmpty() && nameNorm.equals(qNorm))) {
            return 920;
        }
        if (path.equals(qRaw) || (!pathNorm.isEmpty() && pathNorm.equals(qNorm))) {
            return 880;
        }
        if (!name.isEmpty() && name.startsWith(qRaw)) {
            return 760;
        }
        if ((!name.isEmpty() && name.contains(qRaw)) || (!nameNorm.isEmpty() && !qNorm.isEmpty() && nameNorm.contains(qNorm))) {
            return 700;
        }
        if (id.contains(qRaw) || (!pathNorm.isEmpty() && !qNorm.isEmpty() && pathNorm.contains(qNorm))) {
            return 620;
        }
        if (ns.equals(qRaw)) {
            return 450;
        }

        List<String> qToks = queryTokens(qRaw);
        if (!qToks.isEmpty()) {
            String combined = nameNorm + " " + pathNorm + " " + ns;
            int hits = 0;
            for (String tok : qToks) {
                if (combined.contains(tok)) {
                    hits++;
                }
            }
            if (hits == qToks.size()) {
                return 540;
            }
            if (hits > 0 && hits * 2 >= qToks.size()) {
                return 320 + hits;
            }
        }

        for (String tag : item.tags()) {
            if (tag.equals(qRaw) || (!qNorm.isEmpty() && normalizeLookup(tag).contains(qNorm))) {
                return 260;
            }
        }
        return 0;
    }

    static boolean matchesRequiredComponents(Map<String, Object> required, ItemStackData stack) {
        if (required == null || required.isEmpty()) {
            return true;
        }
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        Map<String, Object> actual = stack.components();
        for (Map.Entry<String, Object> req : required.entrySet()) {
            String key = req.getKey();
            if (key == null) {
                continue;
            }
            Object expectedVal = req.getValue();
            if ("enchantments".equalsIgnoreCase(key) && expectedVal instanceof List<?> reqEnch) {
                if (!stack.enchantments().containsAll(toStringList(reqEnch))) {
                    return false;
                }
                continue;
            }
            Object actualVal = actual.get(key);
            if (!valueMatches(expectedVal, actualVal)) {
                return false;
            }
        }
        return true;
    }

    static boolean valueMatches(Object expected, Object actual) {
        if (expected == null) {
            return actual == null;
        }
        if (actual == null) {
            return false;
        }
        if (expected instanceof Map<?, ?> expMap && actual instanceof Map<?, ?> actMap) {
            for (Map.Entry<?, ?> entry : expMap.entrySet()) {
                if (entry.getKey() == null) {
                    continue;
                }
                String k = String.valueOf(entry.getKey());
                if (!actMap.containsKey(k) || !valueMatches(entry.getValue(), actMap.get(k))) {
                    return false;
                }
            }
            return true;
        }
        if (expected instanceof List<?> expList && actual instanceof List<?> actList) {
            if (expList.size() != actList.size()) {
                return false;
            }
            for (int i = 0; i < expList.size(); i++) {
                if (!valueMatches(expList.get(i), actList.get(i))) {
                    return false;
                }
            }
            return true;
        }
        if (expected instanceof Number expNum && actual instanceof Number actNum) {
            return Double.compare(expNum.doubleValue(), actNum.doubleValue()) == 0;
        }
        if (expected instanceof String expStr && actual instanceof String actStr) {
            return expStr.trim().equalsIgnoreCase(actStr.trim());
        }
        return Objects.equals(expected, actual);
    }

    static String formatComponentBrief(Map<String, Object> components) {
        if (components == null || components.isEmpty()) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Object> entry : components.entrySet()) {
            if (parts.size() >= 3) {
                break;
            }
            String k = sanitizeSingleLine(entry.getKey(), 32);
            String v = sanitizeSingleLine(String.valueOf(entry.getValue()), 48);
            if (!k.isEmpty()) {
                parts.add(k + "=" + v);
            }
        }
        return parts.isEmpty() ? "" : "[" + String.join(", ", parts) + "]";
    }

    private static List<String> toStringList(List<?> raw) {
        List<String> out = new ArrayList<>(raw.size());
        for (Object item : raw) {
            if (item != null) {
                out.add(String.valueOf(item));
            }
        }
        return out;
    }
}
