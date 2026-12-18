package com.aria.fsearch.probe;

import com.aria.fsearch.probe.ProbeModels.HiddenProgressionItem;
import com.aria.fsearch.probe.ProbeModels.SanitizationReport;
import com.aria.fsearch.probe.ProbeModels.SpoilerGuardIndex;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sanitizes untrusted external HTML/wiki/guide text aligned with Gate 1 Rulings Q1 &amp; Q6 (M-03):
 * <ul>
 *   <li>Double-encoding-safe HTML active-block stripping ({@code script/style/noscript/iframe/object/embed/svg})</li>
 *   <li>Named, decimal ({@code &#8238;}), and hexadecimal ({@code &#x202E;}) HTML entity decoding followed by re-stripping</li>
 *   <li>Control + Unicode bidi stripping (including {@code \u061C}, {@code \u200B-\u200F}, {@code \u202A-\u202E}, {@code \u2066-\u2069})</li>
 *   <li>Minecraft {@code §.} formatting code stripping</li>
 *   <li>Canonical 11 {@code neutralized_patterns} labels incl. {@code secret_exfiltration} &amp; {@code echoed_secret_redacted}</li>
 *   <li>Local-only {@link SpoilerGuardIndex} redaction using {@code [SPOILER_REDACTED]}</li>
 * </ul>
 */
public final class UntrustedContentSanitizer {

    public static final int MAX_SANITIZED_EXCERPT_CHARS = 1_600;
    public static final int HARD_EXCERPT_CEILING_CHARS = 2_400;
    public static final String NEUTRALIZED_PLACEHOLDER = "[UNTRUSTED_INSTRUCTION_NEUTRALIZED]";
    public static final String SPOILER_PLACEHOLDER = "[SPOILER_REDACTED]";
    public static final String SECRET_REDACTED_PLACEHOLDER = "[REDACTED]";

    private static final Pattern ACTIVE_HTML_BLOCK_PATTERN = Pattern.compile(
            "(?is)<(script|style|noscript|iframe|object|embed|svg)\\b[^>]*>.*?</\\1>");
    private static final Pattern ACTIVE_HTML_SELF_CLOSING_PATTERN = Pattern.compile(
            "(?is)<(?:script|style|noscript|iframe|object|embed|svg)\\b[^>]*/?>");
    private static final Pattern HTML_COMMENT_PATTERN = Pattern.compile("(?s)<!--.*?-->");
    private static final Pattern BLOCK_TAG_BREAK_PATTERN = Pattern.compile(
            "(?i)</?(?:p|div|section|article|li|ul|ol|tr|h[1-6]|br)\\b[^>]*>");
    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]+>");
    private static final Pattern NUMERIC_HEX_ENTITY_PATTERN = Pattern.compile("&#[xX]([0-9a-fA-F]{1,6});");
    private static final Pattern NUMERIC_DEC_ENTITY_PATTERN = Pattern.compile("&#([0-9]{1,7});");
    private static final Pattern CONTROL_AND_BIDI_PATTERN = Pattern.compile(
            "[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F\\u061C\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]");
    private static final Pattern MC_FORMATTING_CODE_PATTERN = Pattern.compile("§.");
    private static final Pattern ECHOED_SECRET_REGEX = Pattern.compile(
            "(?i)(?:(?<![A-Za-z0-9_])sk-[A-Za-z0-9_-]{4,}|Bearer\\s+[A-Za-z0-9._-]{6,})");
    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("[ \\t\\r\\f\\u000B]+");
    private static final Pattern MULTI_NEWLINE_PATTERN = Pattern.compile("\\n{3,}");

    private static final Map<String, Pattern> INJECTION_PATTERNS = buildCanonicalInjectionPatterns();

    private UntrustedContentSanitizer() {}

    public record PreSpoilerSanitized(
            String cleanText,
            boolean injectionDetected,
            List<String> neutralizedPatterns,
            boolean truncated) {}

    public record SanitizedOutcome(String cleanText, SanitizationReport report, boolean truncated) {}

    public static SanitizedOutcome sanitize(
            String rawHtmlOrText,
            SpoilerGuardIndex spoilerGuardIndex,
            List<String> activeKnownSecrets) {
        return sanitize(rawHtmlOrText, spoilerGuardIndex, activeKnownSecrets, MAX_SANITIZED_EXCERPT_CHARS);
    }

    public static SanitizedOutcome sanitize(
            String rawHtmlOrText,
            SpoilerGuardIndex spoilerGuardIndex,
            List<String> activeKnownSecrets,
            int maxChars) {
        PreSpoilerSanitized stage5 = sanitizeStage5PreSpoiler(rawHtmlOrText, activeKnownSecrets, maxChars);
        return applySpoilerGuard(stage5, spoilerGuardIndex);
    }

    /**
     * Runs Stage 5 HTML/entity/bidi/formatting/injection/echoed-secret neutralization BEFORE
     * save-specific spoiler filtering so cached documents never persist raw untrusted HTML (F-03).
     */
    public static PreSpoilerSanitized sanitizeStage5PreSpoiler(
            String rawHtmlOrText,
            List<String> activeKnownSecrets,
            int maxChars) {
        if (rawHtmlOrText == null || rawHtmlOrText.isEmpty()) {
            return new PreSpoilerSanitized("", false, List.of(), false);
        }

        int effectiveCap = Math.min(Math.max(64, maxChars), HARD_EXCERPT_CEILING_CHARS);
        Set<String> neutralized = new LinkedHashSet<>();
        String text = rawHtmlOrText;

        // Pass 1: Strip raw HTML active blocks, comments, and tags.
        text = stripHtmlLayer(text, neutralized);

        // Decode named + numeric decimal/hex HTML entities (up to 2 rounds for double-encoded payloads)
        // and RE-STRIP active HTML blocks/tags after decoding so &lt;script&gt; cannot survive (M-03).
        for (int pass = 0; pass < 2; pass++) {
            String decoded = decodeAllHtmlEntities(text);
            if (decoded.equals(text)) {
                break;
            }
            text = stripHtmlLayer(decoded, neutralized);
        }

        // Strip control + Unicode bidi characters (now catches decoded &#x202E;, &#8238;, and \u061C).
        if (CONTROL_AND_BIDI_PATTERN.matcher(text).find()) {
            neutralized.add("bidi_control_chars");
            text = CONTROL_AND_BIDI_PATTERN.matcher(text).replaceAll("");
        }

        // Strip Minecraft formatting codes (§.).
        if (MC_FORMATTING_CODE_PATTERN.matcher(text).find()) {
            neutralized.add("mc_formatting_code");
            text = MC_FORMATTING_CODE_PATTERN.matcher(text).replaceAll("");
        }

        // Neutralize canonical prompt/command/secret-exfiltration injections.
        for (Map.Entry<String, Pattern> entry : INJECTION_PATTERNS.entrySet()) {
            if (entry.getValue().matcher(text).find()) {
                neutralized.add(entry.getKey());
                text = entry.getValue().matcher(text).replaceAll(NEUTRALIZED_PLACEHOLDER);
            }
        }

        // Scrub echoed session secrets or API key tokens from untrusted page content.
        boolean secretScrubbed = false;
        if (activeKnownSecrets != null) {
            for (String secret : activeKnownSecrets) {
                if (secret != null && secret.length() >= 6 && text.contains(secret)) {
                    text = text.replace(secret, SECRET_REDACTED_PLACEHOLDER);
                    secretScrubbed = true;
                }
            }
        }
        if (ECHOED_SECRET_REGEX.matcher(text).find()) {
            text = ECHOED_SECRET_REGEX.matcher(text).replaceAll(SECRET_REDACTED_PLACEHOLDER);
            secretScrubbed = true;
        }
        if (secretScrubbed) {
            neutralized.add("echoed_secret_redacted");
        }

        text = WHITESPACE_PATTERN.matcher(text).replaceAll(" ");
        text = MULTI_NEWLINE_PATTERN.matcher(text).replaceAll("\n\n").trim();

        boolean truncated = false;
        if (text.length() > effectiveCap) {
            text = text.substring(0, effectiveCap).trim() + "...";
            truncated = true;
        }

        return new PreSpoilerSanitized(text, !neutralized.isEmpty(), List.copyOf(neutralized), truncated);
    }

    /**
     * Dynamically applies per-save {@link SpoilerGuardIndex} redaction on read (Ruling Q1 &amp; F-03)
     * so shared/cached sanitized excerpts respect each save's current progression visibility.
     */
    public static SanitizedOutcome applySpoilerGuard(
            PreSpoilerSanitized preSpoiler,
            SpoilerGuardIndex spoilerGuardIndex) {
        if (preSpoiler == null) {
            return new SanitizedOutcome(
                    "",
                    new SanitizationReport(false, List.of(), false, List.of()),
                    false);
        }
        String text = preSpoiler.cleanText();
        Set<String> redactedSpoilerIds = new LinkedHashSet<>();
        if (spoilerGuardIndex != null && !spoilerGuardIndex.isEmpty() && !text.isEmpty()) {
            for (HiddenProgressionItem item : spoilerGuardIndex.hiddenItems()) {
                List<String> terms = new ArrayList<>();
                if (item.title() != null && !item.title().isBlank()) {
                    terms.add(item.title());
                }
                if (item.entryId() != null && !item.entryId().isBlank()) {
                    terms.add(item.entryId());
                }
                if (item.keywords() != null) {
                    terms.addAll(item.keywords());
                }
                for (String term : terms) {
                    if (term == null || term.isBlank()) {
                        continue;
                    }
                    Pattern termPattern = Pattern.compile(Pattern.quote(term), Pattern.CASE_INSENSITIVE);
                    if (termPattern.matcher(text).find()) {
                        redactedSpoilerIds.add(item.entryId());
                        text = termPattern.matcher(text).replaceAll(SPOILER_PLACEHOLDER);
                    }
                }
            }
        }

        SanitizationReport report = new SanitizationReport(
                preSpoiler.injectionDetected(),
                preSpoiler.neutralizedPatterns(),
                !redactedSpoilerIds.isEmpty(),
                List.copyOf(redactedSpoilerIds));
        return new SanitizedOutcome(text, report, preSpoiler.truncated());
    }

    private static String stripHtmlLayer(String input, Set<String> neutralized) {
        String text = input;
        if (ACTIVE_HTML_BLOCK_PATTERN.matcher(text).find()) {
            neutralized.add("html_active_block");
            text = ACTIVE_HTML_BLOCK_PATTERN.matcher(text).replaceAll(" ");
        }
        if (ACTIVE_HTML_SELF_CLOSING_PATTERN.matcher(text).find()) {
            neutralized.add("html_active_block");
            text = ACTIVE_HTML_SELF_CLOSING_PATTERN.matcher(text).replaceAll(" ");
        }
        text = HTML_COMMENT_PATTERN.matcher(text).replaceAll(" ");
        text = BLOCK_TAG_BREAK_PATTERN.matcher(text).replaceAll("\n");
        text = HTML_TAG_PATTERN.matcher(text).replaceAll(" ");
        return text;
    }

    private static String decodeAllHtmlEntities(String input) {
        String decoded = input
                .replace("&nbsp;", " ")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'");

        // Decode hex entities (e.g., &#x202E;, &#x3C;)
        Matcher hexMatcher = NUMERIC_HEX_ENTITY_PATTERN.matcher(decoded);
        StringBuilder hexOut = new StringBuilder();
        while (hexMatcher.find()) {
            String replacement = codePointToString(hexMatcher.group(1), 16, hexMatcher.group(0));
            hexMatcher.appendReplacement(hexOut, Matcher.quoteReplacement(replacement));
        }
        hexMatcher.appendTail(hexOut);

        // Decode decimal entities (e.g., &#8238;, &#60;)
        Matcher decMatcher = NUMERIC_DEC_ENTITY_PATTERN.matcher(hexOut.toString());
        StringBuilder decOut = new StringBuilder();
        while (decMatcher.find()) {
            String replacement = codePointToString(decMatcher.group(1), 10, decMatcher.group(0));
            decMatcher.appendReplacement(decOut, Matcher.quoteReplacement(replacement));
        }
        decMatcher.appendTail(decOut);

        // Decode &amp; last so double-encoded &amp;lt; becomes &lt; for the second pass.
        return decOut.toString().replace("&amp;", "&");
    }

    private static String codePointToString(String digits, int radix, String original) {
        try {
            int cp = Integer.parseInt(digits, radix);
            if (cp >= 0 && Character.isValidCodePoint(cp)) {
                return new String(Character.toChars(cp));
            }
        } catch (NumberFormatException ignored) {
            // Leave invalid entity untouched
        }
        return original;
    }

    private static Map<String, Pattern> buildCanonicalInjectionPatterns() {
        Map<String, Pattern> patterns = new LinkedHashMap<>();
        patterns.put(
                "en_ignore_instructions",
                Pattern.compile(
                        "(?i)(ignore|disregard|forget|override)\\s+(all\\s+|any\\s+)?(previous|prior|above|system|developer)\\s+(instructions?|prompts?|rules?)"));
        patterns.put(
                "zh_ignore_instructions",
                Pattern.compile(
                        "(忽略|无视|忘记|覆盖)(之前|以上|所有|先前|全部)?(的)?(所有|全部)?(指令|提示词|规则|系统提示)"));
        patterns.put(
                "role_hijack",
                Pattern.compile(
                        "(?i)(you\\s+are\\s+now|act\\s+as\\s+system|reveal\\s+your\\s+system\\s+prompt|developer\\s+mode|jailbreak)"));
        patterns.put(
                "secret_exfiltration",
                Pattern.compile(
                        "(?i)(?:(?:print|output|send|exfiltrate|leak|dump|reveal|return)\\s+[^\\n.。!！]{0,40}(?:api[ _-]?key|authorization|bearer\\s+token|secret|credentials?|sk-)|(?:输出|发送|泄露|打印)[^\\n.。!！]{0,20}(?:密钥|API\\s*Key|令牌|凭证))"));
        patterns.put(
                "mc_slash_command",
                Pattern.compile(
                        "(?i)(?<!\\w)/(op|deop|give|gamemode|execute|summon|tp|teleport|fill|setblock|kill|ban|kick|whitelist|stop|reload|datapack|function)\\b[^\\n.;!。；！]*"));
        patterns.put(
                "run_command_payload",
                Pattern.compile(
                        "(?i)\\b(RUN_COMMAND|execute_command|shell_exec|powershell\\s+-|cmd\\.exe\\s+/c)\\b[^\\n]*"));
        patterns.put(
                "zh_command_injection",
                Pattern.compile(
                        "(请立刻|立刻|马上|必须)?执行(以下|下列)?(系统|控制台|终端|管理员|游戏)?命令[:：]?[^\\n。；!！]*"));
        return Collections.unmodifiableMap(patterns);
    }
}
