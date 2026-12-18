package com.aria.companion.external;

import com.aria.companion.protocol.CancellationToken;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.util.List;
import java.util.Map;

/**
 * Low-level HTTP transport executing a single non-redirecting GET request against a pre-validated
 * pinned IP address (preventing DNS rebinding in production) or an injected loopback stub in tests.
 */
public interface ExternalHttpTransport {

    record TransportResponse(
            int statusCode,
            Map<String, List<String>> headers,
            byte[] body) {

        public TransportResponse {
            headers = headers == null ? Map.of() : Map.copyOf(headers);
            body = body == null ? new byte[0] : body;
        }
    }

    enum FailureKind {
        BODY_TOO_LARGE,
        TIMEOUT,
        CANCELLED,
        IO_ERROR
    }

    final class TransportFailureException extends IOException {
        private final FailureKind kind;

        public TransportFailureException(FailureKind kind, String message) {
            super(message);
            this.kind = kind == null ? FailureKind.IO_ERROR : kind;
        }

        public TransportFailureException(FailureKind kind, String message, Throwable cause) {
            super(message, cause);
            this.kind = kind == null ? FailureKind.IO_ERROR : kind;
        }

        public FailureKind kind() {
            return kind;
        }
    }

    /**
     * Executes a single HTTP GET request with redirects disabled, connecting strictly to
     * {@code pinnedAddress} while using {@code uri.getHost()} for HTTP {@code Host} and TLS SNI.
     */
    TransportResponse executeGet(
            URI uri,
            InetAddress pinnedAddress,
            Map<String, String> headers,
            int connectTimeoutMs,
            int readTimeoutMs,
            int maxResponseBytes,
            CancellationToken cancellationToken) throws TransportFailureException;

    /**
     * Executes a single HTTP GET request with distinct strict vs. truncatable-text response byte
     * caps. When {@code allowTextTruncation} is {@code true} and the response {@code Content-Type}
     * is HTML, XHTML, Markdown, or plain text, implementations should stop cleanly at
     * {@code maxTextResponseBytes} decompressed bytes, close the socket, and return the bytes read
     * so far without throwing {@link FailureKind#BODY_TOO_LARGE}. For JSON and non-truncatable
     * responses (including {@code robots.txt}), exceeding {@code maxStrictResponseBytes} throws
     * {@link FailureKind#BODY_TOO_LARGE}.
     */
    default TransportResponse executeGet(
            URI uri,
            InetAddress pinnedAddress,
            Map<String, String> headers,
            int connectTimeoutMs,
            int readTimeoutMs,
            int maxStrictResponseBytes,
            int maxTextResponseBytes,
            boolean allowTextTruncation,
            CancellationToken cancellationToken) throws TransportFailureException {
        return executeGet(
                uri,
                pinnedAddress,
                headers,
                connectTimeoutMs,
                readTimeoutMs,
                allowTextTruncation ? maxTextResponseBytes : maxStrictResponseBytes,
                cancellationToken);
    }
}
