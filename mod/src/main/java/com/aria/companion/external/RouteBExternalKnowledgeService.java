package com.aria.companion.external;

import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Production Route B implementation of {@link ExternalKnowledgeRetrievalPort}.
 *
 * <p>Orchestrates policy checking ({@link ExternalKnowledgeSettings}), last-line outbound privacy
 * enforcement ({@link ExternalQueryPrivacyGuard}), per-request deadline budgeting, and bounded
 * source discovery ({@link ExternalDocumentRetriever}) with zero startup I/O.
 */
public final class RouteBExternalKnowledgeService implements ExternalKnowledgeRetrievalPort {

    public static final String BACKEND_ID = "route_b_official_docs";
    public static final long DEFAULT_RETRIEVE_TIMEOUT_MS = 6_000L;

    private static final Logger LOGGER = LoggerFactory.getLogger("aria.external.service");

    private record Pipeline(
            ExternalQueryPrivacyGuard privacyGuard,
            ExternalDocumentRetriever retriever) {}

    private final Supplier<ExternalKnowledgeSettings> settingsSupplier;
    private final Supplier<Pipeline> pipelineSupplier;
    private final Clock clock;
    private final long retrieveTimeoutMs;

    private final Object initLock = new Object();
    private volatile Pipeline initializedPipeline;

    /**
     * Testable constructor accepting explicit settings, privacy guard, retriever, clock, and timeout.
     */
    public RouteBExternalKnowledgeService(
            ExternalKnowledgeSettings settings,
            ExternalQueryPrivacyGuard privacyGuard,
            ExternalDocumentRetriever retriever,
            Clock clock,
            long retrieveTimeoutMs) {
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(privacyGuard, "privacyGuard");
        Objects.requireNonNull(retriever, "retriever");
        this.settingsSupplier = () -> settings;
        Pipeline eager = new Pipeline(privacyGuard, retriever);
        this.pipelineSupplier = () -> eager;
        this.initializedPipeline = eager;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.retrieveTimeoutMs = retrieveTimeoutMs > 0L ? retrieveTimeoutMs : DEFAULT_RETRIEVE_TIMEOUT_MS;
    }

    private RouteBExternalKnowledgeService(
            Supplier<ExternalKnowledgeSettings> settingsSupplier,
            Supplier<Pipeline> pipelineSupplier,
            Clock clock,
            long retrieveTimeoutMs) {
        this.settingsSupplier = Objects.requireNonNull(settingsSupplier, "settingsSupplier");
        this.pipelineSupplier = Objects.requireNonNull(pipelineSupplier, "pipelineSupplier");
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.retrieveTimeoutMs = retrieveTimeoutMs > 0L ? retrieveTimeoutMs : DEFAULT_RETRIEVE_TIMEOUT_MS;
    }

    /**
     * Creates the production Route B service wired into {@code McRegistrationHooks}.
     *
     * <p>Performs ZERO I/O during construction: disk cache, safe HTTP client, privacy guard, and
     * source discovery orchestrator are lazily created on the first enabled {@link #retrieve} call.
     */
    public static RouteBExternalKnowledgeService createProductionDefault() {
        Clock utcClock = Clock.systemUTC();
        Supplier<Pipeline> lazyPipeline = () -> {
            ExternalKnowledgeDiskCache cache = ExternalKnowledgeDiskCache.createProduction();
            SafeExternalHttpClient client = SafeExternalHttpClient.createProduction(cache);
            OutboundPrivacyGuard privacyGuard = new OutboundPrivacyGuard(OnlinePlayerNameRegistry::snapshot);
            SourceDiscoveryOrchestrator orchestrator =
                    new SourceDiscoveryOrchestrator(client, cache, utcClock);
            return new Pipeline(privacyGuard, orchestrator);
        };
        return new RouteBExternalKnowledgeService(
                ExternalKnowledgeSettings::shared,
                lazyPipeline,
                utcClock,
                DEFAULT_RETRIEVE_TIMEOUT_MS);
    }

    /**
     * Convenience factory for end-to-end integration and security tests backed by a custom
     * {@link ExternalHttpTransport} (e.g., an isolated loopback HTTP server or mock transport).
     */
    public static RouteBExternalKnowledgeService createWithTransport(
            ExternalKnowledgeSettings settings,
            ExternalHttpTransport transport,
            DnsResolver dnsResolver,
            ExternalCacheStore cacheStore,
            Clock clock,
            long retrieveTimeoutMs,
            long minHostIntervalMs) {
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(transport, "transport");
        DnsResolver effectiveDns = dnsResolver != null ? dnsResolver : DnsResolver.SYSTEM;
        Clock effectiveClock = clock != null ? clock : Clock.systemUTC();
        long effectiveTimeoutMs = retrieveTimeoutMs > 0L ? retrieveTimeoutMs : DEFAULT_RETRIEVE_TIMEOUT_MS;
        long effectiveIntervalMs = Math.max(0L, minHostIntervalMs);
        SafeExternalHttpClient client = new SafeExternalHttpClient(
                transport,
                effectiveDns,
                cacheStore,
                effectiveClock,
                effectiveIntervalMs);
        OutboundPrivacyGuard privacyGuard = new OutboundPrivacyGuard(OnlinePlayerNameRegistry::snapshot);
        SourceDiscoveryOrchestrator orchestrator =
                new SourceDiscoveryOrchestrator(client, cacheStore, effectiveClock);
        return new RouteBExternalKnowledgeService(
                settings,
                privacyGuard,
                orchestrator,
                effectiveClock,
                effectiveTimeoutMs);
    }

