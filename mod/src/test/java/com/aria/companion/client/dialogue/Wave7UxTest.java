package com.aria.companion.client.dialogue;

import static com.aria.companion.client.dialogue.W3UxCameraAndLifecycleTest.*;
import static com.aria.companion.client.dialogue.W3UxDialogueLayoutTest.*;
import static com.aria.companion.client.dialogue.W3bUxPinningAndHudTest.actionReply;
import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.SessionContext;
import com.mojang.blaze3d.platform.InputConstants;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

/**
 * Wave 7 UX headless tests: live turn-status progress, callback marshaling,
 * IME-friendly keyPressed ordering, focus stability, and redacted transcript copy.
 */
class Wave7UxTest {

    private static final SessionContext SESSION_ONE = new SessionContext("s-w7-1", "save-w7", OWNER_UUID.toString());
    private static final SessionContext SESSION_TWO = new SessionContext("s-w7-2", "save-w7", OWNER_UUID.toString());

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

    @Test
    void onTurnStatusFiltersSanitizesDedupsAndCaps() {
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(SESSION_ONE);
        AtomicInteger changes = new AtomicInteger();
        AtomicInteger pendingChanges = new AtomicInteger();
        state.setChangeListener(changes::incrementAndGet);
        state.setPendingStateListener(pendingChanges::incrementAndGet);

        // Ignored when not pending.
        state.onTurnStatus("req-1", "正在查配方");
        assertEquals("", state.getPendingStatusText());
        assertEquals(0, changes.get());

        // Pending with no activeRequestId still rejects blank/arbitrary request IDs.
        state.onPendingChanged(true, "");
        changes.set(0);
        state.onTurnStatus(null, "正在查配方");
        state.onTurnStatus("", "正在查配方");
        state.onTurnStatus("req-1", "正在查配方");
        assertEquals("", state.getPendingStatusText());
        assertEquals(0, changes.get());

        // Active request accepts matching (trimmed) ID and ignores null/blank/mismatched IDs.
        state.onPendingChanged(true, "req-1");
        changes.set(0);
        pendingChanges.set(0);

        state.onTurnStatus(null, "忽略");
        state.onTurnStatus("   ", "忽略");
        state.onTurnStatus("req-stale", "忽略");
        assertEquals("", state.getPendingStatusText());
        assertEquals(0, changes.get());

        state.onTurnStatus(" req-1 ", "  §a正在\n查阅\t配方  ");
        assertEquals("正在 查阅 配方", state.getPendingStatusText());
        assertEquals(1, changes.get());
        assertEquals(0, pendingChanges.get(), "Status-only updates must not re-fire pendingStateListener");

        // Duplicate normalized value does not notify.
        state.onTurnStatus("req-1", "正在 查阅 配方");
        assertEquals(1, changes.get());

        // Secrets are redacted before the 48-char cap so no secret prefix leaks.
        String secret = "sk-test-wave7-secret-1234567890abcdef";
        state.onTurnStatus("req-1", "正在检索 " + "甲".repeat(38) + " " + secret);
        String redacted = state.getPendingStatusText();
        assertTrue(redacted.length() <= DialogueViewState.MAX_PENDING_STATUS_CHARS);
        assertFalse(redacted.contains("sk-test"));
        assertFalse(redacted.contains("1234567890"));
        assertTrue(redacted.endsWith("…"));

        // Bearer token and §-split secret redacted cleanly; surrogate pair not split at cap.
        state.onTurnStatus("req-1", "查阅 Bearer tok_secret_999 §sk-hidden12345");
        assertFalse(state.getPendingStatusText().contains("tok_secret_999"));
        assertFalse(state.getPendingStatusText().contains("hidden12345"));
        assertTrue(state.getPendingStatusText().contains("[REDACTED]"));

        String emoji = "\uD83D\uDD0D";
        state.onTurnStatus("req-1", "a".repeat(46) + emoji + "tail");
        String capped = state.getPendingStatusText();
        assertTrue(capped.length() <= DialogueViewState.MAX_PENDING_STATUS_CHARS);
        assertFalse(Character.isHighSurrogate(capped.charAt(capped.length() - 2)));
        assertTrue(capped.endsWith("…"));

        // Blank statusText for active request clears back to empty and notifies once.
        changes.set(0);
        state.onTurnStatus("req-1", "   ");
        assertEquals("", state.getPendingStatusText());
        assertEquals(1, changes.get());
        state.onTurnStatus("req-1", null);
        assertEquals(1, changes.get());
    }

