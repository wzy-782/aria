package com.aria.companion.external;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.protocol.CancellationToken;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Isolated 127.0.0.1 {@link HttpServer} + {@link ExternalHttpTransport} stub harness for offline
 * Wave 2 automated tests.
 *
 * <p>Routes arbitrary {@code https://<host>/...} calls from {@link SafeExternalHttpClient} to a
 * local loopback {@link HttpServer}, never touching the public internet, while recording every
 * outbound method, logical host, path, query, pinned address, and header for strict auditing.
 */
final class LoopbackStubHttpTransport implements ExternalHttpTransport, AutoCloseable {

    static final String HEADER_TARGET_HOST = "X-Aria-Test-Target-Host";

    private static final Set<String> FORBIDDEN_OUTBOUND_HEADERS = Set.of(
            "authorization",
            "cookie",
            "proxy-authorization",
            "x-api-key",
            "x-aria-token");

    @FunctionalInterface
    interface RouteHandler {
        void handle(StubRequest request, HttpExchange exchange) throws IOException;
    }

    record StubRequest(
            String method,
            String host,
            String path,
            String rawQuery,
            Map<String, String> headers) {

        String pathAndQuery() {
            return (rawQuery == null || rawQuery.isEmpty()) ? path : (path + "?" + rawQuery);
        }
    }

    record ObservedRequest(
            String method,
            String host,
            String path,
            String rawQuery,
            InetAddress pinnedAddress,
            Map<String, String> headers) {

        String fullLogicalUrl() {
            String base = "https://" + host + (path == null || path.isEmpty() ? "/" : path);
            return (rawQuery == null || rawQuery.isEmpty()) ? base : (base + "?" + rawQuery);
        }
    }

    private final HttpServer server;
    private final int port;
    private final RouteHandler handler;
    private final List<ObservedRequest> observedRequests = new CopyOnWriteArrayList<>();

    LoopbackStubHttpTransport(RouteHandler handler) throws IOException {
        this.handler = handler;
        this.server = HttpServer.create(
                new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0), 0);
        this.port = this.server.getAddress().getPort();
        this.server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "aria-loopback-stub");
            t.setDaemon(true);
            return t;
        }));
        this.server.createContext("/", this::dispatch);
        this.server.start();
    }

    private void dispatch(HttpExchange exchange) throws IOException {
        try {
            String method = exchange.getRequestMethod();
            Headers reqHeaders = exchange.getRequestHeaders();
            String logicalHost = reqHeaders.getFirst(HEADER_TARGET_HOST);
            if (logicalHost == null || logicalHost.isBlank()) {
                logicalHost = reqHeaders.getFirst("Host");
            }
            URI reqUri = exchange.getRequestURI();
            Map<String, String> flatHeaders = new LinkedHashMap<>();
            for (Map.Entry<String, List<String>> e : reqHeaders.entrySet()) {
                if (e.getKey() != null && e.getValue() != null && !e.getValue().isEmpty()) {
                    flatHeaders.put(e.getKey().toLowerCase(Locale.ROOT), e.getValue().get(0));
                }
            }
            StubRequest stubReq = new StubRequest(
                    method,
                    logicalHost == null ? "" : logicalHost.toLowerCase(Locale.ROOT),
                    reqUri.getRawPath() == null ? "/" : reqUri.getRawPath(),
                    reqUri.getRawQuery() == null ? "" : reqUri.getRawQuery(),
                    Map.copyOf(flatHeaders));
            handler.handle(stubReq, exchange);
        } finally {
            exchange.close();
        }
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
        if (cancellationToken != null && cancellationToken.isCancelled()) {
            throw new TransportFailureException(FailureKind.CANCELLED, "cancelled");
        }

        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        String rawPath = (uri.getRawPath() == null || uri.getRawPath().isEmpty()) ? "/" : uri.getRawPath();
        String rawQuery = uri.getRawQuery() == null ? "" : uri.getRawQuery();
        Map<String, String> headerCopy = headers == null ? Map.of() : Map.copyOf(headers);

        observedRequests.add(new ObservedRequest("GET", host, rawPath, rawQuery, pinnedAddress, headerCopy));

        AtomicBoolean cancelled = new AtomicBoolean(false);
        AtomicReference<HttpURLConnection> connRef = new AtomicReference<>();
        if (cancellationToken != null) {
            cancellationToken.onCancel(() -> {
                cancelled.set(true);
                HttpURLConnection active = connRef.get();
                if (active != null) {
                    active.disconnect();
                }
            });
            if (cancellationToken.isCancelled()) {
                cancelled.set(true);
                throw new TransportFailureException(FailureKind.CANCELLED, "cancelled");
            }
        }

        String targetUrl = "http://127.0.0.1:" + port + rawPath + (rawQuery.isEmpty() ? "" : "?" + rawQuery);
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) URI.create(targetUrl).toURL().openConnection(java.net.Proxy.NO_PROXY);
            connRef.set(conn);
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(Math.max(1, connectTimeoutMs));
            conn.setReadTimeout(Math.max(1, readTimeoutMs));
            conn.setRequestProperty(HEADER_TARGET_HOST, host);
            for (Map.Entry<String, String> e : headerCopy.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }

            if (cancelled.get() || (cancellationToken != null && cancellationToken.isCancelled())) {
                throw new TransportFailureException(FailureKind.CANCELLED, "cancelled");
            }

            int status = conn.getResponseCode();
            Map<String, List<String>> respHeaders = new LinkedHashMap<>();
            for (Map.Entry<String, List<String>> e : conn.getHeaderFields().entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    respHeaders.put(e.getKey().toLowerCase(Locale.ROOT), List.copyOf(e.getValue()));
                }
            }

            long declaredLen = conn.getContentLengthLong();
            if (declaredLen > maxResponseBytes) {
                throw new TransportFailureException(
                        FailureKind.BODY_TOO_LARGE,
                        "Content-Length exceeds limit (" + declaredLen + " > " + maxResponseBytes + ")");
            }

            InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            byte[] body = readBounded(stream, maxResponseBytes, cancelled, cancellationToken);
            return new TransportResponse(status, respHeaders, body);
        } catch (TransportFailureException ex) {
            throw ex;
        } catch (SocketTimeoutException ex) {
            if (cancelled.get() || (cancellationToken != null && cancellationToken.isCancelled())) {
                throw new TransportFailureException(FailureKind.CANCELLED, "cancelled", ex);
            }
            throw new TransportFailureException(FailureKind.TIMEOUT, "socket_timeout", ex);
        } catch (IOException ex) {
            if (cancelled.get() || (cancellationToken != null && cancellationToken.isCancelled())) {
                throw new TransportFailureException(FailureKind.CANCELLED, "cancelled", ex);
            }
            throw new TransportFailureException(FailureKind.IO_ERROR, ex.getMessage(), ex);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static byte[] readBounded(
            InputStream stream,
            int maxResponseBytes,
            AtomicBoolean cancelled,
            CancellationToken token) throws IOException {
        if (stream == null) {
            return new byte[0];
        }
        try (InputStream in = stream) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                if (cancelled.get() || (token != null && token.isCancelled())) {
                    throw new TransportFailureException(FailureKind.CANCELLED, "cancelled");
                }
                total += n;
                if (total > maxResponseBytes) {
                    throw new TransportFailureException(
                            FailureKind.BODY_TOO_LARGE,
                            "Stream exceeded maxResponseBytes=" + maxResponseBytes);
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    List<ObservedRequest> observedRequests() {
        return List.copyOf(observedRequests);
    }

    int requestCount() {
        return observedRequests.size();
    }

    long countForHost(String host) {
        String target = host.toLowerCase(Locale.ROOT);
        return observedRequests.stream().filter(r -> r.host().equals(target)).count();
    }

    long countForPath(String host, String path) {
        String targetHost = host.toLowerCase(Locale.ROOT);
        return observedRequests.stream()
                .filter(r -> r.host().equals(targetHost) && r.path().equals(path))
                .count();
    }

    void clearObserved() {
        observedRequests.clear();
    }

    /**
     * Asserts every single recorded request used GET, carried ZERO credential/cookie headers,
     * and attached Aria's descriptive {@link SafeExternalHttpClient#USER_AGENT}.
     */
    void assertAllRequestsHygiene() {
        for (ObservedRequest req : observedRequests) {
            assertEquals("GET", req.method(), "Only GET is allowed: " + req.fullLogicalUrl());
            boolean hasUserAgent = false;
            for (Map.Entry<String, String> h : req.headers().entrySet()) {
                String lowerName = h.getKey().toLowerCase(Locale.ROOT);
                assertFalse(
                        FORBIDDEN_OUTBOUND_HEADERS.contains(lowerName),
                        "Forbidden header '" + lowerName + "' observed on " + req.fullLogicalUrl());
                if ("user-agent".equals(lowerName)) {
                    assertEquals(SafeExternalHttpClient.USER_AGENT, h.getValue());
                    hasUserAgent = true;
                }
            }
            assertTrue(hasUserAgent, "Missing descriptive User-Agent on " + req.fullLogicalUrl());
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }

    static void sendText(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        sendBytes(exchange, status, contentType, body.getBytes(StandardCharsets.UTF_8), Map.of());
    }

    static void sendText(
            HttpExchange exchange,
            int status,
            String contentType,
            String body,
            Map<String, String> extraHeaders) throws IOException {
        sendBytes(exchange, status, contentType, body.getBytes(StandardCharsets.UTF_8), extraHeaders);
    }

    static void sendBytes(
            HttpExchange exchange,
            int status,
            String contentType,
            byte[] body,
            Map<String, String> extraHeaders) throws IOException {
        Headers h = exchange.getResponseHeaders();
        if (contentType != null && !contentType.isEmpty()) {
            h.set("Content-Type", contentType);
        }
        for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
            h.set(e.getKey(), e.getValue());
        }
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    static void sendChunkedBytes(
            HttpExchange exchange,
            int status,
            String contentType,
            byte[] body) throws IOException {
        Headers h = exchange.getResponseHeaders();
        if (contentType != null && !contentType.isEmpty()) {
            h.set("Content-Type", contentType);
        }
        // Length 0 in com.sun.net.httpserver.HttpExchange enables chunked transfer encoding (no Content-Length).
        exchange.sendResponseHeaders(status, 0);
        try (OutputStream out = exchange.getResponseBody()) {
            int offset = 0;
            while (offset < body.length) {
                int chunk = Math.min(8192, body.length - offset);
                out.write(body, offset, chunk);
                out.flush();
                offset += chunk;
            }
        }
    }

    static void sendRedirect(HttpExchange exchange, int status, String location) throws IOException {
        exchange.getResponseHeaders().set("Location", location);
        exchange.sendResponseHeaders(status, -1);
    }

    static DnsResolver publicDnsForAllHosts() {
        return host -> new InetAddress[] {publicIpv4()};
    }

    static InetAddress publicIpv4() {
        try {
            return InetAddress.getByAddress("public.example", new byte[] {93, (byte) 184, (byte) 216, 34});
        } catch (UnknownHostException ex) {
            throw new IllegalStateException(ex);
        }
    }

    static DnsResolver mappedDns(Map<String, InetAddress[]> overrides) {
        return host -> {
            InetAddress[] found = overrides.get(host.toLowerCase(Locale.ROOT));
            if (found != null) {
                return found;
            }
            return new InetAddress[] {publicIpv4()};
        };
    }

    /**
     * Mutable deterministic {@link Clock} for TTL and cooldown tests.
     */
    static final class MutableClock extends Clock {
        private final AtomicLong epochMs;
        private final ZoneId zone;

        MutableClock(long initialEpochMs) {
            this(initialEpochMs, ZoneOffset.UTC);
        }

        private MutableClock(long initialEpochMs, ZoneId zone) {
            this.epochMs = new AtomicLong(initialEpochMs);
            this.zone = zone;
        }

        void advanceMillis(long deltaMs) {
            epochMs.addAndGet(deltaMs);
        }

        void advanceSeconds(long deltaSec) {
            epochMs.addAndGet(deltaSec * 1000L);
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(epochMs.get(), zone);
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(epochMs.get());
        }

        @Override
        public long millis() {
            return epochMs.get();
        }
    }

    /**
     * Thread-safe manual {@link CancellationToken} for cooperative cancellation tests.
     */
    static final class ManualCancellationToken implements CancellationToken {
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private final AtomicReference<String> reason = new AtomicReference<>("");
        private final List<Runnable> listeners = new ArrayList<>();

        void cancel(String cancelReason) {
            if (cancelled.compareAndSet(false, true)) {
                reason.set(cancelReason == null ? "cancelled" : cancelReason);
                List<Runnable> snapshot;
                synchronized (listeners) {
                    snapshot = List.copyOf(listeners);
                    listeners.clear();
                }
                for (Runnable listener : snapshot) {
                    listener.run();
                }
            }
        }

        @Override
        public boolean isCancelled() {
            return cancelled.get();
        }

        @Override
        public String cancellationReason() {
            return reason.get();
        }

        @Override
        public void onCancel(Runnable listener) {
            if (listener == null) {
                return;
            }
            boolean runNow;
            synchronized (listeners) {
                runNow = cancelled.get();
                if (!runNow) {
                    listeners.add(listener);
                }
            }
            if (runNow) {
                listener.run();
            }
        }
    }
}
