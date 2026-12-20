package com.aria.companion.client.dialogue;

import static com.aria.companion.client.dialogue.W3UxCameraAndLifecycleTest.StubClientLevel;
import static com.aria.companion.client.dialogue.W3UxCameraAndLifecycleTest.StubLocalPlayer;
import static com.aria.companion.client.dialogue.W3UxCameraAndLifecycleTest.setMinecraftInstance;
import static com.aria.companion.client.dialogue.W3UxDialogueBehaviorAndIsolationTest.MutableCloudConfigPort;
import static com.aria.companion.client.dialogue.W3UxDialogueBehaviorAndIsolationTest.countOccurrences;
import static com.aria.companion.client.dialogue.W3UxDialogueBehaviorAndIsolationTest.extractTooltipText;
import static com.aria.companion.client.dialogue.W3UxDialogueLayoutTest.*;
import static com.aria.companion.client.dialogue.W3bUxPinningAndHudTest.renderWithoutWidgets;
import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.client.dialogue.DialogueSplitLayout.Rect;
import com.aria.companion.external.ExternalKnowledgeSettings;
import com.aria.companion.game.ActiveCompanionRegistry;
import com.aria.companion.game.CompanionSelectNetwork;
import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.aria.companion.protocol.PlanningCompanionId;
import com.mojang.blaze3d.platform.InputConstants;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.locale.Language;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

/**
 * Headless JUnit 5 tests for Wave 4B Track 2: Layer-1A {@link CompanionSelectScreen} copy and ban
 * list, multi-resolution layout (including {@link AriaSettingsScreen} header), child-screen
 * lifecycle/abandonment/reopen, polling &amp; channel guards, {@link OnlyIn} isolation, and lang parity.
 */
final class Wave4BCompanionSelectUiTest {

    private static final int BASE_LANG_KEY_COUNT = 137;
    private static final String STORED_SECRET = "sk-test-w4b2-stored-1234567890";
    private static final String TRANSIENT_SECRET = "sk-test-w4b2-transient-0987654321";

    private static final int[][] SWEEP_SIZES = {
        {320, 240},
        {427, 240},
        {640, 360},
        {854, 480},
        {1280, 720}
    };

    private static final Map<String, String> EXPECTED_SELECT_ZH = new LinkedHashMap<>();
    private static final Map<String, String> EXPECTED_SELECT_EN = new LinkedHashMap<>();
    private static final List<String> NEW_KEYS = List.of(
            "screen.aria.settings.companions",
            "screen.aria.settings.companions_tooltip",
            "screen.aria.settings.companions_tooltip_unavailable",
            "screen.aria.select.title",
            "screen.aria.select.shared_note",
            "screen.aria.select.aria.desc",
            "screen.aria.select.ember.desc",
            "screen.aria.select.lyra.desc",
            "screen.aria.select.isolation_note",
            "screen.aria.select.active_badge",
            "screen.aria.select.choose",
            "screen.aria.select.back",
            "screen.aria.select.send_failed");

    static {
        EXPECTED_SELECT_ZH.put("screen.aria.select.title", "选择同行旅伴");
        EXPECTED_SELECT_ZH.put(
                "screen.aria.select.shared_note",
                "三人都能帮助你了解整合包、规划冒险。同一时刻只有一位旅伴同行。");
        EXPECTED_SELECT_ZH.put("screen.aria.select.aria.desc", "随和，有旅行经验，善于利用手边的东西。");
        EXPECTED_SELECT_ZH.put("screen.aria.select.ember.desc", "务实，喜欢动手，碰上陌生机器总想弄懂它。");
        EXPECTED_SELECT_ZH.put("screen.aria.select.lyra.desc", "随性，对新奇的魔法和当地的甜点都感兴趣。");
        EXPECTED_SELECT_ZH.put("screen.aria.select.isolation_note", "每位旅伴在本存档中各自保留独立的记忆与装备。");
        EXPECTED_SELECT_ZH.put("screen.aria.select.active_badge", "当前同行");
        EXPECTED_SELECT_ZH.put("screen.aria.select.choose", "选择同行");
        EXPECTED_SELECT_ZH.put("screen.aria.select.back", "返回");
        EXPECTED_SELECT_ZH.put("screen.aria.select.send_failed", "当前无法切换旅伴，请确认已进入存档。");

        EXPECTED_SELECT_EN.put("screen.aria.select.title", "Choose Companion");
        EXPECTED_SELECT_EN.put(
                "screen.aria.select.shared_note",
                "All three can help you learn the modpack and plan adventures. Only one companion travels with you at a time.");
        EXPECTED_SELECT_EN.put(
                "screen.aria.select.aria.desc",
                "Easygoing, well-traveled, and resourceful with whatever is at hand.");
        EXPECTED_SELECT_EN.put(
                "screen.aria.select.ember.desc",
                "Practical and hands-on; always wants to figure out an unfamiliar machine.");
        EXPECTED_SELECT_EN.put(
                "screen.aria.select.lyra.desc",
                "Relaxed and curious about unfamiliar magic and local sweets.");
        EXPECTED_SELECT_EN.put(
                "screen.aria.select.isolation_note",
                "Each companion keeps separate memories and gear in this save.");
        EXPECTED_SELECT_EN.put("screen.aria.select.active_badge", "Active");
        EXPECTED_SELECT_EN.put("screen.aria.select.choose", "Select");
        EXPECTED_SELECT_EN.put("screen.aria.select.back", "Back");
        EXPECTED_SELECT_EN.put(
                "screen.aria.select.send_failed",
                "Cannot switch companion right now; make sure you are in a world.");
    }

    private static final List<String> LAYER_1A_BANNED_TERMS = List.of(
            "地理测绘", "远地勘察", "特别事务", "总局", "测绘局", "局里",
            "公文", "印章", "外派", "岁", "19", "24", "26", "27", "七年",
            "托马斯", "埃德温", "第四座城", "银印", "返程", "417", "检疫", "失联",
            "作坊", "父母", "弟弟", "父亲", "妹妹", "姐姐", "学院", "讲义", "账簿",
            "延期", "教授", "学徒", "面包",
            "财产调查", "合伙", "毕业设计", "延缓衰老", "替代者", "意识融合", "值班员", "共享梦境",
            "author_only", "save_observed", "数据库",
            "好感度", "关系值", "装备栏", "装备页",
            "bureau", "agency", "quarantine", "years old", "brother", "sister",
            "parents", "father", "workshop", "academy", "stamp", "official", "ledger",
            "affection", "affinity", "relationship", "curios", "amber", "lira");

