package com.aria.companion.external;

import com.aria.companion.external.ExternalHttpTransport.FailureKind;
import com.aria.companion.external.ExternalHttpTransport.TransportFailureException;
import com.aria.companion.external.ExternalHttpTransport.TransportResponse;
import com.aria.companion.external.FetchOutcome.Status;
import com.aria.companion.external.UrlSecurityPolicy.PreValidationOutcome;
import com.aria.companion.external.UrlSecurityPolicy.ValidatedTarget;
import com.aria.companion.external.UrlSecurityPolicy.ValidationOutcome;
import com.aria.companion.protocol.CancellationToken;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Production-grade safe external HTTP GET client enforcing URL/SSRF validation, DNS pinning,
 * bounded manual redirects, {@code robots.txt} compliance, Content-Type allowlist, body cap,
 * zero-retry {@code 429} and bot-challenge circuit breakers, per-host polite pacing, deadline
 * budgeting, and cooperative cancellation.
 *
 * <p>Guarantees ZERO I/O in constructor and NEVER attaches {@code Authorization}, {@code Cookie},
 * {@code Proxy-Authorization}, {@code X-Api-Key}, or {@code X-Aria-Token} headers.
 */
public final class SafeExternalHttpClient implements ExternalFetchClient {

    private static final Logger LOGGER = LoggerFactory.getLogger("aria.external.http");

    public static final String USER_AGENT =
            "wzy-782/aria-companion/0.1.0 (Minecraft 1.21.1 NeoForge; https://github.com/wzy-782/aria)";

    public static final int MAX_SINGLE_REQUEST_MS = 3_000;

    private static final long DEFAULT_MIN_HOST_INTERVAL_MS = 250L;
    private static final long MIN_RETRY_AFTER_SECONDS = 5L;
    private static final long MAX_RETRY_AFTER_SECONDS = 3_600L;
    private static final long DEFAULT_RETRY_AFTER_SECONDS = 60L;
    private static final long BOT_CHALLENGE_COOLDOWN_MS = 120_000L;
    private static final int MAX_HOST_STATE_ENTRIES = 256;
    private static final String DEFAULT_ACCEPT =
            "application/json, text/html, text/markdown, text/plain;q=0.8";

    private static final Set<String> ALLOWED_EXACT_MEDIA_TYPES = Set.of(
            "application/json",
            "text/html",
            "application/xhtml+xml",
            "text/plain",
            "text/markdown",
            "text/x-markdown");

    private static final List<String> BOT_CHALLENGE_BODY_MARKERS = List.of(
            "just a moment...",
            "cf-browser-verification",
            "/cdn-cgi/challenge-platform",
            "attention required! | cloudflare",
            "verify you are human",
            "captcha",
            "cf-turnstile",
            "checking your browser",
            "enable javascript and cookies to continue");

    private enum CooldownKind {
        RATE_LIMITED,
        BOT_CHALLENGE
    }

    private record CooldownEntry(long untilEpochMs, CooldownKind kind) {}

    private static final class HostPaceState {
        long lastClockMs = Long.MIN_VALUE;
        volatile long lastMonoNs = System.nanoTime();
    }

    private final ExternalHttpTransport transport;
    private final DnsResolver dnsResolver;
    private final ExternalCacheStore cacheStore;
    private final Clock clock;
    private final long minHostIntervalMs;
    private final ConcurrentHashMap<String, CooldownEntry> hostCooldowns;
    private final ConcurrentHashMap<String, HostPaceState> hostPaceStates;
    private final int maxHttpRequests;
    private final AtomicInteger executedRequestCount;

    /**
     * Constructs a safe external HTTP client with zero I/O.
     */
    public SafeExternalHttpClient(
            ExternalHttpTransport transport,
            DnsResolver dnsResolver,
            ExternalCacheStore cacheStore,
            Clock clock,
            long minHostIntervalMs) {
        this(
                transport,
                dnsResolver,
                cacheStore,
                clock,
                minHostIntervalMs,
                new ConcurrentHashMap<>(),
                new ConcurrentHashMap<>(),
                Integer.MAX_VALUE,
                new AtomicInteger(0));
    }

