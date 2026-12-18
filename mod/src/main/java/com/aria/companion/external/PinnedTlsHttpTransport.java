package com.aria.companion.external;

import com.aria.companion.protocol.CancellationToken;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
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
        int boundedStrictMax = Math.max(1, maxStrictResponseBytes);
        int boundedTextMax = Math.max(1, maxTextResponseBytes);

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

        long startNs = System.nanoTime();
        long totalDeadlineNs = startNs + TimeUnit.MILLISECONDS.toNanos(Math.max(boundedReadMs, boundedConnectMs));
        long overallDeadlineNs = totalDeadlineNs;

        try {
            Socket rawSocket = new Socket(Proxy.NO_PROXY);
            activeSocket.set(rawSocket);
            checkCancelled(cancelled, cancellationToken);

            // Connect directly to pre-validated InetAddress — ZERO secondary DNS resolution!
            rawSocket.connect(new InetSocketAddress(pinnedAddress, port), boundedConnectMs);
            checkCancelled(cancelled, cancellationToken);

            // Bound read/handshake/body phase strictly by both boundedReadMs and totalDeadlineNs.
            long readPhaseDeadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(boundedReadMs);
            overallDeadlineNs = Math.min(totalDeadlineNs, readPhaseDeadlineNs);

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

            tlsSocket.setSoTimeout(remainingTimeoutMs(overallDeadlineNs));
            writeHttpRequest(tlsSocket.getOutputStream(), host, requestTarget, headers);
            checkCancelled(cancelled, cancellationToken);

            DeadlineEnforcingInputStream deadlineStream = new DeadlineEnforcingInputStream(
                    tlsSocket, tlsSocket.getInputStream(), overallDeadlineNs, cancelled, cancellationToken);
            BufferedInputStream in = new BufferedInputStream(deadlineStream, STREAM_BUFFER_SIZE);
            ParsedHeaders parsed = readStatusAndHeaders(in, cancelled, cancellationToken);

            String mediaType = extractMediaType(parsed.headers());
            boolean truncateText = allowTextTruncation && UrlSecurityPolicy.isTruncatableTextContentType(mediaType);
            int effectiveLimit = truncateText ? boundedTextMax : boundedStrictMax;

            long declaredLength = parseDeclaredContentLength(parsed.headers());
            if (!truncateText && declaredLength > effectiveLimit) {
                throw new TransportFailureException(
                        FailureKind.BODY_TOO_LARGE,
                        "Content-Length exceeds limit (" + declaredLength + " > " + effectiveLimit + ")");
            }

            byte[] finalBody;
            if (hasNoResponseBody(parsed.statusCode()) || declaredLength == 0L) {
                finalBody = new byte[0];
            } else {
                boolean chunked = isChunkedTransferEncoding(parsed.headers());
                boolean gzipped = isGzipContentEncoding(parsed.headers());
                finalBody = readResponseBody(
                        in, chunked, declaredLength, gzipped, truncateText, effectiveLimit, cancelled, cancellationToken);
            }

            return new TransportResponse(parsed.statusCode(), parsed.headers(), finalBody);
        } catch (TransportFailureException ex) {
            throw ex;
        } catch (SocketTimeoutException ex) {
            if (cancelled.get() || isCancelled(cancellationToken)) {
                throw new TransportFailureException(FailureKind.CANCELLED, "cancelled", ex);
            }
            throw new TransportFailureException(FailureKind.TIMEOUT, "socket_timeout", ex);
        } catch (IOException ex) {
            if (ex.getCause() instanceof TransportFailureException tfe) {
                throw tfe;
            }
            if (cancelled.get() || isCancelled(cancellationToken)) {
                throw new TransportFailureException(FailureKind.CANCELLED, "cancelled", ex);
            }
            if (System.nanoTime() >= overallDeadlineNs) {
                throw new TransportFailureException(FailureKind.TIMEOUT, "read_deadline_exceeded", ex);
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
            InputStream in,
            AtomicBoolean cancelled,
            CancellationToken token) throws IOException {
        while (true) {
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

    private byte[] readResponseBody(
            InputStream in,
            boolean chunked,
            long declaredLength,
            boolean gzipped,
            boolean truncateText,
            int effectiveLimit,
            AtomicBoolean cancelled,
            CancellationToken token) throws IOException {
        InputStream framed;
        if (chunked) {
            int maxFramingOverhead = Math.max(65_536, effectiveLimit / 2);
            framed = new ChunkedBodyInputStream(in, truncateText ? -1L : effectiveLimit, maxFramingOverhead);
        } else if (declaredLength >= 0L) {
            framed = new FixedLengthInputStream(in, declaredLength);
        } else {
            framed = in;
        }

        AtomicBoolean wireCapHit = new AtomicBoolean(false);
        InputStream bodyStream = framed;
        GZIPInputStream gzipStream = null;
        if (gzipped) {
            InputStream wireBounded = new WireBoundedInputStream(framed, effectiveLimit, !truncateText, wireCapHit);
            PushbackInputStream peek = new PushbackInputStream(wireBounded, 1);
            int firstByte = peek.read();
            if (firstByte == -1) {
                return new byte[0];
            }
            peek.unread(firstByte);
            gzipStream = new GZIPInputStream(peek, 4_096);
            bodyStream = gzipStream;
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(effectiveLimit, 16_384));
        byte[] buf = new byte[STREAM_BUFFER_SIZE];
        int total = 0;
        try {
            if (truncateText) {
                while (total < effectiveLimit) {
                    checkCancelled(cancelled, token);
                    int toRead = Math.min(buf.length, effectiveLimit - total);
                    int n = bodyStream.read(buf, 0, toRead);
                    if (n == -1) {
                        break;
                    }
                    out.write(buf, 0, n);
                    total += n;
                }
            } else {
                while (true) {
                    checkCancelled(cancelled, token);
                    int n = bodyStream.read(buf);
                    if (n == -1) {
                        break;
                    }
                    if (n > effectiveLimit - total) {
                        throw new TransportFailureException(
                                FailureKind.BODY_TOO_LARGE,
                                (gzipped ? "Decompressed gzip response" : "Response stream")
                                        + " exceeded limit of " + effectiveLimit + " bytes");
                    }
                    out.write(buf, 0, n);
                    total += n;
                }
            }
            return out.toByteArray();
        } catch (EOFException ex) {
            if (truncateText && gzipped && wireCapHit.get() && out.size() > 0) {
                return out.toByteArray();
            }
            throw ex;
        } finally {
            if (gzipStream != null) {
                try {
                    gzipStream.close();
                } catch (IOException ignored) {
                    // Best-effort native Inflater cleanup; socket closes in executeGet finally.
                }
            }
        }
    }

    /**
     * Wraps the raw socket input stream so EVERY underlying read updates {@code soTimeout} strictly
     * to the remaining monotonic deadline and fails with {@link FailureKind#TIMEOUT} once the
     * overall deadline expires — even against servers dripping 1 byte every 50 ms.
     */
    private static final class DeadlineEnforcingInputStream extends InputStream {
        private final Socket socket;
        private final InputStream delegate;
        private final long deadlineNs;
        private final AtomicBoolean cancelled;
        private final CancellationToken token;

        DeadlineEnforcingInputStream(
                Socket socket,
                InputStream delegate,
                long deadlineNs,
                AtomicBoolean cancelled,
                CancellationToken token) {
            this.socket = socket;
            this.delegate = delegate;
            this.deadlineNs = deadlineNs;
            this.cancelled = cancelled;
            this.token = token;
        }

        @Override
        public int read() throws IOException {
            checkCancelled(cancelled, token);
            socket.setSoTimeout(remainingTimeoutMs(deadlineNs));
            int b = delegate.read();
            checkCancelled(cancelled, token);
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            checkCancelled(cancelled, token);
            socket.setSoTimeout(remainingTimeoutMs(deadlineNs));
            int n = delegate.read(b, off, len);
            checkCancelled(cancelled, token);
            return n;
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }

    private static final class FixedLengthInputStream extends InputStream {
        private final InputStream in;
        private long remaining;

        FixedLengthInputStream(InputStream in, long contentLength) {
            this.in = in;
            this.remaining = Math.max(0L, contentLength);
        }

        @Override
        public int read() throws IOException {
            if (remaining <= 0L) {
                return -1;
            }
            int b = in.read();
            if (b == -1) {
                throw new EOFException("truncated_fixed_length_body");
            }
            remaining--;
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            if (remaining <= 0L) {
                return -1;
            }
            int toRead = (int) Math.min(len, remaining);
            int n = in.read(b, off, toRead);
            if (n == -1) {
                throw new EOFException("truncated_fixed_length_body");
            }
            remaining -= n;
            return n;
        }
    }

    private static final class WireBoundedInputStream extends InputStream {
        private final InputStream in;
        private final long maxWireBytes;
        private final boolean strict;
        private final AtomicBoolean capHit;
        private long totalRead = 0L;

        WireBoundedInputStream(InputStream in, long maxWireBytes, boolean strict, AtomicBoolean capHit) {
            this.in = in;
            this.maxWireBytes = maxWireBytes;
            this.strict = strict;
            this.capHit = capHit;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n == -1 ? -1 : (one[0] & 0xFF);
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            if (totalRead >= maxWireBytes) {
                if (strict) {
                    int extra = in.read();
                    if (extra != -1) {
                        throw new TransportFailureException(
                                FailureKind.BODY_TOO_LARGE,
                                "Response stream exceeded wire limit of " + maxWireBytes + " bytes");
                    }
                    return -1;
                }
                capHit.set(true);
                return -1;
            }
            int toRead = strict ? len : (int) Math.min(len, maxWireBytes - totalRead);
            int n = in.read(b, off, toRead);
            if (n == -1) {
                return -1;
            }
            totalRead += n;
            if (strict && totalRead > maxWireBytes) {
                throw new TransportFailureException(
                        FailureKind.BODY_TOO_LARGE,
                        "Response stream exceeded wire limit of " + maxWireBytes + " bytes");
            }
            return n;
        }
    }

    private static final class ChunkedBodyInputStream extends InputStream {
        private final InputStream in;
        private final long maxStrictWireBytes;
        private final int maxFramingOverhead;
        private long totalPayloadBytes = 0L;
        private long remainingInChunk = 0L;
        private int totalFramingOverhead = 0;
        private boolean needChunkTerminator = false;
        private boolean eof = false;

        ChunkedBodyInputStream(InputStream in, long maxStrictWireBytes, int maxFramingOverhead) {
            this.in = in;
            this.maxStrictWireBytes = maxStrictWireBytes;
            this.maxFramingOverhead = maxFramingOverhead;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n == -1 ? -1 : (one[0] & 0xFF);
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            if (eof) {
                return -1;
            }
            while (remainingInChunk == 0L) {
                if (needChunkTerminator) {
                    consumeChunkTerminator();
                    needChunkTerminator = false;
                }
                if (!readNextChunkHeader()) {
                    eof = true;
                    return -1;
                }
            }
            int toRead = (int) Math.min(len, remainingInChunk);
            int n = in.read(b, off, toRead);
            if (n == -1) {
                throw new EOFException("truncated_chunk_payload");
            }
            remainingInChunk -= n;
            totalPayloadBytes += n;
            if (maxStrictWireBytes >= 0L && totalPayloadBytes > maxStrictWireBytes) {
                throw new TransportFailureException(
                        FailureKind.BODY_TOO_LARGE,
                        "Chunked response exceeded wire limit of " + maxStrictWireBytes + " bytes");
            }
            if (remainingInChunk == 0L) {
                needChunkTerminator = true;
            }
            return n;
        }

        private boolean readNextChunkHeader() throws IOException {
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
            if (chunkSize < 0L) {
                throw new TransportFailureException(FailureKind.IO_ERROR, "negative_chunk_size");
            }
            if (chunkSize == 0L) {
                int trailerBytes = 0;
                while (true) {
                    String trailer = readLineBounded(in, MAX_LINE_BYTES);
                    if (trailer == null || trailer.isEmpty()) {
                        break;
                    }
                    trailerBytes += trailer.length() + 2;
                    if (trailerBytes > MAX_TOTAL_HEADER_BYTES) {
                        throw new TransportFailureException(FailureKind.BODY_TOO_LARGE, "chunk_trailers_too_large");
                    }
                }
                return false;
            }
            if (maxStrictWireBytes >= 0L && chunkSize > maxStrictWireBytes - totalPayloadBytes) {
                throw new TransportFailureException(
                        FailureKind.BODY_TOO_LARGE,
                        "Chunked response exceeded wire limit of " + maxStrictWireBytes + " bytes");
            }
            remainingInChunk = chunkSize;
            return true;
        }

        private void consumeChunkTerminator() throws IOException {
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

    private static String extractMediaType(Map<String, List<String>> headers) {
        List<String> values = headers.get("content-type");
        if (values == null || values.isEmpty() || values.get(0) == null) {
            return "";
        }
        String raw = values.get(0);
        int semi = raw.indexOf(';');
        return (semi >= 0 ? raw.substring(0, semi) : raw).trim().toLowerCase(Locale.ROOT);
    }

    private static boolean hasNoResponseBody(int statusCode) {
        return statusCode == 204 || statusCode == 304 || (statusCode >= 100 && statusCode < 200);
    }

    static String buildRequestTarget(URI uri) {
        String rawPath = uri.getRawPath();
        if (rawPath == null || rawPath.isEmpty()) {
            rawPath = "/";
        }
        String encodedPath = percentEncodeNonAscii(rawPath);
        String rawQuery = uri.getRawQuery();
        return rawQuery != null ? encodedPath + "?" + percentEncodeNonAscii(rawQuery) : encodedPath;
    }

    private static String percentEncodeNonAscii(String input) {
        boolean hasNonAscii = false;
        for (int i = 0; i < input.length(); i++) {
            if (input.charAt(i) >= 0x80) {
                hasNonAscii = true;
                break;
            }
        }
        if (!hasNonAscii) {
            return input;
        }
        StringBuilder out = new StringBuilder(input.length() + 16);
        int i = 0;
        while (i < input.length()) {
            int cp = input.codePointAt(i);
            int charCount = Character.charCount(cp);
            if (cp < 0x80) {
                out.append((char) cp);
            } else {
                byte[] utf8 = input.substring(i, i + charCount).getBytes(StandardCharsets.UTF_8);
                for (byte b : utf8) {
                    int unsigned = b & 0xFF;
                    out.append('%')
                            .append(Character.toUpperCase(Character.forDigit((unsigned >>> 4) & 0xF, 16)))
                            .append(Character.toUpperCase(Character.forDigit(unsigned & 0xF, 16)));
                }
            }
            i += charCount;
        }
        return out.toString();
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
