package com.aria.fsearch.probe;

import com.aria.fsearch.probe.ProbeModels.CacheStatus;
import com.aria.fsearch.probe.UntrustedContentSanitizer.PreSpoilerSanitized;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure-Java bounded local TTL and version/modpack-fingerprint cache for external guide lookups.
 *
 * <p>Per Gate 3 polish item F-03: stores strictly <b>post-Stage-5 sanitized excerpts</b> (zero raw
 * un-sanitized HTML), while per-save {@code SpoilerGuardIndex} filtering runs dynamically on read.
 * Uses an injectable {@link Clock} for deterministic offline verification of {@code HIT},
 * {@code MISS}, {@code STALE_EXPIRED}, and {@code INVALIDATED_VERSION_CHANGE}.
 */
public final class LocalSearchCache {

    public static final Duration DEFAULT_TTL = Duration.ofHours(24);
    public static final int DEFAULT_MAX_ENTRIES = 64;

    public record RuntimeFingerprint(
            String mcVersion,
            String loader,
            String modVersion,
            String modpackFingerprint) {}

    public record CachedDocument(
            String logicalKey,
            String sourceUrl,
            PreSpoilerSanitized sanitizedPreSpoiler,
            long originalBytesRead,
            RuntimeFingerprint cachedRuntime,
            Instant storedAt,
            Instant expiresAt) {}

    public record LookupResult(CacheStatus status, CachedDocument document) {}

    private final Clock clock;
    private final Duration ttl;
    private final int maxEntries;
    private final Map<String, CachedDocument> entries = new LinkedHashMap<>();

    public LocalSearchCache(Clock clock, Duration ttl, int maxEntries) {
        this.clock = clock;
        this.ttl = ttl == null ? DEFAULT_TTL : ttl;
        this.maxEntries = Math.max(1, maxEntries);
    }

    public static String logicalKey(String modId, String normalizedQuery, String sourceUrl) {
        return (safe(modId) + "|" + safe(normalizedQuery) + "|" + safe(sourceUrl))
                .toLowerCase(Locale.ROOT);
    }

    public LookupResult lookup(String logicalKey, RuntimeFingerprint currentRuntime) {
        CachedDocument doc = entries.get(logicalKey);
        if (doc == null) {
            return new LookupResult(CacheStatus.MISS, null);
        }
        if (!doc.cachedRuntime().equals(currentRuntime)) {
            entries.remove(logicalKey);
            return new LookupResult(CacheStatus.INVALIDATED_VERSION_CHANGE, null);
        }
        Instant now = clock.instant();
        if (!now.isBefore(doc.expiresAt())) {
            entries.remove(logicalKey);
            return new LookupResult(CacheStatus.STALE_EXPIRED, null);
        }
        return new LookupResult(CacheStatus.HIT, doc);
    }

    public void put(
            String logicalKey,
            String sourceUrl,
            PreSpoilerSanitized sanitizedPreSpoiler,
            long originalBytesRead,
            RuntimeFingerprint runtime) {
        if (entries.size() >= maxEntries && !entries.containsKey(logicalKey)) {
            String oldestKey = entries.keySet().iterator().next();
            entries.remove(oldestKey);
        }
        Instant now = clock.instant();
        entries.put(
                logicalKey,
                new CachedDocument(
                        logicalKey,
                        sourceUrl,
                        sanitizedPreSpoiler,
                        originalBytesRead,
                        runtime,
                        now,
                        now.plus(ttl)));
    }

    public List<CachedDocument> snapshotEntries() {
        return List.copyOf(entries.values());
    }

    public int size() {
        return entries.size();
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }
}
