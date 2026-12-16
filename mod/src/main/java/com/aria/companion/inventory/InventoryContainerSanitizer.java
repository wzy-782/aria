package com.aria.companion.inventory;

import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.InformationVisibilityPolicy;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.VisibilityLevel;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Normalizes container identities, enforces unopened-loot / authorization restrictions,
 * excludes player-inventory slot leakage from container stacks, and detects coordinate overlap
 * between single chests and double chests.
 */
final class InventoryContainerSanitizer {
    static final int MAX_STACKS_PER_CONTAINER = 512;
    static final String REASON_UNOPENED_LOOT = "unopened_loot_container_restricted";
    static final String REASON_UNAUTHORIZED = "unauthorized_container_restricted";
    static final String REASON_CHUNK_UNLOADED = "chunk_unloaded";
    static final String REASON_CONTAINER_DESTROYED = "container_destroyed";

    private static final Pattern SINGLE_COORD_KEY_PATTERN =
            Pattern.compile("^[^:+]+(?::[^:+]+)?:-?\\d+,-?\\d+,-?\\d+$");
    private static final Pattern DOUBLE_COORD_KEY_PATTERN =
            Pattern.compile("^double:[^:+]+(?::[^:+]+)?:-?\\d+,-?\\d+,-?\\d+\\+-?\\d+,-?\\d+,-?\\d+$");

    private InventoryContainerSanitizer() {}

    static boolean isValidScope(String saveId, String playerUuid) {
        return saveId != null && !saveId.isBlank() && playerUuid != null && !playerUuid.isBlank();
    }

    static boolean isValidScope(SessionContext session) {
        return session != null && isValidScope(session.saveId(), session.playerUuid());
    }

    static ContainerIdentity bindToScopeIfCompatible(
            ContainerIdentity raw, String saveId, String playerUuid) {
        if (raw == null || !isValidScope(saveId, playerUuid)) {
            return null;
        }
        String normSave = saveId.trim();
        String normPlayer = playerUuid.trim();
        String idSave = raw.saveId();
        String idPlayer = raw.playerUuid();
        if (!idSave.isEmpty() && !Objects.equals(idSave, normSave)) {
            return null;
        }
        if (!idPlayer.isEmpty() && !Objects.equals(idPlayer, normPlayer)) {
            return null;
        }
        if (Objects.equals(idSave, normSave) && Objects.equals(idPlayer, normPlayer)) {
            return raw;
        }
        return new ContainerIdentity(
                normSave,
                normPlayer,
                raw.dimension(),
                raw.x(),
                raw.y(),
                raw.z(),
                raw.secondaryDimension(),
                raw.secondaryX(),
                raw.secondaryY(),
                raw.secondaryZ(),
                raw.canonicalKey(),
                raw.containerType(),
                raw.label(),
                raw.doubleContainer());
    }

