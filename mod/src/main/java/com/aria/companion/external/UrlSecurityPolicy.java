package com.aria.companion.external;

import java.net.IDN;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Strict URL, domain-denylist, and DNS-to-IP SSRF security policy for external documentation
 * retrieval.
 *
 * <p>Pure Java 21, dedicated-server safe, zero constructor I/O. Fails closed on any malformed
 * input, non-HTTPS scheme, non-443 port, userinfo, control/bidi character, IP literal, denylisted
 * domain, DNS failure, or non-public resolved IP address.
 */
public final class UrlSecurityPolicy {

    public static final int MAX_URL_LENGTH = 512;
    public static final int MAX_REDIRECTS = 2;
    public static final int MAX_RESPONSE_BYTES = 262_144;
    public static final int MAX_TEXT_RESPONSE_BYTES = 1_048_576;

    private static final Set<String> TRUNCATABLE_TEXT_MEDIA_TYPES = Set.of(
            "text/html",
            "application/xhtml+xml",
            "text/markdown",
            "text/x-markdown",
            "text/plain");

    private static final Set<String> FIXED_API_HOSTS = Set.of(
            "api.modrinth.com",
            "api.github.com",
            "raw.githubusercontent.com");

    private static final Set<String> DENYLISTED_HOSTS = Set.of(
            "mcmod.cn",
            "curseforge.com",
            "fandom.com",
            "wikia.com",
            "reddit.com",
            "redd.it",
            "bilibili.com",
            "b23.tv",
            "tieba.baidu.com",
            "baidu.com",
            "google.com",
            "bing.com",
            "duckduckgo.com",
            "yahoo.com",
            "yandex.com",
            "yandex.ru",
            "brave.com",
            "tavily.com",
            "exa.ai",
            "serper.dev",
            "sogou.com",
            "so.com",
            "perplexity.ai",
            "discord.gg",
            "discord.com",
            "bit.ly",
            "tinyurl.com",
            "t.co",
            "9minecraft.net");

    /**
     * Multi-tenant hosting suffixes and common two-label public suffixes where two different
     * subdomains must NOT be considered the same site.
     */
    private static final Set<String> MULTI_LABEL_PUBLIC_OR_TENANT_SUFFIXES = Set.of(
            "github.io",
            "gitlab.io",
            "readthedocs.io",
            "readthedocs.org",
            "gitbook.io",
            "pages.dev",
            "netlify.app",
            "vercel.app",
            "web.app",
            "firebaseapp.com",
            "wiki.gg",
            "miraheze.org",
            "sourceforge.io",
            "appspot.com",
            "azurewebsites.net",
            "cloudfront.net",
            "amazonaws.com",
            "s3.amazonaws.com",
            "herokuapp.com",
            "blogspot.com",
            "wordpress.com",
            "wixsite.com",
            "weebly.com",
            "tumblr.com",
            "notion.site",
            "fly.dev",
            "render.com",
            "surge.sh",
            "co.uk",
            "org.uk",
            "ac.uk",
            "gov.uk",
            "com.cn",
            "net.cn",
            "org.cn",
            "gov.cn",
            "co.jp",
            "ne.jp",
            "or.jp",
            "com.au",
            "net.au",
            "org.au",
            "com.br",
            "com.tw",
            "org.tw",
            "co.kr",
            "co.nz",
            "com.hk",
            "com.sg",
            "co.in");

    private static final Pattern NUMERIC_OR_HEX_LABEL =
            Pattern.compile("^(?:0[xX][0-9a-fA-F]+|0[0-7]+|[0-9]+)$");

    private static final Pattern VALID_DNS_LABEL =
            Pattern.compile("^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$");

    private static final Pattern ALL_DIGITS = Pattern.compile("^[0-9]+$");

    private UrlSecurityPolicy() {}

    public record ValidatedTarget(URI uri, String normalizedHost, InetAddress pinnedAddress) {}

