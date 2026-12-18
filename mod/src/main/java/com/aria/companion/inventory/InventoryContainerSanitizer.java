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

    private static final String[] PLAYER_SLOT_KEYS = {
        "slot_source", "slot_origin", "slot_owner", "container_slot_owner"
    };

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

        String rawUnknown = raw.unknownReason().isEmpty()
                ? ""
                : raw.unknownReason().toLowerCase(Locale.ROOT);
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
        List<ItemStackData> rawStacks = raw.stacks();
        List<ItemStackData> cleanStacks = filterValidContainerStacks(rawStacks);
        if (boundIdentity == raw.identity()
                && raw.observedAtMs() != null
                && raw.observedAtMs().longValue() == observedAt
                && cleanStacks == rawStacks) {
            return new SanitizedObservation(raw, null);
        }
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
        int size = rawStacks.size();
        if (size <= MAX_STACKS_PER_CONTAINER) {
            boolean allClean = true;
            for (int i = 0; i < size; i++) {
                ItemStackData stack = rawStacks.get(i);
                if (stack == null || stack.isEmpty() || isPlayerCarriedSlotMarker(stack)) {
                    allClean = false;
                    break;
                }
            }
            if (allClean) {
                return List.copyOf(rawStacks);
            }
        }
        List<ItemStackData> filtered = new ArrayList<>(Math.min(size, MAX_STACKS_PER_CONTAINER));
        for (int i = 0; i < size; i++) {
            ItemStackData stack = rawStacks.get(i);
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
        for (int i = 0; i < PLAYER_SLOT_KEYS.length; i++) {
            Object val = components.get(PLAYER_SLOT_KEYS[i]);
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
        String aDim = a.dimension();
        int ax = a.x();
        int ay = a.y();
        int az = a.z();
        String bDim = b.dimension();
        int bx = b.x();
        int by = b.y();
        int bz = b.z();
        if (ax == bx && ay == by && az == bz && aDim.equals(bDim)) {
            return true;
        }
        boolean aDouble = a.doubleContainer()
                && a.secondaryX() != null && a.secondaryY() != null && a.secondaryZ() != null;
        boolean bDouble = b.doubleContainer()
                && b.secondaryX() != null && b.secondaryY() != null && b.secondaryZ() != null;
        if (bDouble) {
            int bsx = b.secondaryX();
            int bsy = b.secondaryY();
            int bsz = b.secondaryZ();
            String bsDim = b.secondaryDimension();
            if (ax == bsx && ay == bsy && az == bsz && aDim.equals(bsDim)) {
                return true;
            }
            if (aDouble
                    && a.secondaryX() == bsx
                    && a.secondaryY() == bsy
                    && a.secondaryZ() == bsz
                    && Objects.equals(a.secondaryDimension(), bsDim)) {
                return true;
            }
        }
        if (aDouble) {
            return a.secondaryX() == bx
                    && a.secondaryY() == by
                    && a.secondaryZ() == bz
                    && Objects.equals(a.secondaryDimension(), bDim);
        }
        return false;
    }

    /**
     * Zero-regex deterministic parser matching the exact grammar of:
     * <ul>
     *   <li>Single: {@code ^[^:+]+(?::[^:+]+)?:-?\d+,-?\d+,-?\d+$}</li>
     *   <li>Double: {@code ^double:[^:+]+(?::[^:+]+)?:-?\d+,-?\d+,-?\d+\+-?\d+,-?\d+,-?\d+$}</li>
     * </ul>
     */
    static boolean isBlockCoordinateKey(ContainerIdentity identity) {
        if (identity == null || identity.canonicalKey().isEmpty()) {
            return false;
        }
        return isBlockCoordinateKeyString(identity.canonicalKey(), identity.doubleContainer());
    }

    static boolean isBlockCoordinateKeyString(String key, boolean isDouble) {
        if (key == null || key.isEmpty()) {
            return false;
        }
        int len = key.length();
        int prefixStart = 0;
        if (isDouble) {
            if (!key.startsWith("double:")) {
                return false;
            }
            prefixStart = 7;
        }
        int lastColon = key.lastIndexOf(':');
        if (lastColon <= prefixStart || lastColon + 1 >= len) {
            return false;
        }
        // Validate namespace[:path] segment in [prefixStart, lastColon): matches ^[^:+]+(?::[^:+]+)?$
        int colonCount = 0;
        int midColon = -1;
        for (int i = prefixStart; i < lastColon; i++) {
            char ch = key.charAt(i);
            if (ch == '+') {
                return false;
            }
            if (ch == ':') {
                colonCount++;
                if (colonCount > 1) {
                    return false;
                }
                midColon = i;
            }
        }
        if (colonCount == 1 && (midColon == prefixStart || midColon + 1 == lastColon)) {
            return false;
        }
        int pos = parseCoordTripletEnd(key, lastColon + 1, len);
        if (pos < 0) {
            return false;
        }
        if (!isDouble) {
            return pos == len;
        }
        if (pos >= len || key.charAt(pos) != '+') {
            return false;
        }
        int endPos = parseCoordTripletEnd(key, pos + 1, len);
        return endPos == len;
    }

    private static int parseCoordTripletEnd(String s, int pos, int len) {
        pos = parseSignedDigitsEnd(s, pos, len);
        if (pos < 0 || pos >= len || s.charAt(pos) != ',') {
            return -1;
        }
        pos = parseSignedDigitsEnd(s, pos + 1, len);
        if (pos < 0 || pos >= len || s.charAt(pos) != ',') {
            return -1;
        }
        return parseSignedDigitsEnd(s, pos + 1, len);
    }

    private static int parseSignedDigitsEnd(String s, int pos, int len) {
        if (pos >= len) {
            return -1;
        }
        if (s.charAt(pos) == '-') {
            pos++;
            if (pos >= len) {
                return -1;
            }
        }
        int digitStart = pos;
        while (pos < len) {
            char ch = s.charAt(pos);
            if (ch < '0' || ch > '9') {
                break;
            }
            pos++;
        }
        return pos > digitStart ? pos : -1;
    }

    static boolean isUnopenedLootMarker(
            String rawUnknownLower, List<String> unsupportedReasons, ContainerIdentity identity) {
        if (!rawUnknownLower.isEmpty() && containsUnopenedLootToken(rawUnknownLower)) {
            return true;
        }
        for (int i = 0; i < unsupportedReasons.size(); i++) {
            String reason = unsupportedReasons.get(i);
            if (reason != null && !reason.isEmpty()
                    && containsUnopenedLootToken(reason.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        String typeLow = identity.containerType().toLowerCase(Locale.ROOT);
        if (typeLow.contains("unopened_loot") || typeLow.contains("loot_table")) {
            return true;
        }
        String label = identity.label();
        return !label.isEmpty() && label.toLowerCase(Locale.ROOT).contains("unopened_loot");
    }

    private static boolean containsUnopenedLootToken(String lower) {
        return lower.contains("unopened_loot")
                || lower.contains("loot_container_restricted")
                || lower.contains("loot_table");
    }

    private static boolean isUnauthorizedMarker(
            String rawUnknownLower, List<String> unsupportedReasons, ContainerIdentity identity) {
        if (!rawUnknownLower.isEmpty()
                && (rawUnknownLower.contains("unauthorized")
                        || rawUnknownLower.contains("unexplored")
                        || rawUnknownLower.contains("hidden_container")
                        || rawUnknownLower.contains("secret"))) {
            return true;
        }
        for (int i = 0; i < unsupportedReasons.size(); i++) {
            String reason = unsupportedReasons.get(i);
            if (reason != null && !reason.isEmpty()) {
                String low = reason.toLowerCase(Locale.ROOT);
                if (low.contains("unauthorized")
                        || low.contains("unexplored")
                        || low.contains("hidden_container")) {
                    return true;
                }
            }
        }
        String typeLow = identity.containerType().toLowerCase(Locale.ROOT);
        if (typeLow.contains("unexplored") || typeLow.contains("unauthorized")) {
            return true;
        }
        String label = identity.label();
        if (!label.isEmpty()) {
            String labelLow = label.toLowerCase(Locale.ROOT);
            return labelLow.contains("unexplored_structure") || labelLow.contains("unauthorized");
        }
        return false;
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
