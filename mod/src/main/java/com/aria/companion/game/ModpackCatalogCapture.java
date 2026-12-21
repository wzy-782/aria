package com.aria.companion.game;

import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ModpackInspectionPort.DimensionInfo;
import com.aria.companion.protocol.ModpackInspectionPort.EntityInfo;
import com.aria.companion.protocol.ModpackInspectionPort.ModpackIdentity;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.providers.SecretRedactor;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.locale.Language;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.neoforged.fml.loading.FMLPaths;

/**
 * Common-safe capture of registered dimensions, registered entity types, per-namespace block
 * counts, and public modpack identity from strictly allowlisted manifest files.
 */
final class ModpackCatalogCapture {
    static final int MAX_MANIFEST_BYTES = 64 * 1024;
    static final int MAX_JSON_MANIFEST_BYTES = 512 * 1024;
    private static final int MAX_IDENTITY_CACHE_ENTRIES = 16;
    private static final ConcurrentHashMap<Path, ModpackIdentity> IDENTITY_CACHE = new ConcurrentHashMap<>();
    private static final String SOURCE_BCC = "config/bcc-common.toml";
    private static final String SOURCE_MODRINTH = "modrinth.index.json";
    private static final String SOURCE_MANIFEST = "manifest.json";
    private static final Set<String> PLACEHOLDERS = Set.of("change_me", "change me", "changeme");

    private ModpackCatalogCapture() {}

    static List<DimensionInfo> captureDimensions(
            MinecraftServer serverOrNull, HolderLookup.Provider registriesOrNull) {
        Language lang = safeLanguage();
        List<DimensionInfo> out = new ArrayList<>();
        if (serverOrNull != null) {
            try {
                for (ResourceKey<Level> key : serverOrNull.levelKeys()) {
                    if (key == null) {
                        continue;
                    }
                    try {
                        ServerLevel level = serverOrNull.getLevel(key);
                        if (level == null || level.dimensionType() == null) {
                            continue;
                        }
                        out.add(toDimensionInfo(key.location(), level.dimensionType(), lang));
                    } catch (Throwable ignored) {
                        // Skip unreadable dimension without failing the rest of the capture.
                    }
                }
            } catch (Throwable ignored) {
                return List.of();
            }
        } else if (registriesOrNull != null) {
            try {
                Optional<HolderLookup.RegistryLookup<DimensionType>> lookup =
                        registriesOrNull.lookup(Registries.DIMENSION_TYPE);
                if (lookup.isPresent()) {
                    lookup.get().listElements().forEach(holder -> {
                        try {
                            if (holder != null && holder.key() != null && holder.value() != null) {
                                out.add(toDimensionInfo(holder.key().location(), holder.value(), lang));
                            }
                        } catch (Throwable ignored) {
                            // Skip unreadable dimension type entry.
                        }
                    });
                }
            } catch (Throwable ignored) {
                return List.of();
            }
        }
        out.sort(Comparator.comparing(DimensionInfo::dimensionId));
        return List.copyOf(out);
    }

    static DimensionInfo toDimensionInfo(ResourceLocation loc, DimensionType dt, Language lang) {
        String id = loc.toString().toLowerCase(Locale.ROOT);
        String ns = loc.getNamespace().toLowerCase(Locale.ROOT);
        String path = loc.getPath().toLowerCase(Locale.ROOT);
        String displayName = resolveDimensionDisplayName(ns, path, lang);
        return new DimensionInfo(
                id,
                ns,
                displayName,
                dt.hasSkyLight(),
                dt.ultraWarm(),
                dt.natural(),
                dt.bedWorks(),
                dt.minY(),
                dt.logicalHeight());
    }

    private static String resolveDimensionDisplayName(String ns, String path, Language lang) {
        if (lang == null) {
            return "";
        }
        try {
            String key = "dimension." + ns + "." + path;
            if (!lang.has(key) && path.indexOf('/') >= 0) {
                key = "dimension." + ns + "." + path.replace('/', '.');
            }
            if (lang.has(key)) {
                return SnapshotCapture.sanitizeUntrustedInline(lang.getOrDefault(key, ""), 120);
            }
        } catch (Throwable ignored) {
            // Fall back to empty display name when localization is unavailable.
        }
        return "";
    }

