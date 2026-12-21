package com.aria.companion.client;

import com.aria.companion.tools.LocalGuideIndex;
import com.aria.companion.tools.LocalGuideIndex.Article;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.pack.PackMetadataSection;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackCompatibility;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.flag.FeatureFlagSet;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.resource.EmptyPackResources;

/** Reads only installed mod assets and their own book metadata, never world or player packs. */
@OnlyIn(Dist.CLIENT)
public final class LocalGuideReloadListener implements PreparableReloadListener {
    private static final int LANG_BYTES = 1 << 20;
    private static final int ARTICLE_BYTES = 32 << 10;
    private static final int MOD_BYTES = 4 << 20;
    private static final int TOTAL_BYTES = 32 << 20;
    private static final int MAX_MOD_FILES = 1_024;
    private static final int MAX_TOTAL_FILES = 16_384;
    private static final int MAX_MACROS = 256;
    private static final int MAX_MACRO_CHARS = 128;
    private static final int MAX_EXPANDED_CHARS = 48 << 10;
    private static final int MAX_CATEGORY_DEPTH = 4;
    private static final int MAX_JSON_DEPTH = 32;

    private static final String LOCALE = "(?:zh_cn|en_us)";
    private static final String PART = "[a-z0-9_-]{1,80}";
    private static final List<String> GUIDE_DIRS = List.of(
            "lang", "book", "manual", "patchouli_books", "guidebook", "guideme", "guide", "docs");
    private static final Pattern PUBLIC_PATH = Pattern.compile(
            "lang/" + LOCALE + "\\.json"
                    + "|(?:book/" + PART + "|manual)/" + LOCALE + "/" + PART + "\\.txt"
                    + "|(?:guidebook|guideme|guide|docs)/(?:" + PART + "/){0,4}" + PART + "\\.md"
                    + "|patchouli_books/" + PART + "/(?:book|"
                    + LOCALE + "/(?:entries|categories)/(?:" + PART + "/){0,3}" + PART + ")\\.json");
    private static final Pattern RESTRICTED_PATH = Pattern.compile(
            "(?:^|[/_-])(?:advancements?|quest(?:book|line)?s?|spoilers?|secrets?|hidden|locked|gated|private|players?|users?)(?:[./_-]|$)");
    private static final Pattern LOCALE_DIR = Pattern.compile("_?[a-z]{2}_[a-z]{2}");
    private static final Set<String> ALLOWED_LOCALE_DIRS = Set.of("en_us", "zh_cn", "_en_us", "_zh_cn");
    private static final Pattern REGISTRY_ID = Pattern.compile("[a-z0-9_-]{1,64}:[a-z0-9_./-]{1,128}");
    private static final Pattern SAFE_FLAG = Pattern.compile("[a-zA-Z0-9_.:,&|!-]{1,160}");
    private static final Pattern RESTRICTED_FLAG = Pattern.compile(
            "(?i)secret|hidden|spoiler|gate|locked|debug|advancement");
    private static final Pattern FRONTMATTER_GATE = Pattern.compile(
            "(?im)^[ \\t]*(?:(?:secret|hidden|locked)[ \\t]*:[ \\t]*(?:true|\"true\"|'true')(?=[ \\t]*(?:#|$))"
                    + "|advancement[ \\t]*:[ \\t]*(?!(?:\"[ \\t]*\"|'[ \\t]*')?[ \\t]*(?:#|$))\\S)");
    private static final Pattern MD_TITLE = Pattern.compile("(?m)^#\\s+(.+)$");
    private static final TypeAdapter<JsonObject> OBJECT = new Gson().getAdapter(JsonObject.class);
    private static final Pattern MOD_ID = Pattern.compile("[a-z][a-z0-9_]{1,63}");
    private static final PackSource CHILD_SOURCE = childSource();
    private long generation;

    // NeoForge 21.1 keeps the singleton private. Get its identity without reflection or opening a pack.
    private static PackSource childSource() {
        var empty = Component.empty();
        var pack = new Pack(new PackLocationInfo("aria", empty, PackSource.DEFAULT, Optional.empty()),
                new EmptyPackResources.EmptyResourcesSupplier(new PackMetadataSection(empty, 1)),
                new Pack.Metadata(empty, PackCompatibility.COMPATIBLE, FeatureFlagSet.of(), List.of(), false),
                new PackSelectionConfig(false, Pack.Position.TOP, false));
        return pack.withChildren(List.of(pack)).getChildren().getFirst().getPackSource();
    }

