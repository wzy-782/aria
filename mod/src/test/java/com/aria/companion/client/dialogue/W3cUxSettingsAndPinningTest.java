package com.aria.companion.client.dialogue;

import static com.aria.companion.client.dialogue.W3UxCameraAndLifecycleTest.*;
import static com.aria.companion.client.dialogue.W3UxDialogueBehaviorAndIsolationTest.MutableCloudConfigPort;
import static com.aria.companion.client.dialogue.W3UxDialogueBehaviorAndIsolationTest.countOccurrences;
import static com.aria.companion.client.dialogue.W3UxDialogueBehaviorAndIsolationTest.extractTooltipText;
import static com.aria.companion.client.dialogue.W3UxDialogueLayoutTest.*;
import static com.aria.companion.client.dialogue.W3bUxPinningAndHudTest.PinStubLevel;
import static com.aria.companion.client.dialogue.W3bUxPinningAndHudTest.StubEntity;
import static com.aria.companion.client.dialogue.W3bUxPinningAndHudTest.actionReply;
import static com.aria.companion.client.dialogue.W3bUxPinningAndHudTest.createPositionedPlayer;
import static com.aria.companion.client.dialogue.W3bUxPinningAndHudTest.renderWithoutWidgets;
import static com.aria.companion.client.dialogue.W3bUxPinningAndHudTest.setEntityField;
import static com.aria.companion.client.dialogue.W3bUxPinningAndHudTest.setEntityRemoved;
import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.client.dialogue.DialogueSplitLayout.Rect;
import com.aria.companion.client.dialogue.DialogueViewState.EntryRole;
import com.aria.companion.client.dialogue.DialogueViewState.SubmitOutcome;
import com.aria.companion.external.ExternalKnowledgeSettings;
import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.CloudConnectionTestResult.CloudConfigPort;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.aria.companion.protocol.SessionContext;
import com.mojang.blaze3d.platform.InputConstants;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.locale.Language;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SyncedDataHolder;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.entity.PartEntity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

/**
 * Wave 3C (Team E) headless regression tests covering dialogue button removal, settings mute /
 * dynamic model hint / token &amp; timeout cycling, multi-resolution layout &amp; label fit,
 * localization parity &amp; ambient disclosure copy, 20-block loaded-chunk crosshair pin raycast,
 * and {@code java_live} verified action receipts (zero OpenGL, zero real keys, zero network).
 */
class W3cUxSettingsAndPinningTest {

    private static final String STORED_SECRET = "sk-test-w3c-stored-1234567890";
    private static final String UNSAVED_SECRET = "sk-test-w3c-unsaved-0987654321";
    private static final UUID OTHER_PLAYER_UUID = UUID.fromString("44444444-5555-6666-7777-888888888888");
    private static final int[] RAW_TOKEN_STEPS = {512, 1024, 2048, 4096, 8192, 16384};
    private static final int[] RAW_TIMEOUT_STEPS = {15_000, 30_000, 45_000, 60_000, 90_000, 120_000};

    private static final Map<String, Integer> W3C_NEW_LANG_KEYS = Map.ofEntries(
            Map.entry("screen.aria.settings.silent_mode_on", 0),
            Map.entry("screen.aria.settings.silent_mode_off", 0),
            Map.entry("screen.aria.settings.silent_mode_unavailable", 0),
            Map.entry("screen.aria.settings.silent_mode_tooltip", 0),
            Map.entry("screen.aria.settings.max_output_tokens", 1),
            Map.entry("screen.aria.settings.max_output_tokens_tooltip", 0),
            Map.entry("screen.aria.settings.timeout", 1),
            Map.entry("screen.aria.settings.timeout_tooltip", 0),
            Map.entry("screen.aria.dialogue.mode_toggle_following", 0),
            Map.entry("screen.aria.dialogue.mode_toggle_staying", 0),
            Map.entry("screen.aria.dialogue.mode_toggle_idle", 0),
            Map.entry("screen.aria.dialogue.mode_toggle_to_stay_tooltip", 0),
            Map.entry("screen.aria.dialogue.mode_toggle_to_follow_tooltip", 0));

    private static final int[][] SETTINGS_SIZES = {
        {320, 240}, {427, 240}, {480, 270}, {640, 240}, {640, 360},
        {854, 480}, {960, 540}, {1280, 720}, {320, 272}, {320, 220}
    };

    private static final int[][] DIALOGUE_SIZES = {
        {320, 240}, {427, 240}, {480, 270}, {640, 360}, {960, 540}
    };

    private Language originalLanguage;
    private Minecraft originalMinecraft;

    @BeforeAll
    static void bootstrapRegistries() {
        W3bUxPinningAndHudTest.bootstrapRegistries();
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

    // --- 1. Dialogue button removal & submit ---

    @Test
    void dialogueRemovesMuteAndDetailButtonsAndAlwaysSubmitsDetailFalse() throws Exception {
        Set<String> fieldNames = Arrays.stream(AriaDialogueScreen.class.getDeclaredFields())
                .map(Field::getName)
                .collect(java.util.stream.Collectors.toSet());
        assertFalse(fieldNames.contains("muteButton"), "AriaDialogueScreen must not declare muteButton");
        assertFalse(fieldNames.contains("detailButton"), "AriaDialogueScreen must not declare detailButton");
        assertFalse(fieldNames.contains("followButton"), "AriaDialogueScreen must not declare followButton");
        assertFalse(fieldNames.contains("stayButton"), "AriaDialogueScreen must not declare stayButton");
        assertTrue(fieldNames.contains("modeToggleButton"), "AriaDialogueScreen must declare modeToggleButton");

        Set<String> recordComponents = Arrays.stream(DialogueSplitLayout.class.getRecordComponents())
                .map(RecordComponent::getName)
                .collect(java.util.stream.Collectors.toSet());
        assertFalse(recordComponents.contains("muteButton"), "DialogueSplitLayout must not have muteButton");
        assertFalse(recordComponents.contains("detailButton"), "DialogueSplitLayout must not have detailButton");
        assertFalse(recordComponents.contains("followButton"), "DialogueSplitLayout must not have followButton");
        assertFalse(recordComponents.contains("stayButton"), "DialogueSplitLayout must not have stayButton");
        assertTrue(recordComponents.contains("modeToggleButton"), "DialogueSplitLayout must have modeToggleButton");
        assertTrue(recordComponents.contains("equipmentButton"), "DialogueSplitLayout must have equipmentButton");
        assertEquals(26, recordComponents.size());

        Font font = createHeadlessFont();
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Map<String, String> en = loadLangFileStrict("en_us.json");
        Set<String> forbiddenLabels = Set.of(
                "免打扰", "取消静音", "取消免打扰", "先别主动说话", "详答:关", "详答:开",
                "Mute", "Unmute", "Stay Quiet", "Detail: Off", "Detail: On");

        for (var locale : List.of(
                Map.entry("fallback", emptyFallbackLanguage()),
                Map.entry("zh_cn", mapLanguage(zh)),
                Map.entry("en_us", mapLanguage(en)))) {
            Language.inject(locale.getValue());
            DialogueViewState state = new DialogueViewState();
            state.onSessionChanged(DEFAULT_SESSION);
            FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
            AriaDialogueScreen screen = new AriaDialogueScreen(
                    state, port, DialogueOpenOrigin.KEYBOARD, () -> null,
                    () -> presentSnapshot("aria", "Aria"), s -> {}, null);
            initScreen(screen, font, 640, 360);
            for (GuiEventListener child : screen.children()) {
                if (child instanceof AbstractWidget widget) {
                    if (widget.getMessage().getContents() instanceof TranslatableContents tc) {
                        String key = tc.getKey().toLowerCase(Locale.ROOT);
                        assertFalse(key.contains("mute") || key.contains("detail") || key.contains("silent_mode"),
                                locale.getKey() + " unexpected widget key: " + tc.getKey());
                    }
                    String text = widget.getMessage().getString();
                    assertFalse(forbiddenLabels.contains(text),
                            locale.getKey() + " unexpected widget label: " + text);
                }
            }
        }

        // Submitting from AriaDialogueScreen forces detailRequested = false (unpinned 2-arg and pinned 3-arg).
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(DEFAULT_SESSION);
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
        AriaDialogueScreen screen = new AriaDialogueScreen(
                state, port, DialogueOpenOrigin.KEYBOARD, () -> null,
                () -> presentSnapshot("aria", "Aria"), s -> {}, null);
        initScreen(screen, font, 640, 360);

        state.setDetailRequested(true);
        findSingleEditBox(screen).setValue("未置顶提问");
        findButtonByKey(screen, "screen.aria.dialogue.send").onPress();
        assertEquals(1, port.twoArgSendCalls);
        assertEquals(0, port.threeArgSendCalls);
        assertFalse(port.sentMessages.get(0).detailRequested());
        state.onReplyReceived(makeReply(
                DEFAULT_SESSION, port.sentMessages.get(0).requestId(), "ok", "Aria", "收到。", null, "java_live"));

        PinnedCrosshairTarget pin = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK, "minecraft:stone", "石头", "minecraft",
                0.5, 65.5, 10.5, true, 10.0, 1L, "");
        state.setPinnedTarget(pin, "minecraft:overworld");
        state.setDetailRequested(true);
        findSingleEditBox(screen).setValue("置顶提问");
        findButtonByKey(screen, "screen.aria.dialogue.send").onPress();
        assertEquals(1, port.twoArgSendCalls);
        assertEquals(1, port.threeArgSendCalls);
        assertFalse(port.sentMessages.get(1).detailRequested());
        assertEquals(pin, port.sentMessages.get(1).pinnedTarget());
        state.onReplyReceived(makeReply(
                DEFAULT_SESSION, port.sentMessages.get(1).requestId(), "ok", "Aria", "是石头。", null, "java_live"));

        // Direct DialogueViewState.submitDraft(port, true) still preserves detailRequested = true.
        state.clearPinnedTarget();
        state.setDraftInput("直接详答");
        assertEquals(SubmitOutcome.SENT, state.submitDraft(port, true));
        assertTrue(port.sentMessages.get(2).detailRequested());
    }

