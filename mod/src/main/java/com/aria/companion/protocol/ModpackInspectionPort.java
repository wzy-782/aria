package com.aria.companion.protocol;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Bounded, strictly read-only inspection contracts for installed modpack metadata, registered
 * dimensions and entities, runtime item mechanics, owning-mod public datapack JSON, and
 * non-executing bytecode behavior summaries.
 *
 * <p>Security invariants:
 * <ul>
 *   <li>Never exposes arbitrary filesystem paths, player saves, world configs, unopened loot
 *       containers, credentials, or {@code aria}'s own internals.</li>
 *   <li>All returned text from mod datapack JSON, tooltips, and bytecode is untrusted data and
 *       must never be executed as commands or override {@code LOCAL_RUNTIME_WINS}.</li>
 * </ul>
 */
public interface ModpackInspectionPort {

    int MAX_PAGE_LIMIT = 100;
    int MAX_DATA_READ_CHARS = 6_000;
    int MAX_BEHAVIOR_CHARS = 6_000;

    record Page<T>(List<T> items, int totalMatched, int offset, int limit, boolean hasMore, boolean scanTruncated) {
        public Page(List<T> items, int totalMatched, int offset, int limit, boolean hasMore) {
            this(items, totalMatched, offset, limit, hasMore, false);
        }

        public Page {
            items = items == null ? List.of() : List.copyOf(items);
            offset = Math.max(0, offset);
            limit = Math.max(1, Math.min(MAX_PAGE_LIMIT, limit <= 0 ? 20 : limit));
            totalMatched = Math.max(items.size(), totalMatched);
        }

        public static <T> Page<T> empty(int offset, int limit) {
            return new Page<>(List.of(), 0, offset, limit, false, false);
        }

        public static <T> Page<T> slice(List<T> all, int offset, int limit) {
            return slice(all, offset, limit, false);
        }

        public static <T> Page<T> slice(List<T> all, int offset, int limit, boolean scanTruncated) {
            int safeOffset = Math.max(0, offset);
            int safeLimit = Math.max(1, Math.min(MAX_PAGE_LIMIT, limit <= 0 ? 20 : limit));
            if (all == null || all.isEmpty()) {
                return new Page<>(List.of(), 0, safeOffset, safeLimit, false, scanTruncated);
            }
            int total = all.size();
            if (safeOffset >= total) {
                return new Page<>(List.of(), total, safeOffset, safeLimit, false, scanTruncated);
            }
            int end = (int) Math.min(total, (long) safeOffset + safeLimit);
            return new Page<>(all.subList(safeOffset, end), total, safeOffset, safeLimit, end < total, scanTruncated);
        }
    }

    /** Public modpack name/version detected strictly from fixed allowlisted manifest files. */
    record ModpackIdentity(String name, String version, String source) {
        public static final ModpackIdentity EMPTY = new ModpackIdentity("", "", "");

        public ModpackIdentity {
            name = InstalledModMetadata.sanitizeInline(name, 120);
            version = InstalledModMetadata.sanitizeInline(version, 64);
            source = InstalledModMetadata.sanitizeInline(source, 48);
        }

        public boolean isPresent() {
            return !name.isEmpty();
        }
    }

    record ModSummary(
            String modId,
            String displayName,
            String version,
            String description,
            int itemCount,
            int blockCount,
            int entityCount,
            int dimensionCount,
            int recipeCount,
            boolean contentMod) {

        public ModSummary {
            modId = InstalledModMetadata.sanitizeToken(modId, 80).toLowerCase(Locale.ROOT);
            displayName = InstalledModMetadata.sanitizeInline(displayName, 120);
            version = InstalledModMetadata.sanitizeInline(version, 64);
            description = InstalledModMetadata.sanitizeInline(description, 200);
            itemCount = Math.max(0, itemCount);
            blockCount = Math.max(0, blockCount);
            entityCount = Math.max(0, entityCount);
            dimensionCount = Math.max(0, dimensionCount);
            recipeCount = Math.max(0, recipeCount);
        }

        public int contentScore() {
            return dimensionCount * 100 + entityCount * 12 + itemCount * 2 + blockCount + recipeCount;
        }
    }

