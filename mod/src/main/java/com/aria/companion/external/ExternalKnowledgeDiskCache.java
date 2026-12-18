package com.aria.companion.external;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import net.neoforged.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bounded, disk-backed LRU/TTL cache storing strictly clean extracted text and public metadata
 * under {@code <gameDir>/.aria_runtime/external_knowledge_cache/}.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>ZERO I/O in constructor — directory creation and {@code index.json} loading happen lazily
 *       on first read or write.</li>
 *   <li>Flat SHA-256 JSON filenames ({@code <sha256>.json}) with atomic temp-file writes.</li>
 *   <li>LRU eviction strictly enforcing BOTH {@code <= maxEntries} (default 256) and
 *       {@code <= maxTotalBytes} (default 10 MiB).</li>
 *   <li>Defense-in-depth stripping of raw HTML tags before writing to disk; never stores player
 *       or world data.</li>
 * </ul>
 */
public final class ExternalKnowledgeDiskCache implements ExternalCacheStore {

    private static final Logger LOGGER = LoggerFactory.getLogger("aria.external.cache");

    public static final int MAX_ENTRIES = 256;
    public static final long MAX_TOTAL_BYTES = 10L * 1024L * 1024L;

    private static final int SCHEMA_VERSION = 1;
    private static final String INDEX_FILE_NAME = "index.json";

    private static final String KIND_PAGE = "PAGE";
    private static final String KIND_QUERY = "QUERY";
    private static final String KIND_MOD_IDENTITY = "MOD_IDENTITY";
    private static final String KIND_NEGATIVE = "NEGATIVE";
    private static final String KIND_ROBOTS = "ROBOTS";

    private static final Pattern SCRIPT_BLOCK =
            Pattern.compile("(?is)<script\\b[^>]*>.*?(?:</script\\s*>|$)");
    private static final Pattern STYLE_BLOCK =
            Pattern.compile("(?is)<style\\b[^>]*>.*?(?:</style\\s*>|$)");
    private static final Pattern HTML_COMMENT =
            Pattern.compile("(?s)<!--.*?-->");
    private static final Pattern HTML_TAG =
            Pattern.compile("<[/!]?[a-zA-Z][a-zA-Z0-9:-]*(?:\\s+[^<>]*)?/?>");
    private static final Pattern UNCLOSED_TAG_FRAGMENT =
            Pattern.compile("(?i)</?[a-zA-Z][a-zA-Z0-9:-]*(?:\\s+[^<>]*)?$");
    private static final Pattern VALID_KEY_HASH =
            Pattern.compile("^[0-9a-f]{64}$");

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private static final class IndexEntry {
        final String keyHash;
        final String kind;
        long expiresAtMs;
        long lastAccessedAtMs;
        long sizeBytes;

        IndexEntry(String keyHash, String kind, long expiresAtMs, long lastAccessedAtMs, long sizeBytes) {
            this.keyHash = keyHash;
            this.kind = kind;
            this.expiresAtMs = expiresAtMs;
            this.lastAccessedAtMs = lastAccessedAtMs;
            this.sizeBytes = sizeBytes;
        }
    }

    private final Supplier<Path> cacheDirSupplier;
    private final Clock clock;
    private final int maxEntries;
    private final long maxTotalBytes;

    private final Object lock = new Object();
    private final LinkedHashMap<String, IndexEntry> index = new LinkedHashMap<>(64, 0.75f, true);
    private boolean initialized;
    private Path resolvedCacheDir;
    private long totalBytes;

    /**
     * Constructs a disk cache with ZERO I/O in the constructor.
     */
    public ExternalKnowledgeDiskCache(
            Supplier<Path> cacheDirSupplier,
            Clock clock,
            int maxEntries,
            long maxTotalBytes) {
        this.cacheDirSupplier = Objects.requireNonNull(cacheDirSupplier, "cacheDirSupplier");
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.maxEntries = Math.max(1, maxEntries);
        this.maxTotalBytes = Math.max(1L, maxTotalBytes);
    }

    /**
     * Production factory performing ZERO I/O. Resolves
     * {@code <gameDir>/.aria_runtime/external_knowledge_cache} lazily via {@code FMLPaths.GAMEDIR}
     * with a safe fallback outside FML.
     */
    public static ExternalKnowledgeDiskCache createProduction() {
        return new ExternalKnowledgeDiskCache(
                ExternalKnowledgeDiskCache::resolveProductionCacheDir,
                Clock.systemUTC(),
                MAX_ENTRIES,
                MAX_TOTAL_BYTES);
    }

