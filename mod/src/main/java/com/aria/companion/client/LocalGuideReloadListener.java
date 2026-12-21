package com.aria.companion.client;

import com.aria.companion.tools.LocalGuideIndex;
import com.aria.companion.tools.LocalGuideIndex.Article;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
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
    private static final int MOD_BYTES = 2 << 20;
    private static final int TOTAL_BYTES = 32 << 20;
    private static final String LOCALE = "(?:zh_cn|en_us)";
    private static final String PART = "[a-z0-9_-]{1,80}";
    private static final Pattern PUBLIC_PATH = Pattern.compile(
            "lang/" + LOCALE + "\\.json|(?:book/(?:animal_dictionary|manual|field_guide)|manual)/"
                    + LOCALE + "/" + PART + "\\.txt|patchouli_books/" + PART + "/(?:book|"
                    + LOCALE + "/(?:entries|categories)/(?:" + PART + "/){0,3}" + PART + ")\\.json");
    private static final Pattern RESTRICTED_PATH = Pattern.compile(
            "(?:^|[/_-])(?:advancements?|quest(?:book|line)?s?|spoilers?|secrets?|hidden|locked|gated|private|players?|users?|progression)(?:[./_-]|$)");
    private static final Pattern RESTRICTED_TEXT = Pattern.compile(
            "(?i)\\b(?:advancements?|quest(?:book|line)?s?|spoilers?|secrets?|hidden|locked|gated|prerequisites?)\\b"
                    + "|unlocked (?:by|after)|剧透|隐藏|任务|解锁|需要完成进度|需要完成成就");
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
        for (String dir : List.of("lang", "book", "manual", "patchouli_books")) {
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
                        boolean visible = data.publicBook(resource.source(), metadata, asset, budget);
                        data.books.put(root, visible ? resource.source() : null);
                    }
                    if (data.books.get(root) != resource.source()) {
                        data.books.put(root, null); // Never combine a category, translation or gate from another pack.
                        continue;
                    }
                }
                if (!budget.reserve(data)) continue;
                int max = dir.equals("lang") ? LANG_BYTES : ARTICLE_BYTES;
                data.texts.put(path, budget.read(data, resource::open, max));
            }
        }
        mods.forEach((mod, data) -> builder.addMod(mod, data.names("en_us"), data.names("zh_cn"), data.articles(mod)));
        return builder.build();
    }

    private static boolean allowed(ResourceLocation id) {
        String path = id.getPath();
        return path.length() <= 200 && PUBLIC_PATH.matcher(path).matches() && !RESTRICTED_PATH.matcher(path).find();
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

    private static final class Budget {
        int remaining = TOTAL_BYTES;
        int files;

        boolean full() {
            return remaining <= 0 || files >= 8192;
        }

        boolean reserve(ModFiles data) {
            if (full() || data.remaining <= 0 || data.texts.size() + data.books.size() >= 512) {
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
        final Map<String, PackResources> books = new LinkedHashMap<>();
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

        // Some public field guides wrap Chinese in the middle of names. Decode only the
        // documented layout marker, not arbitrary tags, before checking either translation.
        private static final Pattern HAN_WRAP = Pattern.compile("(?<=\\p{IsHan})\\s++(?=\\p{IsHan})");

        private static String unwrap(String raw) {
            return HAN_WRAP.matcher(LocalGuideIndex.stripMarkup(raw)).replaceAll("");
        }

        private static String manualText(String raw) {
            String text = unwrap(raw.replace("<NEWLINE>", "\n"));
            return RESTRICTED_TEXT.matcher(text).find() ? "" : text;
        }

        private static boolean restricted(String raw) {
            return RESTRICTED_TEXT.matcher(unwrap(raw)).find();
        }

        List<Article> articles(String mod) {
            if (!complete) return List.of();
            List<Article> articles = new ArrayList<>();
            for (var file : texts.entrySet()) {
                String path = file.getKey();
                String slug = path.substring(path.lastIndexOf('/') + 1, path.lastIndexOf('.'));
                if (path.endsWith(".txt")) {
                    String source = file.getValue().strip();
                    String raw = manualText(source);
                    boolean chinese = path.contains("/zh_cn/");
                    String other = texts.get(chinese ? path.replace("/zh_cn/", "/en_us/")
                            : path.replace("/en_us/", "/zh_cn/"));
                    if (raw.isBlank() || (other != null && manualText(other).isBlank())) continue;
                    String line = source.lines().findFirst().orElse("").strip();
                    String title = !source.contains("<NEWLINE>") && line.length() <= 64 && source.length() > line.length()
                            ? line : slug.replace('_', ' ');
                    articles.add(new Article(slug, title, raw, chinese));
                } else if (path.startsWith("patchouli_books/") && path.contains("/en_us/entries/")) {
                    addEntry(mod, path, slug, articles);
                }
            }
            return articles;
        }

        // Only plain text in a known public book and top-level category. Unknown flags, gates,
        // parents, custom pages and missing base metadata all fail closed, in either language.
        private static final Set<String> BOOK = Set.of("name", "landing_text", "version", "subtitle", "icon",
                "model", "book_texture", "creative_tab", "use_resource_pack", "show_progress", "i18n");
        private static final Set<String> CATEGORY = Set.of("name", "description", "icon", "sortnum");
        private static final Set<String> ENTRY = Set.of("name", "category", "icon", "sortnum", "pages");
        private static final Set<String> PAGE = Set.of("type", "title", "text");

        private boolean publicBook(PackResources owner, ResourceLocation id, Resource asset, Budget budget) {
            // Patchouli 1.20+ stores only book.json in data/. Never query a world/server manager.
            try {
                var server = owner.getResource(PackType.SERVER_DATA, id);
                if (server != null && asset != null) return false;
                if (server == null && (asset == null || asset.source() != owner)) return false;
                String raw = budget.read(this, server != null ? server : asset::open, ARTICLE_BYTES);
                return publicMetadata(raw, server != null);
            } catch (IOException | RuntimeException malformed) {
                return false;
            }
        }

        // Read flat metadata directly: a JSON tree would silently overwrite duplicate visibility flags.
        private static boolean publicMetadata(String raw, boolean modern) throws IOException {
            try (JsonReader reader = new JsonReader(new StringReader(raw))) {
                Set<String> seen = new HashSet<>();
                reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    if (!BOOK.contains(key) || !seen.add(key)) return false;
                    if (key.equals("use_resource_pack") || key.equals("i18n") || key.equals("show_progress")) {
                        boolean value = reader.nextBoolean();
                        if ((key.equals("use_resource_pack") && !value) || (key.equals("i18n") && value)) return false;
                    } else if (key.equals("version") && reader.peek() == JsonToken.NUMBER) {
                        reader.nextInt();
                    } else {
                        if (reader.peek() != JsonToken.STRING) return false;
                        String value = reader.nextString();
                        if ((key.equals("name") && value.isBlank()) || restricted(value)) return false;
                    }
                }
                reader.endObject();
                return reader.peek() == JsonToken.END_DOCUMENT && seen.contains("name")
                        && (!modern || seen.contains("use_resource_pack"));
            }
        }

        private void addEntry(String mod, String path, String slug, List<Article> articles) {
            String book = bookRoot(path);
            if (books.get(book) == null) return;
            JsonObject entry = object(path);
            if (!publicFields(entry, ENTRY)) return;
            String category = string(entry.get("category"));
            if (!category.startsWith(mod + ":")) return;
            String categoryPath = "/categories/" + category.substring(mod.length() + 1) + ".json";
            if (!publicFields(object(book + "en_us" + categoryPath), CATEGORY)) return;
            String translatedCategory = book + "zh_cn" + categoryPath;
            if (texts.containsKey(translatedCategory) && !publicFields(object(translatedCategory), CATEGORY)) return;
            Article original = article(entry, slug, false);
            if (original == null) return;
            String translated = path.replace("/en_us/entries/", "/zh_cn/entries/");
            if (texts.containsKey(translated)) {
                JsonObject local = object(translated);
                if (!publicFields(local, ENTRY) || !category.equals(string(local.get("category")))) return;
                Article chinese = article(local, slug, true);
                if (chinese == null) return;
                articles.add(chinese);
            }
            articles.add(original);
        }

        private static Article article(JsonObject entry, String slug, boolean chinese) {
            if (!entry.has("pages") || !entry.get("pages").isJsonArray()) return null;
            StringBuilder text = new StringBuilder();
            for (JsonElement element : entry.getAsJsonArray("pages")) {
                if (!element.isJsonObject()) return null;
                JsonObject page = element.getAsJsonObject();
                String type = string(page.get("type"));
                if (!publicFields(page, PAGE) || !(type.equals("patchouli:text") || type.equals("text"))
                        || string(page.get("text")).isBlank()) return null;
                text.append(string(page.get("title"))).append(' ').append(string(page.get("text"))).append(' ');
            }
            String body = unwrap(text.toString());
            if (body.isBlank() || RESTRICTED_TEXT.matcher(body).find()) return null;
            return new Article(slug, string(entry.get("name")), body, chinese);
        }

        private static boolean publicFields(JsonObject obj, Set<String> allowed) {
            if (obj == null || !allowed.containsAll(obj.keySet())) return false;
            if (allowed.contains("name") && string(obj.get("name")).isBlank()) return false;
            return obj.entrySet().stream().allMatch(e -> switch (e.getKey()) {
                case "pages" -> e.getValue().isJsonArray();
                case "sortnum" -> e.getValue().isJsonPrimitive() && e.getValue().getAsJsonPrimitive().isNumber();
                default -> e.getValue().isJsonPrimitive() && e.getValue().getAsJsonPrimitive().isString()
                        && !restricted(e.getValue().getAsString());
            });
        }

        private static String string(JsonElement element) {
            return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()
                    ? element.getAsString() : "";
        }
    }
}
