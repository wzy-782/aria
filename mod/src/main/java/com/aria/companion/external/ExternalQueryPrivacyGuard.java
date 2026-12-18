package com.aria.companion.external;

import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalRequest;
import java.util.Optional;

/**
 * Last-line-of-defense outbound privacy validator executed before any external network request.
 */
@FunctionalInterface
public interface ExternalQueryPrivacyGuard {

    /**
     * Returns a short violation reason (e.g., {@code "uuid"}, {@code "coordinates"},
     * {@code "file_path"}, {@code "ip_address"}, {@code "secret_token"}, {@code "player_name"})
     * if the request must be refused with zero network requests; {@link Optional#empty()} if safe.
     */
    Optional<String> findViolation(RetrievalRequest request);
}