    static SanitizedObservation sanitizeObservation(
            ObservedContainerRecord raw,
            ContainerIdentity boundIdentity,
            long fallbackTimestampMs,
            InformationVisibilityPolicy visibilityPolicy) {
        if (raw == null || boundIdentity == null) {
            return null;
        }

        String rawUnknown = raw.unknownReason().toLowerCase(Locale.ROOT);
        boolean unopenedLoot = isUnopenedLootMarker(rawUnknown, raw.unsupportedReasons(), boundIdentity);
        boolean unauthorized = isUnauthorizedMarker(rawUnknown, raw.unsupportedReasons(), boundIdentity);
        boolean chunkUnloaded = rawUnknown.contains("chunk_unloaded") || rawUnknown.contains("unloaded");
        boolean destroyedOrInvalidated = rawUnknown.contains("destroyed") || rawUnknown.contains("invalidated");
        boolean visibilityUnknown = false;

        if (visibilityPolicy != null) {
            boolean determinable = !rawUnknown.contains("visibility_unknown")
                    && !rawUnknown.contains("undeterminable");
            VisibilityLevel access = visibilityPolicy.classifyContainerAccess(
                    !unauthorized, unopenedLoot, !chunkUnloaded, determinable);
            if (access == VisibilityLevel.HIDDEN && !unopenedLoot) {
                unauthorized = true;
            } else if (access == VisibilityLevel.UNKNOWN && !chunkUnloaded) {
                visibilityUnknown = true;
            }
        }

        if (unopenedLoot) {
            List<String> reasons = mergeReasons(raw.unsupportedReasons(), REASON_UNOPENED_LOOT);
            ObservedContainerRecord blocked = ObservedContainerRecord.unknown(
                    boundIdentity, null, REASON_UNOPENED_LOOT, reasons);
            return new SanitizedObservation(blocked, null);
        }
        if (unauthorized) {
            List<String> reasons = mergeReasons(raw.unsupportedReasons(), REASON_UNAUTHORIZED);
            ObservedContainerRecord blocked = ObservedContainerRecord.unknown(
                    boundIdentity, null, REASON_UNAUTHORIZED, reasons);
            return new SanitizedObservation(blocked, null);
        }
        if (chunkUnloaded || destroyedOrInvalidated || visibilityUnknown) {
            String safeReason = raw.unknownReason().isBlank()
                    ? (chunkUnloaded ? REASON_CHUNK_UNLOADED : "visibility_unknown")
                    : raw.unknownReason();
            ObservedContainerRecord unknownRec = ObservedContainerRecord.unknown(
                    boundIdentity, raw.observedAtMs(), safeReason, raw.unsupportedReasons());
            return new SanitizedObservation(unknownRec, null);
        }

        Optional<String> detectedSystem = detectUnsupportedSystem(boundIdentity, raw.unsupportedReasons(), rawUnknown);
        if (detectedSystem.isPresent()) {
            String systemName = detectedSystem.get();
            List<String> reasons = mergeReasons(raw.unsupportedReasons(), systemName);
            String reason = raw.unknownReason().isBlank()
                    ? "unsupported_storage_system:" + systemName
                    : raw.unknownReason();
            ObservedContainerRecord blocked = ObservedContainerRecord.unknown(
                    boundIdentity, null, reason, reasons);
            return new SanitizedObservation(blocked, systemName);
        }

        if (raw.status() == EvidenceStatus.UNKNOWN) {
            String safeReason = raw.unknownReason().isBlank()
                    ? "container_contents_unknown"
                    : raw.unknownReason();
            ObservedContainerRecord unknownRec = ObservedContainerRecord.unknown(
                    boundIdentity, raw.observedAtMs(), safeReason, raw.unsupportedReasons());
            return new SanitizedObservation(unknownRec, null);
        }

        long observedAt = raw.observedAtMs() != null && raw.observedAtMs() > 0L
                ? raw.observedAtMs()
                : Math.max(1L, fallbackTimestampMs);
        List<ItemStackData> cleanStacks = filterValidContainerStacks(raw.stacks());
        ObservedContainerRecord sanitized = new ObservedContainerRecord(
                boundIdentity,
                raw.status(),
                observedAt,
                cleanStacks,
                raw.unsupportedReasons(),
                raw.unknownReason());
        return new SanitizedObservation(sanitized, null);
    }

    static List<ItemStackData> filterValidContainerStacks(List<ItemStackData> rawStacks) {
        if (rawStacks == null || rawStacks.isEmpty()) {
            return List.of();
        }
        List<ItemStackData> filtered = new ArrayList<>(Math.min(rawStacks.size(), MAX_STACKS_PER_CONTAINER));
        for (ItemStackData stack : rawStacks) {
            if (stack == null || stack.isEmpty() || isPlayerCarriedSlotMarker(stack)) {
                continue;
            }
            filtered.add(stack);
            if (filtered.size() >= MAX_STACKS_PER_CONTAINER) {
                break;
            }
        }
        return List.copyOf(filtered);
    }