    @Test
    void onTurnStatusClearsOnEveryTerminalAndTransitionBoundary() {
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(SESSION_ONE);
        state.setActiveCompanionId("aria");
        state.onConnectionStateChanged(ConnectionState.CONNECTED_LIVE, "");
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);

        // 1. Preserved across stale reply & local_command reply; cleared on matching reply.
        state.onPendingChanged(true, "req-1");
        state.onTurnStatus("req-1", "正在检查物品");
        state.onReplyReceived(makeReply(SESSION_ONE, "req-old", "ok", "Aria", "旧回复", null, "java_live"));
        assertEquals("正在检查物品", state.getPendingStatusText());
        state.onReplyReceived(makeReply(SESSION_ONE, "local-1", "ok", "Aria", "好，跟着你。", null, "local_command"));
        assertEquals("正在检查物品", state.getPendingStatusText());
        state.onReplyReceived(makeReply(SESSION_ONE, "req-1", "ok", "Aria", "查到了。", null, "java_live"));
        assertEquals("", state.getPendingStatusText());

        // 2. Preserved across stale error & companion_absent; cleared on matching error.
        state.onPendingChanged(true, "req-2");
        state.onTurnStatus("req-2", "正在翻阅指南");
        state.onError("req-old", "timeout", "旧超时");
        assertEquals("正在翻阅指南", state.getPendingStatusText());
        state.onError("local-err", "companion_absent", "同伴不在附近");
        assertEquals("正在翻阅指南", state.getPendingStatusText());
        state.onError("req-2", "timeout", "请求超时");
        assertEquals("", state.getPendingStatusText());

        // 3. Cleared on cancelActiveRequest, and late status for cancelled request is ignored.
        state.onPendingChanged(true, "req-3");
        state.onTurnStatus("req-3", "正在搜索模组");
        assertTrue(state.cancelActiveRequest(port));
        assertEquals("", state.getPendingStatusText());
        state.onTurnStatus("req-3", "迟到状态");
        assertEquals("", state.getPendingStatusText());

        // 4. onPendingChanged: idempotent same-ID keeps status; new ID or matching false clears it.
        state.onPendingChanged(true, "req-4");
        state.onTurnStatus("req-4", "第 1 轮检索");
        state.onPendingChanged(true, "req-4");
        state.onPendingChanged(false, "req-other");
        assertEquals("第 1 轮检索", state.getPendingStatusText());
        state.onPendingChanged(true, "req-5");
        assertEquals("", state.getPendingStatusText());
        state.onTurnStatus("req-4", "旧轮次");
        assertEquals("", state.getPendingStatusText());
        state.onTurnStatus("req-5", "第 2 轮检索");
        state.onPendingChanged(false, "req-5");
        assertEquals("", state.getPendingStatusText());