    @Override
    public Optional<CachedPage> getPage(String source, String urlOrQuery, String modVersion, String mcVersion) {
        String keyHash = hashKey(
                "page", normLower(source), normTrim(urlOrQuery), normLower(modVersion), normLower(mcVersion));
        Optional<JsonObject> obj = readEntryObject(keyHash, KIND_PAGE);
        if (obj.isEmpty()) {
            return Optional.empty();
        }
        JsonObject payload = obj.get().getAsJsonObject("payload");
        if (payload == null) {
            removeCorruptEntry(keyHash);
            return Optional.empty();
        }
        return Optional.of(deserializePage(payload));
    }

    @Override
    public void putPage(
            String source,
            String urlOrQuery,
            String modVersion,
            String mcVersion,
            CachedPage page,
            long ttlSeconds) {
        if (page == null || ttlSeconds <= 0L) {
            return;
        }
        String keyHash = hashKey(
                "page", normLower(source), normTrim(urlOrQuery), normLower(modVersion), normLower(mcVersion));
        CachedPage sanitized = sanitizePage(page);
        JsonObject payload = serializePage(sanitized);
        writeEntryObject(keyHash, KIND_PAGE, payload, ttlSeconds);
    }

    @Override
    public Optional<List<CachedPage>> getQueryResult(
            String source, String queryKey, String modVersion, String mcVersion) {
        String keyHash = hashKey(
                "query", normLower(source), normTrim(queryKey), normLower(modVersion), normLower(mcVersion));
        Optional<JsonObject> obj = readEntryObject(keyHash, KIND_QUERY);
        if (obj.isEmpty()) {
            return Optional.empty();
        }
        JsonElement payloadEl = obj.get().get("payload");
        if (payloadEl == null || !payloadEl.isJsonArray()) {
            removeCorruptEntry(keyHash);
            return Optional.empty();
        }
        JsonArray arr = payloadEl.getAsJsonArray();
        List<CachedPage> pages = new ArrayList<>(arr.size());
        for (JsonElement el : arr) {
            if (el != null && el.isJsonObject()) {
                pages.add(deserializePage(el.getAsJsonObject()));
            }
        }
        return pages.isEmpty() ? Optional.empty() : Optional.of(List.copyOf(pages));
    }

    @Override
    public void putQueryResult(
            String source,
            String queryKey,
            String modVersion,
            String mcVersion,
            List<CachedPage> pages,
            long ttlSeconds) {
        if (pages == null || pages.isEmpty() || ttlSeconds <= 0L) {
            return;
        }
        String keyHash = hashKey(
                "query", normLower(source), normTrim(queryKey), normLower(modVersion), normLower(mcVersion));
        JsonArray arr = new JsonArray();
        for (CachedPage page : pages) {
            if (page != null) {
                arr.add(serializePage(sanitizePage(page)));
            }
        }
        if (arr.isEmpty()) {
            return;
        }
        writeEntryObject(keyHash, KIND_QUERY, arr, ttlSeconds);
    }

    @Override
    public Optional<CachedModIdentity> getModIdentity(String modKey, String modVersion, String mcVersion) {
        String keyHash = hashKey("mod_identity", normLower(modKey), normLower(modVersion), normLower(mcVersion));
        Optional<JsonObject> obj = readEntryObject(keyHash, KIND_MOD_IDENTITY);
        if (obj.isEmpty()) {
            return Optional.empty();
        }
        JsonObject payload = obj.get().getAsJsonObject("payload");
        if (payload == null) {
            removeCorruptEntry(keyHash);
            return Optional.empty();
        }
        return Optional.of(deserializeModIdentity(payload));
    }

    @Override
    public void putModIdentity(
            String modKey,
            String modVersion,
            String mcVersion,
            CachedModIdentity identity,
            long ttlSeconds) {
        if (identity == null || ttlSeconds <= 0L) {
            return;
        }
        String keyHash = hashKey("mod_identity", normLower(modKey), normLower(modVersion), normLower(mcVersion));
        CachedModIdentity sanitized = sanitizeModIdentity(identity);
        writeEntryObject(keyHash, KIND_MOD_IDENTITY, serializeModIdentity(sanitized), ttlSeconds);
    }