    static List<EntityInfo> captureEntities() {
        List<EntityInfo> out = new ArrayList<>();
        try {
            for (ResourceLocation key : BuiltInRegistries.ENTITY_TYPE.keySet()) {
                if (key == null) {
                    continue;
                }
                String entityId = key.toString().toLowerCase(Locale.ROOT);
                String ns = key.getNamespace().toLowerCase(Locale.ROOT);
                if ("aria".equals(ns) || TargetEntityExclusion.isExcludedEntityId(entityId, true)) {
                    continue;
                }
                try {
                    EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.get(key);
                    if (type != null) {
                        out.add(toEntityInfo(key, entityId, ns, type));
                    }
                } catch (Throwable ignored) {
                    // Skip broken modded entity type entry.
                }
            }
        } catch (Throwable ignored) {
            return List.of();
        }
        out.sort(Comparator.comparing(EntityInfo::entityId));
        return List.copyOf(out);
    }

    private static EntityInfo toEntityInfo(
            ResourceLocation key, String entityId, String ns, EntityType<?> type) {
        String displayName = entityId;
        try {
            String clean = SnapshotCapture.sanitizeUntrustedInline(type.getDescription().getString(), 120);
            if (!clean.isEmpty()) {
                displayName = clean;
            }
        } catch (Throwable ignored) {
            displayName = entityId;
        }

        String category = "";
        try {
            if (type.getCategory() != null) {
                category = type.getCategory().name();
            }
        } catch (Throwable ignored) {
            category = "";
        }

        boolean summonable = false;
        boolean fireImmune = false;
        double width = 0.0;
        double height = 0.0;
        try {
            summonable = type.canSummon();
        } catch (Throwable ignored) {}
        try {
            fireImmune = type.fireImmune();
        } catch (Throwable ignored) {}
        try {
            width = type.getWidth();
            height = type.getHeight();
        } catch (Throwable ignored) {}

        Double maxHealth = null;
        Double attackDamage = null;
        Double movementSpeed = null;
        Double armor = null;
        try {
            if (DefaultAttributes.hasSupplier(type)) {
                @SuppressWarnings("unchecked")
                EntityType<? extends LivingEntity> livingType = (EntityType<? extends LivingEntity>) type;
                AttributeSupplier supplier = DefaultAttributes.getSupplier(livingType);
                if (supplier != null) {
                    maxHealth = readBaseAttribute(supplier, Attributes.MAX_HEALTH);
                    attackDamage = readBaseAttribute(supplier, Attributes.ATTACK_DAMAGE);
                    movementSpeed = readBaseAttribute(supplier, Attributes.MOVEMENT_SPEED);
                    armor = readBaseAttribute(supplier, Attributes.ARMOR);
                }
            }
        } catch (Throwable ignored) {
            // Leave unreadable default attributes null.
        }

        return new EntityInfo(
                entityId,
                ns,
                displayName,
                category,
                summonable,
                fireImmune,
                width,
                height,
                maxHealth,
                attackDamage,
                movementSpeed,
                armor,
                extractEntityTags(type, key));
    }

