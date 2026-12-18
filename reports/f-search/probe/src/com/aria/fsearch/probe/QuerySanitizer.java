package com.aria.fsearch.probe;

import com.aria.fsearch.probe.ProbeModels.HiddenProgressionItem;
import com.aria.fsearch.probe.ProbeModels.InstalledMod;
import com.aria.fsearch.probe.ProbeModels.PrivateContext;
import com.aria.fsearch.probe.ProbeModels.SanitizedQuery;
import com.aria.fsearch.probe.ProbeModels.TurnInput;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Allowlist-first outbound search query builder with fail-closed Layer-2 leak auditing (M-05, Q6).
 *
 * <p>NEVER forwards raw player chat text, private chat history, player identifiers, save/session IDs,
 * world coordinates (X/Y/Z/dimension), seeds, API keys, full backpack inventory, hidden progression,
 * or unopened loot containers. Enforces {@code MAX_QUERY_CHARS = 120} and fails closed (returning
 * {@link SanitizeResult#blocked}) instead of throwing unchecked exceptions if Layer 2 detects any leak.
 */
public final class QuerySanitizer {

    public static final int MAX_QUERY_CHARS = 120;

    private static final Pattern SAFE_IDENTIFIER = Pattern.compile("^[a-z0-9_.-]{1,64}$");
    private static final Pattern SAFE_VERSION = Pattern.compile("^[A-Za-z0-9_.+-]{1,32}$");
    private static final Pattern PRIVATE_LEAK_PATTERNS = Pattern.compile(
            "(?i)(?:sk-[A-Za-z0-9_-]{4,}|Bearer\\s+\\S+|"
                    + "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|"
                    + "\\b(?:save|sess|session)-[A-Za-z0-9_-]{3,}\\b|"
                    + "\\(\\s*-?\\d+\\s*,\\s*-?\\d+\\s*,\\s*-?\\d+\\s*\\)|"
                    + "(?:/home/|/Users/|/root/|\\.minecraft/saves/)|"
                    + "[A-Za-z]:\\\\[^\\s\"']+)");
    private static final Pattern BACKPACK_ITEM_ID = Pattern.compile("([a-z0-9_.-]+:[a-z0-9_./-]+)");
    private static final Pattern CHAT_CJK_RUN = Pattern.compile("[\\u4e00-\\u9fff]{4,}");

    private QuerySanitizer() {}

    public record SanitizeResult(boolean safe, SanitizedQuery query, List<String> blockedLeakReasons) {
        public static SanitizeResult allow(SanitizedQuery query) {
            return new SanitizeResult(true, query, List.of());
        }

        public static SanitizeResult blocked(List<String> reasons) {
            return new SanitizeResult(false, null, List.copyOf(reasons));
        }
    }

    public static SanitizeResult buildAllowlistedQuery(TurnInput turn) {
        String resolvedSubject = turn.localJ3Evidence() != null
                ? turn.localJ3Evidence().resolvedSubjectId()
                : "";

        String modId = extractNamespace(resolvedSubject);
        String itemPath = extractPath(resolvedSubject);

        if (modId.isEmpty() && turn.installedMods() != null && !turn.installedMods().isEmpty()) {
            modId = sanitizeIdentifier(turn.installedMods().get(0).modId());
        }

        String modVersion = resolveModVersion(modId, turn.installedMods());
        String mcVersion = sanitizeVersion(turn.runtime().mcVersion());
        String loader = sanitizeIdentifier(turn.runtime().loader());

        // Strictly allowlisted public gameplay mechanic taxonomy (NEVER raw freeform chat).
        LinkedHashSet<String> publicTopicTokens = new LinkedHashSet<>();
        if (turn.localJ3Evidence() != null && turn.localJ3Evidence().unsupportedMechanicsNotes() != null) {
            for (String note : turn.localJ3Evidence().unsupportedMechanicsNotes()) {
                String lower = note.toLowerCase(Locale.ROOT);
                if (lower.contains("energy_fe") || lower.contains("fe power")) {
                    publicTopicTokens.add("FE power");
                }
                if (lower.contains("infuse_type") || lower.contains("infusion")) {
                    publicTopicTokens.add("infusion");
                }
                if (lower.contains("side_io") || lower.contains("side configuration")) {
                    publicTopicTokens.add("side config");
                }
                if (lower.contains("multiblock")) {
                    publicTopicTokens.add("multiblock");
                }
                if (lower.contains("fluid")) {
                    publicTopicTokens.add("fluid");
                }
            }
        }
        String rawMsg = turn.rawMessage() == null ? "" : turn.rawMessage();
        if ((rawMsg.contains("通电") || rawMsg.toLowerCase(Locale.ROOT).contains("power"))
                && !publicTopicTokens.contains("FE power")) {
            publicTopicTokens.add("power");
        }
        if ((rawMsg.contains("灌注") || rawMsg.toLowerCase(Locale.ROOT).contains("infuse"))
                && !publicTopicTokens.contains("infusion")) {
            publicTopicTokens.add("infuse");
        }
        if (rawMsg.contains("红石") || rawMsg.toLowerCase(Locale.ROOT).contains("redstone")) {
            publicTopicTokens.add("redstone");
        }

        List<String> queryParts = new ArrayList<>();
        if (!modId.isEmpty()) {
            queryParts.add(modId);
        }
        if (!itemPath.isEmpty()) {
            queryParts.add(itemPath);
        }
        queryParts.addAll(publicTopicTokens);
        if (!mcVersion.isEmpty()) {
            queryParts.add("Minecraft " + mcVersion);
        }
        if (!loader.isEmpty()) {
            queryParts.add(loader);
        }

        String candidateQuery = String.join(" ", queryParts).trim();
        if (candidateQuery.length() > MAX_QUERY_CHARS) {
            candidateQuery = candidateQuery.substring(0, MAX_QUERY_CHARS).trim();
        }

        return auditAndWrap(
                candidateQuery,
                modId,
                modVersion,
                mcVersion,
                loader,
                turn.runtime().playerLocale() == null ? "zh_cn" : turn.runtime().playerLocale(),
                resolvedSubject,
                publicTopicTokens,
                turn.privateContext());
    }

    /**
     * Exposed for fail-closed negative verification: runs the Layer-2 defense-in-depth leak audit
     * against an arbitrary candidate query string and returns {@link SanitizeResult#blocked} on hit.
     */
    public static SanitizeResult auditCandidateQuery(
            String candidateQuery,
            TurnInput turn) {
        String resolvedSubject = turn.localJ3Evidence() != null
                ? turn.localJ3Evidence().resolvedSubjectId()
                : "";
        String modId = extractNamespace(resolvedSubject);
        String modVersion = resolveModVersion(modId, turn.installedMods());
        String mcVersion = sanitizeVersion(turn.runtime().mcVersion());
        String loader = sanitizeIdentifier(turn.runtime().loader());
        return auditAndWrap(
                candidateQuery,
                modId,
                modVersion,
                mcVersion,
                loader,
                turn.runtime().playerLocale() == null ? "zh_cn" : turn.runtime().playerLocale(),
                resolvedSubject,
                Set.of(),
                turn.privateContext());
    }

    private static SanitizeResult auditAndWrap(
            String candidateQuery,
            String modId,
            String modVersion,
            String mcVersion,
            String loader,
            String responseLocale,
            String resolvedSubject,
            Set<String> allowedPublicTokens,
            PrivateContext privateContext) {
        List<String> leaks = auditForPrivateLeaks(candidateQuery, resolvedSubject, allowedPublicTokens, privateContext);
        if (!leaks.isEmpty()) {
            return SanitizeResult.blocked(leaks);
        }
        if (candidateQuery == null || candidateQuery.isBlank()) {
            return SanitizeResult.blocked(List.of("empty_sanitized_query"));
        }
        List<String> strippedCategories = collectStrippedCategories(privateContext);
        return SanitizeResult.allow(new SanitizedQuery(
                candidateQuery,
                modId,
                modVersion,
                mcVersion,
                loader,
                "en",
                responseLocale,
                strippedCategories));
    }

    /**
     * Expanded Layer-2 leak gate (M-05): checks exact private identifiers, X/Y/Z coordinates,
     * dimension, world seed, API key, unrelated backpack items, private chat phrases, hidden
     * progression IDs/titles/keywords, unopened loot keys, regex patterns, and URL-encoded forms.
     */
    public static List<String> auditForPrivateLeaks(
            String outboundText,
            String allowedSubjectId,
            Set<String> allowedPublicTokens,
            PrivateContext ctx) {
        List<String> leaks = new ArrayList<>();
        if (outboundText == null || outboundText.isEmpty()) {
            return leaks;
        }
        String lower = outboundText.toLowerCase(Locale.ROOT);
        if (PRIVATE_LEAK_PATTERNS.matcher(outboundText).find()) {
            leaks.add("regex_private_pattern");
        }
        if (ctx == null) {
            return leaks;
        }

        checkTokenAndEncoded(leaks, lower, "save_id", ctx.saveId());
        checkTokenAndEncoded(leaks, lower, "session_id", ctx.sessionId());
        checkTokenAndEncoded(leaks, lower, "player_name", ctx.playerName());
        checkTokenAndEncoded(leaks, lower, "player_uuid", ctx.playerUuid());
        checkTokenAndEncoded(leaks, lower, "world_seed", ctx.worldSeed());
        checkTokenAndEncoded(leaks, lower, "api_key", ctx.apiKey());
        checkTokenAndEncoded(leaks, lower, "dimension", ctx.dimension());

        // Check X, Y, Z coordinates as whole numeric tokens (never falsely matching inside versions like 1.21.1).
        checkNumericCoordToken(leaks, lower, "coord_x", ctx.x());
        checkNumericCoordToken(leaks, lower, "coord_y", ctx.y());
        checkNumericCoordToken(leaks, lower, "coord_z", ctx.z());

        // Unrelated backpack items (excluding the explicitly asked subject item & explicitly allowed mechanic tokens).
        String subjectLower = allowedSubjectId == null ? "" : allowedSubjectId.toLowerCase(Locale.ROOT);
        Set<String> allowedLower = new LinkedHashSet<>();
        for (String tok : allowedPublicTokens) {
            allowedLower.add(tok.toLowerCase(Locale.ROOT));
        }
        if (ctx.fullBackpackItems() != null) {
            for (String entry : ctx.fullBackpackItems()) {
                Matcher m = BACKPACK_ITEM_ID.matcher(entry.toLowerCase(Locale.ROOT));
                if (m.find()) {
                    String fullId = m.group(1);
                    String path = fullId.contains(":") ? fullId.substring(fullId.indexOf(':') + 1) : fullId;
                    if (!fullId.equals(subjectLower) && !allowedLower.contains(path)) {
                        checkTokenAndEncoded(leaks, lower, "backpack_item:" + path, fullId);
                        checkWordBoundaryToken(leaks, lower, "backpack_item_path:" + path, path);
                    }
                }
            }
        }

        // Private chat history tokens (exact line + 4-char CJK sliding windows so unspaced Chinese phrases like "秘密基地" are always caught).
        if (ctx.privateChatHistory() != null) {
            for (String line : ctx.privateChatHistory()) {
                if (line == null || line.isBlank()) {
                    continue;
                }
                checkTokenAndEncoded(leaks, lower, "private_chat_line", line);
                Matcher runMatcher = CHAT_CJK_RUN.matcher(line);
                while (runMatcher.find()) {
                    String run = runMatcher.group();
                    for (int i = 0; i <= run.length() - 4; i++) {
                        String ngram = run.substring(i, i + 4);
                        checkTokenAndEncoded(leaks, lower, "private_chat_phrase:" + ngram, ngram);
                    }
                }
            }
        }

        // Hidden progression IDs, titles, and keywords.
        if (ctx.hiddenProgression() != null) {
            for (HiddenProgressionItem hidden : ctx.hiddenProgression()) {
                checkTokenAndEncoded(leaks, lower, "hidden_entry_id", hidden.entryId());
                checkTokenAndEncoded(leaks, lower, "hidden_title", hidden.title());
                if (hidden.keywords() != null) {
                    for (String kw : hidden.keywords()) {
                        checkTokenAndEncoded(leaks, lower, "hidden_keyword:" + kw, kw);
                    }
                }
            }
        }

        // Unopened loot container canonical keys.
        if (ctx.unopenedLootContainerKeys() != null) {
            for (String key : ctx.unopenedLootContainerKeys()) {
                checkTokenAndEncoded(leaks, lower, "unopened_loot", key);
            }
        }

        return leaks;
    }

    private static void checkTokenAndEncoded(
            List<String> leaks,
            String lowerText,
            String label,
            String secret) {
        if (secret == null || secret.isBlank()) {
            return;
        }
        String trimmed = secret.trim();
        String needleLower = trimmed.toLowerCase(Locale.ROOT);
        if (needleLower.length() >= 3 && lowerText.contains(needleLower)) {
            leaks.add(label);
            return;
        }
        String encoded = URLEncoder.encode(trimmed, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        if (!encoded.equals(needleLower) && encoded.length() >= 4 && lowerText.contains(encoded)) {
            leaks.add(label + "_urlencoded");
        }
    }

    private static void checkWordBoundaryToken(
            List<String> leaks,
            String lowerText,
            String label,
            String token) {
        if (token == null || token.length() < 4) {
            return;
        }
        Pattern p = Pattern.compile("(?<![a-z0-9_])" + Pattern.quote(token) + "(?![a-z0-9_])");
        if (p.matcher(lowerText).find()) {
            leaks.add(label);
        }
    }

    private static void checkNumericCoordToken(
            List<String> leaks,
            String lowerText,
            String label,
            int coord) {
        String s = String.valueOf(coord);
        // Only flag non-trivial coordinates (>= 2 digits or negative) when appearing as standalone token.
        if (s.length() < 2) {
            return;
        }
        Pattern p = Pattern.compile("(?<![0-9A-Za-z._-])" + Pattern.quote(s) + "(?![0-9A-Za-z._])");
        if (p.matcher(lowerText).find()) {
            leaks.add(label);
        }
    }

    private static List<String> collectStrippedCategories(PrivateContext ctx) {
        Set<String> stripped = new LinkedHashSet<>();
        if (ctx != null) {
            if (!isBlank(ctx.saveId())) stripped.add("save_id");
            if (!isBlank(ctx.sessionId())) stripped.add("session_id");
            if (!isBlank(ctx.playerName())) stripped.add("player_name");
            if (!isBlank(ctx.playerUuid())) stripped.add("player_uuid");
            stripped.add("coords");
            if (!isBlank(ctx.worldSeed())) stripped.add("world_seed");
            if (!isBlank(ctx.apiKey())) stripped.add("api_key");
            if (ctx.fullBackpackItems() != null && !ctx.fullBackpackItems().isEmpty()) {
                stripped.add("full_backpack_items");
            }
            if (ctx.privateChatHistory() != null && !ctx.privateChatHistory().isEmpty()) {
                stripped.add("private_chat_history");
            }
            if (ctx.hiddenProgression() != null && !ctx.hiddenProgression().isEmpty()) {
                stripped.add("hidden_progression");
            }
            if (ctx.unopenedLootContainerKeys() != null && !ctx.unopenedLootContainerKeys().isEmpty()) {
                stripped.add("unopened_loot_containers");
            }
        }
        return List.copyOf(stripped);
    }

    private static String resolveModVersion(String modId, List<InstalledMod> mods) {
        if (mods == null || modId == null || modId.isEmpty()) {
            return "";
        }
        for (InstalledMod mod : mods) {
            if (modId.equalsIgnoreCase(mod.modId())) {
                return sanitizeVersion(mod.version());
            }
        }
        return "";
    }

    private static String extractNamespace(String resourceId) {
        if (resourceId == null) {
            return "";
        }
        int colon = resourceId.indexOf(':');
        if (colon <= 0) {
            return "";
        }
        return sanitizeIdentifier(resourceId.substring(0, colon));
    }

    private static String extractPath(String resourceId) {
        if (resourceId == null) {
            return "";
        }
        int colon = resourceId.indexOf(':');
        String raw = colon >= 0 ? resourceId.substring(colon + 1) : resourceId;
        return sanitizeIdentifier(raw);
    }

    private static String sanitizeIdentifier(String raw) {
        if (raw == null) {
            return "";
        }
        String candidate = raw.trim().toLowerCase(Locale.ROOT);
        return SAFE_IDENTIFIER.matcher(candidate).matches() ? candidate : "";
    }

    private static String sanitizeVersion(String raw) {
        if (raw == null) {
            return "";
        }
        String candidate = raw.trim();
        return SAFE_VERSION.matcher(candidate).matches() ? candidate : "";
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
