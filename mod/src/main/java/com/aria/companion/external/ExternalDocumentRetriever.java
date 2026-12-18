package com.aria.companion.external;

import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalRequest;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort.RetrievalResponse;

/**
 * Internal orchestrator SPI connecting {@link RouteBExternalKnowledgeService} to generic source
 * discovery, site-type adapters, text extraction, and passage selection.
 */
@FunctionalInterface
public interface ExternalDocumentRetriever {

    RetrievalResponse retrieve(
            RetrievalRequest request,
            long deadlineEpochMs,
            CancellationToken cancellationToken);
}