    @Override
    public Optional<String> getNegativeReason(String source, String key, String modVersion, String mcVersion) {
        String keyHash = hashKey(
                "negative", normLower(source), normTrim(key), normLower(modVersion), normLower(mcVersion));
        Optional<JsonObject> obj = readEntryObject(keyHash, KIND_NEGATIVE);
        if (obj.isEmpty()) {
            return Optional.empty();
        }
        JsonElement payloadEl = obj.get().get("payload");
        if (payloadEl == null || !payloadEl.isJsonPrimitive()) {
            removeCorruptEntry(keyHash);
            return Optional.empty();
        }
        return Optional.of(payloadEl.getAsString());
    }

    @Override
    public void putNegative(
            String source,
            String key,
            String modVersion,
            String mcVersion,
            String reason,
            long ttlSeconds) {
        if (reason == null || reason.isBlank() || ttlSeconds <= 0L) {
            return;
        }
        String keyHash = hashKey(
                "negative", normLower(source), normTrim(key), normLower(modVersion), normLower(mcVersion));
        String cleanReason = stripRawHtml(reason);
        writeEntryPrimitive(keyHash, KIND_NEGATIVE, cleanReason, ttlSeconds);
    }

    @Override
    public Optional<String> getRobotsTxt(String host) {
        String normHost = normHost(host);
        if (normHost.isEmpty()) {
            return Optional.empty();
        }
        String keyHash = hashKey("robots", normHost);
        Optional<JsonObject> obj = readEntryObject(keyHash, KIND_ROBOTS);
        if (obj.isEmpty()) {
            return Optional.empty();
        }
        JsonElement payloadEl = obj.get().get("payload");
        if (payloadEl == null || !payloadEl.isJsonPrimitive()) {
            removeCorruptEntry(keyHash);
            return Optional.empty();
        }
        return Optional.of(payloadEl.getAsString());
    }

    @Override
    public void putRobotsTxt(String host, String rawRules, long ttlSeconds) {
        String normHost = normHost(host);
        if (normHost.isEmpty() || rawRules == null || ttlSeconds <= 0L) {
            return;
        }
        String keyHash = hashKey("robots", normHost);
        String cleanRules = stripRawHtml(rawRules);
        writeEntryPrimitive(keyHash, KIND_ROBOTS, cleanRules, ttlSeconds);
    }

    private Optional<JsonObject> readEntryObject(String keyHash, String expectedKind) {
        synchronized (lock) {
            if (!ensureInitializedLocked(false)) {
                return Optional.empty();
            }
            // Check LRU state before touching so we know if LRU order changed.
            String previousMruKey = lastKeyLocked();
            IndexEntry entry = index.get(keyHash);
            if (entry == null || !expectedKind.equals(entry.kind)) {
                return Optional.empty();
            }

            long now = clock.millis();
            if (now >= entry.expiresAtMs) {
                evictEntryLocked(keyHash);
                persistIndexLocked();
                return Optional.empty();
            }

            Path filePath = entryFilePath(keyHash);
            if (!Files.isRegularFile(filePath)) {
                evictEntryLocked(keyHash);
                persistIndexLocked();
                return Optional.empty();
            }

            try {
                String raw = Files.readString(filePath, StandardCharsets.UTF_8);
                JsonElement parsed = JsonParser.parseString(raw);
                if (!parsed.isJsonObject()) {
                    evictEntryLocked(keyHash);
                    persistIndexLocked();
                    return Optional.empty();
                }
                JsonObject obj = parsed.getAsJsonObject();
                long storedExpires = getLong(obj, "expiresAtMs", 0L);
                String storedKind = getString(obj, "kind");
                if (!expectedKind.equals(storedKind) || now >= storedExpires) {
                    evictEntryLocked(keyHash);
                    persistIndexLocked();
                    return Optional.empty();
                }
                entry.lastAccessedAtMs = now;
                if (!keyHash.equals(previousMruKey)) {
                    persistIndexLocked();
                }
                return Optional.of(obj);
            } catch (IOException | JsonParseException | IllegalStateException ex) {
                LOGGER.warn("Corrupt cache entry {}, removing: {}", keyHash, ex.getMessage());
                evictEntryLocked(keyHash);
                persistIndexLocked();
                return Optional.empty();
            }
        }
    }

