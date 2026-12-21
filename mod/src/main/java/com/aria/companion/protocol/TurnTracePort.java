package com.aria.companion.protocol;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Opt-in, session-scoped, secret-redacted diagnostic turn-trace control and manual export port.
 *
 * <p>Security invariants: recording is OFF by default (unless explicitly enabled via
 * {@code /aria trace on} or {@code -Daria.trace=true}), bounded in memory, never stores API keys
 * or authorization headers, clears on session change, and writes to disk ONLY on explicit
 * {@link #export(Path, SessionContext)}.
 */
public interface TurnTracePort {

    record TraceStatus(boolean enabled, int recordedTurns, int maxTurns, boolean propertyEnabled) {
        public TraceStatus {
            recordedTurns = Math.max(0, recordedTurns);
            maxTurns = Math.max(0, maxTurns);
        }
    }

    record ExportResult(Path filePath, int turnCount, long bytesWritten) {
        public ExportResult {
            turnCount = Math.max(0, turnCount);
            bytesWritten = Math.max(0L, bytesWritten);
        }
    }

    TurnTracePort NONE = new TurnTracePort() {
        @Override
        public boolean isEnabled() {
            return false;
        }

        @Override
        public void setEnabled(boolean enabled) {}

        @Override
        public TraceStatus status(SessionContext session) {
            return new TraceStatus(false, 0, 0, false);
        }

        @Override
        public void clear(SessionContext session) {}

        @Override
        public ExportResult export(Path exportDir, SessionContext session) throws IOException {
            throw new IOException("turn_trace_unavailable");
        }
    };

    boolean isEnabled();

    void setEnabled(boolean enabled);

    TraceStatus status(SessionContext session);

    void clear(SessionContext session);

    ExportResult export(Path exportDir, SessionContext session) throws IOException;
}
