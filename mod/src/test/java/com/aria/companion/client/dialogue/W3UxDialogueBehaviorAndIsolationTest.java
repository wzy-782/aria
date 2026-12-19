package com.aria.companion.client.dialogue;

import static com.aria.companion.client.dialogue.W3UxDialogueLayoutTest.*;
import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.client.dialogue.DialogueCameraController.SessionAnchor;
import com.aria.companion.client.dialogue.DialogueViewState.OnboardingState;
import com.aria.companion.external.ExternalKnowledgeSettings;
import com.aria.companion.game.ActiveCompanionRegistry;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.CloudConnectionTestResult.CloudConfigPort;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.CredentialStorageMode;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.SessionContext;
import com.mojang.blaze3d.platform.InputConstants;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.narration.NarrationThunk;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.glfw.GLFW;

/**
 * Headless JUnit 5 verification of {@link AriaDialogueScreen} behavior, speaker &amp; HUD snapshot
 * formatting, onboarding &amp; secret safety, external-doc consent separation, input/submit/control
 * invariants, honesty guarantees, localization parity, and dedicated-server {@link Dist#CLIENT}
 * isolation (zero OpenGL, zero real keys, zero network).
 */
class W3UxDialogueBehaviorAndIsolationTest {

    private static final String SYNTHETIC_SECRET = "sk-test-synthetic-secret-9876543210";

    private static final Set<String> ALLOWED_TOP_LEVEL_CLIENT_SOURCES = Set.of(
            "AriaClientMod.java",
            "game/McClientHooks.java",
            "game/AriaCompanionClientRenderer.java");

    private static final List<String> ALLOWED_TOP_LEVEL_CLIENT_CLASS_PREFIXES = List.of(
            "AriaClientMod",
            "game/McClientHooks",
            "game/AriaCompanionClientRenderer");

    private static final List<String> NEW_LANG_KEYS = List.of(
            "screen.aria.dialogue.mode_degraded",
            "screen.aria.dialogue.title_speaker",
            "screen.aria.dialogue.placeholder_speaker",
            "screen.aria.dialogue.pending_speaker",
            "screen.aria.dialogue.empty_hint_secondary_speaker",
            "screen.aria.dialogue.silent_active_speaker",
            "screen.aria.dialogue.follow_short",
            "screen.aria.dialogue.stay_short",
            "screen.aria.dialogue.summon",
            "screen.aria.dialogue.mute_short",
            "screen.aria.dialogue.unmute_short",
            "screen.aria.dialogue.detail_off",
            "screen.aria.dialogue.detail_on",
            "screen.aria.dialogue.detail_tooltip",
            "screen.aria.dialogue.setup_api",
            "screen.aria.dialogue.onboarding_unconfigured",
            "screen.aria.dialogue.onboarding_degraded",
            "screen.aria.dialogue.onboarding_legacy_offline",
            "screen.aria.dialogue.status_absent",
            "screen.aria.dialogue.status_hp",
            "screen.aria.dialogue.status_mode_idle",
            "screen.aria.dialogue.status_mode_follow",
            "screen.aria.dialogue.status_mode_stay",
            "screen.aria.dialogue.mood_calm",
            "screen.aria.dialogue.mood_curious",
            "screen.aria.dialogue.mood_happy",
            "screen.aria.dialogue.mood_worried",
            "screen.aria.dialogue.mood_alert",
            "screen.aria.dialogue.mood_surprised",
            "screen.aria.dialogue.mood_focused",
            "message.aria.companion_busy");

    private Language originalLanguage;

    @BeforeEach
    void setUp() {
        this.originalLanguage = Language.getInstance();
        Language.inject(emptyFallbackLanguage());
        resetGlobalClientState();
    }

    @AfterEach
    void tearDown() {
        Language.inject(this.originalLanguage);
        resetGlobalClientState();
    }

    @Test
    void originsAndRepeatedOpensDoNotClobberNewerScreenListenerOrCamera() throws Exception {
        Font font = createHeadlessFont();
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(DEFAULT_SESSION);
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);

        // Public constructors: 2-arg defaults to KEYBOARD, null origin defaults to KEYBOARD, explicit preserved.
        assertEquals(DialogueOpenOrigin.KEYBOARD, new AriaDialogueScreen(state, port).getOpenOrigin());
        assertEquals(DialogueOpenOrigin.KEYBOARD, new AriaDialogueScreen(state, port, null).getOpenOrigin());
        assertEquals(
                DialogueOpenOrigin.IN_PERSON,
                new AriaDialogueScreen(state, port, DialogueOpenOrigin.IN_PERSON).getOpenOrigin());
        assertEquals(
                DialogueOpenOrigin.KEYBOARD,
                new AriaDialogueScreen(state, port, DialogueOpenOrigin.KEYBOARD).getOpenOrigin());

        DialogueCameraController camera = new DialogueCameraController();
        AriaDialogueScreen older = new AriaDialogueScreen(
                state, port, DialogueOpenOrigin.KEYBOARD, () -> null, () -> presentSnapshot("aria", "Aria"), s -> {}, camera);
        AriaDialogueScreen newer = new AriaDialogueScreen(
                state, port, DialogueOpenOrigin.IN_PERSON, () -> null, () -> presentSnapshot("aria", "Aria"), s -> {}, camera);

        initScreen(older, font, 480, 270);
        initScreen(newer, font, 480, 270);
        camera.beginSession(newer, new SessionAnchor(OWNER_UUID, COMPANION_UUID, "aria", "minecraft:overworld", 480, 270));

        // Closing and removing the older screen must NOT clear newer's changeListener or camera session.
        older.onClose();
        older.removed();
        assertTrue(camera.isActive(), "Closing old screen must not clear newer screen's camera session");

