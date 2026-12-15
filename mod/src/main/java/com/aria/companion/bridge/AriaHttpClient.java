package com.aria.companion.bridge;

import com.aria.companion.AriaConfig;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.ProtocolConstants;
import com.google.gson.JsonParseException;
import com.google.gson.annotations.SerializedName;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Loopback-only JDK 21 HttpClient wrapper for the local Aria Python backend.
 * Enforces loopback host, X-Aria-Token auth header, 262,144-byte size cap,
 * timeouts, exponential backoff, and secret redaction in logs/errors.
 */
public final class AriaHttpClient {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria.bridge.http");
    private static final long INITIAL_BACKOFF_MS = 500L;
    private static final long MAX_BACKOFF_MS = 10_000L;

    private final AriaConfig config;
    private final HttpClient httpClient;
    private final Supplier<String> tokenSupplier;
    private final LongSupplier clockMs;

    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private final AtomicLong backoffUntilMs = new AtomicLong(0L);

    public AriaHttpClient(AriaConfig config) {
        this(config, config::resolveAuthToken, System::currentTimeMillis);
    }

    public AriaHttpClient(AriaConfig config, Supplier<String> tokenSupplier, LongSupplier clockMs) {
        this.config = Objects.requireNonNull(config, "config");
        this.tokenSupplier = Objects.requireNonNull(tokenSupplier, "tokenSupplier");
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
        if (!AriaConfig.isLoopback(config.host())) {
            throw new IllegalArgumentException("Refusing non-loopback Aria host: " + config.host());
        }
        int connectTimeoutMs = Math.min(config.requestTimeoutMs(), 3_000);
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public static final class HealthResponse {
        public String status = "";
        @SerializedName("schema_version")
        public String schemaVersion = "";
        public String mode = "";
        @SerializedName("provider_name")
        public String providerName = "";
        @SerializedName("mcp_status")
        public String mcpStatus = "";
    }

    public static final class AriaHttpException extends RuntimeException {
        private final String errorCode;
        private final int httpStatus;
        private final boolean retryable;

        public AriaHttpException(String errorCode, int httpStatus, boolean retryable, String message) {
            super(message);
            this.errorCode = errorCode;
            this.httpStatus = httpStatus;
            this.retryable = retryable;
        }

        public AriaHttpException(String errorCode, int httpStatus, boolean retryable, String message, Throwable cause) {
            super(message, cause);
            this.errorCode = errorCode;
            this.httpStatus = httpStatus;
            this.retryable = retryable;
        }

        public String errorCode() {
            return errorCode;
        }

        public int httpStatus() {
            return httpStatus;
        }

        public boolean retryable() {
            return retryable;
        }
    }

    public boolean isInBackoffWindow() {
        return clockMs.getAsLong() < backoffUntilMs.get();
    }

    public long remainingBackoffMs() {
        return Math.max(0L, backoffUntilMs.get() - clockMs.getAsLong());
    }

    public void resetBackoff() {
        consecutiveFailures.set(0);
        backoffUntilMs.set(0L);
    }

    public HealthResponse fetchHealth() {
        URI uri = buildLoopbackUri("/v1/health");
        HttpRequest request = HttpRequest.newBuilder(uri)
                .GET()
                .timeout(Duration.ofMillis(Math.min(config.requestTimeoutMs(), 4_000)))
                .header("Accept", "application/json")
                .build();
        try {
            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            String body = validateAndDecodeResponse(response, "");
            HealthResponse parsed = parseJson(body, HealthResponse.class, "health");
            resetBackoff();
            return parsed;
        } catch (AriaHttpException ex) {
            if (ex.retryable()) {
                recordFailure();
            }
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AriaHttpException("cancelled", 0, false, "Health check interrupted", ex);
        } catch (IOException ex) {
            recordFailure();
            throw new AriaHttpException("backend_offline", 0, true, "Aria backend unreachable", ex);
        }
    }

    public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> postTurnAsync(
            AriaProtocolModels.PlayerMessageRequest payload) {
        String token = requireAuthToken();
        byte[] bodyBytes = serializeBounded(payload);
        URI uri = buildLoopbackUri("/v1/turns");
        HttpRequest request = HttpRequest.newBuilder(uri)
                .POST(HttpRequest.BodyPublishers.ofByteArray(bodyBytes))
                .timeout(Duration.ofMillis(config.requestTimeoutMs()))
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Accept", "application/json")
                .header(ProtocolConstants.AUTH_HEADER, token)
                .build();

        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray())
                .handle((response, throwable) -> {
                    if (throwable != null) {
                        Throwable unwrapped = unwrap(throwable);
                        if (unwrapped instanceof AriaHttpException httpEx) {
                            if (httpEx.retryable()) {
                                recordFailure();
                            }
                            throw httpEx;
                        }
                        recordFailure();
                        String msg = redactSecrets(
                                unwrapped.getMessage() == null ? unwrapped.getClass().getSimpleName() : unwrapped.getMessage(),
                                token);
                        LOGGER.debug("Aria turn HTTP failure: {}", msg);
                        throw new AriaHttpException("backend_offline", 0, true, "Aria backend request failed: " + msg, unwrapped);
                    }
                    String body = validateAndDecodeResponse(response, token);
                    AriaProtocolModels.CompanionReplyResponse parsed =
                            parseJson(body, AriaProtocolModels.CompanionReplyResponse.class, "turn_reply");
                    if (parsed.schemaVersion == null || !parsed.schemaVersion.startsWith("1.")
                            || parsed.requestId == null || parsed.requestId.isBlank()) {
                        throw new AriaHttpException("malformed_response", response.statusCode(), false,
                                "Invalid CompanionReplyResponse schema fields");
                    }
                    resetBackoff();
                    return parsed;
                });
    }

