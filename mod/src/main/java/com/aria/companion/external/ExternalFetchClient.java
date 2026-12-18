package com.aria.companion.external;

import com.aria.companion.protocol.CancellationToken;

/**
 * High-level safe external HTTP client enforcing URL policy, DNS pinning, redirect limits,
 * robots.txt, per-host rate limiting, 429 cooldowns, bot-challenge blocking, content-type
 * validation, body size limits, deadline budgeting, and cancellation.
 */
public interface ExternalFetchClient {

    FetchOutcome get(
            String url,
            String acceptHeader,
            long deadlineEpochMs,
            CancellationToken cancellationToken);

    boolean isHostCoolingDown(String host);

    /**
     * Returns a lightweight per-retrieval view sharing underlying cooldowns, pacing, cache, DNS,
     * and transport while enforcing an upper bound of {@code maxHttpRequests} wire HTTP requests
     * (including {@code robots.txt} and redirects) for a single {@code retrieve} call.
     */
    default ExternalFetchClient withRequestBudget(int maxHttpRequests) {
        return this;
    }

    /**
     * Number of wire HTTP requests executed through this client view (0 when fully served from
     * cache or policy-blocked before transport).
     */
    default int requestCount() {
        return 0;
    }
}