    @Override
    public boolean isAvailable() {
        return settingsSupplier.get().isEffectivelyEnabled();
    }

    @Override
    public String backendId() {
        return BACKEND_ID;
    }

    @Override
    public RetrievalResponse retrieve(RetrievalRequest request, CancellationToken cancellationToken) {
        CancellationToken token = cancellationToken == null ? CancellationToken.NONE : cancellationToken;

        // 1. Prompt cancellation check before any policy/I/O work.
        if (token.isCancelled()) {
            return new RetrievalResponse(RetrievalStatus.CANCELLED, List.of(), "cancelled", false);
        }

        // 2. Policy / toggle gate (0 network requests and 0 lazy pipeline construction when disabled).
        if (!settingsSupplier.get().isEffectivelyEnabled()) {
            return new RetrievalResponse(RetrievalStatus.DISABLED_BY_POLICY, List.of(), "disabled_by_policy", false);
        }

        // 3. Reject null request cleanly.
        if (request == null) {
            return new RetrievalResponse(RetrievalStatus.ERROR, List.of(), "null_request", false);
        }

        // 4. Last-line outbound privacy guard before any network call.
        Pipeline pipeline = getOrInitPipeline();
        Optional<String> violation = pipeline.privacyGuard().findViolation(request);
        if (violation != null && violation.isPresent()) {
            String reason = violation.get() == null ? "unknown" : violation.get().trim();
            if (reason.isEmpty()) {
                reason = "unknown";
            }
            LOGGER.warn("Blocked outbound external knowledge request via privacy guard (reason={}).", reason);
            return new RetrievalResponse(
                    RetrievalStatus.DISABLED_BY_POLICY,
                    List.of(),
                    "privacy_refused:" + reason,
                    false);
        }

        // 5. Compute bounded deadline and delegate to the source discovery orchestrator.
        long nowMs = clock.millis();
        long deadlineEpochMs = (Long.MAX_VALUE - retrieveTimeoutMs < nowMs)
                ? Long.MAX_VALUE
                : nowMs + retrieveTimeoutMs;

        RetrievalResponse rawResponse;
        try {
            rawResponse = pipeline.retriever().retrieve(request, deadlineEpochMs, token);
        } catch (RuntimeException ex) {
            if (token.isCancelled()) {
                return new RetrievalResponse(RetrievalStatus.CANCELLED, List.of(), "cancelled", false);
            }
            LOGGER.warn("External knowledge retrieval failed with unexpected {}.", ex.getClass().getSimpleName());
            return new RetrievalResponse(
                    RetrievalStatus.ERROR,
                    List.of(),
                    "retriever_exception:" + ex.getClass().getSimpleName(),
                    false);
        }

        if (token.isCancelled()
                || (rawResponse != null && rawResponse.status() == RetrievalStatus.CANCELLED)) {
            return new RetrievalResponse(RetrievalStatus.CANCELLED, List.of(), "cancelled", false);
        }
        if (rawResponse == null) {
            return new RetrievalResponse(RetrievalStatus.UNAVAILABLE, List.of(), "empty_retriever_response", false);
        }

        // 6. Post-check: enforce document cap, drop empty excerpts, and never return OK with an empty list.
        return normalizeResponse(request, rawResponse);
    }

    private Pipeline getOrInitPipeline() {
        Pipeline current = initializedPipeline;
        if (current != null) {
            return current;
        }
        synchronized (initLock) {
            current = initializedPipeline;
            if (current == null) {
                current = Objects.requireNonNull(pipelineSupplier.get(), "pipeline");
                initializedPipeline = current;
            }
            return current;
        }
    }

    private static RetrievalResponse normalizeResponse(
            RetrievalRequest request, RetrievalResponse rawResponse) {
        if (rawResponse.status() != RetrievalStatus.OK) {
            return new RetrievalResponse(
                    rawResponse.status(),
                    List.of(),
                    rawResponse.detailMessage(),
                    rawResponse.fromCache());
        }

        int cap = Math.max(1, Math.min(request.maxDocuments(), RetrievalRequest.MAX_DOCUMENTS_CAP));
        List<ExternalDocumentEvidence> filtered = new ArrayList<>(Math.min(cap, rawResponse.documents().size()));
        for (ExternalDocumentEvidence doc : rawResponse.documents()) {
            if (doc == null) {
                continue;
            }
            if (doc.excerpt() == null || doc.excerpt().isBlank()) {
                continue;
            }
            filtered.add(doc);
            if (filtered.size() >= cap) {
                break;
            }
        }

        if (filtered.isEmpty()) {
            String detail = rawResponse.detailMessage().isEmpty()
                    ? "no_non_empty_documents"
                    : rawResponse.detailMessage();
            return new RetrievalResponse(RetrievalStatus.NO_RESULTS, List.of(), detail, rawResponse.fromCache());
        }

        return new RetrievalResponse(
                RetrievalStatus.OK,
                filtered,
                rawResponse.detailMessage(),
                rawResponse.fromCache());
    }
}