    @Test
    void dialogueModeToggleFollowsSnapshotOrVerifiedFallbackWithoutOptimisticFlip() throws Exception {
        Font font = createHeadlessFont();
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Map<String, String> en = loadLangFileStrict("en_us.json");

        // Primary source: synced present companionSnapshot.modeId() in ZH and EN, never flipping optimistically.
        for (var spec : List.of(
                Map.entry(zh, new String[] {
                    "跟随中", "停留中", "待命中", "跟随", "点击切换为原地停留", "点击切换为跟随"}),
                Map.entry(en, new String[] {
                    "Following", "Staying", "Idle", "Follow", "Click to stay here", "Click to follow"}))) {
            Language.inject(mapLanguage(spec.getKey()));
            String[] labels = spec.getValue();
            DialogueViewState state = new DialogueViewState();
            state.onSessionChanged(DEFAULT_SESSION);
            FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
            AtomicReference<CompanionHudSnapshot> snap = new AtomicReference<>(modeSnapshot("aria", "Aria", "follow"));

            AriaDialogueScreen screen = new AriaDialogueScreen(
                    state, port, DialogueOpenOrigin.KEYBOARD, () -> null, snap::get, s -> {}, null);
            initScreen(screen, font, 640, 360);
            Button toggle = findModeToggleButton(screen);
            assertTrue(toggle.active);

            // "follow" -> STAY, no optimistic flip on success, return-false, or companion_absent error.
            assertEquals(labels[0], toggle.getMessage().getString());
            assertEquals(labels[4], extractTooltipText(toggle.getTooltip()));
            toggle.onPress();
            assertEquals(List.of(AllowedActionType.STAY), port.localControls);
            assertEquals(labels[0], toggle.getMessage().getString());
            assertEquals(labels[4], extractTooltipText(toggle.getTooltip()));

            port.localControlResult = false;
            toggle.onPress();
            state.onError("local-err", "companion_absent", "同伴不在附近");
            assertEquals(List.of(AllowedActionType.STAY, AllowedActionType.STAY), port.localControls);
            assertEquals(labels[0], toggle.getMessage().getString());
            port.localControlResult = true;

            // Present snapshot with non-blank modeId overrides verified fallback.
            state.onReplyReceived(actionReply("r-override", "ok", "Aria", "好，我等着。", "java_live", true, "STAY"));
            assertEquals(labels[0], toggle.getMessage().getString());

            // "stay" -> FOLLOW (e.g. synced after /aria stay).
            snap.set(modeSnapshot("aria", "Aria", "stay"));
            screen.tick();
            assertEquals(labels[1], toggle.getMessage().getString());
            assertEquals(labels[5], extractTooltipText(toggle.getTooltip()));
            toggle.onPress();
            assertEquals(AllowedActionType.FOLLOW, port.localControls.get(port.localControls.size() - 1));
            assertEquals(labels[1], toggle.getMessage().getString());

            // "idle" -> FOLLOW.
            snap.set(modeSnapshot("aria", "Aria", "idle"));
            screen.tick();
            assertEquals(labels[2], toggle.getMessage().getString());
            assertEquals(labels[5], extractTooltipText(toggle.getTooltip()));
            toggle.onPress();
            assertEquals(AllowedActionType.FOLLOW, port.localControls.get(port.localControls.size() - 1));
            assertEquals(labels[2], toggle.getMessage().getString());

            // Present snapshot with blank modeId falls back to last verified action (STAY);
            // unknown non-blank modeId renders unknown without leaking stale fallback.
            snap.set(modeSnapshot("aria", "Aria", "   "));
            screen.tick();
            assertEquals(labels[1], toggle.getMessage().getString());
            snap.set(modeSnapshot("aria", "Aria", "patrol"));
            screen.tick();
            assertEquals(labels[3], toggle.getMessage().getString());
            assertEquals(labels[5], extractTooltipText(toggle.getTooltip()));
            toggle.onPress();
            assertEquals(AllowedActionType.FOLLOW, port.localControls.get(port.localControls.size() - 1));
        }

        // Fallback (no snapshot supplier): only verified FOLLOW/STAY flips; resets on companion/session switch.
        Language.inject(mapLanguage(zh));
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(DEFAULT_SESSION);
        state.setActiveCompanionId("aria");
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
        AriaDialogueScreen screen = new AriaDialogueScreen(
                state, port, DialogueOpenOrigin.KEYBOARD, () -> null, null, s -> {}, null);
        initScreen(screen, font, 640, 360);
        Button toggle = findModeToggleButton(screen);

        assertEquals("跟随", toggle.getMessage().getString());
        assertEquals("点击切换为跟随", extractTooltipText(toggle.getTooltip()));
        toggle.onPress();
        assertEquals(List.of(AllowedActionType.FOLLOW), port.localControls);
        assertEquals("跟随", toggle.getMessage().getString(), "Click alone must not flip fallback label");

        // Unverified and non-ok replies must not update fallback.
        state.onReplyReceived(actionReply("f-unver", "ok", "Aria", "好的", "java_live", false, "FOLLOW"));
        state.onReplyReceived(actionReply("f-err", "error", "Aria", "失败", "java_live", true, "FOLLOW"));
        state.onReplyReceived(actionReply("f-can", "cancelled", "Aria", "", "java_live", true, "FOLLOW"));
        state.onReplyReceived(actionReply("f-sil", "silent", "Aria", "", "java_live", true, "FOLLOW"));
        assertTrue(state.getLastVerifiedModeAction().isEmpty());
        assertEquals("跟随", toggle.getMessage().getString());

        // Verified FOLLOW flips immediately; LOOK_AT_PLAYER preserves it; verified STAY flips to 停留中.
        state.onReplyReceived(actionReply("f-ok-1", "ok", "Aria", "我跟着你。", "local_command", true, "FOLLOW"));
        assertEquals("跟随中", toggle.getMessage().getString());
        assertEquals("点击切换为原地停留", extractTooltipText(toggle.getTooltip()));
        state.onReplyReceived(actionReply("f-look", "ok", "Aria", "嗯？", "java_live", true, "LOOK_AT_PLAYER"));
        assertEquals("跟随中", toggle.getMessage().getString());
        toggle.onPress();
        assertEquals(List.of(AllowedActionType.FOLLOW, AllowedActionType.STAY), port.localControls);
        assertEquals("跟随中", toggle.getMessage().getString());

        state.onReplyReceived(actionReply("f-ok-2", "ok", "Aria", "我先在这等。", "java_live", true, "STAY"));
        assertEquals("停留中", toggle.getMessage().getString());
        assertEquals("点击切换为跟随", extractTooltipText(toggle.getTooltip()));
        toggle.onPress();
        assertEquals(List.of(AllowedActionType.FOLLOW, AllowedActionType.STAY, AllowedActionType.FOLLOW),
                port.localControls);

        // Companion switch clears fallback and switching back does not restore a stale mode.
        assertTrue(state.setActiveCompanionId("ember"));
        assertTrue(state.getLastVerifiedModeAction().isEmpty());
        assertEquals("跟随", toggle.getMessage().getString());
        assertTrue(state.setActiveCompanionId("aria"));
        assertTrue(state.getLastVerifiedModeAction().isEmpty());
        assertEquals("跟随", toggle.getMessage().getString());

        // Session change (new session and null/logout) clears fallback.
        state.onReplyReceived(actionReply("f-ok-3", "ok", "Aria", "跟上。", "local_command", true, "FOLLOW"));
        assertEquals("跟随中", toggle.getMessage().getString());
        SessionContext nextSession = new SessionContext("sess-w3c-2", "save-w3-1", OWNER_UUID.toString());
        state.onSessionChanged(nextSession);
        assertTrue(state.getLastVerifiedModeAction().isEmpty());
        assertEquals("跟随", toggle.getMessage().getString());

        var nextReply = actionReply("f-ok-4", "ok", "Aria", "留守。", "local_command", true, "STAY");
        nextReply.sessionId = nextSession.sessionId();
        state.onReplyReceived(nextReply);
        assertEquals("停留中", toggle.getMessage().getString());
        state.onSessionChanged(null);
        assertTrue(state.getLastVerifiedModeAction().isEmpty());
        assertEquals("跟随", toggle.getMessage().getString());

        // actionPort == null disables modeToggleButton while keeping the synced label.
        AriaDialogueScreen nullPortScreen = new AriaDialogueScreen(
                new DialogueViewState(), null, DialogueOpenOrigin.KEYBOARD, () -> null,
                () -> modeSnapshot("aria", "Aria", "follow"), s -> {}, null);
        initScreen(nullPortScreen, font, 640, 360);
        Button disabledToggle = findModeToggleButton(nullPortScreen);
        assertFalse(disabledToggle.active);
        assertEquals("跟随中", disabledToggle.getMessage().getString());
    }

    private static CompanionHudSnapshot modeSnapshot(String characterId, String displayName, String modeId) {
        return new CompanionHudSnapshot(
                true, COMPANION_UUID, characterId, displayName, 32.0F, 40.0F, modeId, "calm", false);
    }

    // --- 2. AriaSettingsScreen silentModeButton ---

