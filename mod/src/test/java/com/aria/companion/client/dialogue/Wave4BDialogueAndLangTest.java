package com.aria.companion.client.dialogue;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueActionPort;
import com.aria.companion.protocol.SessionContext;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class Wave4BDialogueAndLangTest {

    private static final SessionContext SESSION = new SessionContext("s-ui", "save-ui", "player-ui");

    private static final Map<String, Integer> W4B_LANG_KEYS = new LinkedHashMap<>();
    static {
        W4B_LANG_KEYS.put("message.aria.first_join_hint", 1);
        W4B_LANG_KEYS.put("message.aria.first_join_no_safe_spot", 1);
        W4B_LANG_KEYS.put("message.aria.memory_status", 7);
        W4B_LANG_KEYS.put("message.aria.memory_exported", 2);
        W4B_LANG_KEYS.put("message.aria.memory_export_failed", 1);
        W4B_LANG_KEYS.put("message.aria.memory_reset_prompt", 1);
        W4B_LANG_KEYS.put("message.aria.memory_reset_done", 1);
        W4B_LANG_KEYS.put("message.aria.memory_reset_failed", 1);
    }

    @Test
    void submitDraftHandlesExactSilentModeOfflineOnlineAndWhilePending() {
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(SESSION);
        state.setActiveSpeakerName("Ember");

        // Null port -> LOCAL_CONTROL_UNAVAILABLE and draft preserved.
        state.setDraftInput("先别主动说话");
        assertEquals(DialogueViewState.SubmitOutcome.LOCAL_CONTROL_UNAVAILABLE, state.submitDraft(null, false));
        assertEquals("先别主动说话", state.getDraftInput());
        assertEquals("本地同伴控制暂不可用。", state.getStatusNotice());
        assertTrue(state.getEntries().isEmpty());

        StubPort port = new StubPort();

        // Offline: still handled locally with 0 sendMessage calls and exact toggleSilentMode wording.
        state.onConnectionStateChanged(ConnectionState.OFFLINE, "offline");
        assertEquals(DialogueViewState.SubmitOutcome.LOCAL_CONTROL_HANDLED, state.submitDraft(port, false));
        assertTrue(state.isSilentMode());
        assertTrue(port.silent);
        assertEquals("", state.getDraftInput());
        assertTrue(port.sentMessages.isEmpty());
        assertEquals(2, state.getEntries().size());
        assertEquals(DialogueViewState.EntryRole.PLAYER, state.getEntries().get(0).role());
        assertEquals("先别主动说话", state.getEntries().get(0).text());
        assertEquals(DialogueViewState.EntryRole.SYSTEM, state.getEntries().get(1).role());
        assertEquals("已开启免打扰：Ember 仅在你主动提问时回复。", state.getEntries().get(1).text());

        // Online + pending: still handled locally with 0 sendMessage calls.
        state.onConnectionStateChanged(ConnectionState.CONNECTED_LIVE, "ok");
        state.onPendingChanged(true, "req-inflight");
        state.setDraftInput("可以主动说话了！");
        assertEquals(DialogueViewState.SubmitOutcome.LOCAL_CONTROL_HANDLED, state.submitDraft(port, false));
        assertFalse(state.isSilentMode());
        assertFalse(port.silent);
        assertEquals("", state.getDraftInput());
        assertTrue(port.sentMessages.isEmpty());
        assertEquals("已关闭免打扰：已解除环境观察暂停。",
                state.getEntries().get(state.getEntries().size() - 1).text());

        // Verify exact parity with toggleSilentMode wording.
        DialogueViewState ref = new DialogueViewState();
        ref.setActiveSpeakerName("Ember");
        ref.toggleSilentMode(new StubPort());
        assertEquals(ref.getStatusNotice(), state.getEntries().get(1).text());
        ref.toggleSilentMode(new StubPort());
        assertEquals(ref.getStatusNotice(), state.getEntries().get(3).text());

        // Embedded sentence while online (not pending) still goes to sendMessage.
        state.onPendingChanged(false, "");
        state.setDraftInput("现在先别主动说话好吗");
        state.submitDraft(port, false);
        assertEquals(List.of("现在先别主动说话好吗"), port.sentMessages);
        assertFalse(state.isSilentMode());
    }

    @Test
    void onCompanionModeChangedUpdatesStateWithoutChatEntryAndUxHooksForward() {
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(SESSION);
        AtomicInteger changes = new AtomicInteger();
        state.setChangeListener(changes::incrementAndGet);

        state.onCompanionModeChanged(AllowedActionType.STAY);
        assertEquals(Optional.of(AllowedActionType.STAY), state.getLastVerifiedModeAction());
        assertEquals(1, changes.get());
        assertTrue(state.getEntries().isEmpty());

        state.onCompanionModeChanged(AllowedActionType.FOLLOW);
        assertEquals(Optional.of(AllowedActionType.FOLLOW), state.getLastVerifiedModeAction());
        assertEquals(2, changes.get());
        assertTrue(state.getEntries().isEmpty());

        // Non-movement / null ignored.
        state.onCompanionModeChanged(AllowedActionType.LOOK_AT_PLAYER);
        state.onCompanionModeChanged(AllowedActionType.NONE);
        state.onCompanionModeChanged(null);
        assertEquals(Optional.of(AllowedActionType.FOLLOW), state.getLastVerifiedModeAction());
        assertEquals(2, changes.get());

        // Ignored once session ended.
        state.onSessionChanged(null);
        int afterEnd = changes.get();
        state.onCompanionModeChanged(AllowedActionType.STAY);
        assertEquals(Optional.empty(), state.getLastVerifiedModeAction());
        assertEquals(afterEnd, changes.get());

        // UxClientHooks.ClientThreadUiCallback forwards onCompanionModeChanged.
        try {
            UxClientHooks.getUiCallback().onSessionChanged(SESSION);
            UxClientHooks.getUiCallback().onCompanionModeChanged(AllowedActionType.STAY);
            assertEquals(Optional.of(AllowedActionType.STAY), UxClientHooks.getViewState().getLastVerifiedModeAction());
            UxClientHooks.getUiCallback().onCompanionModeChanged(AllowedActionType.FOLLOW);
            assertEquals(Optional.of(AllowedActionType.FOLLOW), UxClientHooks.getViewState().getLastVerifiedModeAction());
        } finally {
            UxClientHooks.getUiCallback().onSessionChanged(null);
        }
    }

    @Test
    void langFilesHaveExactParityForWave4BKeysAndNoForbiddenTerms() throws IOException {
        Map<String, String> zh = loadLang("zh_cn.json");
        Map<String, String> en = loadLang("en_us.json");

        assertTrue(zh.size() >= 137, "Expected at least 137 lang keys, got " + zh.size());
        assertEquals(zh.size(), en.size());
        assertEquals(List.copyOf(zh.keySet()), List.copyOf(en.keySet()));

        List<String> forbidden = List.of(
                "装备栏", "装备页", "好感度", "关系值", "curios", "relationship", "affinity", "affection");
        for (String key : zh.keySet()) {
            String zv = zh.get(key);
            String ev = en.get(key);
            assertEquals(countOccurrences(zv, "%s"), countOccurrences(ev, "%s"),
                    "%s placeholder mismatch for key " + key);
            for (String term : forbidden) {
                assertFalse(zv.toLowerCase(Locale.ROOT).contains(term), "zh_cn " + key + " contains " + term);
                assertFalse(ev.toLowerCase(Locale.ROOT).contains(term), "en_us " + key + " contains " + term);
            }
        }

        for (Map.Entry<String, Integer> entry : W4B_LANG_KEYS.entrySet()) {
            String key = entry.getKey();
            int expected = entry.getValue();
            assertTrue(zh.containsKey(key), "Missing zh_cn key: " + key);
            assertTrue(en.containsKey(key), "Missing en_us key: " + key);
            assertFalse(zh.get(key).isBlank(), "Blank zh_cn key: " + key);
            assertFalse(en.get(key).isBlank(), "Blank en_us key: " + key);
            assertEquals(expected, countOccurrences(zh.get(key), "%s"), "zh_cn %s count for " + key);
            assertEquals(expected, countOccurrences(en.get(key), "%s"), "en_us %s count for " + key);
        }
    }

    private static Map<String, String> loadLang(String fileName) throws IOException {
        Path path = Path.of("src/main/resources/assets/aria/lang", fileName);
        if (!Files.isRegularFile(path)) {
            path = Path.of("mod/src/main/resources/assets/aria/lang", fileName);
        }
        JsonObject obj = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
            out.put(e.getKey(), e.getValue().getAsString());
        }
        return out;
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

    private static final class StubPort implements DialogueActionPort {
        final List<String> sentMessages = new ArrayList<>();
        boolean silent = false;

        @Override
        public String sendMessage(String text, boolean detailRequested) {
            sentMessages.add(text);
            return "req-" + sentMessages.size();
        }

        @Override
        public boolean cancelActiveRequest() {
            return false;
        }

        @Override
        public boolean issueLocalControl(AllowedActionType action) {
            return true;
        }

        @Override
        public void setSilentMode(boolean silent) {
            this.silent = silent;
        }

        @Override
        public boolean isSilentMode() {
            return this.silent;
        }

        @Override
        public boolean summonOrCallCompanion() {
            return true;
        }

        @Override
        public ConnectionState getConnectionState() {
            return ConnectionState.CONNECTED_LIVE;
        }

        @Override
        public Optional<SessionContext> getActiveSession() {
            return Optional.of(SESSION);
        }
    }
}
