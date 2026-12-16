package com.aria.companion.providers;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CompletenessInfo;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandState;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

class OfflineTestModelProviderTest {

    private static final SessionContext SESSION_A =
            new SessionContext("sess-j1-alpha-001", "save-j1-alpha-0001", "11111111-2222-3333-4444-555555555555");

    private static Path fixturePath() {
        return Path.of("..").resolve("contracts").resolve("fixtures").resolve("j1_offline_item_qa.json").normalize();
    }

    @Test
    void declaresExplicitOfflineTestIdentity() {
        OfflineTestModelProvider provider = new OfflineTestModelProvider();
        assertEquals("offline_test_provider", provider.providerId());
        assertEquals("java_offline_test", provider.modeTag());
        assertTrue(provider.isTestProvider());
    }

    @Test
    void satisfiesFrozenJ1OfflineFixtureForCompassBrassHandAndEmptyHand() throws Exception {
        String raw = Files.readString(fixturePath(), StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
        JsonObject sessions = root.getAsJsonObject("sessions");
        JsonArray cases = root.getAsJsonArray("cases");

        OfflineTestModelProvider provider = new OfflineTestModelProvider();
        String compassDialogue = null;
        String brassHandDialogue = null;

        for (JsonElement elem : cases) {
            JsonObject tc = elem.getAsJsonObject();
            if (!"JAVA_OFFLINE_TEST".equals(tc.get("mode").getAsString())) {
                continue;
            }
            String caseId = tc.get("case_id").getAsString();
            JsonObject sessObj = sessions.getAsJsonObject(tc.get("session").getAsString());
            SessionContext session = new SessionContext(
                    sessObj.get("session_id").getAsString(),
                    sessObj.get("save_id").getAsString(),
                    sessObj.get("player_uuid").getAsString());

            HeldItemSnapshot held = parseHeldItem(tc.getAsJsonObject("main_hand"));
            NativeTurnRequest req = new NativeTurnRequest(
                    "req-" + caseId,
                    session,
                    tc.get("player_message").getAsString(),
                    false,
                    held,
                    System.currentTimeMillis(),
                    "minecraft:overworld",
                    List.of());

            AriaProtocolModels.CompanionReplyResponse reply =
                    provider.generateReply(req, CancellationToken.NONE).join();

            JsonObject expected = tc.getAsJsonObject("expected");
            assertEquals(ProtocolConstants.SCHEMA_VERSION, reply.schemaVersion);
            assertEquals(req.requestId(), reply.requestId);
            assertEquals(session.sessionId(), reply.sessionId);
            assertEquals(session.saveId(), reply.saveId);
            assertEquals(session.playerUuid(), reply.playerUuid);
            assertTrue(reply.timestampMs > 0L);
            assertEquals(expected.get("status").getAsString(), reply.status);
            assertEquals("Aria", reply.speaker);
            assertEquals(expected.get("mode").getAsString(), reply.mode);
            assertNotNull(reply.action);
            assertEquals("NONE", reply.action.type);
            assertNotNull(reply.usage);
            assertFalse(reply.usage.providerReported);
            assertNull(reply.usage.totalTokens);
            assertEquals(0, reply.usage.inferenceRequests);
            assertTrue(reply.dialogue.contains("[离线测试模式]"), "Reply must visibly tag offline test mode");

            for (JsonElement must : expected.getAsJsonArray("must_contain")) {
                String token = must.getAsString();
                assertTrue(
                        reply.dialogue.contains(token),
                        "Case " + caseId + " dialogue missing '" + token + "': " + reply.dialogue);
            }
            if (expected.has("must_not_contain")) {
                for (JsonElement mustNot : expected.getAsJsonArray("must_not_contain")) {
                    String forbidden = mustNot.getAsString();
                    assertFalse(
                            reply.dialogue.contains(forbidden),
                            "Case " + caseId + " dialogue leaked '" + forbidden + "': " + reply.dialogue);
                }
            }

            if ("j1_item_a_vanilla_compass".equals(caseId)) {
                compassDialogue = reply.dialogue;
            } else if ("j1_item_b_modded_brass_hand".equals(caseId)) {
                brassHandDialogue = reply.dialogue;
            }
        }

        assertNotNull(compassDialogue);
        assertNotNull(brassHandDialogue);
        assertNotEquals(compassDialogue, brassHandDialogue);
    }

    @Test
    void includesDurabilityAndEnchantmentsAndSanitizesUntrustedNames() {
        OfflineTestModelProvider provider = new OfflineTestModelProvider();
        HeldItemSnapshot pickaxe = HeldItemSnapshot.of(
                "minecraft:diamond_pickaxe",
                "§b附魔\n钻石镐\u0007",
                1,
                120,
                1561,
                List.of("minecraft:efficiency:4", "minecraft:unbreaking:3"),
                Map.of());

        NativeTurnRequest req = new NativeTurnRequest(
                "req-pick-1",
                SESSION_A,
                "这个有什么用？",
                false,
                pickaxe,
                System.currentTimeMillis(),
                "minecraft:overworld",
                List.of());

        AriaProtocolModels.CompanionReplyResponse reply =
                provider.generateReply(req, CancellationToken.NONE).join();

        assertTrue(reply.dialogue.contains("[离线测试模式]"));
        assertTrue(reply.dialogue.contains("附魔 钻石镐"));
        assertTrue(reply.dialogue.contains("minecraft:diamond_pickaxe"));
        assertTrue(reply.dialogue.contains("1441/1561"));
        assertTrue(reply.dialogue.contains("minecraft:efficiency:4"));
        assertTrue(reply.dialogue.contains("minecraft:unbreaking:3"));
        assertFalse(reply.dialogue.contains("§"));
        assertFalse(reply.dialogue.contains("\u0007"));
    }

    @Test
    void handlesBlankDisplayNameWithoutEmptyParens() {
        OfflineTestModelProvider provider = new OfflineTestModelProvider();
        HeldItemSnapshot nameless = HeldItemSnapshot.of(
                "mekanism:atomic_disassembler", "", 1, 0, 0, List.of(), Map.of());
        NativeTurnRequest req = new NativeTurnRequest(
                "req-nameless",
                SESSION_A,
                "这个有什么用？",
                false,
                nameless,
                System.currentTimeMillis(),
                "minecraft:overworld",
                List.of());

        AriaProtocolModels.CompanionReplyResponse reply =
                provider.generateReply(req, CancellationToken.NONE).join();

        assertTrue(reply.dialogue.contains("mekanism:atomic_disassembler"));
        assertFalse(reply.dialogue.contains("（）"));
    }

    @Test
    void returnsCancelledFutureImmediatelyWhenTokenAlreadyCancelled() {
        OfflineTestModelProvider provider = new OfflineTestModelProvider();
        CancellationToken alreadyCancelled = new CancellationToken() {
            @Override
            public boolean isCancelled() {
                return true;
            }

            @Override
            public String cancellationReason() {
                return "player_cancelled";
            }

            @Override
            public void onCancel(Runnable listener) {
                if (listener != null) {
                    listener.run();
                }
            }
        };

        NativeTurnRequest req = new NativeTurnRequest(
                "req-pre-cancelled",
                SESSION_A,
                "这个有什么用？",
                false,
                HeldItemSnapshot.emptyHand(),
                System.currentTimeMillis(),
                "minecraft:overworld",
                List.of());

        CompletableFuture<AriaProtocolModels.CompanionReplyResponse> future =
                provider.generateReply(req, alreadyCancelled);

        assertTrue(future.isCancelled());
    }

    @Test
    void hasZeroNetworkLegacyHttpOrSecretReferencesInSource() throws Exception {
        Path providerSrc = Path.of("src/main/java/com/aria/companion/providers/OfflineTestModelProvider.java");
        String source = Files.readString(providerSrc, StandardCharsets.UTF_8);

        assertFalse(source.contains("java.net"));
        assertFalse(source.contains("HttpClient"));
        assertFalse(source.contains("127.0.0.1"));
        assertFalse(source.contains("8765"));
        assertFalse(source.contains("AriaHttpClient"));
        assertFalse(source.contains("ARIA_LLM_API_KEY"));
        assertFalse(source.contains(".env"));
    }

    @Test
    void distinguishesUnknownHandFromConfirmedEmptyHandAndMarksEvidenceUnverified() {
        OfflineTestModelProvider provider = new OfflineTestModelProvider();
        NativeTurnRequest unknownReq = new NativeTurnRequest(
                "req-offline-unknown",
                SESSION_A,
                "我手里拿的是什么？",
                false,
                MainHandState.UNKNOWN,
                HeldItemSnapshot.emptyHand(),
                System.currentTimeMillis(),
                "unknown",
                List.of("server_unavailable"));

        AriaProtocolModels.CompanionReplyResponse reply =
                provider.generateReply(unknownReq, CancellationToken.NONE).join();

        assertTrue(reply.dialogue.contains("无法读取主手物品状态"));
        assertFalse(reply.dialogue.contains("当前处于空手状态"));
        assertEquals(1, reply.evidence.size());
        assertTrue(reply.evidence.get(0).fact.startsWith("main_hand=unknown"));
        assertFalse(reply.evidence.get(0).verified);
    }

    @Test
    void appendsCompactKnowledgeSummaryAndEvidenceWhenKnowledgeBundlePresent() {
        OfflineTestModelProvider provider = new OfflineTestModelProvider();
        KnowledgeEvidenceBundle bundle = new KnowledgeEvidenceBundle(
                "ITEM_COUNT",
                "minecraft:iron_ingot",
                DataFreshness.verifiedCurrent(1_000L, "inventory_awareness"),
                CompletenessInfo.complete(1),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(new AggregatedItemCount(
                        "minecraft:iron_ingot", "铁锭", "plain", false, 4, 0, 8, false, List.of(), 900L)),
                List.of(),
                List.of(),
                false,
                List.of("unsupported_energy_tier"),
                List.of(),
                List.of());
        NativeTurnRequest req = new NativeTurnRequest(
                "req-offline-j3",
                SESSION_A,
                "我有多少铁锭？",
                false,
                MainHandState.EMPTY,
                HeldItemSnapshot.emptyHand(),
                System.currentTimeMillis(),
                "minecraft:overworld",
                List.of(),
                bundle);

        AriaProtocolModels.CompanionReplyResponse reply =
                provider.generateReply(req, CancellationToken.NONE).join();

        assertTrue(reply.dialogue.contains("[离线测试模式]"));
        assertTrue(reply.dialogue.contains("[J3 本地知识摘要]"));
        assertTrue(reply.dialogue.contains("携带=4"));
        assertTrue(reply.dialogue.contains("历史箱子=8"));
        assertTrue(reply.dialogue.contains("unsupported_energy_tier"));
        assertEquals(2, reply.evidence.size());
        assertEquals("ev-knowledge-req-offline-j3", reply.evidence.get(1).evidenceId);
        assertTrue(reply.evidence.get(1).verified);
    }

    private static HeldItemSnapshot parseHeldItem(JsonObject obj) {
        if (obj.get("empty").getAsBoolean()) {
            return HeldItemSnapshot.emptyHand();
        }
        List<String> enchantments = new ArrayList<>();
        for (JsonElement e : obj.getAsJsonArray("enchantments")) {
            enchantments.add(e.getAsString());
        }
        Map<String, Object> components = new LinkedHashMap<>();
        JsonObject comps = obj.getAsJsonObject("components");
        for (Map.Entry<String, JsonElement> entry : comps.entrySet()) {
            components.put(entry.getKey(), entry.getValue().toString());
        }
        return HeldItemSnapshot.of(
                obj.get("item_id").getAsString(),
                obj.get("display_name").getAsString(),
                obj.get("count").getAsInt(),
                obj.get("damage").getAsInt(),
                obj.get("max_damage").getAsInt(),
                enchantments,
                components);
    }
}