    public AriaProtocolModels.CancellationResponse postCancel(
            String requestId, AriaProtocolModels.CancellationRequest payload) {
        String token = requireAuthToken();
        byte[] bodyBytes = serializeBounded(payload);
        String encodedId = URLEncoder.encode(requestId, StandardCharsets.UTF_8);
        URI uri = buildLoopbackUri("/v1/turns/" + encodedId + "/cancel");
        HttpRequest request = HttpRequest.newBuilder(uri)
                .POST(HttpRequest.BodyPublishers.ofByteArray(bodyBytes))
                .timeout(Duration.ofMillis(Math.min(config.requestTimeoutMs(), 4_000)))
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Accept", "application/json")
                .header(ProtocolConstants.AUTH_HEADER, token)
                .build();
        try {
            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            String body = validateAndDecodeResponse(response, token);
            return parseJson(body, AriaProtocolModels.CancellationResponse.class, "cancel");
        } catch (AriaHttpException ex) {
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AriaHttpException("cancelled", 0, false, "Cancel request interrupted", ex);
        } catch (IOException ex) {
            String msg = redactSecrets(ex.getMessage(), token);
            throw new AriaHttpException("backend_offline", 0, true, "Cancel request failed: " + msg, ex);
        }
    }

    public AriaProtocolModels.EventAckResponse postEvents(AriaProtocolModels.EventBatchRequest payload) {
        String token = requireAuthToken();
        byte[] bodyBytes = serializeBounded(payload);
        URI uri = buildLoopbackUri("/v1/events");
        HttpRequest request = HttpRequest.newBuilder(uri)
                .POST(HttpRequest.BodyPublishers.ofByteArray(bodyBytes))
                .timeout(Duration.ofMillis(Math.min(config.requestTimeoutMs(), 6_000)))
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Accept", "application/json")
                .header(ProtocolConstants.AUTH_HEADER, token)
                .build();
        try {
            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            String body = validateAndDecodeResponse(response, token);
            AriaProtocolModels.EventAckResponse ack =
                    parseJson(body, AriaProtocolModels.EventAckResponse.class, "event_ack");
            resetBackoff();
            return ack;
        } catch (AriaHttpException ex) {
            if (ex.retryable()) {
                recordFailure();
            }
            throw ex;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AriaHttpException("cancelled", 0, false, "Event batch interrupted", ex);
        } catch (IOException ex) {
            recordFailure();
            String msg = redactSecrets(ex.getMessage(), token);
            throw new AriaHttpException("backend_offline", 0, true, "Event batch failed: " + msg, ex);
        }
    }

