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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.regex.Pattern;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/** Reads only the installed mod's own client assets, never world data or player resource packs. */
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
                    + "|unlocked (?:by|after)|剧透|任务|解锁|需要完成进度|需要完成成就");
    private static final TypeAdapter<JsonObject> OBJECT = new Gson().getAdapter(JsonObject.class);
    private long generation;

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
        int remaining = TOTAL_BYTES;
        int files = 0;
        for (String dir : List.of("lang", "book", "manual", "patchouli_books")) {
            if (remaining <= 0 || files >= 8192) break;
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
                if (remaining <= 0 || files >= 8192) {
                    if (mods.containsKey(mod)) mods.get(mod).complete = false;
                    continue;
                }
                if (!allowed(location)) continue;
                if (dir.equals("patchouli_books")) {
                    // Modern books often keep metadata in server data. Never infer visibility from assets alone.
                    var metadata = stacks.get(location.withPath(bookRoot(path) + "book.json"));
                    if (metadata == null || metadata.stream().noneMatch(r -> owns(r, mod))) continue;
                }
                Resource resource = entry.getValue().reversed().stream()
                        .filter(r -> owns(r, mod)).findFirst().orElse(null);
                if (resource == null) continue;
                ModFiles data = mods.computeIfAbsent(mod, ignored -> new ModFiles());
                if (data.remaining <= 0 || data.texts.size() >= 512) {
                    // An omitted translation may carry a gate, so never use a partial guide tree.
                    data.complete = false;
                    continue;
                }
                int limit = Math.min(Math.min(data.remaining, remaining), (dir.equals("lang") ? LANG_BYTES : ARTICLE_BYTES) + 1);
                files++;
                int charged = limit;
                String text = "";
                try (InputStream stream = resource.open()) {
                    byte[] bytes = stream.readNBytes(limit);
                    charged = bytes.length;
                    if (charged < limit) text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                } catch (IOException | RuntimeException malformed) {
                    // Keep unreadable paths present: a bad localized category must not bypass a gate.
                }
                remaining -= charged;
                data.remaining -= charged;
                data.texts.put(path, text);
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

    private static boolean owns(Resource resource, String namespace) {
        // NeoForge ResourcePackLoader assigns mod/<id>[,<id>...] and the matching KnownPack.
        var info = resource.source().location();
        return info != null && info.source() == PackSource.DEFAULT && info.id().startsWith("mod/")
                && info.knownPackInfo().filter(k -> k.namespace().equals("neoforge") && k.id().equals(info.id())).isPresent()
                && Arrays.asList(info.id().substring(4).split(",")).contains(namespace);
    }

    private static final class ModFiles {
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

        private static boolean restricted(String raw) {
            return RESTRICTED_TEXT.matcher(LocalGuideIndex.stripMarkup(raw)).find();
        }

        List<Article> articles(String mod) {
            if (!complete) return List.of();
            List<Article> articles = new ArrayList<>();
            for (var file : texts.entrySet()) {
                String path = file.getKey();
                String slug = path.substring(path.lastIndexOf('/') + 1, path.lastIndexOf('.'));
                if (path.endsWith(".txt")) {
                    String raw = file.getValue().strip();
                    boolean chinese = path.contains("/zh_cn/");
                    String other = texts.get(chinese ? path.replace("/zh_cn/", "/en_us/")
                            : path.replace("/en_us/", "/zh_cn/"));
                    if (raw.isEmpty() || restricted(raw)) continue;
                    if (other != null && (other.isBlank() || restricted(other))) continue;
                    String line = raw.lines().findFirst().orElse("").strip();
                    String title = line.length() <= 64 && raw.length() > line.length() ? line : slug.replace('_', ' ');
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

        private void addEntry(String mod, String path, String slug, List<Article> articles) {
            String book = bookRoot(path);
            JsonObject metadata = object(book + "book.json");
            if (!publicFields(metadata, BOOK)
                    || (metadata.has("use_resource_pack") && !metadata.get("use_resource_pack").getAsBoolean())
                    || (metadata.has("i18n") && metadata.get("i18n").getAsBoolean())) return;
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
            return new Article(slug, string(entry.get("name")), text.toString(), chinese);
        }

        private static boolean publicFields(JsonObject obj, Set<String> allowed) {
            if (obj == null || !allowed.containsAll(obj.keySet())) return false;
            if (allowed.contains("name") && string(obj.get("name")).isBlank()) return false;
            return obj.entrySet().stream().allMatch(e -> e.getKey().equals("pages")
                    || (e.getValue().isJsonPrimitive() && !restricted(string(e.getValue()))));
        }

        private static String string(JsonElement element) {
            return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()
                    ? element.getAsString() : "";
        }
    }
}