    static boolean isPlayerCarriedSlotMarker(ItemStackData stack) {
        if (stack == null || stack.components().isEmpty()) {
            return false;
        }
        Map<String, Object> components = stack.components();
        if (Boolean.TRUE.equals(components.get("player_inventory"))
                || Boolean.TRUE.equals(components.get("is_player_slot"))
                || Boolean.TRUE.equals(components.get("carried_slot"))) {
            return true;
        }
        for (String key : List.of("slot_source", "slot_origin", "slot_owner", "container_slot_owner")) {
            Object val = components.get(key);
            if (val != null) {
                String low = String.valueOf(val).trim().toLowerCase(Locale.ROOT);
                if ("player_inventory".equals(low)
                        || "player".equals(low)
                        || "carried".equals(low)
                        || "carried_inventory".equals(low)) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean identitiesOverlap(ContainerIdentity a, ContainerIdentity b) {
        if (a == null || b == null) {
            return false;
        }
        if (Objects.equals(a.canonicalKey(), b.canonicalKey())) {
            return true;
        }
        if (!isBlockCoordinateKey(a) || !isBlockCoordinateKey(b)) {
            return false;
        }
        if (a.occupiesBlock(b.dimension(), b.x(), b.y(), b.z())) {
            return true;
        }
        if (b.doubleContainer() && b.secondaryX() != null && b.secondaryY() != null && b.secondaryZ() != null) {
            if (a.occupiesBlock(b.secondaryDimension(), b.secondaryX(), b.secondaryY(), b.secondaryZ())) {
                return true;
            }
        }
        if (b.occupiesBlock(a.dimension(), a.x(), a.y(), a.z())) {
            return true;
        }
        return a.doubleContainer()
                && a.secondaryX() != null
                && a.secondaryY() != null
                && a.secondaryZ() != null
                && b.occupiesBlock(a.secondaryDimension(), a.secondaryX(), a.secondaryY(), a.secondaryZ());
    }

    static boolean isBlockCoordinateKey(ContainerIdentity identity) {
        if (identity == null || identity.canonicalKey().isEmpty()) {
            return false;
        }
        String key = identity.canonicalKey();
        return identity.doubleContainer()
                ? DOUBLE_COORD_KEY_PATTERN.matcher(key).matches()
                : SINGLE_COORD_KEY_PATTERN.matcher(key).matches();
    }

    static boolean isUnopenedLootMarker(
            String rawUnknownLower, List<String> unsupportedReasons, ContainerIdentity identity) {
        if (containsAny(rawUnknownLower, "unopened_loot", "loot_container_restricted", "loot_table")) {
            return true;
        }
        for (String reason : unsupportedReasons) {
            String low = reason == null ? "" : reason.toLowerCase(Locale.ROOT);
            if (containsAny(low, "unopened_loot", "loot_container_restricted", "loot_table")) {
                return true;
            }
        }
        String typeLow = identity.containerType().toLowerCase(Locale.ROOT);
        String labelLow = identity.label().toLowerCase(Locale.ROOT);
        return containsAny(typeLow, "unopened_loot", "loot_table")
                || containsAny(labelLow, "unopened_loot");
    }

    private static boolean isUnauthorizedMarker(
            String rawUnknownLower, List<String> unsupportedReasons, ContainerIdentity identity) {
        if (containsAny(rawUnknownLower, "unauthorized", "unexplored", "hidden_container", "secret")) {
            return true;
        }
        for (String reason : unsupportedReasons) {
            String low = reason == null ? "" : reason.toLowerCase(Locale.ROOT);
            if (containsAny(low, "unauthorized", "unexplored", "hidden_container")) {
                return true;
            }
        }
        String typeLow = identity.containerType().toLowerCase(Locale.ROOT);
        String labelLow = identity.label().toLowerCase(Locale.ROOT);
        return containsAny(typeLow, "unexplored", "unauthorized")
                || containsAny(labelLow, "unexplored_structure", "unauthorized");
    }

    private static Optional<String> detectUnsupportedSystem(
            ContainerIdentity identity, List<String> unsupportedReasons, String rawUnknownLower) {
        Optional<String> fromIdentity = UnsupportedStorageCatalog.detectSystemName(
                identity.containerType(), identity.label());
        if (fromIdentity.isPresent()) {
            return fromIdentity;
        }
        for (String reason : unsupportedReasons) {
            Optional<String> fromReason = UnsupportedStorageCatalog.detectSystemName(reason, "");
            if (fromReason.isPresent()) {
                return fromReason;
            }
        }
        if (rawUnknownLower.contains("unsupported_storage")) {
            return Optional.of(rawUnknownLower);
        }
        return Optional.empty();
    }

    private static List<String> mergeReasons(List<String> existing, String extra) {
        Set<String> merged = new LinkedHashSet<>();
        if (existing != null) {
            for (String item : existing) {
                if (item != null && !item.isBlank()) {
                    merged.add(item.trim());
                }
            }
        }
        if (extra != null && !extra.isBlank()) {
            merged.add(extra.trim());
        }
        return List.copyOf(merged);
    }

    private static boolean containsAny(String haystack, String... needles) {
        if (haystack == null || haystack.isEmpty()) {
            return false;
        }
        for (String needle : needles) {
            if (haystack.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    record SanitizedObservation(ObservedContainerRecord record, String detectedUnsupportedSystem) {}
}
