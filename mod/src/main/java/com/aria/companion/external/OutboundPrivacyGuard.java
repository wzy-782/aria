package com.aria.companion.external;

import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalRequest;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Last-line-of-defense outbound privacy validator executed before any external network request.
 *
 * <p>Zero I/O in constructor. Refuses UUIDs, coordinates, filesystem paths, IPv4/IPv6 addresses
 * (allowing exact 4-part mod version strings inside version fields while strictly refusing IP
 * literals in {@code sanitizedQuery} and non-version fields), credential/key-like tokens, and
 * player names.
 */
public final class OutboundPrivacyGuard implements ExternalQueryPrivacyGuard {

    // Secret / API key / credential patterns.
    private static final Pattern SECRET_PREFIX_TOKEN = Pattern.compile(
            "(?<![A-Za-z0-9_])(?:sk-[A-Za-z0-9_-]{3,}|AIza[0-9A-Za-z_-]{4,}|ghp_[A-Za-z0-9_]{4,}"
                    + "|gho_[A-Za-z0-9_]{4,}|ghu_[A-Za-z0-9_]{4,}|ghs_[A-Za-z0-9_]{4,}"
                    + "|github_pat_[A-Za-z0-9_]{4,}|xox[a-zA-Z0-9-]{3,}|mrp_[A-Za-z0-9_]{4,})");

    private static final Pattern BEARER_AUTH_PATTERN =
            Pattern.compile("(?i)(?<![A-Za-z0-9_])Bearer\\s+\\S+");

    private static final Pattern AUTH_BASIC_HEADER_PATTERN =
            Pattern.compile("(?i)(?<![A-Za-z0-9_])authorization\\s*[:=]\\s*Basic\\s+\\S+");

    // Matches "Basic <token>" while avoiding false positives on Mekanism items like "Basic Energy Cube".
    private static final Pattern BASIC_CREDENTIAL_PATTERN =
            Pattern.compile("(?<![A-Za-z0-9_])Basic\\s+([A-Za-z0-9+/=_-]{6,})(?=$|\\s|[,;\"'])");

    private static final Pattern PLAIN_ENGLISH_WORD =
            Pattern.compile("^(?:[A-Z][a-z]+|[a-z]+|[A-Z]+)$");