    @Test
    void settingsSilentModeButtonTogglesImmediatelyMirrorsOnlyWhenBoundAndIsWired(@TempDir Path tempDir)
            throws Exception {
        ExternalKnowledgeSettings.setSharedOverrideForTesting(new ExternalKnowledgeSettings(
                () -> tempDir.resolve("ext.json"), k -> null, k -> null));
        Font font = createHeadlessFont();
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Map<String, String> en = loadLangFileStrict("en_us.json");

        // Initial false/true, immediate toggle without Save or API key, ZH & EN labels, tick() sync.
        for (var spec : List.of(
                new String[] {"zh_cn", "免打扰：已关闭", "免打扰：已开启", "免打扰：不可用"},
                new String[] {"en_us", "Mute: Off", "Mute: On", "Mute: Unavailable"})) {
            Map<String, String> lang = "zh_cn".equals(spec[0]) ? zh : en;
            Language.inject(mapLanguage(lang));

            for (boolean initialSilent : new boolean[] {false, true}) {
                MutableCloudConfigPort cloud = new MutableCloudConfigPort();
                FakeActionPort port = new FakeActionPort(ConnectionState.DEGRADED, DEFAULT_SESSION);
                port.silentMode = initialSilent;
                assertFalse(cloud.hasCredentialForCurrentEndpoint());

                AriaSettingsScreen settings = new AriaSettingsScreen(null, cloud, port);
                initScreen(settings, font, 640, 360);
                Button mute = (Button) readField(settings, "silentModeButton");
                assertTrue(mute.active);
                assertEquals(initialSilent ? spec[2] : spec[1], mute.getMessage().getString());
                assertEquals(lang.get("screen.aria.settings.silent_mode_tooltip"), extractTooltipText(mute.getTooltip()));

                mute.onPress();
                assertEquals(!initialSilent, port.silentMode);
                assertEquals(!initialSilent ? spec[2] : spec[1], mute.getMessage().getString());
                assertEquals(0, cloud.saveCalls, "Toggling mute must not call saveConfiguration");
                assertEquals(0, cloud.testCalls, "Toggling mute must not call testConnectionAsync");
                assertFalse(UxClientHooks.getViewState().isSilentMode(),
                        "Unbound 3-arg ctor must not mutate global UxClientHooks VIEW_STATE");

                // External flip refreshes label on tick().
                port.silentMode = initialSilent;
                settings.tick();
                assertEquals(initialSilent ? spec[2] : spec[1], mute.getMessage().getString());
                settings.onClose();
                settings.removed();
            }

            // Null actionPort via 2-arg and 3-arg constructors stays disabled and never mutates global state.
            for (AriaSettingsScreen nullSettings : List.of(
                    new AriaSettingsScreen(null, new MutableCloudConfigPort()),
                    new AriaSettingsScreen(null, new MutableCloudConfigPort(), null))) {
                initScreen(nullSettings, font, 640, 360);
                Button unavailable = findButtonByKey(nullSettings, "screen.aria.settings.silent_mode_unavailable");
                assertFalse(unavailable.active);
                assertEquals(spec[3], unavailable.getMessage().getString());
                unavailable.onPress();
                assertFalse(UxClientHooks.getViewState().isSilentMode());
                nullSettings.onClose();
                nullSettings.removed();
            }
        }

        // Independent of externalKnowledgeButton (both directions, plus forced-off override).
        Language.inject(mapLanguage(zh));
        MutableCloudConfigPort cloud = new MutableCloudConfigPort();
        cloud.saveConfiguration(CloudProviderConfig.defaults(), STORED_SECRET, false);
        int savesBefore = cloud.saveCalls;
        FakeActionPort unboundPort = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
        AriaSettingsScreen screen = new AriaSettingsScreen(null, cloud, unboundPort);
        initScreen(screen, font, 640, 360);
        Button mute = (Button) readField(screen, "silentModeButton");
        Button ext = (Button) readField(screen, "externalKnowledgeButton");
        boolean extBefore = ExternalKnowledgeSettings.isPlayerPreferenceEnabledShared();
        String extLabelBefore = ext.getMessage().getString();
        mute.onPress();
        assertTrue(unboundPort.silentMode);
        assertEquals(extBefore, ExternalKnowledgeSettings.isPlayerPreferenceEnabledShared());
        assertEquals(extLabelBefore, ext.getMessage().getString());
        ext.onPress();
        assertEquals(!extBefore, ExternalKnowledgeSettings.isPlayerPreferenceEnabledShared());
        assertTrue(unboundPort.silentMode);
        assertEquals("免打扰：已开启", mute.getMessage().getString());

        // Stays active and toggles while testing == true.
        CompletableFuture<CloudConnectionTestResult> pendingTest = new CompletableFuture<>();
        cloud.nextTestFuture = pendingTest;
        findButtonByKey(screen, "screen.aria.settings.test").onPress();
        SettingsViewState vs = (SettingsViewState) readField(screen, "viewState");
        assertTrue(vs.isTesting());
        assertEquals(1, cloud.testCalls);
        assertFalse(ext.active);
        assertTrue(mute.active, "silentModeButton must stay active while testing");
        mute.onPress();
        assertFalse(unboundPort.silentMode);
        assertEquals("免打扰：已关闭", mute.getMessage().getString());
        assertEquals(savesBefore, cloud.saveCalls);
        assertEquals(1, cloud.testCalls);
        pendingTest.complete(CloudConnectionTestResult.ok("OK", 10L, CloudProviderPreset.OPENAI.defaultModelId(), null));
        assertFalse(vs.isTesting());
        screen.onClose();
        screen.removed();

        // Forced-off external knowledge does not disable silentModeButton.
        ExternalKnowledgeSettings.setSharedOverrideForTesting(new ExternalKnowledgeSettings(
                () -> tempDir.resolve("ext-forced.json"),
                k -> ExternalKnowledgeSettings.SYS_PROP_ENABLED.equals(k) ? "false" : null,
                k -> null));
        AriaSettingsScreen forcedScreen = new AriaSettingsScreen(null, cloud, unboundPort);
        initScreen(forcedScreen, font, 640, 360);
        assertFalse(findButtonByKey(forcedScreen, "screen.aria.settings.external_knowledge_forced_off").active);
        assertTrue(findButtonByKey(forcedScreen, "screen.aria.settings.silent_mode_off").active);
        forcedScreen.onClose();
        forcedScreen.removed();

        // Bound 3-arg ctor mirrors immediately into UxClientHooks.getViewState(); unbound does not.
        FakeActionPort boundPort = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
        FakeActionPort otherPort = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
        StubMinecraft mc = StubMinecraft.create(null, null);
        try {
            setMinecraftInstance(mc);
            UxClientHooks.bindActionPort(boundPort);
            UxClientHooks.bindCloudConfigPort(cloud);
            assertFalse(UxClientHooks.getViewState().isSilentMode());

            AriaSettingsScreen otherScreen = new AriaSettingsScreen(null, cloud, otherPort);
            initScreen(otherScreen, font, 640, 360);
            findButtonByKey(otherScreen, "screen.aria.settings.silent_mode_off").onPress();
            assertTrue(otherPort.silentMode);
            assertFalse(UxClientHooks.getViewState().isSilentMode());
            otherScreen.onClose();
            otherScreen.removed();

            AriaSettingsScreen twoArg = new AriaSettingsScreen(null, cloud);
            initScreen(twoArg, font, 640, 360);
            findButtonByKey(twoArg, "screen.aria.settings.silent_mode_unavailable").onPress();
            assertFalse(UxClientHooks.getViewState().isSilentMode());
            twoArg.onClose();
            twoArg.removed();

            // UxClientHooks.openSettingsScreen(parent) wires UxClientHooks.getActionPort().
            AriaDialogueScreen parent = new AriaDialogueScreen(UxClientHooks.getViewState(), boundPort);
            UxClientHooks.openSettingsScreen(parent);
            AriaSettingsScreen opened = assertInstanceOf(AriaSettingsScreen.class, mc.screen);
            assertSame(boundPort, readField(opened, "actionPort"));
            initScreen(opened, font, 640, 360);
            Button boundMute = findButtonByKey(opened, "screen.aria.settings.silent_mode_off");
            boundMute.onPress();
            assertTrue(boundPort.silentMode);
            assertTrue(UxClientHooks.getViewState().isSilentMode());
            boundMute.onPress();
            assertFalse(boundPort.silentMode);
            assertFalse(UxClientHooks.getViewState().isSilentMode());
            opened.onClose();
            opened.removed();
        } finally {
            setMinecraftInstance(this.originalMinecraft);
            resetGlobalClientState();
        }

        // AriaClientMod invokes 3-arg AriaSettingsScreen ctor with UxClientHooks.getActionPort().
        List<String> clientModRefs = extractMemberRefs(Files.readAllBytes(
                resolveMainClassesRoot().resolve("AriaClientMod.class")));
        String threeArgDesc = "com/aria/companion/client/dialogue/AriaSettingsScreen.<init>:"
                + "(Lnet/minecraft/client/gui/screens/Screen;"
                + "Lcom/aria/companion/protocol/CloudConnectionTestResult$CloudConfigPort;"
                + "Lcom/aria/companion/protocol/DialogueActionPort;)V";
        String twoArgDesc = "com/aria/companion/client/dialogue/AriaSettingsScreen.<init>:"
                + "(Lnet/minecraft/client/gui/screens/Screen;"
                + "Lcom/aria/companion/protocol/CloudConnectionTestResult$CloudConfigPort;)V";
        assertTrue(clientModRefs.contains(threeArgDesc), "AriaClientMod must call 3-arg AriaSettingsScreen ctor");
        assertFalse(clientModRefs.contains(twoArgDesc), "AriaClientMod must not call 2-arg AriaSettingsScreen ctor");
        assertTrue(clientModRefs.contains(
                "com/aria/companion/client/dialogue/UxClientHooks.getActionPort:"
                        + "()Lcom/aria/companion/protocol/DialogueActionPort;"));

        // AriaSettingsScreen bytecode never sends public chat or commands.
        for (Path classFile : listCompiledClassFamily("AriaSettingsScreen")) {
            byte[] bytes = Files.readAllBytes(classFile);
            for (String ref : extractMemberRefs(bytes)) {
                for (String forbidden : List.of("sendChat", "sendCommand", "sendUnsignedCommand")) {
                    assertFalse(ref.contains(forbidden),
                            classFile.getFileName() + " references forbidden member: " + ref);
                }
            }
        }
    }

    // --- 3. modelIdBox hint ---

    @Test
    void modelIdHintFollowsPresetAndContainsNoHardcodedLegacyLiteral(@TempDir Path tempDir) throws Exception {
        ExternalKnowledgeSettings.setSharedOverrideForTesting(new ExternalKnowledgeSettings(
                () -> tempDir.resolve("ext.json"), k -> null, k -> null));
        Font font = createHeadlessFont();
        MutableCloudConfigPort cloud = new MutableCloudConfigPort();
        AriaSettingsScreen settings = new AriaSettingsScreen(null, cloud, null);
        initScreen(settings, font, 640, 360);

        EditBox modelIdBox = findEditBoxByKey(settings, "screen.aria.settings.model_id");
        Button providerBtn = (Button) readField(settings, "providerButton");
        SettingsViewState vs = (SettingsViewState) readField(settings, "viewState");

        String openaiDefault = CloudProviderPreset.OPENAI.defaultModelId();
        String deepseekDefault = CloudProviderPreset.DEEPSEEK.defaultModelId();
        assertEquals(CloudProviderPreset.OPENAI, vs.getProviderPreset());
        assertEquals(openaiDefault, readHintText(modelIdBox));

        providerBtn.onPress();
        assertEquals(CloudProviderPreset.DEEPSEEK, vs.getProviderPreset());
        assertEquals(deepseekDefault, readHintText(modelIdBox));

        providerBtn.onPress();
        assertEquals(CloudProviderPreset.OPENAI_COMPATIBLE, vs.getProviderPreset());
        assertEquals(openaiDefault, readHintText(modelIdBox));

        // Cycle to DEEPSEEK again, then verify clear() resets preset and refreshes hint back to OPENAI default.
        providerBtn.onPress();
        providerBtn.onPress();
        assertEquals(CloudProviderPreset.DEEPSEEK, vs.getProviderPreset());
        assertEquals(deepseekDefault, readHintText(modelIdBox));
        findButtonByKey(settings, "screen.aria.settings.clear").onPress();
        assertEquals(CloudProviderPreset.OPENAI, vs.getProviderPreset());
        assertEquals(openaiDefault, readHintText(modelIdBox));
        assertEquals(CloudProviderConfig.DEFAULT_MAX_OUTPUT_TOKENS, vs.getMaxOutputTokens());
        assertEquals(CloudProviderConfig.DEFAULT_TIMEOUT_MS, vs.getTimeoutMs());
        assertEquals(0, cloud.testCalls);
        settings.onClose();
        settings.removed();

        // Neither source nor bytecode of AriaSettingsScreen / SettingsViewState may hardcode the legacy literal.
        String legacyLiteral = "gpt-4.1-mini";
        for (String name : List.of("AriaSettingsScreen", "SettingsViewState")) {
            String src = Files.readString(
                    resolveMainJavaRoot().resolve("client/dialogue/" + name + ".java"), StandardCharsets.UTF_8);
            assertFalse(src.contains(legacyLiteral), name + ".java contains hardcoded " + legacyLiteral);
            for (Path classFile : listCompiledClassFamily(name)) {
                for (String utf8 : extractConstantPoolUtf8(Files.readAllBytes(classFile))) {
                    assertFalse(utf8.contains(legacyLiteral),
                            classFile.getFileName() + " bytecode contains hardcoded " + legacyLiteral);
                }
            }
        }
    }

    // --- 4. maxOutputTokens & timeoutMs cycling ---

