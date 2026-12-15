package com.aria.companion.bridge;

import com.aria.companion.protocol.AriaProtocolModels;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Thread-safe bounded event queue with local deduplication and pickup coalescing.
 * Prevents routine pickup spam from growing memory or flooding the backend.
 */
public final class EventCoalescer {
    public static final int MAX_QUEUE_SIZE = 128;
    public static final int MAX_BATCH_SIZE = 64;
    public static final int MAX_DEDUP_CACHE_SIZE = 512;
    public static final long DEFAULT_DEDUP_WINDOW_MS = 10_000L;

    public enum EnqueueResult {
        ENQUEUED,
        COALESCED,
        DEDUPLICATED,
        REJECTED
    }

    private final int maxQueueSize;
    private final long dedupWindowMs;
    private final LongSupplier clockMs;

    private final Map<String, AriaProtocolModels.GameEvent> pendingByDedupKey = new LinkedHashMap<>();
    private final Map<String, Long> recentlySentDedup = new LinkedHashMap<>(64, 0.75F, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > MAX_DEDUP_CACHE_SIZE;
        }
    };

    public EventCoalescer() {
        this(MAX_QUEUE_SIZE, DEFAULT_DEDUP_WINDOW_MS, System::currentTimeMillis);
    }

    public EventCoalescer(int maxQueueSize, long dedupWindowMs, LongSupplier clockMs) {
        this.maxQueueSize = Math.max(1, maxQueueSize);
        this.dedupWindowMs = Math.max(0L, dedupWindowMs);
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
    }

    public synchronized EnqueueResult enqueue(AriaProtocolModels.GameEvent event) {
        if (event == null || event.dedupKey == null || event.dedupKey.isBlank()) {
            return EnqueueResult.REJECTED;
        }
        long now = clockMs.getAsLong();
        pruneExpiredSent(now);

        AriaProtocolModels.GameEvent existing = pendingByDedupKey.get(event.dedupKey);
        if (existing != null) {
            if ("pickup".equals(existing.eventType) && "pickup".equals(event.eventType)) {
                coalescePickup(existing, event);
                return EnqueueResult.COALESCED;
            }
            return EnqueueResult.DEDUPLICATED;
        }

        Long sentAt = recentlySentDedup.get(event.dedupKey);
        if (sentAt != null && (now - sentAt) < dedupWindowMs) {
            return EnqueueResult.DEDUPLICATED;
        }

        if (pendingByDedupKey.size() >= maxQueueSize) {
            evictLowestPriorityOldest();
        }
        pendingByDedupKey.put(event.dedupKey, event);
        return EnqueueResult.ENQUEUED;
    }

    public synchronized List<AriaProtocolModels.GameEvent> drainBatch(int maxCount) {
        int limit = Math.max(1, Math.min(maxCount, MAX_BATCH_SIZE));
        if (pendingByDedupKey.isEmpty()) {
            return List.of();
        }
        long now = clockMs.getAsLong();
        List<AriaProtocolModels.GameEvent> batch = new ArrayList<>(Math.min(limit, pendingByDedupKey.size()));
        Iterator<Map.Entry<String, AriaProtocolModels.GameEvent>> it = pendingByDedupKey.entrySet().iterator();
        while (it.hasNext() && batch.size() < limit) {
            Map.Entry<String, AriaProtocolModels.GameEvent> entry = it.next();
            batch.add(entry.getValue());
            recentlySentDedup.put(entry.getKey(), now);
            it.remove();
        }
        return batch;
    }

    public synchronized int pendingCount() {
        return pendingByDedupKey.size();
    }

    public synchronized void clear() {
        pendingByDedupKey.clear();
        recentlySentDedup.clear();
    }

    private void coalescePickup(AriaProtocolModels.GameEvent target, AriaProtocolModels.GameEvent incoming) {
        int existingCount = extractInt(target.payload.get("count"), 1);
        int incomingCount = extractInt(incoming.payload.get("count"), 1);
        int totalCount = Math.min(999_999, existingCount + incomingCount);
        target.payload.put("count", totalCount);

        int coalesced = extractInt(target.payload.get("coalesced_events"), 1) + 1;
        target.payload.put("coalesced_events", coalesced);

        Object itemIdObj = target.payload.get("item_id");
        String itemId = itemIdObj == null ? "item" : itemIdObj.toString();
        target.summary = "Picked up " + itemId + " x" + totalCount;
        target.timestampMs = Math.max(target.timestampMs, incoming.timestampMs);
    }

    private void evictLowestPriorityOldest() {
        String lowKey = null;
        String oldestKey = null;
        for (Map.Entry<String, AriaProtocolModels.GameEvent> entry : pendingByDedupKey.entrySet()) {
            if (oldestKey == null) {
                oldestKey = entry.getKey();
            }
            if ("low".equals(entry.getValue().importance)) {
                lowKey = entry.getKey();
                break;
            }
        }
        String toRemove = lowKey != null ? lowKey : oldestKey;
        if (toRemove != null) {
            pendingByDedupKey.remove(toRemove);
        }
    }

    private void pruneExpiredSent(long now) {
        if (dedupWindowMs <= 0L) {
            recentlySentDedup.clear();
            return;
        }
        recentlySentDedup.entrySet().removeIf(entry -> (now - entry.getValue()) >= dedupWindowMs);
    }

    private static int extractInt(Object value, int fallback) {
        if (value instanceof Number num) {
            return num.intValue();
        }
        if (value instanceof String str) {
            try {
                return Integer.parseInt(str.trim());
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }
}
