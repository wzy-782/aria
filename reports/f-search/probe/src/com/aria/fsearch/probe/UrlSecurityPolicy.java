package com.aria.fsearch.probe;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * URL allowlist and SSRF security validator aligned with Gate 1 Rulings Q2 &amp; M-04.
 *
 * <p>Enforces:
 * <ul>
 *   <li>Two-tier fail-closed allowlist: Tier 1 static allowlist + Tier 2 cross-verified official
 *       mod wiki hosts (matching JAR eTLD+1 or vetted doc platforms, rejecting denylisted domains)</li>
 *   <li>HTTPS:443 only, zero userinfo, zero {@code file://}, zero direct IP literals (including
 *       dotted octal/hex/shorthand forms like {@code 0177.0.0.1}, {@code 127.1}, {@code 0x7f000001}
 *       and IPv4-mapped IPv6 {@code [::ffff:127.0.0.1]})</li>
 *   <li>Injectable {@link DnsResolver} validating every resolved IP against loopback, RFC1918,
 *       link-local ({@code 169.254.0.0/16}, {@code fe80::/10}), CGNAT ({@code 100.64.0.0/10}),
 *       IPv6 ULA ({@code fc00::/7}), IPv4-mapped IPv6 ({@code ::ffff:0:0/96}), multicast, and reserved ranges</li>
 *   <li>Offline loopback test mode permits ONLY explicitly pinned {@code http://127.0.0.1:<port>}
 *       endpoints while still enforcing strict production SSRF checks on all redirect targets and
 *       non-stub URLs</li>
 * </ul>
 */
public final class UrlSecurityPolicy {

    @FunctionalInterface
    public interface DnsResolver {
        /** Returns textual IPv4/IPv6 addresses resolved for {@code host} (offline mockable in PoC). */
        List<String> resolveIpLiterals(String host) throws UnknownHostException;
    }

    public static final Set<String> TIER1_STATIC_ALLOWLIST = Set.of(
            "api.modrinth.com",
            "minecraft.wiki",
            "zh.minecraft.wiki",
            "docs.neoforged.net",
            "api.github.com",
            "github.com",
            "raw.githubusercontent.com");

    public static final Set<String> VETTED_DOC_PLATFORM_SUFFIXES = Set.of(
            ".github.io",
            ".readthedocs.io",
            ".gitbook.io");

    public static final Set<String> HOST_DENYLIST = Set.of(
            "bit.ly",
            "tinyurl.com",
            "t.co",
            "discord.gg",
            "discord.com",
            "fandom.com",
            "mcmod.cn",
            "adf.ly");

    private static final Pattern STRICT_DECIMAL_IPV4 =
            Pattern.compile("^(?:\\d{1,3}\\.){3}\\d{1,3}$");
    private static final Pattern NUMERIC_OR_HEX_DOT_SEGMENT =
            Pattern.compile("^(?:0[xX][0-9a-fA-F]+|0[0-7]+|\\d+)$");

    private final Set<String> tier1AllowedDomains;
    private final Set<String> tier2VerifiedDomains;
    private final Set<Integer> pinnedLoopbackPorts;
    private final DnsResolver dnsResolver;

    private UrlSecurityPolicy(
            Set<String> tier1AllowedDomains,
            Set<String> tier2VerifiedDomains,
            Set<Integer> pinnedLoopbackPorts,
            DnsResolver dnsResolver) {
        this.tier1AllowedDomains = Set.copyOf(tier1AllowedDomains);
        this.tier2VerifiedDomains = Set.copyOf(tier2VerifiedDomains);
        this.pinnedLoopbackPorts = Set.copyOf(pinnedLoopbackPorts);
        this.dnsResolver = dnsResolver;
    }

    /**
     * Offline-safe production policy with an injectable {@link DnsResolver} (never triggers real
     * external DNS if a mock resolver is supplied).
     */
    public static UrlSecurityPolicy productionWithResolver(
            DnsResolver dnsResolver,
            Set<String> tier2VerifiedDomains) {
        return new UrlSecurityPolicy(
                TIER1_STATIC_ALLOWLIST,
                tier2VerifiedDomains == null ? Set.of() : tier2VerifiedDomains,
                Set.of(),
                dnsResolver);
    }

    public static UrlSecurityPolicy productionOfflineNoDns() {
        return productionWithResolver(
                host -> {
                    throw new UnknownHostException("Offline PoC forbids live external DNS for: " + host);
                },
                Set.of());
    }

    public static UrlSecurityPolicy offlineLoopbackStubOnly(int... pinnedPorts) {
        Set<Integer> ports = new LinkedHashSet<>();
        for (int p : pinnedPorts) {
            if (p <= 0 || p > 65535) {
                throw new IllegalArgumentException("Invalid pinned loopback port: " + p);
            }
            ports.add(p);
        }
        return new UrlSecurityPolicy(
                TIER1_STATIC_ALLOWLIST,
                Set.of(),
                ports,
                host -> {
                    throw new UnknownHostException("Offline loopback mode forbids external DNS for: " + host);
                });
    }

    public record ValidationResult(boolean allowed, String reasonCode, String detail) {
        public static ValidationResult allow() {
            return new ValidationResult(true, "OK", "");
        }

        public static ValidationResult block(String reasonCode, String detail) {
            return new ValidationResult(false, reasonCode, detail);
        }
    }

    /**
     * Evaluates Gate 1 Ruling Q2 Tier-2 cross-verification for an official mod wiki host:
     * returns {@code true} ONLY when the candidate {@code wikiUrl} host is NOT denylisted, is HTTPS,
     * and either shares the registered eTLD+1 domain of the installed JAR's {@code jarHomepageUrl}
     * OR sits on a vetted documentation platform ({@code *.github.io}, {@code *.readthedocs.io},
     * {@code *.gitbook.io}), AND matches a verified Modrinth/CurseForge project {@code verifiedProjectWikiUrl}.
     */
    public static boolean isCrossVerifiedTier2ModWikiHost(
            String candidateWikiUrl,
            String verifiedProjectWikiUrl,
            String jarHomepageUrl) {
        String candHost = extractNormalizedHttpsHost(candidateWikiUrl);
        String projHost = extractNormalizedHttpsHost(verifiedProjectWikiUrl);
        if (candHost.isEmpty() || projHost.isEmpty() || !candHost.equals(projHost)) {
            return false;
        }
        if (isDenylistedHost(candHost)) {
            return false;
        }
        for (String suffix : VETTED_DOC_PLATFORM_SUFFIXES) {
            if (candHost.endsWith(suffix) && candHost.length() > suffix.length()) {
                return true;
            }
        }
        String jarHost = extractNormalizedHttpsHost(jarHomepageUrl);
        if (jarHost.isEmpty()) {
            return false;
        }
        String candReg = approximateEtldPlusOne(candHost);
        String jarReg = approximateEtldPlusOne(jarHost);
        return !candReg.isEmpty() && candReg.equals(jarReg);
    }

    /**
     * Validates an outbound fetch URL under this policy (pinned loopback stub OR production).
     */
    public ValidationResult validateFetchUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return ValidationResult.block("EMPTY_URL", "URL must not be blank");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException ex) {
            return ValidationResult.block("MALFORMED_URL", ex.getMessage());
        }

        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (uri.getRawUserInfo() != null) {
            return ValidationResult.block("USERINFO_FORBIDDEN", "Embedded credentials in URL are forbidden");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            return ValidationResult.block("MISSING_HOST", "URL missing host");
        }
        String normalizedHost = host.toLowerCase(Locale.ROOT);

        if (!pinnedLoopbackPorts.isEmpty()) {
            if ("http".equals(scheme)
                    && "127.0.0.1".equals(normalizedHost)
                    && pinnedLoopbackPorts.contains(uri.getPort())) {
                return ValidationResult.allow();
            }
            ValidationResult prodCheck = validateProductionUrl(rawUrl, false);
            if (!prodCheck.allowed()) {
                return prodCheck;
            }
            return ValidationResult.block(
                    "OFFLINE_POC_NON_STUB_BLOCKED",
                    "Offline PoC mode blocks non-stub remote host: " + normalizedHost);
        }

        return validateProductionUrl(rawUrl, true);
    }

    /**
     * Strict production URL &amp; SSRF validation (runs pre-flight DNS IP validation via
     * {@link DnsResolver} when {@code checkDns} is {@code true}).
     */
    public ValidationResult validateProductionUrl(String rawUrl) {
        return validateProductionUrl(rawUrl, true);
    }

    public ValidationResult validateProductionUrl(String rawUrl, boolean checkDns) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return ValidationResult.block("EMPTY_URL", "URL must not be blank");
        }
        URI uri;
        try {
            uri = URI.create(rawUrl.trim());
        } catch (IllegalArgumentException ex) {
            return ValidationResult.block("MALFORMED_URL", ex.getMessage());
        }

        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if ("file".equals(scheme)) {
            return ValidationResult.block("FILE_SCHEME_FORBIDDEN", "Local file:// URLs are forbidden");
        }
        if (uri.getRawUserInfo() != null
                || (uri.getRawAuthority() != null && uri.getRawAuthority().contains("@"))) {
            return ValidationResult.block("USERINFO_FORBIDDEN", "Embedded credentials in URL are forbidden");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            // JDK URI.getHost() returns null for shorthand/obfuscated numeric authorities like "127.1"
            String fallbackAuth = extractHostFromRawAuthority(uri.getRawAuthority());
            if (!fallbackAuth.isEmpty()) {
                String fallbackIpReason = classifyIpLiteralOrObfuscated(fallbackAuth.toLowerCase(Locale.ROOT));
                if (fallbackIpReason != null) {
                    return ValidationResult.block(fallbackIpReason, "Blocked obfuscated/IP authority: " + fallbackAuth);
                }
            }
            return ValidationResult.block("MISSING_HOST", "URL missing host");
        }
        String normalizedHost = stripTrailingDot(host.toLowerCase(Locale.ROOT));

        // 1. Block all IP literals (strict IPv4, octal/hex/short IPv4, IPv6, IPv4-mapped IPv6).
        String ipBlockReason = classifyIpLiteralOrObfuscated(normalizedHost);
        if (ipBlockReason != null) {
            return ValidationResult.block(ipBlockReason, "Blocked IP/obfuscated literal: " + normalizedHost);
        }

        // 2. Enforce HTTPS on default port 443 only.
        if (!"https".equals(scheme)) {
            return ValidationResult.block(
                    "NON_HTTPS_FORBIDDEN",
                    "Only https:// is permitted in production (got " + scheme + ")");
        }
        int port = uri.getPort();
        if (port != -1 && port != 443) {
            return ValidationResult.block("NON_STANDARD_PORT", "Only default port 443 is allowed (got " + port + ")");
        }

        // 3. Block localhost / local domains & denylisted hosts.
        if ("localhost".equals(normalizedHost)
                || normalizedHost.endsWith(".localhost")
                || normalizedHost.endsWith(".local")) {
            return ValidationResult.block("SSRF_LOOPBACK_HOST", "Loopback/local hostnames are blocked: " + normalizedHost);
        }
        if (isDenylistedHost(normalizedHost)) {
            return ValidationResult.block("HOST_DENYLISTED", "Host is on security denylist: " + normalizedHost);
        }

        // 4. Enforce Tier 1 static OR Tier 2 cross-verified allowlist (fail-closed).
        if (!tier1AllowedDomains.contains(normalizedHost) && !tier2VerifiedDomains.contains(normalizedHost)) {
            return ValidationResult.block("DOMAIN_NOT_ALLOWLISTED", "Host not in Tier 1/Tier 2 allowlist: " + normalizedHost);
        }

        // 5. Pre-flight DNS-to-IP SSRF check (offline mockable via DnsResolver).
        if (checkDns && dnsResolver != null) {
            List<String> resolvedIps;
            try {
                resolvedIps = dnsResolver.resolveIpLiterals(normalizedHost);
            } catch (UnknownHostException ex) {
                return ValidationResult.block("DNS_RESOLUTION_FAILED", ex.getMessage());
            }
            if (resolvedIps == null || resolvedIps.isEmpty()) {
                return ValidationResult.block("DNS_RESOLUTION_EMPTY", "DNS returned no IP addresses for " + normalizedHost);
            }
            for (String ipLiteral : resolvedIps) {
                String resolvedBlock = classifyResolvedIpForSsrf(ipLiteral);
                if (resolvedBlock != null) {
                    return ValidationResult.block(
                            resolvedBlock,
                            "DNS for " + normalizedHost + " resolved to non-public IP: " + ipLiteral);
                }
            }
        }

        return ValidationResult.allow();
    }

    /**
     * Classifies a host string as a blocked IP literal (returns {@code null} for regular hostnames).
     */
    public static String classifyIpLiteralOrObfuscated(String host) {
        String unwrapped = unwrapBrackets(host);

        // IPv4-mapped IPv6 literal check before InetAddress silently unwraps to Inet4Address.
        if (unwrapped.toLowerCase(Locale.ROOT).startsWith("::ffff:")) {
            return "SSRF_IPV4_MAPPED_IPV6";
        }

        // Detect dotted or single-label obfuscated IPv4: 0177.0.0.1, 0x7f.0.0.1, 127.1, 127.0.1, 2130706433, 0x7f000001
        if (isObfuscatedNumericIpv4(unwrapped)) {
            return "SSRF_OBFUSCATED_IP";
        }

        boolean looksLikeIp = STRICT_DECIMAL_IPV4.matcher(unwrapped).matches() || unwrapped.contains(":");
        if (!looksLikeIp) {
            return null;
        }

        String cidrBlock = classifyResolvedIpForSsrf(unwrapped);
        return cidrBlock != null ? cidrBlock : "SSRF_DIRECT_IP_FORBIDDEN";
    }

    /**
     * Classifies a resolved IP literal against all non-public SSRF ranges (returns {@code null}
     * ONLY for globally routable public unicast IPv4/IPv6 addresses).
     */
    public static String classifyResolvedIpForSsrf(String rawIpLiteral) {
        if (rawIpLiteral == null || rawIpLiteral.isBlank()) {
            return "SSRF_INVALID_IP";
        }
        String unwrapped = unwrapBrackets(rawIpLiteral.trim()).toLowerCase(Locale.ROOT);
        if (unwrapped.startsWith("::ffff:")) {
            return "SSRF_IPV4_MAPPED_IPV6";
        }
        if (isObfuscatedNumericIpv4(unwrapped)) {
            return "SSRF_OBFUSCATED_IP";
        }
        try {
            InetAddress addr = InetAddress.getByName(unwrapped);
            byte[] bytes = addr.getAddress();
            if (bytes.length == 4) {
                return classifyIpv4Bytes(bytes);
            }
            if (bytes.length == 16) {
                return classifyIpv6Bytes(bytes);
            }
            return "SSRF_INVALID_IP";
        } catch (UnknownHostException ex) {
            return "SSRF_INVALID_IP";
        }
    }

    private static String classifyIpv4Bytes(byte[] b) {
        int b0 = b[0] & 0xFF;
        int b1 = b[1] & 0xFF;

        if (b0 == 127) {
            return "SSRF_LOOPBACK_IP";
        }
        if (b0 == 169 && b1 == 254) {
            return "SSRF_LINK_LOCAL_METADATA";
        }
        if (b0 == 10
                || (b0 == 172 && (b1 >= 16 && b1 <= 31))
                || (b0 == 192 && b1 == 168)) {
            return "SSRF_PRIVATE_RFC1918";
        }
        // RFC 6598 Carrier-Grade NAT 100.64.0.0/10 (NOT covered by Java InetAddress.isSiteLocalAddress)
        if (b0 == 100 && (b1 & 0xC0) == 64) {
            return "SSRF_CGNAT_IP";
        }
        // 0.0.0.0/8 (unspecified), 224.0.0.0/4 (multicast), 240.0.0.0/4 (reserved)
        if (b0 == 0 || b0 >= 224) {
            return "SSRF_RESERVED_OR_MULTICAST_IP";
        }
        return null; // Public unicast IPv4
    }

    private static String classifyIpv6Bytes(byte[] b) {
        // IPv4-mapped IPv6 ::ffff:0:0/96
        boolean allZeroFirst10 = true;
        for (int i = 0; i < 10; i++) {
            if (b[i] != 0) {
                allZeroFirst10 = false;
                break;
            }
        }
        if (allZeroFirst10 && (b[10] & 0xFF) == 0xFF && (b[11] & 0xFF) == 0xFF) {
            return "SSRF_IPV4_MAPPED_IPV6";
        }
        // Loopback ::1
        boolean loopback = true;
        for (int i = 0; i < 15; i++) {
            if (b[i] != 0) {
                loopback = false;
                break;
            }
        }
        if (loopback && b[15] == 1) {
            return "SSRF_LOOPBACK_IP";
        }
        // Unspecified ::
        if (loopback && b[15] == 0) {
            return "SSRF_RESERVED_OR_MULTICAST_IP";
        }
        int b0 = b[0] & 0xFF;
        int b1 = b[1] & 0xFF;
        // Link-local fe80::/10
        if (b0 == 0xFE && (b1 & 0xC0) == 0x80) {
            return "SSRF_LINK_LOCAL_METADATA";
        }
        // IPv6 Unique Local Address (ULA) fc00::/7 (NOT covered by Java InetAddress.isSiteLocalAddress)
        if ((b0 & 0xFE) == 0xFC) {
            return "SSRF_IPV6_ULA";
        }
        // Multicast ff00::/8
        if (b0 == 0xFF) {
            return "SSRF_RESERVED_OR_MULTICAST_IP";
        }
        return null; // Public unicast IPv6
    }

    private static boolean isObfuscatedNumericIpv4(String host) {
        if (host.isEmpty() || host.contains(":")) {
            return false;
        }
        String[] parts = host.split("\\.", -1);
        if (parts.length < 1 || parts.length > 4) {
            return false;
        }
        for (String part : parts) {
            if (part.isEmpty() || !NUMERIC_OR_HEX_DOT_SEGMENT.matcher(part).matches()) {
                return false;
            }
        }
        // All dot-segments are numeric/octal/hex.
        // If not 4 strictly-decimal non-leading-zero segments (0-255), it's an obfuscated IP literal!
        if (parts.length != 4) {
            return true;
        }
        for (String part : parts) {
            if (part.startsWith("0x") || part.startsWith("0X")) {
                return true;
            }
            if (part.length() > 1 && part.startsWith("0")) {
                return true; // Octal segment e.g. 0177.0.0.1
            }
            try {
                int val = Integer.parseInt(part);
                if (val < 0 || val > 255) {
                    return true;
                }
            } catch (NumberFormatException ex) {
                return true;
            }
        }
        return false;
    }

    private static boolean isDenylistedHost(String host) {
        for (String denied : HOST_DENYLIST) {
            if (host.equals(denied) || host.endsWith("." + denied)) {
                return true;
            }
        }
        return false;
    }

    private static String extractNormalizedHttpsHost(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return "";
        }
        try {
            URI uri = URI.create(rawUrl.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
                return "";
            }
            return stripTrailingDot(uri.getHost().toLowerCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return "";
        }
    }

    private static String approximateEtldPlusOne(String host) {
        String[] parts = host.split("\\.");
        if (parts.length < 2) {
            return "";
        }
        return parts[parts.length - 2] + "." + parts[parts.length - 1];
    }

    private static String extractHostFromRawAuthority(String rawAuthority) {
        if (rawAuthority == null || rawAuthority.isBlank()) {
            return "";
        }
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

    private static String unwrapBrackets(String host) {
        if (host.startsWith("[") && host.endsWith("]")) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }

    private static String stripTrailingDot(String host) {
        int end = host.length();
        while (end > 0 && host.charAt(end - 1) == '.') {
            end--;
        }
        return host.substring(0, end);
    }
}