    private void writeEntryObject(String keyHash, String kind, JsonElement payload, long ttlSeconds) {
        long now = clock.millis();
        long expiresAtMs = computeExpiresAtMs(now, ttlSeconds);

        JsonObject envelope = new JsonObject();
        envelope.addProperty("schemaVersion", SCHEMA_VERSION);
        envelope.addProperty("kind", kind);
        envelope.addProperty("storedAtMs", now);
        envelope.addProperty("expiresAtMs", expiresAtMs);
        envelope.add("payload", payload);

        byte[] serialized = GSON.toJson(envelope).getBytes(StandardCharsets.UTF_8);
        commitEntryBytes(keyHash, kind, now, expiresAtMs, serialized);
    }

    private void writeEntryPrimitive(String keyHash, String kind, String payload, long ttlSeconds) {
        long now = clock.millis();
        long expiresAtMs = computeExpiresAtMs(now, ttlSeconds);

        JsonObject envelope = new JsonObject();
        envelope.addProperty("schemaVersion", SCHEMA_VERSION);
        envelope.addProperty("kind", kind);
        envelope.addProperty("storedAtMs", now);
        envelope.addProperty("expiresAtMs", expiresAtMs);
        envelope.addProperty("payload", payload);

        byte[] serialized = GSON.toJson(envelope).getBytes(StandardCharsets.UTF_8);
        commitEntryBytes(keyHash, kind, now, expiresAtMs, serialized);
    }

    private void commitEntryBytes(
            String keyHash,
            String kind,
            long now,
            long expiresAtMs,
            byte[] serialized) {
        synchronized (lock) {
            if (!ensureInitializedLocked(true)) {
                return;
            }
            if (serialized.length > maxTotalBytes) {
                if (index.containsKey(keyHash)) {
                    evictEntryLocked(keyHash);
                    persistIndexLocked();
                }
                return;
            }

            purgeExpiredLocked(now);

            IndexEntry existing = index.remove(keyHash);
            if (existing != null) {
                totalBytes = Math.max(0L, totalBytes - existing.sizeBytes);
            }

            while (!index.isEmpty()
                    && (index.size() >= maxEntries || totalBytes + serialized.length > maxTotalBytes)) {
                Iterator<Map.Entry<String, IndexEntry>> it = index.entrySet().iterator();
                if (!it.hasNext()) {
                    break;
                }
                Map.Entry<String, IndexEntry> eldest = it.next();
                it.remove();
                totalBytes = Math.max(0L, totalBytes - eldest.getValue().sizeBytes);
                deleteQuietly(entryFilePath(eldest.getKey()));
            }

            if (serialized.length > maxTotalBytes || index.size() >= maxEntries) {
                persistIndexLocked();
                return;
            }

            Path filePath = entryFilePath(keyHash);
            try {
                writeAtomic(filePath, serialized);
            } catch (IOException ex) {
                LOGGER.warn("Failed to persist external cache entry {}: {}", keyHash, ex.getMessage());
                deleteQuietly(filePath);
                persistIndexLocked();
                return;
            }

            IndexEntry newEntry = new IndexEntry(keyHash, kind, expiresAtMs, now, serialized.length);
            index.put(keyHash, newEntry);
            totalBytes += serialized.length;
            persistIndexLocked();
        }
    }

    private void removeCorruptEntry(String keyHash) {
        synchronized (lock) {
            if (!initialized) {
                return;
            }
            evictEntryLocked(keyHash);
            persistIndexLocked();
        }
    }

    private void evictEntryLocked(String keyHash) {
        IndexEntry removed = index.remove(keyHash);
        if (removed != null) {
            totalBytes = Math.max(0L, totalBytes - removed.sizeBytes);
        }
        deleteQuietly(entryFilePath(keyHash));
    }

