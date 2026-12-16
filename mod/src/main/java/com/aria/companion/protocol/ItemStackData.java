package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Deeply immutable item stack representation with deterministic component-variant fingerprinting
 * so equivalent plain/identical stacks aggregate accurately while component-sensitive variants stay distinct.
 */
public record ItemStackData(
        String itemId,
        String displayName,
        int count,
        int damage,
        int maxDamage,
        List<String> enchantments,
        Map<String, Object> components,
        String componentSignature) {

    public ItemStackData {
        itemId = itemId == null ? "" : itemId.trim().toLowerCase(Locale.ROOT);
        displayName = displayName == null ? "" : displayName.trim();
        count = Math.max(0, Math.min(999_999, count));
        damage = Math.max(0, damage);
        maxDamage = Math.max(0, maxDamage);
        enchantments = enchantments == null ? List.of() : List.copyOf(enchantments);
        components = ImmutableValueSupport.freezeMap(components);
        componentSignature = (componentSignature == null || componentSignature.isBlank())
                ? computeComponentSignature(displayName, damage, maxDamage, enchantments, components)
                : componentSignature.trim();
    }

    public static ItemStackData of(
            String itemId,
            String displayName,
            int count,
            int damage,
            int maxDamage,
            List<String> enchantments,
            Map<String, Object> components) {
        return new ItemStackData(
                itemId, displayName, count, damage, maxDamage, enchantments, components, null);
    }

    public static ItemStackData fromHeldItem(HeldItemSnapshot held) {
        if (held == null || held.empty()) {
            return null;
        }
        return new ItemStackData(
                held.itemId(),
                held.displayName(),
                held.count(),
                held.damage(),
                held.maxDamage(),
                held.enchantments(),
                held.components(),
                null);
    }

    public static ItemStackData fromSummary(AriaProtocolModels.ItemStackSummary summary) {
        if (summary == null || summary.count <= 0 || summary.itemId == null
                || summary.itemId.isBlank() || "minecraft:air".equalsIgnoreCase(summary.itemId.trim())) {
            return null;
        }
        return new ItemStackData(
                summary.itemId,
                summary.displayName,
                summary.count,
                summary.damage,
                summary.maxDamage,
                summary.enchantments,
                summary.components,
                null);
    }

    public boolean isEmpty() {
        return count <= 0 || itemId.isEmpty() || "minecraft:air".equals(itemId);
    }

    public boolean isComponentSensitive() {
        return !"plain".equals(componentSignature);
    }

    public String variantKey() {
        return itemId + "|" + componentSignature;
    }

    public ItemStackData withCount(int newCount) {
        return new ItemStackData(
                itemId, displayName, newCount, damage, maxDamage, enchantments, components, componentSignature);
    }

    public HeldItemSnapshot toHeldItemSnapshot() {
        if (isEmpty()) {
            return HeldItemSnapshot.emptyHand();
        }
        return HeldItemSnapshot.of(itemId, displayName, count, damage, maxDamage, enchantments, components);
    }

    public static String computeComponentSignature(
            String displayName,
            int damage,
            int maxDamage,
            List<String> enchantments,
            Map<String, Object> components) {
        boolean hasCustomName = components != null && Boolean.TRUE.equals(components.get("has_custom_name"));
        boolean hasDamage = damage > 0;
        boolean hasEnchants = enchantments != null && !enchantments.isEmpty();
        boolean hasComponents = components != null && !components.isEmpty();

        if (!hasCustomName && !hasDamage && !hasEnchants && !hasComponents) {
            return "plain";
        }
        StringBuilder sb = new StringBuilder(64);
        if (hasDamage) {
            sb.append("dmg=").append(damage).append('/').append(maxDamage).append(';');
        }
        if (hasEnchants) {
            List<String> sortedEnch = new ArrayList<>(enchantments);
            Collections.sort(sortedEnch);
            sb.append("ench=").append(String.join(",", sortedEnch)).append(';');
        }
        if (hasCustomName && displayName != null && !displayName.isEmpty()) {
            sb.append("name=").append(displayName).append(';');
        }
        if (hasComponents) {
            TreeMap<String, Object> sorted = new TreeMap<>(components);
            for (Map.Entry<String, Object> entry : sorted.entrySet()) {
                sb.append(entry.getKey()).append('=').append(canonicalString(entry.getValue())).append(';');
            }
        }
        return sb.isEmpty() ? "plain" : sb.toString();
    }

    private static String canonicalString(Object val) {
        if (val == null) {
            return "null";
        }
        if (val instanceof Map<?, ?> map) {
            TreeMap<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (e.getKey() != null) {
                    sorted.put(String.valueOf(e.getKey()), e.getValue());
                }
            }
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<String, Object> e : sorted.entrySet()) {
                if (!first) {
                    sb.append(',');
                }
                first = false;
                sb.append(e.getKey()).append(':').append(canonicalString(e.getValue()));
            }
            return sb.append('}').toString();
        }
        if (val instanceof List<?> list) {
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append(canonicalString(list.get(i)));
            }
            return sb.append(']').toString();
        }
        return String.valueOf(val);
    }
}
