package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared deep-freeze and copy helpers for immutable protocol snapshots.
 */
final class ImmutableValueSupport {
    private ImmutableValueSupport() {}

    static Map<String, Object> freezeMap(Map<String, Object> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> copy = new LinkedHashMap<>(source.size());
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                copy.put(entry.getKey(), freezeValue(entry.getValue()));
            }
        }
        return Collections.unmodifiableMap(copy);
    }

    static Object freezeValue(Object value) {
        if (value instanceof Map<?, ?> rawMap) {
            Map<String, Object> copy = new LinkedHashMap<>(rawMap.size());
            for (Map.Entry<?, ?> entry : rawMap.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    copy.put(String.valueOf(entry.getKey()), freezeValue(entry.getValue()));
                }
            }
            return Collections.unmodifiableMap(copy);
        }
        if (value instanceof List<?> rawList) {
            List<Object> copy = new ArrayList<>(rawList.size());
            for (Object item : rawList) {
                if (item != null) {
                    copy.add(freezeValue(item));
                }
            }
            return Collections.unmodifiableList(copy);
        }
        return value;
    }

    static Map<String, Object> thawMap(Map<String, Object> source) {
        if (source == null || source.isEmpty()) {
            return new LinkedHashMap<>();
        }
        Map<String, Object> copy = new LinkedHashMap<>(source.size());
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            copy.put(entry.getKey(), thawValue(entry.getValue()));
        }
        return copy;
    }

    static Object thawValue(Object value) {
        if (value instanceof Map<?, ?> rawMap) {
            Map<String, Object> copy = new LinkedHashMap<>(rawMap.size());
            for (Map.Entry<?, ?> entry : rawMap.entrySet()) {
                copy.put(String.valueOf(entry.getKey()), thawValue(entry.getValue()));
            }
            return copy;
        }
        if (value instanceof List<?> rawList) {
            List<Object> copy = new ArrayList<>(rawList.size());
            for (Object item : rawList) {
                copy.add(thawValue(item));
            }
            return copy;
        }
        return value;
    }
}