    @Test
    void maxOutputTokensAndTimeoutCycleSafelyPreserveKeysAndRespectTesting(@TempDir Path tempDir) throws Exception {
        ExternalKnowledgeSettings.setSharedOverrideForTesting(new ExternalKnowledgeSettings(
                () -> tempDir.resolve("ext.json"), k -> null, k -> null));
        assertEquals("1.5", SettingsViewState.formatTimeoutSeconds(1_500));
        assertEquals("1.25", SettingsViewState.formatTimeoutSeconds(1_250));
        assertEquals("28", SettingsViewState.formatTimeoutSeconds(28_000));
        assertEquals("120", SettingsViewState.formatTimeoutSeconds(120_000));
        assertEquals("1", SettingsViewState.formatTimeoutSeconds(1_000));

        // Direct nextCycleStep check for simulated caps (4_096 vs 8_192 vs 16_384, 90_000 vs 120_000) and empty range.
        assertEquals(512, SettingsViewState.nextCycleStep(
                256, SettingsViewState.MAX_OUTPUT_TOKEN_STEPS, 64, 4_096));
        assertEquals(512, SettingsViewState.nextCycleStep(
                4_096, SettingsViewState.MAX_OUTPUT_TOKEN_STEPS, 64, 4_096));
        assertEquals(8_192, SettingsViewState.nextCycleStep(
                4_096, SettingsViewState.MAX_OUTPUT_TOKEN_STEPS, 64, 16_384));
        assertEquals(512, SettingsViewState.nextCycleStep(
                8_192, SettingsViewState.MAX_OUTPUT_TOKEN_STEPS, 64, 8_192));
        assertEquals(16_384, SettingsViewState.nextCycleStep(
                8_192, SettingsViewState.MAX_OUTPUT_TOKEN_STEPS, 64, 16_384));
        assertEquals(512, SettingsViewState.nextCycleStep(
                16_384, SettingsViewState.MAX_OUTPUT_TOKEN_STEPS, 64, 16_384));
        assertEquals(256, SettingsViewState.nextCycleStep(
                300, SettingsViewState.MAX_OUTPUT_TOKEN_STEPS, 64, 256));
        assertEquals(15_000, SettingsViewState.nextCycleStep(
                90_000, SettingsViewState.TIMEOUT_MS_STEPS, 1_000, 90_000));
        assertEquals(120_000, SettingsViewState.nextCycleStep(
                90_000, SettingsViewState.TIMEOUT_MS_STEPS, 1_000, 120_000));
        assertEquals(15_000, SettingsViewState.nextCycleStep(
                120_000, SettingsViewState.TIMEOUT_MS_STEPS, 1_000, 120_000));

        int[] allowedTokens = Arrays.stream(RAW_TOKEN_STEPS)
                .filter(s -> s >= CloudProviderConfig.MIN_MAX_OUTPUT_TOKENS
                        && s <= CloudProviderConfig.MAX_MAX_OUTPUT_TOKENS)
                .toArray();
        int[] allowedTimeouts = Arrays.stream(RAW_TIMEOUT_STEPS)
                .filter(s -> s >= CloudProviderConfig.MIN_TIMEOUT_MS
                        && s <= CloudProviderConfig.MAX_TIMEOUT_MS)
                .toArray();
        assertTrue(allowedTokens.length >= 2, "Expected at least 2 allowed token steps");
        assertTrue(allowedTimeouts.length >= 2, "Expected at least 2 allowed timeout steps");

        // Verify defaults come from CloudProviderConfig and changeListener fires on cycle.
        SettingsViewState defaultVs = new SettingsViewState();
        assertEquals(CloudProviderConfig.DEFAULT_MAX_OUTPUT_TOKENS, defaultVs.getMaxOutputTokens());
        assertEquals(CloudProviderConfig.DEFAULT_TIMEOUT_MS, defaultVs.getTimeoutMs());
        AtomicInteger listenerCalls = new AtomicInteger();
        defaultVs.setChangeListener(listenerCalls::incrementAndGet);
        defaultVs.cycleMaxOutputTokens();
        assertEquals(16_384, defaultVs.getMaxOutputTokens());
        assertEquals(1, listenerCalls.get());
        defaultVs.cycleTimeoutMs();
        assertEquals(120_000, defaultVs.getTimeoutMs());
        assertEquals(2, listenerCalls.get());

        // Non-step starting values 256 and 28_000 in ZH and EN, cycling through all allowed steps and wrapping.
        CloudProviderConfig nonStepCfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI,
                CloudProviderPreset.OPENAI.defaultBaseUrl(),
                CloudProviderPreset.OPENAI.defaultModelId(),
                28_000,
                256);
        Font font = createHeadlessFont();
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Map<String, String> en = loadLangFileStrict("en_us.json");

