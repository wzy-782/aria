package com.aria.companion.external;

import com.aria.companion.protocol.CancellationToken;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Pure JDK 21 DNS-pinned HTTPS/1.1 GET transport.
 *
 * <p>Eliminates DNS rebinding TOCTOU completely by connecting a raw {@link Socket} directly to
 * the pre-validated {@link InetAddress} on port 443 with {@link Proxy#NO_PROXY} (zero secondary
 * DNS lookup), then layering TLS with explicit SNI ({@link SNIHostName}) and standard HTTPS
 * hostname verification ({@code setEndpointIdentificationAlgorithm("HTTPS")}).
 *
 * <p>Guarantees zero I/O in constructor, immediate socket closure on {@link CancellationToken}
 * cancellation, sensitive-header stripping, chunked transfer decoding, and gzip decompression
 * with strict byte caps on BOTH wire bytes and decompressed bytes.
 */
public final class PinnedTlsHttpTransport implements ExternalHttpTransport {

    private static final int HTTPS_PORT = 443;
    private static final int MAX_LINE_BYTES = 8_192;
    private static final int MAX_HEADER_COUNT = 128;
    private static final int MAX_TOTAL_HEADER_BYTES = 65_536;
    private static final int STREAM_BUFFER_SIZE = 8_192;

    private static final Set<String> FORBIDDEN_REQUEST_HEADERS = Set.of(
            "authorization",
            "cookie",
            "proxy-authorization",
            "x-api-key",
            "x-aria-token",
            "host",
            "connection",
            "accept-encoding",
            "content-length",
            "transfer-encoding");

    private static final Pattern VALID_HEADER_NAME =
            Pattern.compile("^[!#$%&'*+\\-.^_`|~0-9A-Za-z]+$");

    private final SSLSocketFactory explicitSocketFactory;
    private final int port;

    /**
     * Production constructor performing ZERO I/O; resolves {@link SSLSocketFactory#getDefault()}
     * lazily on first request and always connects to port 443.
     */
    public PinnedTlsHttpTransport() {
        this(null, HTTPS_PORT);
    }

