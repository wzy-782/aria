package com.aria.companion.providers;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.TurnGameContextCapture.CompanionEquipmentEntry;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class Wave4BCompanionEquipmentPromptTest {

    private static final CloudProviderConfig CFG = new CloudProviderConfig(
            CloudProviderPreset.OPENAI_COMPATIBLE, "http://127.0.0.1:18080/v1", "test-model", 5_000, 512);
    private static final SessionContext SESSION = new SessionContext("s-w4b", "save-w4b", "player-w4b");

    @Test
    void entrySanitizationConstructorsAndWithersPreserveCompanionEquipment() {
        CompanionEquipmentEntry clamped = new CompanionEquipmentEntry(
                "  MAINHAND ", "Minecraft:Diamond_Sword", "  锋利\n之剑  ", 0, 9999, 1561);
        assertEquals("mainhand", clamped.slot());
        assertEquals("minecraft:diamond_sword", clamped.itemId());
        assertFalse(clamped.displayName().contains("\n"));
        assertEquals(1, clamped.count());
        assertEquals(1561, clamped.durabilityRemaining());
        assertEquals(1561, clamped.maxDamage());

        CompanionEquipmentEntry negDur = new CompanionEquipmentEntry("head", "minecraft:iron_helmet", "头盔", -3, -5, 165);
        assertEquals(1, negDur.count());
        assertEquals(0, negDur.durabilityRemaining());
        assertEquals(165, negDur.maxDamage());

        CompanionEquipmentEntry nonDamageable = new CompanionEquipmentEntry("offhand", "minecraft:torch", "火把", 16, 42, -1);
        assertEquals(16, nonDamageable.count());
        assertEquals(0, nonDamageable.durabilityRemaining());
        assertEquals(0, nonDamageable.maxDamage());

        MainHandCaptureResult mh = MainHandCaptureResult.empty("minecraft:overworld", 1_000L);
        // 16-, 19-, 23-, 25-arg constructors all default companionEquipment to empty.
        TurnGameContextCapture c16 = new TurnGameContextCapture(
                mh, null, List.of(), List.of(), EvidenceStatus.VERIFIED_CURRENT,
                "none", "", "", null, null, null, null, null, 1_000L, "minecraft:overworld", List.of());
        TurnGameContextCapture c19 = new TurnGameContextCapture(
                mh, null, List.of(), List.of(), EvidenceStatus.VERIFIED_CURRENT,
                "none", "", "", null, null, null, null, null, 1_000L, "minecraft:overworld", List.of(),
                null, null, "minecraft:plains");
        TurnGameContextCapture c23 = new TurnGameContextCapture(
                mh, null, List.of(), List.of(), EvidenceStatus.VERIFIED_CURRENT,
                "none", "", "", null, null, null, null, null, 1_000L, "minecraft:overworld", List.of(),
                null, null, "minecraft:plains", "平原", List.of("村庄"), "清晨", "晴朗");
        TurnGameContextCapture c25 = new TurnGameContextCapture(
                mh, null, List.of(), List.of(), EvidenceStatus.VERIFIED_CURRENT,
                "none", "", "", null, null, null, null, null, 1_000L, "minecraft:overworld", List.of(),
                null, null, "minecraft:plains", "平原", List.of("村庄"), "清晨", "晴朗", 24_000L, "FOLLOW");
        assertTrue(c16.companionEquipment().isEmpty());
        assertTrue(c19.companionEquipment().isEmpty());
        assertTrue(c23.companionEquipment().isEmpty());
        assertTrue(c25.companionEquipment().isEmpty());

        // 26-arg filters null, blank slot/itemId, minecraft:air, and caps at 6.
        List<CompanionEquipmentEntry> raw = Arrays.asList(
                null,
                new CompanionEquipmentEntry("", "minecraft:iron_helmet", "空槽", 1, 0, 0),
                new CompanionEquipmentEntry("head", "   ", "空物品", 1, 0, 0),
                new CompanionEquipmentEntry("head", "minecraft:air", "空气", 1, 0, 0),
                new CompanionEquipmentEntry("head", "minecraft:iron_helmet", "铁头盔", 1, 160, 165),
                new CompanionEquipmentEntry("chest", "minecraft:iron_chestplate", "铁胸甲", 1, 240, 240),
                new CompanionEquipmentEntry("legs", "minecraft:iron_leggings", "铁护腿", 1, 225, 225),
                new CompanionEquipmentEntry("feet", "minecraft:iron_boots", "铁靴子", 1, 195, 195),
                new CompanionEquipmentEntry("mainhand", "minecraft:iron_sword", "铁剑", 1, 250, 250),
                new CompanionEquipmentEntry("offhand", "minecraft:torch", "火把", 12, 0, 0),
                new CompanionEquipmentEntry("extra", "minecraft:shield", "多余盾牌", 1, 336, 336));
        TurnGameContextCapture c26 = new TurnGameContextCapture(
                mh, null, List.of(), List.of(), EvidenceStatus.VERIFIED_CURRENT,
                "none", "", "", null, null, null, null, null, 1_000L, "minecraft:overworld", List.of(),
                null, null, "minecraft:plains", "平原", List.of(), "清晨", "晴朗", 24_000L, "FOLLOW", raw);
        assertEquals(TurnGameContextCapture.MAX_COMPANION_EQUIPMENT, c26.companionEquipment().size());
        assertEquals("head", c26.companionEquipment().get(0).slot());
        assertEquals("offhand", c26.companionEquipment().get(5).slot());

        // All with* helpers preserve companionEquipment; withCompanionEquipment replaces/clears.
        TurnGameContextCapture chained = c16.withCompanionEquipment(c26.companionEquipment())
                .withPerceptions(null, null, "minecraft:forest")
                .withLocationContext("森林", List.of("哨塔"), "正午", "小雨")
                .withWorldClockAndMode(48_000L, "STAY");
        assertEquals(c26.companionEquipment(), chained.companionEquipment());
        assertEquals("STAY", chained.companionMode());
        assertTrue(chained.withCompanionEquipment(null).companionEquipment().isEmpty());
    }

    @Test
    void serializesCompanionEquipmentOnlyWhenPresentWithZeroSystemPromptChange() {
        TurnGameContextCapture emptyCtx = TurnGameContextCapture.fromMainHand(
                MainHandCaptureResult.empty("minecraft:overworld", 1_000L));
        NativeTurnRequest withoutEquip = baseRequest("你好").withGameContext(emptyCtx);
        JsonObject payloadWithout = CloudPromptAssembler.buildTurnRequestPayload(CFG, withoutEquip);
        assertFalse(userContextOf(payloadWithout).has("companion_equipment"));

        List<CompanionEquipmentEntry> equip = List.of(
                new CompanionEquipmentEntry(
                        "mainhand", "minecraft:diamond_sword",
                        "星刃 (1200, 64, -3400) sk-1234567890abcdefghijklmnop", 1, 1200, 1561),
                new CompanionEquipmentEntry("offhand", "minecraft:torch", "火把", 8, 0, 0),
                new CompanionEquipmentEntry("head", "minecraft:carved_pumpkin", "雕刻南瓜", 1, 0, 0));
        NativeTurnRequest withEquip = baseRequest("你好").withGameContext(emptyCtx.withCompanionEquipment(equip));
        JsonObject payloadWith = CloudPromptAssembler.buildTurnRequestPayload(CFG, withEquip);

        // messages[0] must remain byte-identical with and without companion_equipment.
        String sysWithout = payloadWithout.getAsJsonArray("messages").get(0).toString();
        String sysWith = payloadWith.getAsJsonArray("messages").get(0).toString();
        assertArrayEquals(
                sysWithout.getBytes(StandardCharsets.UTF_8),
                sysWith.getBytes(StandardCharsets.UTF_8));

        JsonArray arr = userContextOf(payloadWith).getAsJsonArray("companion_equipment");
        assertNotNull(arr);
        assertEquals(3, arr.size());

        JsonObject sword = arr.get(0).getAsJsonObject();
        assertEquals("mainhand", sword.get("slot").getAsString());
        assertEquals("minecraft:diamond_sword", sword.get("item_id").getAsString());
        String swordName = sword.get("display_name").getAsString();
        assertTrue(swordName.contains("星刃"));
        assertFalse(swordName.contains("1200"));
        assertFalse(swordName.contains("-3400"));
        assertFalse(swordName.contains("sk-1234567890"));
        assertFalse(sword.has("count"), "count must be omitted when == 1");
        assertEquals(1200, sword.get("durability_remaining").getAsInt());
        assertEquals(1561, sword.get("max_damage").getAsInt());
        assertTrue(sword.get("untrusted").getAsBoolean());

        JsonObject torch = arr.get(1).getAsJsonObject();
        assertEquals(8, torch.get("count").getAsInt());
        assertFalse(torch.has("durability_remaining"));
        assertFalse(torch.has("max_damage"));
        assertTrue(torch.get("untrusted").getAsBoolean());

        JsonObject pumpkin = arr.get(2).getAsJsonObject();
        assertFalse(pumpkin.has("count"));
        assertFalse(pumpkin.has("durability_remaining"));
        assertFalse(pumpkin.has("max_damage"));
        assertTrue(pumpkin.get("untrusted").getAsBoolean());

        // Lyra + PENDING_OBSERVATION_SYSTEM_RULE stays <= 11,000 UTF-8 bytes and byte-identical with equipment.
        PendingCompanionObservation pending = new PendingCompanionObservation(
                "obs-w4b", PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "demo:lantern", "Lantern", "前方", 0, 0, 0, false,
                "有盏陌生灯笼", "前方有盏灯笼", CompanionMood.CURIOUS, 1_000L, 61_000L);
        NativeTurnRequest lyraBase = withoutEquip.withCompanionId(PlanningCompanionId.LYRA.id())
                .withPendingObservation(pending);
        NativeTurnRequest lyraEquip = withEquip.withCompanionId(PlanningCompanionId.LYRA.id())
                .withPendingObservation(pending);
        String lyraSysBase = CloudPromptAssembler.buildTurnRequestPayload(CFG, lyraBase)
                .getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString();
        String lyraSysEquip = CloudPromptAssembler.buildTurnRequestPayload(CFG, lyraEquip)
                .getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString();
        assertEquals(lyraSysBase, lyraSysEquip);
        int lyraBytes = lyraSysEquip.getBytes(StandardCharsets.UTF_8).length;
        assertTrue(lyraBytes <= 11_000, "Lyra system prompt + pending rule exceeded 11,000 B: " + lyraBytes);

        // Split/zero-width/UUID-shaped secrets are scrubbed via redactAndScrubDisplayName and empty names
        // fall back to item_id. (Note: §s/§k-prefixed raw names are scrubbed by SnapshotCapture before
        // CompanionEquipmentEntry runs InstalledModMetadata.sanitizeInline; see Wave4BGameHelpersTest.)
        List<CompanionEquipmentEntry> splitEquip = List.of(
                new CompanionEquipmentEntry("head", "minecraft:iron_helmet", "sk-abc§adefghijklmnop", 1, 0, 0),
                new CompanionEquipmentEntry("chest", "minecraft:iron_chestplate", "sk-abc\u200Bdefghijklmnop", 1, 0, 0),
                new CompanionEquipmentEntry("legs", "minecraft:iron_leggings", "sk-123456\u180E7890secretkey", 1, 0, 0),
                new CompanionEquipmentEntry("feet", "minecraft:iron_boots", "sk-123456\u034F7890secretkey", 1, 0, 0),
                new CompanionEquipmentEntry("mainhand", "minecraft:iron_sword",
                        "sk-§a12345678-1234-1234-1234-1234567890ab-secrettail", 1, 0, 0),
                new CompanionEquipmentEntry("offhand", "minecraft:shield", "(1200, 64, -3400)", 1, 0, 0));
        JsonArray splitArr = userContextOf(CloudPromptAssembler.buildTurnRequestPayload(
                CFG, baseRequest("你好").withGameContext(emptyCtx.withCompanionEquipment(splitEquip))))
                .getAsJsonArray("companion_equipment");
        assertEquals("[REDACTED]", splitArr.get(0).getAsJsonObject().get("display_name").getAsString());
        assertEquals("[REDACTED]", splitArr.get(1).getAsJsonObject().get("display_name").getAsString());
        assertEquals("[REDACTED]", splitArr.get(2).getAsJsonObject().get("display_name").getAsString());
        assertEquals("[REDACTED]", splitArr.get(3).getAsJsonObject().get("display_name").getAsString());
        assertEquals("[REDACTED]", splitArr.get(4).getAsJsonObject().get("display_name").getAsString());
        assertEquals("minecraft:shield", splitArr.get(5).getAsJsonObject().get("display_name").getAsString());
    }

    @Test
    void trimsTrailingCompanionEquipmentAndRemovesKeyAtRequestByteCap() {
        String[] slots = {"head", "chest", "legs", "feet", "mainhand", "offhand"};
        List<CompanionEquipmentEntry> six = new ArrayList<>();
        for (int i = 0; i < slots.length; i++) {
            six.add(new CompanionEquipmentEntry(
                    slots[i], "minecraft:item_" + i, "EQUIP_" + i + "_" + "x".repeat(80), 2 + i, 100, 200));
        }
        TurnGameContextCapture emptyCtx = TurnGameContextCapture.fromMainHand(
                MainHandCaptureResult.empty("minecraft:overworld", 1_000L));
        TurnGameContextCapture equipCtx = emptyCtx.withCompanionEquipment(six);

        int baseBytes = payloadBytes(CloudPromptAssembler.buildTurnRequestPayload(
                CFG, baseRequest("a").withGameContext(emptyCtx)));
        int fullBytes = payloadBytes(CloudPromptAssembler.buildTurnRequestPayload(
                CFG, baseRequest("a").withGameContext(equipCtx)));
        int equipOverhead = fullBytes - baseBytes;
        assertTrue(equipOverhead > 600, "Expected sizable companion_equipment overhead, got " + equipOverhead);

        int cap = OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES;

        // Leave room for roughly half of the 6 entries -> trailing entries trimmed, head preserved.
        int partialPad = cap - baseBytes - (equipOverhead / 2);
        JsonObject partialPayload = CloudPromptAssembler.buildTurnRequestPayload(
                CFG, baseRequest("a".repeat(1 + partialPad)).withGameContext(equipCtx));
        assertTrue(payloadBytes(partialPayload) <= cap, "Partial payload must stay within byte cap");
        JsonObject partialCtx = userContextOf(partialPayload);
        assertTrue(partialCtx.has("companion_equipment"), "Expected partial companion_equipment to remain");
        JsonArray partialArr = partialCtx.getAsJsonArray("companion_equipment");
        assertTrue(partialArr.size() >= 1 && partialArr.size() < 6,
                "Expected 1..5 retained entries, got " + partialArr.size());
        assertEquals("head", partialArr.get(0).getAsJsonObject().get("slot").getAsString());
        assertEquals(slots[partialArr.size() - 1],
                partialArr.get(partialArr.size() - 1).getAsJsonObject().get("slot").getAsString());

        // Leave almost zero headroom -> all entries trimmed and key removed.
        int fullTrimPad = cap - baseBytes - 10;
        JsonObject fullTrimPayload = CloudPromptAssembler.buildTurnRequestPayload(
                CFG, baseRequest("a".repeat(1 + fullTrimPad)).withGameContext(equipCtx));
        assertTrue(payloadBytes(fullTrimPayload) <= cap, "Fully trimmed payload must stay within byte cap");
        assertFalse(userContextOf(fullTrimPayload).has("companion_equipment"),
                "companion_equipment key must be removed once all entries are trimmed");
    }

    private static NativeTurnRequest baseRequest(String message) {
        return NativeTurnRequest.fromCapture(
                "req-w4b", SESSION, message, false,
                MainHandCaptureResult.empty("minecraft:overworld", 1_000L));
    }

    private static int payloadBytes(JsonObject payload) {
        return ProtocolConstants.GSON.toJson(payload).getBytes(StandardCharsets.UTF_8).length;
    }

    private static JsonObject userContextOf(JsonObject payload) {
        JsonArray msgs = payload.getAsJsonArray("messages");
        String raw = msgs.get(msgs.size() - 1).getAsJsonObject().get("content").getAsString();
        return JsonParser.parseString(raw).getAsJsonObject();
    }
}