        state.onReplyReceived(makeReply(DEFAULT_SESSION, "r-live", "ok", "Aria", "新面板收到的实时消息", null, "live"));
        assertTrue(
                String.join("", newer.getCachedLineTexts()).contains("新面板收到的实时消息"),
                "Newer screen's changeListener must remain attached after older screen closes");
        assertFalse(
                String.join("", older.getCachedLineTexts()).contains("新面板收到的实时消息"),
                "Detached older screen must not receive updates");
    }

    @Test
    void actualSpeakerSnapshotNormalizationStatusFormattingAndRegistryFallback() throws Exception {
        // CompanionHudSnapshot normalization.
        CompanionHudSnapshot absentDefault = CompanionHudSnapshot.absentDefault();
        assertFalse(absentDefault.present());
        assertEquals("aria", absentDefault.characterId());
        assertEquals("Aria", absentDefault.displayName());
        assertFalse(absentDefault.hasHealth());

        CompanionHudSnapshot absentStripped = new CompanionHudSnapshot(
                false, COMPANION_UUID, "  EMBER ", "§a小火花\n", 20.0F, 40.0F, "FOLLOW", "HAPPY", true);
        assertFalse(absentStripped.present());
        assertEquals("ember", absentStripped.characterId());
        assertEquals("小火花", absentStripped.displayName());
        assertNull(absentStripped.entityUuid());
        assertNull(absentStripped.health());
        assertNull(absentStripped.maxHealth());
        assertNull(absentStripped.modeId());
        assertNull(absentStripped.moodId());
        assertFalse(absentStripped.busyInCombat());

        CompanionHudSnapshot clampedHigh = new CompanionHudSnapshot(
                true, COMPANION_UUID, "  ", "§b", 55.0F, 40.0F, " STAY ", "  ", false);
        assertEquals("aria", clampedHigh.characterId());
        assertEquals("Aria", clampedHigh.displayName());
        assertEquals(40.0F, clampedHigh.health());
        assertEquals(40.0F, clampedHigh.maxHealth());
        assertEquals("stay", clampedHigh.modeId());
        assertNull(clampedHigh.moodId());

        CompanionHudSnapshot clampedLow = new CompanionHudSnapshot(
                true, COMPANION_UUID, "lyra", "Lyra", -5.0F, 40.0F, null, " CURIOUS ", true);
        assertEquals(0.0F, clampedLow.health());
        assertEquals("curious", clampedLow.moodId());
        assertTrue(clampedLow.busyInCombat());

        for (Float[] badHp : new Float[][] {
            {Float.NaN, 40.0F},
            {20.0F, Float.NaN},
            {Float.POSITIVE_INFINITY, 40.0F},
            {20.0F, Float.POSITIVE_INFINITY},
            {20.0F, 0.0F},
            {20.0F, -10.0F},
            {null, 40.0F},
            {20.0F, null}
        }) {
            CompanionHudSnapshot bad = new CompanionHudSnapshot(
                    true, COMPANION_UUID, "aria", "Aria", badHp[0], badHp[1], "idle", "calm", false);
            assertFalse(bad.hasHealth());
            assertNull(bad.health());
            assertNull(bad.maxHealth());
        }

        // formatCompanionStatusText (fallback zh_cn).
        assertEquals("未在附近 · 可点「呼唤」", AriaDialogueScreen.formatCompanionStatusText(null));
        assertEquals("未在附近 · 可点「呼唤」", AriaDialogueScreen.formatCompanionStatusText(absentDefault));
        assertEquals(
                "HP 1/40 · 跟随 · 开心",
                AriaDialogueScreen.formatCompanionStatusText(new CompanionHudSnapshot(
                        true, COMPANION_UUID, "ember", "Ember", 0.4F, 40.0F, "follow", "happy", false)));
        assertEquals(
                "HP 0/40 · 待命 · 平静",
                AriaDialogueScreen.formatCompanionStatusText(new CompanionHudSnapshot(
                        true, COMPANION_UUID, "aria", "Aria", 0.0F, 40.0F, "idle", "calm", false)));
        assertEquals(
                "等待 · 专注",
                AriaDialogueScreen.formatCompanionStatusText(new CompanionHudSnapshot(
                        true, COMPANION_UUID, "lyra", "Lyra", Float.NaN, 40.0F, "stay", "focused", false)));
        assertEquals(
                "HP 15/20",
                AriaDialogueScreen.formatCompanionStatusText(new CompanionHudSnapshot(
                        true, COMPANION_UUID, "aria", "Aria", 15.0F, 20.0F, "teleporting", "ecstatic", false)));
        assertEquals(
                "",
                AriaDialogueScreen.formatCompanionStatusText(new CompanionHudSnapshot(
                        true, COMPANION_UUID, "aria", "Aria", null, null, "unknown", "unknown", false)));

        Map<String, String> expectedMoods = Map.of(
                "calm", "平静",
                "curious", "好奇",
                "happy", "开心",
                "worried", "担忧",
                "alert", "警戒",
                "surprised", "惊讶",
                "focused", "专注");
        for (Map.Entry<String, String> entry : expectedMoods.entrySet()) {
            assertEquals(
                    entry.getValue(),
                    AriaDialogueScreen.formatCompanionStatusText(new CompanionHudSnapshot(
                            true, COMPANION_UUID, "aria", "Aria", null, null, null, entry.getKey(), false)));
        }

        // captureSnapshot fallback via ActiveCompanionRegistry.
        assertEquals(CompanionHudSnapshot.absentDefault(), CompanionClientSync.snapshotFromEntity(null));
        assertEquals(CompanionHudSnapshot.absentDefault(), CompanionClientSync.captureSnapshot(null, null));
        assertEquals(CompanionHudSnapshot.absentDefault(), CompanionClientSync.captureSnapshot(null, DEFAULT_SESSION));
        ActiveCompanionRegistry.put(DEFAULT_SESSION.saveId(), OWNER_UUID, PlanningCompanionId.EMBER);
        assertEquals(
                CompanionHudSnapshot.absent("ember", "Ember"),
                CompanionClientSync.captureSnapshot(null, DEFAULT_SESSION));
        ActiveCompanionRegistry.put(DEFAULT_SESSION.saveId(), OWNER_UUID, PlanningCompanionId.LYRA);
        assertEquals(
                CompanionHudSnapshot.absent("lyra", "Lyra"),
                CompanionClientSync.captureSnapshot(null, DEFAULT_SESSION));

        // Actual speaker propagation across DialogueViewState, UxClientHooks.summonOrCallCompanion, and screen.
        Font font = createHeadlessFont();
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(DEFAULT_SESSION);
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
        AtomicReference<CompanionHudSnapshot> snap = new AtomicReference<>(presentSnapshot("ember", "Ember"));
        AriaDialogueScreen screen = new AriaDialogueScreen(
                state, port, DialogueOpenOrigin.KEYBOARD, () -> null, snap::get, s -> {}, null);
        initScreen(screen, font, 640, 360);

        for (String[] pair : new String[][] {{"ember", "Ember"}, {"lyra", "Lyra"}, {"aria", "§e星图旅者"}}) {
            String expectedName = pair[1].startsWith("§") ? "星图旅者" : pair[1];
            snap.set(presentSnapshot(pair[0], pair[1]));
            screen.tick();
            assertEquals(expectedName, state.getActiveSpeakerName());
            assertEquals(expectedName + " · 同行", screen.getHeaderTitleText());
            assertEquals("对 " + expectedName + " 说点什么…", findSingleEditBox(screen).getMessage().getString());

            // Blank / formatting-only reply.speaker falls back to activeSpeakerName.
            state.onReplyReceived(makeReply(DEFAULT_SESSION, "sp-" + pair[0], "ok", "   ", "你好", null, "live"));
            assertEquals(expectedName, state.getEntries().get(state.getEntries().size() - 1).speaker());

            // Empty error reply uses activeSpeakerName.
            state.onReplyReceived(makeReply(DEFAULT_SESSION, "err-" + pair[0], "error", "", "", null, "live"));
            assertEquals(expectedName + " 暂时没能整理好回复。", state.getStatusNotice());

            // toggleSilentMode uses activeSpeakerName.
            if (state.isSilentMode()) {
                state.toggleSilentMode(port);
            }
            assertTrue(state.toggleSilentMode(port));
            assertEquals("已开启免打扰：" + expectedName + " 仅在你主动提问时回复。", state.getStatusNotice());
            assertFalse(state.toggleSilentMode(port));

            // Summon failure (null port, false return, thrown exception) uses activeSpeakerName.
            assertFalse(UxClientHooks.summonOrCallCompanion(null, state));
            assertEquals("同伴连接尚未初始化，暂时无法呼唤 " + expectedName + "。", state.getStatusNotice());
            port.summonResult = false;
            assertFalse(UxClientHooks.summonOrCallCompanion(port, state));
            assertEquals("当前无法召唤或呼唤 " + expectedName + "。", state.getStatusNotice());
            port.summonThrows = true;
            assertFalse(UxClientHooks.summonOrCallCompanion(port, state));
            assertEquals("当前无法召唤或呼唤 " + expectedName + "。", state.getStatusNotice());
            port.summonThrows = false;
            port.summonResult = true;
        }

        // Pending banner and silent banner use actual speaker.
        state.setDraftInput("测试");
        String req = state.submitDraft(port, false) == DialogueViewState.SubmitOutcome.SENT
                ? state.getActiveRequestId()
                : null;
        assertNotNull(req);
        assertTrue(screen.getStatusBannerText().startsWith("星图旅者 正在思考…"));
        state.onReplyReceived(makeReply(DEFAULT_SESSION, req, "ok", null, "收到", null, "live"));
        assertEquals("星图旅者", state.getEntries().get(state.getEntries().size() - 1).speaker());

        // onSessionChanged resets activeSpeakerName to Aria and detailRequested to false.
        state.setDetailRequested(true);
        state.onSessionChanged(new SessionContext("sess-2", "save-2", OWNER_UUID.toString()));
        assertEquals("Aria", state.getActiveSpeakerName());
        assertFalse(state.isDetailRequested());
    }

    @Test
    void onboardingMatrixSecretSafetyAndDegradedBadgeNeverCallForbiddenPortMethods() throws Exception {
        CloudProviderConfig validCfg = CloudProviderConfig.defaults();
        CloudProviderConfig invalidCfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI, "http://example.com/v1", "gpt-4.1-mini", 10_000, 256);
        assertTrue(validCfg.validateForLiveCall().isEmpty());
        assertTrue(invalidCfg.validateForLiveCall().isPresent());

        // cloudPort == null.
        assertEquals(OnboardingState.NONE, DialogueViewState.resolveOnboardingState(null, ConnectionState.CONNECTED_LIVE));
        assertEquals(OnboardingState.NONE, DialogueViewState.resolveOnboardingState(null, ConnectionState.CONNECTED_FAKE));
        for (ConnectionState cs : List.of(
                ConnectionState.OFFLINE, ConnectionState.DISCONNECTED, ConnectionState.DEGRADED, ConnectionState.CONNECTING)) {
            assertEquals(OnboardingState.UNCONFIGURED_SESSION_KEY, DialogueViewState.resolveOnboardingState(null, cs));
        }

        // JAVA_OFFLINE_TEST -> always NONE.
        for (ConnectionState cs : ConnectionState.values()) {
            CloudConfigPort p = strictCloudPort(NativeRuntimeMode.JAVA_OFFLINE_TEST, null, false, cs);
            assertEquals(OnboardingState.NONE, DialogueViewState.resolveOnboardingState(p, cs));
        }

        // LEGACY_PYTHON_HTTP -> LEGACY_OFFLINE on OFFLINE/DISCONNECTED/DEGRADED, else NONE.
        for (ConnectionState cs : ConnectionState.values()) {
            CloudConfigPort p = strictCloudPort(NativeRuntimeMode.LEGACY_PYTHON_HTTP, null, false, cs);
            OnboardingState expected = (cs == ConnectionState.OFFLINE
                            || cs == ConnectionState.DISCONNECTED
                            || cs == ConnectionState.DEGRADED)
                    ? OnboardingState.LEGACY_OFFLINE
                    : OnboardingState.NONE;
            assertEquals(expected, DialogueViewState.resolveOnboardingState(p, cs), "legacy " + cs);
        }

        // JAVA_LIVE matrix.
        for (ConnectionState cs : ConnectionState.values()) {
            if (cs == ConnectionState.CONNECTED_FAKE) {
                assertEquals(
                        OnboardingState.NONE,
                        DialogueViewState.resolveOnboardingState(
                                strictCloudPort(NativeRuntimeMode.JAVA_LIVE, null, false, cs), cs));
                continue;
            }
            assertEquals(
                    OnboardingState.UNCONFIGURED_SESSION_KEY,
                    DialogueViewState.resolveOnboardingState(
                            strictCloudPort(NativeRuntimeMode.JAVA_LIVE, null, true, cs), cs));
            assertEquals(
                    OnboardingState.UNCONFIGURED_SESSION_KEY,
                    DialogueViewState.resolveOnboardingState(
                            strictCloudPort(NativeRuntimeMode.JAVA_LIVE, invalidCfg, true, cs), cs));
            assertEquals(
                    OnboardingState.UNCONFIGURED_SESSION_KEY,
                    DialogueViewState.resolveOnboardingState(
                            strictCloudPort(NativeRuntimeMode.JAVA_LIVE, validCfg, false, cs), cs));
            OnboardingState expectedConfigured =
                    (cs == ConnectionState.DEGRADED || cs == ConnectionState.OFFLINE)
                            ? OnboardingState.CONFIGURED_DEGRADED
                            : OnboardingState.NONE;
            assertEquals(
                    expectedConfigured,
                    DialogueViewState.resolveOnboardingState(
                            strictCloudPort(NativeRuntimeMode.JAVA_LIVE, validCfg, true, cs), cs),
                    "java_live configured " + cs);
        }

        // null runtimeMode falls back cleanly.
        assertEquals(
                OnboardingState.UNCONFIGURED_SESSION_KEY,
                DialogueViewState.resolveOnboardingState(
                        strictCloudPort(null, validCfg, true, ConnectionState.DEGRADED), ConnectionState.DEGRADED));

        // Exact preserved DialogueViewState.getModeBadgeLabel() strings.
        DialogueViewState badgeState = new DialogueViewState();
        badgeState.onConnectionStateChanged(ConnectionState.CONNECTED_LIVE, "");
        assertEquals("云端推理", badgeState.getModeBadgeLabel());
        badgeState.onConnectionStateChanged(ConnectionState.CONNECTED_FAKE, "");
        assertEquals("离线演示", badgeState.getModeBadgeLabel());
        badgeState.onConnectionStateChanged(ConnectionState.DEGRADED, "");
        assertEquals("离线降级", badgeState.getModeBadgeLabel());
        badgeState.onConnectionStateChanged(ConnectionState.CONNECTING, "");
        assertEquals("连接中…", badgeState.getModeBadgeLabel());
        badgeState.onConnectionStateChanged(ConnectionState.OFFLINE, "");
        assertEquals("离线", badgeState.getModeBadgeLabel());
        badgeState.onConnectionStateChanged(ConnectionState.DISCONNECTED, "");
        assertEquals("离线", badgeState.getModeBadgeLabel());

        // AriaDialogueScreen.init() and tick() across all 4 OnboardingStates with strict CloudConfigPort + secret check.
        Font font = createHeadlessFont();
        List<Map.Entry<OnboardingState, CloudConfigPort>> cases = List.of(
                Map.entry(OnboardingState.NONE, strictCloudPort(
                        NativeRuntimeMode.JAVA_LIVE, validCfg, true, ConnectionState.CONNECTED_LIVE)),
                Map.entry(OnboardingState.UNCONFIGURED_SESSION_KEY, strictCloudPort(
                        NativeRuntimeMode.JAVA_LIVE, validCfg, false, ConnectionState.DEGRADED)),
                Map.entry(OnboardingState.CONFIGURED_DEGRADED, strictCloudPort(
                        NativeRuntimeMode.JAVA_LIVE, validCfg, true, ConnectionState.DEGRADED)),
                Map.entry(OnboardingState.LEGACY_OFFLINE, strictCloudPort(
                        NativeRuntimeMode.LEGACY_PYTHON_HTTP, null, false, ConnectionState.OFFLINE)));

        for (Map.Entry<OnboardingState, CloudConfigPort> entry : cases) {
            CloudConfigPort strict = entry.getValue();
            ConnectionState cs = strict.currentConnectionState();
            DialogueViewState state = new DialogueViewState();
            state.onSessionChanged(DEFAULT_SESSION);
            state.onConnectionStateChanged(cs, "Bearer " + SYNTHETIC_SECRET);
            FakeActionPort port = new FakeActionPort(cs, DEFAULT_SESSION);

            AriaDialogueScreen screen = new AriaDialogueScreen(
                    state, port, DialogueOpenOrigin.KEYBOARD, () -> strict,
                    () -> presentSnapshot("aria", "Aria"), s -> {}, null);
            initScreen(screen, font, 480, 270);
            screen.tick();
            screen.tick();

            assertEquals(entry.getKey(), screen.getOnboardingState());
            assertFalse(screen.getOnboardingText().contains(SYNTHETIC_SECRET));
            assertFalse(screen.getHeaderTitleText().contains(SYNTHETIC_SECRET));
            assertFalse(screen.getStatusBannerText().contains(SYNTHETIC_SECRET));
            Button onbBtn = findButtonByKey(screen, "screen.aria.dialogue.setup_api");
            String tip = extractTooltipText(onbBtn.getTooltip());
            assertFalse(tip.contains(SYNTHETIC_SECRET));
        }

        // Verify en_us CONFIGURED_DEGRADED badge renders "Degraded" while getModeBadgeLabel stays "离线降级".
        Language.inject(mapLanguage(loadLangFileStrict("en_us.json")));
        DialogueViewState degState = new DialogueViewState();
        degState.onSessionChanged(DEFAULT_SESSION);
        CloudConfigPort degPort = strictCloudPort(
                NativeRuntimeMode.JAVA_LIVE, validCfg, true, ConnectionState.DEGRADED);
        AriaDialogueScreen degScreen = new AriaDialogueScreen(
                degState, new FakeActionPort(ConnectionState.DEGRADED, DEFAULT_SESSION),
                DialogueOpenOrigin.KEYBOARD, () -> degPort, () -> presentSnapshot("aria", "Aria"), s -> {}, null);
        initScreen(degScreen, font, 480, 270);
        assertEquals("离线降级", degState.getModeBadgeLabel());
        RecordingGuiGraphics gg = RecordingGuiGraphics.create();
        List<Renderable> saved = new ArrayList<>(degScreen.renderables);
        degScreen.renderables.clear();
        try {
            degScreen.render(gg, 0, 0, 0.0F);
        } finally {
            degScreen.renderables.addAll(saved);
        }
        assertTrue(gg.drawnTexts.stream().anyMatch(t -> "Degraded".equals(t.text())));
    }

    @Test
    void settingsRoundtripPreservesDraftRefreshesOnboardingKeepsExternalConsentSeparateAndPreventsDraftResurrection(
            @TempDir Path tempDir) throws Exception {
        Font font = createHeadlessFont();

        for (boolean initialConsent : new boolean[] {false, true}) {
            Path extFile = tempDir.resolve("ext-" + initialConsent + ".json");
            ExternalKnowledgeSettings ext = new ExternalKnowledgeSettings(() -> extFile, k -> null, k -> null);
            ext.setPlayerEnabled(initialConsent);
            ExternalKnowledgeSettings.setSharedOverrideForTesting(ext);

            MutableCloudConfigPort cloudPort = new MutableCloudConfigPort();
            UxClientHooks.bindCloudConfigPort(cloudPort);
            DialogueViewState state = new DialogueViewState();
            state.onSessionChanged(DEFAULT_SESSION);
            FakeActionPort actionPort = new FakeActionPort(ConnectionState.DEGRADED, DEFAULT_SESSION);
            DialogueCameraController camera = new DialogueCameraController();
            List<Screen> openedParents = new ArrayList<>();

            AriaDialogueScreen dialogue = new AriaDialogueScreen(
                    state,
                    actionPort,
                    DialogueOpenOrigin.IN_PERSON,
                    () -> cloudPort,
                    () -> presentSnapshot("ember", "Ember"),
                    openedParents::add,
                    camera);
            initScreen(dialogue, font, 640, 360);
            assertEquals(OnboardingState.UNCONFIGURED_SESSION_KEY, dialogue.getOnboardingState());
            assertEquals(initialConsent, ExternalKnowledgeSettings.isPlayerPreferenceEnabledShared());

            // Both settingsButton and onboardingButton trigger openSettingsAction.
            findButtonByKey(dialogue, "screen.aria.dialogue.settings").onPress();
            assertEquals(1, openedParents.size());
            assertSame(dialogue, openedParents.get(0));

            String draft = "去设置前写了一半的问题";
            findSingleEditBox(dialogue).setValue(draft);
            camera.beginSession(
                    dialogue, new SessionAnchor(OWNER_UUID, COMPANION_UUID, "ember", "minecraft:overworld", 640, 360));
            assertTrue(camera.isActive());

            findButtonByKey(dialogue, "screen.aria.dialogue.setup_api").onPress();
            assertEquals(2, openedParents.size());
            assertSame(dialogue, openedParents.get(1));
            assertFalse(camera.isActive(), "Opening settings via onboardingButton must clear camera");
            dialogue.removed();

            // Open AriaSettingsScreen, save synthetic API key (without touching external-doc toggle).
            AriaSettingsScreen settings = new AriaSettingsScreen(dialogue, cloudPort);
            initScreen(settings, font, 320, 240);
            assertEquals(initialConsent, ExternalKnowledgeSettings.isPlayerPreferenceEnabledShared());
            EditBox apiKeyBox = findEditBoxByKey(settings, "screen.aria.settings.api_key");
            apiKeyBox.setValue(SYNTHETIC_SECRET);
            findButtonByKey(settings, "screen.aria.settings.save").onPress();

            assertTrue(cloudPort.hasCredentialForCurrentEndpoint());
            assertEquals("", apiKeyBox.getValue(), "API key input must be wiped after save");
            assertEquals(
                    initialConsent,
                    ExternalKnowledgeSettings.isPlayerPreferenceEnabledShared(),
                    "Saving API config must NOT modify external-doc consent");
            assertEquals(initialConsent, ExternalKnowledgeSettings.isEffectivelyEnabledShared());

            // Explicitly toggling the separate external-doc button DOES change consent independently.
            Button extBtn = findButtonByAnyKey(
                    settings,
                    "screen.aria.settings.external_knowledge_on",
                    "screen.aria.settings.external_knowledge_off");
            assertTrue(extBtn.active);
            extBtn.onPress();
            assertEquals(!initialConsent, ExternalKnowledgeSettings.isPlayerPreferenceEnabledShared());
            extBtn.onPress();
            assertEquals(initialConsent, ExternalKnowledgeSettings.isPlayerPreferenceEnabledShared());

            // Close settings and return to dialogue (re-init mirrors Minecraft.setScreen(parent)).
            findButtonByKey(settings, "screen.aria.settings.back").onPress();
            settings.removed();
            initScreen(dialogue, font, 640, 360);

            assertEquals(draft, findSingleEditBox(dialogue).getValue(), "Draft must survive settings roundtrip");
            assertEquals(OnboardingState.NONE, dialogue.getOnboardingState(), "Onboarding must clear after saving key");
            assertFalse(dialogue.getLayout().showOnboarding());
            assertFalse(camera.isActive(), "Camera must stay cleared after returning from settings");
            assertFalse(dialogue.getOnboardingText().contains(SYNTHETIC_SECRET));
            assertFalse(dialogue.getHeaderTitleText().contains(SYNTHETIC_SECRET));
            assertFalse(dialogue.getStatusBannerText().contains(SYNTHETIC_SECRET));

            // onClose() -> onSessionChanged(null) -> removed() must NOT resurrect cleared draft.
            dialogue.onClose();
            assertEquals(draft, state.getDraftInput());
            state.onSessionChanged(null);
            assertEquals("", state.getDraftInput());
            dialogue.removed();
            assertEquals("", state.getDraftInput(), "removed() after onClose() must not resurrect cleared draft");

            // Also verify onSessionChanged(null) while still attached clears inputBox before removed().
            state.onSessionChanged(DEFAULT_SESSION);
            initScreen(dialogue, font, 640, 360);
            findSingleEditBox(dialogue).setValue("登出时仍在输入的草稿");
            state.onSessionChanged(null);
            assertEquals("", findSingleEditBox(dialogue).getValue());
            dialogue.removed();
            assertEquals("", state.getDraftInput());
        }
    }

    @Test
    void enterDedupDetailToggleCancelMidReplyCloseAbsentControlsOfflineAndCjkInput() throws Exception {
        Font font = createHeadlessFont();
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(DEFAULT_SESSION);
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
        AtomicReference<CompanionHudSnapshot> snap = new AtomicReference<>(presentSnapshot("ember", "Ember"));

        AriaDialogueScreen screen = new AriaDialogueScreen(
                state, port, DialogueOpenOrigin.KEYBOARD, () -> null, snap::get, s -> {}, new DialogueCameraController());
        initScreen(screen, font, 640, 360);

        EditBox input = findSingleEditBox(screen);
        Button sendBtn = findButtonByKey(screen, "screen.aria.dialogue.send");
        Button cancelBtn = findButtonByKey(screen, "screen.aria.dialogue.cancel");
        Button detailBtn = findButtonByKey(screen, "screen.aria.dialogue.detail_off");
        Button followBtn = findButtonByKey(screen, "screen.aria.dialogue.follow_short");
        Button stayBtn = findButtonByKey(screen, "screen.aria.dialogue.stay_short");
        Button summonBtn = findButtonByKey(screen, "screen.aria.dialogue.summon");
        Button muteBtn = findButtonByKey(screen, "screen.aria.dialogue.mute_short");
        Button settingsBtn = findButtonByKey(screen, "screen.aria.dialogue.settings");
        Button closeBtn = findCloseButton(screen);

        // Initial control states (empty draft, port bound, not pending).
        assertFalse(sendBtn.active);
        assertFalse(cancelBtn.active);
        assertTrue(detailBtn.active);
        assertTrue(followBtn.active && stayBtn.active && summonBtn.active && muteBtn.active);
        assertTrue(settingsBtn.active && closeBtn.active);
        assertEquals("开启后提问会请求更详细的步骤说明。", extractTooltipText(detailBtn.getTooltip()));

        // Whitespace-only draft keeps send disabled.
        input.setValue("   ");
        assertFalse(sendBtn.active);
        input.setValue("");

        // charTyped CJK characters into focused EditBox.
        String cjk = "我们接下来干嘛？";
        for (char ch : cjk.toCharArray()) {
            assertTrue(screen.charTyped(ch, 0));
        }
        assertEquals(cjk, input.getValue());
        assertEquals(cjk, state.getDraftInput());
        assertTrue(sendBtn.active);

        // Shift+Enter does NOT submit.
        assertFalse(screen.keyPressed(InputConstants.KEY_RETURN, 0, GLFW.GLFW_MOD_SHIFT));
        assertEquals(0, port.sendCalls);
        assertEquals(cjk, input.getValue());

        // Held-Enter repeat blocked when send fails (draft preserved), and keyReleased resets it.
        port.sendHandler = (text, detail) -> "";
        assertTrue(screen.keyPressed(InputConstants.KEY_RETURN, 0, 0));
        assertEquals(1, port.sendCalls);
        assertEquals(cjk, input.getValue());
        assertEquals("当前无法发送提问，你的输入已保留。", state.getStatusNotice());
        assertTrue(screen.keyPressed(InputConstants.KEY_RETURN, 0, 0));
        assertEquals(1, port.sendCalls, "Held-Enter repeat must be blocked");

        // New non-empty user edit resets enterHeld even without keyReleased.
        assertTrue(screen.charTyped('！', 0));
        assertTrue(screen.keyPressed(InputConstants.KEY_RETURN, 0, 0));
        assertEquals(2, port.sendCalls, "New non-empty edit must reset enterHeld");

        // keyReleased resets enterHeld; test KEY_NUMPADENTER and detailRequested = false.
        screen.keyReleased(InputConstants.KEY_RETURN, 0, 0);
        port.sendHandler = null;
        assertTrue(screen.keyPressed(InputConstants.KEY_NUMPADENTER, 0, 0));
        assertEquals(3, port.sendCalls);
        assertFalse(port.sentMessages.get(2).detailRequested());
        String req1 = port.sentMessages.get(2).requestId();
        assertEquals("", input.getValue());

        // Pending control states and ALREADY_PENDING double-submit guard.
        assertFalse(sendBtn.active);
        assertTrue(cancelBtn.active);
        assertFalse(detailBtn.active);
        assertTrue(followBtn.active && stayBtn.active && summonBtn.active && muteBtn.active);
        input.setValue("第二条问题");
        assertFalse(sendBtn.active);
        assertEquals(DialogueViewState.SubmitOutcome.ALREADY_PENDING, state.submitDraft(port, false));
        assertEquals(3, port.sendCalls);
        assertEquals("第二条问题", state.getDraftInput());

        // Transient error restores draft when empty; held-Enter must still stay blocked.
        input.setValue("");
        screen.keyReleased(InputConstants.KEY_NUMPADENTER, 0, 0);
        state.onError(req1, "timeout", "超时");
        assertEquals(cjk + "！", input.getValue());
        assertTrue(screen.keyPressed(InputConstants.KEY_RETURN, 0, 0));
        assertEquals(4, port.sendCalls);
        String req2 = port.sentMessages.get(3).requestId();
        state.onError(req2, "timeout", "再次超时");
        assertEquals(cjk + "！", input.getValue());
        assertTrue(screen.keyPressed(InputConstants.KEY_RETURN, 0, 0));
        assertEquals(4, port.sendCalls, "Held-Enter must not resubmit error-restored draft");
        screen.keyReleased(InputConstants.KEY_RETURN, 0, 0);

        // detailButton toggle passes detailRequested = true then false.
        detailBtn.onPress();
        assertEquals("详答:开", detailBtn.getMessage().getString());
        assertTrue(screen.keyPressed(InputConstants.KEY_RETURN, 0, 0));
        screen.keyReleased(InputConstants.KEY_RETURN, 0, 0);
        assertTrue(port.sentMessages.get(4).detailRequested());
        String req3 = port.sentMessages.get(4).requestId();

        // Cancellation clears pending, invokes port, and fences late reply.
        int entriesBeforeCancel = state.getHistoryCount();
        cancelBtn.onPress();
        assertEquals(1, port.cancelCalls);
        assertFalse(state.isPending());
        assertFalse(cancelBtn.active);
        assertTrue(detailBtn.active);
        state.onReplyReceived(makeReply(DEFAULT_SESSION, req3, "ok", "Ember", "迟到的已取消回复", null, "live"));
        assertEquals(entriesBeforeCancel, state.getHistoryCount());

        // Toggle detail back off, send, close mid-reply, verify reply is recorded and visible on reopen.
        detailBtn.onPress();
        assertEquals("详答:关", detailBtn.getMessage().getString());
        input.setValue("简短回答");
        sendBtn.onPress();
        assertFalse(port.sentMessages.get(5).detailRequested());
        String req4 = port.sentMessages.get(5).requestId();
        screen.onClose();
        screen.removed();
        state.onReplyReceived(makeReply(DEFAULT_SESSION, req4, "ok", "Ember", "关窗期间抵达的答案", null, "live"));
        assertFalse(state.isPending());

        AriaDialogueScreen reopened = new AriaDialogueScreen(
                state, port, DialogueOpenOrigin.KEYBOARD, () -> null, snap::get, s -> {}, null);
        initScreen(reopened, font, 640, 360);
        assertTrue(String.join("", reopened.getCachedLineTexts()).contains("关窗期间抵达的答案"));

        // Absent companion: settings + summon active; summon true = zero fake receipt; false = honest notice.
        snap.set(CompanionHudSnapshot.absent("ember", "Ember"));
        reopened.tick();
        String absentStatus = AriaDialogueScreen.formatCompanionStatusText(reopened.getCompanionSnapshot());
        assertEquals("未在附近 · 可点「呼唤」", absentStatus);
        assertFalse(absentStatus.contains("HP"));
        assertTrue(findButtonByKey(reopened, "screen.aria.dialogue.settings").active);
        Button reopenSummon = findButtonByKey(reopened, "screen.aria.dialogue.summon");
        assertTrue(reopenSummon.active);

        int countBeforeSummon = state.getHistoryCount();
        String noticeBeforeSummon = state.getStatusNotice();
        port.summonResult = true;
        reopenSummon.onPress();
        assertEquals(1, port.summonCalls);
        assertEquals(countBeforeSummon, state.getHistoryCount(), "summon=true must not fabricate a success receipt");
        assertEquals(noticeBeforeSummon, state.getStatusNotice());

        port.summonResult = false;
        reopenSummon.onPress();
        assertEquals(countBeforeSummon + 1, state.getHistoryCount());
        assertEquals("当前无法召唤或呼唤 Ember。", state.getStatusNotice());

        // Offline: question draft preserved; local controls (FOLLOW, STAY, mute, direct command) still work.
        port.connectionState = ConnectionState.OFFLINE;
        state.onConnectionStateChanged(ConnectionState.OFFLINE, "");
        EditBox reopenInput = findSingleEditBox(reopened);
        reopenInput.setValue("离线时想问的问题");
        int sendsBeforeOffline = port.sendCalls;
        assertTrue(reopened.keyPressed(InputConstants.KEY_RETURN, 0, 0));
        reopened.keyReleased(InputConstants.KEY_RETURN, 0, 0);
        assertEquals(sendsBeforeOffline, port.sendCalls);
        assertEquals("离线时想问的问题", reopenInput.getValue());
        assertEquals("当前未连接推理服务：跟随/停留等本地控制仍可正常使用。", state.getStatusNotice());

        findButtonByKey(reopened, "screen.aria.dialogue.follow_short").onPress();
        findButtonByKey(reopened, "screen.aria.dialogue.stay_short").onPress();
        findButtonByKey(reopened, "screen.aria.dialogue.mute_short").onPress();
        assertEquals(List.of(AllowedActionType.FOLLOW, AllowedActionType.STAY), port.localControls);
        assertTrue(port.silentMode);
        assertEquals("离线时想问的问题", reopenInput.getValue());

        reopenInput.setValue("跟我来");
        assertTrue(reopened.keyPressed(InputConstants.KEY_RETURN, 0, 0));
        assertEquals(List.of(AllowedActionType.FOLLOW, AllowedActionType.STAY, AllowedActionType.FOLLOW), port.localControls);
        assertEquals("", reopenInput.getValue());

        // Disabled controls when actionPort == null.
        DialogueViewState nullPortState = new DialogueViewState();
        nullPortState.setDraftInput("有草稿但无端口");
        AriaDialogueScreen nullPortScreen = new AriaDialogueScreen(
                nullPortState, null, DialogueOpenOrigin.KEYBOARD, () -> null, null, s -> {}, null);
        initScreen(nullPortScreen, font, 480, 270);
        assertFalse(findButtonByKey(nullPortScreen, "screen.aria.dialogue.send").active);
        assertFalse(findButtonByKey(nullPortScreen, "screen.aria.dialogue.cancel").active);
        assertTrue(findButtonByKey(nullPortScreen, "screen.aria.dialogue.detail_off").active);
        assertFalse(findButtonByKey(nullPortScreen, "screen.aria.dialogue.follow_short").active);
        assertFalse(findButtonByKey(nullPortScreen, "screen.aria.dialogue.stay_short").active);
        assertFalse(findButtonByKey(nullPortScreen, "screen.aria.dialogue.summon").active);
        assertFalse(findButtonByKey(nullPortScreen, "screen.aria.dialogue.mute_short").active);
        assertTrue(findButtonByKey(nullPortScreen, "screen.aria.dialogue.settings").active);
        assertTrue(findCloseButton(nullPortScreen).active);
        assertTrue(findButtonByKey(nullPortScreen, "screen.aria.dialogue.setup_api").active);
    }

    @Test
    void honestyInvariantsForOverheadBubbleSilentModeAndScopeStrings() throws Exception {
        AtomicLong clock = new AtomicLong(10_000L);
        OverheadBubbleState bubbles = new OverheadBubbleState(clock::get);
        DialogueViewState state = new DialogueViewState(bubbles, DialogueViewState.DEFAULT_MAX_HISTORY, clock::get);
        state.onSessionChanged(DEFAULT_SESSION);
        state.setActiveSpeakerName("Lyra");

        // null, "", "   " must NOT generate a fallback bubble from dialogue.
        state.onReplyReceived(makeReply(DEFAULT_SESSION, "b-1", "ok", "Lyra", "很长的正文一", null, "live"));
        assertTrue(bubbles.getActiveBubble().isEmpty());
        state.onReplyReceived(makeReply(DEFAULT_SESSION, "b-2", "ok", "Lyra", "很长的正文二", "", "live"));
        assertTrue(bubbles.getActiveBubble().isEmpty());
        state.onReplyReceived(makeReply(DEFAULT_SESSION, "b-3", "ok", "Lyra", "很长的正文三", "   ", "live"));
        assertTrue(bubbles.getActiveBubble().isEmpty());

        // Non-blank overheadBubble still shows, and uses resolved speaker.
        state.onReplyReceived(makeReply(DEFAULT_SESSION, "b-4", "ok", "", "正文四", "短气泡", "live"));
        assertEquals("短气泡", bubbles.getActiveText().orElse(null));
        assertEquals("Lyra", bubbles.getActiveBubble().orElseThrow().speaker());

        // Subsequent null/blank/formatting-only overheadBubble does NOT replace or clear existing active bubble.
        clock.addAndGet(500L);
        for (String[] pair : new String[][] {{"b-5", null}, {"b-6", ""}, {"b-7", "   "}, {"b-8", "§a"}}) {
            AriaProtocolModels.CompanionReplyResponse r =
                    makeReply(DEFAULT_SESSION, pair[0], "ok", "Lyra", "不应覆盖气泡的正文", pair[1], "live");
            state.onReplyReceived(r);
            assertEquals("短气泡", bubbles.getActiveText().orElse(null));
        }

        // toggleSilentMode does not claim ambient service is active.
        assertTrue(state.toggleSilentMode(null));
        assertEquals("已开启免打扰：Lyra 仅在你主动提问时回复。", state.getStatusNotice());
        assertFalse(state.toggleSilentMode(null));
        String unmuteNotice = state.getStatusNotice();
        assertEquals("已关闭免打扰（当前仅在你主动提问时回复，无自动环境对话）。", unmuteNotice);
        assertFalse(unmuteNotice.contains("恢复适度提醒"));
        assertFalse(unmuteNotice.contains("允许提醒"));

        // No out-of-scope UI strings in AriaDialogueScreen or new lang keys.
        List<String> forbiddenTerms = List.of(
                "pinned", "pin_chip", "frozen_subject", "frozen subject", "remote_chat", "remote chat",
                "relationship", "affinity", "equipment_page", "equipment page", "armor_slot",
                "置顶标签", "固定主题", "冻结主题", "远程聊天", "远程通话", "好感度", "关系值", "装备页", "装备栏");

        String screenCode = stripJavaComments(Files.readString(
                        resolveMainJavaRoot().resolve("client/dialogue/AriaDialogueScreen.java"),
                        StandardCharsets.UTF_8))
                .toLowerCase(Locale.ROOT);
        for (String term : forbiddenTerms) {
            assertFalse(screenCode.contains(term), "AriaDialogueScreen contains out-of-scope term: " + term);
        }

        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Map<String, String> en = loadLangFileStrict("en_us.json");
        for (String key : NEW_LANG_KEYS) {
            String combined = (key + " " + zh.get(key) + " " + en.get(key)).toLowerCase(Locale.ROOT);
            for (String term : forbiddenTerms) {
                assertFalse(combined.contains(term), "Lang key " + key + " contains out-of-scope term: " + term);
            }
        }
    }

    @Test
    void languageFilesMatchStrictlyAndCompanionBusyIsUnreferencedInJava() throws Exception {
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Map<String, String> en = loadLangFileStrict("en_us.json");

        assertTrue(zh.size() >= 89, "zh_cn.json must contain at least 89 keys, got " + zh.size());
        assertEquals(zh.keySet(), en.keySet(), "zh_cn.json and en_us.json key sets must be identical");
        assertTrue(zh.keySet().containsAll(NEW_LANG_KEYS), "Missing expected W3 lang keys");

        for (String key : zh.keySet()) {
            String zhVal = zh.get(key);
            String enVal = en.get(key);
            assertFalse(zhVal.isBlank(), "Blank zh_cn value for " + key);
            assertFalse(enVal.isBlank(), "Blank en_us value for " + key);
            assertEquals(
                    countOccurrences(zhVal, "%s"),
                    countOccurrences(enVal, "%s"),
                    "Mismatched %s placeholder count for key " + key);
        }

        assertEquals("%s 正在战斗，顾不上说话。", zh.get("message.aria.companion_busy"));
        assertEquals("%s is busy fighting.", en.get("message.aria.companion_busy"));
        assertEquals(1, countOccurrences(zh.get("message.aria.companion_busy"), "%s"));
        assertEquals(1, countOccurrences(en.get("message.aria.companion_busy"), "%s"));

        assertEquals("云端降级", zh.get("screen.aria.dialogue.mode_degraded"));
        assertEquals("Degraded", en.get("screen.aria.dialogue.mode_degraded"));
        assertEquals("开启后提问会请求更详细的步骤说明。", zh.get("screen.aria.dialogue.detail_tooltip"));
        assertEquals("取消免打扰", zh.get("screen.aria.dialogue.unmute"));
        assertEquals("Unmute", en.get("screen.aria.dialogue.unmute"));

        // Team E (UX) defines message.aria.companion_busy in lang files only; Team G owns emitting it in game/.
        Path mainRoot = resolveMainJavaRoot();
        List<Path> uxScopedFiles = new ArrayList<>();
        uxScopedFiles.add(mainRoot.resolve("AriaClientMod.java"));
        try (Stream<Path> walk = Files.walk(mainRoot.resolve("client/dialogue"))) {
            uxScopedFiles.addAll(walk.filter(Files::isRegularFile).sorted().toList());
        }
        List<String> hits = new ArrayList<>();
        for (Path file : uxScopedFiles) {
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            if (raw.contains("companion_busy")) {
                hits.add(mainRoot.relativize(file).toString());
            }
        }
        assertTrue(hits.isEmpty(), "companion_busy must not be emitted/referenced by UX client code: " + hits);
    }

    @Test
    void dedicatedServerAndDistClientIsolationHoldsForPureJavaClientAndCommonClasses() throws Exception {
        Path mainJavaRoot = resolveMainJavaRoot();
        Path classesRoot = resolveMainClassesRoot();
        Path dialogueSrcDir = mainJavaRoot.resolve("client/dialogue");
        Path dialogueClassDir = classesRoot.resolve("client/dialogue");

        // 1. Pure-Java classes: NO @OnlyIn and NO net.minecraft / net.neoforged / org.lwjgl / com.mojang refs.
        List<String> pureJavaNames = List.of(
                "DialogueViewState",
                "OverheadBubbleState",
                "SettingsViewState",
                "DialogueOpenOrigin",
                "CompanionHudSnapshot",
                "DialogueSplitLayout");
        List<String> forbiddenPurePrefixes = List.of(
                "net.minecraft.", "net/minecraft/",
                "net.neoforged.", "net/neoforged/",
                "org.lwjgl.", "org/lwjgl/",
                "com.mojang.", "com/mojang/");

        for (String name : pureJavaNames) {
            String src = stripJavaComments(
                    Files.readString(dialogueSrcDir.resolve(name + ".java"), StandardCharsets.UTF_8));
            assertFalse(src.contains("@OnlyIn"), name + ".java must not carry @OnlyIn");
            for (String prefix : forbiddenPurePrefixes) {
                assertFalse(src.contains(prefix), name + ".java must not reference " + prefix);
            }

            Class<?> cls = Class.forName("com.aria.companion.client.dialogue." + name);
            assertNull(cls.getAnnotation(OnlyIn.class), name + " must not carry runtime @OnlyIn");

            List<Path> compiled;
            try (Stream<Path> stream = Files.list(dialogueClassDir)) {
                compiled = stream.filter(p -> {
                            String fn = p.getFileName().toString();
                            return fn.equals(name + ".class") || (fn.startsWith(name + "$") && fn.endsWith(".class"));
                        })
                        .sorted()
                        .toList();
            }
            assertFalse(compiled.isEmpty(), "Missing compiled class for " + name);
            for (Path classFile : compiled) {
                for (String entry : extractConstantPoolUtf8(Files.readAllBytes(classFile))) {
                    assertFalse(entry.contains("OnlyIn"), classFile.getFileName() + " references OnlyIn: " + entry);
                    for (String prefix : forbiddenPurePrefixes) {
                        assertFalse(
                                entry.contains(prefix),
                                classFile.getFileName() + " bytecode references " + prefix + ": " + entry);
                    }
                }
            }
        }

        // 2. New/edited MC-client classes carry runtime-visible @OnlyIn(Dist.CLIENT).
        List<String> clientOnlyNames = List.of(
                "UxClientHooks",
                "AriaClientKeybinds",
                "AriaDialogueScreen",
                "DialogueCameraController",
                "CompanionClientSync");
        for (String name : clientOnlyNames) {
            String src = stripJavaComments(
                    Files.readString(dialogueSrcDir.resolve(name + ".java"), StandardCharsets.UTF_8));
            assertTrue(src.contains("@OnlyIn(Dist.CLIENT)"), name + ".java missing @OnlyIn(Dist.CLIENT)");
            Class<?> cls = Class.forName("com.aria.companion.client.dialogue." + name);
            OnlyIn onlyIn = cls.getAnnotation(OnlyIn.class);
            assertNotNull(onlyIn, name + " missing runtime-visible @OnlyIn");
            assertEquals(Dist.CLIENT, onlyIn.value(), name + " must specify Dist.CLIENT");
        }
        for (String nested : List.of(
                "UxClientHooks$ClientThreadUiCallback",
                "AriaDialogueScreen$RenderedLine",
                "DialogueCameraController$SessionAnchor",
                "DialogueCameraController$FramingAngles",
                "DialogueCameraController$FramingInput")) {
            Class<?> cls = Class.forName("com.aria.companion.client.dialogue." + nested);
            OnlyIn onlyIn = cls.getAnnotation(OnlyIn.class);
            assertNotNull(onlyIn, nested + " missing runtime-visible @OnlyIn");
            assertEquals(Dist.CLIENT, onlyIn.value(), nested + " must specify Dist.CLIENT");
        }

        // 3. Common/server sources: ZERO references to com.aria.companion.client.* or net.minecraft.client.*.
        List<String> srcViolations = new ArrayList<>();
        int auditedSources = 0;
        try (Stream<Path> walk = Files.walk(mainJavaRoot)) {
            for (Path file : walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".java"))
                    .sorted()
                    .toList()) {
                String rel = mainJavaRoot.relativize(file).toString().replace('\\', '/');
                if (rel.startsWith("client/") || ALLOWED_TOP_LEVEL_CLIENT_SOURCES.contains(rel)) {
                    continue;
                }
                auditedSources++;
                String code = stripJavaComments(Files.readString(file, StandardCharsets.UTF_8));
                for (String token : List.of(
                        "com.aria.companion.client.",
                        "com/aria/companion/client/",
                        "net.minecraft.client.",
                        "net/minecraft/client/")) {
                    if (code.contains(token)) {
                        srcViolations.add(rel + " references " + token);
                    }
                }
            }
        }
        assertTrue(auditedSources >= 50, "Expected >= 50 common/server sources, got " + auditedSources);
        assertTrue(srcViolations.isEmpty(), "Common/server source client leaks:\n" + String.join("\n", srcViolations));

        // 4. Common/server compiled .class constant pools: ZERO client references (slash and dot).
        List<String> classViolations = new ArrayList<>();
        int auditedClasses = 0;
        try (Stream<Path> walk = Files.walk(classesRoot)) {
            for (Path file : walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".class"))
                    .sorted()
                    .toList()) {
                String rel = classesRoot.relativize(file).toString().replace('\\', '/');
                if (rel.startsWith("client/") || isAllowedClientClass(rel)) {
                    continue;
                }
                auditedClasses++;
                for (String entry : extractConstantPoolUtf8(Files.readAllBytes(file))) {
                    if (entry.contains("com/aria/companion/client/")
                            || entry.contains("com.aria.companion.client.")
                            || entry.contains("net/minecraft/client/")
                            || entry.contains("net.minecraft.client.")) {
                        classViolations.add(rel + " references " + entry);
                        break;
                    }
                }
            }
        }
        assertTrue(auditedClasses >= 50, "Expected >= 50 common/server classes, got " + auditedClasses);
        assertTrue(
                classViolations.isEmpty(),
                "Common/server bytecode client leaks:\n" + String.join("\n", classViolations));
    }

    // --- Helpers ---

    private static boolean isAllowedClientClass(String rel) {
        for (String prefix : ALLOWED_TOP_LEVEL_CLIENT_CLASS_PREFIXES) {
            if (rel.equals(prefix + ".class") || rel.startsWith(prefix + "$")) {
                return true;
            }
        }
        return false;
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = text.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }

    private static String extractTooltipText(Tooltip tooltip) {
        if (tooltip == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        tooltip.updateNarration(new NarrationElementOutput() {
            @Override
            public void add(NarratedElementType type, Component contents) {
                sb.append(contents.getString());
            }

            @Override
            public void add(NarratedElementType type, String contents) {
                sb.append(contents);
            }

            @Override
            public void add(NarratedElementType type, NarrationThunk<?> contents) {
                contents.getText(sb::append);
            }

            @Override
            public NarrationElementOutput nest() {
                return this;
            }
        });
        return sb.toString();
    }

    private static final class MutableCloudConfigPort implements CloudConfigPort {
        private CloudProviderConfig config = CloudProviderConfig.defaults();
        private String boundEndpointKey = "";
        private boolean hasKey = false;

        @Override
        public NativeRuntimeMode runtimeMode() {
            return NativeRuntimeMode.JAVA_LIVE;
        }

        @Override
        public CloudProviderConfig currentConfig() {
            return config;
        }

        @Override
        public CredentialStorageMode credentialStorageMode() {
            return CredentialStorageMode.SESSION_ONLY;
        }

        @Override
        public boolean hasCredentialForCurrentEndpoint() {
            return hasCredentialFor(config.baseUrl());
        }

        @Override
        public boolean hasCredentialFor(String baseUrl) {
            return hasKey
                    && !boundEndpointKey.isEmpty()
                    && Objects.equals(boundEndpointKey, CloudProviderConfig.normalizeEndpointBindingKey(baseUrl));
        }

        @Override
        public String maskedCredentialPreview(String baseUrl) {
            return hasCredentialFor(baseUrl) ? "sk-••••3210" : "";
        }

        @Override
        public String credentialBoundEndpointKey() {
            return boundEndpointKey;
        }

        @Override
        public ConnectionState currentConnectionState() {
            return hasCredentialForCurrentEndpoint() ? ConnectionState.CONNECTED_LIVE : ConnectionState.DEGRADED;
        }

        @Override
        public String currentStatusDetail() {
            return hasCredentialForCurrentEndpoint() ? "已配置会话密钥" : "未配置密钥";
        }

        @Override
        public void saveConfiguration(CloudProviderConfig config, String newApiKeyOrNull, boolean clearApiKey) {
            this.config = config;
            if (clearApiKey) {
                this.hasKey = false;
                this.boundEndpointKey = "";
            } else if (newApiKeyOrNull != null && !newApiKeyOrNull.isBlank()) {
                this.hasKey = true;
                this.boundEndpointKey = config.endpointBindingKey();
            }
        }

        @Override
        public void clearConfiguration() {
            this.config = CloudProviderConfig.defaults();
            this.hasKey = false;
            this.boundEndpointKey = "";
        }

        @Override
        public CompletableFuture<CloudConnectionTestResult> testConnectionAsync(
                CloudProviderConfig candidateConfig, String candidateApiKeyOrNull) {
            throw new AssertionError("testConnectionAsync must never be called automatically");
        }
    }
}
