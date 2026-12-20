package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Immutable server-thread game-context snapshot captured for a player turn.
 * Separates verified live player state from historical container observations and marks
 * unavailable sections explicitly via {@link EvidenceStatus}.
 */
public record TurnGameContextCapture(
        MainHandCaptureResult mainHand,
        ItemStackData offHandItem,
        List<ItemStackData> equipmentAndAccessories,
        List<ItemStackData> carriedInventory,
        EvidenceStatus carriedStatus,
        String targetKind,
        String targetId,
        String targetDisplayName,
        Integer targetBlockX,
        Integer targetBlockY,
        Integer targetBlockZ,
        ContainerIdentity targetContainerIdentity,
        ObservedContainerRecord openContainerNow,
        long capturedAtMs,
        String dimension,
        List<String> unknownFields,
        PerceivedObjectSnapshot heldItemPerception,
        PerceivedObjectSnapshot targetedObjectPerception,
        String currentBiomeId,
        String currentBiomeDisplayName,
        List<String> currentStructureNames,
        String timeOfDay,
        String weather,
        long gameTimeTicks,
        String companionMode,
        List<CompanionEquipmentEntry> companionEquipment) {

    public static final long TICKS_PER_WORLD_DAY = 24_000L;
    public static final int MAX_COMPANION_EQUIPMENT = 6;
    private static final int MAX_BIOME_DISPLAY_NAME_CHARS = 96;
    private static final int MAX_STRUCTURE_NAME_CHARS = 96;
    private static final int MAX_STRUCTURE_NAMES = 3;
    private static final int MAX_TIME_OR_WEATHER_CHARS = 32;
    private static final int MAX_COMPANION_MODE_CHARS = 24;
    private static final int MAX_EQUIPMENT_SLOT_CHARS = 16;
    private static final int MAX_EQUIPMENT_ITEM_ID_CHARS = 160;
    private static final int MAX_EQUIPMENT_DISPLAY_NAME_CHARS = 120;

    public record CompanionEquipmentEntry(
            String slot,
            String itemId,
            String displayName,
            int count,
            int durabilityRemaining,
            int maxDamage) {

        public CompanionEquipmentEntry {
            slot = InstalledModMetadata.sanitizeToken(slot, MAX_EQUIPMENT_SLOT_CHARS).toLowerCase(Locale.ROOT);
            itemId = InstalledModMetadata.sanitizeToken(itemId, MAX_EQUIPMENT_ITEM_ID_CHARS).toLowerCase(Locale.ROOT);
            displayName = InstalledModMetadata.sanitizeInline(displayName, MAX_EQUIPMENT_DISPLAY_NAME_CHARS);
            count = Math.max(1, count);
            maxDamage = Math.max(0, maxDamage);
            durabilityRemaining = maxDamage > 0 ? Math.clamp(durabilityRemaining, 0, maxDamage) : 0;
        }
    }

    public TurnGameContextCapture(
            MainHandCaptureResult mainHand,
            ItemStackData offHandItem,
            List<ItemStackData> equipmentAndAccessories,
            List<ItemStackData> carriedInventory,
            EvidenceStatus carriedStatus,
            String targetKind,
            String targetId,
            String targetDisplayName,
            Integer targetBlockX,
            Integer targetBlockY,
            Integer targetBlockZ,
            ContainerIdentity targetContainerIdentity,
            ObservedContainerRecord openContainerNow,
            long capturedAtMs,
            String dimension,
            List<String> unknownFields) {
        this(
                mainHand,
                offHandItem,
                equipmentAndAccessories,
                carriedInventory,
                carriedStatus,
                targetKind,
                targetId,
                targetDisplayName,
                targetBlockX,
                targetBlockY,
                targetBlockZ,
                targetContainerIdentity,
                openContainerNow,
                capturedAtMs,
                dimension,
                unknownFields,
                null,
                null,
                "");
    }

    public TurnGameContextCapture(
            MainHandCaptureResult mainHand,
            ItemStackData offHandItem,
            List<ItemStackData> equipmentAndAccessories,
            List<ItemStackData> carriedInventory,
            EvidenceStatus carriedStatus,
            String targetKind,
            String targetId,
            String targetDisplayName,
            Integer targetBlockX,
            Integer targetBlockY,
            Integer targetBlockZ,
            ContainerIdentity targetContainerIdentity,
            ObservedContainerRecord openContainerNow,
            long capturedAtMs,
            String dimension,
            List<String> unknownFields,
            PerceivedObjectSnapshot heldItemPerception,
            PerceivedObjectSnapshot targetedObjectPerception,
            String currentBiomeId) {
        this(
                mainHand,
                offHandItem,
                equipmentAndAccessories,
                carriedInventory,
                carriedStatus,
                targetKind,
                targetId,
                targetDisplayName,
                targetBlockX,
                targetBlockY,
                targetBlockZ,
                targetContainerIdentity,
                openContainerNow,
                capturedAtMs,
                dimension,
                unknownFields,
                heldItemPerception,
                targetedObjectPerception,
                currentBiomeId,
                "",
                List.of(),
                "",
                "",
                -1L,
                "");
    }

    public TurnGameContextCapture(
            MainHandCaptureResult mainHand,
            ItemStackData offHandItem,
            List<ItemStackData> equipmentAndAccessories,
            List<ItemStackData> carriedInventory,
            EvidenceStatus carriedStatus,
            String targetKind,
            String targetId,
            String targetDisplayName,
            Integer targetBlockX,
            Integer targetBlockY,
            Integer targetBlockZ,
            ContainerIdentity targetContainerIdentity,
            ObservedContainerRecord openContainerNow,
            long capturedAtMs,
            String dimension,
            List<String> unknownFields,
            PerceivedObjectSnapshot heldItemPerception,
            PerceivedObjectSnapshot targetedObjectPerception,
            String currentBiomeId,
            String currentBiomeDisplayName,
            List<String> currentStructureNames,
            String timeOfDay,
            String weather) {
        this(
                mainHand,
                offHandItem,
                equipmentAndAccessories,
                carriedInventory,
                carriedStatus,
                targetKind,
                targetId,
                targetDisplayName,
                targetBlockX,
                targetBlockY,
                targetBlockZ,
                targetContainerIdentity,
                openContainerNow,
                capturedAtMs,
                dimension,
                unknownFields,
                heldItemPerception,
                targetedObjectPerception,
                currentBiomeId,
                currentBiomeDisplayName,
                currentStructureNames,
                timeOfDay,
                weather,
                -1L,
                "");
    }

    public TurnGameContextCapture(
            MainHandCaptureResult mainHand,
            ItemStackData offHandItem,
            List<ItemStackData> equipmentAndAccessories,
            List<ItemStackData> carriedInventory,
            EvidenceStatus carriedStatus,
            String targetKind,
            String targetId,
            String targetDisplayName,
            Integer targetBlockX,
            Integer targetBlockY,
            Integer targetBlockZ,
            ContainerIdentity targetContainerIdentity,
            ObservedContainerRecord openContainerNow,
            long capturedAtMs,
            String dimension,
            List<String> unknownFields,
            PerceivedObjectSnapshot heldItemPerception,
            PerceivedObjectSnapshot targetedObjectPerception,
            String currentBiomeId,
            String currentBiomeDisplayName,
            List<String> currentStructureNames,
            String timeOfDay,
            String weather,
            long gameTimeTicks,
            String companionMode) {
        this(
                mainHand,
                offHandItem,
                equipmentAndAccessories,
                carriedInventory,
                carriedStatus,
                targetKind,
                targetId,
                targetDisplayName,
                targetBlockX,
                targetBlockY,
                targetBlockZ,
                targetContainerIdentity,
                openContainerNow,
                capturedAtMs,
                dimension,
                unknownFields,
                heldItemPerception,
                targetedObjectPerception,
                currentBiomeId,
                currentBiomeDisplayName,
                currentStructureNames,
                timeOfDay,
                weather,
                gameTimeTicks,
                companionMode,
                List.of());
    }

    public TurnGameContextCapture {
        mainHand = mainHand == null ? MainHandCaptureResult.unavailable("main_hand_null") : mainHand;
        equipmentAndAccessories = equipmentAndAccessories == null ? List.of() : List.copyOf(equipmentAndAccessories);
        carriedInventory = carriedInventory == null ? List.of() : List.copyOf(carriedInventory);
        carriedStatus = carriedStatus == null ? EvidenceStatus.UNKNOWN : carriedStatus;
        targetKind = (targetKind == null || targetKind.isBlank()) ? "none" : targetKind.trim();
        targetId = targetId == null ? "" : targetId.trim();
        targetDisplayName = targetDisplayName == null ? "" : targetDisplayName.trim();
        capturedAtMs = capturedAtMs <= 0L ? mainHand.capturedAtMs() : capturedAtMs;
        dimension = (dimension == null || dimension.isBlank()) ? mainHand.dimension() : dimension.trim();
        unknownFields = unknownFields == null ? List.of() : List.copyOf(unknownFields);
        currentBiomeId = currentBiomeId == null ? "" : currentBiomeId.trim();
        currentBiomeDisplayName = sanitizeLocationInline(currentBiomeDisplayName, MAX_BIOME_DISPLAY_NAME_CHARS);
        currentStructureNames = sanitizeStructureNames(currentStructureNames);
        timeOfDay = sanitizeLocationInline(timeOfDay, MAX_TIME_OR_WEATHER_CHARS);
        weather = sanitizeLocationInline(weather, MAX_TIME_OR_WEATHER_CHARS);
        gameTimeTicks = gameTimeTicks < 0L ? -1L : gameTimeTicks;
        companionMode = InstalledModMetadata.sanitizeToken(companionMode, MAX_COMPANION_MODE_CHARS)
                .toUpperCase(Locale.ROOT);
        companionEquipment = sanitizeCompanionEquipment(companionEquipment);
    }

    public long worldDay() {
        return gameTimeTicks < 0L ? -1L : gameTimeTicks / TICKS_PER_WORLD_DAY;
    }

    public TurnGameContextCapture withPerceptions(
            PerceivedObjectSnapshot heldItem,
            PerceivedObjectSnapshot targetedObject,
            String biomeId) {
        return new TurnGameContextCapture(
                mainHand,
                offHandItem,
                equipmentAndAccessories,
                carriedInventory,
                carriedStatus,
                targetKind,
                targetId,
                targetDisplayName,
                targetBlockX,
                targetBlockY,
                targetBlockZ,
                targetContainerIdentity,
                openContainerNow,
                capturedAtMs,
                dimension,
                unknownFields,
                heldItem,
                targetedObject,
                biomeId != null && !biomeId.isBlank() ? biomeId : currentBiomeId,
                currentBiomeDisplayName,
                currentStructureNames,
                timeOfDay,
                weather,
                gameTimeTicks,
                companionMode,
                companionEquipment);
    }

    public TurnGameContextCapture withLocationContext(
            String currentBiomeDisplayName,
            List<String> currentStructureNames,
            String timeOfDay,
            String weather) {
        return new TurnGameContextCapture(
                mainHand,
                offHandItem,
                equipmentAndAccessories,
                carriedInventory,
                carriedStatus,
                targetKind,
                targetId,
                targetDisplayName,
                targetBlockX,
                targetBlockY,
                targetBlockZ,
                targetContainerIdentity,
                openContainerNow,
                capturedAtMs,
                dimension,
                unknownFields,
                heldItemPerception,
                targetedObjectPerception,
                currentBiomeId,
                currentBiomeDisplayName,
                currentStructureNames,
                timeOfDay,
                weather,
                gameTimeTicks,
                companionMode,
                companionEquipment);
    }

    public TurnGameContextCapture withWorldClockAndMode(long nextGameTimeTicks, String nextCompanionMode) {
        return new TurnGameContextCapture(
                mainHand,
                offHandItem,
                equipmentAndAccessories,
                carriedInventory,
                carriedStatus,
                targetKind,
                targetId,
                targetDisplayName,
                targetBlockX,
                targetBlockY,
                targetBlockZ,
                targetContainerIdentity,
                openContainerNow,
                capturedAtMs,
                dimension,
                unknownFields,
                heldItemPerception,
                targetedObjectPerception,
                currentBiomeId,
                currentBiomeDisplayName,
                currentStructureNames,
                timeOfDay,
                weather,
                nextGameTimeTicks,
                nextCompanionMode,
                companionEquipment);
    }

    public TurnGameContextCapture withCompanionEquipment(List<CompanionEquipmentEntry> nextCompanionEquipment) {
        return new TurnGameContextCapture(
                mainHand,
                offHandItem,
                equipmentAndAccessories,
                carriedInventory,
                carriedStatus,
                targetKind,
                targetId,
                targetDisplayName,
                targetBlockX,
                targetBlockY,
                targetBlockZ,
                targetContainerIdentity,
                openContainerNow,
                capturedAtMs,
                dimension,
                unknownFields,
                heldItemPerception,
                targetedObjectPerception,
                currentBiomeId,
                currentBiomeDisplayName,
                currentStructureNames,
                timeOfDay,
                weather,
                gameTimeTicks,
                companionMode,
                nextCompanionEquipment);
    }

    private static List<CompanionEquipmentEntry> sanitizeCompanionEquipment(List<CompanionEquipmentEntry> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<CompanionEquipmentEntry> out = new ArrayList<>(Math.min(raw.size(), MAX_COMPANION_EQUIPMENT));
        for (CompanionEquipmentEntry entry : raw) {
            if (entry == null || entry.slot().isEmpty() || entry.itemId().isEmpty()
                    || "minecraft:air".equals(entry.itemId())) {
                continue;
            }
            out.add(entry);
            if (out.size() >= MAX_COMPANION_EQUIPMENT) {
                break;
            }
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    private static List<String> sanitizeStructureNames(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Set<String> deduped = new LinkedHashSet<>();
        for (String entry : raw) {
            String clean = sanitizeLocationInline(entry, MAX_STRUCTURE_NAME_CHARS);
            if (!clean.isEmpty()) {
                deduped.add(clean);
                if (deduped.size() >= MAX_STRUCTURE_NAMES) {
                    break;
                }
            }
        }
        return deduped.isEmpty() ? List.of() : List.copyOf(deduped);
    }

    private static String sanitizeLocationInline(String raw, int maxLen) {
        if (raw == null || raw.isEmpty() || maxLen <= 0) {
            return "";
        }
        StringBuilder filtered = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if ((ch >= 0x202A && ch <= 0x202E) || (ch >= 0x2066 && ch <= 0x2069)) {
                continue;
            }
            filtered.append(ch);
        }
        return InstalledModMetadata.sanitizeInline(filtered.toString(), maxLen);
    }

    public static TurnGameContextCapture fromMainHand(MainHandCaptureResult mainHand) {
        MainHandCaptureResult safe = mainHand == null ? MainHandCaptureResult.unavailable("main_hand_null") : mainHand;
        List<String> unknowns = safe.unknownFields().isEmpty()
                ? List.of("carried_inventory_not_captured")
                : safe.unknownFields();
        return new TurnGameContextCapture(
                safe,
                null,
                List.of(),
                List.of(),
                EvidenceStatus.UNKNOWN,
                "none",
                "",
                "",
                null,
                null,
                null,
                null,
                null,
                safe.capturedAtMs(),
                safe.dimension(),
                unknowns);
    }
}
