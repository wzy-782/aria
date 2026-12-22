package com.aria.companion.protocol;

import java.util.concurrent.CompletableFuture;

/**
 * Model-boundary SPI implemented by BE (e.g., {@code OfflineTestModelProvider} in J1,
 * cloud HTTP providers in J2+). Only this boundary is mocked in J1 offline tests.
 */
public interface NativeModelProvider {
    String providerId();

    String modeTag();

    boolean isTestProvider();

    CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
            NativeTurnRequest request, CancellationToken cancellationToken);

    /** Optional per-call diagnostics; implementations must redact before invoking the sink. */
    default CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateTracedReply(
            NativeTurnRequest request, CancellationToken token, java.util.function.Consumer<String> sink) {
        return generateReply(request, token);
    }

    /**
     * Generates a lightweight, rate-limited ambient companion reaction for a generic real-world event.
     * Defaults to {@link AmbientReactionResult#STATUS_SKIPPED_OFFLINE} (or unconfigured) with zero network I/O.
     */
    default CompletableFuture<AmbientReactionResult> generateAmbientReaction(
            AmbientReactionRequest request, CancellationToken cancellationToken) {
        String skipStatus = isTestProvider()
                ? AmbientReactionResult.STATUS_SKIPPED_OFFLINE
                : AmbientReactionResult.STATUS_SKIPPED_UNCONFIGURED;
        return CompletableFuture.completedFuture(AmbientReactionResult.skipped(skipStatus));
    }
}