    private static Double readBaseAttribute(AttributeSupplier supplier, Holder<Attribute> attr) {
        try {
            return supplier.hasAttribute(attr) ? supplier.getBaseValue(attr) : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static List<String> extractEntityTags(EntityType<?> type, ResourceLocation key) {
        TreeSet<String> tags = new TreeSet<>();
        try {
            type.builtInRegistryHolder().tags().forEach(tagKey -> {
                String norm = ItemIdentity.normalizeTagId(tagKey.location().toString());
                if (!norm.isEmpty()) {
                    tags.add(norm);
                }
            });
        } catch (Throwable ignored) {}
        if (tags.isEmpty()) {
            try {
                BuiltInRegistries.ENTITY_TYPE.getHolder(key).ifPresent(holder ->
                        holder.tags().forEach(tagKey -> {
                            String norm = ItemIdentity.normalizeTagId(tagKey.location().toString());
                            if (!norm.isEmpty()) {
                                tags.add(norm);
                            }
                        }));
            } catch (Throwable ignored) {}
        }
        return tags.isEmpty() ? List.of() : List.copyOf(tags);
    }

    static Map<String, Integer> captureBlockCountsByNamespace() {
        TreeMap<String, Integer> counts = new TreeMap<>();
        try {
            for (ResourceLocation key : BuiltInRegistries.BLOCK.keySet()) {
                if (key == null) {
                    continue;
                }
                String ns = key.getNamespace().toLowerCase(Locale.ROOT);
                if (!ns.isEmpty()) {
                    counts.merge(ns, 1, Integer::sum);
                }
            }
        } catch (Throwable ignored) {
            return Map.of();
        }
        return counts.isEmpty() ? Map.of() : Map.copyOf(counts);
    }

    static Path currentGameDirOrNull() {
        try {
            return FMLPaths.GAMEDIR.get();
        } catch (Throwable ignored) {
            return null;
        }
    }

    static ModpackIdentity peekCachedModpackIdentity(Path gameDir) {
        if (gameDir == null) {
            return ModpackIdentity.EMPTY;
        }
        try {
            return IDENTITY_CACHE.get(gameDir.toAbsolutePath().normalize());
        } catch (Throwable ignored) {
            return ModpackIdentity.EMPTY;
        }
    }

    static ModpackIdentity cachedModpackIdentityOrEmpty() {
        ModpackIdentity cached = peekCachedModpackIdentity(currentGameDirOrNull());
        return cached != null ? cached : ModpackIdentity.EMPTY;
    }

    static ModpackIdentity detectModpackIdentityCached() {
        return detectModpackIdentityCached(currentGameDirOrNull());
    }

    static ModpackIdentity detectModpackIdentityCached(Path gameDir) {
        if (gameDir == null) {
            return ModpackIdentity.EMPTY;
        }
        try {
            Path key = gameDir.toAbsolutePath().normalize();
            ModpackIdentity existing = IDENTITY_CACHE.get(key);
            if (existing != null) {
                return existing;
            }
            if (IDENTITY_CACHE.size() >= MAX_IDENTITY_CACHE_ENTRIES) {
                IDENTITY_CACHE.clear();
            }
            return IDENTITY_CACHE.computeIfAbsent(key, ModpackCatalogCapture::detectModpackIdentity);
        } catch (Throwable ignored) {
            return ModpackIdentity.EMPTY;
        }
    }

    static RuntimeKnowledgeCapture withModpackIdentity(RuntimeKnowledgeCapture capture, ModpackIdentity identity) {
        if (capture == null || identity == null || !identity.isPresent()
                || identity.equals(capture.modpackIdentity())) {
            return capture;
        }
        return new RuntimeKnowledgeCapture(
                capture.generation(),
                capture.capturedAtMs(),
                capture.registeredItems(),
                capture.tagToItemIds(),
                capture.loadedRecipes(),
                capture.unsupportedCategories(),
                capture.complete(),
                capture.unknownReasons(),
                capture.installedMods(),
                capture.registeredEntities(),
                capture.registeredDimensions(),
                capture.blockCountsByNamespace(),
                identity);
    }

    static ModpackIdentity detectModpackIdentity(Path gameDir) {
        if (gameDir == null) {
            return ModpackIdentity.EMPTY;
        }
        try {
            Path normBase = gameDir.toAbsolutePath().normalize();
            if (!Files.isDirectory(normBase)) {
                return ModpackIdentity.EMPTY;
            }
            Path realBase = normBase.toRealPath();

            byte[] bcc = readAllowlistedBytes(normBase, realBase, MAX_MANIFEST_BYTES, "config", "bcc-common.toml");
            if (bcc != null) {
                ModpackIdentity parsed = parseBccToml(new String(bcc, StandardCharsets.UTF_8));
                if (parsed.isPresent()) {
                    return parsed;
                }
            }

            byte[] modrinth = readAllowlistedBytes(normBase, realBase, MAX_JSON_MANIFEST_BYTES, "modrinth.index.json");
            if (modrinth != null) {
                ModpackIdentity parsed = parseJsonManifest(modrinth, "name", "versionId", SOURCE_MODRINTH);
                if (parsed.isPresent()) {
                    return parsed;
                }
            }

            byte[] manifest = readAllowlistedBytes(normBase, realBase, MAX_JSON_MANIFEST_BYTES, "manifest.json");
            if (manifest != null) {
                ModpackIdentity parsed = parseJsonManifest(manifest, "name", "version", SOURCE_MANIFEST);
                if (parsed.isPresent()) {
                    return parsed;
                }
            }
        } catch (Throwable ignored) {
            return ModpackIdentity.EMPTY;
        }
        return ModpackIdentity.EMPTY;
    }

    private static byte[] readAllowlistedBytes(Path normBase, Path realBase, int maxBytes, String... segments) {
        try {
            Path cur = normBase;
            for (String seg : segments) {
                cur = cur.resolve(seg);
                if (Files.isSymbolicLink(cur)) {
                    return null;
                }
            }
            Path normalized = cur.toAbsolutePath().normalize();
            if (!normalized.startsWith(normBase)) {
                return null;
            }
            BasicFileAttributes attrs =
                    Files.readAttributes(normalized, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isRegularFile() || attrs.isSymbolicLink() || attrs.size() > maxBytes) {
                return null;
            }
            if (!normalized.toRealPath().startsWith(realBase)) {
                return null;
            }
            return readBoundedBytes(normalized, maxBytes);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static byte[] readBoundedBytes(Path path, int maxBytes) throws IOException {
        boolean defaultFs = path.getFileSystem() == FileSystems.getDefault();
        // UnionFileSystemProvider rejects open options other than a single StandardOpenOption.READ.
        try (InputStream in = defaultFs
                ? Files.newInputStream(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)
                : Files.newInputStream(path, StandardOpenOption.READ)) {
            byte[] data = in.readNBytes(maxBytes + 1);
            return data.length > maxBytes ? null : data;
        }
    }

    private static ModpackIdentity parseBccToml(String content) {
        String name = "";
        String version = "";
        String[] lines = content.split("\\R");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("[")) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).trim();
            if (!"modpackName".equals(key) && !"modpackVersion".equals(key)) {
                continue;
            }
            String val = parseTomlStringValue(line.substring(eq + 1).trim());
            if (val == null) {
                continue;
            }
            if ("modpackName".equals(key) && name.isEmpty()) {
                name = val;
            } else if ("modpackVersion".equals(key) && version.isEmpty()) {
                version = val;
            }
        }
        return buildIdentity(name, version, SOURCE_BCC);
    }

    private static String parseTomlStringValue(String rhs) {
        if (rhs.length() < 2) {
            return null;
        }
        char quote = rhs.charAt(0);
        if (quote != '"' && quote != '\'') {
            return null;
        }
        if (rhs.startsWith("\"\"\"") || rhs.startsWith("'''")) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        boolean escaped = false;
        for (int i = 1; i < rhs.length(); i++) {
            char c = rhs.charAt(i);
            if (quote == '"' && !escaped && c == '\\') {
                escaped = true;
                continue;
            }
            if (escaped) {
                sb.append(switch (c) {
                    case 'n', 'r', 't' -> ' ';
                    case '"', '\\' -> c;
                    default -> c;
                });
                escaped = false;
                continue;
            }
            if (c == quote) {
                String trailing = rhs.substring(i + 1).trim();
                return (trailing.isEmpty() || trailing.startsWith("#")) ? sb.toString() : null;
            }
            sb.append(c);
        }
        return null;
    }

    private static ModpackIdentity parseJsonManifest(
            byte[] bytes, String nameKey, String versionKey, String source) {
        try (JsonReader reader = new JsonReader(
                new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8))) {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                return ModpackIdentity.EMPTY;
            }
            reader.beginObject();
            String name = "";
            String version = "";
            boolean sawName = false;
            boolean sawVersion = false;
            while (!(sawName && sawVersion) && reader.hasNext()) {
                String key = reader.nextName();
                if (nameKey.equals(key)) {
                    sawName = true;
                    name = readJsonString(reader);
                } else if (versionKey.equals(key)) {
                    sawVersion = true;
                    version = readJsonString(reader);
                } else {
                    reader.skipValue();
                }
            }
            return buildIdentity(name, version, source);
        } catch (Throwable ignored) {
            return ModpackIdentity.EMPTY;
        }
    }

    private static String readJsonString(JsonReader reader) throws IOException {
        if (reader.peek() == JsonToken.STRING) {
            return reader.nextString();
        }
        reader.skipValue();
        return "";
    }

    private static ModpackIdentity buildIdentity(String rawName, String rawVersion, String source) {
        String name = cleanField(rawName, 120);
        if (name.isEmpty() || isPlaceholder(name)) {
            return ModpackIdentity.EMPTY;
        }
        String version = cleanField(rawVersion, 64);
        if (isPlaceholder(version)) {
            version = "";
        }
        return new ModpackIdentity(name, version, source);
    }

    private static String cleanField(String raw, int maxLen) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String stripped = NeoForgeModInspectionService.stripControlAndBidi(raw, false);
        String redacted = SecretRedactor.redact(stripped);
        return SnapshotCapture.sanitizeUntrustedInline(redacted, maxLen);
    }

    private static boolean isPlaceholder(String value) {
        return value == null || value.isBlank() || PLACEHOLDERS.contains(value.trim().toLowerCase(Locale.ROOT));
    }

    private static Language safeLanguage() {
        try {
            return Language.getInstance();
        } catch (Throwable ignored) {
            return null;
        }
    }
}
