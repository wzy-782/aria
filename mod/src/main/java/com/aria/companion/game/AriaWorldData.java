package com.aria.companion.game;

import com.aria.companion.protocol.PlanningCompanionId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Per-save persistent world identity and companion registry stored in Overworld SavedData
 * under key "aria_world_identity".
 *
 * Persists:
 * - Stable UUID save_id (NEVER derived from display name, world seed, or dimension)
 * - Owner UUID -> canonical Companion UUID map for duplicate prevention
 * - Owner UUID -> AriaCompanionMode across reloads/restarts
 * - Owner UUID -> active PlanningCompanionId across reloads/restarts
 * - Location bookmarks saved by players
 */
public final class AriaWorldData extends SavedData {
    public static final String DATA_NAME = "aria_world_identity";
    public static final int MAX_BOOKMARKS = 64;
    public static final List<EquipmentSlot> COMPANION_EQUIPMENT_SLOTS = List.of(
            EquipmentSlot.HEAD,
            EquipmentSlot.CHEST,
            EquipmentSlot.LEGS,
            EquipmentSlot.FEET,
            EquipmentSlot.MAINHAND,
            EquipmentSlot.OFFHAND);

    private static final Logger LOGGER = LoggerFactory.getLogger(AriaWorldData.class);

    private static final String TAG_SAVE_ID = "SaveId";
    private static final String TAG_OWNER_COMPANIONS = "OwnerCompanions";
    private static final String TAG_OWNER_MODES = "OwnerModes";
    private static final String TAG_OWNER_CHARACTERS = "OwnerCharacters";
    private static final String TAG_COMPANION_EQUIPMENT = "CompanionEquipment";
    private static final String TAG_BOOKMARKS = "Bookmarks";

    public record LocationBookmark(
            String id,
            UUID ownerUuid,
            String label,
            String dimension,
            double x,
            double y,
            double z,
            long createdAtMs) {}

    public record DuplicateResolution(Optional<UUID> canonicalUuid, List<UUID> duplicatesToDiscard) {}

    private record EquipmentKey(UUID ownerUuid, PlanningCompanionId character) {}

    private final String saveId;
    private final Map<UUID, UUID> ownerToCompanion = new LinkedHashMap<>();
    private final Map<UUID, AriaCompanionMode> ownerModes = new LinkedHashMap<>();
    private final Map<UUID, PlanningCompanionId> ownerCharacters = new LinkedHashMap<>();
    private final Map<EquipmentKey, EnumMap<EquipmentSlot, ItemStack>> companionEquipment = new LinkedHashMap<>();
    private final List<LocationBookmark> bookmarks = new ArrayList<>();

    public AriaWorldData() {
        this("save-" + UUID.randomUUID());
        setDirty();
    }

    private AriaWorldData(String saveId) {
        this.saveId = (saveId == null || saveId.isBlank()) ? "save-" + UUID.randomUUID() : saveId;
    }

    public static Factory<AriaWorldData> factory() {
        return new Factory<>(AriaWorldData::new, AriaWorldData::load);
    }

    public static AriaWorldData get(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        return server.overworld().getDataStorage().computeIfAbsent(factory(), DATA_NAME);
    }

