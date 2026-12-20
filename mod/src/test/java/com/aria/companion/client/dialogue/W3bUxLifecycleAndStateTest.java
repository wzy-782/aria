package com.aria.companion.client.dialogue;

import static com.aria.companion.client.dialogue.W3UxCameraAndLifecycleTest.*;
import static com.aria.companion.client.dialogue.W3UxDialogueBehaviorAndIsolationTest.MutableCloudConfigPort;
import static com.aria.companion.client.dialogue.W3UxDialogueLayoutTest.*;
import static com.aria.companion.client.dialogue.W3bUxPinningAndHudTest.renderWithoutWidgets;
import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.client.dialogue.DialogueViewState.OnboardingState;
import com.aria.companion.client.dialogue.DialogueViewState.SubmitOutcome;
import com.aria.companion.game.ActiveCompanionRegistry;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueActionPort;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.SessionContext;
import com.mojang.blaze3d.platform.InputConstants;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Wave 3B Track 3 UX headless regression tests covering ambient HUD observations, mood fallback,
 * {@link DialogueActionPort#setDialogueFocused} lifecycle, character-scoped UI state,
 * {@code companion_separated} handling, P2 #2 stale-401-after-reconfig recovery, and
 * {@link UxClientHooks} snapshot/session-ordering invariants (zero OpenGL, zero real keys, zero network).
 */
class W3bUxLifecycleAndStateTest {

    private static final String KEY_A = "sk-test-key-alpha-1111111111";
    private static final String KEY_B = "sk-test-key-bravo-2222222222";
    private static final SessionContext SESSION_ONE =
            new SessionContext("sess-w3b-1", "save-w3b-1", OWNER_UUID.toString());
    private static final SessionContext SESSION_TWO =
            new SessionContext("sess-w3b-2", "save-w3b-2", OWNER_UUID.toString());
    private static final PinnedCrosshairTarget SAMPLE_PIN = new PinnedCrosshairTarget(
            PerceivedObjectKind.BLOCK, "minecraft:diamond_ore", "钻石矿石", "minecraft",
            1.5, 64.5, 2.5, true, 3.0, 100L, "");

    private Language originalLanguage;
    private Minecraft originalMinecraft;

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

    // --- 4a. Ambient HUD observations ---

    @Test
    void ambientObservationMarshallingDeliveryDedupMuteExpiryAndRedaction() throws Exception {
        // Bytecode check: UxClientHooks (and nested classes) never reference sendChat or sendCommand.
        Path classDir = resolveMainClassesRoot().resolve("client/dialogue");
        try (Stream<Path> stream = Files.list(classDir)) {
            List<Path> hookClasses = stream.filter(p -> {
                        String fn = p.getFileName().toString();
                        return fn.equals("UxClientHooks.class") || (fn.startsWith("UxClientHooks$") && fn.endsWith(".class"));
                    })
                    .toList();
            assertFalse(hookClasses.isEmpty());
            for (Path cls : hookClasses) {
                for (String utf8 : extractConstantPoolUtf8(Files.readAllBytes(cls))) {
                    assertFalse(utf8.contains("sendChat"), cls.getFileName() + " references sendChat: " + utf8);
                    assertFalse(utf8.contains("sendCommand"), cls.getFileName() + " references sendCommand: " + utf8);
                }
            }
        }

        // Pure-Java state checks: null/ended session, expiry boundary, blank/§a, redaction, dedup + 128-cap, no notify/entry.
        AtomicLong clock = new AtomicLong(10_000L);
        DialogueViewState state = new DialogueViewState(new OverheadBubbleState(clock::get), 80, clock::get);
        AtomicInteger notifyCount = new AtomicInteger();
        state.setChangeListener(notifyCount::incrementAndGet);

        assertTrue(state.acceptAmbientObservation(obs("obs-0", "前方有亮光", 10_000L, 20_000L)).isEmpty()); // null session
        state.onSessionChanged(SESSION_ONE);
        notifyCount.set(0);

        assertTrue(state.acceptAmbientObservation(null).isEmpty());
        for (String blank : new String[] {null, "", "   ", "§a", "§", "obs-999"}) {
            assertTrue(state.acceptAmbientObservation(obs("obs-b-" + blank, blank, 10_000L, 20_000L)).isEmpty());
        }

        // now == expiresAtMs accepted; now == expiresAtMs + 1 rejected.
        clock.set(20_000L);
        assertEquals(Optional.of("刚好到期"), state.acceptAmbientObservation(obs("obs-eq", "刚好到期", 10_000L, 20_000L)));
        clock.set(20_001L);
        assertTrue(state.acceptAmbientObservation(obs("obs-late", "已过期", 10_000L, 20_000L)).isEmpty());

        // § / secret / internal-ID redaction (kept <= 96 chars for PendingCompanionObservation compact ctor).
        String dirty = "§e注意 sk-abc§adef123456 obs-1 req-2 ev-3 act-local-4 cid_77 路边";
        String clean = state.acceptAmbientObservation(obs("cid_77", dirty, 20_000L, 30_000L)).orElseThrow();
        for (String bad : List.of("§", "def123456", "obs-1", "req-2", "ev-3", "act-local-4", "cid_77")) {
            assertFalse(clean.contains(bad), "Ambient text leaked " + bad + ": " + clean);
        }
        assertTrue(clean.contains("注意") && clean.contains("[REDACTED]") && clean.contains("路边"));

        // Empty observationId is accepted and not deduped.
        assertEquals(Optional.of("无编号"), state.acceptAmbientObservation(obs("", "无编号", 20_000L, 30_000L)));
        assertEquals(Optional.of("无编号"), state.acceptAmbientObservation(obs("   ", "无编号", 20_000L, 30_000L)));

        // Dedup + 128-cap eviction (fresh state so exact count is 128).
        DialogueViewState capState = new DialogueViewState(new OverheadBubbleState(clock::get), 80, clock::get);
        capState.onSessionChanged(SESSION_ONE);
        for (int i = 0; i < 128; i++) {
            assertTrue(capState.acceptAmbientObservation(obs("id-" + i, "提示" + i, 20_000L, 30_000L)).isPresent());
        }
        assertTrue(capState.acceptAmbientObservation(obs("id-0", "提示0", 20_000L, 30_000L)).isEmpty());
        assertTrue(capState.acceptAmbientObservation(obs("id-127", "提示127", 20_000L, 30_000L)).isEmpty());
        // Adding 129th evicts id-0 while keeping id-1.
        assertTrue(capState.acceptAmbientObservation(obs("id-128", "提示128", 20_000L, 30_000L)).isPresent());
        assertTrue(capState.acceptAmbientObservation(obs("id-1", "提示1", 20_000L, 30_000L)).isEmpty());
        assertTrue(capState.acceptAmbientObservation(obs("id-0", "提示0", 20_000L, 30_000L)).isPresent());

        // Zero dialogue entries added and zero notifyChanged calls.
        assertTrue(state.getEntries().isEmpty());
        assertEquals(0, notifyCount.get());

        // Ended session rejects.
        state.onSessionChanged(null);
        assertTrue(state.acceptAmbientObservation(obs("obs-end", "结束后", 20_000L, 30_000L)).isEmpty());

        // Off-thread marshalling, single delivery via StubLocalPlayer.displayClientMessage(msg, false) AND test sink.
        StubClientLevel level = StubClientLevel.create(Level.OVERWORLD);
        StubLocalPlayer player = StubLocalPlayer.create(OWNER_UUID, level, true, false);
        StubMinecraft mc = StubMinecraft.create(player, level);
        setMinecraftInstance(mc);
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        UxClientHooks.bindActionPort(port);
        DialogueUiCallback cb = UxClientHooks.getUiCallback();
        cb.onSessionChanged(SESSION_ONE);
        int scansBefore = level.entityScanCount;

        AtomicInteger sharedNotifies = new AtomicInteger();
        UxClientHooks.getViewState().setChangeListener(sharedNotifies::incrementAndGet);
        long now = System.currentTimeMillis();
        mc.sameThread = false;
        cb.onAmbientObservation(obs("live-1", "Aria 停下看向左侧。", now, now + 60_000L));
        cb.onAmbientObservation(obs("live-1", "Aria 停下看向左侧。", now, now + 60_000L));
        assertTrue(player.displayedMessages.isEmpty(), "Must marshal off-thread");
        assertEquals(2, mc.queuedTasks.size());
        drain(mc);

        assertEquals(1, player.displayedMessages.size());
        StubLocalPlayer.DisplayedMessage dm = player.displayedMessages.get(0);
        assertFalse(dm.actionBar());
        assertEquals("Aria 停下看向左侧。", dm.message().getString());
        assertEquals(TextColor.fromLegacyFormat(ChatFormatting.GRAY), dm.message().getStyle().getColor());
        assertTrue(UxClientHooks.getViewState().getEntries().isEmpty());
        assertEquals(0, sharedNotifies.get());
        assertEquals(scansBefore, level.entityScanCount, "Ambient callback must be O(1) with zero entity scan");

        // Test sink intercepts without calling displayClientMessage.
        List<Component> sink = new ArrayList<>();
        UxClientHooks.setAmbientMessageSinkForTesting(sink::add);
        cb.onAmbientObservation(obs("live-2", "风变冷了。", now, now + 60_000L));
        assertEquals(1, sink.size());
        assertEquals("风变冷了。", sink.get(0).getString());
        assertEquals(TextColor.fromLegacyFormat(ChatFormatting.GRAY), sink.get(0).getStyle().getColor());
        assertEquals(1, player.displayedMessages.size());

        // Mute via VIEW_STATE (no port) and via external actionPort.isSilentMode().
        port.silentMode = true;
        cb.onAmbientObservation(obs("live-muted-ext", "不应显示1", now, now + 60_000L));
        assertEquals(1, sink.size());
        assertTrue(UxClientHooks.getViewState().isSilentMode());

        UxClientHooks.bindActionPort(null);
        UxClientHooks.getViewState().syncSilentMode(true);
        cb.onAmbientObservation(obs("live-muted-vs", "不应显示2", now, now + 60_000L));
        assertEquals(1, sink.size());
    }

    @Test
    void ambientObservationStaleSessionGuardsAndQueuedSessionStart() throws Exception {
        StubClientLevel level = StubClientLevel.create(Level.OVERWORLD);
        StubLocalPlayer player = StubLocalPlayer.create(OWNER_UUID, level, true, false);
        StubMinecraft mc = StubMinecraft.create(player, level);
        setMinecraftInstance(mc);
        List<Component> sink = new ArrayList<>();
        UxClientHooks.setAmbientMessageSinkForTesting(sink::add);
        DialogueUiCallback cb = UxClientHooks.getUiCallback();
        DialogueViewState shared = UxClientHooks.getViewState();
        long now = System.currentTimeMillis();

        // 1. Queued S1 -> S2 drops S1's observation.
        cb.onSessionChanged(SESSION_ONE);
        mc.sameThread = false;
        cb.onAmbientObservation(obs("s1-to-s2", "旧存档提示", now, now + 60_000L));
        cb.onSessionChanged(SESSION_TWO);
        drain(mc);
        assertTrue(sink.isEmpty());
        assertEquals(Optional.of(SESSION_TWO), shared.getCurrentSession());

        // 2. Queued S2 -> logout drops S2's observation.
        mc.sameThread = false;
        cb.onAmbientObservation(obs("s2-to-out", "登出前提示", now, now + 60_000L));
        UxClientHooks.onClientLoggingOut(null);
        drain(mc);
        assertTrue(sink.isEmpty());
        assertTrue(shared.isSessionEnded());

        // 3. Direct S1 -> null -> S1 (ABA) drops queued observation from first S1.
        cb.onSessionChanged(SESSION_ONE);
        mc.sameThread = false;
        cb.onAmbientObservation(obs("aba-1", "ABA旧提示", now, now + 60_000L));
        mc.sameThread = true;
        shared.onSessionChanged(null);
        shared.onSessionChanged(SESSION_ONE);
        drain(mc);
        assertTrue(sink.isEmpty());

        // 4. Queued cb.onSessionChanged(S1) followed by queued cb.onAmbientObservation delivers once.
        UxClientHooks.onClientLoggingOut(null);
        mc.sameThread = false;
        cb.onSessionChanged(SESSION_ONE);
        cb.onAmbientObservation(obs("fresh-1", "新会话提示", now, now + 60_000L));
        drain(mc);
        assertEquals(1, sink.size());
        assertEquals("新会话提示", sink.get(0).getString());
    }

    // --- 4b. Mood callback ---

    @Test
    void moodChangedMarshallingStaleRejectionAndStatusFallback() throws Exception {
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Language.inject(mapLanguage(zh));
        Font font = createHeadlessFont();
        StubClientLevel level = StubClientLevel.create(Level.OVERWORLD);
        StubLocalPlayer player = StubLocalPlayer.create(OWNER_UUID, level, true, false);
        StubMinecraft mc = StubMinecraft.create(player, level);
        setMinecraftInstance(mc);
        DialogueUiCallback cb = UxClientHooks.getUiCallback();
        DialogueViewState shared = UxClientHooks.getViewState();

        // Null/ended session and null mood rejected.
        cb.onMoodChanged(CompanionMood.CURIOUS, "RAW_REASON_SECRET");
        assertTrue(shared.getCallbackMood().isEmpty());
        cb.onSessionChanged(SESSION_ONE);
        cb.onMoodChanged(null, "RAW_REASON_SECRET");
        assertTrue(shared.getCallbackMood().isEmpty());

        // Off-thread marshalling.
        mc.sameThread = false;
        cb.onMoodChanged(CompanionMood.CURIOUS, "RAW_REASON_SECRET");
        assertTrue(shared.getCallbackMood().isEmpty());
        drain(mc);
        assertEquals(Optional.of(CompanionMood.CURIOUS), shared.getCallbackMood());

        // Stale queued mood dropped on S1 -> S2.
        mc.sameThread = false;
        cb.onMoodChanged(CompanionMood.ALERT, "RAW_REASON_SECRET");
        cb.onSessionChanged(SESSION_TWO);
        drain(mc);
        assertTrue(shared.getCallbackMood().isEmpty());

        // Synced entity mood is authoritative; fallback when null/unknown; absent stays status_absent.
        CompanionHudSnapshot syncedHappy = new CompanionHudSnapshot(
                true, COMPANION_UUID, "aria", "Aria", 20F, 20F, "follow", "happy", false);
        CompanionHudSnapshot nullMood = new CompanionHudSnapshot(
                true, COMPANION_UUID, "aria", "Aria", 20F, 20F, "follow", null, false);
        CompanionHudSnapshot unknownMood = new CompanionHudSnapshot(
                true, COMPANION_UUID, "aria", "Aria", 20F, 20F, "follow", "mystic_unknown", false);
        assertTrue(AriaDialogueScreen.formatCompanionStatusText(syncedHappy, CompanionMood.WORRIED)
                .contains(zh.get("screen.aria.dialogue.mood_happy")));
        assertFalse(AriaDialogueScreen.formatCompanionStatusText(syncedHappy, CompanionMood.WORRIED)
                .contains(zh.get("screen.aria.dialogue.mood_worried")));
        assertTrue(AriaDialogueScreen.formatCompanionStatusText(nullMood, CompanionMood.WORRIED)
                .contains(zh.get("screen.aria.dialogue.mood_worried")));
        assertTrue(AriaDialogueScreen.formatCompanionStatusText(unknownMood, CompanionMood.FOCUSED)
                .contains(zh.get("screen.aria.dialogue.mood_focused")));
        assertEquals(
                zh.get("screen.aria.dialogue.status_absent"),
                AriaDialogueScreen.formatCompanionStatusText(CompanionHudSnapshot.absentDefault(), CompanionMood.HAPPY));

        // Raw reason is never displayed or added to entries/statusNotice.
        cb.onMoodChanged(CompanionMood.WORRIED, "RAW_REASON_SECRET");
        AriaDialogueScreen screen = new AriaDialogueScreen(
                shared, new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_TWO),
                DialogueOpenOrigin.KEYBOARD, () -> null, () -> nullMood, s -> {}, null);
        initScreen(screen, font, 640, 360);
        RecordingGuiGraphics gg = renderWithoutWidgets(screen);
        assertTrue(gg.drawnTexts.stream().anyMatch(t -> t.text().contains(zh.get("screen.aria.dialogue.mood_worried"))));
        assertTrue(gg.drawnTexts.stream().noneMatch(t -> t.text().contains("RAW_REASON_SECRET")));
        assertTrue(shared.getEntries().isEmpty());
        assertFalse(shared.getStatusNotice().contains("RAW_REASON_SECRET"));
    }

    // --- 4c. setDialogueFocused lifecycle ---

    @Test
    void dialogueFocusLifecycleSettingsTransitionsAndCleanup() throws Exception {
        Font font = createHeadlessFont();
        StubClientLevel ow = StubClientLevel.create(Level.OVERWORLD);
        StubClientLevel nether = StubClientLevel.create(Level.NETHER);
        StubLocalPlayer player = StubLocalPlayer.create(OWNER_UUID, ow, true, false);
        StubMinecraft mc = StubMinecraft.create(player, ow);
        setMinecraftInstance(mc);

        // Default method on DialogueActionPort is a safe no-op.
        DialogueActionPort minimal = new DialogueActionPort() {
            @Override public String sendMessage(String t, boolean d) { return null; }
            @Override public boolean cancelActiveRequest() { return false; }
            @Override public boolean issueLocalControl(AllowedActionType a) { return false; }
            @Override public void setSilentMode(boolean s) {}
            @Override public boolean isSilentMode() { return false; }
            @Override public boolean summonOrCallCompanion() { return false; }
            @Override public ConnectionState getConnectionState() { return ConnectionState.OFFLINE; }
            @Override public Optional<SessionContext> getActiveSession() { return Optional.empty(); }
        };
        assertDoesNotThrow(() -> minimal.setDialogueFocused(true));

        // KEYBOARD never calls setDialogueFocused.
        DialogueViewState kbState = new DialogueViewState();
        kbState.onSessionChanged(SESSION_ONE);
        FakeActionPort kbPort = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        AriaDialogueScreen kb = new AriaDialogueScreen(
                kbState, kbPort, DialogueOpenOrigin.KEYBOARD, () -> null,
                () -> presentSnapshot("aria", "Aria"), s -> {}, null);
        initScreen(kb, font, 640, 360);
        kb.resize(null, 480, 270);
        kb.tick();
        kb.onClose();
        kb.removed();
        assertTrue(kbPort.focusCalls.isEmpty());
        assertFalse(UxClientHooks.isDialogueFocused());

        // IN_PERSON: idempotent on resize/tick, released on close, Esc, and removed().
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        AriaDialogueScreen ip = openInPerson(SESSION_ONE, port, () -> presentSnapshot("aria", "Aria"), font);
        assertEquals(List.of(true), port.focusCalls);
        assertTrue(UxClientHooks.isDialogueFocused());
        ip.resize(null, 480, 270);
        ip.tick();
        assertEquals(List.of(true), port.focusCalls);
        ip.onClose();
        ip.removed();
        assertEquals(List.of(true, false), port.focusCalls);
        assertFalse(UxClientHooks.isDialogueFocused());

        port.focusCalls.clear();
        AriaDialogueScreen esc = openInPerson(SESSION_ONE, port, () -> presentSnapshot("aria", "Aria"), font);
        assertTrue(esc.keyPressed(InputConstants.KEY_ESCAPE, 0, 0));
        assertEquals(List.of(true, false), port.focusCalls);

        port.focusCalls.clear();
        AriaDialogueScreen rem = openInPerson(SESSION_ONE, port, () -> presentSnapshot("aria", "Aria"), font);
        rem.removed();
        assertEquals(List.of(true, false), port.focusCalls);

        // Older screen closing does NOT clobber newer screen's focus.
        FakeActionPort portOld = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        FakeActionPort portNew = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        AriaDialogueScreen older = openInPerson(SESSION_ONE, portOld, () -> presentSnapshot("aria", "Aria"), font);
        AriaDialogueScreen newer = openInPerson(SESSION_ONE, portNew, () -> presentSnapshot("aria", "Aria"), font);
        assertEquals(List.of(true, false), portOld.focusCalls);
        assertEquals(List.of(true), portNew.focusCalls);
        older.onClose();
        older.removed();
        assertEquals(List.of(true), portNew.focusCalls);
        assertTrue(UxClientHooks.isDialogueFocused());
        newer.onClose();
        assertEquals(List.of(true, false), portNew.focusCalls);

        // Same-port older screen closing also does NOT clobber newer screen's focus.
        FakeActionPort portSame = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        AriaDialogueScreen olderSame = openInPerson(SESSION_ONE, portSame, () -> presentSnapshot("aria", "Aria"), font);
        AriaDialogueScreen newerSame = openInPerson(SESSION_ONE, portSame, () -> presentSnapshot("aria", "Aria"), font);
        olderSame.onClose();
        olderSame.removed();
        assertTrue(UxClientHooks.isDialogueFocused());
        assertFalse(portSame.focusCalls.contains(false), "Older screen must not emit false on shared port");
        newerSame.onClose();
        assertFalse(UxClientHooks.isDialogueFocused());

        // Settings roundtrip: restores iff still eligible.
        assertSettingsFocusOutcome("eligible", font, mc, ow, player, true, (st, p, snap, settings) -> {});
        assertSettingsFocusOutcome("dim-change", font, mc, ow, player, false, (st, p, snap, settings) ->
                UxClientHooks.onClientPlayerClone(new ClientPlayerNetworkEvent.Clone(
                        null, StubLocalPlayer.create(OWNER_UUID, ow, true, false),
                        StubLocalPlayer.create(OWNER_UUID, nether, true, false), null)));
        assertSettingsFocusOutcome("death", font, mc, ow, player, false, (st, p, snap, settings) -> {
            player.alive = false;
            UxClientHooks.onClientTick(null);
            player.alive = true;
        });
        assertSettingsFocusOutcome("char-switch", font, mc, ow, player, false, (st, p, snap, settings) -> {
            snap.set(presentSnapshot("ember", "Ember"));
            st.setActiveCompanionId("ember");
        });
        assertSettingsFocusOutcome("session-change", font, mc, ow, player, false, (st, p, snap, settings) -> {
            p.session = SESSION_TWO;
            st.onSessionChanged(SESSION_TWO);
        });
        assertSettingsFocusOutcome("session-aba", font, mc, ow, player, false, (st, p, snap, settings) -> {
            st.onSessionChanged(null);
            st.onSessionChanged(SESSION_ONE);
        });
        assertSettingsFocusOutcome("absent", font, mc, ow, player, false, (st, p, snap, settings) ->
                snap.set(CompanionHudSnapshot.absentDefault()));
        assertSettingsFocusOutcome("busy", font, mc, ow, player, false, (st, p, snap, settings) ->
                snap.set(new CompanionHudSnapshot(true, COMPANION_UUID, "aria", "Aria", 20F, 20F, "follow", "alert", true)));

        // Abandoned settings (removed() without onClose()) prevents restore.
        {
            FakeActionPort p = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
            AriaDialogueScreen s = openInPerson(SESSION_ONE, p, () -> presentSnapshot("aria", "Aria"), font);
            findButtonByKey(s, "screen.aria.dialogue.settings").onPress();
            s.removed();
            AriaSettingsScreen settings = new AriaSettingsScreen(s, null);
            initScreen(settings, font, 640, 360);
            settings.removed();
            initScreen(s, font, 640, 360);
            assertEquals(List.of(true, false), p.focusCalls);
            assertFalse(UxClientHooks.isDialogueFocused());
        }

        // onLevelUnload (server no-op, client releases).
        port.focusCalls.clear();
        openInPerson(SESSION_ONE, port, () -> presentSnapshot("aria", "Aria"), font);
        UxClientHooks.onLevelUnload(new LevelEvent.Unload(levelAccessorProxy(false)));
        assertTrue(UxClientHooks.isDialogueFocused());
        UxClientHooks.onLevelUnload(new LevelEvent.Unload(levelAccessorProxy(true)));
        assertEquals(List.of(true, false), port.focusCalls);
        assertFalse(UxClientHooks.isDialogueFocused());

        // onClientPlayerClone (same-dim alive retains; dim-change / dead / null releases).
        port.focusCalls.clear();
        openInPerson(SESSION_ONE, port, () -> presentSnapshot("aria", "Aria"), font);
        UxClientHooks.onClientPlayerClone(new ClientPlayerNetworkEvent.Clone(
                null, StubLocalPlayer.create(OWNER_UUID, ow, true, false),
                StubLocalPlayer.create(OWNER_UUID, ow, true, false), null));
        assertTrue(UxClientHooks.isDialogueFocused());
        UxClientHooks.onClientPlayerClone(new ClientPlayerNetworkEvent.Clone(
                null, StubLocalPlayer.create(OWNER_UUID, ow, false, true),
                StubLocalPlayer.create(OWNER_UUID, ow, true, false), null));
        assertFalse(UxClientHooks.isDialogueFocused());
        openInPerson(SESSION_ONE, port, () -> presentSnapshot("aria", "Aria"), font);
        UxClientHooks.onClientPlayerClone(new ClientPlayerNetworkEvent.Clone(
                null, StubLocalPlayer.create(OWNER_UUID, ow, true, false),
                StubLocalPlayer.create(OWNER_UUID, nether, true, false), null));
        assertFalse(UxClientHooks.isDialogueFocused());
        openInPerson(SESSION_ONE, port, () -> presentSnapshot("aria", "Aria"), font);
        UxClientHooks.onClientPlayerClone(null);
        assertFalse(UxClientHooks.isDialogueFocused());

        // onClientTick death & unexpected screen replacement.
        UxClientHooks.onClientTick(null);
        port.focusCalls.clear();
        AriaDialogueScreen tickScreen = openInPerson(SESSION_ONE, port, () -> presentSnapshot("aria", "Aria"), font);
        mc.screen = tickScreen;
        player.alive = false;
        UxClientHooks.onClientTick(null);
        assertEquals(List.of(true, false), port.focusCalls);
        assertFalse(UxClientHooks.isDialogueFocused());
        player.alive = true;
        tickScreen.tick();
        assertEquals(List.of(true, false), port.focusCalls, "Invalidated screen must not re-acquire focus");

        port.focusCalls.clear();
        AriaDialogueScreen replaced = openInPerson(SESSION_ONE, port, () -> presentSnapshot("aria", "Aria"), font);
        mc.screen = new Screen(Component.literal("Other")) {};
        UxClientHooks.onClientTick(null);
        assertEquals(List.of(true, false), port.focusCalls);
        assertFalse(UxClientHooks.isDialogueFocused());
        replaced.onClose();

        // onClientLoggingOut releases focus.
        port.focusCalls.clear();
        openInPerson(SESSION_ONE, port, () -> presentSnapshot("aria", "Aria"), font);
        UxClientHooks.onClientLoggingOut(null);
        assertEquals(List.of(true, false), port.focusCalls);

        // bindActionPort swap releases old port and invalidates screen.
        FakeActionPort portA = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        FakeActionPort portB = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        UxClientHooks.bindActionPort(portA);
        AriaDialogueScreen onA = openInPerson(SESSION_ONE, portA, () -> presentSnapshot("aria", "Aria"), font);
        UxClientHooks.bindActionPort(portB);
        assertEquals(List.of(true, false), portA.focusCalls);
        assertTrue(portB.focusCalls.isEmpty());
        assertFalse(UxClientHooks.isDialogueFocused());
        onA.tick();
        assertEquals(List.of(true, false), portA.focusCalls);

        // Throwing port never traps focus state or crashes UI.
        FakeActionPort throwing = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        throwing.focusThrows = true;
        AriaDialogueScreen throwScreen = assertDoesNotThrow(
                () -> openInPerson(SESSION_ONE, throwing, () -> presentSnapshot("aria", "Aria"), font));
        assertDoesNotThrow(throwScreen::onClose);
        assertFalse(UxClientHooks.isDialogueFocused());
        assertEquals(List.of(true, false), throwing.focusCalls);
    }

    // --- 4d. Character scope ---

    @Test
    void characterScopeIsolationTransientAbsenceAndRegistrySwitches() throws Exception {
        Font font = createHeadlessFont();
        AtomicLong clock = new AtomicLong(1_000L);
        DialogueViewState state = new DialogueViewState(new OverheadBubbleState(clock::get), 80, clock::get);
        state.onSessionChanged(SESSION_ONE);
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        state.syncFromActionPort(port);

        // Initial bind from null preserves pre-populated entries (and reply.speaker never switches scope).
        state.onReplyReceived(makeReply(SESSION_ONE, "r-init", "ok", "Ember", "初始消息", null, "java_live"));
        assertNull(state.getActiveCompanionId());
        assertFalse(state.setActiveCompanionId("aria"));
        assertEquals("aria", state.getActiveCompanionId());
        assertEquals(1, state.getEntries().size());
        state.onReplyReceived(makeReply(SESSION_ONE, "r-spk", "ok", "Ember", "我是 Ember", null, "java_live"));
        assertEquals("aria", state.getActiveCompanionId(), "reply.speaker must never trigger character switch");

        // Populate Aria scope: ambient ID, mood, pin, runtimeCloudDegraded, and in-flight request.
        assertTrue(state.acceptAmbientObservation(obs("shared-obs", "看到村庄", 1_000L, 9_000L)).isPresent());
        state.onMoodChanged(CompanionMood.HAPPY, "r");
        state.setPinnedTarget(SAMPLE_PIN, "minecraft:overworld");
        state.setDraftInput("先问一个");
        assertEquals(SubmitOutcome.SENT, state.submitDraft(port, false));
        state.onError(state.getActiveRequestId(), "auth_failed", "401");
        assertEquals(ConnectionState.DEGRADED, state.getConnectionState());
        state.setDraftInput("进行中的问题");
        assertEquals(SubmitOutcome.SENT, state.submitDraft(port, false));
        String ariaInFlight = state.getActiveRequestId();
        int ariaEntryCount = state.getEntries().size();

        // Switch aria -> ember: isolated history, seenAmbientIds, callbackMood; clears pin; fences req; keeps degraded.
        assertTrue(state.setActiveCompanionId("ember"));
        assertTrue(state.getEntries().isEmpty());
        assertTrue(state.getCallbackMood().isEmpty());
        assertTrue(state.getPinnedTarget().isEmpty());
        assertFalse(state.isPending());
        assertTrue(state.acceptAmbientObservation(obs("shared-obs", "看到村庄", 1_000L, 9_000L)).isPresent());
        state.onMoodChanged(CompanionMood.ALERT, "r");
        state.onReplyReceived(makeReply(SESSION_ONE, ariaInFlight, "ok", "Aria", "迟到的回复", null, "java_live"));
        assertTrue(state.getEntries().isEmpty(), "In-flight Aria reply must be fenced");
        state.syncFromCloudPort(ConnectionState.CONNECTED_LIVE);
        assertEquals(ConnectionState.DEGRADED, state.getConnectionState(), "runtimeCloudDegraded is session-wide");
        state.onReplyReceived(makeReply(SESSION_ONE, "r-ember", "ok", "Ember", "Ember 的记录", null, "degraded"));

        // Transient absent("ember") and absentDefault() in AriaDialogueScreen do NOT wipe Ember or speaker name.
        AtomicReference<CompanionHudSnapshot> snap = new AtomicReference<>(presentSnapshot("ember", "Ember"));
        AriaDialogueScreen screen = new AriaDialogueScreen(
                state, port, DialogueOpenOrigin.KEYBOARD, () -> null, snap::get, s -> {}, null);
        initScreen(screen, font, 640, 360);
        snap.set(CompanionHudSnapshot.absent("ember", "Ember"));
        screen.tick();
        assertEquals("ember", state.getActiveCompanionId());
        assertEquals("Ember", state.getActiveSpeakerName());
        assertEquals(1, state.getEntries().size());
        snap.set(CompanionHudSnapshot.absentDefault());
        screen.tick();
        assertEquals("ember", state.getActiveCompanionId());
        assertEquals("Ember", state.getActiveSpeakerName());
        assertEquals(1, state.getEntries().size());

        // Switch ember -> aria restores Aria history/seenAmbientIds/mood, NOT pin, and rebuilds screen history.
        snap.set(presentSnapshot("aria", "Aria"));
        screen.tick();
        assertEquals("aria", state.getActiveCompanionId());
        assertEquals(ariaEntryCount, state.getEntries().size());
        assertEquals(Optional.of(CompanionMood.HAPPY), state.getCallbackMood());
        assertTrue(state.acceptAmbientObservation(obs("shared-obs", "看到村庄", 1_000L, 9_000L)).isEmpty());
        assertTrue(state.getPinnedTarget().isEmpty());
        assertTrue(String.join("", screen.getCachedLineTexts()).contains("初始消息"));
        screen.onClose();

        // onSessionChanged resets all companion scopes and activeCompanionId.
        state.onSessionChanged(SESSION_TWO);
        assertNull(state.getActiveCompanionId());
        assertTrue(state.getEntries().isEmpty());
        assertTrue(state.getCallbackMood().isEmpty());
        state.setActiveCompanionId("ember");
        assertTrue(state.getEntries().isEmpty());

        // Unpopulated ActiveCompanionRegistry does NOT wipe Ember on transient absence.
        CompanionClientSync sync = new CompanionClientSync();
        assertEquals("ember", sync.resolveAuthoritativeCompanionId(presentSnapshot("ember", "Ember"), SESSION_ONE, null));
        assertNull(sync.resolveAuthoritativeCompanionId(CompanionHudSnapshot.absentDefault(), SESSION_ONE, "ember"));

        // ActiveCompanionRegistry aria -> ember -> aria while absent via UxClientHooks.refreshCompanionSnapshot.
        StubClientLevel level = StubClientLevel.create(Level.OVERWORLD);
        StubLocalPlayer player = StubLocalPlayer.create(OWNER_UUID, level, true, false);
        StubMinecraft mc = StubMinecraft.create(player, level);
        setMinecraftInstance(mc);
        DialogueViewState shared = UxClientHooks.getViewState();
        UxClientHooks.getUiCallback().onSessionChanged(SESSION_ONE);
        assertEquals("aria", shared.getActiveCompanionId());
        shared.onReplyReceived(makeReply(SESSION_ONE, "ra", "ok", "Aria", "A-msg", null, "java_live"));

        ActiveCompanionRegistry.put(SESSION_ONE.saveId(), OWNER_UUID, PlanningCompanionId.EMBER);
        UxClientHooks.refreshCompanionSnapshot();
        assertEquals("ember", shared.getActiveCompanionId());
        assertTrue(shared.getEntries().isEmpty());
        shared.onReplyReceived(makeReply(SESSION_ONE, "re", "ok", "Ember", "E-msg", null, "java_live"));

        ActiveCompanionRegistry.put(SESSION_ONE.saveId(), OWNER_UUID, PlanningCompanionId.ARIA);
        UxClientHooks.refreshCompanionSnapshot();
        assertEquals("aria", shared.getActiveCompanionId());
        assertEquals("A-msg", shared.getEntries().get(0).text());
    }

    // --- 4e. Independent falsifying regression tests for UxClientHooks ordering ---

    @Test
    void callbackRegistrySwitchWhileDialogueOrSettingsOpenDoesNotBounceBackOrStick() throws Exception {
        Font font = createHeadlessFont();
        StubClientLevel level = StubClientLevel.create(Level.OVERWORLD);
        StubLocalPlayer player = StubLocalPlayer.create(OWNER_UUID, level, true, false);
        StubMinecraft mc = StubMinecraft.create(player, level);
        setMinecraftInstance(mc);
        List<Component> sink = new ArrayList<>();
        UxClientHooks.setAmbientMessageSinkForTesting(sink::add);
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        UxClientHooks.bindActionPort(port);
        DialogueViewState shared = UxClientHooks.getViewState();
        DialogueUiCallback cb = UxClientHooks.getUiCallback();

        // Start on Ember (absent) with the real 3-arg AriaDialogueScreen (reads UxClientHooks::getCurrentCompanionSnapshot).
        ActiveCompanionRegistry.put(SESSION_ONE.saveId(), OWNER_UUID, PlanningCompanionId.EMBER);
        cb.onSessionChanged(SESSION_ONE);
        assertEquals("ember", shared.getActiveCompanionId());
        AriaDialogueScreen screen = new AriaDialogueScreen(shared, port, DialogueOpenOrigin.KEYBOARD);
        initScreen(screen, font, 640, 360);
        mc.screen = screen;

        // Server switches registry ember -> aria; ambient/mood callback arrives before next onClientTick.
        ActiveCompanionRegistry.put(SESSION_ONE.saveId(), OWNER_UUID, PlanningCompanionId.ARIA);
        long now = System.currentTimeMillis();
        cb.onMoodChanged(CompanionMood.CURIOUS, "switched");
        cb.onAmbientObservation(obs("aria-only-obs", "Aria 发现了痕迹。", now, now + 60_000L));

        String afterCallback = shared.getActiveCompanionId();
        String speakerAfterCallback = shared.getActiveSpeakerName();
        Optional<CompanionMood> moodAfterCallback = shared.getCallbackMood();
        UxClientHooks.refreshCompanionSnapshot();
        String afterRefresh = shared.getActiveCompanionId();

        // Also check switching ember -> aria while paused in AriaSettingsScreen, then returning to parent.
        ActiveCompanionRegistry.put(SESSION_ONE.saveId(), OWNER_UUID, PlanningCompanionId.EMBER);
        UxClientHooks.refreshCompanionSnapshot();
        Optional<CompanionMood> emberMood = shared.getCallbackMood();
        boolean emberCanSeeAriaObs =
                shared.acceptAmbientObservation(obs("aria-only-obs", "x", now, now + 60_000L)).isPresent();
        findButtonByKey(screen, "screen.aria.dialogue.settings").onPress();
        screen.removed();
        AriaSettingsScreen settings = new AriaSettingsScreen(screen, null);
        initScreen(settings, font, 640, 360);
        mc.screen = settings;
        ActiveCompanionRegistry.put(SESSION_ONE.saveId(), OWNER_UUID, PlanningCompanionId.ARIA);
        cb.onAmbientObservation(obs("aria-in-settings", "Aria 在设置期间发现痕迹。", now, now + 60_000L));
        findButtonByKey(settings, "screen.aria.settings.back").onPress();
        settings.removed();
        initScreen(screen, font, 640, 360);
        String afterSettingsReturn = shared.getActiveCompanionId();
        UxClientHooks.refreshCompanionSnapshot();
        String afterSettingsRefresh = shared.getActiveCompanionId();

        assertAll(
                () -> assertEquals("aria", afterCallback,
                        "Callback registry switch must not bounce back to stale currentSnapshot (ember)"),
                () -> assertEquals("Aria", speakerAfterCallback,
                        "Callback registry switch should update activeSpeakerName to Aria"),
                () -> assertEquals(Optional.of(CompanionMood.CURIOUS), moodAfterCallback),
                () -> assertEquals("aria", afterRefresh,
                        "refreshCompanionSnapshot must not remain stuck on ember after callback switch"),
                () -> assertTrue(emberMood.isEmpty(), "Aria's mood must not leak into Ember's scope"),
                () -> assertTrue(emberCanSeeAriaObs, "Aria's ambient observationId must not leak into Ember's scope"),
                () -> assertEquals("aria", afterSettingsReturn,
                        "Returning from settings must not bounce back to stale currentSnapshot (ember)"),
                () -> assertEquals("aria", afterSettingsRefresh,
                        "refreshCompanionSnapshot after settings return must not remain stuck on ember"));
    }

    @Test
    void sessionChangeWithOpenDialogueDoesNotInheritPreviousSessionCompanionSnapshot() throws Exception {
        Font font = createHeadlessFont();
        StubClientLevel level = StubClientLevel.create(Level.OVERWORLD);
        StubLocalPlayer player = StubLocalPlayer.create(OWNER_UUID, level, true, false);
        StubMinecraft mc = StubMinecraft.create(player, level);
        setMinecraftInstance(mc);
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        UxClientHooks.bindActionPort(port);
        DialogueViewState shared = UxClientHooks.getViewState();
        DialogueUiCallback cb = UxClientHooks.getUiCallback();

        ActiveCompanionRegistry.put(SESSION_ONE.saveId(), OWNER_UUID, PlanningCompanionId.EMBER);
        cb.onSessionChanged(SESSION_ONE);
        assertEquals("ember", shared.getActiveCompanionId());
        AriaDialogueScreen screen = new AriaDialogueScreen(shared, port, DialogueOpenOrigin.KEYBOARD);
        initScreen(screen, font, 640, 360);
        mc.screen = screen;

        // Switch to SESSION_TWO whose active companion is ARIA (absent).
        port.session = SESSION_TWO;
        ActiveCompanionRegistry.put(SESSION_TWO.saveId(), OWNER_UUID, PlanningCompanionId.ARIA);
        cb.onSessionChanged(SESSION_TWO);

        assertEquals("aria", shared.getActiveCompanionId(),
                "SESSION_TWO must not inherit SESSION_ONE's stale ember snapshot");
        assertEquals("Aria", shared.getActiveSpeakerName());
    }

    @Test
    void queuedOffThreadSessionChangeDoesNotResurrectSessionAfterOnThreadLogout() throws Exception {
        StubClientLevel level = StubClientLevel.create(Level.OVERWORLD);
        StubLocalPlayer player = StubLocalPlayer.create(OWNER_UUID, level, true, false);
        StubMinecraft mc = StubMinecraft.create(player, level);
        setMinecraftInstance(mc);
        List<Component> sink = new ArrayList<>();
        UxClientHooks.setAmbientMessageSinkForTesting(sink::add);
        DialogueUiCallback cb = UxClientHooks.getUiCallback();
        DialogueViewState shared = UxClientHooks.getViewState();

        // Server thread queues onSessionChanged(S1); client thread processes onClientLoggingOut synchronously first.
        mc.sameThread = false;
        cb.onSessionChanged(SESSION_ONE);
        assertEquals(1, mc.queuedTasks.size());
        mc.sameThread = true;
        UxClientHooks.onClientLoggingOut(null);
        assertTrue(shared.isSessionEnded());

        // Draining the overtaken task must NOT resurrect S1 or allow post-logout ambient notices.
        drain(mc);
        assertTrue(shared.isSessionEnded(), "Stale queued onSessionChanged(S1) must not resurrect S1 after logout");
        assertTrue(shared.getCurrentSession().isEmpty());
        long now = System.currentTimeMillis();
        cb.onAmbientObservation(obs("post-logout", "不应出现", now, now + 60_000L));
        assertTrue(sink.isEmpty());
    }

    // --- 5. companion_separated ---

    @Test
    void companionSeparatedRestoresDraftWithoutDegradingAndKeepsControls() throws Exception {
        Font font = createHeadlessFont();
        MutableCloudConfigPort cloud = configuredCloud(KEY_A);
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(SESSION_ONE);
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        state.setPinnedTarget(SAMPLE_PIN, "minecraft:overworld");

        CompanionHudSnapshot staying = new CompanionHudSnapshot(
                true, COMPANION_UUID, "aria", "Aria", 20F, 20F, "stay", "calm", false);
        AriaDialogueScreen screen = new AriaDialogueScreen(
                state, port, DialogueOpenOrigin.KEYBOARD, () -> cloud, () -> staying, s -> {}, null);
        initScreen(screen, font, 640, 360);

        // STAY is NOT treated as separated.
        findSingleEditBox(screen).setValue("你在等我吗？");
        findButtonByKey(screen, "screen.aria.dialogue.send").onPress();
        assertTrue(state.isPending());
        String req1 = state.getActiveRequestId();

        // Async companion_separated: restores draft, clears pending, keeps pin, redacts, no degrade across resize/reopen.
        state.onError(req1, "companion_separated", "§c同伴离得太远 " + KEY_A);
        assertFalse(state.isPending());
        assertEquals("你在等我吗？", state.getDraftInput());
        assertEquals(SAMPLE_PIN, state.getPinnedTarget().orElse(null));
        assertFalse(state.getStatusNotice().contains(KEY_A));
        assertFalse(state.getStatusNotice().contains("§"));
        assertEquals(ConnectionState.CONNECTED_LIVE, state.getConnectionState());
        assertEquals(OnboardingState.NONE, screen.getOnboardingState());
        assertTrue(findButtonByKey(screen, "screen.aria.dialogue.settings").active);
        assertTrue(findButtonByKey(screen, "screen.aria.dialogue.summon").active);
        AriaSettingsScreen separatedSettings = new AriaSettingsScreen(screen, cloud, port);
        initScreen(separatedSettings, font, 640, 360);
        assertTrue(findButtonByKey(separatedSettings, "screen.aria.settings.silent_mode_off").active);
        separatedSettings.onClose();
        separatedSettings.removed();

        screen.resize(null, 480, 270);
        assertEquals(ConnectionState.CONNECTED_LIVE, state.getConnectionState());
        assertEquals(OnboardingState.NONE, screen.getOnboardingState());
        screen.onClose();
        screen.removed();
        state.setPinnedTarget(SAMPLE_PIN, "minecraft:overworld");
        AriaDialogueScreen reopened = new AriaDialogueScreen(
                state, port, DialogueOpenOrigin.KEYBOARD, () -> cloud, () -> staying, s -> {}, null);
        initScreen(reopened, font, 640, 360);
        assertEquals(ConnectionState.CONNECTED_LIVE, state.getConnectionState());
        assertEquals(OnboardingState.NONE, reopened.getOnboardingState());

        // Does NOT overwrite new typing.
        findButtonByKey(reopened, "screen.aria.dialogue.send").onPress();
        String req2 = state.getActiveRequestId();
        findSingleEditBox(reopened).setValue("玩家新输入");
        state.onError(req2, "companion_separated", "离得太远");
        assertEquals("玩家新输入", state.getDraftInput());

        // Does NOT resurrect cancelled or stale request.
        findButtonByKey(reopened, "screen.aria.dialogue.send").onPress();
        String req3 = state.getActiveRequestId();
        state.cancelActiveRequest(port);
        state.onError(req3, "companion_separated", "已取消的旧请求");
        assertEquals("", state.getDraftInput());
        state.onError("req-stale-999", "companion_separated", "无关旧请求");
        assertEquals("", state.getDraftInput());

        // Sync sendMessage returning reqId.
        port.sendHandler = (text, detail) -> {
            state.onError("sync-req-1", "companion_separated", "同步拒绝：同伴不在附近");
            return "sync-req-1";
        };
        findSingleEditBox(reopened).setValue("同步问题一");
        assertEquals(SubmitOutcome.SENT, state.submitDraft(port, false));
        assertFalse(state.isPending());
        assertEquals("同步问题一", state.getDraftInput());
        assertEquals("同步拒绝：同伴不在附近", state.getStatusNotice());
        assertEquals(ConnectionState.CONNECTED_LIVE, state.getConnectionState());
        assertEquals(SAMPLE_PIN, state.getPinnedTarget().orElse(null));

        // Sync sendMessage returning null keeps the specific companion_separated notice!
        port.sendHandler = (text, detail) -> {
            state.onError("", "companion_separated", "同步空ID：请先呼唤同伴");
            return null;
        };
        findSingleEditBox(reopened).setValue("同步问题二");
        assertEquals(SubmitOutcome.SEND_FAILED_DRAFT_PRESERVED, state.submitDraft(port, false));
        assertFalse(state.isPending());
        assertEquals("同步问题二", state.getDraftInput());
        assertEquals("同步空ID：请先呼唤同伴", state.getStatusNotice());
        assertEquals(ConnectionState.CONNECTED_LIVE, state.getConnectionState());
        assertEquals(SAMPLE_PIN, state.getPinnedTarget().orElse(null));

        // companion_absent stays local-control-only (does NOT clear pending turn or restore its draft).
        port.sendHandler = null;
        assertEquals(SubmitOutcome.SENT, state.submitDraft(port, false));
        assertTrue(state.isPending());
        state.onError("local-1", "companion_absent", "同伴不在场");
        assertTrue(state.isPending());
        assertEquals("", state.getDraftInput());
    }

    // --- 7. P2 #2 stale-401-after-reconfig ---

    @Test
    void staleAuthFailedAfterCloudReconfigurationRecoversAndPositiveControlsStayDegraded() throws Exception {
        Font font = createHeadlessFont();

        // Order 1: pending(false) -> conn(DEGRADED) -> onError.
        assertStale401Recovers("order1", font, false, (st, port, req1) -> {
            port.connectionState = ConnectionState.DEGRADED;
            st.onPendingChanged(false, null);
            st.onConnectionStateChanged(ConnectionState.DEGRADED, "401");
            st.onError(req1, "auth_failed", "401");
        });

        // Order 2: conn(DEGRADED) -> pending(false) -> onError.
        assertStale401Recovers("order2", font, false, (st, port, req1) -> {
            port.connectionState = ConnectionState.DEGRADED;
            st.onConnectionStateChanged(ConnectionState.DEGRADED, "401");
            st.onPendingChanged(false, null);
            st.onError(req1, "auth_failed", "401");
        });

        // Order 3a: no preceding conn(DEGRADED), actionPort = DEGRADED.
        assertStale401Recovers("order3-port-degraded", font, false, (st, port, req1) -> {
            port.connectionState = ConnectionState.DEGRADED;
            st.onPendingChanged(false, null);
            st.onError(req1, "auth_failed", "401");
        });

        // Order 3b: no preceding conn(DEGRADED), actionPort = CONNECTED_LIVE.
        assertStale401Recovers("order3-port-live", font, false, (st, port, req1) -> {
            st.onPendingChanged(false, null);
            st.onError(req1, "auth_failed", "401");
        });

        // onReplyReceived(error, auth_failed) with and without preceding conn(DEGRADED).
        assertStale401Recovers("reply-error-with-conn", font, false, (st, port, req1) -> {
            port.connectionState = ConnectionState.DEGRADED;
            st.onPendingChanged(false, null);
            st.onConnectionStateChanged(ConnectionState.DEGRADED, "401");
            AriaProtocolModels.CompanionReplyResponse err =
                    makeReply(SESSION_ONE, req1, "error", "Aria", "", null, "java_live");
            err.errorCode = "auth_failed";
            err.errorMessage = "401";
            st.onReplyReceived(err);
        });

        // Double syncFromActionPort(DEGRADED) (AriaClientKeybinds + AriaDialogueScreen.init) for Order 2 and Order 3a.
        assertStale401Recovers("double-sync-order2", font, true, (st, port, req1) -> {
            port.connectionState = ConnectionState.DEGRADED;
            st.onConnectionStateChanged(ConnectionState.DEGRADED, "401");
            st.onPendingChanged(false, null);
            st.onError(req1, "auth_failed", "401");
        });
        assertStale401Recovers("double-sync-order3", font, true, (st, port, req1) -> {
            port.connectionState = ConnectionState.DEGRADED;
            st.onError(req1, "auth_failed", "401");
        });

        // Positive control 1: rev-B 401 stays DEGRADED across resize/reopen.
        {
            resetGlobalClientState();
            MutableCloudConfigPort cloud = configuredCloud(KEY_A);
            FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
            DialogueViewState st = initSharedLive(port, cloud);
            reconfigureToKeyB(cloud, port, ConnectionState.CONNECTED_LIVE);
            AriaDialogueScreen s = openKeyboard(st, port, cloud, font);
            st.setDraftInput("新密钥提问");
            assertEquals(SubmitOutcome.SENT, st.submitDraft(port, false));
            String reqB = st.getActiveRequestId();
            port.connectionState = ConnectionState.DEGRADED;
            st.onConnectionStateChanged(ConnectionState.DEGRADED, "401");
            st.onPendingChanged(false, null);
            st.onError(reqB, "auth_failed", "401");
            assertStaysDegraded("rev-B-401", st, port, cloud, s, font);
        }

        // Positive control 2: unrelated conn(DEGRADED) after B with no stale req.
        {
            resetGlobalClientState();
            MutableCloudConfigPort cloud = configuredCloud(KEY_A);
            FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
            DialogueViewState st = initSharedLive(port, cloud);
            reconfigureToKeyB(cloud, port, ConnectionState.CONNECTED_LIVE);
            AriaDialogueScreen s = openKeyboard(st, port, cloud, font);
            port.connectionState = ConnectionState.DEGRADED;
            st.onConnectionStateChanged(ConnectionState.DEGRADED, "outage");
            assertStaysDegraded("unrelated-no-stale", st, port, cloud, s, font);
        }

        // Positive control 3: unrelated conn(DEGRADED) after B while stale req1 is still pending without error.
        {
            resetGlobalClientState();
            MutableCloudConfigPort cloud = configuredCloud(KEY_A);
            FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
            DialogueViewState st = initSharedLive(port, cloud);
            AriaDialogueScreen s = openKeyboard(st, port, cloud, font);
            st.setDraftInput("旧密钥提问");
            assertEquals(SubmitOutcome.SENT, st.submitDraft(port, false));
            String req1 = st.getActiveRequestId();
            reconfigureToKeyB(cloud, port, ConnectionState.CONNECTED_LIVE);
            port.connectionState = ConnectionState.DEGRADED;
            st.onConnectionStateChanged(ConnectionState.DEGRADED, "outage");
            AriaDialogueScreen after = assertStaysDegraded("unrelated-stale-pending", st, port, cloud, s, font);

            // Positive control 4: stale req1 then fails with companion_separated -> STILL stays DEGRADED.
            st.onError(req1, "companion_separated", "离得太远");
            assertEquals("旧密钥提问", st.getDraftInput());
            assertStaysDegraded("unrelated-stale-separated", st, port, cloud, after, font);
        }

        // Positive control 5: stale req1 401 when cloudPort itself is DEGRADED stays DEGRADED.
        for (ConnectionState portStateAfter : List.of(ConnectionState.DEGRADED, ConnectionState.CONNECTED_LIVE)) {
            resetGlobalClientState();
            MutableCloudConfigPort cloud = configuredCloud(KEY_A);
            FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
            DialogueViewState st = initSharedLive(port, cloud);
            AriaDialogueScreen s = openKeyboard(st, port, cloud, font);
            st.setDraftInput("旧密钥提问");
            assertEquals(SubmitOutcome.SENT, st.submitDraft(port, false));
            String req1 = st.getActiveRequestId();
            reconfigureToKeyB(cloud, port, ConnectionState.DEGRADED);
            port.connectionState = portStateAfter;
            st.onConnectionStateChanged(ConnectionState.DEGRADED, "401");
            st.onPendingChanged(false, null);
            st.onError(req1, "auth_failed", "401");
            assertStaysDegraded("cloud-degraded-" + portStateAfter, st, port, cloud, s, font);
        }
    }

    // --- Helpers ---

    @FunctionalInterface
    private interface SettingsMutation {
        void apply(
                DialogueViewState state,
                FakeActionPort port,
                AtomicReference<CompanionHudSnapshot> snap,
                AriaSettingsScreen settings) throws Exception;
    }

    @FunctionalInterface
    private interface StaleFailure {
        void fire(DialogueViewState state, FakeActionPort port, String reqId);
    }

    private static void assertSettingsFocusOutcome(
            String label,
            Font font,
            StubMinecraft mc,
            StubClientLevel level,
            StubLocalPlayer player,
            boolean expectRestore,
            SettingsMutation mutation) throws Exception {
        mc.level = level;
        player.alive = true;
        UxClientHooks.onClientTick(null); // establish lastPlayerAlive = true and observed level
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(SESSION_ONE);
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        AtomicReference<CompanionHudSnapshot> snap = new AtomicReference<>(presentSnapshot("aria", "Aria"));
        AriaDialogueScreen screen = new AriaDialogueScreen(
                state, port, DialogueOpenOrigin.IN_PERSON, () -> null, snap::get, s -> {}, null);
        initScreen(screen, font, 640, 360);
        mc.screen = screen;
        assertEquals(List.of(true), port.focusCalls, label + " initial");

        findButtonByKey(screen, "screen.aria.dialogue.settings").onPress();
        screen.removed();
        AriaSettingsScreen settings = new AriaSettingsScreen(screen, null);
        initScreen(settings, font, 640, 360);
        mc.screen = settings;
        assertEquals(List.of(true, false), port.focusCalls, label + " on settings open");

        mutation.apply(state, port, snap, settings);

        findButtonByKey(settings, "screen.aria.settings.back").onPress();
        settings.removed();
        initScreen(screen, font, 640, 360);
        mc.screen = screen;
        List<Boolean> expected = expectRestore ? List.of(true, false, true) : List.of(true, false);
        assertEquals(expected, port.focusCalls, label + " after settings return");
        assertEquals(expectRestore, UxClientHooks.isDialogueFocused(), label + " global flag");
        screen.onClose();
        mc.screen = null;
    }

    private static void assertStale401Recovers(
            String label, Font font, boolean extraSyncBeforeReopen, StaleFailure failure) throws Exception {
        resetGlobalClientState();
        MutableCloudConfigPort cloud = configuredCloud(KEY_A);
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        DialogueViewState st = initSharedLive(port, cloud);
        AriaDialogueScreen s = openKeyboard(st, port, cloud, font);
        st.setDraftInput("旧密钥提问");
        assertEquals(SubmitOutcome.SENT, st.submitDraft(port, false), label);
        String req1 = st.getActiveRequestId();

        reconfigureToKeyB(cloud, port, ConnectionState.CONNECTED_LIVE);
        failure.fire(st, port, req1);
        assertEquals("旧密钥提问", st.getDraftInput(), label + " draft restored");

        s.onClose();
        s.removed();
        if (extraSyncBeforeReopen) {
            st.syncFromActionPort(port);
        }
        AriaDialogueScreen reopened = openKeyboard(st, port, cloud, font);
        assertEquals(ConnectionState.CONNECTED_LIVE, st.getConnectionState(), label + " after reopen");
        assertEquals(OnboardingState.NONE, reopened.getOnboardingState(), label + " onboarding after reopen");
        assertEquals("旧密钥提问", findSingleEditBox(reopened).getValue(), label + " inputBox draft");

        // Second reopen while actionPort may still report DEGRADED remains CONNECTED_LIVE.
        reopened.onClose();
        reopened.removed();
        AriaDialogueScreen second = openKeyboard(st, port, cloud, font);
        assertEquals(ConnectionState.CONNECTED_LIVE, st.getConnectionState(), label + " after 2nd reopen");
        assertEquals(OnboardingState.NONE, second.getOnboardingState(), label + " onboarding after 2nd reopen");
    }

    private static AriaDialogueScreen assertStaysDegraded(
            String label,
            DialogueViewState st,
            FakeActionPort port,
            MutableCloudConfigPort cloud,
            AriaDialogueScreen screen,
            Font font) throws Exception {
        assertEquals(ConnectionState.DEGRADED, st.getConnectionState(), label + " initial");
        screen.resize(null, 480, 270);
        assertEquals(ConnectionState.DEGRADED, st.getConnectionState(), label + " resize");
        assertEquals(OnboardingState.CONFIGURED_DEGRADED, screen.getOnboardingState(), label + " resize onb");
        screen.onClose();
        screen.removed();
        AriaDialogueScreen reopened = openKeyboard(st, port, cloud, font);
        assertEquals(ConnectionState.DEGRADED, st.getConnectionState(), label + " reopen");
        assertEquals(OnboardingState.CONFIGURED_DEGRADED, reopened.getOnboardingState(), label + " reopen onb");
        return reopened;
    }

    private static MutableCloudConfigPort configuredCloud(String key) {
        MutableCloudConfigPort cloud = new MutableCloudConfigPort();
        cloud.saveConfiguration(CloudProviderConfig.defaults(), key, false);
        return cloud;
    }

    private static DialogueViewState initSharedLive(FakeActionPort port, MutableCloudConfigPort cloud) {
        UxClientHooks.bindActionPort(port);
        UxClientHooks.bindCloudConfigPort(cloud);
        DialogueViewState st = UxClientHooks.getViewState();
        st.onSessionChanged(SESSION_ONE);
        st.syncFromActionPort(port);
        return st;
    }

    private static void reconfigureToKeyB(
            MutableCloudConfigPort cloud, FakeActionPort port, ConnectionState cloudState) {
        cloud.saveConfiguration(CloudProviderConfig.defaults(), KEY_B, false);
        cloud.forcedConnectionState = cloudState;
        port.connectionState = cloudState;
        UxClientHooks.syncDialogueConnectionFromCloudPort();
    }

    private static AriaDialogueScreen openKeyboard(
            DialogueViewState st, FakeActionPort port, MutableCloudConfigPort cloud, Font font) throws Exception {
        AriaDialogueScreen s = new AriaDialogueScreen(
                st, port, DialogueOpenOrigin.KEYBOARD, () -> cloud,
                () -> presentSnapshot("aria", "Aria"), sc -> {}, null);
        initScreen(s, font, 640, 360);
        return s;
    }

    private static AriaDialogueScreen openInPerson(
            SessionContext session,
            FakeActionPort port,
            java.util.function.Supplier<CompanionHudSnapshot> snap,
            Font font) throws Exception {
        DialogueViewState st = new DialogueViewState();
        st.onSessionChanged(session);
        AriaDialogueScreen s = new AriaDialogueScreen(
                st, port, DialogueOpenOrigin.IN_PERSON, () -> null, snap, sc -> {}, null);
        initScreen(s, font, 640, 360);
        return s;
    }

    private static PendingCompanionObservation obs(String id, String notice, long createdMs, long expiresMs) {
        return new PendingCompanionObservation(
                id,
                PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "minecraft:stone",
                "石头",
                "前方",
                0.0, 0.0, 0.0, false,
                "fact",
                notice,
                CompanionMood.CURIOUS,
                createdMs,
                expiresMs);
    }

    private static void drain(StubMinecraft mc) {
        mc.sameThread = true;
        while (!mc.queuedTasks.isEmpty()) {
            mc.queuedTasks.remove(0).run();
        }
    }
}