    /** Public registered dimension entry. Registered does not imply unlocked or portal-verified. */
    record DimensionInfo(
            String dimensionId,
            String namespace,
            String displayName,
            boolean hasSkyLight,
            boolean ultrawarm,
            boolean natural,
            boolean bedWorks,
            int minY,
            int logicalHeight) {

        public DimensionInfo {
            dimensionId = InstalledModMetadata.sanitizeToken(dimensionId, 160).toLowerCase(Locale.ROOT);
            String parsedNs = "";
            int colon = dimensionId.indexOf(':');
            if (colon > 0) {
                parsedNs = dimensionId.substring(0, colon);
            }
            namespace = (namespace == null || namespace.isBlank())
                    ? parsedNs
                    : InstalledModMetadata.sanitizeToken(namespace, 80).toLowerCase(Locale.ROOT);
            displayName = InstalledModMetadata.sanitizeInline(displayName, 120);
            logicalHeight = Math.max(0, logicalHeight);
        }
    }

    /** Public registered entity type metadata and default attributes (no live world instances). */
    record EntityInfo(
            String entityId,
            String namespace,
            String displayName,
            String category,
            boolean summonable,
            boolean fireImmune,
            double width,
            double height,
            Double maxHealth,
            Double attackDamage,
            Double movementSpeed,
            Double armor,
            List<String> tags) {

        public EntityInfo {
            entityId = InstalledModMetadata.sanitizeToken(entityId, 160).toLowerCase(Locale.ROOT);
            String parsedNs = "";
            int colon = entityId.indexOf(':');
            if (colon > 0) {
                parsedNs = entityId.substring(0, colon);
            }
            namespace = (namespace == null || namespace.isBlank())
                    ? parsedNs
                    : InstalledModMetadata.sanitizeToken(namespace, 80).toLowerCase(Locale.ROOT);
            displayName = InstalledModMetadata.sanitizeInline(displayName, 120);
            category = InstalledModMetadata.sanitizeToken(category, 40).toUpperCase(Locale.ROOT);
            width = Double.isFinite(width) && width >= 0.0 ? width : 0.0;
            height = Double.isFinite(height) && height >= 0.0 ? height : 0.0;
            maxHealth = finiteOrNull(maxHealth);
            attackDamage = finiteOrNull(attackDamage);
            movementSpeed = finiteOrNull(movementSpeed);
            armor = finiteOrNull(armor);
            tags = sanitizeList(tags, 32, 120);
        }
    }

    record ModpackOverview(
            ModpackIdentity pack,
            String minecraftVersion,
            String loader,
            int totalMods,
            int contentModCount,
            int libraryModCount,
            int totalItems,
            int totalEntities,
            int totalRecipes,
            List<DimensionInfo> dimensions,
            List<ModSummary> topContentMods,
            boolean indexReady) {

        public static final ModpackOverview EMPTY = new ModpackOverview(
                ModpackIdentity.EMPTY, "", "", 0, 0, 0, 0, 0, 0, List.of(), List.of(), false);

        public ModpackOverview {
            pack = pack == null ? ModpackIdentity.EMPTY : pack;
            minecraftVersion = InstalledModMetadata.sanitizeInline(minecraftVersion, 40);
            loader = InstalledModMetadata.sanitizeInline(loader, 40).toLowerCase(Locale.ROOT);
            totalMods = Math.max(0, totalMods);
            contentModCount = Math.max(0, contentModCount);
            libraryModCount = Math.max(0, libraryModCount);
            totalItems = Math.max(0, totalItems);
            totalEntities = Math.max(0, totalEntities);
            totalRecipes = Math.max(0, totalRecipes);
            dimensions = dimensions == null ? List.of() : List.copyOf(dimensions);
            topContentMods = topContentMods == null ? List.of() : List.copyOf(topContentMods);
        }
    }