    private SafeExternalHttpClient(
            ExternalHttpTransport transport,
            DnsResolver dnsResolver,
            ExternalCacheStore cacheStore,
            Clock clock,
            long minHostIntervalMs,
            ConcurrentHashMap<String, CooldownEntry> hostCooldowns,
            ConcurrentHashMap<String, HostPaceState> hostPaceStates,
            int maxHttpRequests,
            AtomicInteger executedRequestCount) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.dnsResolver = dnsResolver == null ? DnsResolver.SYSTEM : dnsResolver;
        this.cacheStore = cacheStore;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.minHostIntervalMs = Math.max(0L, minHostIntervalMs);
        this.hostCooldowns = hostCooldowns;
        this.hostPaceStates = hostPaceStates;
        this.maxHttpRequests = Math.max(0, maxHttpRequests);
        this.executedRequestCount = executedRequestCount;
    }

    /**
     * Production factory performing ZERO I/O. Uses {@link PinnedTlsHttpTransport},
     * {@link DnsResolver#SYSTEM}, {@link Clock#systemUTC()}, and {@code 250 ms} per-host spacing.
     */
    public static SafeExternalHttpClient createProduction(ExternalCacheStore cacheStore) {
        return new SafeExternalHttpClient(
                new PinnedTlsHttpTransport(),
                DnsResolver.SYSTEM,
                cacheStore,
                Clock.systemUTC(),
                DEFAULT_MIN_HOST_INTERVAL_MS);
    }

    @Override
    public ExternalFetchClient withRequestBudget(int maxHttpRequests) {
        return new SafeExternalHttpClient(
                this.transport,
                this.dnsResolver,
                this.cacheStore,
                this.clock,
                this.minHostIntervalMs,
                this.hostCooldowns,
                this.hostPaceStates,
                Math.max(0, maxHttpRequests),
                new AtomicInteger(0));
    }

    @Override
    public int requestCount() {
        return executedRequestCount.get();
    }

    @Override
    public boolean isHostCoolingDown(String host) {
        String normalized = normalizeHost(host);
        if (normalized.isEmpty()) {
            return false;
        }
        return activeCooldown(normalized) != null;
    }

    @Override
    public FetchOutcome get(
            String url,
            String acceptHeader,
            long deadlineEpochMs,
            CancellationToken cancellationToken) {
        CancellationToken token = cancellationToken == null ? CancellationToken.NONE : cancellationToken;
        if (token.isCancelled()) {
            return FetchOutcome.failure(Status.CANCELLED, "cancelled");
        }
        if (clock.millis() >= deadlineEpochMs) {
            return FetchOutcome.failure(Status.TIMEOUT, "deadline_exceeded");
        }

        String currentUrl = url;
        for (int redirectCount = 0; ; redirectCount++) {
            if (token.isCancelled()) {
                return FetchOutcome.failure(Status.CANCELLED, "cancelled");
            }
            if (clock.millis() >= deadlineEpochMs) {
                return FetchOutcome.failure(Status.TIMEOUT, "deadline_exceeded");
            }

            TargetResolution resolution = resolveTargetBounded(currentUrl, deadlineEpochMs, token);
            if (resolution.failure() != null) {
                return resolution.failure();
            }

            ValidatedTarget target = resolution.target();
            String host = target.normalizedHost();

            CooldownEntry cooldown = activeCooldown(host);
            if (cooldown != null) {
                return cooldownOutcome(cooldown, target.uri());
            }

            if (!UrlSecurityPolicy.isFixedApiHost(host)) {
                RobotsCheckResult robotsResult = checkRobotsTxt(target, deadlineEpochMs, token);
                if (robotsResult.blockedOutcome() != null) {
                    return robotsResult.blockedOutcome();
                }
            }

            if (isRequestBudgetExhausted()) {
                return FetchOutcome.failure(Status.REQUEST_BUDGET_EXCEEDED, 0, target.uri(), "request_budget_exceeded");
            }

            FetchOutcome paceFailure = awaitHostInterval(host, target.uri(), deadlineEpochMs, token);
            if (paceFailure != null) {
                return paceFailure;
            }

            long remainingMs = deadlineEpochMs - clock.millis();
            if (remainingMs <= 0L) {
                return FetchOutcome.failure(Status.TIMEOUT, 0, target.uri(), "deadline_exceeded");
            }
            if (!tryConsumeRequestBudget()) {
                return FetchOutcome.failure(Status.REQUEST_BUDGET_EXCEEDED, 0, target.uri(), "request_budget_exceeded");
            }

            int singleRequestTimeoutMs = (int) Math.min(MAX_SINGLE_REQUEST_MS, remainingMs);
            Map<String, String> headers = buildSafeHeaders(acceptHeader);
            TransportResponse response;
            try {
                response = transport.executeGet(
                        target.uri(),
                        target.pinnedAddress(),
                        headers,
                        singleRequestTimeoutMs,
                        singleRequestTimeoutMs,
                        UrlSecurityPolicy.MAX_RESPONSE_BYTES,
                        UrlSecurityPolicy.MAX_TEXT_RESPONSE_BYTES,
                        true,
                        token);
            } catch (TransportFailureException ex) {
                return mapTransportFailure(ex, target.uri());
            }

            int status = response.statusCode();

            if (isRedirectStatus(status)) {
                if (redirectCount >= UrlSecurityPolicy.MAX_REDIRECTS) {
                    return FetchOutcome.failure(
                            Status.REDIRECT_LIMIT, status, target.uri(), "redirect_limit_exceeded");
                }
                String location = firstHeaderValue(response.headers(), "location");
                if (location.isEmpty()) {
                    return FetchOutcome.failure(
                            Status.HTTP_ERROR, status, target.uri(), "redirect_missing_location");
                }
                if (UrlSecurityPolicy.containsControlOrBidiChars(location)) {
                    return FetchOutcome.failure(
                            Status.BLOCKED_POLICY, status, target.uri(), "redirect_invalid_location");
                }
                URI nextUri;
                try {
                    nextUri = target.uri().resolve(location);
                } catch (IllegalArgumentException ex) {
                    return FetchOutcome.failure(
                            Status.BLOCKED_POLICY, status, target.uri(), "redirect_malformed_location");
                }
                currentUrl = nextUri.toString();
                continue;
            }

            if (status == 429 || (status == 403 && isZeroRateLimitRemaining(response.headers()))) {
                long cooldownSec = computeRateLimitCooldownSeconds(response.headers(), clock.instant());
                recordCooldown(host, cooldownSec * 1000L, CooldownKind.RATE_LIMITED);
                LOGGER.debug("External host {} rate-limited ({}), cooldown={}s", host, status, cooldownSec);
                return FetchOutcome.failure(
                        Status.RATE_LIMITED, status, target.uri(), "rate_limited:cooldown_" + cooldownSec + "s");
            }

            if (isBotChallengeResponse(status, response.headers(), response.body())) {
                recordCooldown(host, BOT_CHALLENGE_COOLDOWN_MS, CooldownKind.BOT_CHALLENGE);
                LOGGER.debug("External host {} returned bot challenge (status={})", host, status);
                return FetchOutcome.failure(
                        Status.BLOCKED_BOT_CHALLENGE, status, target.uri(), "bot_challenge_detected");
            }

            if (status == 503) {
                String retryAfter = firstHeaderValue(response.headers(), "retry-after");
                if (!retryAfter.isEmpty()) {
                    long cooldownSec = parseRetryAfterSeconds(retryAfter, clock.instant());
                    recordCooldown(host, cooldownSec * 1000L, CooldownKind.RATE_LIMITED);
                    LOGGER.debug("External host {} unavailable (503 Retry-After), cooldown={}s", host, cooldownSec);
                    return FetchOutcome.failure(
                            Status.RATE_LIMITED, status, target.uri(), "rate_limited:cooldown_" + cooldownSec + "s");
                }
            }

            if (status == 404 || status == 410) {
                return FetchOutcome.failure(Status.NOT_FOUND, status, target.uri(), "http_" + status);
            }

            if (status < 200 || status >= 300) {
                return FetchOutcome.failure(Status.HTTP_ERROR, status, target.uri(), "http_" + status);
            }

            String rawContentType = firstHeaderValue(response.headers(), "content-type");
            String mediaType = extractMediaType(rawContentType);
            if (!isAllowedContentType(mediaType)) {
                return FetchOutcome.failure(
                        Status.BAD_CONTENT_TYPE,
                        status,
                        target.uri(),
                        mediaType.isEmpty() ? "missing_content_type" : "bad_content_type:" + mediaType);
            }

            byte[] rawBody = response.body();
            Charset charset = extractCharset(rawContentType);
            String bodyText;
            if (UrlSecurityPolicy.isTruncatableTextContentType(mediaType)) {
                int cappedLen = Math.min(rawBody.length, UrlSecurityPolicy.MAX_TEXT_RESPONSE_BYTES);
                int safeLen = trimIncompleteTrailingSequence(rawBody, cappedLen, charset);
                bodyText = new String(rawBody, 0, safeLen, charset);
            } else {
                if (rawBody.length > UrlSecurityPolicy.MAX_RESPONSE_BYTES) {
                    return FetchOutcome.failure(
                            Status.BODY_TOO_LARGE, status, target.uri(), "response_body_exceeds_limit");
                }
                bodyText = new String(rawBody, charset);
            }
            return FetchOutcome.ok(status, target.uri(), mediaType, bodyText, response.headers());
        }
    }

    private record RobotsCheckResult(FetchOutcome blockedOutcome) {
        static final RobotsCheckResult ALLOWED = new RobotsCheckResult(null);

        static RobotsCheckResult blocked(FetchOutcome outcome) {
            return new RobotsCheckResult(outcome);
        }
    }

    private RobotsCheckResult checkRobotsTxt(
            ValidatedTarget target,
            long deadlineEpochMs,
            CancellationToken token) {
        String host = target.normalizedHost();
        RobotsTxtPolicy.Rules rules = null;

        if (cacheStore != null) {
            Optional<String> cached = cacheStore.getRobotsTxt(host);
            if (cached.isPresent()) {
                rules = RobotsTxtPolicy.parse(cached.get());
            }
        }

        if (rules == null) {
            RobotsFetchOutcome fetched = fetchRobotsTxt(target, deadlineEpochMs, token);
            if (fetched.failure() != null) {
                return RobotsCheckResult.blocked(fetched.failure());
            }
            rules = fetched.rules();
        }

        String pathAndQuery = buildPathAndQuery(target.uri());
        if (!rules.isPathAllowed(pathAndQuery)) {
            return RobotsCheckResult.blocked(
                    FetchOutcome.failure(Status.BLOCKED_ROBOTS, 0, target.uri(), "robots_disallow"));
        }
        return RobotsCheckResult.ALLOWED;
    }

    private record RobotsFetchOutcome(RobotsTxtPolicy.Rules rules, FetchOutcome failure) {}

    private RobotsFetchOutcome fetchRobotsTxt(
            ValidatedTarget initialTarget,
            long deadlineEpochMs,
            CancellationToken token) {
        String originalHost = initialTarget.normalizedHost();
        ValidatedTarget currentTarget = new ValidatedTarget(
                URI.create("https://" + originalHost + "/robots.txt"),
                originalHost,
                initialTarget.pinnedAddress());

        for (int redirectCount = 0; ; redirectCount++) {
            if (token.isCancelled()) {
                return new RobotsFetchOutcome(null, FetchOutcome.failure(Status.CANCELLED, "cancelled"));
            }
            if (clock.millis() >= deadlineEpochMs) {
                return new RobotsFetchOutcome(
                        null, FetchOutcome.failure(Status.TIMEOUT, 0, currentTarget.uri(), "deadline_exceeded"));
            }

            String currentHost = currentTarget.normalizedHost();
            CooldownEntry cooldown = activeCooldown(currentHost);
            if (cooldown != null) {
                return new RobotsFetchOutcome(null, cooldownOutcome(cooldown, currentTarget.uri()));
            }

            if (isRequestBudgetExhausted()) {
                return new RobotsFetchOutcome(
                        null,
                        FetchOutcome.failure(
                                Status.REQUEST_BUDGET_EXCEEDED, 0, currentTarget.uri(), "request_budget_exceeded"));
            }

            FetchOutcome paceFailure = awaitHostInterval(currentHost, currentTarget.uri(), deadlineEpochMs, token);
            if (paceFailure != null) {
                return new RobotsFetchOutcome(null, paceFailure);
            }

            long remainingMs = deadlineEpochMs - clock.millis();
            if (remainingMs <= 0L) {
                return new RobotsFetchOutcome(
                        null, FetchOutcome.failure(Status.TIMEOUT, 0, currentTarget.uri(), "deadline_exceeded"));
            }
            if (!tryConsumeRequestBudget()) {
                return new RobotsFetchOutcome(
                        null,
                        FetchOutcome.failure(
                                Status.REQUEST_BUDGET_EXCEEDED, 0, currentTarget.uri(), "request_budget_exceeded"));
            }

            int singleRequestTimeoutMs = (int) Math.min(MAX_SINGLE_REQUEST_MS, remainingMs);
            TransportResponse response;
            try {
                response = transport.executeGet(
                        currentTarget.uri(),
                        currentTarget.pinnedAddress(),
                        buildSafeHeaders("text/plain, */*;q=0.1"),
                        singleRequestTimeoutMs,
                        singleRequestTimeoutMs,
                        UrlSecurityPolicy.MAX_RESPONSE_BYTES,
                        UrlSecurityPolicy.MAX_RESPONSE_BYTES,
                        false,
                        token);
            } catch (TransportFailureException ex) {
                return new RobotsFetchOutcome(null, mapTransportFailure(ex, currentTarget.uri()));
            }

            int status = response.statusCode();
            if (isRedirectStatus(status)) {
                if (redirectCount >= UrlSecurityPolicy.MAX_REDIRECTS) {
                    return new RobotsFetchOutcome(
                            null,
                            FetchOutcome.failure(
                                    Status.REDIRECT_LIMIT, status, currentTarget.uri(), "robots_redirect_limit"));
                }
                String location = firstHeaderValue(response.headers(), "location");
                if (location.isEmpty() || UrlSecurityPolicy.containsControlOrBidiChars(location)) {
                    return new RobotsFetchOutcome(
                            null,
                            FetchOutcome.failure(
                                    Status.BLOCKED_POLICY, status, currentTarget.uri(), "robots_invalid_redirect"));
                }
                URI nextUri;
                try {
                    nextUri = currentTarget.uri().resolve(location);
                } catch (IllegalArgumentException ex) {
                    return new RobotsFetchOutcome(
                            null,
                            FetchOutcome.failure(
                                    Status.BLOCKED_POLICY, status, currentTarget.uri(), "robots_malformed_redirect"));
                }
                TargetResolution nextRes = resolveTargetBounded(nextUri.toString(), deadlineEpochMs, token);
                if (nextRes.failure() != null) {
                    return new RobotsFetchOutcome(null, nextRes.failure());
                }
                currentTarget = nextRes.target();
                continue;
            }

            if (status == 429 || (status == 403 && isZeroRateLimitRemaining(response.headers()))) {
                long cooldownSec = computeRateLimitCooldownSeconds(response.headers(), clock.instant());
                recordCooldown(originalHost, cooldownSec * 1000L, CooldownKind.RATE_LIMITED);
                if (!currentHost.equals(originalHost)) {
                    recordCooldown(currentHost, cooldownSec * 1000L, CooldownKind.RATE_LIMITED);
                }
                return new RobotsFetchOutcome(
                        null,
                        FetchOutcome.failure(
                                Status.RATE_LIMITED, status, currentTarget.uri(), "rate_limited:robots"));
            }

            if (isBotChallengeResponse(status, response.headers(), response.body())) {
                recordCooldown(originalHost, BOT_CHALLENGE_COOLDOWN_MS, CooldownKind.BOT_CHALLENGE);
                if (!currentHost.equals(originalHost)) {
                    recordCooldown(currentHost, BOT_CHALLENGE_COOLDOWN_MS, CooldownKind.BOT_CHALLENGE);
                }
                return new RobotsFetchOutcome(
                        null,
                        FetchOutcome.failure(
                                Status.BLOCKED_BOT_CHALLENGE, status, currentTarget.uri(), "bot_challenge_robots"));
            }

            if (status == 503) {
                String retryAfter = firstHeaderValue(response.headers(), "retry-after");
                if (!retryAfter.isEmpty()) {
                    long cooldownSec = parseRetryAfterSeconds(retryAfter, clock.instant());
                    recordCooldown(originalHost, cooldownSec * 1000L, CooldownKind.RATE_LIMITED);
                    if (!currentHost.equals(originalHost)) {
                        recordCooldown(currentHost, cooldownSec * 1000L, CooldownKind.RATE_LIMITED);
                    }
                    return new RobotsFetchOutcome(
                            null,
                            FetchOutcome.failure(
                                    Status.RATE_LIMITED, status, currentTarget.uri(), "rate_limited:robots"));
                }
            }

            if (status == 404 || status == 410) {
                cacheRobotsRules(originalHost, "");
                return new RobotsFetchOutcome(RobotsTxtPolicy.Rules.ALLOW_ALL, null);
            }

            if (status >= 200 && status < 300) {
                if (response.body().length > UrlSecurityPolicy.MAX_RESPONSE_BYTES) {
                    return new RobotsFetchOutcome(
                            null,
                            FetchOutcome.failure(
                                    Status.BODY_TOO_LARGE, status, currentTarget.uri(), "robots_body_too_large"));
                }
                String rawRules = new String(response.body(), StandardCharsets.UTF_8);
                cacheRobotsRules(originalHost, rawRules);
                return new RobotsFetchOutcome(RobotsTxtPolicy.parse(rawRules), null);
            }

            if (status >= 400 && status < 500) {
                // RFC 9309 §2.3.1.3: 4xx indicates robots.txt unavailable -> allow.
                return new RobotsFetchOutcome(RobotsTxtPolicy.Rules.ALLOW_ALL, null);
            }

            // RFC 9309 §2.3.1.4: 5xx indicates unreachable -> fail closed without caching.
            return new RobotsFetchOutcome(
                    null,
                    FetchOutcome.failure(Status.HTTP_ERROR, status, currentTarget.uri(), "robots_http_" + status));
        }
    }

    private record TargetResolution(ValidatedTarget target, FetchOutcome failure) {}

    private record DnsLookupResult(InetAddress[] addresses, Throwable error) {}

    private TargetResolution resolveTargetBounded(String rawUrl, long deadlineEpochMs, CancellationToken token) {
        PreValidationOutcome pre = UrlSecurityPolicy.validateSyntaxAndHost(rawUrl);
        if (!pre.allowed()) {
            return new TargetResolution(
                    null, FetchOutcome.failure(Status.BLOCKED_POLICY, 0, safeUriOrNull(rawUrl), pre.reason()));
        }
        if (token.isCancelled()) {
            return new TargetResolution(null, FetchOutcome.failure(Status.CANCELLED, 0, pre.uri(), "cancelled"));
        }
        long remainingMs = deadlineEpochMs - clock.millis();
        if (remainingMs <= 0L) {
            return new TargetResolution(null, FetchOutcome.failure(Status.TIMEOUT, 0, pre.uri(), "deadline_exceeded"));
        }

        long dnsTimeoutMs = Math.min(MAX_SINGLE_REQUEST_MS, remainingMs);
        CompletableFuture<DnsLookupResult> future = new CompletableFuture<>();
        Thread worker = Thread.ofVirtual().name("aria-dns-lookup").start(() -> {
            try {
                InetAddress[] resolved = dnsResolver.resolveAll(pre.normalizedHost());
                future.complete(new DnsLookupResult(resolved, null));
            } catch (Throwable ex) {
                future.complete(new DnsLookupResult(null, ex));
            }
        });
        token.onCancel(() -> {
            if (future.cancel(false)) {
                worker.interrupt();
            }
        });
        if (token.isCancelled()) {
            if (future.cancel(false)) {
                worker.interrupt();
            }
            return new TargetResolution(null, FetchOutcome.failure(Status.CANCELLED, 0, pre.uri(), "cancelled"));
        }

        DnsLookupResult lookup;
        try {
            lookup = future.get(dnsTimeoutMs, TimeUnit.MILLISECONDS);
        } catch (CancellationException ex) {
            worker.interrupt();
            return new TargetResolution(null, FetchOutcome.failure(Status.CANCELLED, 0, pre.uri(), "cancelled"));
        } catch (TimeoutException ex) {
            future.cancel(false);
            worker.interrupt();
            return new TargetResolution(null, FetchOutcome.failure(Status.TIMEOUT, 0, pre.uri(), "dns_timeout"));
        } catch (InterruptedException ex) {
            future.cancel(false);
            worker.interrupt();
            Thread.currentThread().interrupt();
            return new TargetResolution(null, FetchOutcome.failure(Status.CANCELLED, 0, pre.uri(), "interrupted"));
        } catch (ExecutionException ex) {
            return new TargetResolution(
                    null, FetchOutcome.failure(Status.OFFLINE_OR_IO, 0, pre.uri(), "dns_resolution_failed"));
        }

        if (token.isCancelled()) {
            return new TargetResolution(null, FetchOutcome.failure(Status.CANCELLED, 0, pre.uri(), "cancelled"));
        }
        if (lookup == null || lookup.error() != null) {
            return new TargetResolution(
                    null, FetchOutcome.failure(Status.OFFLINE_OR_IO, 0, pre.uri(), "dns_resolution_failed"));
        }

        ValidationOutcome validation =
                UrlSecurityPolicy.validateResolvedAddresses(pre.uri(), pre.normalizedHost(), lookup.addresses());
        if (!validation.allowed() || validation.target() == null) {
            Status failureStatus = isDnsResolutionFailure(validation.reason())
                    ? Status.OFFLINE_OR_IO
                    : Status.BLOCKED_POLICY;
            return new TargetResolution(
                    null, FetchOutcome.failure(failureStatus, 0, pre.uri(), validation.reason()));
        }
        return new TargetResolution(validation.target(), null);
    }

    private boolean isRequestBudgetExhausted() {
        return executedRequestCount.get() >= maxHttpRequests;
    }

    private boolean tryConsumeRequestBudget() {
        while (true) {
            int current = executedRequestCount.get();
            if (current >= maxHttpRequests) {
                return false;
            }
            if (executedRequestCount.compareAndSet(current, current + 1)) {
                return true;
            }
        }
    }

    private void cacheRobotsRules(String host, String rawRules) {
        if (cacheStore == null) {
            return;
        }
        try {
            cacheStore.putRobotsTxt(host, rawRules, ExternalCacheStore.DEFAULT_ROBOTS_TTL_SECONDS);
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to cache robots.txt for {} ({})", host, ex.getClass().getSimpleName());
        }
    }

    private FetchOutcome awaitHostInterval(
            String host,
            URI uri,
            long deadlineEpochMs,
            CancellationToken token) {
        if (minHostIntervalMs <= 0L) {
            return null;
        }
        evictPaceStatesIfNeeded(host);
        HostPaceState state = hostPaceStates.computeIfAbsent(host, k -> new HostPaceState());
        synchronized (state) {
            if (token.isCancelled()) {
                return FetchOutcome.failure(Status.CANCELLED, 0, uri, "cancelled");
            }
            long nowClockMs = clock.millis();
            long nowMonoNs = System.nanoTime();
            long waitMs = 0L;

            if (state.lastClockMs != Long.MIN_VALUE) {
                if (nowClockMs > state.lastClockMs) {
                    long elapsedClock = nowClockMs - state.lastClockMs;
                    waitMs = Math.max(0L, minHostIntervalMs - elapsedClock);
                } else {
                    // Handles both sub-millisecond requests and fixed/non-advancing test clocks.
                    long elapsedMonoMs = TimeUnit.NANOSECONDS.toMillis(Math.max(0L, nowMonoNs - state.lastMonoNs));
                    waitMs = Math.max(0L, minHostIntervalMs - elapsedMonoMs);
                }
            }

            if (waitMs > 0L) {
                long remainingMs = deadlineEpochMs - clock.millis();
                if (remainingMs <= 0L || waitMs >= remainingMs) {
                    return FetchOutcome.failure(Status.TIMEOUT, 0, uri, "rate_limit_wait_exceeds_deadline");
                }
                CountDownLatch cancelLatch = new CountDownLatch(1);
                token.onCancel(cancelLatch::countDown);
                if (token.isCancelled()) {
                    return FetchOutcome.failure(Status.CANCELLED, 0, uri, "cancelled");
                }
                try {
                    boolean woken = cancelLatch.await(waitMs, TimeUnit.MILLISECONDS);
                    if (woken || token.isCancelled()) {
                        return FetchOutcome.failure(Status.CANCELLED, 0, uri, "cancelled");
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return FetchOutcome.failure(Status.CANCELLED, 0, uri, "interrupted");
                }
            }

            state.lastClockMs = clock.millis();
            state.lastMonoNs = System.nanoTime();
            return null;
        }
    }

    private CooldownEntry activeCooldown(String normalizedHost) {
        CooldownEntry entry = hostCooldowns.get(normalizedHost);
        if (entry == null) {
            return null;
        }
        if (clock.millis() >= entry.untilEpochMs()) {
            hostCooldowns.remove(normalizedHost, entry);
            return null;
        }
        return entry;
    }

    private void recordCooldown(String normalizedHost, long durationMs, CooldownKind kind) {
        long nowMs = clock.millis();
        long until = nowMs + Math.max(1_000L, durationMs);
        evictCooldownsIfNeeded(normalizedHost, nowMs);
        hostCooldowns.compute(normalizedHost, (k, existing) -> {
            if (existing != null && existing.untilEpochMs() > until) {
                return existing;
            }
            return new CooldownEntry(until, kind);
        });
    }

    private void evictCooldownsIfNeeded(String incomingHost, long nowMs) {
        if (hostCooldowns.size() < MAX_HOST_STATE_ENTRIES || hostCooldowns.containsKey(incomingHost)) {
            return;
        }
        hostCooldowns.entrySet().removeIf(e -> nowMs >= e.getValue().untilEpochMs());
        while (hostCooldowns.size() >= MAX_HOST_STATE_ENTRIES) {
            String earliestKey = null;
            long earliestUntil = Long.MAX_VALUE;
            for (Map.Entry<String, CooldownEntry> entry : hostCooldowns.entrySet()) {
                if (entry.getValue().untilEpochMs() < earliestUntil) {
                    earliestUntil = entry.getValue().untilEpochMs();
                    earliestKey = entry.getKey();
                }
            }
            if (earliestKey == null) {
                break;
            }
            hostCooldowns.remove(earliestKey);
        }
    }

    private void evictPaceStatesIfNeeded(String incomingHost) {
        if (hostPaceStates.size() < MAX_HOST_STATE_ENTRIES || hostPaceStates.containsKey(incomingHost)) {
            return;
        }
        long nowMonoNs = System.nanoTime();
        long staleThresholdNs = TimeUnit.MILLISECONDS.toNanos(Math.max(minHostIntervalMs * 4L, 60_000L));
        hostPaceStates.entrySet().removeIf(e -> (nowMonoNs - e.getValue().lastMonoNs) > staleThresholdNs);
        while (hostPaceStates.size() >= MAX_HOST_STATE_ENTRIES) {
            String oldestKey = null;
            long oldestMonoNs = Long.MAX_VALUE;
            for (Map.Entry<String, HostPaceState> entry : hostPaceStates.entrySet()) {
                long mono = entry.getValue().lastMonoNs;
                if (mono < oldestMonoNs) {
                    oldestMonoNs = mono;
                    oldestKey = entry.getKey();
                }
            }
            if (oldestKey == null) {
                break;
            }
            hostPaceStates.remove(oldestKey);
        }
    }

    private static FetchOutcome cooldownOutcome(CooldownEntry cooldown, URI uri) {
        if (cooldown.kind() == CooldownKind.BOT_CHALLENGE) {
            return FetchOutcome.failure(Status.BLOCKED_BOT_CHALLENGE, 0, uri, "host_cooling_down:bot_challenge");
        }
        return FetchOutcome.failure(Status.RATE_LIMITED, 429, uri, "host_cooling_down:rate_limited");
    }

    private static Map<String, String> buildSafeHeaders(String acceptHeader) {
        Map<String, String> headers = new LinkedHashMap<>(2);
        headers.put("User-Agent", USER_AGENT);
        String sanitizedAccept = sanitizeAcceptHeader(acceptHeader);
        headers.put("Accept", sanitizedAccept.isEmpty() ? DEFAULT_ACCEPT : sanitizedAccept);
        return Map.copyOf(headers);
    }

    private static String sanitizeAcceptHeader(String rawAccept) {
        if (rawAccept == null || rawAccept.isBlank()) {
            return "";
        }
        String trimmed = rawAccept.trim();
        if (UrlSecurityPolicy.containsControlOrBidiChars(trimmed)) {
            return "";
        }
        return trimmed.length() > 256 ? trimmed.substring(0, 256) : trimmed;
    }

    private static boolean isRedirectStatus(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private static boolean isDnsResolutionFailure(String reason) {
        return "dns_resolution_failed".equals(reason) || "dns_resolution_empty".equals(reason);
    }

    static boolean isBotChallengeResponse(int status, Map<String, List<String>> headers, byte[] body) {
        String cfMitigated = firstHeaderValue(headers, "cf-mitigated").toLowerCase(Locale.ROOT);
        if (cfMitigated.contains("challenge")) {
            return true;
        }
        if (status != 403 && status != 503) {
            return false;
        }
        if (body == null || body.length == 0) {
            return false;
        }
        int sampleLen = Math.min(body.length, 32_768);
        String bodyLower = new String(body, 0, sampleLen, StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
        for (String marker : BOT_CHALLENGE_BODY_MARKERS) {
            if (bodyLower.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    static boolean isZeroRateLimitRemaining(Map<String, List<String>> headers) {
        String raw = firstHeaderValue(headers, "x-ratelimit-remaining");
        if (raw.isEmpty()) {
            return false;
        }
        try {
            return Long.parseLong(raw) <= 0L;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    static long computeRateLimitCooldownSeconds(Map<String, List<String>> headers, Instant now) {
        if (isZeroRateLimitRemaining(headers)) {
            String rawReset = firstHeaderValue(headers, "x-ratelimit-reset");
            if (!rawReset.isEmpty()) {
                try {
                    long resetEpochSec = Long.parseLong(rawReset);
                    long deltaSeconds = resetEpochSec - now.getEpochSecond();
                    return clampRetryAfter(deltaSeconds);
                } catch (NumberFormatException ignored) {
                    // Fall through to Retry-After or default cooldown.
                }
            }
        }
        return parseRetryAfterSeconds(firstHeaderValue(headers, "retry-after"), now);
    }

    static long parseRetryAfterSeconds(String rawRetryAfter, Instant now) {
        if (rawRetryAfter == null || rawRetryAfter.isBlank()) {
            return DEFAULT_RETRY_AFTER_SECONDS;
        }
        String trimmed = rawRetryAfter.trim();
        try {
            long seconds = Long.parseLong(trimmed);
            return clampRetryAfter(seconds);
        } catch (NumberFormatException ignored) {
            // Try RFC 1123 HTTP-date next.
        }
        try {
            ZonedDateTime target = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME);
            long deltaSeconds = Duration.between(now, target.toInstant()).getSeconds();
            return clampRetryAfter(deltaSeconds);
        } catch (DateTimeParseException ignored) {
            return DEFAULT_RETRY_AFTER_SECONDS;
        }
    }

    private static long clampRetryAfter(long seconds) {
        return Math.max(MIN_RETRY_AFTER_SECONDS, Math.min(MAX_RETRY_AFTER_SECONDS, seconds));
    }

    /**
     * Trims any incomplete trailing multi-byte UTF-8 or UTF-16 sequence left by a byte-cap cut-off
     * so decoding never introduces a spurious trailing {@code \uFFFD} replacement character.
     */
    static int trimIncompleteTrailingSequence(byte[] bytes, int length, Charset charset) {
        if (bytes == null || length <= 0 || charset == null) {
            return 0;
        }
        int len = Math.min(length, bytes.length);
        if (StandardCharsets.UTF_8.equals(charset)) {
            int i = len - 1;
            int contBytes = 0;
            while (i >= 0 && contBytes < 3 && (bytes[i] & 0xC0) == 0x80) {
                i--;
                contBytes++;
            }
            if (i < 0) {
                return len;
            }
            int lead = bytes[i] & 0xFF;
            if ((lead & 0x80) == 0) {
                return len;
            }
            int expectedLen;
            if ((lead & 0xE0) == 0xC0) {
                expectedLen = 2;
            } else if ((lead & 0xF0) == 0xE0) {
                expectedLen = 3;
            } else if ((lead & 0xF8) == 0xF0) {
                expectedLen = 4;
            } else {
                return len;
            }
            int actualLen = len - i;
            return actualLen < expectedLen ? i : len;
        }

        boolean isUtf16Be = StandardCharsets.UTF_16BE.equals(charset);
        boolean isUtf16Le = StandardCharsets.UTF_16LE.equals(charset);
        boolean isUtf16Bom = StandardCharsets.UTF_16.equals(charset);
        if (isUtf16Be || isUtf16Le || isUtf16Bom) {
            if ((len & 1) != 0) {
                len--;
            }
            if (len < 2) {
                return len;
            }
            boolean littleEndian = isUtf16Le;
            if (isUtf16Bom && len >= 2) {
                int b0 = bytes[0] & 0xFF;
                int b1 = bytes[1] & 0xFF;
                if (b0 == 0xFF && b1 == 0xFE) {
                    littleEndian = true;
                }
            }
            char lastUnit = littleEndian
                    ? (char) (((bytes[len - 1] & 0xFF) << 8) | (bytes[len - 2] & 0xFF))
                    : (char) (((bytes[len - 2] & 0xFF) << 8) | (bytes[len - 1] & 0xFF));
            if (Character.isHighSurrogate(lastUnit)) {
                len -= 2;
            }
            return len;
        }
        return len;
    }

    static boolean isAllowedContentType(String mediaType) {
        if (mediaType == null || mediaType.isEmpty()) {
            return false;
        }
        if (ALLOWED_EXACT_MEDIA_TYPES.contains(mediaType)) {
            return true;
        }
        return mediaType.startsWith("application/")
                && mediaType.endsWith("+json")
                && mediaType.length() > "application/+json".length();
    }

    private static String extractMediaType(String rawContentType) {
        if (rawContentType == null || rawContentType.isBlank()) {
            return "";
        }
        int semi = rawContentType.indexOf(';');
        String media = (semi >= 0 ? rawContentType.substring(0, semi) : rawContentType).trim();
        return media.toLowerCase(Locale.ROOT);
    }

    private static Charset extractCharset(String rawContentType) {
        if (rawContentType == null || rawContentType.isBlank()) {
            return StandardCharsets.UTF_8;
        }
        String[] parts = rawContentType.split(";");
        for (int i = 1; i < parts.length; i++) {
            String param = parts[i].trim();
            int eq = param.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = param.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            if (!"charset".equals(key)) {
                continue;
            }
            String val = param.substring(eq + 1).trim();
            if (val.length() >= 2 && val.startsWith("\"") && val.endsWith("\"")) {
                val = val.substring(1, val.length() - 1).trim();
            }
            if (val.isEmpty()) {
                return StandardCharsets.UTF_8;
            }
            try {
                return Charset.forName(val);
            } catch (IllegalCharsetNameException | UnsupportedCharsetException ignored) {
                return StandardCharsets.UTF_8;
            }
        }
        return StandardCharsets.UTF_8;
    }

    private static FetchOutcome mapTransportFailure(TransportFailureException ex, URI uri) {
        FailureKind kind = ex.kind();
        return switch (kind) {
            case BODY_TOO_LARGE -> FetchOutcome.failure(Status.BODY_TOO_LARGE, 0, uri, ex.getMessage());
            case TIMEOUT -> FetchOutcome.failure(Status.TIMEOUT, 0, uri, ex.getMessage());
            case CANCELLED -> FetchOutcome.failure(Status.CANCELLED, 0, uri, "cancelled");
            case IO_ERROR -> FetchOutcome.failure(Status.OFFLINE_OR_IO, 0, uri, ex.getMessage());
        };
    }

    private static String firstHeaderValue(Map<String, List<String>> headers, String targetName) {
        if (headers == null || headers.isEmpty() || targetName == null) {
            return "";
        }
        String lowerTarget = targetName.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().toLowerCase(Locale.ROOT).equals(lowerTarget)) {
                List<String> values = entry.getValue();
                if (values != null && !values.isEmpty() && values.get(0) != null) {
                    return values.get(0).trim();
                }
            }
        }
        return "";
    }

    private static String buildPathAndQuery(URI uri) {
        String rawPath = uri.getRawPath();
        String path = (rawPath == null || rawPath.isEmpty()) ? "/" : rawPath;
        String rawQuery = uri.getRawQuery();
        return rawQuery != null && !rawQuery.isEmpty() ? path + "?" + rawQuery : path;
    }

    private static String normalizeHost(String host) {
        if (host == null || host.isBlank()) {
            return "";
        }
        String trimmed = host.trim().toLowerCase(Locale.ROOT);
        int end = trimmed.length();
        while (end > 0 && trimmed.charAt(end - 1) == '.') {
            end--;
        }
        return trimmed.substring(0, end);
    }

    private static URI safeUriOrNull(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return null;
        }
        try {
            return URI.create(rawUrl.trim());
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