    private static final Pattern BANNED_AGE_WORD = Pattern.compile("\\bage\\b", Pattern.CASE_INSENSITIVE);

    private Language originalLanguage;
    private Minecraft originalMinecraft;

    @BeforeAll
    static synchronized void bootstrap() {
        Language preserved = Language.getInstance();
        try {
            SharedConstants.tryDetectVersion();
            if (LoadingModList.get() == null) {
                LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
            }
            Bootstrap.bootStrap();
        } finally {
            if (preserved != null) {
                Language.inject(preserved);
            }
        }
    }

    @BeforeEach
    void setUp() {
        this.originalLanguage = Language.getInstance();
        this.originalMinecraft = Minecraft.getInstance();
        Language.inject(emptyFallbackLanguage());
        resetGlobalClientState();
    }

    @AfterEach
    void tearDown() throws Exception {
        setMinecraftInstance(this.originalMinecraft);
        Language.inject(this.originalLanguage);
        resetGlobalClientState();
    }

    @Test
    void exactModule22CopyAndStrictLayer1ABanList() throws Exception {
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Map<String, String> en = loadLangFileStrict("en_us.json");

        assertEquals("旅伴", zh.get("screen.aria.settings.companions"));
        assertEquals("Companions", en.get("screen.aria.settings.companions"));
        for (var entry : EXPECTED_SELECT_ZH.entrySet()) {
            assertEquals(entry.getValue(), zh.get(entry.getKey()), "zh_cn mismatch for " + entry.getKey());
        }
        for (var entry : EXPECTED_SELECT_EN.entrySet()) {
            assertEquals(entry.getValue(), en.get(entry.getKey()), "en_us mismatch for " + entry.getKey());
        }

        // Scan all screen.aria.select.* and screen.aria.settings.companions* entries in ZH and EN.
        int scannedKeys = 0;
        for (String key : zh.keySet()) {
            if (key.startsWith("screen.aria.select.") || key.startsWith("screen.aria.settings.companions")) {
                scannedKeys++;
                assertNoBannedTerms("zh_cn:" + key, zh.get(key));
                assertNoBannedTerms("en_us:" + key, en.get(key));
                assertNoBannedTerms("key:" + key, key);
            }
        }
        assertTrue(scannedKeys >= NEW_KEYS.size(), "Expected at least " + NEW_KEYS.size() + " scanned keys");

        // Scan all compiled CONSTANT_String entries in CompanionSelectScreen.class (handles escapes and text blocks).
        byte[] classBytes = Files.readAllBytes(
                resolveMainClassesRoot().resolve("client/dialogue/CompanionSelectScreen.class"));
        List<String> cpStrings = extractConstantPoolStrings(classBytes);
        assertFalse(cpStrings.isEmpty());
        for (var entry : EXPECTED_SELECT_ZH.entrySet()) {
            assertTrue(cpStrings.contains(entry.getKey()), "Missing CONSTANT_String key: " + entry.getKey());
            assertTrue(cpStrings.contains(entry.getValue()), "Missing CONSTANT_String fallback: " + entry.getValue());
        }
        for (String literal : cpStrings) {
            assertNoBannedTerms("CompanionSelectScreen.class string", literal);
        }
    }