    /** Runtime mechanics captured from a registered item's public API and default ItemStack. */
    record ItemMechanics(
            String itemId,
            String displayName,
            String modId,
            String modName,
            String itemClass,
            int maxStackSize,
            int maxDamage,
            String rarity,
            boolean fireResistant,
            String equipSlot,
            String animalArmorBodyType,
            Integer armorDefense,
            Float armorToughness,
            Float knockbackResistance,
            String toolTier,
            Float tierSpeed,
            Integer enchantability,
            Map<String, Float> miningSpeeds,
            Map<String, Boolean> correctToolForDrops,
            List<String> repairItems,
            boolean repairScanPartial,
            Integer foodNutrition,
            Float foodSaturation,
            boolean foodAlwaysEdible,
            List<String> foodEffects,
            List<String> attributeModifiers,
            List<String> potionEffects,
            List<String> tooltips,
            List<String> tags,
            List<String> notes) {

        public ItemMechanics {
            itemId = InstalledModMetadata.sanitizeToken(itemId, 160).toLowerCase(Locale.ROOT);
            displayName = InstalledModMetadata.sanitizeInline(displayName, 120);
            modId = InstalledModMetadata.sanitizeToken(modId, 80).toLowerCase(Locale.ROOT);
            modName = InstalledModMetadata.sanitizeInline(modName, 120);
            itemClass = InstalledModMetadata.sanitizeInline(itemClass, 160);
            maxStackSize = Math.max(0, maxStackSize);
            maxDamage = Math.max(0, maxDamage);
            rarity = InstalledModMetadata.sanitizeToken(rarity, 32).toUpperCase(Locale.ROOT);
            equipSlot = InstalledModMetadata.sanitizeToken(equipSlot, 32).toLowerCase(Locale.ROOT);
            animalArmorBodyType = InstalledModMetadata.sanitizeToken(animalArmorBodyType, 40).toUpperCase(Locale.ROOT);
            armorToughness = finiteOrNull(armorToughness);
            knockbackResistance = finiteOrNull(knockbackResistance);
            toolTier = InstalledModMetadata.sanitizeInline(toolTier, 80);
            tierSpeed = finiteOrNull(tierSpeed);
            miningSpeeds = freezeFloatMap(miningSpeeds, 16);
            correctToolForDrops = freezeBoolMap(correctToolForDrops, 16);
            repairItems = sanitizeList(repairItems, 24, 160);
            foodSaturation = finiteOrNull(foodSaturation);
            foodEffects = sanitizeList(foodEffects, 12, 120);
            attributeModifiers = sanitizeList(attributeModifiers, 24, 160);
            potionEffects = sanitizeList(potionEffects, 12, 120);
            tooltips = sanitizeList(tooltips, 16, 240);
            tags = sanitizeList(tags, 48, 120);
            notes = sanitizeList(notes, 12, 200);
        }
    }

    record ModDataEntry(String modId, String path, long sizeBytes) {
        public ModDataEntry {
            modId = InstalledModMetadata.sanitizeToken(modId, 80).toLowerCase(Locale.ROOT);
            path = InstalledModMetadata.sanitizeInline(path, 240);
            sizeBytes = Math.max(0L, sizeBytes);
        }
    }

    record ModDataRead(
            boolean found,
            String modId,
            String path,
            String content,
            int offset,
            int totalChars,
            boolean hasMore,
            String statusCode,
            String reason) {

        public ModDataRead {
            modId = InstalledModMetadata.sanitizeToken(modId, 80).toLowerCase(Locale.ROOT);
            path = InstalledModMetadata.sanitizeInline(path, 240);
            if (content != null && content.length() > MAX_DATA_READ_CHARS) {
                hasMore = true;
            }
            content = boundText(content, MAX_DATA_READ_CHARS);
            offset = Math.max(0, offset);
            totalChars = Math.max(0, totalChars);
            statusCode = (statusCode == null || statusCode.isBlank())
                    ? (found ? "OK" : "NOT_FOUND")
                    : InstalledModMetadata.sanitizeToken(statusCode, 48).toUpperCase(Locale.ROOT);
            reason = InstalledModMetadata.sanitizeInline(reason, 200);
        }

        public static ModDataRead missing(String modId, String path, String statusCode, String reason) {
            return new ModDataRead(false, modId, path, "", 0, 0, false, statusCode, reason);
        }
    }

