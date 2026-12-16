package com.aria.companion.protocol;

/**
 * Cooperative cancellation token propagated from {@link NativeTurnRuntimePort} to {@link NativeModelProvider}.
 */
public interface CancellationToken {
    boolean isCancelled();

    String cancellationReason();

    void onCancel(Runnable listener);

    CancellationToken NONE = new CancellationToken() {
        @Override
        public boolean isCancelled() {
            return false;
        }

        @Override
        public String cancellationReason() {
            return "";
        }

        @Override
        public void onCancel(Runnable listener) {
            // Never cancelled.
        }
    };
}