    /**
     * Package-private constructor for TLS loopback tests targeting an ephemeral port with a custom
     * {@link SSLSocketFactory}.
     */
    PinnedTlsHttpTransport(SSLSocketFactory socketFactory, int port) {
        this.explicitSocketFactory = socketFactory;
        this.port = port > 0 && port <= 65535 ? port : HTTPS_PORT;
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

        if (isCancelled(cancellationToken)) {
            throw new TransportFailureException(FailureKind.CANCELLED, "cancelled");
        }
        if (uri == null || uri.getHost() == null || uri.getHost().isBlank()) {
            throw new TransportFailureException(FailureKind.IO_ERROR, "missing_uri_host");
        }
        if (pinnedAddress == null) {
            throw new TransportFailureException(FailureKind.IO_ERROR, "missing_pinned_address");
        }

        String host = stripTrailingDots(uri.getHost().trim());
        String requestTarget = buildRequestTarget(uri);
        if (host.isEmpty() || containsCrLfOrControl(host) || containsCrLfOrControl(requestTarget)) {
            throw new TransportFailureException(FailureKind.IO_ERROR, "invalid_request_target");
        }

        int boundedConnectMs = Math.max(1, connectTimeoutMs);
        int boundedReadMs = Math.max(1, readTimeoutMs);
        int boundedMaxBytes = Math.max(1, maxResponseBytes);

        AtomicBoolean cancelled = new AtomicBoolean(false);
        AtomicReference<Socket> activeSocket = new AtomicReference<>();

        if (cancellationToken != null) {
            cancellationToken.onCancel(() -> {
                cancelled.set(true);
                closeQuietly(activeSocket.get());
            });
            if (cancellationToken.isCancelled()) {
                cancelled.set(true);
                throw new TransportFailureException(FailureKind.CANCELLED, "cancelled");
            }
        }

        long overallDeadlineNs = System.nanoTime()
                + TimeUnit.MILLISECONDS.toNanos(Math.max(boundedReadMs, boundedConnectMs));

        try {
            Socket rawSocket = new Socket(Proxy.NO_PROXY);
            activeSocket.set(rawSocket);
            checkCancelled(cancelled, cancellationToken);

            // Connect directly to pre-validated InetAddress — ZERO secondary DNS resolution!
            rawSocket.connect(new InetSocketAddress(pinnedAddress, port), boundedConnectMs);
            checkCancelled(cancelled, cancellationToken);

            int remainingForHandshake = remainingTimeoutMs(overallDeadlineNs);
            rawSocket.setSoTimeout(remainingForHandshake);

            SSLSocketFactory factory = resolveSocketFactory();
            SSLSocket tlsSocket = (SSLSocket) factory.createSocket(rawSocket, host, port, true);
            activeSocket.set(tlsSocket);
            checkCancelled(cancelled, cancellationToken);

            tlsSocket.setSoTimeout(remainingTimeoutMs(overallDeadlineNs));
            SSLParameters sslParams = tlsSocket.getSSLParameters();
            sslParams.setEndpointIdentificationAlgorithm("HTTPS");
            if (!host.contains(":") && !host.startsWith("[") && !isNumericHost(host)) {
                sslParams.setServerNames(List.of(new SNIHostName(host)));
            }
            tlsSocket.setSSLParameters(sslParams);
            tlsSocket.startHandshake();
            checkCancelled(cancelled, cancellationToken);

            writeHttpRequest(tlsSocket.getOutputStream(), host, requestTarget, headers);

            BufferedInputStream in = new BufferedInputStream(tlsSocket.getInputStream(), STREAM_BUFFER_SIZE);
            ParsedHeaders parsed = readStatusAndHeaders(tlsSocket, in, overallDeadlineNs, cancelled, cancellationToken);

            long declaredLength = parseDeclaredContentLength(parsed.headers());
            if (declaredLength > boundedMaxBytes) {
                throw new TransportFailureException(
                        FailureKind.BODY_TOO_LARGE,
                        "Content-Length exceeds limit (" + declaredLength + " > " + boundedMaxBytes + ")");
            }

            byte[] wireBody;
            if (hasNoResponseBody(parsed.statusCode())) {
                wireBody = new byte[0];
            } else if (isChunkedTransferEncoding(parsed.headers())) {
                wireBody = readChunkedBody(
                        tlsSocket, in, boundedMaxBytes, overallDeadlineNs, cancelled, cancellationToken);
            } else if (declaredLength >= 0) {
                wireBody = readFixedLengthBody(
                        tlsSocket, in, (int) declaredLength, boundedMaxBytes, overallDeadlineNs, cancelled, cancellationToken);
            } else {
                wireBody = readUntilEofBody(
                        tlsSocket, in, boundedMaxBytes, overallDeadlineNs, cancelled, cancellationToken);
            }

            byte[] finalBody = isGzipContentEncoding(parsed.headers()) && wireBody.length > 0
                    ? gunzipBounded(wireBody, boundedMaxBytes, cancelled, cancellationToken)
                    : wireBody;

            return new TransportResponse(parsed.statusCode(), parsed.headers(), finalBody);
        } catch (TransportFailureException ex) {
            throw ex;
        } catch (SocketTimeoutException ex) {
            if (cancelled.get() || isCancelled(cancellationToken)) {
                throw new TransportFailureException(FailureKind.CANCELLED, "cancelled", ex);
            }
            throw new TransportFailureException(FailureKind.TIMEOUT, "socket_timeout", ex);
        } catch (IOException ex) {
            if (cancelled.get() || isCancelled(cancellationToken)) {
                throw new TransportFailureException(FailureKind.CANCELLED, "cancelled", ex);
            }
            throw new TransportFailureException(
                    FailureKind.IO_ERROR,
                    ex.getClass().getSimpleName() + ": " + safeMessage(ex),
                    ex);
        } catch (IllegalArgumentException ex) {
            throw new TransportFailureException(FailureKind.IO_ERROR, "invalid_tls_or_http_parameter", ex);
        } finally {
            closeQuietly(activeSocket.getAndSet(null));
        }
    }