    record PreValidationOutcome(boolean allowed, URI uri, String normalizedHost, String reason) {
        static PreValidationOutcome allow(URI uri, String normalizedHost) {
            return new PreValidationOutcome(true, uri, normalizedHost, "");
        }

        static PreValidationOutcome deny(String reason) {
            return new PreValidationOutcome(false, null, "", reason == null ? "blocked" : reason);
        }
    }

    public record ValidationOutcome(boolean allowed, ValidatedTarget target, String reason) {
        public static ValidationOutcome allow(ValidatedTarget target) {
            return new ValidationOutcome(true, target, "");
        }

        public static ValidationOutcome deny(String reason) {
            return new ValidationOutcome(false, null, reason == null ? "blocked" : reason);
        }
    }

    /**
     * Returns {@code true} if {@code mediaType} is a text/document media type that may be
     * truncated cleanly at {@link #MAX_TEXT_RESPONSE_BYTES} (1 MiB) instead of failing with
     * {@code BODY_TOO_LARGE}.
     */
    public static boolean isTruncatableTextContentType(String mediaType) {
        if (mediaType == null || mediaType.isBlank()) {
            return false;
        }
        int semi = mediaType.indexOf(';');
        String normalized = (semi >= 0 ? mediaType.substring(0, semi) : mediaType)
                .trim()
                .toLowerCase(Locale.ROOT);
        return TRUNCATABLE_TEXT_MEDIA_TYPES.contains(normalized);
    }

    /**
     * Returns {@code true} ONLY for the three fixed public API hosts where {@code robots.txt}
     * checks are skipped ({@code api.modrinth.com}, {@code api.github.com},
     * {@code raw.githubusercontent.com}).
     */
    public static boolean isFixedApiHost(String host) {
        String normalized = normalizeHostToken(host);
        return !normalized.isEmpty() && FIXED_API_HOSTS.contains(normalized);
    }