    @Test
    void layoutSweepForCompanionSelectAndSettingsHeader(@TempDir Path tempDir) throws Exception {
        ExternalKnowledgeSettings.setSharedOverrideForTesting(new ExternalKnowledgeSettings(
                () -> tempDir.resolve("ext.json"), k -> null, k -> null));
        Font font = createHeadlessFont();
        Map<String, Map<String, String>> locales = new LinkedHashMap<>();
        locales.put("zh_cn", loadLangFileStrict("zh_cn.json"));
        locales.put("en_us", loadLangFileStrict("en_us.json"));

        List<Executable> checks = new ArrayList<>();
        for (var locale : locales.entrySet()) {
            String loc = locale.getKey();
            Map<String, String> lang = locale.getValue();
            Language injected = mapLanguage(lang);

            for (int[] size : SWEEP_SIZES) {
                int w = size[0];
                int h = size[1];

                // 1. CompanionSelectScreen across all 3 active companions (Ember is widest name) and sendFailed flag.
                for (PlanningCompanionId active : PlanningCompanionId.values()) {
                    for (boolean triggerFail : new boolean[] {false, true}) {
                        String ctx = "select " + loc + " " + w + "x" + h + " active=" + active + " fail=" + triggerFail;
                        checks.add(() -> {
                            Language.inject(injected);
                            CompanionSelectScreen screen = new CompanionSelectScreen(
                                    null, () -> active, id -> false, () -> true);
                            initScreen(screen, font, w, h);
                            assertFalse(screen.isPauseScreen(), ctx);
                            assertTrue(screen.shouldCloseOnEsc(), ctx);

                            if (triggerFail) {
                                PlanningCompanionId other = active == PlanningCompanionId.ARIA
                                        ? PlanningCompanionId.EMBER
                                        : PlanningCompanionId.ARIA;
                                screen.getSelectButton(other).onPress();
                                assertTrue(screen.isSendFailed(), ctx);
                            }

                            Rect screenRect = new Rect(0, 0, w, h);
                            Rect panelRect = new Rect(
                                    (int) readField(screen, "panelX"),
                                    (int) readField(screen, "panelY"),
                                    (int) readField(screen, "panelW"),
                                    (int) readField(screen, "panelH"));
                            assertInsideOrEqual(panelRect, screenRect, ctx + " panel");

                            int[] cardXs = (int[]) readField(screen, "cardX");
                            int[] cardWs = (int[]) readField(screen, "cardW");
                            int cardY = (int) readField(screen, "cardY");
                            int cardH = (int) readField(screen, "cardH");
                            int cardPad = (int) readField(screen, "cardPad");
                            int descTop = (int) readField(screen, "cardDescTop");
                            int descBottom = (int) readField(screen, "cardDescBottom");
                            int badgeY = (int) readField(screen, "cardBadgeY");
                            int cardDividerY = (int) readField(screen, "cardDividerY");
                            int footerY = (int) readField(screen, "footerY");

                            List<NamedRect> cardRects = new ArrayList<>();
                            PlanningCompanionId[] ids = PlanningCompanionId.values();
                            for (int i = 0; i < ids.length; i++) {
                                Rect cr = new Rect(cardXs[i], cardY, cardWs[i], cardH);
                                assertStrictlyInside(cr, panelRect, ctx + " card " + ids[i]);
                                cardRects.add(new NamedRect("card-" + ids[i], cr));
                                Button selBtn = screen.getSelectButton(ids[i]);
                                assertNotNull(selBtn, ctx + " missing button " + ids[i]);
                                assertStrictlyInside(widgetRect(selBtn), cr, ctx + " btn inside card " + ids[i]);
                            }
                            assertPairwiseDisjoint(cardRects, ctx + " cards");

                            List<NamedRect> buttonRects = new ArrayList<>();
                            List<String> fitIssues = new ArrayList<>();
                            for (GuiEventListener child : screen.children()) {
                                if (child instanceof AbstractWidget widget && widget.visible) {
                                    Rect r = widgetRect(widget);
                                    assertStrictlyInside(r, panelRect, ctx + " widget " + widget.getMessage().getString());
                                    buttonRects.add(new NamedRect("btn:" + widget.getMessage().getString(), r));
                                    if (widget instanceof Button btn) {
                                        collectButtonFitIssue(btn, font, fitIssues);
                                    }
                                }
                            }
                            assertEquals(4, buttonRects.size(), ctx + " button count");
                            assertTrue(fitIssues.isEmpty(), ctx + " fit: " + String.join("; ", fitIssues));
                            assertPairwiseDisjoint(buttonRects, ctx + " buttons");

                            RecordingGuiGraphics gg = renderWithoutWidgets(screen);
                            assertEquals(0, gg.scissorDepth, ctx + " balanced scissors");
                            for (Rect sc : gg.scissors) {
                                assertStrictlyInside(sc, panelRect, ctx + " scissor");
                            }

                            // Every drawn text stays inside panel and never overlaps any button or any other text.
                            List<NamedRect> allTextAndButtons = new ArrayList<>(buttonRects);
                            for (int i = 0; i < gg.drawnTexts.size(); i++) {
                                DrawnText dt = gg.drawnTexts.get(i);
                                Rect tr = new Rect(dt.x(), dt.y(), font.width(dt.text()), font.lineHeight);
                                assertStrictlyInside(tr, panelRect, ctx + " text '" + dt.text() + "'");
                                allTextAndButtons.add(new NamedRect("txt#" + i + ":" + dt.text(), tr));
                            }
                            assertPairwiseDisjoint(allTextAndButtons, ctx + " texts+buttons");

                            // Full untruncated names, single active badge inside the active card, no overlap with badge box.
                            String badgeStr = lang.get("screen.aria.select.active_badge");
                            List<DrawnText> badges = gg.drawnTexts.stream()
                                    .filter(t -> badgeStr.equals(t.text()))
                                    .toList();
                            assertEquals(1, badges.size(), ctx + " expected exactly 1 active badge");
                            int activeIdx = active.ordinal();
                            Rect activeCard = cardRects.get(activeIdx).rect();
                            DrawnText badgeDraw = badges.get(0);
                            Rect badgeTextRect = new Rect(
                                    badgeDraw.x(), badgeDraw.y(), font.width(badgeDraw.text()), font.lineHeight);
                            assertStrictlyInside(badgeTextRect, activeCard, ctx + " badge inside active card");
                            boolean compact = (boolean) readField(screen, "compact");
                            int badgePadX = compact ? 3 : 5;
                            Rect badgeBox = new Rect(
                                    badgeDraw.x() - badgePadX, badgeY,
                                    font.width(badgeStr) + badgePadX * 2, 13);
                            assertTrue(badgeBox.bottom() <= cardDividerY, ctx + " badge above divider");
                            assertTrue(cardDividerY < descTop, ctx + " divider above descTop");

                            for (int i = 0; i < ids.length; i++) {
                                String name = ids[i].displayName();
                                List<DrawnText> nameHits = gg.drawnTexts.stream()
                                        .filter(t -> name.equals(t.text()))
                                        .toList();
                                assertEquals(1, nameHits.size(), ctx + " untruncated name " + name);
                                DrawnText nh = nameHits.get(0);
                                Rect nameRect = new Rect(nh.x(), nh.y(), font.width(name), font.lineHeight);
                                assertStrictlyInside(nameRect, cardRects.get(i).rect(), ctx + " name in card");
                                if (i == activeIdx) {
                                    assertFalse(nameRect.overlaps(badgeBox), ctx + " name overlaps badge box");
                                }

                                // Every character of each card description fits unclipped inside its desc region.
                                Rect descRegion = new Rect(
                                        cardXs[i] + cardPad, descTop,
                                        cardWs[i] - cardPad * 2, descBottom - descTop);
                                StringBuilder renderedDesc = new StringBuilder();
                                for (DrawnText dt : gg.drawnTexts) {
                                    if (dt.scissored() && dt.x() >= descRegion.x() && dt.x() < descRegion.right()
                                            && dt.y() >= descRegion.y() && dt.y() < descRegion.bottom()) {
                                        Rect tr = new Rect(dt.x(), dt.y(), font.width(dt.text()), font.lineHeight);
                                        assertInsideOrEqual(tr, descRegion, ctx + " desc line " + ids[i]);
                                        renderedDesc.append(dt.text());
                                    }
                                }
                                String expectedDesc = lang.get("screen.aria.select." + ids[i].id() + ".desc");
                                assertEquals(
                                        expectedDesc.replace(" ", ""),
                                        renderedDesc.toString().replace(" ", ""),
                                        ctx + " unclipped desc for " + ids[i]);
                            }

                            // shared_note, isolation_note, and optional send_failed are completely rendered without clipping.
                            String renderedShared = gg.drawnTexts.stream()
                                    .filter(t -> !t.scissored() && t.y() > (int) readFieldUnchecked(screen, "headerDividerY")
                                            && t.y() < cardY)
                                    .map(DrawnText::text)
                                    .reduce("", String::concat);
                            assertEquals(
                                    lang.get("screen.aria.select.shared_note").replace(" ", ""),
                                    renderedShared.replace(" ", ""),
                                    ctx + " unclipped shared_note");

                            String renderedIsolation = gg.drawnTexts.stream()
                                    .filter(t -> !t.scissored() && t.y() >= cardY + cardH && t.y() < footerY)
                                    .map(DrawnText::text)
                                    .reduce("", String::concat);
                            assertEquals(
                                    lang.get("screen.aria.select.isolation_note").replace(" ", ""),
                                    renderedIsolation.replace(" ", ""),
                                    ctx + " unclipped isolation_note");

                            String renderedFail = gg.drawnTexts.stream()
                                    .filter(t -> t.scissored() && t.y() >= footerY)
                                    .map(DrawnText::text)
                                    .reduce("", String::concat);
                            if (triggerFail) {
                                assertEquals(
                                        lang.get("screen.aria.select.send_failed").replace(" ", ""),
                                        renderedFail.replace(" ", ""),
                                        ctx + " unclipped send_failed");
                            } else {
                                assertEquals("", renderedFail, ctx + " unexpected send_failed");
                            }
                        });
                    }
                }

                // 2. AriaSettingsScreen header with both unconfigured and widest ("已绑定会话密钥") badges.
                for (boolean configured : new boolean[] {false, true}) {
                    String ctx = "settings-header " + loc + " " + w + "x" + h + " configured=" + configured;
                    checks.add(() -> {
                        Language.inject(injected);
                        MutableCloudConfigPort cloud = new MutableCloudConfigPort();
                        if (configured) {
                            cloud.saveConfiguration(CloudProviderConfig.defaults(), STORED_SECRET, false);
                        }
                        AriaSettingsScreen settings = new AriaSettingsScreen(null, cloud, null, () -> true);
                        initScreen(settings, font, w, h);

                        int panelX = (int) readField(settings, "panelX");
                        int panelY = (int) readField(settings, "panelY");
                        int panelW = (int) readField(settings, "panelW");
                        int panelH = (int) readField(settings, "panelH");
                        int innerX = (int) readField(settings, "innerX");
                        int innerW = (int) readField(settings, "innerW");
                        Rect panelRect = new Rect(panelX, panelY, panelW, panelH);

                        Button compBtn = findButtonByKey(settings, "screen.aria.settings.companions");
                        Rect compRect = widgetRect(compBtn);
                        assertEquals(panelY + 6, compRect.y(), ctx + " button y");
                        assertEquals(14, compRect.height(), ctx + " button height");
                        assertEquals(innerX + innerW, compRect.right(), ctx + " button right-anchored");
                        assertStrictlyInside(compRect, panelRect, ctx + " button inside panel");
                        List<String> fitIssues = new ArrayList<>();
                        collectButtonFitIssue(compBtn, font, fitIssues);
                        assertTrue(fitIssues.isEmpty(), ctx + " button fit: " + fitIssues);

                        RecordingGuiGraphics gg = renderWithoutWidgets(settings);
                        String expectedBadge = configured ? "已绑定会话密钥" : "未配置密钥";
                        DrawnText badgeText = gg.drawnTexts.stream()
                                .filter(t -> !t.scissored() && expectedBadge.equals(t.text()))
                                .findFirst()
                                .orElseThrow(() -> new AssertionError(ctx + " missing badge " + expectedBadge));
                        Rect badgeRect = new Rect(
                                badgeText.x() - 6, panelY + 6, font.width(expectedBadge) + 12, 14);
                        assertEquals(compRect.x() - 4, badgeRect.right(), ctx + " badge shifted left by btnW + 4");
                        assertStrictlyInside(badgeRect, panelRect, ctx + " badge inside panel");

                        DrawnText titleText = gg.drawnTexts.stream()
                                .filter(t -> !t.scissored() && t.x() == innerX && t.y() == panelY + 9)
                                .findFirst()
                                .orElseThrow(() -> new AssertionError(ctx + " missing header title"));
                        Rect titleRect = new Rect(
                                titleText.x(), titleText.y(), font.width(titleText.text()), font.lineHeight);
                        assertStrictlyInside(titleRect, panelRect, ctx + " title inside panel");
                        assertPairwiseDisjoint(
                                List.of(
                                        new NamedRect("title", titleRect),
                                        new NamedRect("badge", badgeRect),
                                        new NamedRect("companionsBtn", compRect)),
                                ctx);
                        settings.onClose();
                        settings.removed();
                    });
                }
            }
        }
        assertAll("Wave 4B-2 layout sweep", checks);
    }

