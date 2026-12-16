package com.aria.companion.protocol;

/**
 * Pure-Java asynchronous turn runtime port implemented by BE and invoked by MC/Bridge
 * strictly on explicit player messages (never on ordinary background game events).
 */
public interface NativeTurnRuntimePort {
    NativeRuntimeMode mode();

    /**
     * End-to-end per-turn timeout budget in milliseconds covering both game-thread capture and model inference.
     */
    default long defaultTimeoutMs() {
        return 28_000L;
    }

    NativeTurnHandle submitTurn(NativeTurnRequest request);

    boolean cancel(String requestId, String reason);

    void onSessionChanged(SessionContext newSessionOrNull);

    void shutdown();
}
