package com.aria.companion.runtime;

import com.aria.companion.protocol.AmbientReactionResult;
import com.aria.companion.protocol.SessionContext;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Thread-safe, per-session rate limiter governing ambient companion LLM reactions.
 *
 * <p>Enforces both a minimum per-call cooldown ({@code now - lastCallMs < minCooldownMs})
 * and a rolling 1-hour call budget ({@code callsInLastHour >= maxCallsPerHour}), with
 * {@code maxCallsPerHour} clamped to {@code [1, HARD_MAX_CALLS_PER_HOUR]}.
 *
 * <p>Supports pessimistic reservation via {@link #tryAcquire(SessionContext)} and clean
 * rollback via {@link Permit#release()} whenever a downstream provider skips without
 * performing a network request ({@code skipped_unconfigured}, {@code skipped_offline},
 * {@code skipped_muted}).
 */
public final class AmbientReactionRateLimiter {
    public static final long DEFAULT_MIN_COOLDOWN_MS = 100_000L;
    public static final int DEFAULT_MAX_CALLS_PER_HOUR = 18;
    public static final int HARD_MAX_CALLS_PER_HOUR = 24;
    public static final long ONE_HOUR_MS = 3_600_000L;

    private final long minCooldownMs;
    private final int maxCallsPerHour;
    private final LongSupplier clockMs;
    private final Object lock = new Object();
    private final Map<SessionContext, SessionWindow> windows = new HashMap<>();
    private final AtomicLong permitSeq = new AtomicLong(0L);

    public AmbientReactionRateLimiter() {
        this(DEFAULT_MIN_COOLDOWN_MS, DEFAULT_MAX_CALLS_PER_HOUR, System::currentTimeMillis);
    }

    public AmbientReactionRateLimiter(long minCooldownMs, int maxCallsPerHour) {
        this(minCooldownMs, maxCallsPerHour, System::currentTimeMillis);
    }

    public AmbientReactionRateLimiter(long minCooldownMs, int maxCallsPerHour, LongSupplier clockMs) {
        this.minCooldownMs = Math.max(0L, minCooldownMs);
        this.maxCallsPerHour = Math.max(1, Math.min(HARD_MAX_CALLS_PER_HOUR, maxCallsPerHour));
        this.clockMs = clockMs == null ? System::currentTimeMillis : clockMs;
    }

    public long minCooldownMs() {
        return minCooldownMs;
    }

    public int maxCallsPerHour() {
        return maxCallsPerHour;
    }

    /**
     * Checks cooldown and rolling 1-hour limits for {@code session}. If allowed, reserves a
     * call slot immediately and returns an allowed {@link Permit} whose {@link Permit#release()}
     * can roll back the reservation if no downstream inference call was actually made.
     */
    public Permit tryAcquire(SessionContext session) {
        if (session == null) {
            return Permit.denied(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED);
        }
        long nowMs = clockMs.getAsLong();
        synchronized (lock) {
            SessionWindow window = windows.computeIfAbsent(session, ignored -> new SessionWindow());
            pruneExpired(window, nowMs);

            if (!window.calls.isEmpty()) {
                long lastCallMs = window.calls.peekLast().timestampMs;
                if (minCooldownMs > 0L && (nowMs - lastCallMs) < minCooldownMs) {
                    return Permit.denied(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED);
                }
            }

            if (countCallsInLastHour(window, nowMs) >= maxCallsPerHour) {
                return Permit.denied(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED);
            }

            CallRecord record = new CallRecord(permitSeq.incrementAndGet(), nowMs);
            window.calls.addLast(record);
            return Permit.granted(this, session, window, record);
        }
    }

    /**
     * Returns the number of recorded ambient calls in the rolling 1-hour window for {@code session}.
     */
    public int callsInLastHour(SessionContext session) {
        if (session == null) {
            return 0;
        }
        long nowMs = clockMs.getAsLong();
        synchronized (lock) {
            SessionWindow window = windows.get(session);
            if (window == null) {
                return 0;
            }
            pruneExpired(window, nowMs);
            return countCallsInLastHour(window, nowMs);
        }
    }

    /**
     * Evicts rate-limit state for all sessions other than {@code keepSessionOrNull},
     * or clears all sessions when {@code null}.
     */
    public void clearExcept(SessionContext keepSessionOrNull) {
        synchronized (lock) {
            if (keepSessionOrNull == null) {
                windows.clear();
                return;
            }
            windows.keySet().removeIf(key -> !Objects.equals(key, keepSessionOrNull));
        }
    }

    /**
     * Clears rate-limit state for every session.
     */
    public void clearAll() {
        synchronized (lock) {
            windows.clear();
        }
    }

    private void releasePermit(SessionContext session, SessionWindow expectedWindow, CallRecord record) {
        synchronized (lock) {
            SessionWindow current = windows.get(session);
            if (current != expectedWindow || current == null) {
                return;
            }
            Iterator<CallRecord> it = current.calls.descendingIterator();
            while (it.hasNext()) {
                if (it.next().permitId == record.permitId) {
                    it.remove();
                    break;
                }
            }
            if (current.calls.isEmpty()) {
                windows.remove(session, current);
            }
        }
    }

    private void pruneExpired(SessionWindow window, long nowMs) {
        long retentionMs = Math.max(ONE_HOUR_MS, minCooldownMs);
        while (!window.calls.isEmpty()) {
            long ageMs = nowMs - window.calls.peekFirst().timestampMs;
            if (ageMs >= retentionMs) {
                window.calls.removeFirst();
            } else {
                break;
            }
        }
    }

    private int countCallsInLastHour(SessionWindow window, long nowMs) {
        if (minCooldownMs <= ONE_HOUR_MS) {
            return window.calls.size();
        }
        int count = 0;
        for (CallRecord record : window.calls) {
            if ((nowMs - record.timestampMs) < ONE_HOUR_MS) {
                count++;
            }
        }
        return count;
    }

    private static final class SessionWindow {
        final ArrayDeque<CallRecord> calls = new ArrayDeque<>();
    }

    private record CallRecord(long permitId, long timestampMs) {}

    /**
     * Outcome of a rate-limiter check, carrying rollback support via {@link #release()}.
     */
    public static final class Permit {
        private final boolean allowed;
        private final String skipStatus;
        private final AmbientReactionRateLimiter owner;
        private final SessionContext session;
        private final SessionWindow window;
        private final CallRecord record;
        private final AtomicBoolean settled = new AtomicBoolean(false);

        private Permit(
                boolean allowed,
                String skipStatus,
                AmbientReactionRateLimiter owner,
                SessionContext session,
                SessionWindow window,
                CallRecord record) {
            this.allowed = allowed;
            this.skipStatus = skipStatus == null ? "" : skipStatus;
            this.owner = owner;
            this.session = session;
            this.window = window;
            this.record = record;
        }

        private static Permit granted(
                AmbientReactionRateLimiter owner,
                SessionContext session,
                SessionWindow window,
                CallRecord record) {
            return new Permit(true, "", owner, session, window, record);
        }

        private static Permit denied(String skipStatus) {
            return new Permit(false, skipStatus, null, null, null, null);
        }

        public boolean allowed() {
            return allowed;
        }

        public String skipStatus() {
            return skipStatus;
        }

        /**
         * Finalizes this reservation so any subsequent {@link #release()} becomes a no-op.
         * Calling {@code commit()} is optional; granted permits stay reserved unless released.
         */
        public void commit() {
            if (allowed) {
                settled.set(true);
            }
        }

        /**
         * Rolls back a granted reservation (idempotent). No-op if denied or already settled.
         */
        public void release() {
            if (!allowed || owner == null || record == null) {
                return;
            }
            if (settled.compareAndSet(false, true)) {
                owner.releasePermit(session, window, record);
            }
        }
    }
}