    @Test
    void lifecycleRoundTripReopenAbandonmentAndClientTickPinHandling(@TempDir Path tempDir) throws Exception {
        ExternalKnowledgeSettings.setSharedOverrideForTesting(new ExternalKnowledgeSettings(
                () -> tempDir.resolve("ext.json"), k -> null, k -> null));
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Language.inject(mapLanguage(zh));
        Font font = createHeadlessFont();

        StubClientLevel level = StubClientLevel.create(Level.OVERWORLD);
        StubLocalPlayer player = StubLocalPlayer.create(OWNER_UUID, level, true, false);
        TransitioningMinecraft mc = TransitioningMinecraft.create(player, level, font, 640, 360);
        setMinecraftInstance(mc);

        FakeActionPort actionPort = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
        UxClientHooks.bindActionPort(actionPort);
        DialogueViewState shared = UxClientHooks.getViewState();
        shared.onSessionChanged(DEFAULT_SESSION);
        ActiveCompanionRegistry.put(DEFAULT_SESSION.saveId(), OWNER_UUID, PlanningCompanionId.ARIA);
        UxClientHooks.refreshCompanionSnapshot();

        PinnedCrosshairTarget pin = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK, "minecraft:diamond_ore", "钻石矿石", "minecraft",
                0.5, 65.5, 4.5, true, 4.0, 1L, "");
        shared.setPinnedTarget(pin, "minecraft:overworld");

        MutableCloudConfigPort cloud = new MutableCloudConfigPort();
        cloud.saveConfiguration(CloudProviderConfig.defaults(), STORED_SECRET, false);
        AtomicBoolean canSelect = new AtomicBoolean(false);

        AriaDialogueScreen dialogue = new AriaDialogueScreen(
                shared, actionPort, DialogueOpenOrigin.IN_PERSON, () -> cloud,
                UxClientHooks::getCurrentCompanionSnapshot,
                parent -> mc.setScreen(new AriaSettingsScreen(parent, cloud, actionPort, canSelect::get)),
                null);
        mc.setScreen(dialogue);
        assertTrue((boolean) readField(dialogue, "inPersonFocusEligible"));

