package com.aria.companion.client.dialogue;

import static com.aria.companion.client.dialogue.W3UxCameraAndLifecycleTest.setMinecraftInstance;
import static com.aria.companion.client.dialogue.W3UxDialogueBehaviorAndIsolationTest.countOccurrences;
import static com.aria.companion.client.dialogue.W3UxDialogueBehaviorAndIsolationTest.extractTooltipText;
import static com.aria.companion.client.dialogue.W3UxDialogueLayoutTest.*;
import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.client.dialogue.DialogueSplitLayout.Rect;
import com.aria.companion.game.CompanionEquipmentMenu;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.PlanningCompanionId;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.locale.Language;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Headless JUnit 5 tests for Wave 4 companion equipment UI, layout, lang parity,
 * {@link OnlyIn} isolation, and chat/command/busy-emitter invariants.
 */
final class Wave4CompanionEquipmentUiTest {

    private static final Map<String, Integer> W4_LANG_KEYS = new LinkedHashMap<>();

    static {
        W4_LANG_KEYS.put("screen.aria.dialogue.equipment", 0);
        W4_LANG_KEYS.put("screen.aria.dialogue.equipment.tooltip", 0);
        W4_LANG_KEYS.put("screen.aria.dialogue.equipment.tooltip_absent", 0);
        W4_LANG_KEYS.put("screen.aria.dialogue.equipment.tooltip_busy", 0);
        W4_LANG_KEYS.put("screen.aria.equipment.title", 1);
        W4_LANG_KEYS.put("screen.aria.equipment.back_to_dialogue", 0);
        W4_LANG_KEYS.put("screen.aria.equipment.armor_hidden_note", 0);
        W4_LANG_KEYS.put("screen.aria.equipment.stats.hp", 2);
        W4_LANG_KEYS.put("screen.aria.equipment.stats.armor", 1);
        W4_LANG_KEYS.put("screen.aria.equipment.stats.attack", 1);
        W4_LANG_KEYS.put("screen.aria.equipment.slot.head", 0);
        W4_LANG_KEYS.put("screen.aria.equipment.slot.chest", 0);
        W4_LANG_KEYS.put("screen.aria.equipment.slot.legs", 0);
        W4_LANG_KEYS.put("screen.aria.equipment.slot.feet", 0);
        W4_LANG_KEYS.put("screen.aria.equipment.slot.mainhand", 0);
        W4_LANG_KEYS.put("screen.aria.equipment.slot.offhand", 0);
        W4_LANG_KEYS.put("message.aria.equipment_too_far", 1);
        W4_LANG_KEYS.put("message.aria.equipment_unavailable", 0);
    }

    private Language originalLanguage;

