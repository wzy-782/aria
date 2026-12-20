package com.aria.companion.client.dialogue;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.client.dialogue.DialogueSplitLayout.Rect;
import com.aria.companion.client.render.CompanionClientPoseState;
import com.aria.companion.external.ExternalKnowledgeSettings;
import com.aria.companion.game.ActiveCompanionRegistry;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudConnectionTestResult.CloudConfigPort;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.CredentialStorageMode;
import com.aria.companion.protocol.DialogueActionPort;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.aria.companion.protocol.SessionContext;
import com.google.gson.stream.JsonReader;
import com.mojang.blaze3d.font.GlyphInfo;
import com.mojang.blaze3d.platform.InputConstants;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.StringDecomposer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

/**
 * Headless JUnit 5 verification of {@link DialogueSplitLayout}, {@link AriaDialogueScreen} geometry,
 * wrapping, panel-only rendering, scrollback, in-place onboarding toggles, resize behavior, and
 * {@link AriaSettingsScreen} 320x240 bounds (zero OpenGL, zero network).
 */
class W3UxDialogueLayoutTest {

    static final UUID OWNER_UUID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    static final UUID COMPANION_UUID = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
    static final SessionContext DEFAULT_SESSION =
            new SessionContext("sess-w3-1", "save-w3-1", OWNER_UUID.toString());

    private static final int[][] STANDARD_SIZES = {
        {320, 240},
        {480, 270},
        {640, 360},
        {854, 480},
        {1280, 720}
    };

    private static final int[][] SUPPORTED_AND_BOUNDARY_SIZES = {
        {320, 240},
        {320, 260},
        {400, 260},
        {422, 240},
        {423, 240},
        {426, 270},
        {427, 270},
        {462, 270},
        {463, 270},
        {480, 270},
        {510, 270},
        {511, 270},
        {600, 360},
        {640, 240},
        {640, 360},
        {854, 480},
        {960, 540},
        {1000, 600},
        {1280, 720},
        {Integer.MAX_VALUE, 240},
        {320, Integer.MAX_VALUE},
        {Integer.MAX_VALUE, Integer.MAX_VALUE}
    };

    private Language originalLanguage;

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
    void splitLayoutSatisfiesAllInvariantsAcrossSupportedAndBoundarySizes() {
        Font font = createHeadlessFont();
        int[][] labelPairs = {
            {font.width("设置"), font.width("×")},
            {font.width("设置"), font.width("关闭")},
            {font.width("Settings"), font.width("×")},
            {font.width("Settings"), font.width("Close")},
            {0, 0},
            {-12, -4},
            {500, 500},
            {Integer.MAX_VALUE, Integer.MAX_VALUE}
        };

        for (int[] size : SUPPORTED_AND_BOUNDARY_SIZES) {
            int w = size[0];
            int h = size[1];
            for (boolean showOnboarding : new boolean[] {false, true}) {
                assertSupportedLayoutInvariants(
                        DialogueSplitLayout.compute(w, h, showOnboarding),
                        w,
                        h,
                        showOnboarding,
                        w + "x" + h + " onb=" + showOnboarding + " default");
                for (int[] labels : labelPairs) {
                    String ctx = w + "x" + h + " onb=" + showOnboarding
                            + " labels=(" + labels[0] + "," + labels[1] + ")";
                    DialogueSplitLayout layout =
                            DialogueSplitLayout.compute(w, h, showOnboarding, labels[0], labels[1]);
                    assertSupportedLayoutInvariants(layout, w, h, showOnboarding, ctx);
                }
            }
        }

        // Verify compact-threshold stacking transition (510 -> panelW 229 compact; 511 -> panelW 230 wide).
        DialogueSplitLayout at510 = DialogueSplitLayout.compute(510, 270, true);
        assertEquals(229, at510.panel().width(), "510x270 should have panelW == 229");
        assertTrue(at510.compact(), "510x270 should be compact (panelW < 230)");
        assertTrue(at510.statusRow().bottom() <= at510.statusBadge().y(), "Compact status badge must stack below row");

        DialogueSplitLayout at511 = DialogueSplitLayout.compute(511, 270, true);
        assertEquals(230, at511.panel().width(), "511x270 should have panelW == 230");
        assertFalse(at511.compact(), "511x270 should be non-compact (panelW >= 230)");
        assertTrue(at511.statusRow().right() <= at511.statusBadge().x(), "Wide status badge must sit right of row");

        // Verify 320x240 history minimum height with onboarding visible and hidden.
        DialogueSplitLayout minWithOnb = DialogueSplitLayout.compute(320, 240, true);
        DialogueSplitLayout minWithoutOnb = DialogueSplitLayout.compute(320, 240, false);
        assertTrue(
                minWithOnb.history().height() >= 64,
                "Expected history.height >= 64 at 320x240 with onboarding, got " + minWithOnb.history().height());
        assertTrue(
                minWithoutOnb.history().height() > minWithOnb.history().height(),
                "Hiding onboarding should expand history height");
    }

    @Test
    void unframedLayoutProtectsCenteredSubjectAndKeepsUsableControlBounds(@TempDir Path tempDir) throws Exception {
        ExternalKnowledgeSettings.setSharedOverrideForTesting(new ExternalKnowledgeSettings(
                () -> tempDir.resolve("ext-unframed.json"), k -> null, k -> null));
        List<Executable> checks = new ArrayList<>();
        List<String> keyMeasurements = new ArrayList<>();

        // 1. Named sizes (320x240, 480x270, 640x360, 960x540) with exact measurements.
        int[][] keySizes = {{320, 240}, {480, 270}, {640, 360}, {960, 540}};
        for (int[] size : keySizes) {
            int w = size[0];
            int h = size[1];
            for (boolean showOnboarding : new boolean[] {false, true}) {
                DialogueSplitLayout layout = DialogueSplitLayout.compute(w, h, showOnboarding);
                String ctx = w + "x" + h + " onb=" + showOnboarding;
                int minPanelX = w / 2 + Math.min(20, Math.max(16, w / 20));
                String violation = centerProtectionViolation(layout.panel(), w, h);
                if (!showOnboarding) {
                    keyMeasurements.add(w + "x" + h + " panel.x=" + layout.panel().x()
                            + " (min=" + minPanelX + ", " + (violation == null ? "PASS" : "FAIL") + ")");
                }
                checks.add(() -> assertNull(violation, ctx + ": " + violation));
            }
        }

        // 2. Full width sweep 320..1280 at h=240, 270, 360 (both showOnboarding states).
        for (int h : new int[] {240, 270, 360}) {
            for (boolean showOnboarding : new boolean[] {false, true}) {
                int failCount = 0;
                int centerHitCount = 0;
                int crosshairHitCount = 0;
                String firstFail = null;
                String lastFail = null;
                for (int w = 320; w <= 1280; w++) {
                    Rect panel = DialogueSplitLayout.compute(w, h, showOnboarding).panel();
                    Rect crosshair = new Rect((w - 15) / 2, (h - 15) / 2, 15, 15);
                    if (panel.contains(w / 2.0, h / 2.0) || panel.contains(w / 2, h / 2)) {
                        centerHitCount++;
                    }
                    if (panel.overlaps(crosshair)) {
                        crosshairHitCount++;
                    }
                    String violation = centerProtectionViolation(panel, w, h);
                    if (violation != null) {
                        failCount++;
                        String entry = w + "x" + h + " " + violation;
                        if (firstFail == null) {
                            firstFail = entry;
                        }
                        lastFail = entry;
                    }
                }
                int totalFails = failCount;
                String summary = "sweep 320..1280 h=" + h + " onb=" + showOnboarding
                        + ": " + failCount + " failing widths (centerHits=" + centerHitCount
                        + ", crosshairHits=" + crosshairHitCount + "), first=[" + firstFail
                        + "], last=[" + lastFail + "]";
                checks.add(() -> assertEquals(0, totalFails, summary));
            }
        }

        // 3. Usable pixel bounds & zero overlap in zh_cn and en_us (including toggled unmute_short & detail_on/off).
        Font font = createHeadlessFont();
        List<Map.Entry<String, Language>> locales = List.of(
                Map.entry("zh_cn", mapLanguage(loadLangFileStrict("zh_cn.json"))),
                Map.entry("en_us", mapLanguage(loadLangFileStrict("en_us.json"))));
        int[][] usableSizes = {
            {320, 240}, {400, 260}, {422, 240}, {423, 240}, {426, 270}, {427, 270},
            {480, 270}, {640, 360}, {854, 480}, {960, 540}, {1280, 720}
        };
        for (Map.Entry<String, Language> locale : locales) {
            for (int[] size : usableSizes) {
                for (boolean showOnboarding : new boolean[] {false, true}) {
                    int w = size[0];
                    int h = size[1];
                    String ctx = "bounds " + locale.getKey() + " " + w + "x" + h + " onb=" + showOnboarding;
                    checks.add(() -> {
                        Language.inject(locale.getValue());
                        DialogueViewState state = new DialogueViewState();
                        state.onSessionChanged(DEFAULT_SESSION);
                        ConnectionState conn = showOnboarding ? ConnectionState.DEGRADED : ConnectionState.CONNECTED_LIVE;
                        FakeActionPort port = new FakeActionPort(conn, DEFAULT_SESSION);
                        CloudConfigPort cloudPort = strictCloudPort(
                                NativeRuntimeMode.JAVA_LIVE, CloudProviderConfig.defaults(), !showOnboarding, conn);
                        AriaDialogueScreen screen = new AriaDialogueScreen(
                                state, port, DialogueOpenOrigin.KEYBOARD, () -> cloudPort,
                                () -> presentSnapshot("aria", "Aria"), s -> {}, new DialogueCameraController());
                        initScreen(screen, font, w, h);

                        DialogueSplitLayout layout = screen.getLayout();
                        assertScreenWidgetsMatchLayout(screen, ctx);
                        assertPairwiseDisjoint(leafRegions(layout), ctx);

                        List<String> issues = new ArrayList<>();
                        if (layout.inputBox().width() < 120 || layout.inputBox().height() < 16) {
                            issues.add("inputBox=" + layout.inputBox() + " expected >=120x16");
                        }
                        if (layout.history().width() < 120 || layout.history().height() < 64) {
                            issues.add("history=" + layout.history() + " expected >=120x64");
                        }
                        if (layout.headerTitle().width() < 48) {
                            issues.add("headerTitle.width=" + layout.headerTitle().width() + " expected >=48");
                        }
                        for (GuiEventListener child : screen.children()) {
                            if (child instanceof Button btn && btn.visible) {
                                collectButtonFitIssue(btn, font, issues);
                            }
                        }
                        Button muteBtn = findButtonByKey(screen, "screen.aria.dialogue.mute_short");
                        Button detailBtn = findButtonByKey(screen, "screen.aria.dialogue.detail_off");
                        muteBtn.onPress();
                        detailBtn.onPress();
                        collectButtonFitIssue(
                                findButtonByKey(screen, "screen.aria.dialogue.unmute_short"), font, issues);
                        collectButtonFitIssue(
                                findButtonByKey(screen, "screen.aria.dialogue.detail_on"), font, issues);
                        assertTrue(issues.isEmpty(), ctx + ": " + String.join("; ", issues));
                    });
                }
            }
        }

        // 4. Real AriaDialogueScreen unframed paths at 320x240 and 480x270.
        for (int[] size : new int[][] {{320, 240}, {480, 270}}) {
            int w = size[0];
            int h = size[1];
            CloudConfigPort liveCloud = strictCloudPort(
                    NativeRuntimeMode.JAVA_LIVE, CloudProviderConfig.defaults(), true, ConnectionState.CONNECTED_LIVE);

            checks.add(() -> {
                Language.inject(emptyFallbackLanguage());
                DialogueViewState state = new DialogueViewState();
                state.onSessionChanged(DEFAULT_SESSION);
                DialogueCameraController camera = new DialogueCameraController();
                AriaDialogueScreen screen = new AriaDialogueScreen(
                        state, new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION),
                        DialogueOpenOrigin.KEYBOARD, () -> liveCloud,
                        () -> presentSnapshot("aria", "Aria"), s -> {}, camera);
                initScreen(screen, font, w, h);
                assertUnframedScreenProtectsCenter(screen, camera, w, h, "keyboard " + w + "x" + h);
            });

            checks.add(() -> {
                Language.inject(emptyFallbackLanguage());
                DialogueViewState state = new DialogueViewState();
                state.onSessionChanged(DEFAULT_SESSION);
                DialogueCameraController camera = new DialogueCameraController();
                AriaDialogueScreen screen = new AriaDialogueScreen(
                        state, new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION),
                        DialogueOpenOrigin.IN_PERSON, () -> liveCloud,
                        () -> presentSnapshot("aria", "Aria"), s -> {}, camera);
                initScreen(screen, font, w, h);
                camera.beginSession(screen, new DialogueCameraController.SessionAnchor(
                        OWNER_UUID, COMPANION_UUID, "aria", "minecraft:overworld", w, h));
                assertTrue(camera.isActive());
                findButtonByKey(screen, "screen.aria.dialogue.settings").onPress();
                screen.removed();
                AriaSettingsScreen settings = new AriaSettingsScreen(screen, null);
                initScreen(settings, font, w, h);
                findButtonByKey(settings, "screen.aria.settings.back").onPress();
                settings.removed();
                initScreen(screen, font, w, h);
                assertUnframedScreenProtectsCenter(screen, camera, w, h, "in-person settings-return " + w + "x" + h);
            });

