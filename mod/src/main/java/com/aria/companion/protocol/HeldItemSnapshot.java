package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Deeply immutable snapshot of the player's main-hand item captured on the Minecraft server thread.
 * Reuses the exact field semantics of {@link AriaProtocolModels.ItemStackSummary} without exposing
 * mutable collections across game and background threads.
 */
public record HeldItemSnapshot(
        boolean empty,
        String itemId,
        String displayName,
        int count,
        int damage,
        int maxDamage,
        List<String> enchantments,
        Map<String, Object> components) {

    private static final HeldItemSnapshot EMPTY =
            new HeldItemSnapshot(true, "", "", 0, 0, 0, List.of(), Map.of());

    public HeldItemSnapshot {
        if (empty || itemId == null || itemId.isBlank() || "minecraft:air".equals(itemId) || count <= 0) {
            empty = true;
            itemId = "";
            displayName = "";
            count = 0;
            damage = 0;
            maxDamage = 0;
            enchantments = List.of();
            components = Map.of();
        } else {
            itemId = itemId.trim();
            displayName = displayName == null ? "" : displayName;
            damage = Math.max(0, damage);
            maxDamage = Math.max(0, maxDamage);
            enchantments = enchantments == null ? List.of() : List.copyOf(enchantments);
            components = freezeMap(components);
        }
    }

    public static HeldItemSnapshot emptyHand() {
        return EMPTY;
    }

    public static HeldItemSnapshot of(
            String itemId,
            String displayName,
            int count,
            int damage,
            int maxDamage,
            List<String> enchantments,
            Map<String, Object> components) {
        return new HeldItemSnapshot(false, itemId, displayName, count, damage, maxDamage, enchantments, components);
    }

    public static HeldItemSnapshot fromSummary(AriaProtocolModels.ItemStackSummary summary) {
        if (summary == null || summary.count <= 0 || summary.itemId == null
                || summary.itemId.isBlank() || "minecraft:air".equals(summary.itemId)) {
            return EMPTY;
        }
        return new HeldItemSnapshot(
                false,
                summary.itemId,
                summary.displayName,
                summary.count,
                summary.damage,
                summary.maxDamage,
                summary.enchantments,
                summary.components);
    }

    public AriaProtocolModels.ItemStackSummary toItemStackSummary() {
        if (empty) {
            return null;
        }
        AriaProtocolModels.ItemStackSummary summary = new AriaProtocolModels.ItemStackSummary();
        summary.itemId = itemId;
        summary.displayName = displayName;
        summary.count = count;
        summary.damage = damage;
        summary.maxDamage = maxDamage;
        summary.enchantments = new ArrayList<>(enchantments);
        summary.components = thawMap(components);
        return summary;
    }

    private static Map<String, Object> freezeMap(Map<String, Object> source) {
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

    private static Object freezeValue(Object value) {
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

    private static Map<String, Object> thawMap(Map<String, Object> source) {
        Map<String, Object> copy = new LinkedHashMap<>(source.size());
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            copy.put(entry.getKey(), thawValue(entry.getValue()));
        }
        return copy;
    }

    private static Object thawValue(Object value) {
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