    private SSLSocketFactory resolveSocketFactory() {
        if (explicitSocketFactory != null) {
            return explicitSocketFactory;
        }
        return (SSLSocketFactory) SSLSocketFactory.getDefault();
    }

    private void writeHttpRequest(
            OutputStream out,
            String host,
            String requestTarget,
            Map<String, String> headers) throws IOException {
        StringBuilder req = new StringBuilder(256);
        req.append("GET ").append(requestTarget).append(" HTTP/1.1\r\n");
        if (port == HTTPS_PORT) {
            req.append("Host: ").append(host).append("\r\n");
        } else {
            req.append("Host: ").append(host).append(':').append(port).append("\r\n");
        }
        req.append("Connection: close\r\n");
        req.append("Accept-Encoding: gzip\r\n");

        if (headers != null && !headers.isEmpty()) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                String rawName = entry.getKey();
                String rawValue = entry.getValue();
                if (rawName == null || rawValue == null) {
                    continue;
                }
                String name = rawName.trim();
                String lowerName = name.toLowerCase(Locale.ROOT);
                if (name.isEmpty() || FORBIDDEN_REQUEST_HEADERS.contains(lowerName)) {
                    continue;
                }
                if (!VALID_HEADER_NAME.matcher(name).matches()) {
                    continue;
                }
                String value = rawValue.trim();
                if (containsCrLfOrControl(value)) {
                    continue;
                }
                req.append(name).append(": ").append(value).append("\r\n");
            }
        }
        req.append("\r\n");
        out.write(req.toString().getBytes(StandardCharsets.ISO_8859_1));
        out.flush();
    }

    private record ParsedHeaders(int statusCode, Map<String, List<String>> headers) {}

    private ParsedHeaders readStatusAndHeaders(
            Socket socket,
            InputStream in,
            long deadlineNs,
            AtomicBoolean cancelled,
            CancellationToken token) throws IOException {
        while (true) {
            socket.setSoTimeout(remainingTimeoutMs(deadlineNs));
            String statusLine = readLineBounded(in, MAX_LINE_BYTES);
            checkCancelled(cancelled, token);
            if (statusLine == null) {
                throw new TransportFailureException(FailureKind.IO_ERROR, "unexpected_eof_status_line");
            }
            int statusCode = parseStatusCode(statusLine);

            Map<String, List<String>> headerMap = new LinkedHashMap<>();
            int headerCount = 0;
            int totalHeaderBytes = statusLine.length();
            while (true) {
                socket.setSoTimeout(remainingTimeoutMs(deadlineNs));
                String line = readLineBounded(in, MAX_LINE_BYTES);
                checkCancelled(cancelled, token);
                if (line == null) {
                    throw new TransportFailureException(FailureKind.IO_ERROR, "unexpected_eof_headers");
                }
                if (line.isEmpty()) {
                    break;
                }
                headerCount++;
                totalHeaderBytes += line.length() + 2;
                if (headerCount > MAX_HEADER_COUNT || totalHeaderBytes > MAX_TOTAL_HEADER_BYTES) {
                    throw new TransportFailureException(FailureKind.BODY_TOO_LARGE, "response_headers_too_large");
                }
                int colon = line.indexOf(':');
                if (colon <= 0) {
                    continue;
                }
                String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String value = line.substring(colon + 1).trim();
                if (!name.isEmpty()) {
                    headerMap.computeIfAbsent(name, k -> new ArrayList<>(2)).add(value);
                }
            }

            // Skip interim 1xx informational responses (e.g., 100 Continue).
            if (statusCode >= 100 && statusCode < 200 && statusCode != 101) {
                continue;
            }

            Map<String, List<String>> immutableHeaders = new LinkedHashMap<>(headerMap.size());
            for (Map.Entry<String, List<String>> entry : headerMap.entrySet()) {
                immutableHeaders.put(entry.getKey(), List.copyOf(entry.getValue()));
            }
            return new ParsedHeaders(statusCode, Map.copyOf(immutableHeaders));
        }
    }

    private int parseStatusCode(String statusLine) throws TransportFailureException {
        if (!statusLine.startsWith("HTTP/1.")) {
            throw new TransportFailureException(FailureKind.IO_ERROR, "invalid_http_status_line");
        }
        int firstSpace = statusLine.indexOf(' ');
        if (firstSpace < 0 || firstSpace + 4 > statusLine.length()) {
            throw new TransportFailureException(FailureKind.IO_ERROR, "malformed_http_status_line");
        }
        String codeStr = statusLine.substring(firstSpace + 1, firstSpace + 4);
        try {
            int code = Integer.parseInt(codeStr);
            if (code < 100 || code > 599) {
                throw new TransportFailureException(FailureKind.IO_ERROR, "out_of_range_http_status");
            }
            return code;
        } catch (NumberFormatException ex) {
            throw new TransportFailureException(FailureKind.IO_ERROR, "non_numeric_http_status", ex);
        }
    }

    private byte[] readFixedLengthBody(
            Socket socket,
            InputStream in,
            int expectedLength,
            int maxBytes,
            long deadlineNs,
            AtomicBoolean cancelled,
            CancellationToken token) throws IOException {
        if (expectedLength == 0) {
            return new byte[0];
        }
        if (expectedLength > maxBytes) {
            throw new TransportFailureException(FailureKind.BODY_TOO_LARGE, "fixed_body_exceeds_limit");
        }
        byte[] result = new byte[expectedLength];
        int offset = 0;
        while (offset < expectedLength) {
            checkCancelled(cancelled, token);
            socket.setSoTimeout(remainingTimeoutMs(deadlineNs));
            int n = in.read(result, offset, expectedLength - offset);
            if (n == -1) {
                throw new EOFException("truncated_fixed_length_body");
            }
            offset += n;
        }
        return result;
    }

    private byte[] readUntilEofBody(
            Socket socket,
            InputStream in,
            int maxBytes,
            long deadlineNs,
            AtomicBoolean cancelled,
            CancellationToken token) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, 16_384));
        byte[] buf = new byte[STREAM_BUFFER_SIZE];
        int total = 0;
        while (true) {
            checkCancelled(cancelled, token);
            socket.setSoTimeout(remainingTimeoutMs(deadlineNs));
            int n = in.read(buf);
            if (n == -1) {
                break;
            }
            total += n;
            if (total > maxBytes) {
                throw new TransportFailureException(
                        FailureKind.BODY_TOO_LARGE,
                        "Response stream exceeded wire limit of " + maxBytes + " bytes");
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private byte[] readChunkedBody(
            Socket socket,
            InputStream in,
            int maxBytes,
            long deadlineNs,
            AtomicBoolean cancelled,
            CancellationToken token) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, 16_384));
        byte[] buf = new byte[STREAM_BUFFER_SIZE];
        int totalPayloadBytes = 0;
        int totalFramingOverhead = 0;
        int maxFramingOverhead = Math.max(65_536, maxBytes / 2);

        while (true) {
            checkCancelled(cancelled, token);
            socket.setSoTimeout(remainingTimeoutMs(deadlineNs));
            String sizeLine = readLineBounded(in, 1_024);
            if (sizeLine == null) {
                throw new EOFException("unexpected_eof_chunk_size");
            }
            totalFramingOverhead += sizeLine.length() + 2;
            if (totalFramingOverhead > maxFramingOverhead) {
                throw new TransportFailureException(FailureKind.BODY_TOO_LARGE, "chunk_framing_exceeds_limit");
            }

            int semicolon = sizeLine.indexOf(';');
            String hex = (semicolon >= 0 ? sizeLine.substring(0, semicolon) : sizeLine).trim();
            if (hex.isEmpty()) {
                throw new TransportFailureException(FailureKind.IO_ERROR, "empty_chunk_size");
            }
            long chunkSize;
            try {
                chunkSize = Long.parseLong(hex, 16);
            } catch (NumberFormatException ex) {
                throw new TransportFailureException(FailureKind.IO_ERROR, "invalid_chunk_size", ex);
            }
            if (chunkSize < 0) {
                throw new TransportFailureException(FailureKind.IO_ERROR, "negative_chunk_size");
            }
            if (chunkSize == 0) {
                // Consume optional trailer lines until blank line.
                int trailerBytes = 0;
                while (true) {
                    socket.setSoTimeout(remainingTimeoutMs(deadlineNs));
                    String trailer = readLineBounded(in, MAX_LINE_BYTES);
                    if (trailer == null || trailer.isEmpty()) {
                        break;
                    }
                    trailerBytes += trailer.length() + 2;
                    if (trailerBytes > MAX_TOTAL_HEADER_BYTES) {
                        throw new TransportFailureException(FailureKind.BODY_TOO_LARGE, "chunk_trailers_too_large");
                    }
                }
                break;
            }
            if (chunkSize > maxBytes - totalPayloadBytes) {
                throw new TransportFailureException(
                        FailureKind.BODY_TOO_LARGE,
                        "Chunked response exceeded wire limit of " + maxBytes + " bytes");
            }

            long remainingInChunk = chunkSize;
            while (remainingInChunk > 0) {
                checkCancelled(cancelled, token);
                socket.setSoTimeout(remainingTimeoutMs(deadlineNs));
                int toRead = (int) Math.min(buf.length, remainingInChunk);
                int n = in.read(buf, 0, toRead);
                if (n == -1) {
                    throw new EOFException("truncated_chunk_payload");
                }
                totalPayloadBytes += n;
                if (totalPayloadBytes > maxBytes) {
                    throw new TransportFailureException(
                            FailureKind.BODY_TOO_LARGE,
                            "Chunked response exceeded wire limit of " + maxBytes + " bytes");
                }
                out.write(buf, 0, n);
                remainingInChunk -= n;
            }

            // Consume trailing CRLF after chunk payload.
            socket.setSoTimeout(remainingTimeoutMs(deadlineNs));
            int c1 = in.read();
            if (c1 == '\r') {
                int c2 = in.read();
                if (c2 != '\n') {
                    throw new TransportFailureException(FailureKind.IO_ERROR, "malformed_chunk_crlf");
                }
            } else if (c1 != '\n') {
                throw new TransportFailureException(FailureKind.IO_ERROR, "missing_chunk_terminator");
            }
        }
        return out.toByteArray();
    }

    private static byte[] gunzipBounded(
            byte[] compressed,
            int maxBytes,
            AtomicBoolean cancelled,
            CancellationToken token) throws IOException {
        try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, Math.max(1024, compressed.length * 2)));
            byte[] buf = new byte[STREAM_BUFFER_SIZE];
            int total = 0;
            int n;
            while ((n = gzip.read(buf)) != -1) {
                checkCancelled(cancelled, token);
                total += n;
                if (total > maxBytes) {
                    throw new TransportFailureException(
                            FailureKind.BODY_TOO_LARGE,
                            "Decompressed gzip response exceeded limit of " + maxBytes + " bytes");
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static String readLineBounded(InputStream in, int maxLen) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream(128);
        int b;
        boolean sawAny = false;
        while ((b = in.read()) != -1) {
            sawAny = true;
            if (b == '\n') {
                break;
            }
            if (line.size() >= maxLen) {
                throw new TransportFailureException(FailureKind.BODY_TOO_LARGE, "http_line_too_long");
            }
            line.write(b);
        }
        if (!sawAny && b == -1) {
            return null;
        }
        byte[] raw = line.toByteArray();
        int len = raw.length;
        if (len > 0 && raw[len - 1] == '\r') {
            len--;
        }
        return new String(raw, 0, len, StandardCharsets.ISO_8859_1);
    }

    private static long parseDeclaredContentLength(Map<String, List<String>> headers) throws TransportFailureException {
        List<String> values = headers.get("content-length");
        if (values == null || values.isEmpty()) {
            return -1L;
        }
        long parsed = -1L;
        for (String raw : values) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            for (String part : raw.split(",")) {
                String trimmed = part.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                long candidate;
                try {
                    candidate = Long.parseLong(trimmed);
                } catch (NumberFormatException ex) {
                    throw new TransportFailureException(FailureKind.IO_ERROR, "invalid_content_length", ex);
                }
                if (candidate < 0L) {
                    throw new TransportFailureException(FailureKind.IO_ERROR, "negative_content_length");
                }
                if (parsed >= 0L && parsed != candidate) {
                    throw new TransportFailureException(FailureKind.IO_ERROR, "conflicting_content_length");
                }
                parsed = candidate;
            }
        }
        return parsed;
    }

    private static boolean isChunkedTransferEncoding(Map<String, List<String>> headers) {
        List<String> values = headers.get("transfer-encoding");
        if (values == null) {
            return false;
        }
        for (String val : values) {
            if (val != null && val.toLowerCase(Locale.ROOT).contains("chunked")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isGzipContentEncoding(Map<String, List<String>> headers) {
        List<String> values = headers.get("content-encoding");
        if (values == null) {
            return false;
        }
        for (String val : values) {
            if (val == null) {
                continue;
            }
            for (String part : val.split(",")) {
                String token = part.trim().toLowerCase(Locale.ROOT);
                if ("gzip".equals(token) || "x-gzip".equals(token)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasNoResponseBody(int statusCode) {
        return statusCode == 204 || statusCode == 304 || (statusCode >= 100 && statusCode < 200);
    }

    private static String buildRequestTarget(URI uri) {
        String rawPath = uri.getRawPath();
        if (rawPath == null || rawPath.isEmpty()) {
            rawPath = "/";
        }
        String rawQuery = uri.getRawQuery();
        return rawQuery != null ? rawPath + "?" + rawQuery : rawPath;
    }

    private static int remainingTimeoutMs(long deadlineNs) throws TransportFailureException {
        long remainingNs = deadlineNs - System.nanoTime();
        if (remainingNs <= 0L) {
            throw new TransportFailureException(FailureKind.TIMEOUT, "read_deadline_exceeded");
        }
        long remainingMs = TimeUnit.NANOSECONDS.toMillis(remainingNs);
        return (int) Math.max(1L, Math.min(Integer.MAX_VALUE, remainingMs));
    }

    private static void checkCancelled(AtomicBoolean cancelled, CancellationToken token)
            throws TransportFailureException {
        if (cancelled.get() || isCancelled(token)) {
            cancelled.set(true);
            throw new TransportFailureException(FailureKind.CANCELLED, "cancelled");
        }
    }

    private static boolean isCancelled(CancellationToken token) {
        return token != null && token.isCancelled();
    }

    private static boolean containsCrLfOrControl(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\r' || c == '\n' || c < 0x20 || c == 0x7F) {
                return true;
            }
        }
        return false;
    }

    private static boolean isNumericHost(String host) {
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i);
            if ((c < '0' || c > '9') && c != '.') {
                return false;
            }
        }
        return !host.isEmpty();
    }

    private static String stripTrailingDots(String host) {
        int end = host.length();
        while (end > 0 && host.charAt(end - 1) == '.') {
            end--;
        }
        return host.substring(0, end);
    }

    private static String safeMessage(Throwable ex) {
        String msg = ex.getMessage();
        return msg == null ? "" : msg;
    }

    private static void closeQuietly(Socket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // Best-effort abort/close.
            }
        }
    }
}
