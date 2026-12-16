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
            components = ImmutableValueSupport.freezeMap(components);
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
        summary.components = ImmutableValueSupport.thawMap(components);
        return summary;
    }
}
