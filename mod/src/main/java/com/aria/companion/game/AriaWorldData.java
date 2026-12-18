package com.aria.companion.game;

import com.aria.companion.protocol.PlanningCompanionId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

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

    private static final String TAG_SAVE_ID = "SaveId";
    private static final String TAG_OWNER_COMPANIONS = "OwnerCompanions";
    private static final String TAG_OWNER_MODES = "OwnerModes";
    private static final String TAG_OWNER_CHARACTERS = "OwnerCharacters";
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

    private final String saveId;
    private final Map<UUID, UUID> ownerToCompanion = new LinkedHashMap<>();
    private final Map<UUID, AriaCompanionMode> ownerModes = new LinkedHashMap<>();
    private final Map<UUID, PlanningCompanionId> ownerCharacters = new LinkedHashMap<>();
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
