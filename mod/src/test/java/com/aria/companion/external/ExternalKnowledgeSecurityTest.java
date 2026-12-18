package com.aria.companion.external;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.external.ExternalHttpTransport.FailureKind;
import com.aria.companion.external.ExternalHttpTransport.TransportFailureException;
import com.aria.companion.external.ExternalHttpTransport.TransportResponse;
import com.aria.companion.external.LoopbackStubHttpTransport.ManualCancellationToken;
import com.aria.companion.external.LoopbackStubHttpTransport.MutableClock;
import com.aria.companion.protocol.CancellationToken;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPOutputStream;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Comprehensive security & SSRF test suite for Wave 2 external retrieval:
 * URL syntax, IP literals, denylisted hosts, every refused DNS IP range (incl. IPv4-mapped IPv6
 * and mixed multi-A answers), redirect SSRF & hop limits, body size caps (Content-Length &
 * chunked), content-type allowlist, and direct loopback TLS tests of {@link PinnedTlsHttpTransport}.
 */
class ExternalKnowledgeSecurityTest {

    private static final long BASE_TIME_MS = 1_797_552_000_000L; // 2026-12-18T00:00:00Z

    @ParameterizedTest
    @ValueSource(strings = {
            "file:///etc/passwd",
            "http://docs.example.com/guide",
            "ftp://docs.example.com/guide",
            "javascript:alert(1)",
            "https://docs.example.com:8443/guide",
            "https://docs.example.com:80/guide",
            "https://docs.example.com:444/guide",
            "https://docs.example.com:/guide",
            "https://user:pass@docs.example.com/guide",
            "https://secret@docs.example.com/guide",
            "https://127.0.0.1/admin",
            "https://0177.0.0.1/admin",
            "https://127.1/admin",
            "https://0x7f000001/admin",
            "https://2130706433/admin",
            "https://[::1]/admin",
            "https://[::ffff:127.0.0.1]/admin",
            "https://93.184.216.34/docs",
            "https://localhost/internal",
            "https://sub.localhost/internal",
            "https://service.local/internal",
            "https://metadata.internal/latest",
            "https://docs.example.com\\@evil.com/guide",
            "https://docs.example.com/guide\r\nX-Injected: 1",
            "https://docs.example.com/guide\u202Etxt"
    })
    void refusesUnsafeUrlSchemesPortsUserinfoControlCharsAndIpLiterals(String unsafeUrl) throws Exception {
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) ->
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "should never be reached"))) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            SafeExternalHttpClient client = new SafeExternalHttpClient(
                    stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, clock, 0L);

            FetchOutcome outcome = client.get(unsafeUrl, "text/html", BASE_TIME_MS + 5_000L, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.BLOCKED_POLICY, outcome.status(), "URL must be refused: " + unsafeUrl);
            assertEquals("", outcome.bodyText());
            assertEquals(0, stub.requestCount(), "Refused URL must trigger ZERO transport requests: " + unsafeUrl);
        }
    }

    @Test
    void refusesUrlExceedingMaxLength() throws Exception {
        String longUrl = "https://docs.example.com/" + "a".repeat(UrlSecurityPolicy.MAX_URL_LENGTH);
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) ->
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "nope"))) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            SafeExternalHttpClient client = new SafeExternalHttpClient(
                    stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, clock, 0L);

            FetchOutcome outcome = client.get(longUrl, "text/html", BASE_TIME_MS + 5_000L, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.BLOCKED_POLICY, outcome.status());
            assertEquals(0, stub.requestCount());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "https://mcmod.cn/item/123.html",
            "https://www.mcmod.cn/class/123.html",
            "https://api.mcmod.cn/v1/item",
            "https://curseforge.com/minecraft/mc-mods/example",
            "https://www.curseforge.com/minecraft/mc-mods/example",
            "https://minecraft.fandom.com/wiki/Redstone",
            "https://fandom.com/wiki/Test",
            "https://reddit.com/r/feedthebeast",
            "https://old.reddit.com/r/Minecraft",
            "https://bilibili.com/video/BV1xx",
            "https://www.bilibili.com/video/BV1xx",
            "https://tieba.baidu.com/p/123456",
            "https://google.com/search?q=minecraft",
            "https://www.google.com/search?q=minecraft",
            "https://api.tavily.com/search",
            "https://discord.gg/invite",
            "https://9minecraft.net/some-mod"
    })
    void refusesAllDenylistedHostsAndSubdomainsWithZeroRequests(String deniedUrl) throws Exception {
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) ->
                LoopbackStubHttpTransport.sendText(ex, 200, "text/html", "<p>never</p>"))) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            SafeExternalHttpClient client = new SafeExternalHttpClient(
                    stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, clock, 0L);

            FetchOutcome outcome = client.get(deniedUrl, "text/html", BASE_TIME_MS + 5_000L, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.BLOCKED_POLICY, outcome.status(), "Denylisted URL must fail closed: " + deniedUrl);
            assertEquals("", outcome.bodyText());
            assertEquals(0, stub.requestCount(), "Denylisted URL must make ZERO network calls: " + deniedUrl);
        }
    }

    @Test
    void refusesEveryNonPublicDnsRangeAndMixedMultiRecordAnswers() throws Exception {
        // Every single required refused range (raw bytes + InetAddress)
        Map<String, InetAddress[]> refusedCases = new LinkedHashMap<>();
        // Loopback
        refusedCases.put("loopback-v4", new InetAddress[] {ip4(127, 0, 0, 1)});
        refusedCases.put("loopback-v4-high", new InetAddress[] {ip4(127, 255, 255, 254)});
        refusedCases.put("loopback-v6", new InetAddress[] {InetAddress.getByName("::1")});
        // RFC 1918
        refusedCases.put("rfc1918-10", new InetAddress[] {ip4(10, 0, 0, 1)});
        refusedCases.put("rfc1918-172", new InetAddress[] {ip4(172, 16, 0, 1)});
        refusedCases.put("rfc1918-172-hi", new InetAddress[] {ip4(172, 31, 255, 254)});
        refusedCases.put("rfc1918-192", new InetAddress[] {ip4(192, 168, 1, 1)});
        // Link-local
        refusedCases.put("linklocal-v4", new InetAddress[] {ip4(169, 254, 1, 1)});
        refusedCases.put("linklocal-v6", new InetAddress[] {InetAddress.getByName("fe80::1")});
        // Cloud metadata
        refusedCases.put("imds-aws-gcp", new InetAddress[] {ip4(169, 254, 169, 254)});
        refusedCases.put("imds-ecs", new InetAddress[] {ip4(169, 254, 170, 2)});
        refusedCases.put("imds-aws-v6", new InetAddress[] {InetAddress.getByName("fd00:ec2::254")});
        // CGNAT
        refusedCases.put("cgnat-lo", new InetAddress[] {ip4(100, 64, 0, 1)});
        refusedCases.put("cgnat-hi", new InetAddress[] {ip4(100, 127, 255, 254)});
        // ULA
        refusedCases.put("ula-fc", new InetAddress[] {InetAddress.getByName("fc00::1")});
        refusedCases.put("ula-fd", new InetAddress[] {InetAddress.getByName("fd12:3456:789a::1")});
        // IPv4-mapped IPv6 (both loopback and public embedded IPv4 via explicit Inet6Address!)
        byte[] mappedLoopback = ipv4MappedIpv6Bytes(127, 0, 0, 1);
        byte[] mappedPublic = ipv4MappedIpv6Bytes(93, 184, 216, 34);
        assertTrue(UrlSecurityPolicy.isRefusedRawAddress(mappedLoopback), "::ffff:127.0.0.1 raw bytes must be refused");
        assertTrue(UrlSecurityPolicy.isRefusedRawAddress(mappedPublic), "::ffff:93.184.216.34 raw bytes must be refused");
        refusedCases.put("mapped-v6-loopback-getbyname", new InetAddress[] {InetAddress.getByName("::ffff:127.0.0.1")});
        refusedCases.put("mapped-v6-loopback-inet6", new InetAddress[] {Inet6Address.getByAddress("evil.example", mappedLoopback, -1)});
        refusedCases.put("mapped-v6-public-inet6", new InetAddress[] {Inet6Address.getByAddress("evil.example", mappedPublic, -1)});
        // Unspecified
        refusedCases.put("unspecified-v4", new InetAddress[] {ip4(0, 0, 0, 0)});
        refusedCases.put("unspecified-v6", new InetAddress[] {InetAddress.getByName("::")});
        // Multicast
        refusedCases.put("multicast-v4", new InetAddress[] {ip4(224, 0, 0, 1)});
        refusedCases.put("multicast-v6", new InetAddress[] {InetAddress.getByName("ff02::1")});
        // Broadcast / Reserved / TEST-NET / Transition tunnels / Deprecated site-local
        refusedCases.put("broadcast", new InetAddress[] {ip4(255, 255, 255, 255)});
        refusedCases.put("testnet-1", new InetAddress[] {ip4(192, 0, 2, 1)});
        refusedCases.put("testnet-2", new InetAddress[] {ip4(198, 51, 100, 1)});
        refusedCases.put("testnet-3", new InetAddress[] {ip4(203, 0, 113, 1)});
        refusedCases.put("nat64", new InetAddress[] {InetAddress.getByName("64:ff9b::5db8:d822")});
        refusedCases.put("6to4", new InetAddress[] {InetAddress.getByName("2002:5db8:d822::1")});
        refusedCases.put("teredo", new InetAddress[] {InetAddress.getByName("2001:0000:4136:e378::1")});
        refusedCases.put("sitelocal-v6", new InetAddress[] {InetAddress.getByName("fec0::1")});
        // Mixed public + private multi-A-record answer MUST fail closed!
        refusedCases.put("mixed-public-plus-rfc1918", new InetAddress[] {
                LoopbackStubHttpTransport.publicIpv4(), ip4(10, 0, 0, 5)
        });
        refusedCases.put("mixed-public-plus-imds", new InetAddress[] {
                LoopbackStubHttpTransport.publicIpv4(), ip4(169, 254, 169, 254)
        });
        refusedCases.put("mixed-public-plus-loopback-v6", new InetAddress[] {
                LoopbackStubHttpTransport.publicIpv4(), InetAddress.getByName("::1")
        });

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) ->
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "secret"))) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);

            for (Map.Entry<String, InetAddress[]> entry : refusedCases.entrySet()) {
                DnsResolver resolver = host -> entry.getValue();
                SafeExternalHttpClient client = new SafeExternalHttpClient(stub, resolver, null, clock, 0L);

                FetchOutcome outcome = client.get(
                        "https://docs." + entry.getKey() + ".example/guide",
                        "text/html",
                        BASE_TIME_MS + 5_000L,
                        CancellationToken.NONE);
                assertEquals(
                        FetchOutcome.Status.BLOCKED_POLICY,
                        outcome.status(),
                        "DNS range '" + entry.getKey() + "' MUST be refused");
                assertEquals("", outcome.bodyText());
            }
            assertEquals(0, stub.requestCount(), "ZERO transport requests allowed for any refused DNS range");
        }

        // Confirm genuine public IPv4 & IPv6 are allowed
        assertFalse(UrlSecurityPolicy.isRefusedAddress(LoopbackStubHttpTransport.publicIpv4()));
        assertFalse(UrlSecurityPolicy.isRefusedAddress(InetAddress.getByName("2606:2800:220:1:248:1893:25c8:1946")));
    }

    @Test
    void refusesRedirectsToPrivateAddressesAndEnforcesRedirectHopLimit() throws Exception {
        Map<String, InetAddress[]> dnsMap = Map.of(
                "internal-10.example", new InetAddress[] {ip4(10, 0, 0, 5)},
                "internal-imds.example", new InetAddress[] {ip4(169, 254, 169, 254)},
                "internal-loopback.example", new InetAddress[] {ip4(127, 0, 0, 1)});

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            switch (req.path()) {
                case "/redir-literal-loopback" -> LoopbackStubHttpTransport.sendRedirect(ex, 302, "https://127.0.0.1/secret");
                case "/redir-literal-imds" -> LoopbackStubHttpTransport.sendRedirect(ex, 302, "https://169.254.169.254/latest/meta-data/");
                case "/redir-dns-rfc1918" -> LoopbackStubHttpTransport.sendRedirect(ex, 302, "https://internal-10.example/secret");
                case "/redir-dns-imds" -> LoopbackStubHttpTransport.sendRedirect(ex, 302, "https://internal-imds.example/latest");
                case "/redir-dns-loopback" -> LoopbackStubHttpTransport.sendRedirect(ex, 302, "https://internal-loopback.example/secret");
                case "/redir-denylisted" -> LoopbackStubHttpTransport.sendRedirect(ex, 302, "https://www.mcmod.cn/class/1.html");
                case "/hop-1" -> LoopbackStubHttpTransport.sendRedirect(ex, 301, "/final-1");
                case "/final-1" -> LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "arrived-after-1-hop");
                case "/hop-2a" -> LoopbackStubHttpTransport.sendRedirect(ex, 302, "/hop-2b");
                case "/hop-2b" -> LoopbackStubHttpTransport.sendRedirect(ex, 307, "/final-2");
                case "/final-2" -> LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "arrived-after-2-hops");
                case "/hop-3a" -> LoopbackStubHttpTransport.sendRedirect(ex, 302, "/hop-3b");
                case "/hop-3b" -> LoopbackStubHttpTransport.sendRedirect(ex, 302, "/hop-3c");
                case "/hop-3c" -> LoopbackStubHttpTransport.sendRedirect(ex, 302, "/final-3-never");
                case "/final-3-never" -> LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "MUST NOT REACH");
                default -> LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
            }
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            SafeExternalHttpClient client = new SafeExternalHttpClient(
                    stub, LoopbackStubHttpTransport.mappedDns(dnsMap), null, clock, 0L);
            long deadline = BASE_TIME_MS + 10_000L;

            for (String ssrfPath : List.of(
                    "/redir-literal-loopback",
                    "/redir-literal-imds",
                    "/redir-dns-rfc1918",
                    "/redir-dns-imds",
                    "/redir-dns-loopback",
                    "/redir-denylisted")) {
                FetchOutcome outcome = client.get("https://docs.redirect.example" + ssrfPath, "text/html", deadline, CancellationToken.NONE);
                assertEquals(FetchOutcome.Status.BLOCKED_POLICY, outcome.status(), "Redirect must be blocked: " + ssrfPath);
                assertEquals("", outcome.bodyText());
            }
            assertEquals(0, stub.countForHost("127.0.0.1"));
            assertEquals(0, stub.countForHost("169.254.169.254"));
            assertEquals(0, stub.countForHost("internal-10.example"));
            assertEquals(0, stub.countForHost("internal-imds.example"));
            assertEquals(0, stub.countForHost("internal-loopback.example"));
            assertEquals(0, stub.countForHost("www.mcmod.cn"));

            // 1 redirect hop succeeds
            FetchOutcome oneHop = client.get("https://docs.redirect.example/hop-1", "text/plain", deadline, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.OK, oneHop.status());
            assertEquals("arrived-after-1-hop", oneHop.bodyText());

            // 2 redirect hops succeeds
            FetchOutcome twoHops = client.get("https://docs.redirect.example/hop-2a", "text/plain", deadline, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.OK, twoHops.status());
            assertEquals("arrived-after-2-hops", twoHops.bodyText());

            // 3 redirect hops (> MAX_REDIRECTS=2) refused!
            FetchOutcome threeHops = client.get("https://docs.redirect.example/hop-3a", "text/plain", deadline, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.REDIRECT_LIMIT, threeHops.status());
            assertEquals("", threeHops.bodyText());
            assertEquals(0, stub.countForPath("docs.redirect.example", "/final-3-never"));
            stub.assertAllRequestsHygiene();
        }
    }

    @Test
    void enforcesJsonByteCapAndAllowsLargeHtmlTextUpToOneMiB() throws Exception {
        byte[] exactJson = ("{\"d\":\"" + "a".repeat(UrlSecurityPolicy.MAX_RESPONSE_BYTES - 8) + "\"}")
                .getBytes(StandardCharsets.UTF_8);
        assertEquals(UrlSecurityPolicy.MAX_RESPONSE_BYTES, exactJson.length);
        byte[] overJson = ("{\"d\":\"" + "b".repeat(UrlSecurityPolicy.MAX_RESPONSE_BYTES + 1024) + "\"}")
                .getBytes(StandardCharsets.UTF_8);
        byte[] largeHtml = ("<html><body><p>" + "h".repeat(400_000) + "</p></body></html>")
                .getBytes(StandardCharsets.UTF_8);

        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            switch (req.path()) {
                case "/exact.json" -> LoopbackStubHttpTransport.sendBytes(ex, 200, "application/json", exactJson, Map.of());
                case "/oversized-cl.json" -> LoopbackStubHttpTransport.sendBytes(ex, 200, "application/json", overJson, Map.of());
                case "/oversized-chunked.json" -> LoopbackStubHttpTransport.sendChunkedBytes(ex, 200, "application/json", overJson);
                case "/large-page.html" -> LoopbackStubHttpTransport.sendBytes(ex, 200, "text/html; charset=utf-8", largeHtml, Map.of());
                default -> LoopbackStubHttpTransport.sendText(ex, 404, "text/plain", "not found");
            }
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            SafeExternalHttpClient client = new SafeExternalHttpClient(
                    stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, clock, 0L);
            long deadline = BASE_TIME_MS + 10_000L;

            FetchOutcome exact = client.get("https://docs.size.example/exact.json", "application/json", deadline, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.OK, exact.status());
            assertEquals(UrlSecurityPolicy.MAX_RESPONSE_BYTES, exact.bodyText().length());

            FetchOutcome clOver = client.get("https://docs.size.example/oversized-cl.json", "application/json", deadline, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.BODY_TOO_LARGE, clOver.status());
            assertEquals("", clOver.bodyText());

            FetchOutcome chunkedOver = client.get("https://docs.size.example/oversized-chunked.json", "application/json", deadline, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.BODY_TOO_LARGE, chunkedOver.status());
            assertEquals("", chunkedOver.bodyText());

            // B1: HTML pages > 262 KiB and <= 1 MiB succeed cleanly instead of returning BODY_TOO_LARGE.
            FetchOutcome htmlOk = client.get("https://docs.size.example/large-page.html", "text/html", deadline, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.OK, htmlOk.status());
            assertEquals(largeHtml.length, htmlOk.bodyText().length());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "application/octet-stream",
            "image/png",
            "application/pdf",
            "application/javascript",
            "text/javascript",
            "application/zip",
            ""
    })
    void refusesDisallowedOrMissingContentTypes(String badContentType) throws Exception {
        try (LoopbackStubHttpTransport stub = new LoopbackStubHttpTransport((req, ex) -> {
            if ("/robots.txt".equals(req.path())) {
                LoopbackStubHttpTransport.sendText(ex, 200, "text/plain", "User-agent: *\nAllow: /\n");
                return;
            }
            LoopbackStubHttpTransport.sendBytes(
                    ex, 200, badContentType, "binary-or-script-payload".getBytes(StandardCharsets.UTF_8), Map.of());
        })) {
            MutableClock clock = new MutableClock(BASE_TIME_MS);
            SafeExternalHttpClient client = new SafeExternalHttpClient(
                    stub, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, clock, 0L);

            FetchOutcome outcome = client.get(
                    "https://docs.ctype.example/file", "text/html", BASE_TIME_MS + 5_000L, CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.BAD_CONTENT_TYPE, outcome.status(), "Must reject content-type: " + badContentType);
            assertEquals("", outcome.bodyText());
        }
    }

    @Test
    void enforcesMultiTenantSameSiteIsolation() {
        // Same-site allowed for subdomains of normal domain, REFUSED across multi-tenant hosts
        assertTrue(UrlSecurityPolicy.isSameSite(
                URI.create("https://docs.example.com/"), URI.create("https://wiki.example.com/page")));
        assertFalse(UrlSecurityPolicy.isSameSite(
                URI.create("https://moda.github.io/docs"), URI.create("https://modb.github.io/docs")));
        assertFalse(UrlSecurityPolicy.isSameSite(
                URI.create("https://moda.wiki.gg/wiki/Home"), URI.create("https://modb.wiki.gg/wiki/Home")));
        assertFalse(UrlSecurityPolicy.isSameSite(
                URI.create("https://moda.readthedocs.io/en/latest/"), URI.create("https://modb.readthedocs.io/en/latest/")));
        assertFalse(UrlSecurityPolicy.isSameSite(
                URI.create("https://docs.example.com/"), URI.create("https://www.mcmod.cn/item/1.html")));
        // P3 unified multi-tenant hosts: blogspot, wordpress, S3 / regional S3 buckets must never be same-site
        assertFalse(UrlSecurityPolicy.isSameSite(
                URI.create("https://moda.blogspot.com/post"), URI.create("https://modb.blogspot.com/post")));
        assertFalse(UrlSecurityPolicy.isSameSite(
                URI.create("https://moda.wordpress.com/docs"), URI.create("https://modb.wordpress.com/docs")));
        assertFalse(UrlSecurityPolicy.isSameSite(
                URI.create("https://bucketa.s3.amazonaws.com/doc"), URI.create("https://bucketb.s3.amazonaws.com/doc")));
        assertFalse(UrlSecurityPolicy.isSameSite(
                URI.create("https://bucketa.s3.us-east-1.amazonaws.com/doc"),
                URI.create("https://bucketb.s3.us-east-1.amazonaws.com/doc")));
        assertTrue(UrlSecurityPolicy.isSameSite(
                URI.create("https://bucketa.s3.amazonaws.com/a"), URI.create("https://bucketa.s3.amazonaws.com/b")));
    }

    @Test
    void pinnedTlsTransportConnectsStrictlyToPinnedAddressStripsHeadersGuardsGzipAndCancels(
            @TempDir Path tempDir) throws Exception {
        String logicalHost = "docs.pinned-test.invalid"; // Non-existent .invalid TLD — any secondary DNS would fail!
        SSLContext sslContext = createSelfSignedSslContext(tempDir, logicalHost);

        List<Map<String, String>> observedWireHeaders = new CopyOnWriteArrayList<>();
        AtomicReference<String> serverMode = new AtomicReference<>("ok_gzip");
        CountDownLatch slowRequestStarted = new CountDownLatch(1);
        CountDownLatch releaseSlowServer = new CountDownLatch(1);

        ExecutorService serverPool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "aria-pinned-tls-stub");
            t.setDaemon(true);
            return t;
        });

        try (SSLServerSocket serverSocket = (SSLServerSocket) sslContext.getServerSocketFactory()
                .createServerSocket(0, 16, InetAddress.getLoopbackAddress())) {
            int tlsPort = serverSocket.getLocalPort();

            serverPool.submit(() -> {
                while (!serverSocket.isClosed()) {
                    SSLSocket client;
                    try {
                        client = (SSLSocket) serverSocket.accept();
                    } catch (IOException ex) {
                        break;
                    }
                    serverPool.submit(() -> handleTlsConnection(
                            client, serverMode.get(), observedWireHeaders, slowRequestStarted, releaseSlowServer));
                }
            });

            PinnedTlsHttpTransport transport = new PinnedTlsHttpTransport(sslContext.getSocketFactory(), tlsPort);
            URI logicalUri = URI.create("https://" + logicalHost + "/docs/reactor?lang=en");
            InetAddress pinnedLoopback = InetAddress.getLoopbackAddress();

            // 1. Valid pinned TLS + gzip response + verify sensitive headers are stripped on the wire
            Map<String, String> dirtyHeaders = new LinkedHashMap<>();
            dirtyHeaders.put("User-Agent", SafeExternalHttpClient.USER_AGENT);
            dirtyHeaders.put("Accept", "text/plain");
            dirtyHeaders.put("Authorization", "Bearer top-secret-token");
            dirtyHeaders.put("Cookie", "session=super-secret");
            dirtyHeaders.put("Proxy-Authorization", "Basic dXNlcjpwYXNz");
            dirtyHeaders.put("X-Api-Key", "sk-never-send");
            dirtyHeaders.put("X-Aria-Token", "aria-local-secret");

            TransportResponse okResp = transport.executeGet(
                    logicalUri, pinnedLoopback, dirtyHeaders, 3_000, 3_000,
                    UrlSecurityPolicy.MAX_RESPONSE_BYTES, CancellationToken.NONE);
            assertEquals(200, okResp.statusCode());
            assertEquals("Pinned TLS gzip payload OK!", new String(okResp.body(), StandardCharsets.UTF_8));
            assertEquals(1, observedWireHeaders.size());
            Map<String, String> wire = observedWireHeaders.get(0);
            assertEquals(logicalHost + ":" + tlsPort, wire.get("host"));
            assertEquals(SafeExternalHttpClient.USER_AGENT, wire.get("user-agent"));
            assertEquals("gzip", wire.get("accept-encoding"));
            assertEquals("close", wire.get("connection"));
            assertFalse(wire.containsKey("authorization"), "Authorization header MUST be stripped");
            assertFalse(wire.containsKey("cookie"), "Cookie header MUST be stripped");
            assertFalse(wire.containsKey("proxy-authorization"), "Proxy-Authorization header MUST be stripped");
            assertFalse(wire.containsKey("x-api-key"), "X-Api-Key header MUST be stripped");
            assertFalse(wire.containsKey("x-aria-token"), "X-Aria-Token header MUST be stripped");

            // 2. Gzip bomb: ~1 KB compressed on wire, expands to 350,000 bytes (> 262,144) -> BODY_TOO_LARGE
            serverMode.set("gzip_bomb");
            TransportFailureException gzipBombEx = assertThrows(TransportFailureException.class, () ->
                    transport.executeGet(
                            logicalUri, pinnedLoopback, Map.of("User-Agent", SafeExternalHttpClient.USER_AGENT),
                            3_000, 3_000, UrlSecurityPolicy.MAX_RESPONSE_BYTES, CancellationToken.NONE));
            assertEquals(FailureKind.BODY_TOO_LARGE, gzipBombEx.kind());

            // 3. Chunked wire byte cap: streams > 262,144 bytes without Content-Length -> BODY_TOO_LARGE
            serverMode.set("chunked_oversized");
            TransportFailureException chunkedEx = assertThrows(TransportFailureException.class, () ->
                    transport.executeGet(
                            logicalUri, pinnedLoopback, Map.of("User-Agent", SafeExternalHttpClient.USER_AGENT),
                            3_000, 3_000, UrlSecurityPolicy.MAX_RESPONSE_BYTES, CancellationToken.NONE));
            assertEquals(FailureKind.BODY_TOO_LARGE, chunkedEx.kind());

            // 4. Mid-flight CancellationToken closes socket promptly -> CANCELLED
            serverMode.set("hang_until_released");
            ManualCancellationToken token = new ManualCancellationToken();
            Thread canceller = new Thread(() -> {
                try {
                    slowRequestStarted.await(3, TimeUnit.SECONDS);
                    Thread.sleep(100);
                    token.cancel("user_cancelled");
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            });
            canceller.start();

            long startNs = System.nanoTime();
            TransportFailureException cancelEx = assertThrows(TransportFailureException.class, () ->
                    transport.executeGet(
                            logicalUri, pinnedLoopback, Map.of("User-Agent", SafeExternalHttpClient.USER_AGENT),
                            3_000, 10_000, UrlSecurityPolicy.MAX_RESPONSE_BYTES, token));
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
            assertEquals(FailureKind.CANCELLED, cancelEx.kind());
            assertTrue(elapsedMs < 2_000L, "Socket cancel should abort promptly (<2s), took " + elapsedMs + "ms");
            releaseSlowServer.countDown();
            canceller.join(2_000L);
        } finally {
            releaseSlowServer.countDown();
            serverPool.shutdownNow();
        }
    }

    @Test
    void pinnedTlsTransportTruncatesOversizedGzippedHtmlCleanlyEncodesNonAsciiAndEnforcesByteDripperDeadline(
            @TempDir Path tempDir) throws Exception {
        String logicalHost = "docs.b1d2-test.invalid";
        SSLContext sslContext = createSelfSignedSslContext(tempDir, logicalHost);
        List<String> observedRequestLines = new CopyOnWriteArrayList<>();

        // Build > 1 MiB UTF-8 HTML full of 3-byte Chinese characters so cut-off at 1,048,576 lands mid-character!
        StringBuilder hugeHtml = new StringBuilder(1_250_000);
        hugeHtml.append("<html><body><h1>红石比较器</h1><p>");
        while (hugeHtml.toString().getBytes(StandardCharsets.UTF_8).length < 1_300_000) {
            hugeHtml.append("红石比较器减法模式与比较模式说明。");
        }
        hugeHtml.append("</p></body></html>");
        byte[] hugeHtmlGzip = gzip(hugeHtml.toString().getBytes(StandardCharsets.UTF_8));
        byte[] overJsonGzip = gzip(("{\"data\":\"" + "J".repeat(UrlSecurityPolicy.MAX_RESPONSE_BYTES + 2048) + "\"}")
                .getBytes(StandardCharsets.UTF_8));

        ExecutorService serverPool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "aria-b1d2-tls-stub");
            t.setDaemon(true);
            return t;
        });

        try (SSLServerSocket serverSocket = (SSLServerSocket) sslContext.getServerSocketFactory()
                .createServerSocket(0, 16, InetAddress.getLoopbackAddress())) {
            int tlsPort = serverSocket.getLocalPort();

            serverPool.submit(() -> {
                while (!serverSocket.isClosed()) {
                    SSLSocket client;
                    try {
                        client = (SSLSocket) serverSocket.accept();
                    } catch (IOException ex) {
                        break;
                    }
                    serverPool.submit(() -> {
                        try (SSLSocket s = client) {
                            s.startHandshake();
                            BufferedReader reader = new BufferedReader(
                                    new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
                            String reqLine = reader.readLine();
                            if (reqLine == null) {
                                return;
                            }
                            observedRequestLines.add(reqLine);
                            String line;
                            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                                // consume request headers
                            }
                            OutputStream out = s.getOutputStream();
                            if (reqLine.startsWith("GET /robots.txt ")) {
                                String body = "User-agent: *\nAllow: /\n";
                                String head = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: "
                                        + body.length() + "\r\nConnection: close\r\n\r\n";
                                out.write(head.getBytes(StandardCharsets.ISO_8859_1));
                                out.write(body.getBytes(StandardCharsets.UTF_8));
                                out.flush();
                            } else if (reqLine.startsWith("GET /huge-gzip.html ")) {
                                String head = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\n"
                                        + "Content-Encoding: gzip\r\nContent-Length: " + hugeHtmlGzip.length
                                        + "\r\nConnection: close\r\n\r\n";
                                out.write(head.getBytes(StandardCharsets.ISO_8859_1));
                                out.write(hugeHtmlGzip);
                                out.flush();
                            } else if (reqLine.startsWith("GET /huge-gzip.json ")) {
                                String head = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n"
                                        + "Content-Encoding: gzip\r\nContent-Length: " + overJsonGzip.length
                                        + "\r\nConnection: close\r\n\r\n";
                                out.write(head.getBytes(StandardCharsets.ISO_8859_1));
                                out.write(overJsonGzip);
                                out.flush();
                            } else if (reqLine.startsWith("GET /drip ")) {
                                // D2 byte-dripper: sends 1 byte every 50 ms across a single header & body
                                // so per-socket-read timeout alone never trips if overall deadline isn't enforced!
                                out.write("HTTP/1.1 200 OK\r\nX-Drip: ".getBytes(StandardCharsets.ISO_8859_1));
                                out.flush();
                                for (int i = 0; i < 60; i++) {
                                    Thread.sleep(50);
                                    out.write('a');
                                    out.flush();
                                }
                                out.write("\r\nContent-Type: text/plain\r\nContent-Length: 2\r\n\r\nOK"
                                        .getBytes(StandardCharsets.ISO_8859_1));
                                out.flush();
                            } else {
                                String body = "unicode path ok";
                                String head = "HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\n"
                                        + "Content-Length: " + body.length() + "\r\nConnection: close\r\n\r\n";
                                out.write(head.getBytes(StandardCharsets.ISO_8859_1));
                                out.write(body.getBytes(StandardCharsets.UTF_8));
                                out.flush();
                            }
                        } catch (Exception ignored) {
                            // Expected when client truncates or aborts on timeout.
                        }
                    });
                }
            });

            PinnedTlsHttpTransport transport = new PinnedTlsHttpTransport(sslContext.getSocketFactory(), tlsPort);
            // Forward all ExternalHttpTransport methods (both 7-arg and 9-arg) to real PinnedTlsHttpTransport
            // on loopback so SafeExternalHttpClient passes public-IP SSRF checks while hitting our TLS server.
            ExternalHttpTransport loopbackPinnedAdapter = (ExternalHttpTransport) java.lang.reflect.Proxy.newProxyInstance(
                    ExternalHttpTransport.class.getClassLoader(),
                    new Class<?>[] {ExternalHttpTransport.class},
                    (proxy, method, args) -> {
                        if ("executeGet".equals(method.getName()) && args != null && args.length >= 2) {
                            args[1] = InetAddress.getLoopbackAddress();
                        }
                        try {
                            return method.invoke(transport, args);
                        } catch (java.lang.reflect.InvocationTargetException ite) {
                            throw ite.getCause();
                        }
                    });

            MutableClock clock = new MutableClock(BASE_TIME_MS);
            SafeExternalHttpClient client = new SafeExternalHttpClient(
                    loopbackPinnedAdapter, LoopbackStubHttpTransport.publicDnsForAllHosts(), null, clock, 0L);

            // 1. B1: Real PinnedTlsHttpTransport streams gzipped > 1 MiB HTML, truncates cleanly at <= 1 MiB,
            //    and SafeExternalHttpClient trims trailing partial UTF-8 bytes so zero U+FFFD appears!
            FetchOutcome bigHtml = client.get(
                    "https://" + logicalHost + "/huge-gzip.html",
                    "text/html",
                    BASE_TIME_MS + 10_000L,
                    CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.OK, bigHtml.status());
            byte[] decodedUtf8 = bigHtml.bodyText().getBytes(StandardCharsets.UTF_8);
            assertTrue(decodedUtf8.length > UrlSecurityPolicy.MAX_RESPONSE_BYTES,
                    "Expected > 256 KiB HTML body, got " + decodedUtf8.length);
            assertTrue(decodedUtf8.length <= 1_048_576,
                    "Truncated HTML must not exceed 1 MiB, got " + decodedUtf8.length);
            assertTrue(bigHtml.bodyText().startsWith("<html><body><h1>红石比较器</h1>"));
            assertFalse(bigHtml.bodyText().contains("\uFFFD"),
                    "Cut-off at 1 MiB must not produce trailing replacement char U+FFFD");

            // 2. B1: Oversized gzipped JSON (> 262,144 B) still fails with BODY_TOO_LARGE!
            FetchOutcome bigJson = client.get(
                    "https://" + logicalHost + "/huge-gzip.json",
                    "application/json",
                    BASE_TIME_MS + 10_000L,
                    CancellationToken.NONE);
            assertEquals(FetchOutcome.Status.BODY_TOO_LARGE, bigJson.status());

            // 3. P3: Non-ASCII path/query is UTF-8 percent-encoded on the wire (never ISO-8859-1 '?')
            TransportResponse unicodeResp = transport.executeGet(
                    URI.create("https://" + logicalHost + "/w/红石比较器?q=比较器"),
                    InetAddress.getLoopbackAddress(),
                    Map.of("User-Agent", SafeExternalHttpClient.USER_AGENT),
                    3_000,
                    3_000,
                    UrlSecurityPolicy.MAX_RESPONSE_BYTES,
                    CancellationToken.NONE);
            assertEquals(200, unicodeResp.statusCode());
            assertTrue(
                    observedRequestLines.contains("GET /w/%E7%BA%A2%E7%9F%B3%E6%AF%94%E8%BE%83%E5%99%A8?q=%E6%AF%94%E8%BE%83%E5%99%A8 HTTP/1.1"),
                    "Expected UTF-8 percent-encoded request line, saw: " + observedRequestLines);

            // 4. D2: Byte-dripper sending 1 byte / 50 ms for 3 seconds must time out within its 500 ms deadline!
            long startNs = System.nanoTime();
            TransportFailureException dripTimeout = assertThrows(TransportFailureException.class, () ->
                    transport.executeGet(
                            URI.create("https://" + logicalHost + "/drip"),
                            InetAddress.getLoopbackAddress(),
                            Map.of("User-Agent", SafeExternalHttpClient.USER_AGENT),
                            3_000,
                            500,
                            UrlSecurityPolicy.MAX_RESPONSE_BYTES,
                            CancellationToken.NONE));
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
            assertEquals(FailureKind.TIMEOUT, dripTimeout.kind());
            assertTrue(elapsedMs < 1_500L, "Byte-dripper must fail promptly at ~500 ms deadline, took " + elapsedMs + " ms");
        } finally {
            serverPool.shutdownNow();
        }
    }

    @Test
    void pinnedTlsTransportRejectsMismatchedCertHostnameAndUntrustedSelfSignedCert(@TempDir Path tempDir)
            throws Exception {
        // D5 (1): Server presents cert for other.example.com trusted by test trust store;
        // client requests https://target.example.invalid/doc -> MUST reject via HTTPS hostname verification!
        Path dir1 = tempDir.resolve("hostname_mismatch");
        java.nio.file.Files.createDirectories(dir1);
        SSLContext mismatchCtx = createSelfSignedSslContext(dir1, "other.example.com");

        ExecutorService pool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "aria-d5-tls-stub");
            t.setDaemon(true);
            return t;
        });

        try (SSLServerSocket server1 = (SSLServerSocket) mismatchCtx.getServerSocketFactory()
                .createServerSocket(0, 8, InetAddress.getLoopbackAddress())) {
            int port1 = server1.getLocalPort();
            pool.submit(() -> acceptAndServeSimpleOk(server1));

            PinnedTlsHttpTransport trustedMismatchClient =
                    new PinnedTlsHttpTransport(mismatchCtx.getSocketFactory(), port1);
            TransportFailureException mismatchEx = assertThrows(TransportFailureException.class, () ->
                    trustedMismatchClient.executeGet(
                            URI.create("https://target.example.invalid/doc"),
                            InetAddress.getLoopbackAddress(),
                            Map.of("User-Agent", SafeExternalHttpClient.USER_AGENT),
                            3_000,
                            3_000,
                            UrlSecurityPolicy.MAX_RESPONSE_BYTES,
                            CancellationToken.NONE));
            assertEquals(FailureKind.IO_ERROR, mismatchEx.kind(), "Hostname mismatch must fail TLS handshake");

            // D5 (2): Server presents self-signed cert for target.example.invalid;
            // client uses default JVM trust store (new PinnedTlsHttpTransport(null, port)) -> MUST reject!
            Path dir2 = tempDir.resolve("untrusted_ca");
            java.nio.file.Files.createDirectories(dir2);
            SSLContext selfSignedCtx = createSelfSignedSslContext(dir2, "target.example.invalid");

            try (SSLServerSocket server2 = (SSLServerSocket) selfSignedCtx.getServerSocketFactory()
                    .createServerSocket(0, 8, InetAddress.getLoopbackAddress())) {
                int port2 = server2.getLocalPort();
                pool.submit(() -> acceptAndServeSimpleOk(server2));

                PinnedTlsHttpTransport defaultTrustClient = new PinnedTlsHttpTransport(null, port2);
                TransportFailureException untrustedEx = assertThrows(TransportFailureException.class, () ->
                        defaultTrustClient.executeGet(
                                URI.create("https://target.example.invalid/doc"),
                                InetAddress.getLoopbackAddress(),
                                Map.of("User-Agent", SafeExternalHttpClient.USER_AGENT),
                                3_000,
                                3_000,
                                UrlSecurityPolicy.MAX_RESPONSE_BYTES,
                                CancellationToken.NONE));
                assertEquals(FailureKind.IO_ERROR, untrustedEx.kind(), "Untrusted self-signed cert must fail TLS handshake");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static void acceptAndServeSimpleOk(SSLServerSocket serverSocket) {
        while (!serverSocket.isClosed()) {
            try (SSLSocket s = (SSLSocket) serverSocket.accept()) {
                s.startHandshake();
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
                while (true) {
                    String line = reader.readLine();
                    if (line == null || line.isEmpty()) {
                        break;
                    }
                }
                OutputStream out = s.getOutputStream();
                out.write("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 2\r\n\r\nOK"
                        .getBytes(StandardCharsets.ISO_8859_1));
                out.flush();
            } catch (Exception ignored) {
                // Expected when client rejects TLS handshake or server socket closes.
            }
        }
    }

    private static void handleTlsConnection(
            SSLSocket socket,
            String mode,
            List<Map<String, String>> observedHeaders,
            CountDownLatch slowStarted,
            CountDownLatch releaseSlow) {
        try (SSLSocket s = socket) {
            s.startHandshake();
            BufferedReader reader = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
            String requestLine = reader.readLine();
            if (requestLine == null) {
                return;
            }
            Map<String, String> headers = new LinkedHashMap<>();
            String line;
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    headers.put(
                            line.substring(0, colon).trim().toLowerCase(Locale.ROOT),
                            line.substring(colon + 1).trim());
                }
            }
            observedHeaders.add(headers);

            OutputStream out = s.getOutputStream();
            switch (mode) {
                case "ok_gzip" -> {
                    byte[] gz = gzip("Pinned TLS gzip payload OK!".getBytes(StandardCharsets.UTF_8));
                    String head = "HTTP/1.1 200 OK\r\n"
                            + "Content-Type: text/plain; charset=utf-8\r\n"
                            + "Content-Encoding: gzip\r\n"
                            + "Content-Length: " + gz.length + "\r\n"
                            + "Connection: close\r\n\r\n";
                    out.write(head.getBytes(StandardCharsets.ISO_8859_1));
                    out.write(gz);
                    out.flush();
                }
                case "gzip_bomb" -> {
                    byte[] huge = new byte[UrlSecurityPolicy.MAX_RESPONSE_BYTES + 100_000];
                    Arrays.fill(huge, (byte) 'Z');
                    byte[] gz = gzip(huge);
                    // Compressed wire bytes are tiny (~400 bytes), far below 262,144!
                    String head = "HTTP/1.1 200 OK\r\n"
                            + "Content-Type: text/plain\r\n"
                            + "Content-Encoding: gzip\r\n"
                            + "Content-Length: " + gz.length + "\r\n"
                            + "Connection: close\r\n\r\n";
                    out.write(head.getBytes(StandardCharsets.ISO_8859_1));
                    out.write(gz);
                    out.flush();
                }
                case "chunked_oversized" -> {
                    String head = "HTTP/1.1 200 OK\r\n"
                            + "Content-Type: text/plain\r\n"
                            + "Transfer-Encoding: chunked\r\n"
                            + "Connection: close\r\n\r\n";
                    out.write(head.getBytes(StandardCharsets.ISO_8859_1));
                    byte[] chunk = new byte[32_768];
                    Arrays.fill(chunk, (byte) 'X');
                    String chunkHeader = Integer.toHexString(chunk.length) + "\r\n";
                    for (int i = 0; i < 10; i++) { // 327,680 bytes > 262,144
                        out.write(chunkHeader.getBytes(StandardCharsets.ISO_8859_1));
                        out.write(chunk);
                        out.write("\r\n".getBytes(StandardCharsets.ISO_8859_1));
                        out.flush();
                    }
                    out.write("0\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                }
                case "hang_until_released" -> {
                    slowStarted.countDown();
                    releaseSlow.await(15, TimeUnit.SECONDS);
                }
                default -> {
                    out.write("HTTP/1.1 500 Internal Server Error\r\nContent-Length: 0\r\n\r\n"
                            .getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                }
            }
        } catch (Exception ignored) {
            // Expected when client aborts on oversize or cancellation.
        }
    }

    private static SSLContext createSelfSignedSslContext(Path tempDir, String dnsSan) throws Exception {
        Path keystorePath = tempDir.resolve("pinned-test.p12");
        Path keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        Process proc = new ProcessBuilder(
                keytool.toString(),
                "-genkeypair",
                "-alias", "pinned",
                "-keyalg", "RSA",
                "-keysize", "2048",
                "-dname", "CN=" + dnsSan,
                "-ext", "SAN=dns:" + dnsSan,
                "-validity", "2",
                "-storetype", "PKCS12",
                "-keystore", keystorePath.toString(),
                "-storepass", "changeit",
                "-keypass", "changeit")
                .redirectErrorStream(true)
                .start();
        String output = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int exit = proc.waitFor();
        assertEquals(0, exit, "keytool failed: " + output);

        char[] password = "changeit".toCharArray();
        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (FileInputStream fis = new FileInputStream(keystorePath.toFile())) {
            ks.load(fis, password);
        }
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, password);
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(ks);

        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), tmf.getTrustManagers(), null);
        assertNotNull(ctx);
        return ctx;
    }

    private static byte[] gzip(byte[] raw) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(raw);
        }
        return out.toByteArray();
    }

    private static InetAddress ip4(int a, int b, int c, int d) throws Exception {
        return InetAddress.getByAddress(new byte[] {(byte) a, (byte) b, (byte) c, (byte) d});
    }

    private static byte[] ipv4MappedIpv6Bytes(int a, int b, int c, int d) {
        return new byte[] {
                0, 0, 0, 0, 0, 0, 0, 0,
                0, 0, (byte) 0xFF, (byte) 0xFF,
                (byte) a, (byte) b, (byte) c, (byte) d
        };
    }
}
