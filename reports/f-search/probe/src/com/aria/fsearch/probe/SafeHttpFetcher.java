package com.aria.fsearch.probe;

import com.aria.fsearch.probe.UrlSecurityPolicy.ValidationResult;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.OptionalLong;

/**
 * Pure JDK 21 safe HTTP fetcher for untrusted external documentation lookup (aligned with Ruling Q6 &amp; m-06).
 *
 * <p>Enforces:
 * <ul>
 *   <li>{@link HttpClient.Redirect#NEVER} (never follows 3xx redirects automatically)</li>
 *   <li>Zero automatic retries ({@code retryCount = 0})</li>
 *   <li>Upfront {@code Content-Length} pre-check + strict streaming byte cap
 *       ({@value #MAX_EXTERNAL_RESPONSE_BYTES} bytes)</li>
 *   <li>Zero credential forwarding: intentionally holds NO cloud API key and NEVER sends
 *       {@code Authorization}, {@code X-Api-Key}, or {@code X-Aria-Token} headers</li>
 *   <li>Explicit URL and redirect-target validation via {@link UrlSecurityPolicy}</li>
 * </ul>
 */
public final class SafeHttpFetcher {

    public static final int MAX_EXTERNAL_RESPONSE_BYTES = 262_144;
    public static final int CONNECT_TIMEOUT_MS = 3_000;
    public static final int REQUEST_TIMEOUT_MS = 5_000;
    public static final String SAFE_USER_AGENT =
            "AriaCompanion/0.1-fsearch-offline-probe (https://github.com/wzy-782/aria; read-only; no-credentials)";

    private final UrlSecurityPolicy urlPolicy;
    private final HttpClient httpClient;

    public SafeHttpFetcher(UrlSecurityPolicy urlPolicy) {
        this.urlPolicy = urlPolicy;
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofMillis(CONNECT_TIMEOUT_MS))
                .build();
    }

    public record FetchOutcome(
            boolean ok,
            int statusCode,
            String requestedUrl,
            String body,
            long bytesRead,
            boolean redirectBlocked,
            String blockedRedirectLocation,
            String retryAfterHeader,
            String errorCode,
            String errorDetail,
            long elapsedMs) {}

    public FetchOutcome fetch(String targetUrl) {
        long startNs = System.nanoTime();
        ValidationResult check = urlPolicy.validateFetchUrl(targetUrl);
        if (!check.allowed()) {
            return new FetchOutcome(
                    false,
                    0,
                    targetUrl,
                    "",
                    0L,
                    false,
                    null,
                    null,
                    check.reasonCode(),
                    check.detail(),
                    elapsedMillis(startNs));
        }

        // Deliberately NO Authorization / X-Api-Key / X-Aria-Token headers ever attached.
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(targetUrl))
                .timeout(Duration.ofMillis(REQUEST_TIMEOUT_MS))
                .header("User-Agent", SAFE_USER_AGENT)
                .header("Accept", "text/html,application/json,text/plain;q=0.8")
                .GET()
                .build();

        try {
            HttpResponse<InputStream> response =
                    httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            int status = response.statusCode();

            if (status >= 300 && status < 400) {
                closeQuietly(response.body());
                String location = response.headers().firstValue("Location").orElse("");
                ValidationResult targetCheck = urlPolicy.validateProductionUrl(location, false);
                String code = targetCheck.allowed()
                        ? "REDIRECT_BLOCKED"
                        : "REDIRECT_BLOCKED_" + targetCheck.reasonCode();
                return new FetchOutcome(
                        false,
                        status,
                        targetUrl,
                        "",
                        0L,
                        true,
                        location,
                        null,
                        code,
                        "HTTP " + status + " redirect blocked by Redirect.NEVER (Location=" + location
                                + ", targetCheck=" + targetCheck.reasonCode() + ")",
                        elapsedMillis(startNs));
            }

            // Upfront Content-Length pre-check BEFORE reading body stream (m-06 / Q6).
            OptionalLong declaredLen = response.headers().firstValueAsLong("Content-Length");
            if (declaredLen.isPresent() && declaredLen.getAsLong() > MAX_EXTERNAL_RESPONSE_BYTES) {
                closeQuietly(response.body());
                return new FetchOutcome(
                        false,
                        status,
                        targetUrl,
                        "",
                        0L,
                        false,
                        null,
                        null,
                        "RESPONSE_TOO_LARGE",
                        "Declared Content-Length (" + declaredLen.getAsLong()
                                + " bytes) exceeds hard cap of " + MAX_EXTERNAL_RESPONSE_BYTES + " bytes",
                        elapsedMillis(startNs));
            }

            BoundedRead read = readBounded(response.body(), MAX_EXTERNAL_RESPONSE_BYTES);
            if (read.exceededCap()) {
                return new FetchOutcome(
                        false,
                        status,
                        targetUrl,
                        "",
                        read.bytesRead(),
                        false,
                        null,
                        null,
                        "RESPONSE_TOO_LARGE",
                        "Response stream exceeded hard cap of " + MAX_EXTERNAL_RESPONSE_BYTES + " bytes",
                        elapsedMillis(startNs));
            }

            if (status == 429) {
                String retryAfter = response.headers().firstValue("Retry-After").orElse(null);
                return new FetchOutcome(
                        false,
                        status,
                        targetUrl,
                        read.text(),
                        read.bytesRead(),
                        false,
                        null,
                        retryAfter,
                        "HTTP_429_RATE_LIMITED",
                        "Upstream returned HTTP 429 (Retry-After=" + retryAfter
                                + "); zero automatic retries executed (retryCount=0)",
                        elapsedMillis(startNs));
            }

            if (status < 200 || status >= 300) {
                return new FetchOutcome(
                        false,
                        status,
                        targetUrl,
                        read.text(),
                        read.bytesRead(),
                        false,
                        null,
                        null,
                        "HTTP_ERROR_" + status,
                        "Non-2xx HTTP status: " + status,
                        elapsedMillis(startNs));
            }

            return new FetchOutcome(
                    true,
                    status,
                    targetUrl,
                    read.text(),
                    read.bytesRead(),
                    false,
                    null,
                    null,
                    "OK",
                    "",
                    elapsedMillis(startNs));
        } catch (IOException ex) {
            return new FetchOutcome(
                    false,
                    0,
                    targetUrl,
                    "",
                    0L,
                    false,
                    null,
                    null,
                    "NETWORK_UNREACHABLE",
                    ex.getClass().getSimpleName() + ": " + ex.getMessage(),
                    elapsedMillis(startNs));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new FetchOutcome(
                    false,
                    0,
                    targetUrl,
                    "",
                    0L,
                    false,
                    null,
                    null,
                    "INTERRUPTED",
                    ex.getMessage(),
                    elapsedMillis(startNs));
        }
    }

    private record BoundedRead(String text, long bytesRead, boolean exceededCap) {}

    private static BoundedRead readBounded(InputStream in, int maxBytes) throws IOException {
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            long total = 0;
            int n;
            while ((n = stream.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) {
                    return new BoundedRead("", total, true);
                }
                out.write(buf, 0, n);
            }
            return new BoundedRead(out.toString(StandardCharsets.UTF_8), total, false);
        }
    }

    private static void closeQuietly(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (IOException ignored) {
                // best-effort close
            }
        }
    }

    private static long elapsedMillis(long startNs) {
        return Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L);
    }
}
