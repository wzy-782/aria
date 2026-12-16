package com.aria.companion.providers;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Pure static secret-redaction utility ensuring API keys, bearer headers, local tokens,
 * URL credentials, and key query parameters never leak into logs, exceptions, or UI messages.
 */
public final class SecretRedactor {
    public static final String REDACTED = "[REDACTED]";

    private static final int MIN_EXPLICIT_SECRET_LEN = 4;

    private static final Pattern URL_USERINFO_PATTERN =
            Pattern.compile("(https?://)([^/\\s@]+)@");

    private static final Pattern URL_SECRET_QUERY_PATTERN =
            Pattern.compile("(?i)([?&](?:api_?key|key|access_token|token)=)(?!\\[REDACTED\\])([^&\\s#\"'<>\\)]+)");

    private static final Pattern AUTH_SCHEME_HEADER_PATTERN =
            Pattern.compile("(?i)(Authorization[\"']?\\s*[:=]\\s*[\"']?(?:Bearer|Basic|Token)\\s+)(?!\\[REDACTED\\])([^\\s\"'`,;}\\]<>]+)");

    private static final Pattern AUTH_GENERIC_HEADER_PATTERN =
            Pattern.compile("(?i)(Authorization[\"']?\\s*[:=]\\s*[\"']?)(?!(?:Bearer|Basic|Token)\\s)(?!\\[REDACTED\\])([^\\s\"'`,;}\\]<>]+)");

    private static final Pattern BEARER_TOKEN_PATTERN =
            Pattern.compile("(?i)(Bearer\\s+)(?!\\[REDACTED\\])([^\\s\"'`,;}\\]<>]+)");

    private static final Pattern ARIA_TOKEN_HEADER_PATTERN =
            Pattern.compile("(?i)(X-Aria-Token[\"']?\\s*[:=]\\s*[\"']?)(?!\\[REDACTED\\])([^\\s\"'`,;}\\]<>]+)");

    private static final Pattern API_KEY_HEADER_PATTERN =
            Pattern.compile("(?i)(X-Api-Key[\"']?\\s*[:=]\\s*[\"']?)(?!\\[REDACTED\\])([^\\s\"'`,;}\\]<>]+)");

    private static final Pattern SK_KEY_PATTERN =
            Pattern.compile("(?<![A-Za-z0-9_])sk-[A-Za-z0-9_\\-]{3,}");

    private SecretRedactor() {}

    public static String redact(String raw) {
        return redact(raw, (Collection<String>) null);
    }

    public static String redact(String raw, String... knownSecrets) {
        if (knownSecrets == null || knownSecrets.length == 0) {
            return redact(raw, (Collection<String>) null);
        }
        List<String> list = new ArrayList<>(knownSecrets.length);
        for (String secret : knownSecrets) {
            if (secret != null && !secret.isBlank()) {
                list.add(secret);
            }
        }
        return redact(raw, list);
    }

    public static String redact(String raw, Collection<String> knownSecrets) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String sanitized = raw;

        if (knownSecrets != null && !knownSecrets.isEmpty()) {
            List<String> orderedSecrets = collectNormalizedSecrets(knownSecrets);
            for (String secret : orderedSecrets) {
                sanitized = sanitized.replace(secret, REDACTED);
            }
        }

        sanitized = URL_USERINFO_PATTERN.matcher(sanitized).replaceAll("$1" + REDACTED + "@");
        sanitized = URL_SECRET_QUERY_PATTERN.matcher(sanitized).replaceAll("$1" + REDACTED);
        sanitized = AUTH_SCHEME_HEADER_PATTERN.matcher(sanitized).replaceAll("$1" + REDACTED);
        sanitized = AUTH_GENERIC_HEADER_PATTERN.matcher(sanitized).replaceAll("$1" + REDACTED);
        sanitized = BEARER_TOKEN_PATTERN.matcher(sanitized).replaceAll("$1" + REDACTED);
        sanitized = ARIA_TOKEN_HEADER_PATTERN.matcher(sanitized).replaceAll("$1" + REDACTED);
        sanitized = API_KEY_HEADER_PATTERN.matcher(sanitized).replaceAll("$1" + REDACTED);
        sanitized = SK_KEY_PATTERN.matcher(sanitized).replaceAll(REDACTED);
        return sanitized;
    }

    public static String redactThrowable(Throwable throwable, String... knownSecrets) {
        if (throwable == null) {
            return "";
        }
        String message = throwable.getMessage();
        if (message == null || message.isBlank()) {
            return throwable.getClass().getSimpleName();
        }
        return throwable.getClass().getSimpleName() + ": " + redact(message, knownSecrets);
    }

    public static String sanitizeUrlForLog(String rawUrl, String... knownSecrets) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return "";
        }
        String cleaned;
        try {
            URI uri = URI.create(rawUrl.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme != null && host != null) {
                int port = uri.getPort();
                String path = uri.getRawPath() == null ? "" : uri.getRawPath();
                cleaned = scheme + "://" + host + (port >= 0 ? ":" + port : "") + path;
            } else {
                cleaned = stripQueryAndFragment(rawUrl.trim());
            }
        } catch (IllegalArgumentException ex) {
            cleaned = stripQueryAndFragment(rawUrl.trim());
        }
        return redact(cleaned, knownSecrets);
    }

    private static List<String> collectNormalizedSecrets(Collection<String> rawSecrets) {
        List<String> expanded = new ArrayList<>(rawSecrets.size() * 2);
        for (String candidate : rawSecrets) {
            if (candidate == null) {
                continue;
            }
            addIfEligible(expanded, candidate);
            String trimmed = candidate.trim();
            if (!trimmed.equals(candidate)) {
                addIfEligible(expanded, trimmed);
            }
            if (trimmed.length() >= MIN_EXPLICIT_SECRET_LEN) {
                String urlEncoded = URLEncoder.encode(trimmed, StandardCharsets.UTF_8);
                if (!urlEncoded.equals(trimmed)) {
                    addIfEligible(expanded, urlEncoded);
                }
            }
        }
        expanded.sort(Comparator.comparingInt(String::length).reversed());
        return expanded;
    }

    private static void addIfEligible(List<String> target, String value) {
        if (value != null && value.length() >= MIN_EXPLICIT_SECRET_LEN && !REDACTED.equals(value)) {
            target.add(value);
        }
    }

    private static String stripQueryAndFragment(String text) {
        int q = text.indexOf('?');
        int hash = text.indexOf('#');
        int cut = -1;
        if (q >= 0 && hash >= 0) {
            cut = Math.min(q, hash);
        } else if (q >= 0) {
            cut = q;
        } else if (hash >= 0) {
            cut = hash;
        }
        return cut >= 0 ? text.substring(0, cut) : text;
    }
}