    /**
     * Returns {@code true} if {@code host} matches any never-fetched domain (exact match or any
     * subdomain).
     */
    public static boolean isDenylistedHost(String host) {
        String normalized = normalizeHostToken(host);
        if (normalized.isEmpty()) {
            return false;
        }
        for (String denied : DENYLISTED_HOSTS) {
            if (normalized.equals(denied) || normalized.endsWith("." + denied)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns {@code true} if {@code address} is null or falls into any non-public, private,
     * loopback, link-local, CGNAT, ULA, deprecated site-local, IPv4-mapped IPv6, transition
     * tunnel, cloud metadata, unspecified, multicast, broadcast/reserved, or TEST-NET range.
     */
    public static boolean isRefusedAddress(InetAddress address) {
        if (address == null) {
            return true;
        }
        String hostAddr = address.getHostAddress();
        if (hostAddr != null) {
            String lower = hostAddr.toLowerCase(Locale.ROOT);
            if (lower.startsWith("::ffff:") || lower.startsWith("0:0:0:0:0:ffff:")) {
                return true;
            }
        }
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        return isRefusedRawAddress(address.getAddress());
    }

    /**
     * Validates a raw 4-byte IPv4 or 16-byte IPv6 address byte array, including unconditional
     * refusal of IPv4-mapped IPv6 ({@code ::ffff:0:0/96}) before JVM unwrapping.
     */
    public static boolean isRefusedRawAddress(byte[] rawAddress) {
        if (rawAddress == null) {
            return true;
        }
        if (rawAddress.length == 4) {
            return isRefusedIpv4Bytes(rawAddress, 0);
        }
        if (rawAddress.length == 16) {
            return isRefusedIpv6Bytes(rawAddress);
        }
        return true;
    }

    /**
     * Validates {@code rawUrl} against all transport, syntax, IP-literal, denylist, and pre-flight
     * DNS-to-IP SSRF rules. Fails closed if DNS throws, returns empty, or returns ANY refused IP.
     */
    public static ValidationOutcome validateAndResolve(String rawUrl, DnsResolver dnsResolver) {
        PreValidationOutcome pre = validateSyntaxAndHost(rawUrl);
        if (!pre.allowed()) {
            return ValidationOutcome.deny(pre.reason());
        }
        if (dnsResolver == null) {
            return ValidationOutcome.deny("dns_resolver_missing");
        }
        InetAddress[] resolved;
        try {
            resolved = dnsResolver.resolveAll(pre.normalizedHost());
        } catch (UnknownHostException | RuntimeException ex) {
            return ValidationOutcome.deny("dns_resolution_failed");
        }
        return validateResolvedAddresses(pre.uri(), pre.normalizedHost(), resolved);
    }

    /**
     * Pure CPU synchronous URL syntax, port, userinfo, IP-literal, local-hostname, and denylist
     * validation without performing DNS I/O.
     */
    static PreValidationOutcome validateSyntaxAndHost(String rawUrl) {
        if (rawUrl == null) {
            return PreValidationOutcome.deny("empty_url");
        }
        if (containsControlOrBidiChars(rawUrl)) {
            return PreValidationOutcome.deny("control_or_bidi_chars");
        }
        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty()) {
            return PreValidationOutcome.deny("empty_url");
        }
        if (trimmed.length() > MAX_URL_LENGTH) {
            return PreValidationOutcome.deny("url_too_long");
        }
        if (containsWhitespace(trimmed)) {
            return PreValidationOutcome.deny("malformed_url");
        }

        // Strip client-side fragment before URI parsing / transport.
        int hashIdx = trimmed.indexOf('#');
        String withoutFragment = hashIdx >= 0 ? trimmed.substring(0, hashIdx) : trimmed;

        // Reject backslashes before path/query to prevent authority parser differentials.
        int schemeSep = withoutFragment.indexOf("://");
        if (schemeSep > 0) {
            int pathStart = withoutFragment.indexOf('/', schemeSep + 3);
            int queryStart = withoutFragment.indexOf('?', schemeSep + 3);
            int authEnd = withoutFragment.length();
            if (pathStart >= 0) {
                authEnd = Math.min(authEnd, pathStart);
            }
            if (queryStart >= 0) {
                authEnd = Math.min(authEnd, queryStart);
            }
            String rawAuthSlice = withoutFragment.substring(schemeSep + 3, authEnd);
            if (rawAuthSlice.indexOf('\\') >= 0) {
                return PreValidationOutcome.deny("malformed_url");
            }
            if (rawAuthSlice.indexOf('@') >= 0) {
                return PreValidationOutcome.deny("userinfo_forbidden");
            }
        }

        URI parsed;
        try {
            parsed = URI.create(withoutFragment);
        } catch (IllegalArgumentException ex) {
            return PreValidationOutcome.deny("malformed_url");
        }

        String scheme = parsed.getScheme();
        if (scheme == null || !"https".equalsIgnoreCase(scheme)) {
            return PreValidationOutcome.deny("non_https_scheme");
        }
        if (parsed.getRawUserInfo() != null) {
            return PreValidationOutcome.deny("userinfo_forbidden");
        }

        String rawAuthority = parsed.getRawAuthority();
        if (rawAuthority == null || rawAuthority.isEmpty()) {
            return PreValidationOutcome.deny("missing_host");
        }
        if (rawAuthority.indexOf('@') >= 0) {
            return PreValidationOutcome.deny("userinfo_forbidden");
        }

        int port = parsed.getPort();
        if (port != -1 && port != 443) {
            return PreValidationOutcome.deny("non_standard_port");
        }

        String rawHost = parsed.getHost();
        if (rawHost == null || rawHost.isEmpty()) {
            String fallbackHost = extractHostFromAuthority(rawAuthority);
            if (looksLikeIpLiteral(fallbackHost)) {
                return PreValidationOutcome.deny("ip_literal_forbidden");
            }
            return PreValidationOutcome.deny("invalid_host");
        }

        // Guard against empty/overflowed explicit port syntax like "https://example.com:/".
        if (hasDisallowedExplicitPort(rawAuthority)) {
            return PreValidationOutcome.deny("non_standard_port");
        }

        // Reject percent-encoded hostnames and IPv6 bracket forms before IDN normalization.
        if (rawHost.indexOf('%') >= 0) {
            return PreValidationOutcome.deny("invalid_host");
        }
        if (looksLikeIpLiteral(rawHost)) {
            return PreValidationOutcome.deny("ip_literal_forbidden");
        }

        String normalizedHost = normalizeHostToken(rawHost);
        if (normalizedHost.isEmpty()) {
            return PreValidationOutcome.deny("invalid_host");
        }
        if (looksLikeIpLiteral(normalizedHost)) {
            return PreValidationOutcome.deny("ip_literal_forbidden");
        }
        if (!isValidPublicHostnameSyntax(normalizedHost)) {
            return PreValidationOutcome.deny("invalid_host");
        }
        if (isLocalHostname(normalizedHost)) {
            return PreValidationOutcome.deny("local_hostname_forbidden");
        }
        if (isDenylistedHost(normalizedHost)) {
            return PreValidationOutcome.deny("denylisted_host");
        }

        URI normalizedUri = buildNormalizedHttpsUri(normalizedHost, parsed.getRawPath(), parsed.getRawQuery());
        if (normalizedUri == null) {
            return PreValidationOutcome.deny("malformed_url");
        }
        return PreValidationOutcome.allow(normalizedUri, normalizedHost);
    }

    /**
     * Validates all resolved IP addresses for a pre-validated URL target, failing closed if empty
     * or if ANY resolved address is non-public/refused.
     */
    static ValidationOutcome validateResolvedAddresses(
            URI normalizedUri, String normalizedHost, InetAddress[] resolved) {
        if (resolved == null || resolved.length == 0) {
            return ValidationOutcome.deny("dns_resolution_empty");
        }

        InetAddress chosenIpv4 = null;
        InetAddress chosenAny = null;
        for (InetAddress candidate : resolved) {
            if (isRefusedAddress(candidate)) {
                return ValidationOutcome.deny("refused_ip_address");
            }
            if (chosenAny == null) {
                chosenAny = candidate;
            }
            if (chosenIpv4 == null && candidate instanceof Inet4Address) {
                chosenIpv4 = candidate;
            }
        }

        InetAddress pinned = chosenIpv4 != null ? chosenIpv4 : chosenAny;
        if (pinned == null) {
            return ValidationOutcome.deny("dns_resolution_empty");
        }
        return ValidationOutcome.allow(new ValidatedTarget(normalizedUri, normalizedHost, pinned));
    }

    /**
     * Returns {@code true} if {@code base} and {@code candidate} are both valid HTTPS:443 URLs
     * belonging to the same site (identical host, or shared non-multi-tenant registrable domain).
     */
    public static boolean isSameSite(URI base, URI candidate) {
        if (base == null || candidate == null) {
            return false;
        }
        if (!"https".equalsIgnoreCase(base.getScheme()) || !"https".equalsIgnoreCase(candidate.getScheme())) {
            return false;
        }
        int basePort = base.getPort();
        int candPort = candidate.getPort();
        if ((basePort != -1 && basePort != 443) || (candPort != -1 && candPort != 443)) {
            return false;
        }
        String baseHost = normalizeHostToken(base.getHost());
        String candHost = normalizeHostToken(candidate.getHost());
        if (baseHost.isEmpty() || candHost.isEmpty()) {
            return false;
        }
        if (looksLikeIpLiteral(baseHost) || looksLikeIpLiteral(candHost)) {
            return false;
        }
        if (isDenylistedHost(baseHost) || isDenylistedHost(candHost)) {
            return false;
        }
        if (baseHost.equals(candHost)) {
            return true;
        }
        String baseSite = registrableSite(baseHost);
        String candSite = registrableSite(candHost);
        return !baseSite.isEmpty() && baseSite.equals(candSite);
    }

    static boolean containsControlOrBidiChars(String value) {
        if (value == null) {
            return false;
        }
        int i = 0;
        while (i < value.length()) {
            int cp = value.codePointAt(i);
            i += Character.charCount(cp);
            if (cp <= 0x1F || cp == 0x7F || (cp >= 0x80 && cp <= 0x9F)) {
                return true;
            }
            if (isBidiOrFormatChar(cp)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isBidiOrFormatChar(int cp) {
        if (cp == 0x061C
                || cp == 0x200E
                || cp == 0x200F
                || (cp >= 0x202A && cp <= 0x202E)
                || (cp >= 0x2066 && cp <= 0x2069)
                || (cp >= 0x200B && cp <= 0x200D)
                || cp == 0xFEFF) {
            return true;
        }
        return Character.getType(cp) == Character.FORMAT;
    }

    private static boolean containsWhitespace(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasDisallowedExplicitPort(String rawAuthority) {
        if (rawAuthority.startsWith("[")) {
            int close = rawAuthority.indexOf(']');
            if (close < 0) {
                return true;
            }
            if (close + 1 < rawAuthority.length()) {
                if (rawAuthority.charAt(close + 1) != ':') {
                    return true;
                }
                String portText = rawAuthority.substring(close + 2);
                return !"443".equals(portText);
            }
            return false;
        }
        int colon = rawAuthority.indexOf(':');
        if (colon < 0) {
            return false;
        }
        if (rawAuthority.indexOf(':', colon + 1) >= 0) {
            return true;
        }
        String portText = rawAuthority.substring(colon + 1);
        return !"443".equals(portText);
    }

    private static String extractHostFromAuthority(String rawAuthority) {
        String auth = rawAuthority.trim();
        int at = auth.lastIndexOf('@');
        if (at >= 0) {
            auth = auth.substring(at + 1);
        }
        if (auth.startsWith("[")) {
            int close = auth.indexOf(']');
            return close > 0 ? auth.substring(0, close + 1) : auth;
        }
        int colon = auth.indexOf(':');
        return colon > 0 ? auth.substring(0, colon) : auth;
    }

    private static boolean looksLikeIpLiteral(String host) {
        if (host == null || host.isEmpty()) {
            return false;
        }
        String candidate = host.trim();
        if (candidate.startsWith("[") || candidate.endsWith("]") || candidate.indexOf(':') >= 0) {
            return true;
        }
        String stripped = stripTrailingDots(candidate);
        if (stripped.isEmpty()) {
            return false;
        }
        String[] parts = stripped.split("\\.", -1);
        if (parts.length < 1 || parts.length > 4) {
            return false;
        }
        for (String part : parts) {
            if (part.isEmpty() || !NUMERIC_OR_HEX_LABEL.matcher(part).matches()) {
                return false;
            }
        }
        return true;
    }

    private static String normalizeHostToken(String rawHost) {
        if (rawHost == null || rawHost.isBlank()) {
            return "";
        }
        String candidate = stripTrailingDots(rawHost.trim());
        if (candidate.isEmpty()) {
            return "";
        }
        if (candidate.startsWith("[") || candidate.endsWith("]") || candidate.indexOf(':') >= 0) {
            return "";
        }
        try {
            String ascii = IDN.toASCII(candidate, IDN.USE_STD3_ASCII_RULES);
            return stripTrailingDots(ascii.toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return "";
        }
    }

    private static boolean isValidPublicHostnameSyntax(String host) {
        if (host.length() > 253 || host.startsWith(".") || host.endsWith(".") || host.contains("..")) {
            return false;
        }
        String[] labels = host.split("\\.", -1);
        if (labels.length < 2) {
            return false;
        }
        for (String label : labels) {
            if (!VALID_DNS_LABEL.matcher(label).matches()) {
                return false;
            }
        }
        String tld = labels[labels.length - 1];
        return !ALL_DIGITS.matcher(tld).matches();
    }

    private static boolean isLocalHostname(String host) {
        return "localhost".equals(host)
                || host.endsWith(".localhost")
                || host.endsWith(".local")
                || host.endsWith(".internal")
                || host.endsWith(".home.arpa")
                || host.endsWith(".localdomain");
    }

    private static URI buildNormalizedHttpsUri(String normalizedHost, String rawPath, String rawQuery) {
        StringBuilder sb = new StringBuilder(normalizedHost.length() + 32);
        sb.append("https://").append(normalizedHost);
        if (rawPath != null && !rawPath.isEmpty()) {
            if (!rawPath.startsWith("/")) {
                sb.append('/');
            }
            sb.append(rawPath);
        }
        if (rawQuery != null) {
            sb.append('?').append(rawQuery);
        }
        try {
            return URI.create(sb.toString());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static String registrableSite(String host) {
        String[] labels = host.split("\\.");
        if (labels.length < 2) {
            return "";
        }
        String lastTwo = labels[labels.length - 2] + "." + labels[labels.length - 1];
        // Isolate every distinct AWS hostname (s3.amazonaws.com, *.s3.<region>.amazonaws.com, etc.)
        // so separate buckets/tenants are never treated as same-site.
        if ("amazonaws.com".equals(lastTwo)) {
            return labels.length < 3 ? "" : host;
        }
        if (labels.length >= 3) {
            String lastThree = labels[labels.length - 3] + "." + lastTwo;
            if (MULTI_LABEL_PUBLIC_OR_TENANT_SUFFIXES.contains(lastThree)) {
                if (labels.length < 4) {
                    return "";
                }
                return labels[labels.length - 4] + "." + lastThree;
            }
        }
        if (MULTI_LABEL_PUBLIC_OR_TENANT_SUFFIXES.contains(lastTwo)) {
            if (labels.length < 3) {
                return "";
            }
            return labels[labels.length - 3] + "." + lastTwo;
        }
        return lastTwo;
    }

    private static String stripTrailingDots(String host) {
        int end = host.length();
        while (end > 0 && host.charAt(end - 1) == '.') {
            end--;
        }
        return host.substring(0, end);
    }

    private static boolean isRefusedIpv4Bytes(byte[] b, int offset) {
        int b0 = b[offset] & 0xFF;
        int b1 = b[offset + 1] & 0xFF;
        int b2 = b[offset + 2] & 0xFF;

        // 0.0.0.0/8 (unspecified / "this network")
        if (b0 == 0) {
            return true;
        }
        // 10.0.0.0/8 (RFC 1918)
        if (b0 == 10) {
            return true;
        }
        // 100.64.0.0/10 (RFC 6598 CGNAT / shared address space)
        if (b0 == 100 && (b1 & 0xC0) == 64) {
            return true;
        }
        // 127.0.0.0/8 (loopback)
        if (b0 == 127) {
            return true;
        }
        // 169.254.0.0/16 (link-local & cloud metadata 169.254.169.254 / 169.254.170.2)
        if (b0 == 169 && b1 == 254) {
            return true;
        }
        // 172.16.0.0/12 (RFC 1918)
        if (b0 == 172 && (b1 & 0xF0) == 16) {
            return true;
        }
        // 192.0.0.0/24 (IETF protocol assignments) & 192.0.2.0/24 (TEST-NET-1)
        if (b0 == 192 && b1 == 0 && (b2 == 0 || b2 == 2)) {
            return true;
        }
        // 192.88.99.0/24 (deprecated 6to4 relay anycast)
        if (b0 == 192 && b1 == 88 && b2 == 99) {
            return true;
        }
        // 192.168.0.0/16 (RFC 1918)
        if (b0 == 192 && b1 == 168) {
            return true;
        }
        // 198.18.0.0/15 (benchmarking)
        if (b0 == 198 && (b1 == 18 || b1 == 19)) {
            return true;
        }
        // 198.51.100.0/24 (TEST-NET-2)
        if (b0 == 198 && b1 == 51 && b2 == 100) {
            return true;
        }
        // 203.0.113.0/24 (TEST-NET-3)
        if (b0 == 203 && b1 == 0 && b2 == 113) {
            return true;
        }
        // 224.0.0.0/4 (multicast) & 240.0.0.0/4 (reserved / broadcast 255.255.255.255)
        return b0 >= 224;
    }

    private static boolean isRefusedIpv6Bytes(byte[] b) {
        boolean first10Zero = true;
        for (int i = 0; i < 10; i++) {
            if (b[i] != 0) {
                first10Zero = false;
                break;
            }
        }
        // IPv4-mapped IPv6 ::ffff:0:0/96 — unconditionally refused regardless of embedded IPv4!
        if (first10Zero && (b[10] & 0xFF) == 0xFF && (b[11] & 0xFF) == 0xFF) {
            return true;
        }
        // Unspecified ::/128, loopback ::1/128, and deprecated IPv4-compatible ::/96
        if (first10Zero && b[10] == 0 && b[11] == 0) {
            return true;
        }
        // IPv4-translated ::ffff:0:0:0/96
        boolean first8Zero = true;
        for (int i = 0; i < 8; i++) {
            if (b[i] != 0) {
                first8Zero = false;
                break;
            }
        }
        if (first8Zero
                && (b[8] & 0xFF) == 0xFF
                && (b[9] & 0xFF) == 0xFF
                && b[10] == 0
                && b[11] == 0) {
            return true;
        }

        int b0 = b[0] & 0xFF;
        int b1 = b[1] & 0xFF;
        int b2 = b[2] & 0xFF;
        int b3 = b[3] & 0xFF;
        int b4 = b[4] & 0xFF;
        int b5 = b[5] & 0xFF;

        // Discard-Only 100::/64
        if (b0 == 0x01 && b1 == 0x00 && b2 == 0 && b3 == 0 && b4 == 0 && b5 == 0 && b[6] == 0 && b[7] == 0) {
            return true;
        }
        // NAT64 well-known 64:ff9b::/96 and local-use 64:ff9b:1::/48
        if (b0 == 0x00 && b1 == 0x64 && b2 == 0xFF && b3 == 0x9B) {
            boolean wellKnown = true;
            for (int i = 4; i < 12; i++) {
                if (b[i] != 0) {
                    wellKnown = false;
                    break;
                }
            }
            if (wellKnown || (b4 == 0x00 && b5 == 0x01)) {
                return true;
            }
        }
        // Teredo 2001:0000::/32
        if (b0 == 0x20 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) {
            return true;
        }
        // Benchmarking 2001:2::/48
        if (b0 == 0x20 && b1 == 0x01 && b2 == 0x00 && b3 == 0x02 && b4 == 0x00 && b5 == 0x00) {
            return true;
        }
        // Documentation 2001:db8::/32
        if (b0 == 0x20 && b1 == 0x01 && b2 == 0x0D && b3 == 0xB8) {
            return true;
        }
        // 6to4 2002::/16
        if (b0 == 0x20 && b1 == 0x02) {
            return true;
        }
        // Unique Local Address (ULA) fc00::/7 (includes AWS IPv6 IMDS fd00:ec2::254)
        if ((b0 & 0xFE) == 0xFC) {
            return true;
        }
        // Link-local fe80::/10
        if (b0 == 0xFE && (b1 & 0xC0) == 0x80) {
            return true;
        }
        // Deprecated site-local fec0::/10
        if (b0 == 0xFE && (b1 & 0xC0) == 0xC0) {
            return true;
        }
        // Multicast ff00::/8
        return b0 == 0xFF;
    }
}
