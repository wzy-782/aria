package com.aria.companion.protocol;

import java.util.concurrent.CompletableFuture;

/**
 * Handle to an in-flight cancellable native Java turn request.
 */
public interface NativeTurnHandle {
    String requestId();

    SessionContext session();

    CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future();

    boolean cancel(String reason);

    boolean isCancelled();
}