            checks.add(() -> {
                Language.inject(emptyFallbackLanguage());
                DialogueViewState state = new DialogueViewState();
                state.onSessionChanged(DEFAULT_SESSION);
                DialogueCameraController camera = new DialogueCameraController();
                AriaDialogueScreen screen = new AriaDialogueScreen(
                        state, new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION),
                        DialogueOpenOrigin.IN_PERSON, () -> liveCloud,
                        () -> presentSnapshot("aria", "Aria"), s -> {}, camera);
                initScreen(screen, font, 640, 360);
                camera.beginSession(screen, new DialogueCameraController.SessionAnchor(
                        OWNER_UUID, COMPANION_UUID, "aria", "minecraft:overworld", 640, 360));
                assertTrue(camera.isActive());
                screen.resize(null, w, h);
                assertUnframedScreenProtectsCenter(screen, camera, w, h, "in-person resize 640x360->" + w + "x" + h);
            });

            checks.add(() -> {
                Language.inject(emptyFallbackLanguage());
                DialogueViewState state = new DialogueViewState();
                state.onSessionChanged(DEFAULT_SESSION);
                DialogueCameraController camera = new DialogueCameraController();
                AriaDialogueScreen screen = new AriaDialogueScreen(
                        state, new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION),
                        DialogueOpenOrigin.IN_PERSON, () -> liveCloud,
                        () -> presentSnapshot("aria", "Aria"), s -> {}, camera);
                initScreen(screen, font, w, h);
                camera.beginSession(screen, new DialogueCameraController.SessionAnchor(
                        OWNER_UUID, COMPANION_UUID, "aria", "minecraft:overworld", w, h));
                findSingleEditBox(screen).setValue("取消前的问题");
                findButtonByKey(screen, "screen.aria.dialogue.send").onPress();
                assertTrue(state.isPending());
                findButtonByKey(screen, "screen.aria.dialogue.cancel").onPress();
                assertUnframedScreenProtectsCenter(screen, camera, w, h, "in-person after-cancel " + w + "x" + h);
            });

            checks.add(() -> {
                Language.inject(emptyFallbackLanguage());
                DialogueViewState state = new DialogueViewState();
                state.onSessionChanged(DEFAULT_SESSION);
                DialogueCameraController camera = new DialogueCameraController();
                AriaDialogueScreen screen = new AriaDialogueScreen(
                        state, new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION),
                        DialogueOpenOrigin.IN_PERSON, () -> liveCloud,
                        () -> presentSnapshot("aria", "Aria"), s -> {}, camera);
                initScreen(screen, font, w, h);
                assertUnframedScreenProtectsCenter(screen, camera, w, h, "in-person safe-fallback " + w + "x" + h);
            });
        }

        // 5. Tab/children order matches visual order (detail before input on narrow, after on non-narrow).
        checks.add(() -> {
            Language.inject(emptyFallbackLanguage());
            DialogueViewState state = new DialogueViewState();
            state.onSessionChanged(DEFAULT_SESSION);
            CloudConfigPort liveCloud = strictCloudPort(
                    NativeRuntimeMode.JAVA_LIVE, CloudProviderConfig.defaults(), true, ConnectionState.CONNECTED_LIVE);
            AriaDialogueScreen screen = new AriaDialogueScreen(
                    state, new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION),
                    DialogueOpenOrigin.KEYBOARD, () -> liveCloud,
                    () -> presentSnapshot("aria", "Aria"), s -> {}, null);
            initScreen(screen, font, 320, 240);
            assertTrue(screen.children().indexOf(findButtonByKey(screen, "screen.aria.dialogue.detail_off"))
                    < screen.children().indexOf(findSingleEditBox(screen)), "320x240 detail before input");
            screen.resize(null, 480, 270);
            assertTrue(screen.children().indexOf(findSingleEditBox(screen))
                    < screen.children().indexOf(findButtonByKey(screen, "screen.aria.dialogue.detail_off")),
                    "480x270 input before detail");
            screen.resize(null, 640, 360);
            assertTrue(screen.children().indexOf(findSingleEditBox(screen))
                    < screen.children().indexOf(findButtonByKey(screen, "screen.aria.dialogue.detail_off")),
                    "640x360 input before detail");
            screen.resize(null, 320, 240);
            assertTrue(screen.children().indexOf(findButtonByKey(screen, "screen.aria.dialogue.detail_off"))
                    < screen.children().indexOf(findSingleEditBox(screen)), "640->320 detail before input");
        });

        assertAll("unframed center protection [" + String.join(", ", keyMeasurements) + "]", checks);
    }

    @Test
    void splitLayoutHandlesDegenerateDimensionsAndRectEdgeCasesSafely() {
        int[][] degenerate = {
            {0, 0},
            {-10, -5},
            {Integer.MIN_VALUE, Integer.MIN_VALUE},
            {0, 240},
            {320, 0},
            {1, 1},
            {2, 2},
            {10, 10},
            {40, 40},
            {120, 80},
            {319, 239},
            {Integer.MAX_VALUE, Integer.MAX_VALUE}
        };

        for (int[] size : degenerate) {
            for (boolean showOnboarding : new boolean[] {false, true}) {
                String ctx = size[0] + "x" + size[1] + " onb=" + showOnboarding;
                DialogueSplitLayout layout = DialogueSplitLayout.compute(size[0], size[1], showOnboarding);
                int expectedW = Math.max(0, size[0]);
                int expectedH = Math.max(0, size[1]);
                assertEquals(expectedW, layout.screenWidth(), ctx);
                assertEquals(expectedH, layout.screenHeight(), ctx);
                assertFalse(layout.worldViewport().overlaps(layout.panel()), ctx + " viewport/panel overlap");

                List<NamedRect> all = allPanelRegions(layout);
                assertNonNegativeNoOverflow(layout.worldViewport(), ctx + " worldViewport");
                assertNonNegativeNoOverflow(layout.panel(), ctx + " panel");
                for (NamedRect nr : all) {
                    assertNonNegativeNoOverflow(nr.rect(), ctx + " " + nr.name());
                    if (!nr.rect().isEmpty()) {
                        assertFalse(layout.panel().isEmpty(), ctx + " non-empty child in empty panel");
                        if (layout.panel().width() > 2 && layout.panel().height() > 2) {
                            assertStrictlyInside(nr.rect(), layout.panel(), ctx + " " + nr.name());
                        } else {
                            assertInsideOrEqual(nr.rect(), layout.panel(), ctx + " " + nr.name());
                        }
                    }
                }
                if (!showOnboarding) {
                    assertEquals(Rect.EMPTY, layout.onboardingStrip(), ctx);
                    assertEquals(Rect.EMPTY, layout.onboardingText(), ctx);
                    assertEquals(Rect.EMPTY, layout.onboardingButton(), ctx);
                } else {
                    if (!layout.onboardingText().isEmpty()) {
                        assertInsideOrEqual(layout.onboardingText(), layout.onboardingStrip(), ctx + " onbText");
                    }
                    if (!layout.onboardingButton().isEmpty()) {
                        assertInsideOrEqual(layout.onboardingButton(), layout.onboardingStrip(), ctx + " onbBtn");
                    }
                }
                assertPairwiseDisjoint(leafRegions(layout), ctx);
            }
        }

        // Rect primitive edge cases.
        Rect clamped = new Rect(5, 10, -3, -9);
        assertEquals(0, clamped.width());
        assertEquals(0, clamped.height());
        assertTrue(clamped.isEmpty());
        assertFalse(clamped.contains(5, 10));

        Rect box = new Rect(10, 20, 30, 40);
        assertTrue(box.contains(10, 20));
        assertTrue(box.contains(39.99, 59.99));
        assertFalse(box.contains(40, 20));
        assertFalse(box.contains(10, 60));
        assertFalse(box.contains(Double.NaN, 25));
        assertFalse(box.contains(15, Double.NaN));
        assertFalse(box.overlaps(null));
        assertFalse(box.overlaps(Rect.EMPTY));
        assertFalse(box.overlaps(new Rect(40, 20, 10, 10)));
        assertTrue(box.overlaps(new Rect(39, 59, 2, 2)));
    }

    @Test
    void headlessDialogueScreenWidgetsMatchLayoutInChineseAndEnglish() throws Exception {
        Font font = createHeadlessFont();
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Map<String, String> en = loadLangFileStrict("en_us.json");
        List<Map.Entry<String, Language>> locales = List.of(
                Map.entry("fallback", emptyFallbackLanguage()),
                Map.entry("zh_cn", mapLanguage(zh)),
                Map.entry("en_us", mapLanguage(en)));

        for (Map.Entry<String, Language> locale : locales) {
            Language.inject(locale.getValue());
            for (int[] size : STANDARD_SIZES) {
                for (boolean showOnboarding : new boolean[] {false, true}) {
                    String ctx = locale.getKey() + " " + size[0] + "x" + size[1] + " onb=" + showOnboarding;
                    DialogueViewState state = new DialogueViewState();
                    state.onSessionChanged(DEFAULT_SESSION);
                    FakeActionPort port = new FakeActionPort(
                            showOnboarding ? ConnectionState.DEGRADED : ConnectionState.CONNECTED_LIVE,
                            DEFAULT_SESSION);
                    CloudConfigPort cloudPort = strictCloudPort(
                            NativeRuntimeMode.JAVA_LIVE,
                            CloudProviderConfig.defaults(),
                            !showOnboarding,
                            showOnboarding ? ConnectionState.DEGRADED : ConnectionState.CONNECTED_LIVE);
                    AriaDialogueScreen screen = new AriaDialogueScreen(
                            state,
                            port,
                            DialogueOpenOrigin.KEYBOARD,
                            () -> cloudPort,
                            () -> presentSnapshot("aria", "Aria"),
                            s -> {},
                            new DialogueCameraController());

                    initScreen(screen, font, size[0], size[1]);
                    assertEquals(showOnboarding, screen.getLayout().showOnboarding(), ctx);
                    assertEquals(screen.getLayout().worldViewport().width(), screen.getWorldViewportWidth(), ctx);
                    assertScreenWidgetsMatchLayout(screen, ctx);
                }
            }
        }
    }

    @Test
    void headlessSettingsScreenFitsInside320x240WithoutOverlap(@TempDir Path tempDir) throws Exception {
        ExternalKnowledgeSettings.setSharedOverrideForTesting(new ExternalKnowledgeSettings(
                () -> tempDir.resolve("ext.json"), k -> null, k -> null));
        Font font = createHeadlessFont();
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Map<String, String> en = loadLangFileStrict("en_us.json");

        for (Map.Entry<String, Language> locale : List.of(
                Map.entry("zh_cn", mapLanguage(zh)),
                Map.entry("en_us", mapLanguage(en)))) {
            Language.inject(locale.getValue());
            AriaSettingsScreen settings = new AriaSettingsScreen(null, null);
            initScreen(settings, font, 320, 240);

            assertFalse(settings.isPauseScreen());
            assertTrue(settings.shouldCloseOnEsc());

            Rect screenBounds = new Rect(0, 0, 320, 240);
            List<NamedRect> widgetRects = new ArrayList<>();
            int idx = 0;
            for (GuiEventListener child : settings.children()) {
                if (child instanceof AbstractWidget widget && widget.visible) {
                    Rect r = widgetRect(widget);
                    String label = locale.getKey() + " widget#" + idx++ + " (" + widget.getMessage().getString() + ")";
                    assertFalse(r.isEmpty(), label + " must have positive size");
                    assertInsideOrEqual(r, screenBounds, label);
                    widgetRects.add(new NamedRect(label, r));
                }
            }
            assertEquals(10, widgetRects.size(), "Expected 10 interactive widgets on AriaSettingsScreen");

            // Also verify the info panel does not overlap any widget.
            int innerX = (int) readField(settings, "innerX");
            int innerW = (int) readField(settings, "innerW");
            int infoTop = (int) readField(settings, "infoTop");
            int infoBottom = (int) readField(settings, "infoBottom");
            Rect infoRect = new Rect(innerX, infoTop, innerW, infoBottom - infoTop);
            assertTrue(infoRect.height() >= 24, "Info panel should remain readable at 320x240");
            assertInsideOrEqual(infoRect, screenBounds, locale.getKey() + " infoPanel");
            widgetRects.add(new NamedRect("infoPanel", infoRect));

            assertPairwiseDisjoint(widgetRects, "AriaSettingsScreen 320x240 " + locale.getKey());
        }
    }

    @Test
    void longChineseEnglishModIdsAndSpeakerNamesWrapWithinHistoryTextWidth() throws Exception {
        Font font = createHeadlessFont();
        String longSpeakerCjk = "超级无敌特别长的远古制图师与精密机械探险同行伙伴自定义名称";
        String longSpeakerAscii = "VeryLongUnspacedCustomCompanionSpeakerIdentifierWithoutBreaks999";
        String longChinese = "我还惦记着河对岸那座被藤蔓缠绕的废弃瞭望塔，上次我们因为干粮不足和夜幕降临才折返回营地，"
                + "现在背包里已经备齐了烤面包、火把和铁盾，要不要趁着天亮顺着石桥再仔细探查一遍？";
        String longEnglish = "Before venturing deeper into the flooded subterranean bastion, verify your shield "
                + "durability, spare cobblestone scaffolding, and reliable fallback lantern coordinates.";
        String longModId = "mekanism:ultimate_pressurized_superconducting_quantum_entangloporter_controller_mk9999";

        for (int[] size : new int[][] {{320, 240}, {480, 270}, {1280, 720}}) {
            DialogueViewState state = new DialogueViewState();
            state.onSessionChanged(DEFAULT_SESSION);
            state.onReplyReceived(makeReply(DEFAULT_SESSION, "r-1", "ok", longSpeakerCjk, longChinese, null, "live"));
            state.onReplyReceived(makeReply(DEFAULT_SESSION, "r-2", "ok", longSpeakerAscii, longEnglish, null, "live"));
            state.onReplyReceived(makeReply(DEFAULT_SESSION, "r-3", "ok", "Ember", longModId, null, "live"));

            FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
            AriaDialogueScreen screen = new AriaDialogueScreen(
                    state,
                    port,
                    DialogueOpenOrigin.KEYBOARD,
                    () -> null,
                    () -> presentSnapshot("ember", longSpeakerCjk),
                    s -> {},
                    new DialogueCameraController());
            initScreen(screen, font, size[0], size[1]);

            DialogueSplitLayout layout = screen.getLayout();
            int textPadX = layout.compact() ? 4 : 6;
            int expectedTextWidth = Math.max(1, layout.history().width() - (textPadX * 2 + 2 + 4));

            List<String> lines = screen.getCachedLineTexts();
            assertTrue(lines.size() > 10, "Expected multi-line wrapping at " + size[0] + "x" + size[1]);
            for (String line : lines) {
                int w = font.width(line);
                assertTrue(
                        w <= expectedTextWidth,
                        "Line exceeded history text width (" + w + " > " + expectedTextWidth + ") at "
                                + size[0] + "x" + size[1] + ": " + line);
            }

            // Ensure no characters were dropped when hard-breaking the oversized mod ID and speaker names.
            String joinedNoSpaces = String.join("", lines).replace(" ", "");
            assertTrue(joinedNoSpaces.contains(longModId), "Wrapped output lost part of mod ID");
            assertTrue(joinedNoSpaces.contains(longSpeakerCjk + "："), "Wrapped output lost CJK speaker header");
            assertTrue(joinedNoSpaces.contains(longSpeakerAscii + "："), "Wrapped output lost ASCII speaker header");
        }
    }

    @Test
    void renderBackgroundAndPanelTextStayStrictlyInsidePanelWithNoBlurOrScrim() throws Exception {
        Font font = createHeadlessFont();
        for (int[] size : new int[][] {{320, 240}, {480, 270}, {640, 360}, {1280, 720}}) {
            for (boolean showOnboarding : new boolean[] {false, true}) {
                String ctx = size[0] + "x" + size[1] + " onb=" + showOnboarding;
                DialogueViewState state = new DialogueViewState();
                state.onSessionChanged(DEFAULT_SESSION);
                if (showOnboarding) {
                    for (int i = 0; i < 16; i++) {
                        state.onReplyReceived(makeReply(
                                DEFAULT_SESSION, "r-" + i, "ok", "Ember", "第 " + i + " 条测试记录。", null, "live"));
                    }
                }
                ConnectionState conn = showOnboarding ? ConnectionState.DEGRADED : ConnectionState.CONNECTED_LIVE;
                FakeActionPort port = new FakeActionPort(conn, DEFAULT_SESSION);
                CloudConfigPort cloudPort = strictCloudPort(
                        NativeRuntimeMode.JAVA_LIVE, CloudProviderConfig.defaults(), true, conn);
                AriaDialogueScreen screen = new AriaDialogueScreen(
                        state,
                        port,
                        DialogueOpenOrigin.IN_PERSON,
                        () -> cloudPort,
                        () -> presentSnapshot("ember", "Ember"),
                        s -> {},
                        new DialogueCameraController());
                initScreen(screen, font, size[0], size[1]);

                assertFalse(screen.isPauseScreen(), ctx);
                assertTrue(screen.shouldCloseOnEsc(), ctx);

                DialogueSplitLayout layout = screen.getLayout();
                Rect panel = layout.panel();
                Rect viewport = layout.worldViewport();

                // 1. renderBackground directly.
                RecordingGuiGraphics bgGraphics = RecordingGuiGraphics.create();
                screen.renderBackground(bgGraphics, 0, 0, 0.0F);
                assertFalse(bgGraphics.drawnRects.isEmpty(), ctx + " expected panel background draws");
                for (Rect drawn : bgGraphics.drawnRects) {
                    assertInsideOrEqual(drawn, panel, ctx + " renderBackground draw");
                    assertFalse(drawn.overlaps(viewport), ctx + " renderBackground touched worldViewport: " + drawn);
                }
                if (showOnboarding) {
                    assertTrue(
                            bgGraphics.drawnRects.contains(layout.onboardingStrip()),
                            ctx + " expected onboardingStrip fill/outline");
                } else {
                    assertEquals(Rect.EMPTY, layout.onboardingStrip(), ctx);
                }

                // 2. Full screen.render() with widget renderables temporarily detached (AbstractButton calls GL).
                RecordingGuiGraphics fullGraphics = RecordingGuiGraphics.create();
                List<Renderable> savedRenderables = new ArrayList<>(screen.renderables);
                screen.renderables.clear();
                try {
                    screen.render(fullGraphics, 0, 0, 0.0F);
                } finally {
                    screen.renderables.addAll(savedRenderables);
                }
                assertEquals(0, fullGraphics.scissorDepth, ctx + " unbalanced enableScissor/disableScissor");
                for (Rect drawn : fullGraphics.drawnRects) {
                    assertInsideOrEqual(drawn, panel, ctx + " render draw");
                    assertFalse(drawn.overlaps(viewport), ctx + " render touched worldViewport: " + drawn);
                }
                for (Rect scissor : fullGraphics.scissors) {
                    assertInsideOrEqual(scissor, panel, ctx + " scissor");
                    assertFalse(scissor.overlaps(viewport), ctx + " scissor touched worldViewport: " + scissor);
                }
                for (DrawnText dt : fullGraphics.drawnTexts) {
                    assertTrue(dt.x() >= panel.x() && dt.x() < panel.right(), ctx + " text x outside panel: " + dt);
                    assertTrue(dt.scissored(), ctx + " text drawn without active scissor: " + dt);
                }
                if (showOnboarding) {
                    assertTrue(
                            fullGraphics.drawnTexts.stream().anyMatch(t -> "云端降级".equals(t.text())),
                            ctx + " expected CONFIGURED_DEGRADED badge '云端降级'");
                }
            }
        }

        // Degenerate 0x0 screen draws nothing.
        AriaDialogueScreen emptyScreen = new AriaDialogueScreen(
                new DialogueViewState(), null, DialogueOpenOrigin.KEYBOARD, () -> null, null, s -> {}, null);
        RecordingGuiGraphics emptyGraphics = RecordingGuiGraphics.create();
        emptyScreen.renderBackground(emptyGraphics, 0, 0, 0.0F);
        assertTrue(emptyGraphics.drawnRects.isEmpty(), "0x0 screen must not draw any background pixels");

        // Source and bytecode guard against blur/scrim/super.renderBackground.
        Path srcPath = resolveMainJavaRoot().resolve("client/dialogue/AriaDialogueScreen.java");
        String code = stripJavaComments(Files.readString(srcPath, StandardCharsets.UTF_8));
        for (String forbidden : List.of(
                "renderBlurredBackground",
                "super.renderBackground",
                "renderMenuBackground",
                "renderPanorama",
                "renderTransparentBackground",
                "processBlurEffect",
                "fillGradient")) {
            assertFalse(code.contains(forbidden), "AriaDialogueScreen source must not reference " + forbidden);
        }

        Path classPath = resolveMainClassesRoot().resolve("client/dialogue/AriaDialogueScreen.class");
        List<String> memberRefs = extractMemberRefs(Files.readAllBytes(classPath));
        for (String forbiddenRef : List.of(
                "net/minecraft/client/gui/screens/Screen.renderBackground:",
                "renderBlurredBackground",
                "renderMenuBackground",
                "renderPanorama",
                "renderTransparentBackground",
                "processBlurEffect",
                "fillGradient")) {
            assertFalse(
                    memberRefs.stream().anyMatch(ref -> ref.contains(forbiddenRef)),
                    "AriaDialogueScreen bytecode must not invoke " + forbiddenRef);
        }
    }

    @Test
    void scrollbackHandlesMouseBoundsPageKeysStickToBottomAndClamping() throws Exception {
        Font font = createHeadlessFont();
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(DEFAULT_SESSION);
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
        AriaDialogueScreen screen = new AriaDialogueScreen(
                state,
                port,
                DialogueOpenOrigin.KEYBOARD,
                () -> null,
                () -> presentSnapshot("aria", "Aria"),
                s -> {},
                new DialogueCameraController());
        initScreen(screen, font, 480, 270);

        Rect history = screen.getLayout().history();
        double insideX = history.x() + history.width() / 2.0;
        double insideY = history.y() + history.height() / 2.0;

        // Empty history: maxScroll == 0, scrolling is not consumed.
        assertEquals(0, screen.getMaxScroll());
        assertEquals(0, screen.getScrollOffset());
        assertFalse(screen.mouseScrolled(insideX, insideY, 0.0, 1.0));

        // Populate enough entries to overflow the history viewport.
        for (int i = 0; i < 20; i++) {
            state.onReplyReceived(makeReply(
                    DEFAULT_SESSION, "r-" + i, "ok", "Aria", "探索日志第 " + i + " 条：前方发现古老石砖。", null, "live"));
        }
        int initialMax = screen.getMaxScroll();
        assertTrue(initialMax > 100, "Expected overflowing history, maxScroll=" + initialMax);
        assertEquals(initialMax, screen.getScrollOffset(), "Initially sticky at bottom");

        // Negative controls: scrolling outside history does nothing.
        Rect viewport = screen.getLayout().worldViewport();
        Rect header = screen.getLayout().headerTitle();
        Rect input = screen.getLayout().inputBox();
        assertFalse(screen.mouseScrolled(viewport.x() + 10, viewport.y() + 10, 0.0, 3.0));
        assertFalse(screen.mouseScrolled(header.x() + 2, header.y() + 2, 0.0, 3.0));
        assertFalse(screen.mouseScrolled(input.x() + 2, input.y() + 2, 0.0, 3.0));
        assertFalse(screen.mouseScrolled(history.right(), insideY, 0.0, 3.0));
        assertFalse(screen.mouseScrolled(insideX, history.bottom(), 0.0, 3.0));
        assertEquals(initialMax, screen.getScrollOffset(), "Scrolling outside history must not move offset");

        // Scroll up inside history (scrollY > 0).
        assertTrue(screen.mouseScrolled(insideX, insideY, 0.0, 2.0));
        int scrolledUp = screen.getScrollOffset();
        assertTrue(scrolledUp < initialMax && scrolledUp >= 0, "Expected scroll offset to decrease");

        // While scrolled up (not sticky), a new reply does NOT snap to bottom.
        state.onReplyReceived(makeReply(DEFAULT_SESSION, "r-20", "ok", "Aria", "新到达的消息。", null, "live"));
        int afterReplyMax = screen.getMaxScroll();
        assertTrue(afterReplyMax > initialMax);
        assertEquals(scrolledUp, screen.getScrollOffset(), "Non-sticky scroll position must stay anchored");

        // PageUp clamps to 0.
        assertTrue(screen.keyPressed(InputConstants.KEY_PAGEUP, 0, 0));
        assertTrue(screen.getScrollOffset() < scrolledUp);
        for (int i = 0; i < 30; i++) {
            screen.keyPressed(InputConstants.KEY_PAGEUP, 0, 0);
        }
        assertEquals(0, screen.getScrollOffset(), "PageUp must clamp to 0");
        assertTrue(screen.mouseScrolled(insideX, insideY, 0.0, 50.0));
        assertEquals(0, screen.getScrollOffset(), "Mouse scroll up must clamp to 0");

        // PageDown advances and clamps to maxScroll, re-enabling stickToBottom.
        assertTrue(screen.keyPressed(InputConstants.KEY_PAGEDOWN, 0, 0));
        assertTrue(screen.getScrollOffset() > 0);
        for (int i = 0; i < 30; i++) {
            screen.keyPressed(InputConstants.KEY_PAGEDOWN, 0, 0);
        }
        assertEquals(afterReplyMax, screen.getScrollOffset(), "PageDown must clamp to maxScroll");
        assertTrue(screen.mouseScrolled(insideX, insideY, 0.0, -50.0));
        assertEquals(afterReplyMax, screen.getScrollOffset(), "Mouse scroll down must clamp to maxScroll");

        // Sticky again: next reply snaps to new maxScroll.
        state.onReplyReceived(makeReply(DEFAULT_SESSION, "r-21", "ok", "Aria", "底部自动跟随的消息。", null, "live"));
        assertEquals(screen.getMaxScroll(), screen.getScrollOffset(), "Sticky scroll must follow new reply");

        // Scroll up, then send a message: sending snaps back to bottom.
        assertTrue(screen.mouseScrolled(insideX, insideY, 0.0, 3.0));
        assertTrue(screen.getScrollOffset() < screen.getMaxScroll());
        EditBox inputBox = findSingleEditBox(screen);
        inputBox.setValue("我们继续前进吗？");
        assertTrue(screen.keyPressed(InputConstants.KEY_RETURN, 0, 0));
        assertEquals(screen.getMaxScroll(), screen.getScrollOffset(), "Sending a message should snap to bottom");
    }

    @Test
    void liveOnboardingToggleUpdatesBoundsInPlaceAndPreservesEditBoxAndCursor() throws Exception {
        Font font = createHeadlessFont();
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(DEFAULT_SESSION);
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
        AtomicBoolean hasCred = new AtomicBoolean(false);
        AtomicReference<ConnectionState> cloudState = new AtomicReference<>(ConnectionState.CONNECTED_LIVE);
        CloudConfigPort cloudPort = strictCloudPortDynamic(
                () -> NativeRuntimeMode.JAVA_LIVE,
                CloudProviderConfig::defaults,
                hasCred::get,
                cloudState::get);

        AriaDialogueScreen screen = new AriaDialogueScreen(
                state,
                port,
                DialogueOpenOrigin.KEYBOARD,
                () -> cloudPort,
                () -> presentSnapshot("aria", "Aria"),
                s -> {},
                new DialogueCameraController());
        initScreen(screen, font, 480, 270);

        assertTrue(screen.getLayout().showOnboarding());
        int historyHeightWithOnb = screen.getLayout().history().height();
        EditBox originalInput = findSingleEditBox(screen);
        Button onboardingBtn = findButtonByKey(screen, "screen.aria.dialogue.setup_api");
        assertTrue(onboardingBtn.visible && onboardingBtn.active);

        String draft = "正在输入中文草稿";
        originalInput.setValue(draft);
        originalInput.moveCursorTo(3, false);
        assertEquals(3, originalInput.getCursorPosition());

        // Toggle true -> false via tick() after credential becomes present.
        hasCred.set(true);
        screen.tick();

        assertFalse(screen.getLayout().showOnboarding());
        assertEquals(DialogueViewState.OnboardingState.NONE, screen.getOnboardingState());
        assertFalse(onboardingBtn.visible);
        assertFalse(onboardingBtn.active);
        assertTrue(screen.getLayout().history().height() > historyHeightWithOnb);
        assertSame(originalInput, findSingleEditBox(screen), "EditBox must not be recreated on tick() toggle");
        assertEquals(draft, originalInput.getValue());
        assertEquals(3, originalInput.getCursorPosition());
        assertTrue(originalInput.isFocused());
        assertScreenWidgetsMatchLayout(screen, "after tick hide onboarding");

        // Toggle false -> true via connection state change (DEGRADED -> CONFIGURED_DEGRADED).
        state.onConnectionStateChanged(ConnectionState.DEGRADED, "upstream timeout");
        assertTrue(screen.getLayout().showOnboarding());
        assertEquals(DialogueViewState.OnboardingState.CONFIGURED_DEGRADED, screen.getOnboardingState());
        assertTrue(onboardingBtn.visible && onboardingBtn.active);
        assertEquals(historyHeightWithOnb, screen.getLayout().history().height());
        assertEquals(screen.getLayout().onboardingButton(), widgetRect(onboardingBtn));
        assertSame(originalInput, findSingleEditBox(screen), "EditBox must not be recreated on state toggle");
        assertEquals(draft, originalInput.getValue());
        assertEquals(3, originalInput.getCursorPosition());
        assertScreenWidgetsMatchLayout(screen, "after state show onboarding");

        // If onboardingButton held focus when hidden, focus returns cleanly to inputBox.
        screen.setFocused(onboardingBtn);
        assertSame(onboardingBtn, screen.getFocused());
        state.onConnectionStateChanged(ConnectionState.CONNECTED_LIVE, "");
        assertFalse(onboardingBtn.visible);
        assertSame(originalInput, screen.getFocused());
        assertEquals(3, originalInput.getCursorPosition());
    }

    @Test
    void resizePreservesDraftUpdatesLayoutAndClearsCameraOnlyWhenDimensionsChange() throws Exception {
        Font font = createHeadlessFont();
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(DEFAULT_SESSION);
        FakeActionPort port = new FakeActionPort(ConnectionState.DEGRADED, DEFAULT_SESSION);
        CloudConfigPort cloudPort = strictCloudPort(
                NativeRuntimeMode.JAVA_LIVE, CloudProviderConfig.defaults(), false, ConnectionState.DEGRADED);
        DialogueCameraController camera = new DialogueCameraController();

        AriaDialogueScreen screen = new AriaDialogueScreen(
                state,
                port,
                DialogueOpenOrigin.IN_PERSON,
                () -> cloudPort,
                () -> presentSnapshot("lyra", "Lyra"),
                s -> {},
                camera);
        initScreen(screen, font, 640, 360);
        camera.beginSession(
                screen,
                new DialogueCameraController.SessionAnchor(
                        OWNER_UUID, COMPANION_UUID, "lyra", "minecraft:overworld", 640, 360));
        assertTrue(camera.isActive());

        String draft = "调整窗口大小时保留的中文草稿";
        findSingleEditBox(screen).setValue(draft);

        // Same-size resize must NOT clear camera framing.
        screen.resize(null, 640, 360);
        assertTrue(camera.isActive(), "Same-size resize must keep active camera framing");
        assertEquals(draft, state.getDraftInput());
        assertEquals(draft, findSingleEditBox(screen).getValue());
        assertTrue(findSingleEditBox(screen).isFocused());
        assertScreenWidgetsMatchLayout(screen, "same-size resize 640x360");

        // Changed-size resize preserves draft, updates layout cleanly, and clears camera framing.
        screen.resize(null, 320, 240);
        assertFalse(camera.isActive(), "Changed-size resize must clear active camera framing");
        assertEquals(320, screen.getLayout().screenWidth());
        assertEquals(240, screen.getLayout().screenHeight());
        assertTrue(screen.getLayout().compact());
        assertEquals(draft, state.getDraftInput());
        assertEquals(draft, findSingleEditBox(screen).getValue());
        assertTrue(findSingleEditBox(screen).isFocused());
        assertScreenWidgetsMatchLayout(screen, "resized 320x240");
    }

    // --- Layout assertion helpers ---

    record NamedRect(String name, Rect rect) {}

    static String centerProtectionViolation(Rect panel, int w, int h) {
        int minPanelX = w / 2 + Math.min(20, Math.max(16, w / 20));
        Rect crosshair = new Rect((w - 15) / 2, (h - 15) / 2, 15, 15);
        boolean containsDouble = panel.contains(w / 2.0, h / 2.0);
        boolean containsInt = panel.contains(w / 2, h / 2);
        boolean overlapsCrosshair = panel.overlaps(crosshair);
        if (!containsDouble && !containsInt && !overlapsCrosshair && panel.x() >= minPanelX) {
            return null;
        }
        return "panel=" + panel + " center=(" + (w / 2) + "," + (h / 2) + ")"
                + " containsDouble=" + containsDouble
                + " containsInt=" + containsInt
                + " overlapsCrosshair=" + overlapsCrosshair
                + " (crosshairRight=" + crosshair.right() + ")"
                + " expected panel.x>=" + minPanelX;
    }

    static void collectButtonFitIssue(Button btn, Font font, List<String> issues) {
        String label = btn.getMessage().getString();
        int minW = font.width(label) + 4;
        if (btn.getWidth() < minW || btn.getHeight() < 14) {
            issues.add("button '" + label + "' " + btn.getWidth() + "x" + btn.getHeight()
                    + " expected >=" + minW + "x14");
        }
    }

    static void assertUnframedScreenProtectsCenter(
            AriaDialogueScreen screen, DialogueCameraController camera, int w, int h, String ctx) throws Exception {
        assertFalse(camera.isActive(), ctx + " camera must be inactive");
        assertFalse(screen.isPauseScreen(), ctx + " must not pause game");
        Rect panel = screen.getLayout().panel();
        Rect leftOfPanel = new Rect(0, 0, panel.x(), h);
        RecordingGuiGraphics bg = RecordingGuiGraphics.create();
        screen.renderBackground(bg, 0, 0, 0.0F);
        assertFalse(bg.drawnRects.isEmpty(), ctx + " expected panel background draws");
        for (Rect drawn : bg.drawnRects) {
            assertTrue(drawn.x() >= panel.x() && !drawn.overlaps(leftOfPanel),
                    ctx + " renderBackground drew in [0, " + panel.x() + "): " + drawn);
            assertInsideOrEqual(drawn, panel, ctx + " renderBackground draw");
        }
        String violation = centerProtectionViolation(panel, w, h);
        assertNull(violation, ctx + ": " + violation);
    }

    static void assertSupportedLayoutInvariants(
            DialogueSplitLayout layout, int w, int h, boolean showOnboarding, String ctx) {
        assertSupportedLayoutInvariants(layout, w, h, showOnboarding, false, ctx);
    }

    static void assertSupportedLayoutInvariants(
            DialogueSplitLayout layout, int w, int h, boolean showOnboarding, boolean showPinChip, String ctx) {
        assertEquals(w, layout.screenWidth(), ctx);
        assertEquals(h, layout.screenHeight(), ctx);
        assertEquals(showOnboarding, layout.showOnboarding(), ctx);
        assertEquals(showPinChip, layout.showPinChip(), ctx);

        Rect panel = layout.panel();
        Rect viewport = layout.worldViewport();
        assertFalse(panel.isEmpty(), ctx + " panel must be non-empty");
        assertFalse(viewport.isEmpty(), ctx + " worldViewport must be non-empty");
        assertNonNegativeNoOverflow(panel, ctx + " panel");
        assertNonNegativeNoOverflow(viewport, ctx + " worldViewport");

        // Right-docked inside [0, w] x [0, h].
        assertTrue(panel.x() > 0 && panel.right() <= w, ctx + " panel x bounds: " + panel);
        assertTrue(panel.y() >= 0 && panel.bottom() <= h, ctx + " panel y bounds: " + panel);
        assertTrue((w - panel.right()) < panel.x(), ctx + " panel must be right-docked");

        // Unobstructed left world viewport >= ceil(0.40 * w).
        assertEquals(new Rect(0, 0, panel.x(), h), viewport, ctx + " worldViewport geometry");
        long minViewportW = (w * 2L + 4L) / 5L;
        assertTrue(
                viewport.width() >= minViewportW,
                ctx + " viewport width " + viewport.width() + " < ceil(0.40 * " + w + ") = " + minViewportW);
        assertFalse(viewport.overlaps(panel), ctx + " viewport overlaps panel");

        // Every region inside panel is strictly inside panel and non-empty when visible.
        for (NamedRect nr : allPanelRegions(layout)) {
            boolean isOnboarding = nr.name().startsWith("onboarding");
            if (isOnboarding && !showOnboarding) {
                assertEquals(Rect.EMPTY, nr.rect(), ctx + " " + nr.name() + " must be EMPTY when hidden");
                continue;
            }
            boolean isPin = nr.name().startsWith("pin");
            if (isPin && !showPinChip) {
                assertEquals(Rect.EMPTY, nr.rect(), ctx + " " + nr.name() + " must be EMPTY when hidden");
                continue;
            }
            assertFalse(nr.rect().isEmpty(), ctx + " " + nr.name() + " must be non-empty");
            assertNonNegativeNoOverflow(nr.rect(), ctx + " " + nr.name());
            assertStrictlyInside(nr.rect(), panel, ctx + " " + nr.name());
        }

        if (showOnboarding) {
            assertStrictlyInside(layout.onboardingText(), layout.onboardingStrip(), ctx + " onboardingText");
            assertStrictlyInside(layout.onboardingButton(), layout.onboardingStrip(), ctx + " onboardingButton");
            assertFalse(
                    layout.onboardingText().overlaps(layout.onboardingButton()),
                    ctx + " onboardingText overlaps onboardingButton");
            // onboardingStrip must not overlap any region outside the strip.
            for (NamedRect nr : leafRegions(layout)) {
                if (!nr.name().startsWith("onboarding")) {
                    assertFalse(
                            layout.onboardingStrip().overlaps(nr.rect()),
                            ctx + " onboardingStrip overlaps " + nr.name());
                }
            }
        }

        if (showPinChip) {
            assertStrictlyInside(layout.pinText(), layout.pinChip(), ctx + " pinText");
            assertStrictlyInside(layout.pinClearButton(), layout.pinChip(), ctx + " pinClearButton");
            assertFalse(
                    layout.pinText().overlaps(layout.pinClearButton()),
                    ctx + " pinText overlaps pinClearButton");
            if (showOnboarding) {
                assertFalse(
                        layout.pinChip().overlaps(layout.onboardingStrip()),
                        ctx + " pinChip overlaps onboardingStrip");
            }
            for (NamedRect nr : leafRegions(layout)) {
                if (!nr.name().startsWith("pin")) {
                    assertFalse(
                            layout.pinChip().overlaps(nr.rect()),
                            ctx + " pinChip overlaps " + nr.name());
                }
            }
        }

        assertPairwiseDisjoint(leafRegions(layout), ctx);
    }

    static List<NamedRect> allPanelRegions(DialogueSplitLayout l) {
        List<NamedRect> list = new ArrayList<>(leafRegions(l));
        list.add(new NamedRect("onboardingStrip", l.onboardingStrip()));
        list.add(new NamedRect("pinChip", l.pinChip()));
        return list;
    }

    static List<NamedRect> leafRegions(DialogueSplitLayout l) {
        return List.of(
                new NamedRect("headerTitle", l.headerTitle()),
                new NamedRect("settingsButton", l.settingsButton()),
                new NamedRect("closeButton", l.closeButton()),
                new NamedRect("statusRow", l.statusRow()),
                new NamedRect("statusBadge", l.statusBadge()),
                new NamedRect("onboardingText", l.onboardingText()),
                new NamedRect("onboardingButton", l.onboardingButton()),
                new NamedRect("history", l.history()),
                new NamedRect("banner", l.banner()),
                new NamedRect("followButton", l.followButton()),
                new NamedRect("stayButton", l.stayButton()),
                new NamedRect("summonButton", l.summonButton()),
                new NamedRect("muteButton", l.muteButton()),
                new NamedRect("pinText", l.pinText()),
                new NamedRect("pinClearButton", l.pinClearButton()),
                new NamedRect("inputBox", l.inputBox()),
                new NamedRect("detailButton", l.detailButton()),
                new NamedRect("cancelButton", l.cancelButton()),
                new NamedRect("sendButton", l.sendButton()));
    }

    static void assertNonNegativeNoOverflow(Rect r, String ctx) {
        assertTrue(r.x() >= 0 && r.y() >= 0 && r.width() >= 0 && r.height() >= 0, ctx + " negative: " + r);
        assertEquals((long) r.x() + r.width(), r.right(), ctx + " right() overflow: " + r);
        assertEquals((long) r.y() + r.height(), r.bottom(), ctx + " bottom() overflow: " + r);
    }

    static void assertStrictlyInside(Rect inner, Rect outer, String ctx) {
        assertTrue(
                inner.x() > outer.x()
                        && inner.y() > outer.y()
                        && inner.right() < outer.right()
                        && inner.bottom() < outer.bottom(),
                ctx + " expected " + inner + " strictly inside " + outer);
    }

    static void assertInsideOrEqual(Rect inner, Rect outer, String ctx) {
        assertTrue(
                inner.x() >= outer.x()
                        && inner.y() >= outer.y()
                        && inner.right() <= outer.right()
                        && inner.bottom() <= outer.bottom(),
                ctx + " expected " + inner + " inside " + outer);
    }

    static void assertPairwiseDisjoint(List<NamedRect> rects, String ctx) {
        for (int i = 0; i < rects.size(); i++) {
            NamedRect a = rects.get(i);
            if (a.rect().isEmpty()) {
                continue;
            }
            for (int j = i + 1; j < rects.size(); j++) {
                NamedRect b = rects.get(j);
                if (b.rect().isEmpty()) {
                    continue;
                }
                assertFalse(
                        a.rect().overlaps(b.rect()),
                        ctx + " overlap between " + a.name() + " " + a.rect() + " and " + b.name() + " " + b.rect());
            }
        }
    }

    static void assertScreenWidgetsMatchLayout(AriaDialogueScreen screen, String ctx) {
        DialogueSplitLayout layout = screen.getLayout();
        Rect panel = layout.panel();
        List<NamedRect> visible = new ArrayList<>();
        for (GuiEventListener child : screen.children()) {
            if (child instanceof AbstractWidget widget && widget.visible) {
                Rect r = widgetRect(widget);
                assertFalse(r.isEmpty(), ctx + " visible widget empty: " + widget.getMessage().getString());
                assertStrictlyInside(r, panel, ctx + " widget " + widget.getMessage().getString());
                assertFalse(r.overlaps(layout.worldViewport()), ctx + " widget overlaps worldViewport");
                visible.add(new NamedRect(widget.getMessage().getString(), r));
            }
        }
        int expectedVisible = 10 + (layout.showOnboarding() ? 1 : 0) + (layout.showPinChip() ? 1 : 0);
        assertEquals(expectedVisible, visible.size(), ctx + " visible widget count");
        assertPairwiseDisjoint(visible, ctx + " visible widgets");

        assertEquals(layout.settingsButton(), widgetRect(findButtonByKey(screen, "screen.aria.dialogue.settings")), ctx);
        assertEquals(layout.closeButton(), widgetRect(findCloseButton(screen)), ctx);
        Button onb = findButtonByKey(screen, "screen.aria.dialogue.setup_api");
        assertEquals(layout.showOnboarding(), onb.visible, ctx + " onboardingButton.visible");
        assertEquals(layout.showOnboarding(), onb.active, ctx + " onboardingButton.active");
        assertEquals(layout.onboardingButton(), widgetRect(onb), ctx);
        assertEquals(layout.followButton(), widgetRect(findButtonByKey(screen, "screen.aria.dialogue.follow_short")), ctx);
        assertEquals(layout.stayButton(), widgetRect(findButtonByKey(screen, "screen.aria.dialogue.stay_short")), ctx);
        assertEquals(layout.summonButton(), widgetRect(findButtonByKey(screen, "screen.aria.dialogue.summon")), ctx);
        Button mute = findButtonByAnyKey(screen, "screen.aria.dialogue.mute_short", "screen.aria.dialogue.unmute_short");
        assertEquals(layout.muteButton(), widgetRect(mute), ctx);
        Button pinClear = screen.getPinClearButton();
        assertNotNull(pinClear, ctx + " pinClearButton must exist");
        assertEquals(layout.showPinChip(), pinClear.visible, ctx + " pinClearButton.visible");
        assertEquals(layout.showPinChip(), pinClear.active, ctx + " pinClearButton.active");
        assertEquals(layout.pinClearButton(), widgetRect(pinClear), ctx + " pinClearButton bounds");
        assertEquals(layout.inputBox(), widgetRect(findSingleEditBox(screen)), ctx);
        Button detail = findButtonByAnyKey(screen, "screen.aria.dialogue.detail_off", "screen.aria.dialogue.detail_on");
        assertEquals(layout.detailButton(), widgetRect(detail), ctx);
        assertEquals(layout.cancelButton(), widgetRect(findButtonByKey(screen, "screen.aria.dialogue.cancel")), ctx);
        assertEquals(layout.sendButton(), widgetRect(findButtonByKey(screen, "screen.aria.dialogue.send")), ctx);
    }

    // --- Shared package-private headless test utilities (reused by W3Ux*Test) ---

    static Font createHeadlessFont() {
        GlyphInfo wide = (GlyphInfo.SpaceGlyphInfo) () -> 9.0F;
        GlyphInfo narrow = (GlyphInfo.SpaceGlyphInfo) () -> 6.0F;
        FontSet fontSet = new FontSet(null, ResourceLocation.withDefaultNamespace("default")) {
            @Override
            public GlyphInfo getGlyphInfo(int character, boolean filterFishyGlyphs) {
                return DialogueViewState.isWideCodePoint(character) ? wide : narrow;
            }
        };
        return new Font(loc -> fontSet, false);
    }

    static void initScreen(Screen screen, Font font, int width, int height) throws Exception {
        Field fontField = Screen.class.getDeclaredField("font");
        fontField.setAccessible(true);
        fontField.set(screen, font);
        screen.width = width;
        screen.height = height;
        Method clearWidgets = Screen.class.getDeclaredMethod("clearWidgets");
        clearWidgets.setAccessible(true);
        clearWidgets.invoke(screen);
        Method initMethod = screen.getClass().getDeclaredMethod("init");
        initMethod.setAccessible(true);
        initMethod.invoke(screen);
    }

    static Object readField(Object target, String fieldName) throws Exception {
        Class<?> cls = target.getClass();
        while (cls != null) {
            try {
                Field f = cls.getDeclaredField(fieldName);
                f.setAccessible(true);
                return f.get(target);
            } catch (NoSuchFieldException ignored) {
                cls = cls.getSuperclass();
            }
        }
        throw new NoSuchFieldException(fieldName + " on " + target.getClass().getName());
    }

    @SuppressWarnings("unchecked")
    static <T> T allocateWithoutConstructor(Class<T> type) throws Exception {
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field theUnsafe = unsafeClass.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        Object unsafe = theUnsafe.get(null);
        Method allocate = unsafeClass.getMethod("allocateInstance", Class.class);
        return (T) allocate.invoke(unsafe, type);
    }

    static Rect widgetRect(AbstractWidget w) {
        return new Rect(w.getX(), w.getY(), w.getWidth(), w.getHeight());
    }

    static EditBox findSingleEditBox(Screen screen) {
        List<EditBox> boxes = new ArrayList<>();
        for (GuiEventListener child : screen.children()) {
            if (child instanceof EditBox box) {
                boxes.add(box);
            }
        }
        assertEquals(1, boxes.size(), "Expected exactly one EditBox");
        return boxes.get(0);
    }

    static EditBox findEditBoxByKey(Screen screen, String translationKey) {
        for (GuiEventListener child : screen.children()) {
            if (child instanceof EditBox box
                    && box.getMessage().getContents() instanceof TranslatableContents tc
                    && translationKey.equals(tc.getKey())) {
                return box;
            }
        }
        throw new AssertionError("Missing EditBox with key " + translationKey);
    }

    static Button findButtonByKey(Screen screen, String translationKey) {
        return findButtonByAnyKey(screen, translationKey);
    }

    static Button findButtonByAnyKey(Screen screen, String... translationKeys) {
        for (GuiEventListener child : screen.children()) {
            if (child instanceof Button button
                    && button.getMessage().getContents() instanceof TranslatableContents tc) {
                for (String key : translationKeys) {
                    if (key.equals(tc.getKey())) {
                        return button;
                    }
                }
            }
        }
        throw new AssertionError("Missing Button with keys " + List.of(translationKeys));
    }

    static Button findCloseButton(Screen screen) {
        for (GuiEventListener child : screen.children()) {
            if (child instanceof Button button) {
                if (button.getMessage().getContents() instanceof TranslatableContents tc
                        && "screen.aria.dialogue.close".equals(tc.getKey())) {
                    return button;
                }
                if ("×".equals(button.getMessage().getString())
                        && !(screen instanceof AriaDialogueScreen ds && button == ds.getPinClearButton())) {
                    return button;
                }
            }
        }
        throw new AssertionError("Missing close button");
    }

    static CompanionHudSnapshot presentSnapshot(String characterId, String displayName) {
        return new CompanionHudSnapshot(true, COMPANION_UUID, characterId, displayName, 32.0F, 40.0F, "follow", "calm", false);
    }

    static AriaProtocolModels.CompanionReplyResponse makeReply(
            SessionContext session,
            String requestId,
            String status,
            String speaker,
            String dialogue,
            String overheadBubble,
            String mode) {
        AriaProtocolModels.CompanionReplyResponse r = new AriaProtocolModels.CompanionReplyResponse();
        r.requestId = requestId;
        if (session != null) {
            r.sessionId = session.sessionId();
            r.saveId = session.saveId();
            r.playerUuid = session.playerUuid();
        }
        r.timestampMs = 1_700_000_000_000L;
        r.status = status;
        r.speaker = speaker;
        r.dialogue = dialogue;
        r.overheadBubble = overheadBubble;
        r.mode = mode;
        return r;
    }

    static CloudConfigPort strictCloudPort(
            NativeRuntimeMode mode, CloudProviderConfig config, boolean hasCred, ConnectionState state) {
        return strictCloudPortDynamic(() -> mode, () -> config, () -> hasCred, () -> state);
    }

    static CloudConfigPort strictCloudPortDynamic(
            java.util.function.Supplier<NativeRuntimeMode> mode,
            java.util.function.Supplier<CloudProviderConfig> config,
            java.util.function.BooleanSupplier hasCred,
            java.util.function.Supplier<ConnectionState> state) {
        return (CloudConfigPort) Proxy.newProxyInstance(
                CloudConfigPort.class.getClassLoader(),
                new Class<?>[] {CloudConfigPort.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "runtimeMode" -> mode.get();
                    case "currentConfig" -> config.get();
                    case "credentialStorageMode" -> CredentialStorageMode.SESSION_ONLY;
                    case "hasCredentialForCurrentEndpoint" -> hasCred.getAsBoolean();
                    case "currentConnectionState" -> state.get();
                    case "toString" -> "StrictCloudConfigPort";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "testConnectionAsync",
                            "saveConfiguration",
                            "clearConfiguration",
                            "maskedCredentialPreview",
                            "currentStatusDetail" ->
                            throw new AssertionError("Forbidden CloudConfigPort method called: " + method.getName());
                    default -> throw new AssertionError("Unexpected CloudConfigPort method called: " + method.getName());
                });
    }

    static void resetGlobalClientState() {
        UxClientHooks.getViewState().setChangeListener(null);
        UxClientHooks.setAmbientMessageSinkForTesting(null);
        UxClientHooks.releaseDialogueFocus(true);
        UxClientHooks.bindActionPort(null);
        UxClientHooks.bindCloudConfigPort(null);
        UxClientHooks.onClientLoggingOut(null);
        UxClientHooks.getViewState().clearPinnedTarget();
        UxClientHooks.getViewState().syncSilentMode(false);
        UxClientHooks.getViewState().onConnectionStateChanged(ConnectionState.OFFLINE, "");
        AriaClientKeybinds.OPEN_DIALOGUE_KEY.setKey(AriaClientKeybinds.OPEN_DIALOGUE_KEY.getDefaultKey());
        AriaClientKeybinds.SUMMON_OR_CALL_KEY.setKey(AriaClientKeybinds.SUMMON_OR_CALL_KEY.getDefaultKey());
        CompanionClientPoseState.clear();
        ActiveCompanionRegistry.clearAll();
        ExternalKnowledgeSettings.resetSharedForTesting();
    }

    static Language emptyFallbackLanguage() {
        return mapLanguage(Map.of());
    }

    static Language mapLanguage(Map<String, String> translations) {
        Map<String, String> copy = Map.copyOf(translations);
        return new Language() {
            @Override
            public String getOrDefault(String key, String defaultValue) {
                return copy.getOrDefault(key, defaultValue);
            }

            @Override
            public boolean has(String id) {
                return copy.containsKey(id);
            }

            @Override
            public boolean isDefaultRightToLeft() {
                return false;
            }

            @Override
            public FormattedCharSequence getVisualOrder(FormattedText text) {
                return sink -> text.visit(
                                (style, str) -> StringDecomposer.iterateFormatted(str, style, sink)
                                        ? Optional.empty()
                                        : FormattedText.STOP_ITERATION,
                                Style.EMPTY)
                        .isPresent();
            }
        };
    }

    static Map<String, String> loadLangFileStrict(String fileName) throws IOException {
        Path path = resolveMainResourcesRoot().resolve("assets/aria/lang").resolve(fileName);
        assertTrue(Files.isRegularFile(path), "Missing lang file: " + path);
        String raw = Files.readString(path, StandardCharsets.UTF_8);
        Map<String, String> entries = new LinkedHashMap<>();
        try (JsonReader reader = new JsonReader(new StringReader(raw))) {
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                String value = reader.nextString();
                String prev = entries.put(key, value);
                assertNull(prev, "Duplicate key '" + key + "' in " + fileName);
            }
            reader.endObject();
        }
        return entries;
    }

    static Path resolveMainJavaRoot() {
        Path fromMod = Path.of("src/main/java/com/aria/companion").normalize();
        return Files.isDirectory(fromMod) ? fromMod : Path.of("mod/src/main/java/com/aria/companion").normalize();
    }

    static Path resolveMainClassesRoot() {
        Path fromMod = Path.of("build/classes/java/main/com/aria/companion").normalize();
        return Files.isDirectory(fromMod)
                ? fromMod
                : Path.of("mod/build/classes/java/main/com/aria/companion").normalize();
    }

    static Path resolveMainResourcesRoot() {
        Path fromMod = Path.of("src/main/resources").normalize();
        return Files.isDirectory(fromMod) ? fromMod : Path.of("mod/src/main/resources").normalize();
    }

    static String stripJavaComments(String src) {
        StringBuilder out = new StringBuilder(src.length());
        int n = src.length();
        boolean inLineComment = false;
        boolean inBlockComment = false;
        boolean inString = false;
        boolean inChar = false;
        for (int i = 0; i < n; i++) {
            char c = src.charAt(i);
            char next = i + 1 < n ? src.charAt(i + 1) : '\0';
            if (inLineComment) {
                if (c == '\n') {
                    inLineComment = false;
                    out.append(c);
                }
            } else if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false;
                    i++;
                } else if (c == '\n') {
                    out.append(c);
                }
            } else if (inString) {
                out.append(c);
                if (c == '\\' && i + 1 < n) {
                    out.append(next);
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
            } else if (inChar) {
                out.append(c);
                if (c == '\\' && i + 1 < n) {
                    out.append(next);
                    i++;
                } else if (c == '\'') {
                    inChar = false;
                }
            } else if (c == '/' && next == '/') {
                inLineComment = true;
                i++;
            } else if (c == '/' && next == '*') {
                inBlockComment = true;
                i++;
            } else if (c == '"') {
                inString = true;
                out.append(c);
            } else if (c == '\'') {
                inChar = true;
                out.append(c);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    static List<String> extractConstantPoolUtf8(byte[] classBytes) throws IOException {
        return parseConstantPool(classBytes).utf8Strings();
    }

    static List<String> extractMemberRefs(byte[] classBytes) throws IOException {
        return parseConstantPool(classBytes).memberRefs();
    }

    private record ParsedConstantPool(List<String> utf8Strings, List<String> memberRefs) {}

    private static ParsedConstantPool parseConstantPool(byte[] classBytes) throws IOException {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(classBytes))) {
            assertEquals(0xCAFEBABE, in.readInt(), "Invalid Java classfile magic");
            in.readUnsignedShort(); // minor
            in.readUnsignedShort(); // major
            int cpCount = in.readUnsignedShort();
            String[] utf8 = new String[cpCount];
            int[] classNameIdx = new int[cpCount];
            int[] natNameIdx = new int[cpCount];
            int[] natDescIdx = new int[cpCount];
            List<int[]> rawMemberRefs = new ArrayList<>();
            List<String> utf8List = new ArrayList<>();

            for (int i = 1; i < cpCount; i++) {
                int tag = in.readUnsignedByte();
                switch (tag) {
                    case 1 -> {
                        String s = in.readUTF();
                        utf8[i] = s;
                        utf8List.add(s);
                    }
                    case 3, 4 -> in.skipBytes(4);
                    case 5, 6 -> {
                        in.skipBytes(8);
                        i++;
                    }
                    case 7 -> classNameIdx[i] = in.readUnsignedShort();
                    case 8, 16, 19, 20 -> in.skipBytes(2);
                    case 9, 10, 11 -> rawMemberRefs.add(new int[] {tag, in.readUnsignedShort(), in.readUnsignedShort()});
                    case 12 -> {
                        natNameIdx[i] = in.readUnsignedShort();
                        natDescIdx[i] = in.readUnsignedShort();
                    }
                    case 15 -> in.skipBytes(3);
                    case 17, 18 -> in.skipBytes(4);
                    default -> throw new IOException("Unsupported constant pool tag: " + tag);
                }
            }

            List<String> refs = new ArrayList<>(rawMemberRefs.size());
            for (int[] ref : rawMemberRefs) {
                String owner = utf8[classNameIdx[ref[1]]];
                String name = utf8[natNameIdx[ref[2]]];
                String desc = utf8[natDescIdx[ref[2]]];
                refs.add(owner + "." + name + ":" + desc);
            }
            return new ParsedConstantPool(utf8List, refs);
        }
    }

    record DrawnText(String text, int x, int y, boolean scissored, int color, boolean dropShadow) {
        DrawnText(String text, int x, int y, boolean scissored) {
            this(text, x, y, scissored, 0, false);
        }
    }

    /**
     * Headless {@link GuiGraphics} recorder. {@code GuiGraphics(Minecraft, BufferSource)} only reads
     * {@code minecraft.getGuiSprites()}, so passing a constructor-skipped {@link Minecraft} shell
     * avoids all OpenGL/window setup and leaves {@code Minecraft.getInstance()} untouched.
     */
    static final class RecordingGuiGraphics extends GuiGraphics {
        final List<Rect> drawnRects = new ArrayList<>();
        final List<Rect> scissors = new ArrayList<>();
        final List<DrawnText> drawnTexts = new ArrayList<>();
        int scissorDepth = 0;

        private RecordingGuiGraphics(Minecraft dummyMc) {
            super(dummyMc, null);
        }

        static RecordingGuiGraphics create() throws Exception {
            return new RecordingGuiGraphics(allocateWithoutConstructor(Minecraft.class));
        }

        private void recordBounds(int minX, int minY, int maxX, int maxY) {
            int x0 = Math.min(minX, maxX);
            int y0 = Math.min(minY, maxY);
            int x1 = Math.max(minX, maxX);
            int y1 = Math.max(minY, maxY);
            drawnRects.add(new Rect(x0, y0, x1 - x0, y1 - y0));
        }

        @Override
        public void fill(int minX, int minY, int maxX, int maxY, int color) {
            recordBounds(minX, minY, maxX, maxY);
        }

        @Override
        public void fill(int minX, int minY, int maxX, int maxY, int z, int color) {
            recordBounds(minX, minY, maxX, maxY);
        }

        @Override
        public void fill(RenderType renderType, int minX, int minY, int maxX, int maxY, int color) {
            recordBounds(minX, minY, maxX, maxY);
        }

        @Override
        public void fill(RenderType renderType, int minX, int minY, int maxX, int maxY, int z, int color) {
            recordBounds(minX, minY, maxX, maxY);
        }

        @Override
        public void fillGradient(int x1, int y1, int x2, int y2, int colorFrom, int colorTo) {
            recordBounds(x1, y1, x2, y2);
        }

        @Override
        public void renderOutline(int x, int y, int width, int height, int color) {
            drawnRects.add(new Rect(x, y, width, height));
        }

        @Override
        public void enableScissor(int minX, int minY, int maxX, int maxY) {
            scissorDepth++;
            scissors.add(new Rect(minX, minY, maxX - minX, maxY - minY));
        }

        @Override
        public void disableScissor() {
            scissorDepth--;
            assertTrue(scissorDepth >= 0, "disableScissor called without matching enableScissor");
        }

        @Override
        public int drawString(Font font, String text, int x, int y, int color, boolean dropShadow) {
            if (text != null) {
                drawnTexts.add(new DrawnText(text, x, y, scissorDepth > 0, color, dropShadow));
            }
            return x + (font != null && text != null ? font.width(text) : 0);
        }
    }

    static final class FakeActionPort implements DialogueActionPort {
        record SentMessage(
                String text, boolean detailRequested, String requestId, PinnedCrosshairTarget pinnedTarget) {
            SentMessage(String text, boolean detailRequested, String requestId) {
                this(text, detailRequested, requestId, null);
            }
        }

        ConnectionState connectionState;
        SessionContext session;
        boolean silentMode = false;
        boolean localControlResult = true;
        boolean summonResult = true;
        boolean summonThrows = false;
        boolean focusThrows = false;
        int sendSeq = 0;
        int sendCalls = 0;
        int twoArgSendCalls = 0;
        int threeArgSendCalls = 0;
        int cancelCalls = 0;
        int summonCalls = 0;
        final List<SentMessage> sentMessages = new ArrayList<>();
        final List<AllowedActionType> localControls = new ArrayList<>();
        final List<Boolean> focusCalls = new ArrayList<>();
        BiFunction<String, Boolean, String> sendHandler;

        FakeActionPort(ConnectionState connectionState, SessionContext session) {
            this.connectionState = connectionState;
            this.session = session;
        }

        @Override
        public String sendMessage(String text, boolean detailRequested) {
            sendCalls++;
            twoArgSendCalls++;
            String reqId = sendHandler != null ? sendHandler.apply(text, detailRequested) : ("req-" + (++sendSeq));
            sentMessages.add(new SentMessage(text, detailRequested, reqId, null));
            return reqId;
        }

        @Override
        public String sendMessage(String text, boolean detailRequested, PinnedCrosshairTarget pinnedTarget) {
            sendCalls++;
            threeArgSendCalls++;
            String reqId = sendHandler != null ? sendHandler.apply(text, detailRequested) : ("req-" + (++sendSeq));
            sentMessages.add(new SentMessage(text, detailRequested, reqId, pinnedTarget));
            return reqId;
        }

        @Override
        public void setDialogueFocused(boolean focused) {
            focusCalls.add(focused);
            if (focusThrows) {
                throw new IllegalStateException("simulated focus failure");
            }
        }

        @Override
        public boolean cancelActiveRequest() {
            cancelCalls++;
            return true;
        }

        @Override
        public boolean issueLocalControl(AllowedActionType action) {
            localControls.add(action);
            return localControlResult;
        }

        @Override
        public void setSilentMode(boolean silent) {
            this.silentMode = silent;
        }

        @Override
        public boolean isSilentMode() {
            return silentMode;
        }

        @Override
        public boolean summonOrCallCompanion() {
            summonCalls++;
            if (summonThrows) {
                throw new IllegalStateException("simulated summon failure");
            }
            return summonResult;
        }

        @Override
        public ConnectionState getConnectionState() {
            return connectionState;
        }

        @Override
        public Optional<SessionContext> getActiveSession() {
            return Optional.ofNullable(session);
        }
    }
}
