package com.aria.companion.external;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure Java 21 RFC 9309-aligned {@code robots.txt} parser and path evaluator for Aria.
 *
 * <p>Evaluates {@code User-agent: aria} / {@code aria-companion} and {@code User-agent: *} groups
 * per RFC 9309 §2.2.1: if any specific Aria group is present, ONLY the specific group's rules
 * apply (ignoring {@code User-agent: *}, with empty {@code Disallow:} acting as explicit
 * allow-all). Within the active group, evaluates longest-prefix (and wildcard {@code *}/{@code $})
 * specificity matching with {@code Allow} winning ties, ignoring {@code #} comments.
 */
public final class RobotsTxtPolicy {

    private static final Set<String> SPECIFIC_AGENT_TOKENS = Set.of(
            "aria",
            "aria-companion",
            "wzy-782/aria-companion");

    private static final int MAX_PATTERN_LENGTH = 512;

    private RobotsTxtPolicy() {}

    public record Rule(boolean allow, String pattern, boolean specificAgent) {
        public Rule {
            pattern = pattern == null ? "" : pattern;
        }
    }

    public record Rules(List<Rule> rules) {
        public static final Rules ALLOW_ALL = new Rules(List.of());

        public Rules {
            rules = rules == null ? List.of() : List.copyOf(rules);
        }

        /**
         * Returns {@code true} if {@code pathAndQuery} is permitted under these parsed rules.
         * Defaults to allow when no rule matches; on equal pattern length, specific-agent rules
         * beat wildcard rules, and {@code Allow} beats {@code Disallow} per RFC 9309.
         */
        public boolean isPathAllowed(String pathAndQuery) {
            if (rules.isEmpty()) {
                return true;
            }
            String target = normalizePath(pathAndQuery);
            Rule bestMatch = null;
            for (Rule rule : rules) {
                if (!matchesPattern(target, rule.pattern())) {
                    continue;
                }
                if (bestMatch == null || isHigherPriority(rule, bestMatch)) {
                    bestMatch = rule;
                }
            }
            return bestMatch == null || bestMatch.allow();
        }
    }

    /**
     * Parses a raw {@code robots.txt} document into immutable {@link Rules} applicable to Aria.
     */
    public static Rules parse(String rawRobotsTxt) {
        if (rawRobotsTxt == null || rawRobotsTxt.isBlank()) {
            return Rules.ALLOW_ALL;
        }
        String text = rawRobotsTxt;
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }

        List<Rule> wildcardRules = new ArrayList<>();
        List<Rule> specificRules = new ArrayList<>();
        boolean hasSpecificGroup = false;
        boolean matchesWildcard = false;
        boolean matchesSpecific = false;
        boolean seenRulesInGroup = false;

        String[] lines = text.split("\\r\\n|\\n|\\r", -1);
        for (String rawLine : lines) {
            String line = stripComment(rawLine).trim();
            if (line.isEmpty()) {
                continue;
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String field = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(colon + 1).trim();

            if ("user-agent".equals(field)) {
                if (seenRulesInGroup) {
                    matchesWildcard = false;
                    matchesSpecific = false;
                    seenRulesInGroup = false;
                }
                String uaLower = value.toLowerCase(Locale.ROOT);
                if ("*".equals(uaLower)) {
                    matchesWildcard = true;
                } else if (matchesSpecificAgent(uaLower)) {
                    matchesSpecific = true;
                    hasSpecificGroup = true;
                }
            } else if ("disallow".equals(field) || "allow".equals(field)) {
                seenRulesInGroup = true;
                if (!matchesWildcard && !matchesSpecific) {
                    continue;
                }
                // Per RFC 9309 §2.2.2, empty Disallow: means nothing is disallowed (explicit allow-all
                // when no other Disallow rules exist in the selected group); empty Allow: is ignored.
                if (value.isEmpty() || value.length() > MAX_PATTERN_LENGTH) {
                    continue;
                }
                if (!value.startsWith("/") && !value.startsWith("*")) {
                    continue;
                }
                String normalizedPattern = normalizePercentEncoding(percentEncodeNonAscii(value));
                boolean allow = "allow".equals(field);
                if (matchesSpecific) {
                    specificRules.add(new Rule(allow, normalizedPattern, true));
                }
                if (matchesWildcard) {
                    wildcardRules.add(new Rule(allow, normalizedPattern, false));
                }
            }
        }
        List<Rule> effective = hasSpecificGroup ? specificRules : wildcardRules;
        return effective.isEmpty() ? Rules.ALLOW_ALL : new Rules(effective);
    }

    private static boolean isHigherPriority(Rule candidate, Rule current) {
        int candLen = candidate.pattern().length();
        int currLen = current.pattern().length();
        if (candLen != currLen) {
            return candLen > currLen;
        }
        if (candidate.specificAgent() != current.specificAgent()) {
            return candidate.specificAgent();
        }
        return candidate.allow() && !current.allow();
    }

    private static String stripComment(String line) {
        int hash = line.indexOf('#');
        return hash >= 0 ? line.substring(0, hash) : line;
    }

    private static boolean matchesSpecificAgent(String uaLower) {
        if (uaLower.isEmpty()) {
            return false;
        }
        int ws = 0;
        while (ws < uaLower.length() && !Character.isWhitespace(uaLower.charAt(ws))) {
            ws++;
        }
        String firstToken = uaLower.substring(0, ws);
        if (SPECIFIC_AGENT_TOKENS.contains(firstToken)) {
            return true;
        }
        if (firstToken.startsWith("wzy-782/aria-companion/")) {
            return true;
        }
        int slash = firstToken.indexOf('/');
        if (slash > 0) {
            String product = firstToken.substring(0, slash);
            return SPECIFIC_AGENT_TOKENS.contains(product);
        }
        return false;
    }

    private static String normalizePath(String pathAndQuery) {
        if (pathAndQuery == null || pathAndQuery.isEmpty()) {
            return "/";
        }
        String withSlash = pathAndQuery.startsWith("/") ? pathAndQuery : "/" + pathAndQuery;
        return normalizePercentEncoding(percentEncodeNonAscii(withSlash));
    }

    /**
     * UTF-8 percent-encodes raw non-ASCII characters ({@code >= 0x80}) identically to
     * {@link PinnedTlsHttpTransport} so unencoded paths like {@code /w/红石比较器} match
     * percent-encoded rules like {@code Disallow: /w/%E7%BA%A2%E7%9F%B3}.
     */
    private static String percentEncodeNonAscii(String input) {
        boolean hasNonAscii = false;
        for (int i = 0; i < input.length(); i++) {
            if (input.charAt(i) >= 0x80) {
                hasNonAscii = true;
                break;
            }
        }
        if (!hasNonAscii) {
            return input;
        }
        StringBuilder out = new StringBuilder(input.length() + 16);
        int i = 0;
        while (i < input.length()) {
            int cp = input.codePointAt(i);
            int charCount = Character.charCount(cp);
            if (cp < 0x80) {
                out.append((char) cp);
            } else {
                byte[] utf8 = input.substring(i, i + charCount).getBytes(StandardCharsets.UTF_8);
                for (byte b : utf8) {
                    int unsigned = b & 0xFF;
                    out.append('%')
                            .append(Character.toUpperCase(Character.forDigit((unsigned >>> 4) & 0xF, 16)))
                            .append(Character.toUpperCase(Character.forDigit(unsigned & 0xF, 16)));
                }
            }
            i += charCount;
        }
        return out.toString();
    }

    /**
     * Decodes percent-encoded RFC 3986 unreserved ASCII characters (A-Z, a-z, 0-9, '-', '.', '_',
     * '~') and uppercases remaining hex escapes per RFC 9309 §2.2.2 so {@code /%70rivate/x} matches
     * {@code Disallow: /private/} without altering reserved delimiters such as {@code %2F}.
     */
    private static String normalizePercentEncoding(String input) {
        if (input.indexOf('%') < 0) {
            return input;
        }
        StringBuilder out = new StringBuilder(input.length());
        int len = input.length();
        for (int i = 0; i < len; i++) {
            char c = input.charAt(i);
            if (c == '%' && i + 2 < len) {
                int hi = Character.digit(input.charAt(i + 1), 16);
                int lo = Character.digit(input.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    int code = (hi << 4) | lo;
                    if (isUnreservedAscii(code)) {
                        out.append((char) code);
                    } else {
                        out.append('%')
                                .append(Character.toUpperCase(input.charAt(i + 1)))
                                .append(Character.toUpperCase(input.charAt(i + 2)));
                    }
                    i += 2;
                    continue;
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    private static boolean isUnreservedAscii(int ch) {
        return (ch >= 'A' && ch <= 'Z')
                || (ch >= 'a' && ch <= 'z')
                || (ch >= '0' && ch <= '9')
                || ch == '-'
                || ch == '.'
                || ch == '_'
                || ch == '~';
    }

    /**
     * Linear-time, ReDoS-free prefix/wildcard/end-anchor matcher per RFC 9309 §2.2.3.
     */
    private static boolean matchesPattern(String path, String pattern) {
        if (pattern.isEmpty()) {
            return false;
        }
        boolean endAnchored = pattern.endsWith("$");
        String effectivePattern = endAnchored ? pattern.substring(0, pattern.length() - 1) : pattern;
        if (effectivePattern.indexOf('*') < 0) {
            return endAnchored ? path.equals(effectivePattern) : path.startsWith(effectivePattern);
        }
        return wildcardMatch(path, effectivePattern, endAnchored);
    }

    private static boolean wildcardMatch(String text, String pattern, boolean endAnchored) {
        int ti = 0;
        int pi = 0;
        int starIdx = -1;
        int matchIdx = 0;
        int tLen = text.length();
        int pLen = pattern.length();

        while (ti < tLen) {
            if (pi < pLen && pattern.charAt(pi) == '*') {
                starIdx = pi++;
                matchIdx = ti;
            } else if (pi < pLen && pattern.charAt(pi) == text.charAt(ti)) {
                pi++;
                ti++;
            } else if (starIdx != -1) {
                pi = starIdx + 1;
                ti = ++matchIdx;
            } else {
                // Non-anchored pattern matched completely as a prefix!
                return !endAnchored && pi == pLen;
            }
            if (!endAnchored && pi == pLen) {
                return true;
            }
        }
        while (pi < pLen && pattern.charAt(pi) == '*') {
            pi++;
        }
        return pi == pLen;
    }
}