    public static AriaWorldData load(CompoundTag tag, HolderLookup.Provider registries) {
        String persistedSaveId = tag.getString(TAG_SAVE_ID);
        boolean generatedFresh = persistedSaveId == null || persistedSaveId.isBlank();
        AriaWorldData data = new AriaWorldData(generatedFresh ? "save-" + UUID.randomUUID() : persistedSaveId);

        if (tag.contains(TAG_OWNER_COMPANIONS, Tag.TAG_LIST)) {
            ListTag list = tag.getList(TAG_OWNER_COMPANIONS, Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag entry = list.getCompound(i);
                if (entry.hasUUID("OwnerUUID") && entry.hasUUID("CompanionUUID")) {
                    data.ownerToCompanion.put(entry.getUUID("OwnerUUID"), entry.getUUID("CompanionUUID"));
                }
            }
        }

        if (tag.contains(TAG_OWNER_MODES, Tag.TAG_LIST)) {
            ListTag list = tag.getList(TAG_OWNER_MODES, Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag entry = list.getCompound(i);
                if (entry.hasUUID("OwnerUUID")) {
                    data.ownerModes.put(
                            entry.getUUID("OwnerUUID"),
                            AriaCompanionMode.fromWireName(entry.getString("Mode")));
                }
            }
        }

        if (tag.contains(TAG_OWNER_CHARACTERS, Tag.TAG_LIST)) {
            ListTag list = tag.getList(TAG_OWNER_CHARACTERS, Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag entry = list.getCompound(i);
                if (entry.hasUUID("OwnerUUID")) {
                    data.ownerCharacters.put(
                            entry.getUUID("OwnerUUID"),
                            PlanningCompanionId.fromId(entry.getString("Character")));
                }
            }
        }

        if (registries != null && tag.contains(TAG_COMPANION_EQUIPMENT, Tag.TAG_LIST)) {
            ListTag list = tag.getList(TAG_COMPANION_EQUIPMENT, Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag entry = list.getCompound(i);
                if (!entry.hasUUID("OwnerUUID") || !entry.contains("Slots", Tag.TAG_COMPOUND)) {
                    continue;
                }
                // Parse strictly so a corrupt character id never overwrites Aria's equipment row.
                PlanningCompanionId character = parseStrictCharacter(entry.getString("Character"));
                if (character == null) {
                    LOGGER.warn("Skipping companion equipment row with unknown character '{}'", entry.getString("Character"));
                    continue;
                }
                CompoundTag slotsTag = entry.getCompound("Slots");
                EnumMap<EquipmentSlot, ItemStack> parsedSlots = new EnumMap<>(EquipmentSlot.class);
                for (EquipmentSlot slot : COMPANION_EQUIPMENT_SLOTS) {
                    String slotName = slot.getName();
                    if (!slotsTag.contains(slotName, Tag.TAG_COMPOUND)) {
                        continue;
                    }
                    CompoundTag itemTag = slotsTag.getCompound(slotName);
                    if (itemTag.isEmpty()) {
                        continue;
                    }
                    try {
                        ItemStack.parse(registries, itemTag)
                                .filter(stack -> !stack.isEmpty())
                                .ifPresent(stack -> parsedSlots.put(slot, stack.copy()));
                    } catch (RuntimeException ex) {
                        LOGGER.warn("Skipping corrupt companion equipment item in slot '{}': {}", slotName, ex.getMessage());
                    }
                }
                if (!parsedSlots.isEmpty()) {
                    data.companionEquipment.put(new EquipmentKey(entry.getUUID("OwnerUUID"), character), parsedSlots);
                }
            }
        }

        if (tag.contains(TAG_BOOKMARKS, Tag.TAG_LIST)) {
            ListTag list = tag.getList(TAG_BOOKMARKS, Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size() && data.bookmarks.size() < MAX_BOOKMARKS; i++) {
                CompoundTag entry = list.getCompound(i);
                if (!entry.hasUUID("OwnerUUID")) {
                    continue;
                }
                String id = entry.getString("Id");
                String label = entry.getString("Label");
                String dimension = entry.getString("Dimension");
                if (label.isBlank()) {
                    continue;
                }
                data.bookmarks.add(new LocationBookmark(
                        id.isBlank() ? "bm-" + UUID.randomUUID() : id,
                        entry.getUUID("OwnerUUID"),
                        label,
                        dimension.isBlank() ? "minecraft:overworld" : dimension,
                        entry.getDouble("X"),
                        entry.getDouble("Y"),
                        entry.getDouble("Z"),
                        entry.getLong("CreatedAtMs")));
            }
        }

        if (generatedFresh) {
            data.setDirty();
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putString(TAG_SAVE_ID, saveId);

        ListTag companionList = new ListTag();
        for (Map.Entry<UUID, UUID> entry : ownerToCompanion.entrySet()) {
            CompoundTag row = new CompoundTag();
            row.putUUID("OwnerUUID", entry.getKey());
            row.putUUID("CompanionUUID", entry.getValue());
            companionList.add(row);
        }
        tag.put(TAG_OWNER_COMPANIONS, companionList);

        ListTag modeList = new ListTag();
        for (Map.Entry<UUID, AriaCompanionMode> entry : ownerModes.entrySet()) {
            CompoundTag row = new CompoundTag();
            row.putUUID("OwnerUUID", entry.getKey());
            row.putString("Mode", entry.getValue().wireName());
            modeList.add(row);
        }
        tag.put(TAG_OWNER_MODES, modeList);

        ListTag characterList = new ListTag();
        for (Map.Entry<UUID, PlanningCompanionId> entry : ownerCharacters.entrySet()) {
            CompoundTag row = new CompoundTag();
            row.putUUID("OwnerUUID", entry.getKey());
            row.putString("Character", entry.getValue().id());
            characterList.add(row);
        }
        tag.put(TAG_OWNER_CHARACTERS, characterList);

        if (registries != null && !companionEquipment.isEmpty()) {
            ListTag equipmentList = new ListTag();
            for (Map.Entry<EquipmentKey, EnumMap<EquipmentSlot, ItemStack>> entry : companionEquipment.entrySet()) {
                CompoundTag slotsTag = new CompoundTag();
                for (EquipmentSlot slot : COMPANION_EQUIPMENT_SLOTS) {
                    ItemStack stack = entry.getValue().get(slot);
                    if (stack == null || stack.isEmpty()) {
                        continue;
                    }
                    try {
                        slotsTag.put(slot.getName(), stack.save(registries));
                    } catch (RuntimeException ex) {
                        LOGGER.warn("Failed to encode companion equipment slot '{}': {}", slot.getName(), ex.getMessage());
                    }
                }
                if (slotsTag.isEmpty()) {
                    continue;
                }
                CompoundTag row = new CompoundTag();
                row.putUUID("OwnerUUID", entry.getKey().ownerUuid());
                row.putString("Character", entry.getKey().character().id());
                row.put("Slots", slotsTag);
                equipmentList.add(row);
            }
            if (!equipmentList.isEmpty()) {
                tag.put(TAG_COMPANION_EQUIPMENT, equipmentList);
            }
        }

        ListTag bookmarkList = new ListTag();
        for (LocationBookmark bm : bookmarks) {
            CompoundTag row = new CompoundTag();
            row.putString("Id", bm.id());
            row.putUUID("OwnerUUID", bm.ownerUuid());
            row.putString("Label", bm.label());
            row.putString("Dimension", bm.dimension());
            row.putDouble("X", bm.x());
            row.putDouble("Y", bm.y());
            row.putDouble("Z", bm.z());
            row.putLong("CreatedAtMs", bm.createdAtMs());
            bookmarkList.add(row);
        }
        tag.put(TAG_BOOKMARKS, bookmarkList);
        return tag;
    }

    public String getSaveId() {
        return saveId;
    }

    public Optional<UUID> getCompanionUuid(UUID ownerUuid) {
        if (ownerUuid == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(ownerToCompanion.get(ownerUuid));
    }

    public void setCompanionUuid(UUID ownerUuid, UUID companionUuid) {
        Objects.requireNonNull(ownerUuid, "ownerUuid");
        Objects.requireNonNull(companionUuid, "companionUuid");
        UUID prev = ownerToCompanion.put(ownerUuid, companionUuid);
        if (!companionUuid.equals(prev)) {
            setDirty();
        }
    }

    public void clearCompanionUuid(UUID ownerUuid) {
        if (ownerUuid != null && ownerToCompanion.remove(ownerUuid) != null) {
            setDirty();
        }
    }

    /**
     * Resolves duplicate companions for a given owner: prefers the registered canonical UUID if present
     * among live candidates, otherwise promotes the first candidate and marks all others for removal.
     */
    public DuplicateResolution resolveDuplicates(UUID ownerUuid, List<UUID> liveCompanionUuids) {
        Objects.requireNonNull(ownerUuid, "ownerUuid");
        if (liveCompanionUuids == null || liveCompanionUuids.isEmpty()) {
            return new DuplicateResolution(Optional.empty(), List.of());
        }
        UUID registered = ownerToCompanion.get(ownerUuid);
        UUID canonical = null;
        if (registered != null && liveCompanionUuids.contains(registered)) {
            canonical = registered;
        } else {
            canonical = liveCompanionUuids.get(0);
            setCompanionUuid(ownerUuid, canonical);
        }

        List<UUID> extras = new ArrayList<>();
        for (UUID candidate : liveCompanionUuids) {
            if (!canonical.equals(candidate) && !extras.contains(candidate)) {
                extras.add(candidate);
            }
        }
        return new DuplicateResolution(Optional.of(canonical), Collections.unmodifiableList(extras));
    }

    public AriaCompanionMode getCompanionMode(UUID ownerUuid) {
        if (ownerUuid == null) {
            return AriaCompanionMode.IDLE;
        }
        return ownerModes.getOrDefault(ownerUuid, AriaCompanionMode.IDLE);
    }

    public void setCompanionMode(UUID ownerUuid, AriaCompanionMode mode) {
        Objects.requireNonNull(ownerUuid, "ownerUuid");
        AriaCompanionMode safeMode = mode == null ? AriaCompanionMode.IDLE : mode;
        AriaCompanionMode prev = ownerModes.put(ownerUuid, safeMode);
        if (prev != safeMode) {
            setDirty();
        }
    }

    public PlanningCompanionId getActiveCharacter(UUID ownerUuid) {
        if (ownerUuid == null) {
            return PlanningCompanionId.ARIA;
        }
        return ownerCharacters.getOrDefault(ownerUuid, PlanningCompanionId.ARIA);
    }

    public void setActiveCharacter(UUID ownerUuid, PlanningCompanionId character) {
        Objects.requireNonNull(ownerUuid, "ownerUuid");
        PlanningCompanionId safeCharacter = character == null ? PlanningCompanionId.ARIA : character;
        PlanningCompanionId prev = ownerCharacters.put(ownerUuid, safeCharacter);
        if (prev != safeCharacter) {
            setDirty();
        }
    }

    public static boolean isCompanionEquipmentSlot(EquipmentSlot slot) {
        return slot != null && slot != EquipmentSlot.BODY;
    }

    public boolean hasCompanionEquipment(UUID ownerUuid, PlanningCompanionId character) {
        if (ownerUuid == null) {
            return false;
        }
        PlanningCompanionId safeCharacter = character == null ? PlanningCompanionId.ARIA : character;
        EnumMap<EquipmentSlot, ItemStack> row = companionEquipment.get(new EquipmentKey(ownerUuid, safeCharacter));
        return row != null && !row.isEmpty();
    }

    public Map<EquipmentSlot, ItemStack> getCompanionEquipment(UUID ownerUuid, PlanningCompanionId character) {
        EnumMap<EquipmentSlot, ItemStack> result = new EnumMap<>(EquipmentSlot.class);
        for (EquipmentSlot slot : COMPANION_EQUIPMENT_SLOTS) {
            result.put(slot, ItemStack.EMPTY);
        }
        if (ownerUuid == null) {
            return result;
        }
        PlanningCompanionId safeCharacter = character == null ? PlanningCompanionId.ARIA : character;
        EnumMap<EquipmentSlot, ItemStack> stored = companionEquipment.get(new EquipmentKey(ownerUuid, safeCharacter));
        if (stored == null) {
            return result;
        }
        for (EquipmentSlot slot : COMPANION_EQUIPMENT_SLOTS) {
            ItemStack stack = stored.get(slot);
            if (stack != null && !stack.isEmpty()) {
                result.put(slot, stack.copy());
            }
        }
        return result;
    }

    public ItemStack getCompanionEquipmentSlot(UUID ownerUuid, PlanningCompanionId character, EquipmentSlot slot) {
        if (ownerUuid == null || !isCompanionEquipmentSlot(slot)) {
            return ItemStack.EMPTY;
        }
        PlanningCompanionId safeCharacter = character == null ? PlanningCompanionId.ARIA : character;
        EnumMap<EquipmentSlot, ItemStack> stored = companionEquipment.get(new EquipmentKey(ownerUuid, safeCharacter));
        if (stored == null) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = stored.get(slot);
        return (stack == null || stack.isEmpty()) ? ItemStack.EMPTY : stack.copy();
    }

    public void setCompanionEquipment(
            UUID ownerUuid, PlanningCompanionId character, Map<EquipmentSlot, ItemStack> slots) {
        Objects.requireNonNull(ownerUuid, "ownerUuid");
        PlanningCompanionId safeCharacter = character == null ? PlanningCompanionId.ARIA : character;
        EquipmentKey key = new EquipmentKey(ownerUuid, safeCharacter);
        EnumMap<EquipmentSlot, ItemStack> normalized = new EnumMap<>(EquipmentSlot.class);
        if (slots != null) {
            for (EquipmentSlot slot : COMPANION_EQUIPMENT_SLOTS) {
                ItemStack stack = slots.get(slot);
                if (stack != null && !stack.isEmpty()) {
                    normalized.put(slot, stack.copy());
                }
            }
        }
        EnumMap<EquipmentSlot, ItemStack> existing = companionEquipment.get(key);
        if (normalized.isEmpty()) {
            if (companionEquipment.remove(key) != null) {
                setDirty();
            }
            return;
        }
        if (equipmentRowsMatch(existing, normalized)) {
            return;
        }
        companionEquipment.put(key, normalized);
        setDirty();
    }

    public void setCompanionEquipmentSlot(
            UUID ownerUuid, PlanningCompanionId character, EquipmentSlot slot, ItemStack stack) {
        Objects.requireNonNull(ownerUuid, "ownerUuid");
        if (!isCompanionEquipmentSlot(slot)) {
            return;
        }
        PlanningCompanionId safeCharacter = character == null ? PlanningCompanionId.ARIA : character;
        EquipmentKey key = new EquipmentKey(ownerUuid, safeCharacter);
        ItemStack incoming = (stack == null || stack.isEmpty()) ? ItemStack.EMPTY : stack;
        EnumMap<EquipmentSlot, ItemStack> existing = companionEquipment.get(key);
        ItemStack current = existing != null ? existing.getOrDefault(slot, ItemStack.EMPTY) : ItemStack.EMPTY;
        if (ItemStack.matches(current, incoming)) {
            return;
        }
        if (incoming.isEmpty()) {
            if (existing != null && existing.remove(slot) != null) {
                if (existing.isEmpty()) {
                    companionEquipment.remove(key);
                }
                setDirty();
            }
            return;
        }
        if (existing == null) {
            existing = new EnumMap<>(EquipmentSlot.class);
            companionEquipment.put(key, existing);
        }
        existing.put(slot, incoming.copy());
        setDirty();
    }

    private static boolean equipmentRowsMatch(
            EnumMap<EquipmentSlot, ItemStack> left, EnumMap<EquipmentSlot, ItemStack> right) {
        if (left == null || left.size() != right.size()) {
            return false;
        }
        for (EquipmentSlot slot : COMPANION_EQUIPMENT_SLOTS) {
            ItemStack a = left.getOrDefault(slot, ItemStack.EMPTY);
            ItemStack b = right.getOrDefault(slot, ItemStack.EMPTY);
            if (!ItemStack.matches(a, b)) {
                return false;
            }
        }
        return true;
    }

    private static PlanningCompanionId parseStrictCharacter(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        for (PlanningCompanionId value : PlanningCompanionId.values()) {
            if (value.id().equals(norm)) {
                return value;
            }
        }
        return null;
    }

    public LocationBookmark addBookmark(
            UUID ownerUuid, String label, String dimension, double x, double y, double z, long nowMs) {
        Objects.requireNonNull(ownerUuid, "ownerUuid");
        String cleanLabel = label == null ? "" : label.trim();
        if (cleanLabel.isEmpty()) {
            throw new IllegalArgumentException("Bookmark label must not be blank");
        }
        if (cleanLabel.length() > 120) {
            cleanLabel = cleanLabel.substring(0, 120);
        }
        String safeDim = (dimension == null || dimension.isBlank()) ? "minecraft:overworld" : dimension;

        // Replace existing bookmark with same owner + case-insensitive label to avoid unbounded duplicates.
        String matchLabel = cleanLabel;
        bookmarks.removeIf(b -> b.ownerUuid().equals(ownerUuid) && b.label().equalsIgnoreCase(matchLabel));
        while (bookmarks.size() >= MAX_BOOKMARKS) {
            bookmarks.remove(0);
        }

        LocationBookmark created = new LocationBookmark(
                "bm-" + UUID.randomUUID(), ownerUuid, cleanLabel, safeDim, x, y, z, nowMs);
        bookmarks.add(created);
        setDirty();
        return created;
    }

    public List<LocationBookmark> getBookmarksForOwner(UUID ownerUuid) {
        if (ownerUuid == null) {
            return List.of();
        }
        List<LocationBookmark> result = new ArrayList<>();
        for (LocationBookmark bm : bookmarks) {
            if (ownerUuid.equals(bm.ownerUuid())) {
                result.add(bm);
            }
        }
        return Collections.unmodifiableList(result);
    }

    public List<LocationBookmark> getAllBookmarks() {
        return Collections.unmodifiableList(bookmarks);
    }
}