    private void purgeExpiredLocked(long nowMs) {
        Iterator<Map.Entry<String, IndexEntry>> it = index.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, IndexEntry> entry = it.next();
            if (nowMs >= entry.getValue().expiresAtMs) {
                it.remove();
                totalBytes = Math.max(0L, totalBytes - entry.getValue().sizeBytes);
                deleteQuietly(entryFilePath(entry.getKey()));
            }
        }
    }

    private boolean ensureInitializedLocked(boolean createIfMissing) {
        if (initialized) {
            if (createIfMissing && resolvedCacheDir != null && !Files.isDirectory(resolvedCacheDir)) {
                try {
                    Files.createDirectories(resolvedCacheDir);
                } catch (IOException ex) {
                    LOGGER.warn("Failed to create external cache dir: {}", ex.getMessage());
                    return false;
                }
            }
            return resolvedCacheDir != null;
        }

        Path dir;
        try {
            dir = cacheDirSupplier.get();
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to resolve external cache dir: {}", ex.getMessage());
            return false;
        }
        if (dir == null) {
            return false;
        }
        Path normalizedDir = dir.toAbsolutePath().normalize();

        if (!Files.exists(normalizedDir)) {
            if (!createIfMissing) {
                return false;
            }
            try {
                Files.createDirectories(normalizedDir);
            } catch (IOException ex) {
                LOGGER.warn("Failed to create external cache dir: {}", ex.getMessage());
                return false;
            }
        }

        resolvedCacheDir = normalizedDir;
        initialized = true;
        loadIndexLocked();
        return true;
    }

    private void loadIndexLocked() {
        index.clear();
        totalBytes = 0L;
        Path indexPath = resolvedCacheDir.resolve(INDEX_FILE_NAME);
        if (!Files.isRegularFile(indexPath)) {
            return;
        }
        try {
            String raw = Files.readString(indexPath, StandardCharsets.UTF_8);
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonObject()) {
                return;
            }
            JsonObject root = parsed.getAsJsonObject();
            JsonArray arr = root.getAsJsonArray("entries");
            if (arr == null) {
                return;
            }
            long now = clock.millis();
            List<IndexEntry> loaded = new ArrayList<>(arr.size());
            for (JsonElement el : arr) {
                if (el == null || !el.isJsonObject()) {
                    continue;
                }
                JsonObject item = el.getAsJsonObject();
                String keyHash = getString(item, "keyHash");
                String kind = getString(item, "kind");
                long expiresAtMs = getLong(item, "expiresAtMs", 0L);
                long lastAccessedAtMs = getLong(item, "lastAccessedAtMs", 0L);
                if (!VALID_KEY_HASH.matcher(keyHash).matches() || kind.isEmpty()) {
                    continue;
                }
                Path file = entryFilePath(keyHash);
                if (!Files.isRegularFile(file)) {
                    continue;
                }
                if (now >= expiresAtMs) {
                    deleteQuietly(file);
                    continue;
                }
                long actualSize = Files.size(file);
                loaded.add(new IndexEntry(keyHash, kind, expiresAtMs, lastAccessedAtMs, actualSize));
            }
            // Insert oldest-accessed first so LinkedHashMap preserves exact LRU order.
            loaded.sort(Comparator.comparingLong(e -> e.lastAccessedAtMs));
            for (IndexEntry entry : loaded) {
                index.put(entry.keyHash, entry);
                totalBytes += entry.sizeBytes;
            }
            enforceBoundsLocked();
        } catch (IOException | JsonParseException | IllegalStateException ex) {
            LOGGER.warn("Failed to load external cache index, starting fresh: {}", ex.getMessage());
            index.clear();
            totalBytes = 0L;
        }
    }

    private void enforceBoundsLocked() {
        boolean evicted = false;
        while (!index.isEmpty() && (index.size() > maxEntries || totalBytes > maxTotalBytes)) {
            Iterator<Map.Entry<String, IndexEntry>> it = index.entrySet().iterator();
            if (!it.hasNext()) {
                break;
            }
            Map.Entry<String, IndexEntry> eldest = it.next();
            it.remove();
            totalBytes = Math.max(0L, totalBytes - eldest.getValue().sizeBytes);
            deleteQuietly(entryFilePath(eldest.getKey()));
            evicted = true;
        }
        if (evicted) {
            persistIndexLocked();
        }
    }

    private void persistIndexLocked() {
        if (resolvedCacheDir == null) {
            return;
        }
        JsonObject root = new JsonObject();
        root.addProperty("schemaVersion", SCHEMA_VERSION);
        JsonArray arr = new JsonArray();
        for (IndexEntry entry : index.values()) {
            JsonObject item = new JsonObject();
            item.addProperty("keyHash", entry.keyHash);
            item.addProperty("kind", entry.kind);
            item.addProperty("expiresAtMs", entry.expiresAtMs);
            item.addProperty("lastAccessedAtMs", entry.lastAccessedAtMs);
            item.addProperty("sizeBytes", entry.sizeBytes);
            arr.add(item);
        }
        root.add("entries", arr);
        byte[] bytes = GSON.toJson(root).getBytes(StandardCharsets.UTF_8);
        try {
            writeAtomic(resolvedCacheDir.resolve(INDEX_FILE_NAME), bytes);
        } catch (IOException ex) {
            LOGGER.warn("Failed to write external cache index: {}", ex.getMessage());
        }
    }

    private String lastKeyLocked() {
        String last = null;
        for (String key : index.keySet()) {
            last = key;
        }
        return last;
    }

    private Path entryFilePath(String keyHash) {
        return resolvedCacheDir.resolve(keyHash + ".json");
    }

    private static CachedPage sanitizePage(CachedPage page) {
        return new CachedPage(
                stripRawHtml(page.sourceName()),
                sanitizeUrlField(page.canonicalUrl()),
                stripRawHtml(page.title()),
                stripRawHtml(page.modId()),
                stripRawHtml(page.pageModVersion()),
                stripRawHtml(page.pageMcVersion()),
                stripRawHtml(page.extractedText()),
                page.fetchedAtMs());
    }

    private static CachedModIdentity sanitizeModIdentity(CachedModIdentity identity) {
        List<String> cleanMatched = new ArrayList<>(identity.matchedUrls().size());
        for (String u : identity.matchedUrls()) {
            String clean = sanitizeUrlField(u);
            if (!clean.isEmpty()) {
                cleanMatched.add(clean);
            }
        }
        return new CachedModIdentity(
                stripRawHtml(identity.modId()),
                stripRawHtml(identity.modName()),
                stripRawHtml(identity.projectId()),
                stripRawHtml(identity.slug()),
                identity.confirmed(),
                sanitizeUrlField(identity.wikiUrl()),
                sanitizeUrlField(identity.sourceUrl()),
                sanitizeUrlField(identity.issuesUrl()),
                cleanMatched,
                identity.fetchedAtMs());
    }

    static String stripRawHtml(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String text = raw;
        for (int pass = 0; pass < 3; pass++) {
            String next = SCRIPT_BLOCK.matcher(text).replaceAll(" ");
            next = STYLE_BLOCK.matcher(next).replaceAll(" ");
            next = HTML_COMMENT.matcher(next).replaceAll(" ");
            next = HTML_TAG.matcher(next).replaceAll(" ");
            next = UNCLOSED_TAG_FRAGMENT.matcher(next).replaceAll(" ");
            if (next.equals(text)) {
                break;
            }
            text = next;
        }
        // Normalize horizontal whitespace while keeping intentional line breaks.
        String[] lines = text.split("\\r\\n|\\n|\\r", -1);
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].replace('\t', ' ').replaceAll(" {2,}", " ").trim();
            if (i > 0) {
                out.append('\n');
            }
            out.append(line);
        }
        return out.toString().trim();
    }

    private static String sanitizeUrlField(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return "";
        }
        String cleaned = stripRawHtml(rawUrl).replace("<", "").replace(">", "").trim();
        String lower = cleaned.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
            return "";
        }
        return cleaned;
    }

    private static JsonObject serializePage(CachedPage page) {
        JsonObject obj = new JsonObject();
        obj.addProperty("sourceName", page.sourceName());
        obj.addProperty("canonicalUrl", page.canonicalUrl());
        obj.addProperty("title", page.title());
        obj.addProperty("modId", page.modId());
        obj.addProperty("pageModVersion", page.pageModVersion());
        obj.addProperty("pageMcVersion", page.pageMcVersion());
        obj.addProperty("extractedText", page.extractedText());
        obj.addProperty("fetchedAtMs", page.fetchedAtMs());
        return obj;
    }

    private static CachedPage deserializePage(JsonObject obj) {
        return new CachedPage(
                getString(obj, "sourceName"),
                getString(obj, "canonicalUrl"),
                getString(obj, "title"),
                getString(obj, "modId"),
                getString(obj, "pageModVersion"),
                getString(obj, "pageMcVersion"),
                getString(obj, "extractedText"),
                getLong(obj, "fetchedAtMs", 0L));
    }

    private static JsonObject serializeModIdentity(CachedModIdentity id) {
        JsonObject obj = new JsonObject();
        obj.addProperty("modId", id.modId());
        obj.addProperty("modName", id.modName());
        obj.addProperty("projectId", id.projectId());
        obj.addProperty("slug", id.slug());
        obj.addProperty("confirmed", id.confirmed());
        obj.addProperty("wikiUrl", id.wikiUrl());
        obj.addProperty("sourceUrl", id.sourceUrl());
        obj.addProperty("issuesUrl", id.issuesUrl());
        JsonArray urls = new JsonArray();
        for (String u : id.matchedUrls()) {
            urls.add(u);
        }
        obj.add("matchedUrls", urls);
        obj.addProperty("fetchedAtMs", id.fetchedAtMs());
        return obj;
    }

    private static CachedModIdentity deserializeModIdentity(JsonObject obj) {
        List<String> matchedUrls = new ArrayList<>();
        JsonArray arr = obj.getAsJsonArray("matchedUrls");
        if (arr != null) {
            for (JsonElement el : arr) {
                if (el != null && el.isJsonPrimitive()) {
                    matchedUrls.add(el.getAsString());
                }
            }
        }
        return new CachedModIdentity(
                getString(obj, "modId"),
                getString(obj, "modName"),
                getString(obj, "projectId"),
                getString(obj, "slug"),
                getBoolean(obj, "confirmed", false),
                getString(obj, "wikiUrl"),
                getString(obj, "sourceUrl"),
                getString(obj, "issuesUrl"),
                matchedUrls,
                getLong(obj, "fetchedAtMs", 0L));
    }

    private static String getString(JsonObject obj, String member) {
        JsonElement el = obj.get(member);
        return (el != null && el.isJsonPrimitive()) ? el.getAsString() : "";
    }

    private static long getLong(JsonObject obj, String member, long fallback) {
        JsonElement el = obj.get(member);
        if (el == null || !el.isJsonPrimitive()) {
            return fallback;
        }
        try {
            return el.getAsLong();
        } catch (NumberFormatException | UnsupportedOperationException ex) {
            return fallback;
        }
    }

    private static boolean getBoolean(JsonObject obj, String member, boolean fallback) {
        JsonElement el = obj.get(member);
        if (el == null || !el.isJsonPrimitive()) {
            return fallback;
        }
        try {
            return el.getAsBoolean();
        } catch (UnsupportedOperationException ex) {
            return fallback;
        }
    }

    private static long computeExpiresAtMs(long nowMs, long ttlSeconds) {
        long clampedTtl = Math.max(1L, ttlSeconds);
        if (clampedTtl > (Long.MAX_VALUE - nowMs) / 1000L) {
            return Long.MAX_VALUE;
        }
        return nowMs + clampedTtl * 1000L;
    }

    private static String hashKey(String... parts) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) {
                    md.update((byte) 0x1F);
                }
                String part = parts[i] == null ? "" : parts[i];
                md.update(part.getBytes(StandardCharsets.UTF_8));
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String normLower(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    private static String normTrim(String s) {
        return s == null ? "" : s.trim();
    }

    private static String normHost(String host) {
        String lower = normLower(host);
        int end = lower.length();
        while (end > 0 && lower.charAt(end - 1) == '.') {
            end--;
        }
        return lower.substring(0, end);
    }

    private static void writeAtomic(Path target, byte[] bytes) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = Files.createTempFile(parent, target.getFileName().toString() + ".", ".tmp");
        try {
            Files.write(tmp, bytes, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            deleteQuietly(tmp);
            throw ex;
        }
    }

    private static void deleteQuietly(Path path) {
        if (path != null) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ignored) {
                // Best-effort cleanup.
            }
        }
    }

    private static Path resolveProductionCacheDir() {
        try {
            Path gameDir = resolveFmlGameDir();
            if (gameDir != null) {
                return gameDir.resolve(".aria_runtime").resolve("external_knowledge_cache");
            }
        } catch (Throwable ignored) {
            // Outside FML runtime (e.g., plain JUnit tests), fall back to local isolated directory.
        }
        return Path.of(".aria_runtime", "external_knowledge_cache");
    }

    private static Path resolveFmlGameDir() {
        return FMLPaths.GAMEDIR.get();
    }
}