        // Open AriaSettingsScreen from AriaDialogueScreen.
        findButtonByKey(dialogue, "screen.aria.dialogue.settings").onPress();
        AriaSettingsScreen settings = assertInstanceOf(AriaSettingsScreen.class, mc.screen);
        SettingsViewState vs = (SettingsViewState) readField(settings, "viewState");
        assertEquals(0, cloud.testCalls);

        // Companions button disabled -> tooltip_unavailable, press is a no-op; tick() flips when enabled.
        Button compBtn = findButtonByKey(settings, "screen.aria.settings.companions");
        assertFalse(compBtn.active);
        assertEquals(zh.get("screen.aria.settings.companions_tooltip_unavailable"), extractTooltipText(compBtn.getTooltip()));
        compBtn.onPress();
        assertSame(settings, mc.screen);

        canSelect.set(true);
        settings.tick();
        assertTrue(compBtn.active);
        assertEquals(zh.get("screen.aria.settings.companions_tooltip"), extractTooltipText(compBtn.getTooltip()));

        // Edit unsaved non-secret modelId, type transient API key, unmask, and launch an in-flight test.
        findEditBoxByKey(settings, "screen.aria.settings.model_id").setValue("custom-unsaved-model");
        EditBox apiKeyBox = findEditBoxByKey(settings, "screen.aria.settings.api_key");
        apiKeyBox.setValue(TRANSIENT_SECRET);
        findButtonByKey(settings, "screen.aria.settings.toggle_mask_show").onPress();
        assertFalse(vs.isMaskApiKey());

        CompletableFuture<CloudConnectionTestResult> staleFuture = new CompletableFuture<>();
        cloud.nextTestFuture = staleFuture;
        findButtonByKey(settings, "screen.aria.settings.test").onPress();
        assertEquals(1, cloud.testCalls);
        assertTrue(vs.isTesting());
        assertTrue(compBtn.active, "Companions button stays enabled iff canSelectCompanion()");

        // Open CompanionSelectScreen: onSettingsAbandoned NOT called; transient API key wiped & disposed.
        compBtn.onPress();
        CompanionSelectScreen select = assertInstanceOf(CompanionSelectScreen.class, mc.screen);
        assertTrue((boolean) readField(dialogue, "transitioningToSettings"), "onSettingsAbandoned must NOT run");
        assertTrue((boolean) readField(dialogue, "inPersonFocusEligible"), "inPersonFocusEligible must remain true");
        assertEquals(pin, shared.getPinnedTarget().orElse(null), "Pinned target must stay intact");
        assertTrue(vs.isDisposed());
        assertFalse(vs.isTesting());
        assertEquals("", vs.getApiKeyInput(), "Transient API key must be wiped on child open");
        assertEquals("", apiKeyBox.getValue(), "API key EditBox must be wiped on child open");
        assertTrue(vs.isMaskApiKey(), "Mask must be restored on child open");

        // onClientTick while viewing CompanionSelectScreen without switching preserves pin and emits no messages.
        int entriesBefore = shared.getEntries().size();
        long epochBefore = UxClientHooks.getFocusInvalidationEpoch();
        UxClientHooks.onClientTick(null);
        assertEquals(pin, shared.getPinnedTarget().orElse(null));
        assertEquals(epochBefore, UxClientHooks.getFocusInvalidationEpoch());
        assertEquals(entriesBefore, shared.getEntries().size());
        assertTrue(player.displayedMessages.isEmpty());
        assertEquals(0, actionPort.sendCalls);

        // Return to AriaSettingsScreen via Back: reopen() runs without auto-testing; unsaved modelId stays.
        findButtonByKey(select, "screen.aria.select.back").onPress();
        assertSame(settings, mc.screen);
        assertFalse(vs.isDisposed(), "viewState must be reopened on return");
        assertEquals("", vs.getApiKeyInput());
        assertEquals("", findEditBoxByKey(settings, "screen.aria.settings.api_key").getValue());
        assertTrue(vs.isMaskApiKey());
        assertEquals("custom-unsaved-model", vs.getModelId());
        assertEquals("custom-unsaved-model", findEditBoxByKey(settings, "screen.aria.settings.model_id").getValue());
        assertEquals(1, cloud.testCalls, "Reopening settings must never auto-trigger testConnectionAsync");
        assertEquals(pin, shared.getPinnedTarget().orElse(null));

        // Interrupted in-flight test status is cleared on dispose(); stale completion is ignored via activeTestSeq++.
        String statusBeforeStale = vs.getStatusMessage();
        assertEquals("", statusBeforeStale);
        staleFuture.complete(CloudConnectionTestResult.ok("Stale", 999L, "stale-model", null));
        assertEquals(statusBeforeStale, vs.getStatusMessage());
        assertNull(vs.getLastTestResult());

        // Clicking Test Connection after returning still dispatches and updates controls.
        CompletableFuture<CloudConnectionTestResult> freshFuture = new CompletableFuture<>();
        cloud.nextTestFuture = freshFuture;
        Button testBtn = findButtonByKey(settings, "screen.aria.settings.test");
        assertTrue(testBtn.active);
        testBtn.onPress();
        assertEquals(2, cloud.testCalls);
        assertNull(cloud.lastTestedApiKey, "Wiped transient key must not be sent; stored key reused");
        assertTrue(vs.isTesting());
        assertFalse(testBtn.active);
        freshFuture.complete(CloudConnectionTestResult.ok("OK", 42L, CloudProviderPreset.OPENAI.defaultModelId(), null));
        assertFalse(vs.isTesting());
        assertTrue(testBtn.active);
        assertEquals(SettingsViewState.StatusTone.SUCCESS, vs.getStatusTone());

        // Esc from CompanionSelectScreen also returns cleanly without abandoning.
        findButtonByKey(settings, "screen.aria.settings.companions").onPress();
        CompanionSelectScreen selectEsc = assertInstanceOf(CompanionSelectScreen.class, mc.screen);
        assertTrue(selectEsc.keyPressed(InputConstants.KEY_ESCAPE, 0, 0));
        assertSame(settings, mc.screen);
        assertEquals(pin, shared.getPinnedTarget().orElse(null));

        // Cancelled ScreenEvent.Opening on AriaSettingsScreen -> CompanionSelectScreen resets openingChildScreen.
        mc.cancelNextSetScreen = true;
        findButtonByKey(settings, "screen.aria.settings.companions").onPress();
        assertSame(settings, mc.screen);
        assertFalse((boolean) readField(settings, "openingChildScreen"));
        assertTrue((boolean) readField(dialogue, "transitioningToSettings"));
        assertEquals(pin, shared.getPinnedTarget().orElse(null));