    private static final Pattern KEY_VALUE_SECRET_PATTERN = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_])(?:api[_-]?key|access[_-]?token|auth[_-]?token|token|secret"
                    + "|password|passwd|authorization)\\s*=\\s*\\S*");

    private static final Pattern HEADER_SECRET_PATTERN = Pattern.compile(
            "(?i)(?<![A-Za-z0-9_])(?:authorization|x-api-key|x-aria-token)\\s*:\\s*\\S+");

    private static final Pattern URL_USERINFO_PATTERN =
            Pattern.compile("(?i)https?://[^/\\s@]+@");

    // UUID patterns (standard hyphenated + undashed 32-hex in query text).
    private static final Pattern HYPHENATED_UUID = Pattern.compile(
            "(?i)(?<![0-9a-f])[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}(?![0-9a-f])");

    private static final Pattern UNDASHED_UUID_32 = Pattern.compile(
            "(?i)(?<![0-9a-f])[0-9a-f]{32}(?![0-9a-f])");

    // Coordinate patterns (never false-positiving on dotted versions like 1.21.1 or thousands-grouped numbers like 4,000,000).
    private static final Pattern LABELED_XYZ_COORDS = Pattern.compile(
            "(?i)\\bx\\s*[:=]\\s*-?\\d+(?:\\.\\d+)?[\\s,;]+y\\s*[:=]\\s*-?\\d+(?:\\.\\d+)?"
                    + "(?:[\\s,;]+z\\s*[:=]\\s*-?\\d+(?:\\.\\d+)?)?");

    private static final Pattern KEYWORD_TRIPLE_COORDS = Pattern.compile(
            "(?i)(?:\\b(?:xyz|coords?|coordinates?)\\b|坐标|位置)\\s*[:：=]?\\s*\\(?\\s*-?\\d+(?:\\.\\d+)?"
                    + "(?:\\s*[,，/]\\s*|\\s+)-?\\d+(?:\\.\\d+)?(?:\\s*[,，/]\\s*|\\s+)-?\\d+(?:\\.\\d+)?\\s*\\)?");

    private static final Pattern THOUSANDS_GROUPED_NUMBER = Pattern.compile(
            "(?<![0-9A-Za-z._+-]|\\d,)\\d{1,3}(?:,\\d{3})+(?![0-9A-Za-z._]|,\\s*-?\\d)");

    private static final Pattern TRIPLE_NUMBER_COORDS = Pattern.compile(
            "(?<![0-9A-Za-z._])-?\\d+(?:\\.\\d+)?(?:\\s*[,，/]\\s*|\\s+)"
                    + "-?\\d+(?:\\.\\d+)?(?:\\s*[,，/]\\s*|\\s+)"
                    + "-?\\d+(?:\\.\\d+)?(?![0-9A-Za-z._])");

    private static final Pattern DIMENSION_COORD_KEY = Pattern.compile(
            "(?i)minecraft:(?:overworld|the_nether|the_end):-?\\d+,-?\\d+,-?\\d+");

    // Local filesystem path patterns.
    private static final Pattern FILE_SCHEME_PATTERN = Pattern.compile("(?i)\\bfile://");

    private static final Pattern WINDOWS_DRIVE_PATH = Pattern.compile(
            "(?<![A-Za-z0-9])[A-Za-z]:[\\\\/][^\\s\"']*");

    private static final Pattern WINDOWS_UNC_PATH = Pattern.compile(
            "(?:^|[\\s\"'(\\[])\\\\\\\\[A-Za-z0-9._-]+\\\\");

    private static final Pattern UNIX_LOCAL_PATH = Pattern.compile(
            "(?i)(?:^|[\\s\"'(\\[])(?:/home/|/Users/|/root/|/etc/|/var/|/tmp/|/opt/|/proc/|/mnt/|/Volumes/|~[/\\\\])");

    private static final Pattern MINECRAFT_SAVE_PATH = Pattern.compile(
            "(?i)(?:\\.minecraft[/\\\\]|[/\\\\]saves[/\\\\]|[/\\\\]appdata[/\\\\]|%appdata%|%userprofile%)");

    // IP address patterns.
    private static final Pattern IPV4_PATTERN = Pattern.compile(
            "(?<![0-9.])(?:(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1?\\d?\\d)(?![0-9.])");

    private static final Pattern BRACKETED_IPV6_PATTERN = Pattern.compile(
            "\\[[0-9a-fA-F:]*:[0-9a-fA-F:.]*:[0-9a-fA-F:.]*\\]");

    private static final Pattern COMPRESSED_IPV6_PATTERN = Pattern.compile(
            "(?<![0-9A-Za-z:])(?:(?:[0-9a-fA-F]{1,4}:){1,7}:(?:[0-9a-fA-F]{1,4}(?::[0-9a-fA-F]{1,4})*|(?:\\d{1,3}\\.){3}\\d{1,3})?|"
                    + "::(?:[0-9a-fA-F]{1,4}(?::[0-9a-fA-F]{1,4})*|ffff:(?:\\d{1,3}\\.){3}\\d{1,3}))(?![0-9A-Za-z:])");

    private static final Pattern FULL_IPV6_PATTERN = Pattern.compile(
            "(?<![0-9A-Za-z:])(?:[0-9a-fA-F]{1,4}:){7}[0-9a-fA-F]{1,4}(?![0-9A-Za-z:])");

    // Explicit player-name prefix patterns.
    private static final Pattern PLAYER_PREFIX_PATTERN = Pattern.compile(
            "(?i)(?:(?<![A-Za-z0-9_])(?:player(?:_?name)?|username|ign)\\s*[:=]\\s*\\S+|玩家\\s*[:：=]\\s*\\S+)");

    private static final Pattern ASCII_IDENTIFIER = Pattern.compile("^[A-Za-z0-9_.-]+$");
    private static final Pattern NON_ALNUM = Pattern.compile("[^A-Za-z0-9]+");
    private static final Pattern NON_WORD = Pattern.compile("[^A-Za-z0-9_]+");

    private record ExemptPublicTerms(Set<String> tokens, List<String> rawTexts) {
        static final ExemptPublicTerms EMPTY = new ExemptPublicTerms(Set.of(), List.of());

        boolean isExempt(String playerName) {
            if (tokens.isEmpty() && rawTexts.isEmpty()) {
                return false;
            }
            String lower = playerName.toLowerCase(Locale.ROOT);
            if (tokens.contains(lower)) {
                return true;
            }
            if (!ASCII_IDENTIFIER.matcher(playerName).matches()) {
                for (String pub : rawTexts) {
                    if (pub.contains(lower)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    private final Supplier<Collection<String>> knownPlayerNamesSupplier;

    /**
     * Zero-I/O default constructor without dynamic known-player names.
     */
    public OutboundPrivacyGuard() {
        this(null);
    }

    /**
     * Zero-I/O constructor accepting an optional lazy supplier of currently known player names.
     */
    public OutboundPrivacyGuard(Supplier<Collection<String>> knownPlayerNamesSupplier) {
        this.knownPlayerNamesSupplier = knownPlayerNamesSupplier;
    }

    @Override
    public Optional<String> findViolation(RetrievalRequest request) {
        if (request == null) {
            return Optional.empty();
        }

        ExternalKnowledgeLookupDescriptor desc = request.lookupDescriptorOrNull();
        ExemptPublicTerms exemptPublicTerms = collectExemptPublicTerms(desc);
        List<String> knownPlayers = filterExemptPlayerNames(collectKnownPlayerNames(), exemptPublicTerms);

        // 1. Strictly check sanitizedQuery (IPv4/IPv6 ALWAYS refused here).
        Optional<String> queryViolation = checkField(request.sanitizedQuery(), false, false, knownPlayers);
        if (queryViolation.isPresent()) {
            return queryViolation;
        }

        // 2. Check version hint fields (IP checks skipped on version fields so 1.21.1-10.7.19.65 passes).
        Optional<String> v1 = checkField(request.installedModVersionHint(), true, false, knownPlayers);
        if (v1.isPresent()) {
            return v1;
        }
        Optional<String> v2 = checkField(request.minecraftVersionHint(), true, false, knownPlayers);
        if (v2.isPresent()) {
            return v2;
        }

        // 3. Check optional lookup descriptor fields.
        if (desc != null) {
            List<String> nonVersionFields = List.of(
                    desc.registryId(),
                    desc.namespace(),
                    desc.displayName(),
                    desc.translationKey(),
                    desc.modId(),
                    desc.modName(),
                    desc.loader(),
                    desc.lookupHint());
            for (String field : nonVersionFields) {
                Optional<String> violation = checkField(field, false, false, knownPlayers);
                if (violation.isPresent()) {
                    return violation;
                }
            }

            Optional<String> dv1 = checkField(desc.modVersion(), true, false, knownPlayers);
            if (dv1.isPresent()) {
                return dv1;
            }
            Optional<String> dv2 = checkField(desc.minecraftVersion(), true, false, knownPlayers);
            if (dv2.isPresent()) {
                return dv2;
            }

            if (desc.publicTags() != null) {
                for (String tag : desc.publicTags()) {
                    Optional<String> violation = checkField(tag, false, false, knownPlayers);
                    if (violation.isPresent()) {
                        return violation;
                    }
                }
            }

            if (desc.declaredUrls() != null) {
                for (String url : desc.declaredUrls()) {
                    Optional<String> violation = checkField(url, false, true, knownPlayers);
                    if (violation.isPresent()) {
                        return violation;
                    }
                }
            }
        }

        return Optional.empty();
    }

    // Resource labels and new title candidates were not necessarily in the guarded request.
    boolean allowsArticleName(String name) {
        return checkField(name, false, false, collectKnownPlayerNames()).isEmpty();
    }

    private Optional<String> checkField(
            String rawValue,
            boolean isVersionField,
            boolean isUrlField,
            List<String> knownPlayers) {
        if (rawValue == null || rawValue.isBlank()) {
            return Optional.empty();
        }
        String value = rawValue.trim();
        String decoded = tryUrlDecode(value);
        List<String> variants = decoded.equals(value) ? List.of(value) : List.of(value, decoded);

        for (String text : variants) {
            if (containsSecretToken(text)) {
                return Optional.of("secret_token");
            }
            if (containsUuid(text, isUrlField)) {
                return Optional.of("uuid");
            }
            if (!isUrlField && containsCoordinates(text)) {
                return Optional.of("coordinates");
            }
            if (containsFilePath(text, isUrlField)) {
                return Optional.of("file_path");
            }
            if (containsDisallowedIp(text, isVersionField, isUrlField)) {
                return Optional.of("ip_address");
            }
            if (containsPlayerName(text, knownPlayers)) {
                return Optional.of("player_name");
            }
        }
        return Optional.empty();
    }

    private static boolean containsSecretToken(String text) {
        if (SECRET_PREFIX_TOKEN.matcher(text).find()
                || BEARER_AUTH_PATTERN.matcher(text).find()
                || AUTH_BASIC_HEADER_PATTERN.matcher(text).find()
                || KEY_VALUE_SECRET_PATTERN.matcher(text).find()
                || HEADER_SECRET_PATTERN.matcher(text).find()
                || URL_USERINFO_PATTERN.matcher(text).find()) {
            return true;
        }
        Matcher basicMatcher = BASIC_CREDENTIAL_PATTERN.matcher(text);
        while (basicMatcher.find()) {
            String candidate = basicMatcher.group(1);
            if (!PLAIN_ENGLISH_WORD.matcher(candidate).matches()) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsUuid(String text, boolean isUrlField) {
        if (HYPHENATED_UUID.matcher(text).find()) {
            return true;
        }
        return !isUrlField && UNDASHED_UUID_32.matcher(text).find();
    }

    private static boolean containsCoordinates(String text) {
        if (LABELED_XYZ_COORDS.matcher(text).find()
                || KEYWORD_TRIPLE_COORDS.matcher(text).find()
                || DIMENSION_COORD_KEY.matcher(text).find()) {
            return true;
        }
        String withoutThousands = THOUSANDS_GROUPED_NUMBER.matcher(text).replaceAll(" NUM ");
        return TRIPLE_NUMBER_COORDS.matcher(withoutThousands).find();
    }

    private static boolean containsFilePath(String text, boolean isUrlField) {
        if (FILE_SCHEME_PATTERN.matcher(text).find()
                || WINDOWS_DRIVE_PATH.matcher(text).find()
                || WINDOWS_UNC_PATH.matcher(text).find()
                || MINECRAFT_SAVE_PATH.matcher(text).find()) {
            return true;
        }
        return !isUrlField && UNIX_LOCAL_PATH.matcher(text).find();
    }

    private static boolean containsDisallowedIp(
            String text,
            boolean isVersionField,
            boolean isUrlField) {
        if (isVersionField) {
            return false;
        }
        if (BRACKETED_IPV6_PATTERN.matcher(text).find()
                || COMPRESSED_IPV6_PATTERN.matcher(text).find()
                || FULL_IPV6_PATTERN.matcher(text).find()) {
            return true;
        }

        if (isUrlField) {
            // Check whether the URL host itself is an IP literal.
            try {
                URI uri = URI.create(text);
                String host = uri.getHost();
                if (host != null) {
                    return IPV4_PATTERN.matcher(host).matches();
                }
            } catch (IllegalArgumentException ignored) {
                // Fall through to general IPv4 check for malformed URL text.
            }
        }

        return IPV4_PATTERN.matcher(text).find();
    }

    private static boolean containsPlayerName(String text, List<String> knownPlayers) {
        if (PLAYER_PREFIX_PATTERN.matcher(text).find()) {
            return true;
        }
        if (knownPlayers.isEmpty()) {
            return false;
        }
        String lowerText = text.toLowerCase(Locale.ROOT);
        for (String name : knownPlayers) {
            if (ASCII_IDENTIFIER.matcher(name).matches()) {
                Pattern boundary = Pattern.compile(
                        "(?i)(?<![A-Za-z0-9_])" + Pattern.quote(name) + "(?![A-Za-z0-9_])");
                if (boundary.matcher(text).find()) {
                    return true;
                }
            } else {
                if (lowerText.contains(name.toLowerCase(Locale.ROOT))) {
                    return true;
                }
            }
        }
        return false;
    }

    private List<String> collectKnownPlayerNames() {
        if (knownPlayerNamesSupplier == null) {
            return List.of();
        }
        Collection<String> raw;
        try {
            raw = knownPlayerNamesSupplier.get();
        } catch (RuntimeException ignored) {
            return List.of();
        }
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<String> names = new ArrayList<>(raw.size());
        for (String entry : raw) {
            if (entry != null) {
                String trimmed = entry.trim();
                if (trimmed.length() >= 2) {
                    names.add(trimmed);
                }
            }
        }
        return names;
    }

    private static ExemptPublicTerms collectExemptPublicTerms(ExternalKnowledgeLookupDescriptor desc) {
        if (desc == null) {
            return ExemptPublicTerms.EMPTY;
        }
        Set<String> tokens = new LinkedHashSet<>();
        List<String> rawTexts = new ArrayList<>(5);
        addPublicFieldTokens(tokens, rawTexts, desc.modId());
        addPublicFieldTokens(tokens, rawTexts, desc.modName());
        addPublicFieldTokens(tokens, rawTexts, desc.displayName());
        String regId = desc.registryId();
        if (regId != null && !regId.isBlank()) {
            addPublicFieldTokens(tokens, rawTexts, regId);
            int colon = regId.indexOf(':');
            if (colon >= 0 && colon + 1 < regId.length()) {
                addPublicFieldTokens(tokens, rawTexts, regId.substring(colon + 1));
            }
        }
        return tokens.isEmpty() && rawTexts.isEmpty()
                ? ExemptPublicTerms.EMPTY
                : new ExemptPublicTerms(Set.copyOf(tokens), List.copyOf(rawTexts));
    }

    private static void addPublicFieldTokens(Set<String> tokens, List<String> rawTexts, String raw) {
        if (raw == null || raw.isBlank()) {
            return;
        }
        String lower = raw.trim().toLowerCase(Locale.ROOT);
        tokens.add(lower);
        rawTexts.add(lower);
        for (String part : NON_WORD.split(lower)) {
            if (!part.isEmpty()) {
                tokens.add(part);
            }
        }
        for (String part : NON_ALNUM.split(lower)) {
            if (!part.isEmpty()) {
                tokens.add(part);
            }
        }
    }

    private static List<String> filterExemptPlayerNames(List<String> knownPlayers, ExemptPublicTerms exempt) {
        if (knownPlayers.isEmpty() || (exempt.tokens().isEmpty() && exempt.rawTexts().isEmpty())) {
            return knownPlayers;
        }
        List<String> filtered = new ArrayList<>(knownPlayers.size());
        for (String name : knownPlayers) {
            if (!exempt.isExempt(name)) {
                filtered.add(name);
            }
        }
        return filtered;
    }

    private static String tryUrlDecode(String input) {
        if (input.indexOf('%') < 0) {
            return input;
        }
        try {
            return URLDecoder.decode(input, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return input;
        }
    }
}