        // 5. submitDraft starts clean and keeps a status emitted synchronously for the new request,
        //    while clearing if the request terminates synchronously.
        port.sendHandler = (text, detail) -> {
            state.onPendingChanged(true, "req-sync");
            state.onTurnStatus("req-sync", "同步检索中");
            return "req-sync";
        };
        state.setDraftInput("问一下");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, state.submitDraft(port, false));
        assertEquals("同步检索中", state.getPendingStatusText());

        // 6. Companion switch clears status and switching back does not restore it.
        assertTrue(state.setActiveCompanionId("ember"));
        assertEquals("", state.getPendingStatusText());
        state.onTurnStatus("req-sync", "切换后迟到");
        assertEquals("", state.getPendingStatusText());
        assertTrue(state.setActiveCompanionId("aria"));
        assertEquals("", state.getPendingStatusText());

        port.sendHandler = (text, detail) -> {
            state.onPendingChanged(true, "req-sync-done");
            state.onTurnStatus("req-sync-done", "很快完成");
            state.onReplyReceived(makeReply(SESSION_ONE, "req-sync-done", "ok", "Aria", "完成", null, "java_live"));
            return "req-sync-done";
        };
        state.setDraftInput("再问一下");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, state.submitDraft(port, false));
        assertEquals("", state.getPendingStatusText());

        // 7. Session change (new session and null/logout) clears status.
        state.onPendingChanged(true, "req-6");
        state.onTurnStatus("req-6", "正在查维度");
        state.onSessionChanged(SESSION_TWO);
        assertEquals("", state.getPendingStatusText());

        state.onPendingChanged(true, "req-7");
        state.onTurnStatus("req-7", "正在查生物");
        state.onSessionChanged(null);
        assertEquals("", state.getPendingStatusText());
        state.onTurnStatus("req-7", "结束后迟到");
        assertEquals("", state.getPendingStatusText());
    }

    @Test
    void statusBannerDisplaysLivePendingStatusAndFallsBackToThinking() throws Exception {
        Font font = createHeadlessFont();
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(SESSION_ONE);
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        AriaDialogueScreen screen = new AriaDialogueScreen(
                state, port, DialogueOpenOrigin.KEYBOARD, () -> null,
                () -> presentSnapshot("ember", "Ember"), s -> {}, null);
        initScreen(screen, font, 640, 360);

        state.onPendingChanged(true, "req-1");
        assertEquals("Ember 正在思考… ·", screen.getStatusBannerText());

        state.onTurnStatus("req-1", "正在查阅配方 (50%)");
        assertEquals("Ember 正在查阅配方 (50%) ·", screen.getStatusBannerText());

        for (int i = 0; i < 8; i++) {
            screen.tick();
        }
        assertEquals("Ember 正在查阅配方 (50%) ··", screen.getStatusBannerText());

        Language.inject(mapLanguage(Map.of("screen.aria.dialogue.pending_status_speaker", "[%s] %s")));
        assertEquals("[Ember] 正在查阅配方 (50%) ··", screen.getStatusBannerText());

        Language.inject(emptyFallbackLanguage());
        state.onTurnStatus("req-1", "");
        assertEquals("Ember 正在思考… ··", screen.getStatusBannerText());
    }

    @Test
    void uxClientHooksMarshalsOnTurnStatusAndDropsStaleSessions() throws Exception {
        StubClientLevel level = StubClientLevel.create(Level.OVERWORLD);
        StubLocalPlayer player = StubLocalPlayer.create(OWNER_UUID, level, true, false);
        StubMinecraft mc = StubMinecraft.create(player, level);
        setMinecraftInstance(mc);

        DialogueUiCallback cb = UxClientHooks.getUiCallback();
        DialogueViewState shared = UxClientHooks.getViewState();

        cb.onSessionChanged(SESSION_ONE);
        cb.onPendingChanged(true, "req-1");

        // Off-thread marshaling.
        mc.sameThread = false;
        cb.onTurnStatus("req-1", "正在搜索本地指南");
        assertEquals("", shared.getPendingStatusText());
        drain(mc);
        assertEquals("正在搜索本地指南", shared.getPendingStatusText());

        // Stale queued status is dropped by the session epoch even before onSessionChanged executes.
        mc.sameThread = false;
        cb.onTurnStatus("req-1", "旧会话状态");
        cb.onSessionChanged(SESSION_TWO);
        mc.sameThread = true;
        mc.queuedTasks.remove(0).run();
        assertEquals("正在搜索本地指南", shared.getPendingStatusText());
        drain(mc);
        assertEquals("", shared.getPendingStatusText());

        // Queued session switch followed by pending + status for the new session is delivered.
        mc.sameThread = false;
        cb.onSessionChanged(SESSION_ONE);
        cb.onPendingChanged(true, "req-2");
        cb.onTurnStatus("req-2", "新会话状态");
        drain(mc);
        assertEquals("新会话状态", shared.getPendingStatusText());

        // Stale queued status is dropped on logout.
        mc.sameThread = false;
        cb.onTurnStatus("req-2", "登出前状态");
        UxClientHooks.onClientLoggingOut(null);
        drain(mc);
        assertEquals("", shared.getPendingStatusText());
    }

    @Test
    void keyPressedLetsFocusedEditBoxConsumeImeKeysWithoutDoubleDispatchOrFocusToggle() throws Exception {
        Font font = createHeadlessFont();
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(SESSION_ONE);
        for (int i = 0; i < 30; i++) {
            state.addLocalNotice("历史消息 " + i);
        }
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        AriaDialogueScreen screen = new AriaDialogueScreen(
                state, port, DialogueOpenOrigin.KEYBOARD, () -> null,
                () -> presentSnapshot("aria", "Aria"), s -> {}, null);
        initScreen(screen, font, 640, 360);

        AtomicReference<Set<Integer>> consumedKeys = new AtomicReference<>(Set.of());
        List<Integer> seenKeys = new ArrayList<>();
        List<Boolean> focusEvents = new ArrayList<>();
        EditBox hooked = new EditBox(font, 0, 0, 120, 18, Component.literal("input")) {
            @Override
            public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
                seenKeys.add(keyCode);
                if (consumedKeys.get().contains(keyCode)) {
                    return true;
                }
                return super.keyPressed(keyCode, scanCode, modifiers);
            }

            @Override
            public void setFocused(boolean focused) {
                focusEvents.add(focused);
                super.setFocused(focused);
            }
        };
        hooked.setValue("你好");
        state.setDraftInput("你好");
        setField(AriaDialogueScreen.class, screen, "inputBox", hooked);
        screen.setFocused(hooked);
        focusEvents.clear();

        // setInitialFocus() is a no-op when inputBox is already focused (no false -> true toggle).
        screen.setInitialFocus();
        assertTrue(focusEvents.isEmpty(), "Expected no setFocused calls, got " + focusEvents);

        // Hooked EditBox consumes ESC, ENTER, NUMPADENTER, and PAGEUP (e.g. IME composition).
        consumedKeys.set(Set.of(
                InputConstants.KEY_ESCAPE,
                InputConstants.KEY_RETURN,
                InputConstants.KEY_NUMPADENTER,
                InputConstants.KEY_PAGEUP));
        int scrollBefore = screen.getScrollOffset();
        assertTrue(scrollBefore > 0);

        assertTrue(screen.keyPressed(InputConstants.KEY_ESCAPE, 0, 0));
        assertTrue((boolean) readField(screen, "attached"), "Consumed ESC must not close screen");

        assertTrue(screen.keyPressed(InputConstants.KEY_RETURN, 0, 0));
        assertTrue(screen.keyPressed(InputConstants.KEY_NUMPADENTER, 0, 0));
        assertEquals(0, port.sendCalls, "Consumed ENTER must not submit");
        assertFalse((boolean) readField(screen, "enterHeld"), "Consumed ENTER must not latch enterHeld");

        assertTrue(screen.keyPressed(InputConstants.KEY_PAGEUP, 0, 0));
        assertEquals(scrollBefore, screen.getScrollOffset(), "Consumed PAGEUP must not scroll history");

        // Unconsumed keys fall through cleanly and each hits EditBox.keyPressed exactly once.
        consumedKeys.set(Set.of());
        seenKeys.clear();

        assertFalse(screen.keyPressed(InputConstants.KEY_RETURN, 0, GLFW.GLFW_MOD_SHIFT));
        assertEquals(0, port.sendCalls);

        assertTrue(screen.keyPressed(InputConstants.KEY_PAGEUP, 0, 0));
        assertTrue(screen.getScrollOffset() < scrollBefore);

        assertTrue(screen.keyPressed(InputConstants.KEY_RETURN, 0, 0));
        assertEquals(1, port.sendCalls);
        assertEquals("你好", port.sentMessages.get(0).text());

        assertTrue(screen.keyPressed(InputConstants.KEY_ESCAPE, 0, 0));
        assertFalse((boolean) readField(screen, "attached"), "Unconsumed ESC must close screen");

        assertEquals(
                List.of(
                        InputConstants.KEY_RETURN,
                        InputConstants.KEY_PAGEUP,
                        InputConstants.KEY_RETURN,
                        InputConstants.KEY_ESCAPE),
                seenKeys);
    }

    @Test
    void formatTranscriptForCopyRedactsSecretsAndBoundsOutput() {
        DialogueViewState state = new DialogueViewState(new OverheadBubbleState(), 100, () -> 1_000L);
        state.onSessionChanged(SESSION_ONE);
        state.onConnectionStateChanged(ConnectionState.CONNECTED_LIVE, "");
        assertEquals("", state.formatTranscriptForCopy());

        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        state.setDraftInput("我的密钥是 sk-live-secret123456 和 https://user:pass@example.com/v1");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, state.submitDraft(port, false));
        String req1 = port.sentMessages.get(0).requestId();

        AriaProtocolModels.CompanionReplyResponse reply =
                makeReply(SESSION_ONE, req1, "ok", "Aria", "别发 Bearer tok_abc123456\n第二行", null, "java_live");
        reply.narration = "她轻轻摇头。";
        state.onReplyReceived(reply);
        state.onReplyReceived(makeReply(SESSION_ONE, "req-auth", "ok", "Authorization", "rawsecret999", null, "java_live"));
        AriaProtocolModels.CompanionReplyResponse receipt =
                actionReply("req-act", "ok", "Aria", "", "local_command", true, "FOLLOW");
        receipt.sessionId = SESSION_ONE.sessionId();
        receipt.saveId = SESSION_ONE.saveId();
        receipt.playerUuid = SESSION_ONE.playerUuid();
        state.onReplyReceived(receipt);

        String formatted = state.formatTranscriptForCopy();
        for (String leaked : List.of("sk-live-secret123456", "user:pass", "tok_abc123456", "rawsecret999")) {
            assertFalse(formatted.contains(leaked), "Transcript leaked secret: " + leaked);
        }
        assertEquals(
                String.join("\n",
                        "你: 我的密钥是 [REDACTED] 和 https://[REDACTED]@example.com/v1",
                        "她轻轻摇头。",
                        "Aria: 别发 Bearer [REDACTED]",
                        "第二行",
                        "Authorization: [REDACTED]",
                        "Aria 开始跟随"),
                formatted);

        // Bounded to the last 80 entries even when maxHistory is larger.
        DialogueViewState bounded = new DialogueViewState(new OverheadBubbleState(), 100, () -> 1_000L);
        for (int i = 1; i <= 95; i++) {
            bounded.addLocalNotice("条目-" + i);
        }
        String[] lines = bounded.formatTranscriptForCopy().split("\n");
        assertEquals(DialogueViewState.DEFAULT_MAX_HISTORY, lines.length);
        assertEquals("系统: 条目-16", lines[0]);
        assertEquals("系统: 条目-95", lines[lines.length - 1]);

        // Bounded by MAX_TRANSCRIPT_COPY_CHARS, keeping the newest complete entries and exact count.
        DialogueViewState huge = new DialogueViewState();
        huge.onSessionChanged(SESSION_ONE);
        for (int i = 0; i < 10; i++) {
            huge.onReplyReceived(makeReply(
                    SESSION_ONE, "h-" + i, "ok", "Aria", "msg-" + i + ":" + "x".repeat(10_000), null, "java_live"));
        }
        DialogueViewState.TranscriptCopy hugeCopy = huge.formatTranscriptCopy();
        assertTrue(hugeCopy.text().length() <= DialogueViewState.MAX_TRANSCRIPT_COPY_CHARS);
        assertEquals(hugeCopy.text(), huge.formatTranscriptForCopy());
        assertEquals(6, hugeCopy.entryCount());
        assertFalse(hugeCopy.text().contains("msg-3:"));
        assertTrue(hugeCopy.text().startsWith("Aria: msg-4:"));
        assertTrue(hugeCopy.text().contains("Aria: msg-9:"));

        // Single oversized entry keeps its tail without splitting a UTF-16 surrogate pair.
        DialogueViewState singleHuge = new DialogueViewState();
        singleHuge.onSessionChanged(SESSION_ONE);
        String tail = "y".repeat(DialogueViewState.MAX_TRANSCRIPT_COPY_CHARS - 2);
        singleHuge.onReplyReceived(makeReply(
                SESSION_ONE, "s-1", "ok", "Aria", "prefix\uD83D\uDD25" + tail, null, "java_live"));
        DialogueViewState.TranscriptCopy singleCopy = singleHuge.formatTranscriptCopy();
        assertEquals(1, singleCopy.entryCount());
        assertEquals("…" + tail, singleCopy.text());
        assertEquals(DialogueViewState.MAX_TRANSCRIPT_COPY_CHARS - 1, singleCopy.text().length());
        assertFalse(Character.isLowSurrogate(singleCopy.text().charAt(1)));
    }

    @Test
    void ctrlShiftCCopiesTranscriptAndLeavesNormalCtrlCForEditBox() throws Exception {
        Font font = createHeadlessFont();
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(SESSION_ONE);
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, SESSION_ONE);
        AriaDialogueScreen screen = new AriaDialogueScreen(
                state, port, DialogueOpenOrigin.KEYBOARD, () -> null,
                () -> presentSnapshot("aria", "Aria"), s -> {}, null);
        initScreen(screen, font, 640, 360);

        int primaryMod = Minecraft.ON_OSX ? GLFW.GLFW_MOD_SUPER : GLFW.GLFW_MOD_CONTROL;
        int ctrlShift = primaryMod | GLFW.GLFW_MOD_SHIFT;
        assertTrue(AriaDialogueScreen.isControlHeld(GLFW.GLFW_MOD_SUPER, true));
        assertFalse(AriaDialogueScreen.isControlHeld(GLFW.GLFW_MOD_CONTROL, true));
        assertTrue(AriaDialogueScreen.isControlHeld(GLFW.GLFW_MOD_CONTROL, false));
        assertFalse(AriaDialogueScreen.isControlHeld(GLFW.GLFW_MOD_SUPER, false));

        // No-op cleanly when this.minecraft == null (even with entries present).
        state.onReplyReceived(makeReply(SESSION_ONE, "r-1", "ok", "Aria", "你好 sk-copy-123456", null, "java_live"));
        assertFalse(screen.keyPressed(InputConstants.KEY_C, 0, ctrlShift));
        assertEquals("", state.getStatusNotice());

        // Attach stub Minecraft + KeyboardHandler.
        StubMinecraft mc = StubMinecraft.create(null, null);
        AtomicReference<String> clipboard = new AtomicReference<>();
        KeyboardHandler stubKeyboard = new KeyboardHandler(mc) {
            @Override
            public void setClipboard(String string) {
                clipboard.set(string);
            }
        };
        setField(Minecraft.class, mc, "keyboardHandler", stubKeyboard);
        setField(Screen.class, screen, "minecraft", mc);

        // Empty transcript does not copy or set a notice.
        state.onSessionChanged(SESSION_TWO);
        assertFalse(screen.keyPressed(InputConstants.KEY_C, 0, ctrlShift));
        assertNull(clipboard.get());
        assertEquals("", state.getStatusNotice());

        // Non-empty transcript copies redacted text and reports exact count (excluding formatting-only entries).
        state.onReplyReceived(makeReply(SESSION_TWO, "r-2", "ok", "Aria", "第一条 sk-copy-654321", null, "java_live"));
        var entriesField = DialogueViewState.class.getDeclaredField("entries");
        entriesField.setAccessible(true);
        @SuppressWarnings("unchecked")
        java.util.Deque<DialogueViewState.DialogueEntry> rawEntries =
                (java.util.Deque<DialogueViewState.DialogueEntry>) entriesField.get(state);
        rawEntries.addLast(new DialogueViewState.DialogueEntry(
                "fmt-only", DialogueViewState.EntryRole.PLAYER, "你", "§a", 1_000L, "r-fmt", "", null));
        state.onReplyReceived(makeReply(SESSION_TWO, "r-3", "ok", "Aria", "第二条", null, "java_live"));
        assertEquals(3, state.getHistoryCount());
        assertTrue(screen.keyPressed(InputConstants.KEY_C, 0, ctrlShift));
        assertEquals("Aria: 第一条 [REDACTED]\nAria: 第二条", clipboard.get());
        assertEquals("已复制当前对话记录（2 条）", screen.getStatusBannerText());
        assertEquals(3, state.getHistoryCount());

        // When capped at MAX_TRANSCRIPT_COPY_CHARS, the banner reports only the included newest entries.
        for (int i = 0; i < 10; i++) {
            state.onReplyReceived(makeReply(
                    SESSION_TWO, "big-" + i, "ok", "Aria", "big-" + i + ":" + "z".repeat(10_000), null, "java_live"));
        }
        assertEquals(13, state.getHistoryCount());
        assertTrue(screen.keyPressed(InputConstants.KEY_C, 0, ctrlShift));
        assertEquals("已复制当前对话记录（6 条）", screen.getStatusBannerText());
        assertTrue(clipboard.get().startsWith("Aria: big-4:"));
        assertTrue(clipboard.get().contains("Aria: big-9:"));

        // Normal Ctrl+C and Ctrl+Alt+Shift+C bypass transcript copy and reach EditBox.
        AtomicInteger editBoxCopyHits = new AtomicInteger();
        EditBox hooked = new EditBox(font, 0, 0, 120, 18, Component.literal("input")) {
            @Override
            public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
                if (keyCode == InputConstants.KEY_C) {
                    editBoxCopyHits.incrementAndGet();
                    return true;
                }
                return super.keyPressed(keyCode, scanCode, modifiers);
            }
        };
        setField(AriaDialogueScreen.class, screen, "inputBox", hooked);
        screen.setFocused(hooked);
        clipboard.set(null);

        assertTrue(screen.keyPressed(InputConstants.KEY_C, 0, primaryMod));
        assertTrue(screen.keyPressed(InputConstants.KEY_C, 0, ctrlShift | GLFW.GLFW_MOD_ALT));
        assertEquals(2, editBoxCopyHits.get());
        assertNull(clipboard.get());
    }

    private static void drain(StubMinecraft mc) {
        mc.sameThread = true;
        while (!mc.queuedTasks.isEmpty()) {
            Runnable next = mc.queuedTasks.remove(0);
            next.run();
        }
    }

    private static void setField(Class<?> owner, Object target, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