        // Cancelled ScreenEvent.Opening on CompanionSelectScreen -> AriaSettingsScreen resets returningToParent,
        // so a subsequent replacement by null still triggers onSettingsAbandoned.
        findButtonByKey(settings, "screen.aria.settings.companions").onPress();
        CompanionSelectScreen selectCancel = assertInstanceOf(CompanionSelectScreen.class, mc.screen);
        mc.cancelNextSetScreen = true;
        findButtonByKey(selectCancel, "screen.aria.select.back").onPress();
        assertSame(selectCancel, mc.screen);
        assertFalse((boolean) readField(selectCancel, "returningToParent"));
        assertTrue((boolean) readField(dialogue, "transitioningToSettings"));
        assertEquals(pin, shared.getPinnedTarget().orElse(null));

        // Abandonment path: CompanionSelectScreen replaced by null -> onSettingsAbandoned IS called.
        mc.setScreen(null);
        assertFalse((boolean) readField(dialogue, "transitioningToSettings"));
        assertFalse((boolean) readField(dialogue, "inPersonFocusEligible"));
        assertTrue(shared.getPinnedTarget().isEmpty(), "Abandoned CompanionSelectScreen must clear pinned target");

        // Redirected ScreenEvent.Opening on AriaSettingsScreen -> CompanionSelectScreen abandons parent dialogue.
        Screen unrelated = new DummyScreen();
        shared.setPinnedTarget(pin, "minecraft:overworld");
        AriaDialogueScreen dlgRedirectOpen = new AriaDialogueScreen(
                shared, actionPort, DialogueOpenOrigin.IN_PERSON, () -> cloud,
                UxClientHooks::getCurrentCompanionSnapshot,
                parent -> mc.setScreen(new AriaSettingsScreen(parent, cloud, actionPort, () -> true)),
                null);
        mc.setScreen(dlgRedirectOpen);
        findButtonByKey(dlgRedirectOpen, "screen.aria.dialogue.settings").onPress();
        AriaSettingsScreen settingsRedirectOpen = assertInstanceOf(AriaSettingsScreen.class, mc.screen);
        mc.redirectNextSetScreen = unrelated;
        findButtonByKey(settingsRedirectOpen, "screen.aria.settings.companions").onPress();
        assertSame(unrelated, mc.screen);
        assertFalse((boolean) readField(settingsRedirectOpen, "openingChildScreen"));
        assertFalse((boolean) readField(dlgRedirectOpen, "transitioningToSettings"));
        assertFalse((boolean) readField(dlgRedirectOpen, "inPersonFocusEligible"));
        assertTrue(shared.getPinnedTarget().isEmpty());

        // Redirected ScreenEvent.Opening on CompanionSelectScreen -> AriaSettingsScreen abandons parent dialogue.
        shared.setPinnedTarget(pin, "minecraft:overworld");
        AriaDialogueScreen dlgRedirectBack = new AriaDialogueScreen(
                shared, actionPort, DialogueOpenOrigin.IN_PERSON, () -> cloud,
                UxClientHooks::getCurrentCompanionSnapshot,
                parent -> mc.setScreen(new AriaSettingsScreen(parent, cloud, actionPort, () -> true)),
                null);
        mc.setScreen(dlgRedirectBack);
        findButtonByKey(dlgRedirectBack, "screen.aria.dialogue.settings").onPress();
        AriaSettingsScreen settingsRedirectBack = assertInstanceOf(AriaSettingsScreen.class, mc.screen);
        findButtonByKey(settingsRedirectBack, "screen.aria.settings.companions").onPress();
        CompanionSelectScreen selectRedirectBack = assertInstanceOf(CompanionSelectScreen.class, mc.screen);
        mc.redirectNextSetScreen = unrelated;
        findButtonByKey(selectRedirectBack, "screen.aria.select.back").onPress();
        assertSame(unrelated, mc.screen);
        assertFalse((boolean) readField(dlgRedirectBack, "transitioningToSettings"));
        assertFalse((boolean) readField(dlgRedirectBack, "inPersonFocusEligible"));
        assertTrue(shared.getPinnedTarget().isEmpty());

        // Switching companion while viewing CompanionSelectScreen updates snapshot & clears pin on client tick.
        shared.setPinnedTarget(pin, "minecraft:overworld");
        CompanionSelectScreen standaloneSelect = new CompanionSelectScreen(null);
        mc.setScreen(standaloneSelect);
        long epochBeforeSwitch = UxClientHooks.getFocusInvalidationEpoch();
        ActiveCompanionRegistry.put(DEFAULT_SESSION.saveId(), OWNER_UUID, PlanningCompanionId.EMBER);
        UxClientHooks.onClientTick(null);
        assertEquals("ember", UxClientHooks.getCurrentCompanionSnapshot().characterId());
        assertEquals("ember", shared.getActiveCompanionId());
        assertTrue(shared.getPinnedTarget().isEmpty(), "Character switch must clear pinned target");
        assertTrue(UxClientHooks.getFocusInvalidationEpoch() > epochBeforeSwitch);
        assertTrue(shared.getEntries().isEmpty());
        assertTrue(player.displayedMessages.isEmpty());
        assertEquals(0, actionPort.sendCalls);