    @Override
    public synchronized CompletableFuture<Void> reload(PreparationBarrier barrier, ResourceManager resources,
            ProfilerFiller preparationProfiler, ProfilerFiller reloadProfiler, Executor background, Executor game) {
        long ticket = ++generation;
        LocalGuideIndex.EMPTY.publish();
        return CompletableFuture.supplyAsync(() -> prepare(resources), background)
                .thenCompose(barrier::wait)
                .thenAcceptAsync(index -> {
                    synchronized (this) {
                        if (ticket == generation) index.publish();
                    }
                }, game);
    }

    private static LocalGuideIndex prepare(ResourceManager resources) {
        var builder = new LocalGuideIndex.Builder();
        Map<String, ModFiles> mods = new LinkedHashMap<>();
        var budget = new Budget();
        for (String dir : GUIDE_DIRS) {
            if (budget.full()) break;
            Map<ResourceLocation, List<Resource>> stacks;
            try {
                stacks = resources.listResourceStacks(dir, LocalGuideReloadListener::allowed);
            } catch (RuntimeException unavailable) {
                continue;
            }
            for (var entry : stacks.entrySet()) {
                ResourceLocation location = entry.getKey();
                String mod = location.getNamespace();
                String path = location.getPath();
                if (budget.full()) {
                    if (mods.containsKey(mod)) mods.get(mod).complete = false;
                    continue;
                }
                if (!allowed(location)) continue;
                Resource resource = owned(entry.getValue(), mod);
                if (resource == null) continue;
                ModFiles data = mods.computeIfAbsent(mod, ignored -> new ModFiles());
                if (dir.equals("patchouli_books")) {
                    String root = bookRoot(path);
                    ResourceLocation metadata = location.withPath(root + "book.json");
                    if (location.equals(metadata)) continue; // Read once, before opening any of this book's pages.
                    if (!data.books.containsKey(root)) {
                        if (!budget.reserve(data)) continue;
                        Resource asset = owned(stacks.getOrDefault(metadata, List.of()), mod);
                        data.books.put(root, data.publicBook(resource.source(), metadata, asset, budget));
                    }
                    BookMeta meta = data.books.get(root);
                    if (meta == null || meta.owner() != resource.source()) {
                        data.books.put(root, null); // Never combine a category, translation or gate from another pack.
                        continue;
                    }
                }
                if (!budget.reserve(data)) continue;
                int max = dir.equals("lang") ? LANG_BYTES : ARTICLE_BYTES;
                data.texts.put(path, budget.read(data, resource::open, max));
            }
        }
        mods.forEach((mod, data) -> {
            Map<String, String> en = data.names("en_us");
            Map<String, String> zh = data.names("zh_cn");
            builder.addMod(mod, en, zh, data.articles(mod, en, zh));
        });
        return builder.build();
    }

    private static boolean allowed(ResourceLocation id) {
        String path = id.getPath();
        if (path.length() > 200 || !PUBLIC_PATH.matcher(path).matches() || RESTRICTED_PATH.matcher(path).find()) {
            return false;
        }
        if (path.endsWith(".md")) {
            String[] segments = path.split("/");
            for (int i = 1; i < segments.length - 1; i++) {
                if (LOCALE_DIR.matcher(segments[i]).matches() && !ALLOWED_LOCALE_DIRS.contains(segments[i])) {
                    return false;
                }
            }
        }
        return true;
    }

    private static String bookRoot(String path) {
        return path.substring(0, path.indexOf('/', "patchouli_books/".length()) + 1);
    }

    private static Resource owned(List<Resource> stack, String namespace) {
        // ResourcePackLoader uses mod/<id>[,<id>...] for both the pack and its KnownPack.
        for (Resource resource : stack.reversed()) {
            var info = resource.source().location();
            if (info == null || (info.source() != PackSource.DEFAULT && info.source() != CHILD_SOURCE)
                    || !info.id().startsWith("mod/")) continue;
            var known = info.knownPackInfo().orElse(null);
            if (known == null || !"neoforge".equals(known.namespace()) || !info.id().equals(known.id())
                    || known.version() == null || known.version().isBlank()) continue;
            var ids = List.of(info.id().substring(4).split(",", -1));
            if (ids.contains(namespace) && ids.stream().allMatch(id -> MOD_ID.matcher(id).matches())) return resource;
        }
        return null;
    }

