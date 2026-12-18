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
}