        // Guard: handleOpenCompanionSelect is a no-op when Screen.minecraft is null.
        AriaSettingsScreen detached = new AriaSettingsScreen(null, cloud, null, () -> true);
        initScreen(detached, font, 480, 270);
        findButtonByKey(detached, "screen.aria.settings.companions").onPress();
        assertFalse((boolean) readField(detached, "openingChildScreen"));
        detached.onClose();
        detached.removed();
    }

    @Test
    void activeBadgeNoOptimisticFlipTickRefreshSendFailedAndChannelGuards() throws Exception {
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Language.inject(mapLanguage(zh));
        Font font = createHeadlessFont();

        AtomicReference<PlanningCompanionId> active = new AtomicReference<>(PlanningCompanionId.ARIA);
        AtomicBoolean canSelect = new AtomicBoolean(true);
        AtomicBoolean nextSendResult = new AtomicBoolean(true);
        List<PlanningCompanionId> sent = new ArrayList<>();

        CompanionSelectScreen screen = new CompanionSelectScreen(
                null,
                active::get,
                id -> {
                    sent.add(id);
                    return nextSendResult.get();
                },
                canSelect::get);
        initScreen(screen, font, 640, 360);

        Button ariaBtn = screen.getSelectButton(PlanningCompanionId.ARIA);
        Button emberBtn = screen.getSelectButton(PlanningCompanionId.EMBER);
        Button lyraBtn = screen.getSelectButton(PlanningCompanionId.LYRA);

        assertEquals(PlanningCompanionId.ARIA, screen.getActiveCompanion());
        assertFalse(ariaBtn.active);
        assertEquals("当前同行", ariaBtn.getMessage().getString());
        assertTrue(emberBtn.active);
        assertEquals("选择同行", emberBtn.getMessage().getString());
        assertTrue(lyraBtn.active);

        // Pressing already-active card does not invoke selectAction.
        ariaBtn.onPress();
        assertTrue(sent.isEmpty());

        // Pressing Ember sends request, does NOT optimistically flip active badge before supplier changes.
        emberBtn.onPress();
        assertEquals(List.of(PlanningCompanionId.EMBER), sent);
        assertFalse(screen.isSendFailed());
        assertEquals(PlanningCompanionId.ARIA, screen.getActiveCompanion());
        assertFalse(ariaBtn.active);
        assertTrue(emberBtn.active);

        // Once supplier reflects EMBER, tick() updates active badge and button states.
        active.set(PlanningCompanionId.EMBER);
        screen.tick();
        assertEquals(PlanningCompanionId.EMBER, screen.getActiveCompanion());
        assertTrue(ariaBtn.active);
        assertEquals("选择同行", ariaBtn.getMessage().getString());
        assertFalse(emberBtn.active);
        assertEquals("当前同行", emberBtn.getMessage().getString());
        assertTrue(lyraBtn.active);

        // selectAction returning false shows send_failed inline; cleared on subsequent switch.
        nextSendResult.set(false);
        lyraBtn.onPress();
        assertEquals(List.of(PlanningCompanionId.EMBER, PlanningCompanionId.LYRA), sent);
        assertTrue(screen.isSendFailed());
        RecordingGuiGraphics failGg = renderWithoutWidgets(screen);
        String failRendered = failGg.drawnTexts.stream().map(DrawnText::text).reduce("", String::concat);
        assertTrue(failRendered.contains(zh.get("screen.aria.select.send_failed")));

        active.set(PlanningCompanionId.LYRA);
        screen.tick();
        assertFalse(screen.isSendFailed());
        assertFalse(lyraBtn.active);

        // canSelect turning false disables all 3 select buttons and blocks selectAction while keeping send_failed honest.
        canSelect.set(false);
        ariaBtn.onPress();
        assertEquals(2, sent.size());
        assertTrue(screen.isSendFailed());
        assertFalse(ariaBtn.active);
        assertFalse(emberBtn.active);
        assertFalse(lyraBtn.active);

        // Channel guards on UxClientHooks.canSelectCompanion / requestSelectCompanion.
        setMinecraftInstance(null);
        assertFalse(UxClientHooks.canSelectCompanion());
        assertFalse(UxClientHooks.requestSelectCompanion(PlanningCompanionId.EMBER));
        assertFalse(UxClientHooks.requestSelectCompanion(null));

        StubClientLevel level = StubClientLevel.create(Level.OVERWORLD);
        StubLocalPlayer player = StubLocalPlayer.create(OWNER_UUID, level, true, false);
        TransitioningMinecraft mc = TransitioningMinecraft.create(null, null, font, 640, 360);
        setMinecraftInstance(mc);
        assertFalse(UxClientHooks.canSelectCompanion());

        mc.player = player;
        assertFalse(UxClientHooks.canSelectCompanion(), "Null level must return false");

        mc.level = level;
        assertFalse(UxClientHooks.canSelectCompanion(), "Null ClientPacketListener must return false");

        StubPacketListener listener = allocateWithoutConstructor(StubPacketListener.class);
        mc.connection = listener;
        assertFalse(UxClientHooks.canSelectCompanion(), "Null Connection must return false");

        listener.conn = new Connection(PacketFlow.CLIENTBOUND);
        listener.failOnHasChannel = true;
        assertFalse(UxClientHooks.canSelectCompanion(), "Disconnected Connection must return false");
        assertFalse(UxClientHooks.requestSelectCompanion(PlanningCompanionId.EMBER));
        assertEquals(0, listener.hasChannelCalls);

        listener.conn = new StubConnection(true);
        listener.failOnHasChannel = false;
        listener.hasChannelResult = false;
        assertFalse(UxClientHooks.canSelectCompanion());
        assertFalse(UxClientHooks.requestSelectCompanion(PlanningCompanionId.EMBER));
        assertEquals(2, listener.hasChannelCalls);
        assertEquals(CompanionSelectNetwork.SelectCompanionPayload.TYPE, listener.lastCheckedType);

        listener.hasChannelResult = true;
        assertTrue(UxClientHooks.canSelectCompanion());
        assertFalse(UxClientHooks.requestSelectCompanion(null), "Null target must return false");

        // resolveActiveCompanionForSelect reflects ActiveCompanionRegistry even when companion is absent/unloaded.
        UxClientHooks.getViewState().onSessionChanged(DEFAULT_SESSION);
        assertEquals(PlanningCompanionId.ARIA, UxClientHooks.resolveActiveCompanionForSelect());
        ActiveCompanionRegistry.put(DEFAULT_SESSION.saveId(), OWNER_UUID, PlanningCompanionId.LYRA);
        assertEquals(PlanningCompanionId.LYRA, UxClientHooks.resolveActiveCompanionForSelect());
    }

    @Test
    void onlyInIsolationNoChatCommandsSingleBusyEmitterAndLangParity() throws Exception {
        Path srcRoot = resolveMainJavaRoot();
        Path clsRoot = resolveMainClassesRoot();
        Path dialogueSrcDir = srcRoot.resolve("client/dialogue");
        Path dialogueClsDir = clsRoot.resolve("client/dialogue");

        // Every compiled CompanionSelectScreen* class must carry @OnlyIn(Dist.CLIENT) (and expect 0 nested classes).
        try (Stream<Path> stream = Files.list(dialogueClsDir)) {
            List<Path> screenClasses = stream.filter(p -> {
                        String fn = p.getFileName().toString();
                        return fn.equals("CompanionSelectScreen.class")
                                || (fn.startsWith("CompanionSelectScreen$") && fn.endsWith(".class"));
                    })
                    .sorted()
                    .toList();
            assertEquals(1, screenClasses.size(), "Expected zero nested/synthetic classes: " + screenClasses);
            for (Path clsFile : screenClasses) {
                String fn = clsFile.getFileName().toString();
                String fqcn = "com.aria.companion.client.dialogue." + fn.substring(0, fn.length() - ".class".length());
                Class<?> cls = Class.forName(fqcn);
                OnlyIn onlyIn = cls.getAnnotation(OnlyIn.class);
                assertNotNull(onlyIn, fqcn + " missing @OnlyIn(Dist.CLIENT)");
                assertEquals(Dist.CLIENT, onlyIn.value(), fqcn + " must be Dist.CLIENT");
            }
        }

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

        // Lower-bounded exact zh_cn / en_us key, order, and %s placeholder parity.
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Map<String, String> en = loadLangFileStrict("en_us.json");
        int minExpected = BASE_LANG_KEY_COUNT + NEW_KEYS.size();
        assertTrue(zh.size() >= minExpected, "Expected at least " + minExpected + " lang keys, got " + zh.size());
        assertEquals(zh.size(), en.size());
        assertEquals(List.copyOf(zh.keySet()), List.copyOf(en.keySet()));
        for (String key : zh.keySet()) {
            assertFalse(zh.get(key).isBlank(), "Blank zh_cn value: " + key);
            assertFalse(en.get(key).isBlank(), "Blank en_us value: " + key);
            assertEquals(countOccurrences(zh.get(key), "%s"), countOccurrences(en.get(key), "%s"),
                    "%s mismatch for " + key);
        }
        for (String key : NEW_KEYS) {
            assertTrue(zh.containsKey(key), "Missing zh_cn key: " + key);
            assertTrue(en.containsKey(key), "Missing en_us key: " + key);
            assertEquals(0, countOccurrences(zh.get(key), "%s"), "Unexpected %s in " + key);
        }
    }

    private static void assertNoBannedTerms(String label, String text) {
        assertNotNull(text, label + " must not be null");
        String lower = text.toLowerCase(Locale.ROOT);
        for (String term : LAYER_1A_BANNED_TERMS) {
            assertFalse(lower.contains(term.toLowerCase(Locale.ROOT)),
                    label + " contains banned Layer-1A/3 term '" + term + "': " + text);
        }
        assertFalse(BANNED_AGE_WORD.matcher(text).find(),
                label + " contains banned word 'age': " + text);
    }

    private static List<String> extractConstantPoolStrings(byte[] classBytes) throws IOException {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(classBytes))) {
            assertEquals(0xCAFEBABE, in.readInt());
            in.readUnsignedShort();
            in.readUnsignedShort();
            int cpCount = in.readUnsignedShort();
            String[] utf8 = new String[cpCount];
            List<Integer> stringIndices = new ArrayList<>();
            for (int i = 1; i < cpCount; i++) {
                int tag = in.readUnsignedByte();
                switch (tag) {
                    case 1 -> utf8[i] = in.readUTF();
                    case 8 -> stringIndices.add(in.readUnsignedShort());
                    case 3, 4, 9, 10, 11, 12, 17, 18 -> in.skipBytes(4);
                    case 5, 6 -> {
                        in.skipBytes(8);
                        i++;
                    }
                    case 7, 16, 19, 20 -> in.skipBytes(2);
                    case 15 -> in.skipBytes(3);
                    default -> throw new IOException("Unexpected constant pool tag: " + tag);
                }
            }
            List<String> out = new ArrayList<>(stringIndices.size());
            for (int idx : stringIndices) {
                out.add(utf8[idx]);
            }
            return out;
        }
    }

    private static Object readFieldUnchecked(Object target, String name) {
        try {
            return readField(target, name);
        } catch (Exception ex) {
            throw new AssertionError(ex);
        }
    }

    private static void setScreenMinecraft(Screen screen, Minecraft mc) throws Exception {
        Field f = Screen.class.getDeclaredField("minecraft");
        f.setAccessible(true);
        f.set(screen, mc);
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
        CustomPacketPayload.Type<?> lastCheckedType;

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
            this.lastCheckedType = type;
            if (this.failOnHasChannel) {
                throw new AssertionError("hasChannel must not be called on a disconnected Connection");
            }
            return this.hasChannelResult;
        }
    }

    private static final class DummyScreen extends Screen {
        private DummyScreen() {
            super(Component.literal("Other"));
        }

        @Override
        protected void init() {}
    }

    /**
     * Minimal headless {@link Minecraft} stub mirroring {@code setScreen}'s {@code removed()} then
     * {@code init()} order without OpenGL.
     */
    private static final class TransitioningMinecraft extends Minecraft {
        ClientPacketListener connection;
        Font stubFont;
        int stubWidth;
        int stubHeight;
        boolean cancelNextSetScreen;
        Screen redirectNextSetScreen;

        private TransitioningMinecraft() {
            super(null);
        }

        static TransitioningMinecraft create(
                LocalPlayer player, ClientLevel level, Font font, int width, int height) throws Exception {
            TransitioningMinecraft mc = allocateWithoutConstructor(TransitioningMinecraft.class);
            mc.player = player;
            mc.level = level;
            mc.stubFont = font;
            mc.stubWidth = width;
            mc.stubHeight = height;
            return mc;
        }

        @Override
        public boolean isSameThread() {
            return true;
        }

        @Override
        public void execute(Runnable task) {
            task.run();
        }

        @Override
        public ClientPacketListener getConnection() {
            return this.connection;
        }

        @Override
        public void setScreen(Screen next) {
            if (this.cancelNextSetScreen) {
                this.cancelNextSetScreen = false;
                return;
            }
            if (this.redirectNextSetScreen != null) {
                next = this.redirectNextSetScreen;
                this.redirectNextSetScreen = null;
            }
            Screen previous = this.screen;
            if (previous != null && previous != next) {
                previous.removed();
            }
            this.screen = next;
            if (next != null) {
                try {
                    setScreenMinecraft(next, this);
                    initScreen(next, this.stubFont, this.stubWidth, this.stubHeight);
                } catch (Exception ex) {
                    throw new AssertionError("Failed to init screen " + next.getClass().getSimpleName(), ex);
                }
            }
        }
    }
}
