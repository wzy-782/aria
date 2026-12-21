package com.aria.companion.client;

import static com.aria.companion.tools.LocalGuideIndex.englishName;
import static com.aria.companion.tools.LocalGuideIndex.lookup;
import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.tools.LocalGuideIndex;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.AbstractPackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.KnownPack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.server.packs.resources.MultiPackResourceManager;
import net.minecraft.server.packs.resources.PreparableReloadListener.PreparationBarrier;
import net.minecraft.server.packs.resources.ResourceManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class LocalGuideReloadListenerTest {
    private static final PreparationBarrier READY = new PreparationBarrier() {
        @Override public <T> CompletableFuture<T> wait(T prepared) {
            return CompletableFuture.completedFuture(prepared);
        }
    };
    private final LocalGuideReloadListener listener = new LocalGuideReloadListener();

    @AfterEach
    void reset() {
        LocalGuideIndex.EMPTY.publish();
    }

    @Test
    void actualResourceManagerReadsOnlyOwnedModAssetsAndUsesBothLocales() {
        Pack official = new Pack("wisp", "mod/wisp,sibling", PackSource.DEFAULT);
        official.add("lang/en_us.json", """
                {"item.wisp.gong":"Fog Bell", "block.wisp.kettle":"Clay Boiler", "entity.wisp.owl":"Sky Owl",
                 "item.wisp.invalid":{"text":"Do not flatten"},"item.alien.foo":"Wrong Namespace"}
                """);
        official.add("lang/zh_cn.json", "{\"item.wisp.gong\":\"雾铃\"}");
        official.add("book/animal_dictionary/zh_cn/owl.txt", "天鸮\n黎明时摇响§a雾铃§r，会引来天鸮。");
        official.add("book/animal_dictionary/en_us/owl.txt", "Sky Owl\nRinging a Fog Bell will attract an owl.");
        official.add("manual/en_us/clay_boiler.txt", "Clay Boiler\nOpen the steam valve.");
        for (String path : List.of("manual/en_us/hidden.txt", "book/quests/en_us/gong.txt", "manual/en_us/user.nbt",
                "book/animal_dictionary/zh_cn/secret_notes.txt", "book/animal_dictionary/zh_cn/player/gong.txt",
                "advancements/en_us/gong.json", "lang/fr_fr.json", "manual/en_us/../player/gong.txt")) {
            official.add(path, "Private");
        }
        Pack player = new Pack("wisp", "file/custom", PackSource.DEFAULT);
        Pack server = new Pack("wisp", "mod/wisp", PackSource.SERVER);
        Pack foreign = new Pack("wisp", "mod/notwisp", PackSource.DEFAULT);
        Pack unidentified = new Pack("wisp", "mod/wisp", PackSource.DEFAULT, Optional.empty());
        for (Pack other : List.of(player, server, foreign, unidentified)) {
            other.add("lang/en_us.json", "{\"item.wisp.gong\":\"Wrong Name\"}");
            other.add("manual/en_us/gong.txt", "Not for indexing");
        }
        try (var resources = manager(official, player, server, foreign, unidentified)) {
            load(resources);
        }
        assertEquals(5, official.opened.size(), official.opened.toString());
        assertTrue(player.opened.isEmpty() && server.opened.isEmpty() && foreign.opened.isEmpty() && unidentified.opened.isEmpty());
        assertEquals("Fog Bell", englishName("wisp:gong", "ITEM"));
        assertEquals("Sky Owl", englishName("wisp:owl", "ENTITY"));
        assertEquals("Clay Boiler", englishName("wisp:kettle", "BLOCK"));
        assertEquals("", englishName("wisp:invalid", "ITEM"));
        assertEquals("", englishName("alien:foo", "ITEM"));
        assertTrue(lookup("wisp:gong", "ITEM").orElseThrow().text().contains("摇响雾铃"));
        assertEquals("天鸮", lookup("wisp:owl", "ENTITY").orElseThrow().title());
        assertTrue(lookup("wisp:owl", "ITEM").isEmpty());
        assertTrue(lookup("wisp:kettle", "BLOCK").orElseThrow().text().contains("steam valve"));
    }

    @Test
    void aRestrictedOrUnreadableManualCannotLeakThroughItsOtherLocale() {
        Pack pack = new Pack("wisp");
        pack.add("manual/en_us/orbit.txt", "Orbit\nUnl§aocked by an advancement.");
        pack.add("manual/zh_cn/orbit.txt", "星轨\n转动三圈。");
        pack.add("manual/en_us/quartz.txt", "Quartz\nUse it at dawn.");
        pack.add("manual/zh_cn/quartz.txt", "石英\n完成前置任\u200B务后解锁。");
        pack.add("manual/en_us/lens.txt", "Lens\nSpo$(bold)iler$(): turn it twice.");
        pack.add("manual/zh_cn/lens.txt", "透镜\n转两圈。");
        pack.add("manual/en_us/rod.txt", "Rod\nCan be lit.");
        pack.add("manual/zh_cn/rod.txt", null);
        pack.add("book/field_guide/zh_cn/nightjar.txt", "夜鹰\n用§6青玉笛§r引来夜鹰。");
        pack.add("lang/zh_cn.json", "{\"item.wisp.flute\":\"青玉笛\"}");
        try (var resources = manager(pack)) {
            load(resources);
        }
        for (String id : List.of("orbit", "quartz", "rod", "lens")) {
            assertTrue(lookup("wisp:" + id, "ITEM").isEmpty(), id);
        }
        assertEquals("夜鹰", lookup("wisp:flute", "ITEM").orElseThrow().title());
        assertEquals("", englishName("wisp:flute", "ITEM"));
    }

    @Test
    void patchouliRequiresPositiveVisibilityAcrossBookCategoryEntryPageAndTranslation() {
        Pack pack = new Pack("wisp");
        String root = "patchouli_books/notebook/";
        String categories = root + "en_us/categories/";
        String entries = root + "en_us/entries/";
        String plain = """
                {"name":"Making light","category":"wisp:tools","icon":"wisp:irrelevant",
                 "pages":[{"type":"patchouli:text","text":"$(bold)Turn$() the dial.$(br2)Keep it dry."}]}
                """;
        pack.add(root + "book.json", "{\"name\":\"Field Notes\",\"version\":1}");
        pack.add(categories + "tools.json", "{\"name\":\"Tools\"}");
        pack.add(categories + "rank.json", "{\"name\":\"Tools\",\"advancement\":\"wisp:rank\"}");
        pack.add(categories + "child.json", "{\"name\":\"Tools\",\"parent\":\"wisp:rank\"}");
        pack.add(entries + "lamp.json", plain);
        pack.add(entries + "wick.json", plain);
        pack.add(root + "zh_cn/entries/wick.json", plain.replace("Making light", "灯芯")
                .replace("$(bold)Turn$() the dial.$(br2)Keep it dry.", "旋转开关。"));
        pack.add(entries + "m.json", plain.replace("\"text\"", "\"advancement\":\"wisp:rank\",\"text\""));
        pack.add(categories + "notes.json", "{\"name\":\"Spoiler section\"}");
        pack.add(entries + "k.json", plain.replace("tools", "notes"));
        pack.add(entries + "l.json", plain);
        pack.add(root + "zh_cn/entries/l.json", plain.replace("\"pages\"", "\"quest\":\"wisp:q\",\"pages\""));
        pack.add(entries + "a.json", plain.replace("tools", "rank"));
        pack.add(entries + "b.json", plain.replace("tools", "child"));
        pack.add(entries + "c.json", plain.replace("tools", "missing"));
        pack.add(entries + "d.json", plain.replace("\"pages\"", "\"advancement\":\"wisp:rank\",\"pages\""));
        pack.add(entries + "e.json", plain.replace("\"text\"", "\"flag\":\"gate\",\"text\""));
        pack.add(entries + "f.json", plain.replace("patchouli:text", "custom:quest"));
        pack.add(entries + "g.json", plain.replace("\"name\"", "\"secret\":true,\"name\""));
        pack.add(root + "zh_cn/entries/g.json", plain);
        pack.add(entries + "h.json", plain);
        pack.add(root + "zh_cn/entries/h.json", "{bad");
        pack.add(entries + "i.json", plain.replace("\"icon\":\"wisp:irrelevant\"", "\"icon\":{\"nbt\":\"private\"}"));
        pack.add("patchouli_books/other/en_us/entries/j.json", plain);
        pack.add("patchouli_books/other/en_us/categories/tools.json", "{\"name\":\"Tools\"}");
        try (var resources = manager(pack)) {
            load(resources);
            assertFalse(pack.opened.contains("patchouli_books/other/en_us/entries/j.json"));
            assertEquals("Turn the dial. Keep it dry.", lookup("wisp:lamp", "ITEM").orElseThrow().text());
            assertEquals("旋转开关。", lookup("wisp:wick", "ITEM").orElseThrow().text());
            for (String id : List.of("a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l", "m", "irrelevant")) {
                assertTrue(lookup("wisp:" + id, "ITEM").isEmpty(), id);
            }
            pack.add(root + "book.json", "{\"name\":\"Notes\",\"use_resource_pack\":false}");
            load(resources);
            assertTrue(lookup("wisp:lamp", "ITEM").isEmpty());
            pack.add(root + "book.json", "{\"name\":\"Notes\",\"advancement\":\"wisp:rank\"}");
            load(resources);
            assertTrue(lookup("wisp:lamp", "ITEM").isEmpty());
        }
    }

    @Test
    void invalidationIsImmediateIoRunsOnPreparationExecutorAndLateReloadCannotRepublish() {
        Pack pack = new Pack("wisp");
        pack.add("lang/en_us.json", "{\"item.wisp.gong\":\"Fog Bell\"}");
        try (var resources = manager(pack); var background = Executors.newSingleThreadExecutor()) {
            listener.reload(READY, resources, null, null, background, Runnable::run).join();
            assertEquals("Fog Bell", englishName("wisp:gong", "ITEM"));
            assertNotSame(Thread.currentThread(), pack.openedOn);
            assertEquals(1, pack.opened.size());
            ArrayDeque<Runnable> pending = new ArrayDeque<>();
            CompletableFuture<Void> old = listener.reload(READY, resources, null, null, pending::add, pending::add);
            assertEquals("", englishName("wisp:gong", "ITEM"));
            assertEquals(1, pack.opened.size());
            pending.remove().run();
            assertEquals("", englishName("wisp:gong", "ITEM"));
            load(ResourceManager.Empty.INSTANCE);
            pending.remove().run();
            old.join();
            assertEquals("", englishName("wisp:gong", "ITEM"));
        }
    }

    @Test
    void oversizeBrokenAndMalformedResourcesAreSkippedAndBudgetsIncludeRejectedBytes() {
        var packs = new ArrayList<Pack>();
        String huge = "X".repeat(100_000);
        for (int i = 0; i < 18; i++) {
            // Minecraft sorts by resource path before namespace. Group each mod's assets together.
            Pack pack = new Pack("bloat" + (100 + i));
            for (int j = 0; j < 80; j++) pack.add("manual/en_us/" + pack.namespace + "_file" + j + ".txt", huge);
            packs.add(pack);
        }
        Pack good = new Pack("alpha");
        good.add("lang/zh_cn.json", "{bad");
        good.add("lang/en_us.json", "{\"item.alpha.bobbin\":\"Oak Spool\"}");
        good.add("book/animal_dictionary/en_us/loom.txt", "Loom\nWind the Oak Spool clockwise.");
        good.add("book/animal_dictionary/en_us/broken.txt", null);
        packs.add(good);
        try (var resources = manager(packs.toArray(Pack[]::new))) {
            load(resources);
        }
        assertTrue(lookup("alpha:bobbin", "ITEM").isPresent());
        assertTrue(lookup("alpha:broken", "ITEM").isEmpty());
        assertTrue(lookup("bloat100:bloat100_file0", "ITEM").isEmpty());
        assertEquals(64, packs.getFirst().opened.size());
        assertEquals(2L << 20, packs.getFirst().bytesRead);
        assertTrue(packs.get(17).opened.isEmpty());
        long total = packs.stream().mapToLong(pack -> pack.bytesRead).sum();
        assertTrue(total > (31L << 20) && total <= (32L << 20), "Read " + total);
        assertTrue(packs.stream().allMatch(pack -> pack.bytesRead <= 2L << 20));
    }

    private void load(ResourceManager resources) {
        listener.reload(READY, resources, null, null, Runnable::run, Runnable::run).join();
    }

    private static MultiPackResourceManager manager(Pack... packs) {
        return new MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.<PackResources>of(packs));
    }

    /** Only the physical pack boundary is synthetic; enumeration and stacking use Minecraft. */
    private static final class Pack extends AbstractPackResources {
        final String namespace;
        final Map<String, String> data = new HashMap<>();
        final List<String> opened = new ArrayList<>();
        Thread openedOn;
        long bytesRead;

        Pack(String namespace) {
            this(namespace, "mod/" + namespace, PackSource.DEFAULT);
        }

        Pack(String namespace, String id, PackSource source) {
            this(namespace, id, source, Optional.of(new KnownPack("neoforge", id, "1")));
        }

        Pack(String namespace, String id, PackSource source, Optional<KnownPack> metadata) {
            super(new PackLocationInfo(id, Component.literal(id), source, metadata));
            this.namespace = namespace;
        }

        void add(String path, String text) {
            data.put(path, text);
        }

        @Override public void listResources(PackType type, String ns, String dir, ResourceOutput out) {
            assertEquals(PackType.CLIENT_RESOURCES, type);
            data.forEach((path, value) -> {
                if (path.startsWith(dir + "/")) {
                    out.accept(ResourceLocation.fromNamespaceAndPath(ns, path), () -> {
                        opened.add(path);
                        openedOn = Thread.currentThread();
                        if (value == null) throw new IOException("synthetic");
                        return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8)) {
                            @Override public void close() { bytesRead += pos; }
                        };
                    });
                }
            });
        }

        @Override public Set<String> getNamespaces(PackType type) { return Set.of(namespace); }
        @Override public IoSupplier<InputStream> getRootResource(String... elements) { return null; }
        @Override public IoSupplier<InputStream> getResource(PackType type, ResourceLocation location) { return null; }
        @Override public void close() {}
    }
}
