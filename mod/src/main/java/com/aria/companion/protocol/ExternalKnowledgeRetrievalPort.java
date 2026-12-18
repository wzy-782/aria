package com.aria.companion.protocol;

import java.util.List;

/**
 * Minimal replaceable Java SPI for Team F external gameplay knowledge retrieval.
 *
 * <p>Team A does NOT implement web scraping, HTTP search clients, Wiki integrations, or
 * search-provider credential management. Until Team F's production retrieval service is
 * connected, {@link #UNAVAILABLE} provides an honest fail-closed fallback without fabricating
 * documents or triggering network traffic.
 */
public interface ExternalKnowledgeRetrievalPort {

    /**
     * Operation classes aligned with Team A planning tools and Team F retrieval policies.
     */
    enum OperationKind {
        LOOKUP_MOD_DOCUMENTATION("lookup_mod_documentation"),
        SEARCH_GAMEPLAY_KNOWLEDGE("search_gameplay_knowledge"),
        RETRIEVE_PUBLIC_GUIDE("retrieve_public_guide");

        private final String wireValue;

        OperationKind(String wireValue) {
            this.wireValue = wireValue;
        }

        public String wireValue() {
            return wireValue;
        }
    }

    /**
     * Privacy-scrubbed retrieval request. Must NEVER carry full inventories, world snapshots,
     * player UUIDs, save paths, coordinates, or credentials.
     */
    record RetrievalRequest(
            OperationKind operationKind,
            String sanitizedQuery,
            ExternalKnowledgeLookupDescriptor lookupDescriptorOrNull,
            String installedModVersionHint,
            String minecraftVersionHint,
            int maxDocuments) {

        public static final int MAX_QUERY_CHARS = 160;
        public static final int MAX_DOCUMENTS_CAP = 3;

        public RetrievalRequest {
            operationKind = operationKind == null ? OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE : operationKind;
            sanitizedQuery = sanitizedQuery == null ? "" : sanitizedQuery.trim();
            if (sanitizedQuery.length() > MAX_QUERY_CHARS) {
                sanitizedQuery = sanitizedQuery.substring(0, MAX_QUERY_CHARS);
            }
            installedModVersionHint = installedModVersionHint == null ? "" : installedModVersionHint.trim();
            minecraftVersionHint = minecraftVersionHint == null ? "" : minecraftVersionHint.trim();
            maxDocuments = Math.max(1, Math.min(MAX_DOCUMENTS_CAP, maxDocuments));
        }
    }

    enum RetrievalStatus {
        OK,
        NO_RESULTS,
        UNAVAILABLE,
        DISABLED_BY_POLICY,
        CANCELLED,
        ERROR
    }

    record RetrievalResponse(
            RetrievalStatus status,
            List<ExternalDocumentEvidence> documents,
            String detailMessage,
            boolean fromCache) {

        public RetrievalResponse {
            status = status == null ? RetrievalStatus.UNAVAILABLE : status;
            documents = documents == null ? List.of() : List.copyOf(documents);
            detailMessage = detailMessage == null ? "" : detailMessage.trim();
        }

        public static RetrievalResponse unavailable(String reason) {
            return new RetrievalResponse(RetrievalStatus.UNAVAILABLE, List.of(), reason, false);
        }

        public static RetrievalResponse ok(List<ExternalDocumentEvidence> docs, boolean fromCache) {
            return new RetrievalResponse(
                    (docs == null || docs.isEmpty()) ? RetrievalStatus.NO_RESULTS : RetrievalStatus.OK,
                    docs,
                    "",
                    fromCache);
        }
    }

    /**
     * Production default when Team F's external retrieval implementation is not yet wired.
     * Always fails closed without network access or fabricated results.
     */
    ExternalKnowledgeRetrievalPort UNAVAILABLE = new ExternalKnowledgeRetrievalPort() {
        @Override
        public boolean isAvailable() {
            return false;
        }

        @Override
        public String backendId() {
            return "unconnected_team_f_stub";
        }

        @Override
        public RetrievalResponse retrieve(RetrievalRequest request, CancellationToken cancellationToken) {
            if (cancellationToken != null && cancellationToken.isCancelled()) {
                return new RetrievalResponse(RetrievalStatus.CANCELLED, List.of(), "cancelled", false);
            }
            return RetrievalResponse.unavailable("external_knowledge_service_not_connected");
        }
    };

    boolean isAvailable();

    String backendId();

    RetrievalResponse retrieve(RetrievalRequest request, CancellationToken cancellationToken);
}
