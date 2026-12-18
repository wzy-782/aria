package com.aria.companion.external;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.OperationKind;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalRequest;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalResponse;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalStatus;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * Opt-in live acceptance test covering Wave 2 Fix Round acceptance cases 4a–4f against real
 * production hosts via {@link RouteBExternalKnowledgeService}, {@link SafeExternalHttpClient},
 * {@link PinnedTlsHttpTransport}, {@link DnsResolver#SYSTEM}, and {@link ExternalKnowledgeDiskCache}.
 *
 * <p>Strictly disabled by default during {@code ./gradlew test} (0 internet requests).
 * Only executes when {@code -Daria.externalKnowledge.liveSmoke=true} is explicitly passed into
 * the test JVM (e.g., via {@code JAVA_TOOL_OPTIONS="-Daria.externalKnowledge.liveSmoke=true"}).
 * Enforces {@code <= 10} wire requests per host per run, stops on the first {@code 429} or bot
 * challenge, and never bypasses {@code robots.txt} or anti-bot defenses.
 */
@EnabledIfSystemProperty(named = "aria.externalKnowledge.liveSmoke", matches = "true")
class ExternalKnowledgeLiveSmokeTest {

    private static final int MAX_WIRE_REQUESTS_PER_HOST = 10;

    @BeforeEach
    @AfterEach
    void resetPlayerRegistry() {
        OnlinePlayerNameRegistry.clear();
    }

    @Test
    void liveAcceptanceSuite4aThrough4f(@TempDir Path tempDir) {
        ExternalKnowledgeSettings settings = new ExternalKnowledgeSettings(
                () -> tempDir.resolve("aria-external-knowledge.json"),
                k -> null,
                k -> null);
        ExternalKnowledgeDiskCache diskCache = new ExternalKnowledgeDiskCache(
                () -> tempDir.resolve("live_acceptance_cache"),
                Clock.systemUTC(),
                ExternalKnowledgeDiskCache.MAX_ENTRIES,
                ExternalKnowledgeDiskCache.MAX_TOTAL_BYTES);
        LoggingPinnedTlsTransport loggingTransport = new LoggingPinnedTlsTransport(new PinnedTlsHttpTransport());

        RouteBExternalKnowledgeService service = RouteBExternalKnowledgeService.createWithTransport(
                settings,
                loggingTransport,
                DnsResolver.SYSTEM,
                diskCache,
                Clock.systemUTC(),
                RouteBExternalKnowledgeService.DEFAULT_RETRIEVE_TIMEOUT_MS,
                250L);

        System.out.println("=== WAVE2 LIVE ACCEPTANCE START utc=" + Instant.now() + " ===");

        // Build acceptance requests 4a–4e
        RetrievalRequest req4a = new RetrievalRequest(
                OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE,
                "redstone comparator",
                null,
                "",
                "1.21.1",
                2);

        RetrievalRequest req4b = new RetrievalRequest(
                OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE,
                "红石比较器",
                null,
                "",
                "1.21.1",
                2);

        ExternalKnowledgeLookupDescriptor desc4c = new ExternalKnowledgeLookupDescriptor(
                "BLOCK",
                "mekanism:digital_miner",
                "mekanism",
                "Digital Miner",
                "block.mekanism.digital_miner",
                "mekanism",
                "Mekanism",
                "10.7.19",
                "1.21.1",
                "neoforge",
                List.of("https://aidancbrady.com/mekanism/", "https://github.com/mekanism/Mekanism/issues"),
                "CONFIRMED");
        RetrievalRequest req4c = new RetrievalRequest(
                OperationKind.LOOKUP_MOD_DOCUMENTATION,
                "Digital Miner how to use",
                desc4c,
                "10.7.19",
                "1.21.1",
                2);

        ExternalKnowledgeLookupDescriptor desc4d = new ExternalKnowledgeLookupDescriptor(
                "BLOCK",
                "farmersdelight:cooking_pot",
                "farmersdelight",
                "Cooking Pot",
                "block.farmersdelight.cooking_pot",
                "farmersdelight",
                "Farmer's Delight",
                "1.3.4",
                "1.21.1",
                "neoforge",
                List.of("https://github.com/vectorwing/FarmersDelight", "https://github.com/vectorwing/FarmersDelight/issues"),
                "CONFIRMED");
        RetrievalRequest req4d = new RetrievalRequest(
                OperationKind.LOOKUP_MOD_DOCUMENTATION,
                "Cooking Pot how to cook",
                desc4d,
                "1.3.4",
                "1.21.1",
                2);

        ExternalKnowledgeLookupDescriptor desc4e = new ExternalKnowledgeLookupDescriptor(
                "BLOCK",
                "create:mechanical_press",
                "create",
                "Mechanical Press",
                "block.create.mechanical_press",
                "create",
                "Create",
                "6.0.10",
                "1.21.1",
                "neoforge",
                List.of("https://www.curseforge.com/minecraft/mc-mods/create", "https://github.com/Creators-of-Create/Create/issues"),
                "CONFIRMED");
        RetrievalRequest req4e = new RetrievalRequest(
                OperationKind.LOOKUP_MOD_DOCUMENTATION,
                "Mechanical Press usage",
                desc4e,
                "6.0.10",
                "1.21.1",
                2);

        List<String> failures = new ArrayList<>();

        // Execute 4a–4e (Pass 1 — live network)
        RetrievalResponse res4a = runCase("4a", service, req4a, loggingTransport);
        RetrievalResponse res4b = runCase("4b", service, req4b, loggingTransport);
        RetrievalResponse res4c = runCase("4c", service, req4c, loggingTransport);
        RetrievalResponse res4d = runCase("4d", service, req4d, loggingTransport);
        RetrievalResponse res4e = runCase("4e", service, req4e, loggingTransport);

        int wireCountAfterPass1 = loggingTransport.records().size();

        // Execute 4f (Pass 2 — immediate cache replay, MUST make 0 wire requests and match docs exactly)
        RetrievalResponse replay4a = runCase("4f-4a", service, req4a, loggingTransport);
        RetrievalResponse replay4b = runCase("4f-4b", service, req4b, loggingTransport);
        RetrievalResponse replay4c = runCase("4f-4c", service, req4c, loggingTransport);
        RetrievalResponse replay4d = runCase("4f-4d", service, req4d, loggingTransport);
        RetrievalResponse replay4e = runCase("4f-4e", service, req4e, loggingTransport);

        int wireCountAfterPass2 = loggingTransport.records().size();
        int pass2WireDelta = wireCountAfterPass2 - wireCountAfterPass1;

        // Print full wire log BEFORE asserting so diagnostics are complete regardless of pass/fail
        System.out.println("=== WIRE REQUEST LOG (total=" + loggingTransport.records().size()
                + ", pass1=" + wireCountAfterPass1 + ", pass2Delta=" + pass2WireDelta + ") ===");
        for (int i = 0; i < loggingTransport.records().size(); i++) {
            WireRecord r = loggingTransport.records().get(i);
            System.out.println(String.format(
                    "  [%02d] case=%s url=%s status=%d bytes=%d ms=%d contentType=%s detail=%s",
                    i + 1, r.caseLabel(), r.url(), r.httpStatus(), r.bytes(), r.elapsedMs(),
                    r.contentType(), r.errorDetail()));
        }

        // Dump cached robots.txt contents (0 extra requests!)
        Set<String> hostsToDump = new LinkedHashSet<>(List.of(
                "minecraft.wiki", "zh.minecraft.wiki", "wiki.aidancbrady.com",
                "github.com", "aidancbrady.com", "wiki.createmod.net"));
        for (WireRecord r : loggingTransport.records()) {
            try {
                String h = URI.create(r.url()).getHost();
                if (h != null && !h.isBlank()) {
                    hostsToDump.add(h.toLowerCase(Locale.ROOT));
                }
            } catch (IllegalArgumentException ignored) {
                // ignore
            }
        }
        System.out.println("=== CACHED ROBOTS.TXT DUMP (0 extra requests) ===");
        for (String host : hostsToDump) {
            diskCache.getRobotsTxt(host).ifPresent(txt -> {
                System.out.println("--- ROBOTS_BEGIN host=" + host + " chars=" + txt.length() + " ---");
                System.out.println(txt);
                System.out.println("--- ROBOTS_END host=" + host + " ---");
            });
        }
        System.out.println("=== WAVE2 LIVE ACCEPTANCE END utc=" + Instant.now() + " ===");

        // Validate 4a
        if (res4a.status() != RetrievalStatus.OK || res4a.documents().isEmpty()) {
            failures.add("4a: expected OK with >=1 doc, got status=" + res4a.status() + " detail=" + res4a.detailMessage());
        } else {
            ExternalDocumentEvidence d = res4a.documents().get(0);
            if (!"https://minecraft.wiki/w/Redstone_Comparator".equals(d.sourceUrl())) {
                failures.add("4a: expected source https://minecraft.wiki/w/Redstone_Comparator, got " + d.sourceUrl());
            }
            if (!d.excerpt().toLowerCase(Locale.ROOT).contains("signal")) {
                failures.add("4a: excerpt missing 'signal': " + d.excerpt());
            }
            if (d.excerpt().contains("{")) {
                failures.add("4a: excerpt contains '{': " + d.excerpt());
            }
            if (d.excerpt().contains("Jump to")) {
                failures.add("4a: excerpt contains 'Jump to': " + d.excerpt());
            }
        }

        // Validate 4b
        if (res4b.status() != RetrievalStatus.OK || res4b.documents().isEmpty()) {
            failures.add("4b: expected OK with >=1 doc, got status=" + res4b.status() + " detail=" + res4b.detailMessage());
        } else {
            ExternalDocumentEvidence d = res4b.documents().get(0);
            if (!d.sourceUrl().startsWith("https://zh.minecraft.wiki/")) {
                failures.add("4b: expected zh.minecraft.wiki source, got " + d.sourceUrl());
            }
            if (!d.excerpt().contains("红石比较器")) {
                failures.add("4b: excerpt missing '红石比较器': " + d.excerpt());
            }
        }

        // Validate 4c
        if (res4c.status() != RetrievalStatus.OK || res4c.documents().isEmpty()) {
            failures.add("4c: expected OK with >=1 doc, got status=" + res4c.status() + " detail=" + res4c.detailMessage());
        } else {
            ExternalDocumentEvidence d = res4c.documents().get(0);
            if (!d.sourceUrl().endsWith("/wiki/Digital_Miner")) {
                failures.add("4c: expected first source ending with /wiki/Digital_Miner, got " + d.sourceUrl());
            }
            if (!d.excerpt().contains("Digital Miner")) {
                failures.add("4c: excerpt missing 'Digital Miner': " + d.excerpt());
            }
        }

        // Validate 4d
        if (res4d.status() != RetrievalStatus.OK || res4d.documents().isEmpty()) {
            failures.add("4d: expected OK with >=1 doc, got status=" + res4d.status() + " detail=" + res4d.detailMessage());
        } else {
            ExternalDocumentEvidence d = res4d.documents().get(0);
            if (!d.excerpt().contains("Cooking Pot")) {
                failures.add("4d: excerpt missing 'Cooking Pot': " + d.excerpt());
            }
        }

        // Validate 4e
        if (res4e.status() == RetrievalStatus.OK) {
            if (res4e.documents().isEmpty()) {
                failures.add("4e: status OK with empty documents");
            }
            for (ExternalDocumentEvidence d : res4e.documents()) {
                boolean hasSubject = d.title().contains("Mechanical Press") || d.excerpt().contains("Mechanical Press");
                if (!hasSubject) {
                    failures.add("4e: document lacks 'Mechanical Press' in title and excerpt: title="
                            + d.title() + " url=" + d.sourceUrl());
                }
            }
        } else if (res4e.status() != RetrievalStatus.NO_RESULTS) {
            failures.add("4e: expected OK (all docs mentioning Mechanical Press) or NO_RESULTS, got "
                    + res4e.status() + " detail=" + res4e.detailMessage());
        }

        // Validate 4f (0 wire requests & identical documents)
        if (pass2WireDelta != 0) {
            failures.add("4f: expected 0 wire requests on second pass, observed " + pass2WireDelta);
        }
        checkReplayEqual("4a", res4a, replay4a, failures);
        checkReplayEqual("4b", res4b, replay4b, failures);
        checkReplayEqual("4c", res4c, replay4c, failures);
        checkReplayEqual("4d", res4d, replay4d, failures);
        checkReplayEqual("4e", res4e, replay4e, failures);

        // Validate per-host wire request cap and zero 429/bot-challenge triggers
        if (loggingTransport.abortedOnRateLimitOrChallenge()) {
            failures.add("Global stop triggered on 429 or bot challenge: " + loggingTransport.abortReason());
        }

        assertTrue(failures.isEmpty(), "Live acceptance failures:\n - " + String.join("\n - ", failures));
    }

    private static RetrievalResponse runCase(
            String label,
            RouteBExternalKnowledgeService service,
            RetrievalRequest request,
            LoggingPinnedTlsTransport transport) {
        transport.setCurrentCase(label);
        long t0 = System.nanoTime();
        RetrievalResponse res = service.retrieve(request, CancellationToken.NONE);
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        System.out.println("[CASE " + label + "] status=" + res.status()
                + " fromCache=" + res.fromCache()
                + " docs=" + res.documents().size()
                + " elapsedMs=" + ms
                + " detail=" + res.detailMessage());
        for (int i = 0; i < res.documents().size(); i++) {
            ExternalDocumentEvidence d = res.documents().get(i);
            System.out.println("  doc[" + i + "] id=" + d.docId()
                    + " source=" + d.sourceName()
                    + " url=" + d.sourceUrl()
                    + " title=" + d.title()
                    + " modVer=" + d.modVersion()
                    + " mcVer=" + d.minecraftVersion()
                    + " mismatch=" + d.versionMismatchPossible()
                    + " excerptLen=" + d.excerpt().length());
            System.out.println("    EXCERPT_BEGIN>>>" + d.excerpt().replace("\n", "\\n") + "<<<EXCERPT_END");
        }
        return res;
    }

    private static void checkReplayEqual(
            String caseName,
            RetrievalResponse first,
            RetrievalResponse second,
            List<String> failures) {
        if (first.status() != second.status()) {
            failures.add("4f(" + caseName + "): status mismatch first=" + first.status() + " second=" + second.status());
            return;
        }
        if (!first.documents().equals(second.documents())) {
            failures.add("4f(" + caseName + "): documents mismatch between pass 1 and pass 2");
        }
        if (!second.fromCache()) {
            failures.add("4f(" + caseName + "): expected fromCache=true on pass 2");
        }
    }

    private record WireRecord(
            String caseLabel,
            String url,
            int httpStatus,
            int bytes,
            long elapsedMs,
            String contentType,
            String errorDetail) {}

    private static final class LoggingPinnedTlsTransport implements ExternalHttpTransport {
        private final PinnedTlsHttpTransport delegate;
        private final List<WireRecord> records = new CopyOnWriteArrayList<>();
        private final Map<String, AtomicInteger> hostCounts = new LinkedHashMap<>();
        private final AtomicBoolean aborted = new AtomicBoolean(false);
        private volatile String abortReason = "";
        private volatile String currentCase = "init";

        LoggingPinnedTlsTransport(PinnedTlsHttpTransport delegate) {
            this.delegate = delegate;
        }

        void setCurrentCase(String label) {
            this.currentCase = label;
        }

        List<WireRecord> records() {
            return List.copyOf(records);
        }

        boolean abortedOnRateLimitOrChallenge() {
            return aborted.get();
        }

        String abortReason() {
            return abortReason;
        }

        @Override
        public TransportResponse executeGet(
                URI uri,
                InetAddress pinnedAddress,
                Map<String, String> headers,
                int connectTimeoutMs,
                int readTimeoutMs,
                int maxResponseBytes,
                CancellationToken cancellationToken) throws TransportFailureException {
            return executeGet(
                    uri,
                    pinnedAddress,
                    headers,
                    connectTimeoutMs,
                    readTimeoutMs,
                    maxResponseBytes,
                    maxResponseBytes,
                    false,
                    cancellationToken);
        }

        @Override
        public TransportResponse executeGet(
                URI uri,
                InetAddress pinnedAddress,
                Map<String, String> headers,
                int connectTimeoutMs,
                int readTimeoutMs,
                int maxStrictResponseBytes,
                int maxTextResponseBytes,
                boolean allowTextTruncation,
                CancellationToken cancellationToken) throws TransportFailureException {
            if (aborted.get()) {
                throw new TransportFailureException(
                        FailureKind.IO_ERROR, "live_smoke_aborted:" + abortReason);
            }
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            int hostSeq;
            synchronized (hostCounts) {
                hostSeq = hostCounts.computeIfAbsent(host, k -> new AtomicInteger(0)).incrementAndGet();
            }
            if (hostSeq > MAX_WIRE_REQUESTS_PER_HOST) {
                throw new TransportFailureException(
                        FailureKind.IO_ERROR, "live_smoke_host_cap_exceeded:" + host + ":" + hostSeq);
            }

            long t0 = System.nanoTime();
            try {
                TransportResponse resp = delegate.executeGet(
                        uri,
                        pinnedAddress,
                        headers,
                        connectTimeoutMs,
                        readTimeoutMs,
                        maxStrictResponseBytes,
                        maxTextResponseBytes,
                        allowTextTruncation,
                        cancellationToken);
                long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
                String ct = firstHeader(resp.headers(), "content-type");
                records.add(new WireRecord(
                        currentCase, uri.toASCIIString(), resp.statusCode(), resp.body().length, ms, ct, ""));

                if (resp.statusCode() == 429 || SafeExternalHttpClient.isBotChallengeResponse(
                        resp.statusCode(), resp.headers(), resp.body())) {
                    abortReason = "http_" + resp.statusCode() + "_on_" + host;
                    aborted.set(true);
                }
                return resp;
            } catch (TransportFailureException ex) {
                long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
                records.add(new WireRecord(
                        currentCase, uri.toASCIIString(), 0, 0, ms, "", ex.kind() + ":" + ex.getMessage()));
                throw ex;
            }
        }

        private static String firstHeader(Map<String, List<String>> headers, String target) {
            if (headers == null) {
                return "";
            }
            for (Map.Entry<String, List<String>> e : headers.entrySet()) {
                if (e.getKey() != null && e.getKey().equalsIgnoreCase(target)
                        && e.getValue() != null && !e.getValue().isEmpty()) {
                    return e.getValue().get(0);
                }
            }
            return "";
        }
    }
}