        for (var spec : List.of(
                Map.entry(zh, new String[] {"输出上限：256", "超时：28 秒"}),
                Map.entry(en, new String[] {"Max Tokens: 256", "Timeout: 28 s"}))) {
            Map<String, String> lang = spec.getKey();
            Language.inject(mapLanguage(lang));
            MutableCloudConfigPort cloud = new MutableCloudConfigPort();
            cloud.saveConfiguration(nonStepCfg, STORED_SECRET, false);
            cloud.saveCalls = 0;

            AriaSettingsScreen settings = new AriaSettingsScreen(null, cloud, null);
            initScreen(settings, font, 640, 360);
            assertEquals(0, cloud.testCalls);
            assertEquals(0, cloud.saveCalls);

            Button tokensBtn = findButtonByKey(settings, "screen.aria.settings.max_output_tokens");
            Button timeoutBtn = findButtonByKey(settings, "screen.aria.settings.timeout");
            EditBox apiKeyBox = findEditBoxByKey(settings, "screen.aria.settings.api_key");
            SettingsViewState vs = (SettingsViewState) readField(settings, "viewState");

            assertEquals(spec.getValue()[0], tokensBtn.getMessage().getString());
            assertEquals(spec.getValue()[1], timeoutBtn.getMessage().getString());
            assertEquals(lang.get("screen.aria.settings.max_output_tokens_tooltip"),
                    extractTooltipText(tokensBtn.getTooltip()));
            assertEquals(lang.get("screen.aria.settings.timeout_tooltip"),
                    extractTooltipText(timeoutBtn.getTooltip()));

            apiKeyBox.setValue(UNSAVED_SECRET);

            int expectedTokens = 256;
            for (int i = 0; i <= allowedTokens.length; i++) {
                expectedTokens = expectedNext(expectedTokens, allowedTokens);
                tokensBtn.onPress();
                assertEquals(expectedTokens, vs.getMaxOutputTokens());
                assertEquals(
                        String.format(lang.get("screen.aria.settings.max_output_tokens"), expectedTokens),
                        tokensBtn.getMessage().getString());
                assertEquals(UNSAVED_SECRET, vs.getApiKeyInput());
                assertEquals(UNSAVED_SECRET, apiKeyBox.getValue());
                assertTrue(vs.hasStoredCredentialForCurrentEndpoint());
                assertFalse(vs.isEndpointChangedWarning());
            }

            int expectedTimeout = 28_000;
            for (int i = 0; i <= allowedTimeouts.length; i++) {
                expectedTimeout = expectedNext(expectedTimeout, allowedTimeouts);
                timeoutBtn.onPress();
                assertEquals(expectedTimeout, vs.getTimeoutMs());
                assertEquals(
                        String.format(lang.get("screen.aria.settings.timeout"),
                                SettingsViewState.formatTimeoutSeconds(expectedTimeout)),
                        timeoutBtn.getMessage().getString());
                assertEquals(UNSAVED_SECRET, vs.getApiKeyInput());
                assertEquals(UNSAVED_SECRET, apiKeyBox.getValue());
                assertTrue(vs.hasStoredCredentialForCurrentEndpoint());
                assertFalse(vs.isEndpointChangedWarning());
            }
            if (expectedTokens == CloudProviderConfig.DEFAULT_MAX_OUTPUT_TOKENS) {
                expectedTokens = expectedNext(expectedTokens, allowedTokens);
                tokensBtn.onPress();
            }
            if (expectedTimeout == CloudProviderConfig.DEFAULT_TIMEOUT_MS) {
                expectedTimeout = expectedNext(expectedTimeout, allowedTimeouts);
                timeoutBtn.onPress();
            }
            assertEquals(0, cloud.testCalls, "Cycling must never trigger network calls");
            assertEquals(0, cloud.saveCalls, "Cycling must not auto-save");

            // buildCandidateConfig() and testConnection() carry cycled values; disabled & no-op while testing.
            CloudProviderConfig candidate = vs.buildCandidateConfig();
            assertEquals(expectedTokens, candidate.maxOutputTokens());
            assertEquals(expectedTimeout, candidate.timeoutMs());

            CompletableFuture<CloudConnectionTestResult> pending = new CompletableFuture<>();
            cloud.nextTestFuture = pending;
            findButtonByKey(settings, "screen.aria.settings.test").onPress();
            assertTrue(vs.isTesting());
            assertEquals(1, cloud.testCalls);
            assertEquals(expectedTokens, cloud.lastTestedConfig.maxOutputTokens());
            assertEquals(expectedTimeout, cloud.lastTestedConfig.timeoutMs());
            assertFalse(tokensBtn.active);
            assertFalse(timeoutBtn.active);
            tokensBtn.onPress();
            timeoutBtn.onPress();
            assertEquals(expectedTokens, vs.getMaxOutputTokens(), "tokens button must no-op while testing");
            assertEquals(expectedTimeout, vs.getTimeoutMs(), "timeout button must no-op while testing");
            pending.complete(CloudConnectionTestResult.ok("OK", 12L, candidate.modelId(), null));
            assertFalse(vs.isTesting());
            assertTrue(tokensBtn.active);
            assertTrue(timeoutBtn.active);

            // Saving with blank apiKeyInput preserves stored key (clearApiKey == false) and carries cycled values.
            apiKeyBox.setValue("");
            findButtonByKey(settings, "screen.aria.settings.save").onPress();
            assertEquals(1, cloud.saveCalls);
            assertEquals(expectedTokens, cloud.lastSavedConfig.maxOutputTokens());
            assertEquals(expectedTimeout, cloud.lastSavedConfig.timeoutMs());
            assertNull(cloud.lastSavedApiKey);
            assertFalse(cloud.lastClearApiKey);
            assertTrue(cloud.hasCredentialForCurrentEndpoint());
            assertTrue(vs.hasStoredCredentialForCurrentEndpoint());
            assertFalse(vs.isEndpointChangedWarning());
            settings.onClose();
            settings.removed();
        }
    }

    // --- 5. Layout & clipping ---

    @Test
    void settingsAndDialogueLayoutsHaveNoOverlapOrClippingAcrossResolutions(@TempDir Path tempDir) throws Exception {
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

            for (int[] size : SETTINGS_SIZES) {
                int w = size[0];
                int h = size[1];
                String ctx = "settings " + loc + " " + w + "x" + h;
                checks.add(() -> {
                    Language.inject(injected);
                    FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
                    AriaSettingsScreen settings = new AriaSettingsScreen(null, new MutableCloudConfigPort(), port);
                    initScreen(settings, font, w, h);

                    Rect screenRect = new Rect(0, 0, w, h);
                    Rect panelRect = new Rect(
                            (int) readField(settings, "panelX"),
                            (int) readField(settings, "panelY"),
                            (int) readField(settings, "panelW"),
                            (int) readField(settings, "panelH"));
                    assertInsideOrEqual(panelRect, screenRect, ctx + " panel");

                    List<NamedRect> rects = new ArrayList<>();
                    for (GuiEventListener child : settings.children()) {
                        if (child instanceof AbstractWidget widget && widget.visible) {
                            Rect r = widgetRect(widget);
                            String name = widget.getMessage().getString();
                            assertFalse(r.isEmpty(), ctx + " empty widget " + name);
                            assertStrictlyInside(r, panelRect, ctx + " panel " + name);
                            assertStrictlyInside(r, screenRect, ctx + " screen " + name);
                            rects.add(new NamedRect(name, r));
                        }
                    }
                    assertEquals(14, rects.size(), ctx + " widget count");

                    int innerX = (int) readField(settings, "innerX");
                    int innerW = (int) readField(settings, "innerW");
                    int infoTop = (int) readField(settings, "infoTop");
                    int infoBottom = (int) readField(settings, "infoBottom");
                    assertTrue(infoBottom - infoTop >= 24, ctx + " infoHeight=" + (infoBottom - infoTop));
                    Rect infoRect = new Rect(innerX, infoTop, innerW, infoBottom - infoTop);
                    assertStrictlyInside(infoRect, panelRect, ctx + " infoPanel");
                    rects.add(new NamedRect("infoPanel", infoRect));
                    assertPairwiseDisjoint(rects, ctx);

                    // No drawn field label (or other non-scissored text) overlaps rows 5/6 or any widget.
                    Button tokensBtn = (Button) readField(settings, "maxOutputTokensButton");
                    Button timeoutBtn = (Button) readField(settings, "timeoutButton");
                    Button extBtn = (Button) readField(settings, "externalKnowledgeButton");
                    Button muteBtn = (Button) readField(settings, "silentModeButton");
                    assertEquals(tokensBtn.getY(), timeoutBtn.getY(), ctx + " row 5 aligned");
                    assertEquals(extBtn.getY(), muteBtn.getY(), ctx + " row 6 aligned");

                    RecordingGuiGraphics gg = renderWithoutWidgets(settings);
                    assertEquals(0, gg.scissorDepth, ctx + " balanced scissors");
                    for (DrawnText dt : gg.drawnTexts) {
                        if (dt.scissored()) {
                            continue;
                        }
                        assertNotEquals(lang.get("screen.aria.settings.external_knowledge"), dt.text(),
                                ctx + " external_knowledge field label must not be drawn on row 6");
                        Rect textRect = new Rect(dt.x(), dt.y(), font.width(dt.text()), font.lineHeight);
                        for (NamedRect nr : rects) {
                            assertFalse(textRect.overlaps(nr.rect()),
                                    ctx + " label '" + dt.text() + "' " + textRect + " overlaps " + nr.name() + " " + nr.rect());
                        }
                    }

                    // All 4 half-width button labels (including worst-case variants) fit inside their button widths.
                    assertLabelsFit(tokensBtn, font, ctx + " tokens", List.of(
                            String.format(lang.get("screen.aria.settings.max_output_tokens"), "16384"),
                            String.format(lang.get("screen.aria.settings.max_output_tokens"),
                                    CloudProviderConfig.MAX_MAX_OUTPUT_TOKENS)));
                    assertLabelsFit(timeoutBtn, font, ctx + " timeout", List.of(
                            String.format(lang.get("screen.aria.settings.timeout"), "120"),
                            String.format(lang.get("screen.aria.settings.timeout"), "1.5")));
                    assertLabelsFit(extBtn, font, ctx + " ext", List.of(
                            lang.get("screen.aria.settings.external_knowledge_on"),
                            lang.get("screen.aria.settings.external_knowledge_off"),
                            lang.get("screen.aria.settings.external_knowledge_forced_off"),
                            lang.get("screen.aria.settings.external_knowledge_forced_on")));
                    assertLabelsFit(muteBtn, font, ctx + " mute", List.of(
                            lang.get("screen.aria.settings.silent_mode_on"),
                            lang.get("screen.aria.settings.silent_mode_off"),
                            lang.get("screen.aria.settings.silent_mode_unavailable")));
                    settings.onClose();
                    settings.removed();
                });
            }

            PinnedCrosshairTarget pin = new PinnedCrosshairTarget(
                    PerceivedObjectKind.BLOCK, "minecraft:diamond_ore", "钻石矿石", "minecraft",
                    0.5, 65.5, 12.5, true, 12.0, 1L, "");
            for (int[] size : DIALOGUE_SIZES) {
                int w = size[0];
                int h = size[1];
                for (boolean showOnboarding : new boolean[] {false, true}) {
                    for (boolean showPin : new boolean[] {false, true}) {
                        String ctx = "dialogue " + loc + " " + w + "x" + h
                                + " onb=" + showOnboarding + " pin=" + showPin;
                        checks.add(() -> {
                            Language.inject(injected);
                            DialogueViewState state = new DialogueViewState();
                            state.onSessionChanged(DEFAULT_SESSION);
                            if (showPin) {
                                state.setPinnedTarget(pin, "minecraft:overworld");
                            }
                            ConnectionState conn =
                                    showOnboarding ? ConnectionState.DEGRADED : ConnectionState.CONNECTED_LIVE;
                            CloudConfigPort cloud = strictCloudPort(
                                    NativeRuntimeMode.JAVA_LIVE, CloudProviderConfig.defaults(), !showOnboarding, conn);
                            DialogueCameraController camera = new DialogueCameraController();
                            AriaDialogueScreen screen = new AriaDialogueScreen(
                                    state, new FakeActionPort(conn, DEFAULT_SESSION),
                                    DialogueOpenOrigin.KEYBOARD, () -> cloud,
                                    () -> presentSnapshot("aria", "Aria"), s -> {}, camera);
                            initScreen(screen, font, w, h);

                            DialogueSplitLayout layout = screen.getLayout();
                            assertSupportedLayoutInvariants(layout, w, h, showOnboarding, showPin, ctx);
                            assertScreenWidgetsMatchLayout(screen, ctx);
                            assertUnframedScreenProtectsCenter(screen, camera, w, h, ctx);
                            assertEquals(layout.modeToggleButton().y(), layout.summonButton().y(),
                                    ctx + " single quick row");
                            assertEquals(layout.cancelButton().y(), layout.sendButton().y(), ctx + " action row");

                            List<String> fitIssues = new ArrayList<>();
                            for (GuiEventListener child : screen.children()) {
                                if (child instanceof Button btn && btn.visible) {
                                    collectButtonFitIssue(btn, font, fitIssues);
                                }
                            }
                            assertTrue(fitIssues.isEmpty(), ctx + ": " + String.join("; ", fitIssues));
                            assertLabelsFit(findModeToggleButton(screen), font, ctx + " modeToggle", List.of(
                                    lang.get("screen.aria.dialogue.mode_toggle_following"),
                                    lang.get("screen.aria.dialogue.mode_toggle_staying"),
                                    lang.get("screen.aria.dialogue.mode_toggle_idle"),
                                    lang.get("screen.aria.dialogue.follow_short")));
                        });
                    }
                }
            }
        }
        assertAll("W3C layout & clipping matrix", checks);
    }

    // --- 6. Lang parity & copy ---

    @Test
    void langParityNewKeysKeybindLabelAndAmbientDisclosureCopy() throws Exception {
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Map<String, String> en = loadLangFileStrict("en_us.json");

        assertTrue(zh.size() >= 111, "Expected at least 111 keys in zh_cn.json, got " + zh.size());
        assertEquals(zh.size(), en.size(), "Expected identical key count in zh_cn.json and en_us.json");
        assertEquals(List.copyOf(zh.keySet()), List.copyOf(en.keySet()), "zh_cn.json and en_us.json key order must match");
        assertEquals(zh.keySet(), en.keySet(), "zh_cn.json and en_us.json must have 1:1 key parity");
        for (String key : zh.keySet()) {
            assertFalse(zh.get(key).isBlank(), "Blank zh_cn value: " + key);
            assertFalse(en.get(key).isBlank(), "Blank en_us value: " + key);
            assertEquals(countOccurrences(zh.get(key), "%s"), countOccurrences(en.get(key), "%s"),
                    "%s parity mismatch for " + key);
        }
        for (var entry : W3C_NEW_LANG_KEYS.entrySet()) {
            String key = entry.getKey();
            assertTrue(zh.containsKey(key), "Missing zh_cn key: " + key);
            assertTrue(en.containsKey(key), "Missing en_us key: " + key);
            assertEquals(entry.getValue(), countOccurrences(zh.get(key), "%s"), "zh_cn %s count: " + key);
            assertEquals(entry.getValue(), countOccurrences(en.get(key), "%s"), "en_us %s count: " + key);
        }

        assertEquals("指物快问 / 打开对话", zh.get("key.aria.open_dialogue"));
        assertEquals("Quick Ask / Open Dialogue", en.get("key.aria.open_dialogue"));
        assertEquals(InputConstants.KEY_V, AriaClientKeybinds.OPEN_DIALOGUE_KEY.getDefaultKey().getValue());
        assertEquals(InputConstants.KEY_G, AriaClientKeybinds.SUMMON_OR_CALL_KEY.getDefaultKey().getValue());

        String zhAmbient = zh.get("screen.aria.settings.ambient_inference_note");
        String enAmbient = en.get("screen.aria.settings.ambient_inference_note");
        assertEquals(SettingsViewState.AMBIENT_INFERENCE_DISCLOSURE_ZH, zhAmbient);

        for (String token : List.of(
                "事件触发", "并非定时", "结构", "刷怪笼", "挂机", "0 次调用",
                "不含坐标、背包或聊天", "群系或维度", "25", "100", "18", "24", "免打扰", "/aria mute", "相互独立")) {
            assertTrue(zhAmbient.contains(token), "zh_cn ambient_inference_note missing: " + token);
        }
        assertFalse(zhAmbient.contains("天气"), "zh_cn ambient_inference_note must not mention 天气");
        String enLower = enAmbient.toLowerCase(Locale.ROOT);
        for (String token : List.of(
                "event-driven", "not periodic", "structure", "spawner", "idle", "0 calls",
                "no coordinates, inventory, or chat", "biome/dimension", "25", "100", "18", "24",
                "mute", "/aria mute", "independent")) {
            assertTrue(enLower.contains(token), "en_us ambient_inference_note missing: " + token);
        }
        assertFalse(enLower.contains("weather"), "en_us ambient_inference_note must not mention weather");
    }

    // --- 7. CrosshairPinCapture 20-block raycast ---

    @Test
    void crosshairPinCaptureRaycastReachOcclusionUnloadedChunksAndSafety() throws Exception {
        assertEquals(20.0D, CrosshairPinCapture.MAX_PIN_RAYCAST_BLOCKS, 0.0D);
        Language.inject(mapLanguage(Map.of(
                "block.minecraft.diamond_ore", "钻石矿石",
                "block.minecraft.stone", "石头",
                "entity.minecraft.cow", "牛",
                "entity.minecraft.sheep", "绵羊")));

        PinStubLevel level = PinStubLevel.create(Level.OVERWORLD);
        StubLocalPlayer player = createPositionedPlayer(OWNER_UUID, level, new Vec3(0.5, 64.0, 0.0), 1.62F);
        StubMinecraft mc = StubMinecraft.create(player, level);

        // Block at 15.0 (accepted) and 22.0 (rejected).
        level.blocks.put(new BlockPos(0, 65, 15), Blocks.DIAMOND_ORE.defaultBlockState());
        PinnedCrosshairTarget b15 = CrosshairPinCapture.capture(mc, 10L);
        assertNotNull(b15);
        assertEquals("minecraft:diamond_ore", b15.registryId());
        assertEquals(15.0, b15.distanceBlocks(), 1e-4);

        level.blocks.clear();
        level.blocks.put(new BlockPos(0, 65, 22), Blocks.DIAMOND_ORE.defaultBlockState());
        assertNull(CrosshairPinCapture.capture(mc, 11L));
        assertNull(CrosshairPinCapture.raycastVisualTarget(level, player, 50.0D), "50.0D must clamp to 20.0D");

        // Block at 19.5 (accepted) and 20.5 (rejected) using eye z = 0.5.
        StubLocalPlayer halfPlayer = createPositionedPlayer(OWNER_UUID, level, new Vec3(0.5, 64.0, 0.5), 1.62F);
        mc.player = halfPlayer;
        level.blocks.clear();
        level.blocks.put(new BlockPos(0, 65, 20), Blocks.STONE.defaultBlockState());
        PinnedCrosshairTarget b195 = CrosshairPinCapture.capture(mc, 12L);
        assertNotNull(b195);
        assertEquals(19.5, b195.distanceBlocks(), 1e-4);
        assertNotNull(CrosshairPinCapture.raycastVisualTarget(level, halfPlayer, 50.0D));

        level.blocks.clear();
        level.blocks.put(new BlockPos(0, 65, 21), Blocks.STONE.defaultBlockState());
        assertNull(CrosshairPinCapture.capture(mc, 13L));
        assertNull(CrosshairPinCapture.raycastVisualTarget(level, halfPlayer, 50.0D));

        // Entity near-face at 15.0 and 19.5 (accepted), 20.5 and 22.0 (rejected, even with maxDistance=50).
        mc.player = player;
        level.blocks.clear();
        for (double nearFace : new double[] {15.0, 19.5}) {
            StubEntity cow = StubEntity.create(level, EntityType.COW, new Vec3(0.5, 64.0, nearFace + 0.5));
            level.entities = List.of(cow);
            PinnedCrosshairTarget hit = CrosshairPinCapture.capture(mc, 20L);
            assertNotNull(hit, "Expected entity hit at " + nearFace);
            assertEquals("minecraft:cow", hit.registryId());
            assertEquals(nearFace, hit.distanceBlocks(), 1e-4);
        }
        for (double nearFace : new double[] {20.5, 22.0}) {
            StubEntity cow = StubEntity.create(level, EntityType.COW, new Vec3(0.5, 64.0, nearFace + 0.5));
            level.entities = List.of(cow);
            assertNull(CrosshairPinCapture.capture(mc, 21L), "Expected entity miss at " + nearFace);
            assertNull(CrosshairPinCapture.raycastVisualTarget(level, player, 50.0D));
        }

        // Invalid maxDistance values return null.
        for (double bad : new double[] {0.0, -5.0, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertNull(CrosshairPinCapture.raycastVisualTarget(level, player, bad));
        }

        // Block at 8 occludes entity at 15; entity at 8 beats block at 15.
        StubEntity cow15 = StubEntity.create(level, EntityType.COW, new Vec3(0.5, 64.0, 15.5));
        level.blocks.put(new BlockPos(0, 65, 8), Blocks.STONE.defaultBlockState());
        level.entities = List.of(cow15);
        PinnedCrosshairTarget blockWins = CrosshairPinCapture.capture(mc, 30L);
        assertNotNull(blockWins);
        assertEquals(PerceivedObjectKind.BLOCK, blockWins.kind());
        assertEquals("minecraft:stone", blockWins.registryId());

        level.blocks.clear();
        level.blocks.put(new BlockPos(0, 65, 15), Blocks.STONE.defaultBlockState());
        StubEntity cow8 = StubEntity.create(level, EntityType.COW, new Vec3(0.5, 64.0, 8.5));
        level.entities = List.of(cow8);
        PinnedCrosshairTarget entityWins = CrosshairPinCapture.capture(mc, 31L);
        assertNotNull(entityWins);
        assertEquals(PerceivedObjectKind.ENTITY, entityWins.kind());
        assertEquals("minecraft:cow", entityWins.registryId());

        // Foreground AriaCompanionEntity, other Player, and invisible entities at 5 occlude cow at 15.
        level.blocks.clear();
        AriaCompanionEntity companion = createAliveCompanion(level, new Vec3(0.5, 64.0, 5.5));
        StubLocalPlayer otherPlayer = createPositionedPlayer(OTHER_PLAYER_UUID, level, new Vec3(0.5, 64.0, 5.5), 1.62F);
        StubEntity invisible = StubEntity.create(level, EntityType.SHEEP, new Vec3(0.5, 64.0, 5.5));
        invisible.invisible = true;
        StubEntity invisibleToPlayer = StubEntity.create(level, EntityType.SHEEP, new Vec3(0.5, 64.0, 5.5));
        invisibleToPlayer.invisibleToPlayer = true;
        for (Entity occluder : List.of(companion, otherPlayer, invisible, invisibleToPlayer)) {
            level.entities = List.of(cow15, occluder);
            HitResult raw = CrosshairPinCapture.raycastVisualTarget(
                    level, player, CrosshairPinCapture.MAX_PIN_RAYCAST_BLOCKS);
            EntityHitResult rawEntity = assertInstanceOf(EntityHitResult.class, raw,
                    "Expected foreground occluder hit for " + occluder.getClass().getSimpleName());
            assertSame(occluder, rawEntity.getEntity());
            assertNull(CrosshairPinCapture.capture(mc, 40L),
                    "Must never pin through occluder " + occluder.getClass().getSimpleName());
        }

        // Dead, spectator, non-pickable, and removed entities at 5 do NOT occlude cow at 15.
        StubEntity dead = StubEntity.create(level, EntityType.SHEEP, new Vec3(0.5, 64.0, 5.5));
        dead.alive = false;
        StubEntity spectator = StubEntity.create(level, EntityType.SHEEP, new Vec3(0.5, 64.0, 5.5));
        spectator.spectator = true;
        StubEntity unpickable = StubEntity.create(level, EntityType.SHEEP, new Vec3(0.5, 64.0, 5.5));
        unpickable.pickable = false;
        StubEntity removed = StubEntity.create(level, EntityType.SHEEP, new Vec3(0.5, 64.0, 5.5));
        setEntityRemoved(removed, Entity.RemovalReason.DISCARDED);
        for (Entity passthrough : List.of(dead, spectator, unpickable, removed)) {
            level.entities = List.of(passthrough, cow15);
            PinnedCrosshairTarget pinned = CrosshairPinCapture.capture(mc, 41L);
            assertNotNull(pinned);
            assertEquals("minecraft:cow", pinned.registryId());
        }

        // Unloaded chunk boundary (z >= 16 unloaded): never calls getBlockState on an unloaded BlockPos.
        mc.player = halfPlayer;
        level.loadedPredicate = pos -> pos.getZ() >= 0 && pos.getZ() < 16;
        level.entities = List.of();
        level.blocks.put(new BlockPos(0, 65, 16), Blocks.DIAMOND_ORE.defaultBlockState());
        level.blocks.put(new BlockPos(0, 65, 18), Blocks.DIAMOND_ORE.defaultBlockState());
        level.blockStateReads.clear();
        assertNull(CrosshairPinCapture.capture(mc, 50L));
        assertNoUnloadedReads(level);

        StubEntity beyondCow = StubEntity.create(level, EntityType.COW, new Vec3(0.5, 64.0, 18.0));
        level.entities = List.of(beyondCow);
        level.blockStateReads.clear();
        assertNull(CrosshairPinCapture.capture(mc, 51L));
        assertNoUnloadedReads(level);

        StubEntity beforeCow = StubEntity.create(level, EntityType.COW, new Vec3(0.5, 64.0, 12.0));
        level.entities = List.of(beforeCow, beyondCow);
        level.blockStateReads.clear();
        PinnedCrosshairTarget beforeEntityHit = CrosshairPinCapture.capture(mc, 52L);
        assertNotNull(beforeEntityHit);
        assertEquals("minecraft:cow", beforeEntityHit.registryId());
        assertEquals(12.0, beforeEntityHit.posZ(), 1e-9);
        assertNoUnloadedReads(level);

        level.entities = List.of();
        level.blocks.put(new BlockPos(0, 65, 12), Blocks.STONE.defaultBlockState());
        level.blockStateReads.clear();
        PinnedCrosshairTarget beforeBlockHit = CrosshairPinCapture.capture(mc, 53L);
        assertNotNull(beforeBlockHit);
        assertEquals("minecraft:stone", beforeBlockHit.registryId());
        assertNoUnloadedReads(level);

        // Unloaded eye returns null with zero getBlockState calls.
        level.loadedPredicate = pos -> pos.getZ() >= 1;
        level.blockStateReads.clear();
        assertNull(CrosshairPinCapture.capture(mc, 54L));
        assertTrue(level.blockStateReads.isEmpty(), "Unloaded eye must not read any BlockState");
        level.loadedPredicate = null;

        // maxDistSqr == 0.0D block hit at eye skips getEntities (and stubbed 20.0 vs 20.01 check).
        mc.player = player;
        level.blocks.clear();
        level.blocks.put(new BlockPos(0, 65, 0), Blocks.STONE.defaultBlockState());
        level.entities = List.of(cow15);
        Vec3 eye = player.getEyePosition(1.0F);
        level.clipOverride = new BlockHitResult(eye, Direction.NORTH, new BlockPos(0, 65, 0), true);
        level.getEntitiesCalls = 0;
        HitResult eyeHit = CrosshairPinCapture.raycastVisualTarget(
                level, player, CrosshairPinCapture.MAX_PIN_RAYCAST_BLOCKS);
        assertInstanceOf(BlockHitResult.class, eyeHit);
        assertEquals(0, level.getEntitiesCalls, "maxDistSqr == 0.0D must skip level.getEntities");
        level.entities = List.of();
        level.clipOverride = new BlockHitResult(
                eye.add(0.0, 0.0, 20.0), Direction.NORTH, new BlockPos(0, 65, 20), false);
        assertInstanceOf(BlockHitResult.class,
                CrosshairPinCapture.raycastVisualTarget(level, player, 50.0D));
        level.clipOverride = new BlockHitResult(
                eye.add(0.0, 0.0, 20.01), Direction.NORTH, new BlockPos(0, 65, 20), false);
        assertNull(CrosshairPinCapture.raycastVisualTarget(level, player, 50.0D));
        level.clipOverride = null;
        level.blocks.clear();
        level.entities = List.of();

        // Stub level throwing RuntimeException returns null safely.
        level.clipFailure = new IllegalStateException("simulated clip failure");
        assertNull(CrosshairPinCapture.capture(mc, 60L));
        level.clipFailure = null;
        level.isLoadedFailure = new IllegalStateException("simulated isLoaded failure");
        assertNull(CrosshairPinCapture.capture(mc, 61L));
        level.isLoadedFailure = null;

        // Existing capture(Level, Player, HitResult, long) remains intact (no 20-block cap added to it).
        BlockPos farPos = new BlockPos(0, 65, 25);
        level.blocks.put(farPos, Blocks.DIAMOND_ORE.defaultBlockState());
        BlockHitResult farHit = new BlockHitResult(new Vec3(0.5, 65.62, 25.0), Direction.NORTH, farPos, false);
        PinnedCrosshairTarget directBlock = CrosshairPinCapture.capture(level, player, farHit, 70L);
        assertNotNull(directBlock);
        assertEquals("minecraft:diamond_ore", directBlock.registryId());
        assertEquals(25.0, directBlock.distanceBlocks(), 1e-4);
        PinnedCrosshairTarget directEntity = CrosshairPinCapture.capture(
                level, player, new EntityHitResult(cow15, new Vec3(0.5, 65.62, 15.0)), 71L);
        assertNotNull(directEntity);
        assertEquals("minecraft:cow", directEntity.registryId());
    }

    @Test
    void crosshairPinCaptureNegativeCoordsRaySlabMountAndPartEntity() throws Exception {
        Language.inject(mapLanguage(Map.of(
                "block.minecraft.diamond_ore", "钻石矿石",
                "block.minecraft.stone", "石头",
                "entity.minecraft.cow", "牛",
                "entity.minecraft.boat", "船",
                "entity.minecraft.ender_dragon", "末影龙")));

        PinStubLevel level = PinStubLevel.create(Level.OVERWORLD);

        // 1. Negative coordinates: looking -Z (yRot = 180) and -X (yRot = 90) with negative Y and chunk boundaries.
        StubLocalPlayer negPlayer = createPositionedPlayer(OWNER_UUID, level, new Vec3(-4.5, -12.0, -0.5), 1.62F);
        setEntityField(negPlayer, "yRot", 180.0F); // eye = (-4.5, -10.38, -0.5), block (-5, -11, -1), look = -Z
        StubMinecraft mc = StubMinecraft.create(negPlayer, level);

        level.loadedPredicate = pos -> pos.getZ() >= -16 && pos.getX() >= -16;
        level.blocks.put(new BlockPos(-5, -11, -17), Blocks.DIAMOND_ORE.defaultBlockState());
        level.blockStateReads.clear();
        assertNull(CrosshairPinCapture.capture(mc, 100L), "Block at unloaded z=-17 must be rejected");
        assertNoUnloadedReads(level);

        level.blocks.put(new BlockPos(-5, -11, -12), Blocks.DIAMOND_ORE.defaultBlockState());
        level.blockStateReads.clear();
        PinnedCrosshairTarget negBlock = CrosshairPinCapture.capture(mc, 101L);
        assertNotNull(negBlock);
        assertEquals("minecraft:diamond_ore", negBlock.registryId());
        assertEquals(-4.5, negBlock.posX(), 1e-9);
        assertEquals(-10.5, negBlock.posY(), 1e-9);
        assertEquals(-11.5, negBlock.posZ(), 1e-9);
        assertEquals(10.5, negBlock.distanceBlocks(), 1e-4);
        assertNoUnloadedReads(level);

        // Negative-coord entity before -Z boundary beats block; entity beyond boundary is rejected.
        level.blocks.clear();
        StubEntity negBeyondCow = StubEntity.create(level, EntityType.COW, new Vec3(-4.5, -12.0, -18.0));
        level.entities = List.of(negBeyondCow);
        level.blockStateReads.clear();
        assertNull(CrosshairPinCapture.capture(mc, 102L));
        assertNoUnloadedReads(level);

        level.blocks.put(new BlockPos(-5, -11, -12), Blocks.DIAMOND_ORE.defaultBlockState());
        StubEntity negCow = StubEntity.create(level, EntityType.COW, new Vec3(-4.5, -12.0, -8.5));
        level.entities = List.of(negCow, negBeyondCow);
        PinnedCrosshairTarget negEntity = CrosshairPinCapture.capture(mc, 103L);
        assertNotNull(negEntity);
        assertEquals("minecraft:cow", negEntity.registryId());
        assertEquals(-4.5, negEntity.posX(), 1e-9);
        assertEquals(-12.0, negEntity.posY(), 1e-9);
        assertEquals(-8.5, negEntity.posZ(), 1e-9);
        assertEquals(7.5, negEntity.distanceBlocks(), 1e-4);

        // Looking -X (yRot = 90) across negative x = -16 unloaded chunk boundary.
        level.entities = List.of();
        setEntityField(negPlayer, "yRot", 90.0F);
        level.blocks.put(new BlockPos(-17, -11, -1), Blocks.DIAMOND_ORE.defaultBlockState());
        level.blockStateReads.clear();
        assertNull(CrosshairPinCapture.capture(mc, 104L));
        assertNoUnloadedReads(level);

        level.blocks.put(new BlockPos(-16, -11, -1), Blocks.STONE.defaultBlockState());
        level.blockStateReads.clear();
        PinnedCrosshairTarget negXBlock = CrosshairPinCapture.capture(mc, 105L);
        assertNotNull(negXBlock);
        assertEquals("minecraft:stone", negXBlock.registryId());
        assertEquals(-15.5, negXBlock.posX(), 1e-9);
        assertEquals(10.5, negXBlock.distanceBlocks(), 1e-4);
        assertNoUnloadedReads(level);

        // 2. Ray-slab fallback edges & misses (AABB.clip requires strict d0 < 1.0).
        // 2a. Exact positive endpoint (eye.z = 0.0 -> rawEnd.z = 20.0) with z >= 20 unloaded (z < 0 loaded).
        level.blocks.clear();
        StubLocalPlayer edgePlayer = createPositionedPlayer(OWNER_UUID, level, new Vec3(0.5, 64.0, 0.0), 1.62F);
        mc.player = edgePlayer;
        level.loadedPredicate = pos -> pos.getZ() < 20;
        level.blocks.put(new BlockPos(0, 65, 20), Blocks.DIAMOND_ORE.defaultBlockState());
        level.blockStateReads.clear();
        assertNull(CrosshairPinCapture.capture(mc, 110L));
        assertNoUnloadedReads(level);

        level.blocks.put(new BlockPos(0, 65, 19), Blocks.STONE.defaultBlockState());
        level.blockStateReads.clear();
        PinnedCrosshairTarget posEdgeHit = CrosshairPinCapture.capture(mc, 111L);
        assertNotNull(posEdgeHit);
        assertEquals("minecraft:stone", posEdgeHit.registryId());
        assertNoUnloadedReads(level);

        // 2b. Exact negative endpoint (eye.z = 0.0 -> rawEnd.z = -20.0) with z <= -21 unloaded.
        level.blocks.clear();
        setEntityField(edgePlayer, "yRot", 180.0F);
        level.loadedPredicate = pos -> pos.getZ() >= -20;
        level.blocks.put(new BlockPos(0, 65, -21), Blocks.DIAMOND_ORE.defaultBlockState());
        level.blockStateReads.clear();
        assertNull(CrosshairPinCapture.capture(mc, 112L));
        assertNoUnloadedReads(level);

        level.blocks.put(new BlockPos(0, 65, -20), Blocks.STONE.defaultBlockState());
        level.blockStateReads.clear();
        PinnedCrosshairTarget negEdgeHit = CrosshairPinCapture.capture(mc, 113L);
        assertNotNull(negEdgeHit);
        assertEquals("minecraft:stone", negEdgeHit.registryId());
        assertNoUnloadedReads(level);

        // 2c. Backward -1e-7 lerp at eye.z = 0.0 touches unloaded z = -1 behind eye -> tMin <= 0 -> null, 0 reads.
        level.blocks.clear();
        setEntityField(edgePlayer, "yRot", 0.0F);
        level.loadedPredicate = pos -> pos.getZ() >= 0;
        level.blocks.put(new BlockPos(0, 65, 5), Blocks.STONE.defaultBlockState());
        level.blockStateReads.clear();
        assertNull(CrosshairPinCapture.capture(mc, 114L));
        assertTrue(level.blockStateReads.isEmpty(), "Behind-eye unloaded slab must not read any BlockState");

        // 2d. Diagonal ray grazing a negative unloaded corner never reads unloaded blocks.
        StubLocalPlayer diagPlayer = createPositionedPlayer(OWNER_UUID, level, new Vec3(-1.5, 64.0, -1.5), 1.62F);
        setEntityField(diagPlayer, "yRot", 135.0F); // toward (-X, -Z)
        mc.player = diagPlayer;
        level.blocks.clear();
        level.loadedPredicate = pos -> pos.getX() >= -8 && pos.getZ() >= -8;
        level.blocks.put(new BlockPos(-9, 65, -9), Blocks.DIAMOND_ORE.defaultBlockState());
        level.blockStateReads.clear();
        assertNull(CrosshairPinCapture.capture(mc, 115L));
        assertNoUnloadedReads(level);
        assertFalse(level.blockStateReads.isEmpty(), "Diagonal ray should traverse loaded blocks before clamping");

        // 2e. Parallel off-axis ray misses adjacent block and entity AABB.
        level.loadedPredicate = null;
        level.blocks.clear();
        StubLocalPlayer player = createPositionedPlayer(OWNER_UUID, level, new Vec3(0.5, 64.0, 0.5), 1.62F);
        mc.player = player;
        level.blocks.put(new BlockPos(1, 65, 10), Blocks.STONE.defaultBlockState());
        StubEntity sideCow = StubEntity.create(level, EntityType.COW, new Vec3(1.01, 64.0, 10.0)); // minX = 0.51 > 0.5
        level.entities = List.of(sideCow);
        assertNull(CrosshairPinCapture.capture(mc, 116L));

        // 3. Player mount (vehicle) exclusion during raycast and capture.
        level.blocks.clear();
        StubEntity mountAhead = StubEntity.create(level, EntityType.BOAT, new Vec3(0.5, 64.0, 4.0));
        StubEntity cowBehind = StubEntity.create(level, EntityType.COW, new Vec3(0.5, 64.0, 12.0));
        player.rootVehicle = mountAhead;
        mountAhead.rootVehicle = mountAhead;
        mountAhead.riderInteract = false;

        level.entities = List.of(mountAhead);
        assertNull(CrosshairPinCapture.raycastVisualTarget(level, player, CrosshairPinCapture.MAX_PIN_RAYCAST_BLOCKS));
        assertNull(CrosshairPinCapture.capture(mc, 120L));

        level.entities = List.of(mountAhead, cowBehind);
        PinnedCrosshairTarget pastMount = CrosshairPinCapture.capture(mc, 121L);
        assertNotNull(pastMount, "Non-interactable mount ahead should be skipped in favor of target behind");
        assertEquals("minecraft:cow", pastMount.registryId());

        mountAhead.riderInteract = true;
        PinnedCrosshairTarget interactableMount = CrosshairPinCapture.capture(mc, 122L);
        assertNotNull(interactableMount, "Mount with canRiderInteract=true should be pinnable");
        assertEquals("minecraft:boat", interactableMount.registryId());

        // Mount whose AABB encloses the player's eye is still rejected by capture() (never pinned).
        StubEntity enclosingMount = StubEntity.create(level, EntityType.BOAT, new Vec3(0.5, 64.0, 0.5));
        player.rootVehicle = enclosingMount;
        enclosingMount.rootVehicle = enclosingMount;
        enclosingMount.riderInteract = false;
        level.entities = List.of(enclosingMount);
        // Checks current pre-filter behavior so capture()'s rejection is actually reached.
        assertNotNull(CrosshairPinCapture.raycastVisualTarget(
                level, player, CrosshairPinCapture.MAX_PIN_RAYCAST_BLOCKS));
        assertNull(CrosshairPinCapture.capture(mc, 123L));
        player.rootVehicle = null;

        // 4. PartEntity resolution through raycastVisualTarget / capture(mc, ...).
        StubEntity dragon = StubEntity.create(level, EntityType.ENDER_DRAGON, new Vec3(0.5, 68.0, 15.0));
        dragon.pickable = false;
        dragon.multipart = true;
        RaycastPartEntity wing = RaycastPartEntity.create(
                level, dragon, new AABB(0.0, 64.0, 10.5, 1.0, 67.0, 11.5));
        StubEntity farCow = StubEntity.create(level, EntityType.COW, new Vec3(0.5, 64.0, 18.0));
        level.entities = List.of(dragon, wing, farCow);

        PinnedCrosshairTarget pinnedDragon = CrosshairPinCapture.capture(mc, 130L);
        assertNotNull(pinnedDragon);
        assertEquals(PerceivedObjectKind.ENTITY, pinnedDragon.kind());
        assertEquals("minecraft:ender_dragon", pinnedDragon.registryId());
        assertEquals("末影龙", pinnedDragon.displayName());
        assertEquals(15.0, pinnedDragon.posZ(), 1e-9, "Resolved target uses parent entity position");
        assertEquals(10.0, pinnedDragon.distanceBlocks(), 1e-4, "Distance uses hit location on the part");

        // Non-multipart unpickable parent, invisible parent, and dead parent are rejected without pinning through.
        dragon.multipart = false;
        assertNull(CrosshairPinCapture.capture(mc, 131L));
        dragon.multipart = true;

        dragon.invisible = true;
        assertNull(CrosshairPinCapture.capture(mc, 132L));
        dragon.invisible = false;

        dragon.alive = false;
        assertNull(CrosshairPinCapture.capture(mc, 133L));
        dragon.alive = true;

        // PartEntity whose parent is the player's non-interactable mount is never pinned.
        player.rootVehicle = dragon;
        dragon.rootVehicle = dragon;
        dragon.riderInteract = false;
        level.entities = List.of(dragon, wing);
        assertNotNull(CrosshairPinCapture.raycastVisualTarget(
                level, player, CrosshairPinCapture.MAX_PIN_RAYCAST_BLOCKS));
        assertNull(CrosshairPinCapture.capture(mc, 134L));
        player.rootVehicle = null;
    }

    // --- 8. java_live verified action receipt ---

    @Test
    void javaLiveVerifiedActionReceiptsRenderCompactGreyDirectlyBelowDialogueInZhAndEn() throws Exception {
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Map<String, String> en = loadLangFileStrict("en_us.json");
        Font font = createHeadlessFont();
        int lineHeight = (int) readStaticField(AriaDialogueScreen.class, "LINE_HEIGHT");

        for (var locale : List.of(
                Map.entry(zh, Map.of(
                        AllowedActionType.STAY, "Aria 留在原地，不再跟随",
                        AllowedActionType.FOLLOW, "Aria 开始跟随")),
                Map.entry(en, Map.of(
                        AllowedActionType.STAY, "Aria stays here and stops following",
                        AllowedActionType.FOLLOW, "Aria started following")))) {
            Language.inject(mapLanguage(locale.getKey()));
            for (AllowedActionType action : List.of(AllowedActionType.STAY, AllowedActionType.FOLLOW)) {
                String expectedReceipt = locale.getValue().get(action);
                String dialogueText = action == AllowedActionType.STAY ? "好，我在这等你。" : "好，我跟上你。";

                // Verified -> compact grey speakerless receipt directly below ARIA's dialogue line.
                DialogueViewState verifiedState = new DialogueViewState();
                verifiedState.onSessionChanged(DEFAULT_SESSION);
                verifiedState.onReplyReceived(
                        actionReply("req-v-" + action, "ok", "Aria", dialogueText, "java_live", true, action.name()));
                assertEquals(1, verifiedState.getEntries().size());
                assertEquals(EntryRole.ARIA, verifiedState.getEntries().get(0).role());
                assertEquals(action, verifiedState.getEntries().get(0).verifiedAction());

                AriaDialogueScreen verifiedScreen = new AriaDialogueScreen(
                        verifiedState, new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION),
                        DialogueOpenOrigin.KEYBOARD, () -> null,
                        () -> presentSnapshot("aria", "Aria"), s -> {}, null);
                initScreen(verifiedScreen, font, 1280, 720);
                RecordingGuiGraphics gg = renderWithoutWidgets(verifiedScreen);

                DrawnText dialogueDraw = singleDrawnText(gg, dialogueText);
                DrawnText receiptDraw = singleDrawnText(gg, expectedReceipt);
                assertEquals(0xFF8E9BAE, receiptDraw.color());
                assertFalse(receiptDraw.dropShadow());
                assertFalse(receiptDraw.text().contains("："));
                assertFalse(receiptDraw.text().contains(":"));
                assertFalse(receiptDraw.text().contains("[系统]"));
                assertEquals(dialogueDraw.y() + lineHeight, receiptDraw.y(),
                        "Receipt must sit directly below ARIA's dialogue line");
                assertTrue(gg.drawnTexts.stream().noneMatch(
                                t -> t.scissored() && t.y() > dialogueDraw.y() && t.y() < receiptDraw.y()),
                        "No speaker header or blank text may sit between dialogue and receipt");

                List<?> cached = (List<?>) readField(verifiedScreen, "cachedLines");
                Object receiptLine = cached.get(cached.size() - 1);
                assertEquals(expectedReceipt, readField(receiptLine, "text"));
                assertEquals(Boolean.FALSE, readField(receiptLine, "isHeader"));
                assertEquals(Boolean.TRUE, readField(receiptLine, "compact"));

                // Unverified -> no receipt rendered.
                DialogueViewState unverifiedState = new DialogueViewState();
                unverifiedState.onSessionChanged(DEFAULT_SESSION);
                unverifiedState.onReplyReceived(
                        actionReply("req-u-" + action, "ok", "Aria", dialogueText, "java_live", false, action.name()));
                assertNull(unverifiedState.getEntries().get(0).verifiedAction());

                AriaDialogueScreen unverifiedScreen = new AriaDialogueScreen(
                        unverifiedState, new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION),
                        DialogueOpenOrigin.KEYBOARD, () -> null,
                        () -> presentSnapshot("aria", "Aria"), s -> {}, null);
                initScreen(unverifiedScreen, font, 1280, 720);
                RecordingGuiGraphics unverifiedGg = renderWithoutWidgets(unverifiedScreen);
                assertEquals(1, unverifiedGg.drawnTexts.stream().filter(t -> t.text().equals(dialogueText)).count());
                assertTrue(unverifiedGg.drawnTexts.stream().noneMatch(t -> t.text().equals(expectedReceipt)),
                        "Unverified java_live reply must not render receipt: " + expectedReceipt);
                assertTrue(unverifiedGg.drawnTexts.stream()
                                .noneMatch(t -> t.scissored() && t.color() == 0xFF8E9BAE),
                        "Unverified java_live reply must not render any grey receipt line");
            }
        }
    }

    // --- Helpers ---

    private static int expectedNext(int current, int[] sortedAllowed) {
        for (int step : sortedAllowed) {
            if (step > current) {
                return step;
            }
        }
        return sortedAllowed[0];
    }

    private static String readHintText(EditBox box) throws Exception {
        Component hint = (Component) readField(box, "hint");
        assertNotNull(hint, "EditBox.hint must be non-null");
        return hint.getString();
    }

    private static Object readStaticField(Class<?> owner, String name) throws Exception {
        Field f = owner.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(null);
    }

    private static List<Path> listCompiledClassFamily(String simpleName) throws Exception {
        Path dir = resolveMainClassesRoot().resolve("client/dialogue");
        try (Stream<Path> stream = Files.list(dir)) {
            List<Path> matches = stream.filter(p -> {
                        String fn = p.getFileName().toString();
                        return fn.equals(simpleName + ".class")
                                || (fn.startsWith(simpleName + "$") && fn.endsWith(".class"));
                    })
                    .sorted()
                    .toList();
            assertFalse(matches.isEmpty(), "Missing compiled classes for " + simpleName);
            return matches;
        }
    }

    private static void assertLabelsFit(Button button, Font font, String ctx, List<String> labels) {
        assertTrue(button.getHeight() >= 14, ctx + " height " + button.getHeight() + " < 14");
        for (String label : labels) {
            int required = font.width(label) + 4;
            assertTrue(button.getWidth() >= required,
                    ctx + " label '" + label + "' needs " + required + "px > button width " + button.getWidth());
        }
    }

    private static void assertNoUnloadedReads(PinStubLevel level) {
        for (BlockPos read : level.blockStateReads) {
            assertTrue(level.isLoaded(read), "getBlockState called on unloaded BlockPos: " + read);
        }
    }

    private static DrawnText singleDrawnText(RecordingGuiGraphics gg, String exact) {
        List<DrawnText> hits = gg.drawnTexts.stream()
                .filter(t -> t.scissored() && t.text().equals(exact))
                .toList();
        assertEquals(1, hits.size(), "Expected single scissored text: " + exact);
        return hits.get(0);
    }

    @SuppressWarnings("unchecked")
    private static AriaCompanionEntity createAliveCompanion(Level level, Vec3 pos) throws Exception {
        AriaCompanionEntity companion = allocateWithoutConstructor(AriaCompanionEntity.class);
        EntityDataAccessor<Float> healthId =
                (EntityDataAccessor<Float>) readStaticField(LivingEntity.class, "DATA_HEALTH_ID");
        SynchedEntityData.DataItem<?>[] items = new SynchedEntityData.DataItem<?>[healthId.id() + 1];
        items[healthId.id()] = new SynchedEntityData.DataItem<>(healthId, 20.0F);
        Constructor<SynchedEntityData> ctor = SynchedEntityData.class.getDeclaredConstructor(
                SyncedDataHolder.class, SynchedEntityData.DataItem[].class);
        ctor.setAccessible(true);
        setEntityField(companion, "entityData", ctor.newInstance(companion, items));
        setEntityField(companion, "level", level);
        setEntityField(companion, "position", pos);
        setEntityField(companion, "bb", new AABB(pos.x - 0.3, pos.y, pos.z - 0.3, pos.x + 0.3, pos.y + 1.8, pos.z + 0.3));
        assertTrue(companion.isAlive(), "Stub AriaCompanionEntity must be alive");
        assertTrue(companion.isPickable(), "Stub AriaCompanionEntity must be pickable");
        assertFalse(companion.isSpectator(), "Stub AriaCompanionEntity must not be spectator");
        return companion;
    }

    private static final class RaycastPartEntity extends PartEntity<Entity> {
        Level stubLevel;
        Entity parent;

        private RaycastPartEntity() {
            super(null);
        }

        static RaycastPartEntity create(Level level, Entity parent, AABB box) throws Exception {
            RaycastPartEntity part = allocateWithoutConstructor(RaycastPartEntity.class);
            part.stubLevel = level;
            part.parent = parent;
            setEntityField(part, "bb", box);
            return part;
        }

        @Override public Entity getParent() { return this.parent; }
        @Override public Level level() { return this.stubLevel; }
        @Override public boolean isAlive() { return true; }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isPickable() { return true; }
        @Override public float getPickRadius() { return 0.0F; }
        @Override public boolean isInvisible() { return false; }
        @Override public boolean isInvisibleTo(Player player) { return false; }
        @Override public Component getCustomName() { throw new AssertionError("Must never read getCustomName"); }
        @Override public CompoundTag getPersistentData() { throw new AssertionError("Must never read NBT"); }
        @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {}
        @Override protected void readAdditionalSaveData(CompoundTag tag) {}
        @Override protected void addAdditionalSaveData(CompoundTag tag) {}
    }
}