    @BeforeAll
    static synchronized void bootstrap() {
        SharedConstants.tryDetectVersion();
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void setUp() {
        this.originalLanguage = Language.getInstance();
        Language.inject(emptyFallbackLanguage());
    }

    @AfterEach
    void tearDown() {
        Language.inject(this.originalLanguage);
        resetGlobalClientState();
    }

    @Test
    void equipmentButtonFitsWithoutOverlapAcrossAllSupportedWidthsInBothLocales() throws Exception {
        Font font = createHeadlessFont();
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Map<String, String> en = loadLangFileStrict("en_us.json");
        int minModeW = Math.max(
                font.width(zh.get("screen.aria.dialogue.mode_toggle_following")),
                font.width(en.get("screen.aria.dialogue.mode_toggle_following"))) + 4;
        int minSummonW = Math.max(
                font.width(zh.get("screen.aria.dialogue.summon")),
                font.width(en.get("screen.aria.dialogue.summon"))) + 4;
        int minEquipW = Math.max(
                font.width(zh.get("screen.aria.dialogue.equipment")),
                font.width(en.get("screen.aria.dialogue.equipment"))) + 4;

        for (int w = 320; w <= 1280; w++) {
            for (int h : new int[] {240, 360}) {
                for (boolean onb : new boolean[] {false, true}) {
                    for (boolean pin : new boolean[] {false, true}) {
                        DialogueSplitLayout layout = DialogueSplitLayout.compute(w, h, onb, pin);
                        String ctx = w + "x" + h + " onb=" + onb + " pin=" + pin;
                        Rect mode = layout.modeToggleButton();
                        Rect summon = layout.summonButton();
                        Rect equip = layout.equipmentButton();

                        assertEquals(mode.y(), summon.y(), ctx + " mode/summon row");
                        assertEquals(summon.y(), equip.y(), ctx + " summon/equip row");
                        assertEquals(mode.height(), equip.height(), ctx + " equip height matches");
                        assertTrue(mode.right() <= summon.x(), ctx + " mode left of summon");
                        assertTrue(summon.right() <= equip.x(), ctx + " summon left of equip");
                        assertStrictlyInside(equip, layout.panel(), ctx + " equip inside panel");
                        assertTrue(mode.width() >= minModeW, ctx + " modeW=" + mode.width() + " < " + minModeW);
                        assertTrue(summon.width() >= minSummonW, ctx + " summonW=" + summon.width() + " < " + minSummonW);
                        assertTrue(equip.width() >= minEquipW, ctx + " equipW=" + equip.width() + " < " + minEquipW);
                        assertTrue(equip.height() >= 14, ctx + " equipH=" + equip.height());
                    }
                }
            }
        }
    }

    @Test
    void equipmentButtonStateTooltipsAndInjectableClickHandler() throws Exception {
        Font font = createHeadlessFont();
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Language.inject(mapLanguage(zh));

        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(DEFAULT_SESSION);
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
        AtomicReference<CompanionHudSnapshot> snap = new AtomicReference<>(presentSnapshot("aria", "Aria"));
        AtomicInteger clicks = new AtomicInteger();

        AriaDialogueScreen screen = new AriaDialogueScreen(
                state,
                port,
                DialogueOpenOrigin.KEYBOARD,
                () -> null,
                snap::get,
                s -> {},
                null,
                clicks::incrementAndGet);
        initScreen(screen, font, 480, 270);

        Button equipBtn = findButtonByKey(screen, "screen.aria.dialogue.equipment");
        assertTrue(equipBtn.active, "Enabled when companion is present and calm");
        assertEquals(zh.get("screen.aria.dialogue.equipment.tooltip"), extractTooltipText(equipBtn.getTooltip()));

        findSingleEditBox(screen).setValue("暂存草稿");
        equipBtn.onPress();
        assertEquals(1, clicks.get());
        assertEquals("暂存草稿", state.getDraftInput(), "Draft must be persisted before opening equipment");

        // Busy in combat disables button and blocks handler invocation.
        snap.set(new CompanionHudSnapshot(true, COMPANION_UUID, "aria", "Aria", 30.0F, 40.0F, "follow", "alert", true));
        screen.tick();
        assertFalse(equipBtn.active, "Disabled when companion is busy in combat");
        assertEquals(zh.get("screen.aria.dialogue.equipment.tooltip_busy"), extractTooltipText(equipBtn.getTooltip()));
        equipBtn.onPress();
        assertEquals(1, clicks.get());

        // Absent disables button and blocks handler invocation.
        snap.set(CompanionHudSnapshot.absent("aria", "Aria"));
        screen.tick();
        assertFalse(equipBtn.active, "Disabled when companion is absent");
        assertEquals(zh.get("screen.aria.dialogue.equipment.tooltip_absent"), extractTooltipText(equipBtn.getTooltip()));
        equipBtn.onPress();
        assertEquals(1, clicks.get());

        // Returning to present & calm re-enables button.
        snap.set(presentSnapshot("ember", "Ember"));
        screen.tick();
        assertTrue(equipBtn.active);
        equipBtn.onPress();
        assertEquals(2, clicks.get());

        // Default hook is safe with no Minecraft instance.
        assertFalse(UxClientHooks.requestOpenEquipment());
    }

    @Test
    void companionEquipmentScreenHeadlessBoundsNullSafetyAndBackToDialogueOrder() throws Exception {
        Font font = createHeadlessFont();
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Map<String, String> en = loadLangFileStrict("en_us.json");

        Constructor<CompanionEquipmentMenu> ctor = CompanionEquipmentMenu.class.getDeclaredConstructor(
                MenuType.class, int.class, Inventory.class, int.class,
                com.aria.companion.game.AriaCompanionEntity.class, PlanningCompanionId.class, boolean.class);
        ctor.setAccessible(true);

        for (var locale : List.of(Map.entry("zh_cn", zh), Map.entry("en_us", en))) {
            Language.inject(mapLanguage(locale.getValue()));
            Inventory inv = new Inventory(null);
            CompanionEquipmentMenu menu = ctor.newInstance(null, 3, inv, -1, null, null, false);
            menu.setData(0, 14);
            menu.setData(1, 115);

            List<String> events = new ArrayList<>();
            CompanionEquipmentScreen screen = new CompanionEquipmentScreen(
                    menu,
                    inv,
                    Component.translatable("screen.aria.equipment.title", "Ember"),
                    () -> events.add("openDialogue"));
            initScreen(screen, font, 320, 240);

            Rect screenBounds = new Rect(0, 0, 320, 240);
            Rect panel = new Rect(screen.getGuiLeft(), screen.getGuiTop(), screen.getXSize(), screen.getYSize());
            assertInsideOrEqual(panel, screenBounds, locale.getKey() + " panel fits 320x240");

            Button backBtn = findButtonByKey(screen, "screen.aria.equipment.back_to_dialogue");
            assertStrictlyInside(widgetRect(backBtn), panel, locale.getKey() + " backBtn inside panel");
            List<String> fitIssues = new ArrayList<>();
            collectButtonFitIssue(backBtn, font, fitIssues);
            assertTrue(fitIssues.isEmpty(), locale.getKey() + " backBtn fit: " + fitIssues);

            // Preview, stats card, and all 42 slot frames must be pairwise disjoint inside panel.
            List<NamedRect> regions = new ArrayList<>();
            regions.add(new NamedRect("preview", new Rect(
                    CompanionEquipmentScreen.PREVIEW_X, CompanionEquipmentScreen.PREVIEW_Y,
                    CompanionEquipmentScreen.PREVIEW_W, CompanionEquipmentScreen.PREVIEW_H)));
            regions.add(new NamedRect("stats", new Rect(
                    CompanionEquipmentScreen.STATS_X, CompanionEquipmentScreen.STATS_Y,
                    CompanionEquipmentScreen.STATS_W, CompanionEquipmentScreen.STATS_H)));
            for (var slot : menu.slots) {
                regions.add(new NamedRect("slot" + slot.index, new Rect(slot.x - 1, slot.y - 1, 18, 18)));
            }
            assertPairwiseDisjoint(regions, locale.getKey() + " equipment screen regions");

            // Null-companion renderBg and renderLabels succeed and stay inside panel bounds.
            RecordingGuiGraphics bg = RecordingGuiGraphics.create();
            screen.renderBg(bg, 0.0F, 100, 100);
            assertFalse(bg.drawnRects.isEmpty());
            for (Rect r : bg.drawnRects) {
                assertInsideOrEqual(r, panel, locale.getKey() + " renderBg draw");
            }

            RecordingGuiGraphics labels = RecordingGuiGraphics.create();
            screen.renderLabels(labels, 100, 100);
            assertTrue(labels.drawnTexts.stream().anyMatch(t -> t.text().contains("14")),
                    locale.getKey() + " should display synced armor 14");
            assertTrue(labels.drawnTexts.stream().anyMatch(t -> t.text().contains("11.5")),
                    locale.getKey() + " should display synced attack 11.5");
            assertTrue(labels.drawnTexts.stream().anyMatch(t -> t.text().contains("--/--")),
                    locale.getKey() + " should display --/-- HP when companion is null");
            for (DrawnText dt : labels.drawnTexts) {
                assertTrue(dt.x() >= 0 && dt.x() + font.width(dt.text()) <= screen.getXSize(),
                        locale.getKey() + " label exceeds panel width: " + dt);
            }

            // Back-to-dialogue closes the container BEFORE opening the dialogue screen.
            CloseRecordingPlayer stubPlayer = allocateWithoutConstructor(CloseRecordingPlayer.class);
            stubPlayer.events = events;
            CloseRecordingMinecraft stubMc = allocateWithoutConstructor(CloseRecordingMinecraft.class);
            stubMc.player = stubPlayer;
            stubMc.events = events;
            Field mcField = Screen.class.getDeclaredField("minecraft");
            mcField.setAccessible(true);
            mcField.set(screen, stubMc);

            backBtn.onPress();
            assertEquals(List.of("closeContainer", "setScreen:null", "openDialogue"), events);
        }

        // Formatting edge cases and empty-slot tooltips.
        assertEquals("5", CompanionEquipmentScreen.formatAttackNumber(5.0D));
        assertEquals("11.5", CompanionEquipmentScreen.formatAttackNumber(11.5D));
        assertEquals("--", CompanionEquipmentScreen.resolveCompanionName(null));
        for (int i = 0; i < CompanionEquipmentMenu.EQUIPMENT_SLOT_COUNT; i++) {
            assertNotNull(CompanionEquipmentScreen.emptySlotTooltip(i));
        }
        assertNull(CompanionEquipmentScreen.emptySlotTooltip(6));
    }

    @Test
    void onlyInIsolationLangParityNoChatCommandsAndSingleBusyEmitter() throws Exception {
        Path srcRoot = resolveMainJavaRoot();
        Path clsRoot = resolveMainClassesRoot();
        Path dialogueSrcDir = srcRoot.resolve("client/dialogue");
        Path dialogueClsDir = clsRoot.resolve("client/dialogue");

        // CompanionEquipmentScreen and every nested/synthetic class must carry @OnlyIn(Dist.CLIENT).
        try (Stream<Path> stream = Files.list(dialogueClsDir)) {
            List<Path> screenClasses = stream.filter(p -> {
                        String fn = p.getFileName().toString();
                        return fn.equals("CompanionEquipmentScreen.class")
                                || (fn.startsWith("CompanionEquipmentScreen$") && fn.endsWith(".class"));
                    })
                    .sorted()
                    .toList();
            assertFalse(screenClasses.isEmpty());
            for (Path clsFile : screenClasses) {
                String fn = clsFile.getFileName().toString();
                String fqcn = "com.aria.companion.client.dialogue." + fn.substring(0, fn.length() - ".class".length());
                Class<?> cls = Class.forName(fqcn);
                OnlyIn onlyIn = cls.getAnnotation(OnlyIn.class);
                assertNotNull(onlyIn, fqcn + " missing @OnlyIn(Dist.CLIENT)");
                assertEquals(Dist.CLIENT, onlyIn.value(), fqcn + " must be Dist.CLIENT");
            }
        }

        // UxClientHooks wires RegisterMenuScreensEvent -> CompanionEquipmentScreen::new.
        String hooksSrc = stripJavaComments(Files.readString(dialogueSrcDir.resolve("UxClientHooks.java"), StandardCharsets.UTF_8));
        assertTrue(hooksSrc.contains("RegisterMenuScreensEvent"));
        assertTrue(hooksSrc.contains("CompanionEquipmentScreen::new"));
        assertTrue(hooksSrc.contains("PacketDistributor.sendToServer"));

        // Zero sendChat / sendCommand / sendUnsignedCommand anywhere in client/dialogue sources or bytecode.
        List<String> forbiddenChat = List.of("sendChat", "sendCommand", "sendUnsignedCommand");
        try (Stream<Path> stream = Files.list(dialogueSrcDir)) {
            for (Path src : stream.filter(p -> p.toString().endsWith(".java")).toList()) {
                String code = stripJavaComments(Files.readString(src, StandardCharsets.UTF_8));
                for (String token : forbiddenChat) {
                    assertFalse(code.contains(token), src.getFileName() + " contains " + token);
                }
            }
        }
        try (Stream<Path> stream = Files.list(dialogueClsDir)) {
            for (Path cls : stream.filter(p -> p.toString().endsWith(".class")).toList()) {
                for (String utf8 : extractConstantPoolUtf8(Files.readAllBytes(cls))) {
                    for (String token : forbiddenChat) {
                        assertFalse(utf8.contains(token), cls.getFileName() + " bytecode contains " + token);
                    }
                }
            }
        }

        // Single companion_busy emitter in game/AriaCompanionEntity.java.
        List<String> busyHits = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(srcRoot)) {
            for (Path file : walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".java"))
                    .sorted()
                    .toList()) {
                if (stripJavaComments(Files.readString(file, StandardCharsets.UTF_8)).contains("companion_busy")) {
                    busyHits.add(srcRoot.relativize(file).toString().replace('\\', '/'));
                }
            }
        }
        assertEquals(List.of("game/AriaCompanionEntity.java"), busyHits);

        // Exact lang key, order, and placeholder parity (lower-bounded so future waves can add keys).
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Map<String, String> en = loadLangFileStrict("en_us.json");
        assertTrue(zh.size() >= 111 + W4_LANG_KEYS.size(),
                "Expected at least " + (111 + W4_LANG_KEYS.size()) + " keys, got " + zh.size());
        assertEquals(zh.size(), en.size());
        assertEquals(List.copyOf(zh.keySet()), List.copyOf(en.keySet()));
        assertEquals("Armor applies; outfit & held items show.", en.get("screen.aria.equipment.armor_hidden_note"));
        for (var entry : W4_LANG_KEYS.entrySet()) {
            String key = entry.getKey();
            int expected = entry.getValue();
            assertTrue(zh.containsKey(key), "Missing zh_cn key: " + key);
            assertTrue(en.containsKey(key), "Missing en_us key: " + key);
            assertFalse(zh.get(key).isBlank(), "Blank zh_cn key: " + key);
            assertFalse(en.get(key).isBlank(), "Blank en_us key: " + key);
            assertEquals(expected, countOccurrences(zh.get(key), "%s"), "zh_cn %s mismatch: " + key);
            assertEquals(expected, countOccurrences(en.get(key), "%s"), "en_us %s mismatch: " + key);
        }
    }

    @Test
    void requestOpenEquipmentGuardsDisconnectedChannelAndPostsTooFarNotice() throws Exception {
        Minecraft originalMc = Minecraft.getInstance();
        try {
            CloseRecordingPlayer stubPlayer = allocateWithoutConstructor(CloseRecordingPlayer.class);
            CloseRecordingMinecraft stubMc = allocateWithoutConstructor(CloseRecordingMinecraft.class);
            stubMc.player = stubPlayer;
            setMinecraftInstance(stubMc);

            // Null ClientPacketListener.
            assertFalse(UxClientHooks.requestOpenEquipment());

            // Disconnected Connection (null Netty channel) must return false without calling hasChannel.
            StubPacketListener listener = allocateWithoutConstructor(StubPacketListener.class);
            listener.conn = new Connection(PacketFlow.CLIENTBOUND);
            listener.failOnHasChannel = true;
            stubMc.connection = listener;
            assertFalse(UxClientHooks.requestOpenEquipment());
            assertEquals(0, listener.hasChannelCalls);

            // Connected channel without aria:open_companion_equipment registered returns false.
            StubConnection openConn = new StubConnection(true);
            listener.conn = openConn;
            listener.failOnHasChannel = false;
            listener.hasChannelResult = false;
            assertFalse(UxClientHooks.requestOpenEquipment());
            assertEquals(1, listener.hasChannelCalls);
        } finally {
            setMinecraftInstance(originalMc);
        }

        // Too-far guard posts localized notice to DialogueViewState only strictly beyond 8 blocks (64.0 sq).
        for (String langFile : List.of("zh_cn.json", "en_us.json")) {
            Map<String, String> lang = loadLangFileStrict(langFile);
            Language.inject(mapLanguage(lang));
            DialogueViewState state = new DialogueViewState();
            assertFalse(UxClientHooks.rejectEquipmentIfTooFar(64.0D, "Ember", state));
            assertEquals("", state.getStatusNotice());
            assertTrue(UxClientHooks.rejectEquipmentIfTooFar(64.01D, "Ember", state));
            assertEquals(String.format(lang.get("message.aria.equipment_too_far"), "Ember"), state.getStatusNotice());
        }
    }

    private static final class StubConnection extends Connection {
        private final boolean connected;

        private StubConnection(boolean connected) {
            super(PacketFlow.CLIENTBOUND);
            this.connected = connected;
        }

        @Override
        public boolean isConnected() {
            return this.connected;
        }
    }

    private static final class StubPacketListener extends ClientPacketListener {
        Connection conn;
        boolean failOnHasChannel;
        boolean hasChannelResult;
        int hasChannelCalls;

        private StubPacketListener() {
            super(null, null, null);
        }

        @Override
        public Connection getConnection() {
            return this.conn;
        }

        @Override
        public boolean hasChannel(CustomPacketPayload.Type<?> type) {
            this.hasChannelCalls++;
            if (this.failOnHasChannel) {
                throw new AssertionError("hasChannel must not be called on a disconnected Connection");
            }
            return this.hasChannelResult;
        }
    }

    private static final class CloseRecordingPlayer extends LocalPlayer {
        List<String> events;

        private CloseRecordingPlayer() {
            super(null, null, null, null, null, false, false);
        }

        @Override
        public void closeContainer() {
            events.add("closeContainer");
        }
    }

    private static final class CloseRecordingMinecraft extends Minecraft {
        List<String> events;
        ClientPacketListener connection;

        private CloseRecordingMinecraft() {
            super(null);
        }

        @Override
        public ClientPacketListener getConnection() {
            return this.connection;
        }

        @Override
        public void setScreen(Screen guiScreen) {
            events.add("setScreen:" + (guiScreen == null ? "null" : guiScreen.getClass().getSimpleName()));
        }
    }
}