    record ModBehaviorSummary(
            boolean found,
            String modId,
            String registryId,
            String className,
            String content,
            boolean truncated,
            String statusCode,
            String reason) {

        public ModBehaviorSummary {
            modId = InstalledModMetadata.sanitizeToken(modId, 80).toLowerCase(Locale.ROOT);
            registryId = InstalledModMetadata.sanitizeToken(registryId, 160).toLowerCase(Locale.ROOT);
            className = InstalledModMetadata.sanitizeInline(className, 200);
            if (content != null && content.length() > MAX_BEHAVIOR_CHARS) {
                truncated = true;
            }
            content = boundText(content, MAX_BEHAVIOR_CHARS);
            statusCode = (statusCode == null || statusCode.isBlank())
                    ? (found ? "OK" : "NOT_FOUND")
                    : InstalledModMetadata.sanitizeToken(statusCode, 48).toUpperCase(Locale.ROOT);
            reason = InstalledModMetadata.sanitizeInline(reason, 200);
        }

        public static ModBehaviorSummary missing(
                String modId, String registryId, String className, String statusCode, String reason) {
            return new ModBehaviorSummary(false, modId, registryId, className, "", false, statusCode, reason);
        }
    }

    ModpackInspectionPort NONE = new ModpackInspectionPort() {};

    default Optional<ItemMechanics> inspectItemMechanics(String itemId) {
        return Optional.empty();
    }

    default Page<ModDataEntry> searchModData(String modId, String query, int offset, int limit) {
        return Page.empty(offset, limit);
    }

    default ModDataRead readModData(String modId, String path, int offset, int maxChars) {
        return ModDataRead.missing(modId, path, "UNAVAILABLE", "mod_resource_inspector_unavailable");
    }

    default ModBehaviorSummary inspectModBehavior(
            String registryId, String classNameOrBlank, String methodFilterOrBlank) {
        return ModBehaviorSummary.missing("", registryId, classNameOrBlank, "UNAVAILABLE",
                "mod_behavior_inspector_unavailable");
    }

    private static Double finiteOrNull(Double v) {
        return v != null && Double.isFinite(v) ? v : null;
    }

    private static Float finiteOrNull(Float v) {
        return v != null && Float.isFinite(v) ? v : null;
    }

    private static String boundText(String raw, int maxChars) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        if (raw.length() <= maxChars) {
            return raw;
        }
        int end = maxChars;
        if (Character.isHighSurrogate(raw.charAt(end - 1))) {
            end--;
        }
        return raw.substring(0, end);
    }

    private static List<String> sanitizeList(List<String> raw, int maxItems, int maxLen) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(Math.min(raw.size(), maxItems));
        for (String item : raw) {
            if (out.size() >= maxItems) {
                break;
            }
            String clean = InstalledModMetadata.sanitizeInline(item, maxLen);
            if (!clean.isEmpty()) {
                out.add(clean);
            }
        }
        return List.copyOf(out);
    }

    private static Map<String, Float> freezeFloatMap(Map<String, Float> raw, int maxEntries) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, Float> out = new LinkedHashMap<>();
        for (Map.Entry<String, Float> e : raw.entrySet()) {
            if (out.size() >= maxEntries) {
                break;
            }
            String key = InstalledModMetadata.sanitizeInline(e.getKey(), 80);
            Float val = finiteOrNull(e.getValue());
            if (!key.isEmpty() && val != null) {
                out.put(key, val);
            }
        }
        return Collections.unmodifiableMap(out);
    }

    private static Map<String, Boolean> freezeBoolMap(Map<String, Boolean> raw, int maxEntries) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, Boolean> out = new LinkedHashMap<>();
        for (Map.Entry<String, Boolean> e : raw.entrySet()) {
            if (out.size() >= maxEntries) {
                break;
            }
            String key = InstalledModMetadata.sanitizeInline(e.getKey(), 80);
            if (!key.isEmpty() && e.getValue() != null) {
                out.put(key, e.getValue());
            }
        }
        return Collections.unmodifiableMap(out);
    }
}
