package com.aria.companion.external;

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
                } else if (SPECIFIC_AGENT_TOKENS.contains(uaLower)) {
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
                boolean allow = "allow".equals(field);
                if (matchesSpecific) {
                    specificRules.add(new Rule(allow, value, true));
                }
                if (matchesWildcard) {
                    wildcardRules.add(new Rule(allow, value, false));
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

    private static String normalizePath(String pathAndQuery) {
        if (pathAndQuery == null || pathAndQuery.isEmpty()) {
            return "/";
        }
        return pathAndQuery.startsWith("/") ? pathAndQuery : "/" + pathAndQuery;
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
