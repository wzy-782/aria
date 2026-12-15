package com.aria.companion.protocol;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.AriaConfig;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class ProtocolContractTest {

    private static Path fixturesDir() {
        return Path.of("..").resolve("contracts").resolve("fixtures").normalize();
    }

    @Test
    void parsesChineseDialogueRoundtripFixture() throws Exception {
        String raw = Files.readString(fixturesDir().resolve("chinese_dialogue_roundtrip.json"), StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(raw).getAsJsonObject();

        AriaProtocolModels.PlayerMessageRequest req = ProtocolConstants.GSON.fromJson(
                root.get("request"), AriaProtocolModels.PlayerMessageRequest.class);
        AriaProtocolModels.CompanionReplyResponse resp = ProtocolConstants.GSON.fromJson(
                root.get("response"), AriaProtocolModels.CompanionReplyResponse.class);

        assertEquals(ProtocolConstants.SCHEMA_VERSION, req.schemaVersion);
        assertEquals("我们接下来干嘛？", req.message);
        assertEquals("req-cn-001", resp.requestId);
        assertEquals("NONE", resp.action.type);
        assertFalse(resp.dialogue.isBlank());
        assertEquals(3, resp.evidence.size());
    }

    @Test
    void detectsStaleSessionAndRejectsInvalidActions() throws Exception {
        String staleRaw = Files.readString(fixturesDir().resolve("stale_session.json"), StandardCharsets.UTF_8);
        JsonObject staleRoot = JsonParser.parseString(staleRaw).getAsJsonObject();
        JsonObject activeObj = staleRoot.getAsJsonObject("active_client_context");
        SessionContext active = new SessionContext(
                activeObj.get("session_id").getAsString(),
                activeObj.get("save_id").getAsString(),
                activeObj.get("player_uuid").getAsString());
        AriaProtocolModels.CompanionReplyResponse late = ProtocolConstants.GSON.fromJson(
                staleRoot.get("late_reply"), AriaProtocolModels.CompanionReplyResponse.class);
        assertFalse(active.matches(late.sessionId, late.saveId, late.playerUuid));

        assertEquals(
                ActionAllowlist.ValidationResult.REJECTED_INVALID,
                ActionAllowlist.validate("RUN_COMMAND", "帮我刷装备", false));
        assertEquals(
                ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED,
                ActionAllowlist.validate("FOLLOW", "我们在讨论要不要让你跟着下矿？", false));
        assertEquals(
                ActionAllowlist.ValidationResult.ALLOWED,
                ActionAllowlist.validate("FOLLOW", "跟我来", false));
        assertEquals(
                ActionAllowlist.ValidationResult.ALLOWED,
                ActionAllowlist.validate("STAY", "在这里等我", false));
        assertEquals(
                ActionAllowlist.ValidationResult.ALLOWED,
                ActionAllowlist.validate("FOLLOW", "", true));
    }

    @Test
    void enforcesLoopbackConfigOnly() {
        assertTrue(AriaConfig.isLoopback("127.0.0.1"));
        assertTrue(AriaConfig.isLoopback("localhost"));
        assertFalse(AriaConfig.isLoopback("0.0.0.0"));
        assertThrows(IllegalArgumentException.class,
                () -> new AriaConfig("0.0.0.0", 8765, Path.of("secret.token"), 5000));
    }
}
