package com.aria.companion.client.dialogue;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueActionPort;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class DialogueViewStateTest {

    private static final SessionContext SESSION_ALPHA = new SessionContext(
            "sess-alpha-001",
            "save-7c9f2a10-4b8d-4e3a-91d2-6b5f1c80e111",
            "11111111-2222-3333-4444-555555555555");

    private static final SessionContext SESSION_BETA = new SessionContext(
            "sess-beta-002",
            "save-99999999-aaaa-bbbb-cccc-dddddddddddd",
            "11111111-2222-3333-4444-555555555555");

    private static final class StubActionPort implements DialogueActionPort {
        ConnectionState state = ConnectionState.CONNECTED_FAKE;
        SessionContext session = SESSION_ALPHA;
        boolean silentMode = false;
        boolean localControlResult = true;
        boolean summonResult = true;
        String nextRequestId = "req-cn-001";
        boolean failSendWithNull = false;

        final List<String> sentMessages = new ArrayList<>();
        final List<AllowedActionType> localControls = new ArrayList<>();
        int cancelCalls = 0;

        @Override
        public String sendMessage(String text, boolean detailRequested) {
            sentMessages.add(text);
            if (failSendWithNull) {
                return null;
            }
            return nextRequestId;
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
            return summonResult;
        }

        @Override
        public ConnectionState getConnectionState() {
            return state;
        }

        @Override
        public Optional<SessionContext> getActiveSession() {
            return Optional.ofNullable(session);
        }
    }

    private static AriaProtocolModels.CompanionReplyResponse makeReply(
            SessionContext session, String requestId, String dialogue, String bubble, String mode) {
        AriaProtocolModels.CompanionReplyResponse reply = new AriaProtocolModels.CompanionReplyResponse();
        reply.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        reply.requestId = requestId;
        reply.sessionId = session.sessionId();
        reply.saveId = session.saveId();
        reply.playerUuid = session.playerUuid();
        reply.timestampMs = 1_765_793_501_200L;
        reply.status = "ok";
        reply.speaker = "Aria";
        reply.dialogue = dialogue;
        reply.overheadBubble = bubble;
        reply.mode = mode;
        return reply;
    }

    private static Path fixturesDir() {
        Path direct = Path.of("..", "contracts", "fixtures").normalize();
        if (Files.isDirectory(direct)) {
            return direct;
        }
        return Path.of("contracts", "fixtures").normalize();
    }

    @Test
    void initialStateIsCleanAndOffline() {
        AtomicLong clock = new AtomicLong(10_000L);
        OverheadBubbleState bubble = new OverheadBubbleState(clock::get);
        DialogueViewState state = new DialogueViewState(bubble, DialogueViewState.DEFAULT_MAX_HISTORY, clock::get);

        assertTrue(state.getEntries().isEmpty());
        assertEquals("", state.getDraftInput());
        assertFalse(state.isPending());
        assertNull(state.getActiveRequestId());
        assertFalse(state.wasLastRequestCancelled());
        assertFalse(state.isSilentMode());
        assertTrue(state.isOffline());
        assertEquals(ConnectionState.OFFLINE, state.getConnectionState());
        assertEquals("离线", state.getModeBadgeLabel());
        assertTrue(bubble.getActiveBubble().isEmpty());
    }

    @Test
    void chineseUnicodeSendAndFixtureReplyRoundtripUpdatesHistoryAndBadges() throws Exception {
        AtomicLong clock = new AtomicLong(20_000L);
        OverheadBubbleState bubble = new OverheadBubbleState(clock::get);
        DialogueViewState state = new DialogueViewState(bubble, 80, clock::get);
        StubActionPort port = new StubActionPort();
        port.state = ConnectionState.CONNECTED_LIVE;
        port.nextRequestId = "req-cn-001";

        state.onSessionChanged(SESSION_ALPHA);
        state.onConnectionStateChanged(ConnectionState.CONNECTED_LIVE, "ready");
        assertEquals("云端推理", state.getModeBadgeLabel());

        state.setDraftInput("我们接下来干嘛？");
        DialogueViewState.SubmitOutcome outcome = state.submitDraft(port, false);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, outcome);
        assertEquals("", state.getDraftInput());
        assertTrue(state.isPending());
        assertEquals("req-cn-001", state.getActiveRequestId());
        assertEquals(1, state.getHistoryCount());
        assertEquals("我们接下来干嘛？", state.getEntries().get(0).text());

        String raw = Files.readString(fixturesDir().resolve("chinese_dialogue_roundtrip.json"), StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
        AriaProtocolModels.CompanionReplyResponse reply = ProtocolConstants.GSON.fromJson(
                root.get("response"), AriaProtocolModels.CompanionReplyResponse.class);

        state.onReplyReceived(reply);

        assertFalse(state.isPending());
        assertNull(state.getActiveRequestId());
        assertEquals(2, state.getHistoryCount());
        assertEquals(DialogueViewState.EntryRole.ARIA, state.getEntries().get(1).role());
        assertEquals("Aria", state.getEntries().get(1).speaker());
        assertTrue(state.getEntries().get(1).text().contains("6个面包"));
        assertEquals("离线演示", state.getModeBadgeLabel());
        assertEquals("先补面盾牌，再出门探路？", bubble.getActiveText().orElseThrow());

        state.onConnectionStateChanged(ConnectionState.DEGRADED, "fallback");
        assertEquals("离线降级", state.getModeBadgeLabel());
    }

    @Test
    void wrapsLongChineseLinesAndMixedItemIdsCleanly() {
        String longChinese = "我还惦记着河对岸那座塔，上次咱俩是没吃的才折回来的，现在你包里已经有6个面包和1个 minecraft:iron_ingot 了，要不要趁天亮再去看看？";
        List<String> wrapped = DialogueViewState.wrapCjkText(longChinese, 24);

        assertTrue(wrapped.size() >= 4, "Expected multi-line wrapping for long Chinese sentence");
        for (String line : wrapped) {
            assertFalse(line.isBlank());
            assertTrue(
                    DialogueViewState.cjkVisualWidth(line) <= 24,
                    "Line exceeded max width 24: '" + line + "' (width=" + DialogueViewState.cjkVisualWidth(line) + ")");
            char first = line.charAt(0);
            assertNotEquals('，', first, "Closing punctuation should not start a wrapped line");
            assertNotEquals('。', first, "Closing punctuation should not start a wrapped line");
            assertNotEquals('？', first, "Closing punctuation should not start a wrapped line");
        }

        // Preserve explicit newlines and hard-break oversized single identifiers without overflow.
        List<String> withNewlines = DialogueViewState.wrapCjkText("第一行\n\nvery_long_modded_machine_identifier_name", 14);
        assertEquals("第一行", withNewlines.get(0));
        assertEquals("", withNewlines.get(1));
        assertTrue(withNewlines.size() >= 5);
        for (String line : withNewlines) {
            assertTrue(DialogueViewState.cjkVisualWidth(line) <= 14);
        }
    }

    @Test
    void pendingCancelDiscardsLateReply() {
        AtomicLong clock = new AtomicLong(30_000L);
        OverheadBubbleState bubble = new OverheadBubbleState(clock::get);
        DialogueViewState state = new DialogueViewState(bubble, 80, clock::get);
        StubActionPort port = new StubActionPort();
        port.nextRequestId = "req-cancel-01";

        state.onSessionChanged(SESSION_ALPHA);
        state.onConnectionStateChanged(ConnectionState.CONNECTED_FAKE, "fake");
        state.setDraftInput("河对岸的塔值得去吗？");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, state.submitDraft(port, false));
        assertTrue(state.isPending());

        assertTrue(state.cancelActiveRequest(port));
        assertFalse(state.isPending());
        assertNull(state.getActiveRequestId());
        assertTrue(state.wasLastRequestCancelled());
        assertEquals(1, port.cancelCalls);

        // Late reply for the cancelled request must be ignored.
        AriaProtocolModels.CompanionReplyResponse late = makeReply(
                SESSION_ALPHA, "req-cancel-01", "这条迟到的回复不应该出现。", "迟到气泡", "fake");
        state.onReplyReceived(late);

        assertEquals(1, state.getHistoryCount(), "Late reply for cancelled request must not append to history");
        assertTrue(bubble.getActiveBubble().isEmpty(), "Cancelled request must not populate overhead bubble");
    }

    @Test
    void sessionSwitchClearsStaleRequestAndDiscardsLateReplyFromOldSave() throws Exception {
        AtomicLong clock = new AtomicLong(40_000L);
        OverheadBubbleState bubble = new OverheadBubbleState(clock::get);
        DialogueViewState state = new DialogueViewState(bubble, 80, clock::get);
        StubActionPort port = new StubActionPort();
        port.nextRequestId = "req-alpha-001";

        state.onSessionChanged(SESSION_ALPHA);
        state.onConnectionStateChanged(ConnectionState.CONNECTED_FAKE, "fake");
        state.setDraftInput("上次那个村子在哪？");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, state.submitDraft(port, false));
        assertTrue(state.isPending());
        state.onOverheadBubble("Aria", "旧存档气泡", 5_000L);
        assertTrue(bubble.getActiveBubble().isPresent());

        // Load official stale_session.json fixture and switch to SESSION_BETA.
        String staleRaw = Files.readString(fixturesDir().resolve("stale_session.json"), StandardCharsets.UTF_8);
        JsonObject staleRoot = JsonParser.parseString(staleRaw).getAsJsonObject();
        AriaProtocolModels.CompanionReplyResponse lateOldSaveReply = ProtocolConstants.GSON.fromJson(
                staleRoot.get("late_reply"), AriaProtocolModels.CompanionReplyResponse.class);

        state.onSessionChanged(SESSION_BETA);
        assertFalse(state.isPending());
        assertNull(state.getActiveRequestId());
        assertTrue(state.getEntries().isEmpty(), "Switching saves must clear prior save dialogue history");
        assertTrue(bubble.getActiveBubble().isEmpty(), "Switching saves must clear prior save overhead bubble");

        // Late reply from SESSION_ALPHA arrives after switching to SESSION_BETA.
        state.onReplyReceived(lateOldSaveReply);
        assertTrue(state.getEntries().isEmpty(), "Late reply from old save must be discarded");
        assertTrue(bubble.getActiveBubble().isEmpty(), "Late reply from old save must not show bubble");
    }

    @Test
    void duplicateReplyIdIsIgnored() {
        AtomicLong clock = new AtomicLong(50_000L);
        OverheadBubbleState bubble = new OverheadBubbleState(clock::get);
        DialogueViewState state = new DialogueViewState(bubble, 80, clock::get);
        StubActionPort port = new StubActionPort();
        port.nextRequestId = "req-dup-01";

        state.onSessionChanged(SESSION_ALPHA);
        state.onConnectionStateChanged(ConnectionState.CONNECTED_FAKE, "fake");
        state.setDraftInput("今天带什么装备好？");
        state.submitDraft(port, false);

        AriaProtocolModels.CompanionReplyResponse reply = makeReply(
                SESSION_ALPHA, "req-dup-01", "先补一面盾牌最划算。", "先补面盾牌吧。", "fake");
        state.onReplyReceived(reply);
        state.onReplyReceived(reply);

        assertEquals(2, state.getHistoryCount(), "Duplicate reply with same requestId must be ignored");
    }

    @Test
    void draftInputIsPreservedAcrossOfflineOutageAndReconnect() {
        AtomicLong clock = new AtomicLong(60_000L);
        OverheadBubbleState bubble = new OverheadBubbleState(clock::get);
        DialogueViewState state = new DialogueViewState(bubble, 80, clock::get);
        StubActionPort port = new StubActionPort();

        state.onSessionChanged(SESSION_ALPHA);
        state.onConnectionStateChanged(ConnectionState.OFFLINE, "connection refused");
        state.setDraftInput("我想先留在附近升级装备，不想跑远。");

        // Attempting to send during outage must keep the draft intact.
        assertEquals(DialogueViewState.SubmitOutcome.OFFLINE_DRAFT_PRESERVED, state.submitDraft(port, false));
        assertEquals("我想先留在附近升级装备，不想跑远。", state.getDraftInput());
        assertFalse(state.isPending());

        // Reconnect: draft is still preserved and now sends cleanly.
        port.state = ConnectionState.CONNECTED_LIVE;
        port.nextRequestId = "req-reconnected-01";
        state.onConnectionStateChanged(ConnectionState.CONNECTED_LIVE, "ok");
        assertEquals("我想先留在附近升级装备，不想跑远。", state.getDraftInput());

        assertEquals(DialogueViewState.SubmitOutcome.SENT, state.submitDraft(port, false));
        assertEquals("", state.getDraftInput());
        assertTrue(state.isPending());

        // Transient backend drop mid-request restores unsent text if user hasn't typed a new draft.
        state.onError("req-reconnected-01", "BACKEND_OFFLINE", "本地服务连接中断。");
        assertFalse(state.isPending());
        assertEquals("我想先留在附近升级装备，不想跑远。", state.getDraftInput());
    }

    @Test
    void overheadBubbleLifecycleSanitizesTruncatesAndExpires() {
        AtomicLong clock = new AtomicLong(100_000L);
        OverheadBubbleState bubble = new OverheadBubbleState(clock::get);

        String untrusted = "§4§k危险§r\n这是一段非常非常非常非常非常非常非常非常非常非常非常非常非常非常非常非常非常非常长的话，超过四十八个字符需要安全截断！";
        assertTrue(bubble.show("Aria", untrusted, 4_000L));

        OverheadBubbleState.BubbleSnapshot active = bubble.getActiveBubble().orElseThrow();
        assertEquals("Aria", active.speaker());
        assertFalse(active.text().contains("§"), "Formatting codes must be stripped from untrusted text");
        assertFalse(active.text().contains("\n"), "Overhead bubble must be single-line");
        assertTrue(active.text().length() <= OverheadBubbleState.MAX_BUBBLE_CHARS);
        assertTrue(active.text().endsWith("…"));

        clock.addAndGet(3_999L);
        assertTrue(bubble.getActiveBubble().isPresent());

        clock.addAndGet(1L);
        assertTrue(bubble.getActiveBubble().isEmpty(), "Bubble must expire at TTL boundary");
    }

    @Test
    void directLocalControlsWorkWhileOfflineWithoutTriggeringOnDiscussion() {
        AtomicLong clock = new AtomicLong(70_000L);
        OverheadBubbleState bubble = new OverheadBubbleState(clock::get);
        DialogueViewState state = new DialogueViewState(bubble, 80, clock::get);
        StubActionPort port = new StubActionPort();
        port.state = ConnectionState.OFFLINE;

        state.onSessionChanged(SESSION_ALPHA);
        state.onConnectionStateChanged(ConnectionState.OFFLINE, "offline");

        // Button controls work directly offline.
        assertTrue(state.issueLocalControl(port, AllowedActionType.FOLLOW));
        assertTrue(state.issueLocalControl(port, AllowedActionType.STAY));
        assertTrue(state.toggleSilentMode(port));
        assertTrue(state.isSilentMode());
        assertTrue(port.isSilentMode());
        assertEquals(List.of(AllowedActionType.FOLLOW, AllowedActionType.STAY), port.localControls);

        // Typing direct local command while offline works locally.
        state.setDraftInput("跟我来");
        assertEquals(DialogueViewState.SubmitOutcome.LOCAL_CONTROL_HANDLED, state.submitDraft(port, false));
        assertEquals("", state.getDraftInput());
        assertEquals(3, port.localControls.size());

        // Discussion about following must NOT execute local movement.
        state.setDraftInput("我们在讨论要不要让你跟我来下矿？");
        assertEquals(DialogueViewState.SubmitOutcome.OFFLINE_DRAFT_PRESERVED, state.submitDraft(port, false));
        assertEquals(3, port.localControls.size(), "Discussion text must never trigger movement");
        assertEquals("我们在讨论要不要让你跟我来下矿？", state.getDraftInput());
    }

    @Test
    void historyStaysBoundedToConfiguredMax() {
        AtomicLong clock = new AtomicLong(80_000L);
        OverheadBubbleState bubble = new OverheadBubbleState(clock::get);
        DialogueViewState state = new DialogueViewState(bubble, 5, clock::get);
        state.onSessionChanged(SESSION_ALPHA);

        for (int i = 1; i <= 8; i++) {
            state.onReplyReceived(makeReply(SESSION_ALPHA, "req-" + i, "消息 " + i, "气泡 " + i, "fake"));
        }

        assertEquals(5, state.getHistoryCount());
        assertEquals("消息 4", state.getEntries().get(0).text());
        assertEquals("消息 8", state.getEntries().get(4).text());
    }

    @Test
    void worldTransitionsClearDraftAcrossAToNullToBAndDirectAToB() {
        AtomicLong clock = new AtomicLong(90_000L);
        OverheadBubbleState bubble = new OverheadBubbleState(clock::get);
        DialogueViewState state = new DialogueViewState(bubble, 80, clock::get);

        // 1. A -> null -> B (typical Minecraft leave-world to title screen, then join Save B)
        state.onSessionChanged(SESSION_ALPHA);
        state.setDraftInput("存档 A 的未发送草稿");
        assertEquals("存档 A 的未发送草稿", state.getDraftInput());

        state.onSessionChanged(null);
        assertEquals("", state.getDraftInput(), "Leaving world A must clear unsent draft immediately");

        state.onSessionChanged(SESSION_BETA);
        assertEquals("", state.getDraftInput(), "Entering world B after A -> null must never retain Save A draft");

        // 2. Direct A -> B transition without intermediate null
        state.onSessionChanged(SESSION_ALPHA);
        state.setDraftInput("再次输入存档 A 草稿");
        state.onSessionChanged(SESSION_BETA);
        assertEquals("", state.getDraftInput(), "Direct A -> B switch must clear Save A draft");

        // 3. Re-entering same save after leaving world also starts clean without leaking prior session draft
        state.setDraftInput("存档 B 草稿");
        state.onSessionChanged(null);
        state.onSessionChanged(SESSION_BETA);
        assertEquals("", state.getDraftInput());
    }
}