    private record BookMeta(PackResources owner, boolean i18n, Map<String, String> macros, Pattern macroPattern) {
        static BookMeta of(PackResources owner, boolean i18n, Map<String, String> macros) {
            if (macros.isEmpty()) return new BookMeta(owner, i18n, Map.of(), null);
            List<String> keys = new ArrayList<>(macros.keySet());
            keys.sort(Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder()));
            StringBuilder regex = new StringBuilder();
            for (String k : keys) {
                if (!regex.isEmpty()) regex.append('|');
                regex.append(Pattern.quote(k));
            }
            return new BookMeta(owner, i18n, Map.copyOf(macros), Pattern.compile(regex.toString()));
        }

        /** Single non-recursive pass, longest key first; returns null if input or expansion exceeds the cap. */
        String expand(String raw, int maxChars) {
            int cap = Math.min(maxChars, MAX_EXPANDED_CHARS);
            if (raw.length() > cap) return null;
            if (macroPattern == null || raw.isEmpty()) return raw;
            Matcher m = macroPattern.matcher(raw);
            if (!m.find()) return raw;
            StringBuilder out = new StringBuilder(raw.length());
            int last = 0;
            do {
                String replacement = macros.getOrDefault(m.group(), m.group());
                if (out.length() + (m.start() - last) + replacement.length() > cap) {
                    return null;
                }
                out.append(raw, last, m.start()).append(replacement);
                last = m.end();
            } while (m.find());
            if (out.length() + (raw.length() - last) > cap) return null;
            return out.append(raw, last, raw.length()).toString();
        }
    }

    private static final class Budget {
        int remaining = TOTAL_BYTES;
        int files;

        boolean full() {
            return remaining <= 0 || files >= MAX_TOTAL_FILES;
        }

        boolean reserve(ModFiles data) {
            if (full() || data.remaining <= 0 || data.texts.size() + data.books.size() >= MAX_MOD_FILES) {
                // An omitted translation may carry a gate, so never use a partial guide tree.
                data.complete = false;
                return false;
            }
            files++;
            return true;
        }

        String read(ModFiles data, IoSupplier<InputStream> open, int max) {
            int limit = Math.min(Math.min(data.remaining, remaining), max + 1);
            int charged = limit;
            try (InputStream stream = open.get()) {
                byte[] bytes = stream.readNBytes(limit);
                charged = bytes.length;
                if (charged < limit) return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            } catch (IOException | RuntimeException malformed) {
                // Keep unreadable paths present: a bad localized category must not bypass a gate.
            } finally {
                remaining -= charged;
                data.remaining -= charged;
            }
            return "";
        }
    }

    private static final class ModFiles {
        final Map<String, BookMeta> books = new LinkedHashMap<>();
        final Map<String, String> texts = new LinkedHashMap<>();
        int remaining = MOD_BYTES;
        boolean complete = true;

        JsonObject object(String path) {
            String raw = texts.get(path);
            if (raw == null || raw.isBlank()) return null;
            try (JsonReader reader = new JsonReader(new StringReader(raw))) {
                JsonObject parsed = OBJECT.read(reader);
                return reader.peek() == JsonToken.END_DOCUMENT ? parsed : null;
            } catch (IOException | RuntimeException malformed) {
                return null;
            }
        }

        // Reject duplicate keys on every nested object so a second key cannot overwrite a Patchouli gate.
        JsonObject strictObject(String path) {
            String raw = texts.get(path);
            if (raw == null || raw.isBlank()) return null;
            try (JsonReader reader = new JsonReader(new StringReader(raw))) {
                if (reader.peek() != JsonToken.BEGIN_OBJECT) return null;
                JsonElement parsed = readStrictElement(reader, 0);
                return parsed != null && reader.peek() == JsonToken.END_DOCUMENT ? parsed.getAsJsonObject() : null;
            } catch (IOException | RuntimeException malformed) {
                return null;
            }
        }

        private static JsonElement readStrictElement(JsonReader reader, int depth) throws IOException {
            if (depth > MAX_JSON_DEPTH) return null;
            return switch (reader.peek()) {
                case BEGIN_OBJECT -> {
                    JsonObject obj = new JsonObject();
                    reader.beginObject();
                    while (reader.hasNext()) {
                        String key = reader.nextName();
                        if (obj.has(key)) yield null;
                        JsonElement value = readStrictElement(reader, depth + 1);
                        if (value == null) yield null;
                        obj.add(key, value);
                    }
                    reader.endObject();
                    yield obj;
                }
                case BEGIN_ARRAY -> {
                    JsonArray arr = new JsonArray();
                    reader.beginArray();
                    while (reader.hasNext()) {
                        JsonElement value = readStrictElement(reader, depth + 1);
                        if (value == null) yield null;
                        arr.add(value);
                    }
                    reader.endArray();
                    yield arr;
                }
                case STRING -> new JsonPrimitive(reader.nextString());
                case NUMBER -> new JsonPrimitive(reader.nextDouble());
                case BOOLEAN -> new JsonPrimitive(reader.nextBoolean());
                case NULL -> {
                    reader.nextNull();
                    yield JsonNull.INSTANCE;
                }
                default -> null;
            };
        }

        Map<String, String> names(String locale) {
            JsonObject lang = object("lang/" + locale + ".json");
            if (lang == null) return Map.of();
            Map<String, String> names = new LinkedHashMap<>();
            for (var entry : lang.entrySet()) {
                String value = string(entry.getValue());
                if (!value.isBlank()) names.put(entry.getKey(), value);
            }
            return names;
        }

        // Some public field guides wrap Chinese in the middle of names across line breaks.
        private static final Pattern HAN_WRAP = Pattern.compile("(?<=\\p{IsHan})\\s++(?=\\p{IsHan})");

        private static String unwrap(String raw) {
            return HAN_WRAP.matcher(LocalGuideIndex.stripMarkup(raw)).replaceAll("");
        }

        private static String stripFrontmatter(String source) {
            String unified = source.replace("\r\n", "\n").replace('\r', '\n');
            int firstNl = unified.indexOf('\n');
            if (firstNl < 0 || !isFrontmatterFence(unified, 0, firstNl)) return unified;
            int frontStart = firstNl + 1;
            int lineStart = frontStart;
            while (lineStart <= unified.length()) {
                int nl = unified.indexOf('\n', lineStart);
                int lineEnd = nl < 0 ? unified.length() : nl;
                if (isFrontmatterFence(unified, lineStart, lineEnd)) {
                    String front = unified.substring(frontStart, lineStart);
                    if (FRONTMATTER_GATE.matcher(front).find()) return "";
                    return nl < 0 ? "" : unified.substring(nl + 1);
                }
                if (nl < 0) break;
                lineStart = nl + 1;
            }
            return "";
        }

        private static boolean isFrontmatterFence(String s, int start, int end) {
            if (end - start < 3 || !s.startsWith("---", start)) return false;
            for (int i = start + 3; i < end; i++) {
                char c = s.charAt(i);
                if (c != ' ' && c != '\t') return false;
            }
            return true;
        }

        private static String siblingLocalePath(String path) {
            if (path.contains("/zh_cn/")) return path.replace("/zh_cn/", "/en_us/");
            if (path.contains("/en_us/")) return path.replace("/en_us/", "/zh_cn/");
            if (path.contains("/_zh_cn/")) return path.replace("/_zh_cn/", "/_en_us/");
            if (path.contains("/_en_us/")) return path.replace("/_en_us/", "/_zh_cn/");
            return null;
        }

        // Covers both paired locale dirs and GuideME root-English layouts (including nested subdirs).
        private boolean hasBlockedMarkdownSibling(String path) {
            String base = path;
            for (String loc : ALLOWED_LOCALE_DIRS) {
                String marker = "/" + loc + "/";
                int idx = path.indexOf(marker);
                if (idx >= 0) {
                    base = path.substring(0, idx) + "/" + path.substring(idx + marker.length());
                    if (isBlockedMarkdown(base)) return true;
                    break;
                }
            }
            for (int slash = base.indexOf('/'); slash >= 0; slash = base.indexOf('/', slash + 1)) {
                String prefix = base.substring(0, slash + 1);
                String suffix = base.substring(slash + 1);
                for (String loc : ALLOWED_LOCALE_DIRS) {
                    String candidate = prefix + loc + "/" + suffix;
                    if (!candidate.equals(path) && isBlockedMarkdown(candidate)) return true;
                }
            }
            return false;
        }

        private boolean isBlockedMarkdown(String path) {
            String other = texts.get(path);
            return other != null && unwrap(stripFrontmatter(other)).isBlank();
        }

        List<Article> articles(String mod, Map<String, String> en, Map<String, String> zh) {
            if (!complete) return List.of();
            List<Article> articles = new ArrayList<>();
            for (var file : texts.entrySet()) {
                String path = file.getKey();
                int dot = path.lastIndexOf('.');
                String articleId = path.substring(0, dot);
                String slug = path.substring(path.lastIndexOf('/') + 1, dot);
                if (path.endsWith(".txt")) {
                    String source = file.getValue().strip();
                    String raw = unwrap(source);
                    String sibling = siblingLocalePath(path);
                    String other = sibling == null ? null : texts.get(sibling);
                    if (raw.isBlank() || (other != null && unwrap(other).isBlank())) continue;
                    boolean chinese = path.contains("/zh_cn/");
                    String line = source.lines().findFirst().orElse("").strip();
                    String title = !source.contains("<NEWLINE>") && line.length() <= 64 && source.length() > line.length()
                            ? line : slug.replace('_', ' ');
                    articles.add(new Article(articleId, slug, title, raw, chinese, "manual", ""));
                } else if (path.endsWith(".md")) {
                    String body = stripFrontmatter(file.getValue());
                    String raw = unwrap(body);
                    if (raw.isBlank() || hasBlockedMarkdownSibling(path)) continue;
                    Matcher heading = MD_TITLE.matcher(body);
                    String title = heading.find() && heading.group(1).strip().length() <= 96
                            ? heading.group(1).strip() : slug.replace('_', ' ');
                    boolean chinese = path.contains("/zh_cn/") || path.contains("/_zh_cn/");
                    articles.add(new Article(articleId, slug, title, raw, chinese, "markdown", ""));
                } else if (path.startsWith("patchouli_books/") && path.contains("/en_us/entries/")) {
                    addEntry(mod, path, slug, en, zh, articles);
                }
            }
            return articles;
        }

        // Explicit allowlists of documented Patchouli metadata; structural gates and extend fail closed.
        private static final Set<String> BOOK_STRINGS = Set.of(
                "name", "landing_text", "subtitle", "icon", "model", "book_texture", "filler_texture",
                "crafting_texture", "text_color", "header_color", "nameplate_color", "link_color",
                "link_hover_color", "progress_bar_color", "progress_bar_background", "open_sound",
                "flip_sound", "index_icon", "custom_book_item", "creative_tab");
        private static final Set<String> BOOK_BOOLEANS = Set.of(
                "use_resource_pack", "show_progress", "i18n", "use_blocky_font", "pamphlet",
                "show_toasts", "pause_game", "dont_generate_book");
        private static final Set<String> CATEGORY = Set.of(
                "name", "description", "icon", "sortnum", "parent", "flag", "secret", "advancement");
        private static final Set<String> ENTRY = Set.of(
                "name", "category", "icon", "sortnum", "pages", "flag", "secret", "advancement",
                "priority", "read_by_default", "extra_recipe_mappings", "entry_color", "turnin");
        private static final Set<String> PAGE_TYPES = Set.of(
                "text", "patchouli:text", "spotlight", "patchouli:spotlight",
                "crafting", "patchouli:crafting", "smelting", "patchouli:smelting",
                "blasting", "patchouli:blasting", "smoking", "patchouli:smoking",
                "campfire_cooking", "patchouli:campfire_cooking",
                "stonecutting", "patchouli:stonecutting", "smithing", "patchouli:smithing",
                "image", "patchouli:image", "entity", "patchouli:entity",
                "relations", "patchouli:relations", "multiblock", "patchouli:multiblock",
                "link", "patchouli:link", "empty", "patchouli:empty");
        private static final Set<String> PAGE_STRINGS = Set.of(
                "type", "title", "text", "anchor", "name", "recipe", "recipe2",
                "entity", "multiblock_id", "url", "link_text");
        private static final Set<String> PAGE_BOOLEANS = Set.of(
                "link_recipe", "border", "rotate", "enable_visualize", "draw_filler");
        private static final Set<String> PAGE_NUMBERS = Set.of("scale", "offset", "default_rotation");
        private static final Set<String> PAGE_STRING_ARRAYS = Set.of("images", "entries");

        private BookMeta publicBook(PackResources owner, ResourceLocation id, Resource asset, Budget budget) {
            // Patchouli 1.20+ stores only book.json in data/. Never query a world/server manager.
            try {
                var server = owner.getResource(PackType.SERVER_DATA, id);
                if (server != null && asset != null) return null;
                if (server == null && (asset == null || asset.source() != owner)) return null;
                String raw = budget.read(this, server != null ? server : asset::open, ARTICLE_BYTES);
                return publicMetadata(owner, raw, server != null);
            } catch (IOException | RuntimeException malformed) {
                return null;
            }
        }

        // Read metadata via streaming reader so duplicate visibility or macro keys cannot silently overwrite.
        private static BookMeta publicMetadata(PackResources owner, String raw, boolean modern) throws IOException {
            try (JsonReader reader = new JsonReader(new StringReader(raw))) {
                Set<String> seen = new HashSet<>();
                Map<String, String> macros = new LinkedHashMap<>();
                boolean i18n = false;
                reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    if (!seen.add(key)) return null;
                    if (BOOK_BOOLEANS.contains(key)) {
                        boolean value = reader.nextBoolean();
                        if (key.equals("use_resource_pack") && !value) return null;
                        if (key.equals("i18n")) i18n = value;
                    } else if (key.equals("version")) {
                        if (reader.peek() == JsonToken.NUMBER) {
                            reader.nextInt();
                        } else if (reader.peek() == JsonToken.STRING) {
                            reader.nextString();
                        } else {
                            return null;
                        }
                    } else if (key.equals("macros")) {
                        if (reader.peek() != JsonToken.BEGIN_OBJECT) return null;
                        reader.beginObject();
                        while (reader.hasNext()) {
                            String mk = reader.nextName();
                            if (macros.size() >= MAX_MACROS || mk.isEmpty() || mk.length() > MAX_MACRO_CHARS
                                    || macros.containsKey(mk) || reader.peek() != JsonToken.STRING) {
                                return null;
                            }
                            String mv = reader.nextString();
                            if (mv.length() > MAX_MACRO_CHARS) return null;
                            macros.put(mk, mv);
                        }
                        reader.endObject();
                    } else if (key.equals("advancement_namespaces")) {
                        if (reader.peek() != JsonToken.BEGIN_ARRAY) return null;
                        reader.beginArray();
                        int count = 0;
                        while (reader.hasNext()) {
                            if (++count > 32 || reader.peek() != JsonToken.STRING) return null;
                            if (reader.nextString().length() > 64) return null;
                        }
                        reader.endArray();
                    } else if (BOOK_STRINGS.contains(key)) {
                        if (reader.peek() != JsonToken.STRING) return null;
                        String value = reader.nextString();
                        if (key.equals("name") && value.isBlank()) return null;
                    } else {
                        return null;
                    }
                }
                reader.endObject();
                if (reader.peek() != JsonToken.END_DOCUMENT || !seen.contains("name")
                        || (modern && !seen.contains("use_resource_pack"))) {
                    return null;
                }
                return BookMeta.of(owner, i18n, macros);
            }
        }

        private void addEntry(String mod, String path, String slug,
                Map<String, String> en, Map<String, String> zh, List<Article> articles) {
            String book = bookRoot(path);
            BookMeta meta = books.get(book);
            if (meta == null) return;
            JsonObject entry = strictObject(path);
            Set<String> flags = new LinkedHashSet<>();
            if (!validEntry(entry, flags)) return;
            String category = string(entry.get("category"));
            if (!validCategoryChain(mod, book, category, flags)) return;

            String translated = path.replace("/en_us/entries/", "/zh_cn/entries/");
            JsonObject local = null;
            if (texts.containsKey(translated)) {
                local = strictObject(translated);
                if (!validEntry(local, flags) || !category.equals(string(local.get("category")))) return;
            }

            String enId = path.substring(0, path.lastIndexOf('.'));
            Article original = article(entry, enId, slug, false, meta, en, en, flags);
            if (original == null) return;
            if (local != null) {
                String zhId = translated.substring(0, translated.lastIndexOf('.'));
                Article chinese = article(local, zhId, slug, true, meta, zh, en, flags);
                if (chinese == null) return;
                // Re-attach combined flags if the localized entry added a page-level module flag.
                if (!original.note().equals(chinese.note())) {
                    original = new Article(original.articleId(), original.filename(), original.title(),
                            original.text(), false, "patchouli", chinese.note());
                }
                articles.add(chinese);
            } else if (meta.i18n() && !zh.isEmpty()) {
                String zhId = translated.substring(0, translated.lastIndexOf('.'));
                Article chinese = article(entry, zhId, slug, true, meta, zh, en, flags);
                if (chinese != null && (!chinese.text().equals(original.text())
                        || !chinese.title().equals(original.title()))) {
                    articles.add(chinese);
                }
            }
            articles.add(original);
        }

        private boolean validCategoryChain(String mod, String book, String start, Set<String> flags) {
            Set<String> visited = new HashSet<>();
            String current = start;
            for (int depth = 0; depth <= MAX_CATEGORY_DEPTH; depth++) {
                if (!current.startsWith(mod + ":") || !visited.add(current)) return false;
                String categoryPath = "/categories/" + current.substring(mod.length() + 1) + ".json";
                JsonObject enCat = strictObject(book + "en_us" + categoryPath);
                if (!validCategory(enCat, flags)) return false;
                String enParent = string(enCat.get("parent"));
                String translatedCategory = book + "zh_cn" + categoryPath;
                if (texts.containsKey(translatedCategory)) {
                    JsonObject zhCat = strictObject(translatedCategory);
                    if (!validCategory(zhCat, flags) || !enParent.equals(string(zhCat.get("parent")))) return false;
                }
                if (enParent.isEmpty()) return true;
                current = enParent;
            }
            return false;
        }

        private static Article article(JsonObject entry, String articleId, String slug, boolean chinese,
                BookMeta meta, Map<String, String> localeLang, Map<String, String> enLang, Set<String> flags) {
            if (!entry.has("pages") || !entry.get("pages").isJsonArray()) return null;
            int[] remaining = {MAX_EXPANDED_CHARS};
            StringBuilder text = new StringBuilder();
            for (JsonElement element : entry.getAsJsonArray("pages")) {
                if (isString(element)) {
                    String resolved = resolveAndExpand(element.getAsString(), meta, localeLang, enLang, remaining);
                    if (resolved == null) return null;
                    appendBlock(text, unwrap(resolved));
                    if (text.length() > MAX_EXPANDED_CHARS) return null;
                    continue;
                }
                if (!element.isJsonObject()) return null;
                JsonObject page = element.getAsJsonObject();
                if (!validPage(page, flags)) return null;
                String type = string(page.get("type"));
                if (!PAGE_TYPES.contains(type)) return null;
                if (type.equals("empty") || type.equals("patchouli:empty")) continue;

                String rawTitle = string(page.get("title"));
                if (rawTitle.isBlank()) rawTitle = string(page.get("name"));
                String title = resolveAndExpand(rawTitle, meta, localeLang, enLang, remaining);
                if (title == null) return null;
                String pageText = resolveAndExpand(string(page.get("text")), meta, localeLang, enLang, remaining);
                if (pageText == null) return null;
                if (!title.isBlank()) appendBlock(text, unwrap(title));
                if (!pageText.isBlank()) appendBlock(text, unwrap(pageText));
                if (type.equals("link") || type.equals("patchouli:link")) {
                    // Never expose external URLs from link pages.
                    String linkText = resolveAndExpand(string(page.get("link_text")), meta, localeLang, enLang, remaining);
                    if (linkText == null) return null;
                    if (!linkText.isBlank()) appendBlock(text, unwrap(linkText));
                }
                appendRef(text, "item", extractItemId(page.get("item")));
                appendRef(text, "entity", string(page.get("entity")));
                appendRef(text, "recipe", string(page.get("recipe")));
                appendRef(text, "recipe", string(page.get("recipe2")));
                if (text.length() > MAX_EXPANDED_CHARS) return null;
            }
            String body = text.toString().strip();
            if (body.isBlank()) return null;
            String name = resolveAndExpand(string(entry.get("name")), meta, localeLang, enLang, remaining);
            if (name == null || name.isBlank()) return null;
            String note = flags.isEmpty() ? "" : "[条件模块/配置: " + String.join(", ", flags) + "]";
            return new Article(articleId, slug, name, body, chinese, "patchouli", note);
        }

        private static String resolveAndExpand(
                String raw, BookMeta meta, Map<String, String> localeLang, Map<String, String> enLang, int[] remaining) {
            if (raw.isEmpty()) return "";
            String resolved = meta.i18n()
                    ? localeLang.getOrDefault(raw, enLang.getOrDefault(raw, raw))
                    : raw;
            String expanded = meta.expand(resolved, remaining[0]);
            if (expanded == null) return null;
            remaining[0] -= expanded.length();
            return expanded;
        }

        private static void appendBlock(StringBuilder out, String value) {
            if (value.isBlank()) return;
            if (!out.isEmpty()) out.append('\n');
            out.append(value);
        }

        private static void appendRef(StringBuilder out, String kind, String id) {
            if (!id.isEmpty() && REGISTRY_ID.matcher(id).matches()) {
                appendBlock(out, "[" + kind + ": " + id + "]");
            }
        }

        private static String extractItemId(JsonElement element) {
            if (isString(element)) return element.getAsString();
            if (element != null && element.isJsonObject()) {
                return string(element.getAsJsonObject().get("item"));
            }
            return "";
        }

        private static boolean validCategory(JsonObject obj, Set<String> flags) {
            if (obj == null || !CATEGORY.containsAll(obj.keySet()) || string(obj.get("name")).isBlank()) return false;
            if (!checkGates(obj, flags)) return false;
            for (var e : obj.entrySet()) {
                String k = e.getKey();
                if (k.equals("flag") || k.equals("secret") || k.equals("advancement")) continue;
                if (k.equals("sortnum")) {
                    if (!isNumber(e.getValue())) return false;
                } else if (!isString(e.getValue())) {
                    return false;
                }
            }
            return true;
        }

        private static boolean validEntry(JsonObject obj, Set<String> flags) {
            if (obj == null || !ENTRY.containsAll(obj.keySet()) || string(obj.get("name")).isBlank()) return false;
            if (!checkGates(obj, flags)) return false;
            for (var e : obj.entrySet()) {
                JsonElement v = e.getValue();
                boolean ok = switch (e.getKey()) {
                    case "flag", "secret", "advancement" -> true;
                    case "pages" -> v.isJsonArray();
                    case "sortnum" -> isNumber(v);
                    case "priority", "read_by_default" -> isBoolean(v);
                    case "extra_recipe_mappings" -> v.isJsonObject() && v.getAsJsonObject().size() <= 64
                            && v.getAsJsonObject().entrySet().stream().allMatch(m -> isNumber(m.getValue()));
                    default -> isString(v);
                };
                if (!ok) return false;
            }
            return true;
        }

        private static boolean validPage(JsonObject obj, Set<String> flags) {
            if (obj == null || !checkGates(obj, flags)) return false;
            for (var e : obj.entrySet()) {
                String k = e.getKey();
                JsonElement v = e.getValue();
                if (k.equals("flag") || k.equals("secret") || k.equals("advancement")) continue;
                if (PAGE_STRINGS.contains(k)) {
                    if (!isString(v)) return false;
                } else if (PAGE_BOOLEANS.contains(k)) {
                    if (!isBoolean(v)) return false;
                } else if (PAGE_NUMBERS.contains(k)) {
                    if (!isNumber(v)) return false;
                } else if (PAGE_STRING_ARRAYS.contains(k)) {
                    if (!v.isJsonArray() || v.getAsJsonArray().size() > 32) return false;
                    for (JsonElement item : v.getAsJsonArray()) {
                        if (!isString(item)) return false;
                    }
                } else if (k.equals("item")) {
                    if (!isString(v) && !(v.isJsonObject() && v.getAsJsonObject().has("item")
                            && isString(v.getAsJsonObject().get("item")))) {
                        return false;
                    }
                } else if (k.equals("multiblock")) {
                    if (!v.isJsonObject()) return false;
                } else {
                    return false;
                }
            }
            return true;
        }

        private static boolean checkGates(JsonObject obj, Set<String> flags) {
            if (obj.has("advancement")) {
                JsonElement adv = obj.get("advancement");
                if (!isString(adv) || !adv.getAsString().isBlank()) return false;
            }
            if (obj.has("secret")) {
                JsonElement secret = obj.get("secret");
                if (!isBoolean(secret) || secret.getAsBoolean()) return false;
            }
            if (obj.has("flag")) {
                JsonElement flagEl = obj.get("flag");
                if (!isString(flagEl)) return false;
                String flag = flagEl.getAsString().strip();
                if (!flag.isEmpty()) {
                    if (!SAFE_FLAG.matcher(flag).matches() || RESTRICTED_FLAG.matcher(flag).find()) return false;
                    flags.add(flag);
                }
            }
            return true;
        }

        private static boolean isString(JsonElement element) {
            return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString();
        }

        private static boolean isBoolean(JsonElement element) {
            return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isBoolean();
        }

        private static boolean isNumber(JsonElement element) {
            return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber();
        }

        private static String string(JsonElement element) {
            return isString(element) ? element.getAsString() : "";
        }
    }
}