    public boolean postActionResult(AriaProtocolModels.ActionResultReport report) {
        String token = requireAuthToken();
        byte[] bodyBytes = serializeBounded(report);
        URI uri = buildLoopbackUri("/v1/actions/result");
        HttpRequest request = HttpRequest.newBuilder(uri)
                .POST(HttpRequest.BodyPublishers.ofByteArray(bodyBytes))
                .timeout(Duration.ofMillis(Math.min(config.requestTimeoutMs(), 4_000)))
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Accept", "application/json")
                .header(ProtocolConstants.AUTH_HEADER, token)
                .build();
        try {
            HttpResponse<byte[]> response = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
            validateAndDecodeResponse(response, token);
            return true;
        } catch (AriaHttpException ex) {
            LOGGER.debug("Action result report rejected ({}): {}", ex.httpStatus(), redactSecrets(ex.getMessage(), token));
            return false;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (IOException ex) {
            LOGGER.debug("Action result report offline: {}", redactSecrets(ex.getMessage(), token));
            return false;
        }
    }

    public static String redactSecrets(String raw, String secret) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String sanitized = raw;
        if (secret != null && !secret.isBlank()) {
            sanitized = sanitized.replace(secret, "[REDACTED]");
        }
        sanitized = sanitized.replaceAll("(?i)(X-Aria-Token\\s*[:=]\\s*)([^\\s,;\"']+)", "$1[REDACTED]");
        sanitized = sanitized.replaceAll("(?i)(Bearer\\s+)([^\\s,;\"']+)", "$1[REDACTED]");
        return sanitized;
    }

    private URI buildLoopbackUri(String path) {
        URI uri = URI.create(config.baseUrl() + path);
        if (!AriaConfig.isLoopback(uri.getHost())) {
            throw new IllegalStateException("Blocked non-loopback URI host: " + uri.getHost());
        }
        return uri;
    }

    private String requireAuthToken() {
        String token = tokenSupplier.get();
        if (token == null || token.isBlank()) {
            recordFailure();
            throw new AriaHttpException("missing_auth_token", 401, false,
                    "Local Aria auth token unavailable (backend not started or secret file missing)");
        }
        return token.trim();
    }

    private byte[] serializeBounded(Object payload) {
        String json = ProtocolConstants.GSON.toJson(payload);
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > ProtocolConstants.MAX_REQUEST_BYTES) {
            throw new AriaHttpException("payload_too_large", 413, false,
                    "Serialized request exceeds " + ProtocolConstants.MAX_REQUEST_BYTES + " bytes (" + bytes.length + ")");
        }
        return bytes;
    }

    private String validateAndDecodeResponse(HttpResponse<byte[]> response, String secret) {
        byte[] bodyBytes = response.body() == null ? new byte[0] : response.body();
        if (bodyBytes.length > ProtocolConstants.MAX_REQUEST_BYTES) {
            throw new AriaHttpException("response_too_large", response.statusCode(), false,
                    "Response body exceeds " + ProtocolConstants.MAX_REQUEST_BYTES + " byte cap");
        }
        String body = new String(bodyBytes, StandardCharsets.UTF_8);
        int status = response.statusCode();
        if (status == 401 || status == 403) {
            throw new AriaHttpException("unauthorized", status, false, "Authentication rejected by local Aria backend");
        }
        if (status == 413) {
            throw new AriaHttpException("payload_too_large", status, false, "Request rejected as oversized (413)");
        }
        if (status >= 500) {
            throw new AriaHttpException("backend_error", status, true,
                    "Local Aria backend server error (" + status + "): " + redactSecrets(truncate(body, 200), secret));
        }
        if (status < 200 || status >= 300) {
            throw new AriaHttpException("http_" + status, status, false,
                    "Local Aria backend returned HTTP " + status + ": " + redactSecrets(truncate(body, 200), secret));
        }
        return body;
    }

    private <T> T parseJson(String body, Class<T> clazz, String label) {
        try {
            T parsed = ProtocolConstants.GSON.fromJson(body, clazz);
            if (parsed == null) {
                throw new AriaHttpException("malformed_response", 200, false, "Empty JSON response for " + label);
            }
            return parsed;
        } catch (JsonParseException ex) {
            throw new AriaHttpException("malformed_response", 200, false, "Malformed JSON response for " + label, ex);
        }
    }

    private void recordFailure() {
        int failures = consecutiveFailures.incrementAndGet();
        long shift = Math.min(failures - 1, 5);
        long delay = Math.min(MAX_BACKOFF_MS, INITIAL_BACKOFF_MS << shift);
        backoffUntilMs.set(clockMs.getAsLong() + delay);
    }

    private static Throwable unwrap(Throwable t) {
        if (t instanceof CompletionException && t.getCause() != null) {
            return t.getCause();
        }
        return t;
    }

    private static String truncate(String s, int maxLen) {
        if (s == null || s.length() <= maxLen) {
            return s == null ? "" : s;
        }
        return s.substring(0, maxLen) + "...";
    }
}
