package com.aria.companion.protocol;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Immutable, privacy-safe public metadata for an installed modpack component discovered via
 * NeoForge's mod container/metadata facilities (or injected in offline tests).
 *
 * <p>Never stores absolute filesystem paths, local JAR locations, or credentials. Declared URLs
 * are untrusted metadata sanitized strictly to bare {@code http}/{@code https} web addresses.
 */
public record InstalledModMetadata(
        String modId,
        String displayName,
        String version,
        String minecraftVersion,
        String loader,
        String description,
        List<String> authors,
        List<String> declaredNamespaces,
        String homepageUrl,
        String docsUrl,
        String issueTrackerUrl,
        List<String> declaredUrls,
        String moduleName,
        boolean metadataPresent,
        String sourceStatus) {

    private static final int MAX_AUTHORS = 12;
    private static final int MAX_NAMESPACES = 16;
    private static final int MAX_URLS = 6;
    private static final int MAX_DESCRIPTION_LEN = 320;

    public InstalledModMetadata {
        modId = sanitizeToken(modId, 80).toLowerCase(Locale.ROOT);
        displayName = sanitizeInline(displayName, 120);
        version = sanitizeInline(version, 64);
        minecraftVersion = sanitizeInline(minecraftVersion, 40);
        loader = sanitizeInline(loader, 40).toLowerCase(Locale.ROOT);
        description = sanitizeInline(description, MAX_DESCRIPTION_LEN);
        authors = sanitizeBoundedList(authors, MAX_AUTHORS, 80);
        declaredNamespaces = normalizeNamespaces(declaredNamespaces, modId);
        homepageUrl = sanitizePublicHttpUrl(homepageUrl);
        docsUrl = sanitizePublicHttpUrl(docsUrl);
        issueTrackerUrl = sanitizePublicHttpUrl(issueTrackerUrl);
        declaredUrls = mergeAndSanitizeUrls(homepageUrl, docsUrl, issueTrackerUrl, declaredUrls);
        moduleName = sanitizeToken(moduleName, 128);
        sourceStatus = (sourceStatus == null || sourceStatus.isBlank())
                ? (metadataPresent ? "CONFIRMED_MODLIST" : "ABSENT")
                : sanitizeInline(sourceStatus, 48).toUpperCase(Locale.ROOT);
    }

    public static InstalledModMetadata minimal(
            String modId,
            String displayName,
            String version,
            String minecraftVersion,
            String loader,
            boolean metadataPresent) {
        return new InstalledModMetadata(
                modId,
                displayName,
                version,
                minecraftVersion,
                loader,
                "",
                List.of(),
                List.of(),
                "",
                "",
                "",
                List.of(),
                "",
                metadataPresent,
                metadataPresent ? "PARTIAL_METADATA" : "ABSENT");
    }

    /**
     * Validates and sanitizes an untrusted declared URL, permitting only {@code http} or
     * {@code https} URLs without embedded credentials, fragments with tokens, or local paths.
     */
    public static String sanitizePublicHttpUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return "";
        }
        String cleaned = sanitizeInline(rawUrl, 240);
        if (cleaned.isEmpty() || cleaned.contains(" ")) {
            return "";
        }
        String lower = cleaned.toLowerCase(Locale.ROOT);
        if (!(lower.startsWith("https://") || lower.startsWith("http://"))) {
            return "";
        }
        if (lower.contains("token=")
                || lower.contains("api_key=")
                || lower.contains("apikey=")
                || lower.contains("secret=")
                || lower.contains("password=")) {
            return "";
        }
        try {
            URI uri = URI.create(cleaned);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null
                    || host == null
                    || host.isBlank()
                    || uri.getUserInfo() != null) {
                return "";
            }
            String schemeLow = scheme.toLowerCase(Locale.ROOT);
            if (!"http".equals(schemeLow) && !"https".equals(schemeLow)) {
                return "";
            }
            return uri.toASCIIString();
        } catch (IllegalArgumentException ex) {
            return "";
        }
    }

    private static List<String> normalizeNamespaces(List<String> raw, String modId) {
        Set<String> out = new LinkedHashSet<>();
        if (raw != null) {
            for (String ns : raw) {
                String clean = sanitizeToken(ns, 64).toLowerCase(Locale.ROOT);
                if (!clean.isEmpty()) {
                    out.add(clean);
                }
                if (out.size() >= MAX_NAMESPACES) {
                    break;
                }
            }
        }
        if (out.isEmpty() && !modId.isEmpty()) {
            out.add(modId);
        }
        return List.copyOf(new ArrayList<>(out));
    }

    private static List<String> mergeAndSanitizeUrls(
            String homepage, String docs, String issues, List<String> extra) {
        Set<String> urls = new LinkedHashSet<>();
        if (!homepage.isEmpty()) {
            urls.add(homepage);
        }
        if (!docs.isEmpty() && urls.size() < MAX_URLS) {
            urls.add(docs);
        }
        if (!issues.isEmpty() && urls.size() < MAX_URLS) {
            urls.add(issues);
        }
        if (extra != null) {
            for (String raw : extra) {
                if (urls.size() >= MAX_URLS) {
                    break;
                }
                String safe = sanitizePublicHttpUrl(raw);
                if (!safe.isEmpty()) {
                    urls.add(safe);
                }
            }
        }
        return List.copyOf(new ArrayList<>(urls));
    }

    private static List<String> sanitizeBoundedList(List<String> raw, int maxItems, int maxLen) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String item : raw) {
            if (out.size() >= maxItems) {
                break;
            }
            String clean = sanitizeInline(item, maxLen);
            if (!clean.isEmpty()) {
                out.add(clean);
            }
        }
        return List.copyOf(new ArrayList<>(out));
    }

    public static String sanitizeToken(String raw, int maxLen) {
        return sanitizeInline(raw, maxLen);
    }

    public static String sanitizeInline(String raw, int maxLen) {
        if (raw == null || raw.isEmpty() || maxLen <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder(Math.min(raw.length(), maxLen));
        boolean prevSpace = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\u00A7' && i + 1 < raw.length()) {
                i++;
                continue;
            }
            if (c == '\n' || c == '\r' || c == '\t' || Character.isISOControl(c)) {
                if (!prevSpace && !sb.isEmpty()) {
                    sb.append(' ');
                    prevSpace = true;
                }
                continue;
            }
            if (c == ' ') {
                if (!prevSpace && !sb.isEmpty()) {
                    sb.append(' ');
                    prevSpace = true;
                }
            } else {
                sb.append(c);
                prevSpace = false;
            }
            if (sb.length() >= maxLen) {
                break;
            }
        }
        if (!sb.isEmpty() && Character.isHighSurrogate(sb.charAt(sb.length() - 1))) {
            sb.setLength(sb.length() - 1);
        }
        int len = sb.length();
        if (len > 0 && sb.charAt(len - 1) == ' ') {
            sb.setLength(len - 1);
        }
        return sb.toString();
    }
}
