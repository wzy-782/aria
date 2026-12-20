package com.aria.companion.runtime;

import com.aria.companion.protocol.AmbientReactionResult;
import com.aria.companion.protocol.SessionContext;
import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Thread-safe, shared instance-level rate limiter governing ambient companion LLM reactions
 * across all sessions, rejoins, and companions served by a runtime instance.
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
    private static final long HIGH_AFTER_LOW_COOLDOWN_MS = 25_000L;
    private static final Set<String> HIGH_PRIORITY_CATEGORIES =
            Set.of("structure_or_landmark", "combat_aftermath");
    private static final Set<String> LOW_PRIORITY_CATEGORIES =
            Set.of("biome_or_dimension", "weather_or_nightfall");

    private final long minCooldownMs;
    private final int maxCallsPerHour;
    private final LongSupplier clockMs;
    private final Object lock = new Object();
    private final ArrayDeque<CallRecord> calls = new ArrayDeque<>();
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
     * Checks shared cooldown and rolling 1-hour limits for a non-null {@code session}. If allowed,
     * reserves a call slot immediately and returns an allowed {@link Permit} whose
     * {@link Permit#release()} can roll back the reservation if no downstream inference call was
     * actually made.
     */
    public Permit tryAcquire(SessionContext session) {
        return tryAcquire(session, null);
    }

    /**
     * Checks shared cooldown (with a shortened {@code Math.min(minCooldownMs, 25_000L)} cooldown
     * when a high-priority event immediately follows a low-priority event) and rolling 1-hour
     * limits for a non-null {@code session}. If allowed, reserves a call slot immediately and
     * returns an allowed {@link Permit} supporting rollback via {@link Permit#release()}.
     */
    public Permit tryAcquire(SessionContext session, String eventCategory) {
        if (session == null) {
            return Permit.denied(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED);
        }
        String normalizedCategory = normalizeCategory(eventCategory);
        synchronized (lock) {
            long nowMs = clockMs.getAsLong();
            pruneExpired(nowMs);

            if (!calls.isEmpty()) {
                CallRecord lastCall = calls.peekLast();
                long effectiveCooldownMs = resolveCooldownMs(lastCall.eventCategory(), normalizedCategory);
                if (effectiveCooldownMs > 0L && (nowMs - lastCall.timestampMs()) < effectiveCooldownMs) {
                    return Permit.denied(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED);
                }
            }

            if (countCallsInLastHour(nowMs) >= maxCallsPerHour) {
                return Permit.denied(AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED);
            }

            CallRecord record = new CallRecord(permitSeq.incrementAndGet(), nowMs, normalizedCategory);
            calls.addLast(record);
            return Permit.granted(this, record);
        }
    }

    private long resolveCooldownMs(String previousCategory, String nextCategory) {
        if (HIGH_PRIORITY_CATEGORIES.contains(nextCategory)
                && LOW_PRIORITY_CATEGORIES.contains(previousCategory)) {
            return Math.min(minCooldownMs, HIGH_AFTER_LOW_COOLDOWN_MS);
        }
        return minCooldownMs;
    }

    private static String normalizeCategory(String eventCategory) {
        return eventCategory == null ? "" : eventCategory.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Returns the number of recorded ambient calls in the shared rolling 1-hour window,
     * or {@code 0} when {@code session} is {@code null}.
     */
    public int callsInLastHour(SessionContext session) {
        if (session == null) {
            return 0;
        }
        synchronized (lock) {
            long nowMs = clockMs.getAsLong();
            pruneExpired(nowMs);
            return countCallsInLastHour(nowMs);
        }
    }

    private void releasePermit(CallRecord record) {
        synchronized (lock) {
            Iterator<CallRecord> it = calls.descendingIterator();
            while (it.hasNext()) {
                if (it.next().permitId == record.permitId) {
                    it.remove();
                    break;
                }
            }
        }
    }

    private void pruneExpired(long nowMs) {
        long retentionMs = Math.max(ONE_HOUR_MS, minCooldownMs);
        while (!calls.isEmpty()) {
            long ageMs = nowMs - calls.peekFirst().timestampMs;
            if (ageMs >= retentionMs) {
                calls.removeFirst();
            } else {
                break;
            }
        }
    }

    private int countCallsInLastHour(long nowMs) {
        if (minCooldownMs <= ONE_HOUR_MS) {
            return calls.size();
        }
        int count = 0;
        for (CallRecord record : calls) {
            if ((nowMs - record.timestampMs) < ONE_HOUR_MS) {
                count++;
            }
        }
        return count;
    }

    private record CallRecord(long permitId, long timestampMs, String eventCategory) {}

    /**
     * Outcome of a rate-limiter check, carrying rollback support via {@link #release()}.
     */
    public static final class Permit {
        private final boolean allowed;
        private final String skipStatus;
        private final AmbientReactionRateLimiter owner;
        private final CallRecord record;
        private final AtomicBoolean settled = new AtomicBoolean(false);

        private Permit(
                boolean allowed,
                String skipStatus,
                AmbientReactionRateLimiter owner,
                CallRecord record) {
            this.allowed = allowed;
            this.skipStatus = skipStatus == null ? "" : skipStatus;
            this.owner = owner;
            this.record = record;
        }

        private static Permit granted(AmbientReactionRateLimiter owner, CallRecord record) {
            return new Permit(true, "", owner, record);
        }

        private static Permit denied(String skipStatus) {
            return new Permit(false, skipStatus, null, null);
        }

        public boolean allowed() {
            return allowed;
        }

        public String skipStatus() {
            return skipStatus;
        }

        /**
         * Rolls back a granted reservation (idempotent). No-op if denied or already released.
         */
        public void release() {
            if (!allowed || owner == null || record == null) {
                return;
            }
            if (settled.compareAndSet(false, true)) {
                owner.releasePermit(record);
            }
        }
    }
}
