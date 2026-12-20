package com.aria.companion.protocol;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * Unit tests for Wave 3 living-dialogue protocol contracts, bounds, sanitization,
 * backward-compatible constructors, additive nullable DTO fields, and interface defaults.
 */
class Wave3DialogueContractsTest {

    private static final SessionContext SESSION =
            new SessionContext("sess-w3-001", "save-w3-alpha", "11111111-2222-3333-4444-555555555555");

    private static final HeldItemSnapshot HELD_IRON = HeldItemSnapshot.of(
            "minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of());

    @Test
    void companionMoodFromIdHandlesEnglishCaseChineseAndUnknownFallback() {
        assertEquals(7, CompanionMood.values().length);

        assertEquals(CompanionMood.CALM, CompanionMood.fromId("calm"));
        assertEquals(CompanionMood.CURIOUS, CompanionMood.fromId("CURIOUS"));
        assertEquals(CompanionMood.HAPPY, CompanionMood.fromId("  Happy  "));
        assertEquals(CompanionMood.WORRIED, CompanionMood.fromId("WoRrIeD"));
        assertEquals(CompanionMood.ALERT, CompanionMood.fromId("alert"));
        assertEquals(CompanionMood.SURPRISED, CompanionMood.fromId("SURPRISED"));
        assertEquals(CompanionMood.FOCUSED, CompanionMood.fromId("focused"));

        // Chinese display labels
        assertEquals(CompanionMood.CALM, CompanionMood.fromId("平静"));
        assertEquals(CompanionMood.CURIOUS, CompanionMood.fromId(" 好奇 "));
        assertEquals(CompanionMood.HAPPY, CompanionMood.fromId("开心"));
        assertEquals(CompanionMood.WORRIED, CompanionMood.fromId("担心"));
        assertEquals(CompanionMood.ALERT, CompanionMood.fromId("警惕"));
        assertEquals(CompanionMood.SURPRISED, CompanionMood.fromId("错愕"));
        assertEquals(CompanionMood.FOCUSED, CompanionMood.fromId("专注"));

        // Labels & IDs
        assertEquals("calm", CompanionMood.CALM.id());
        assertEquals("平静", CompanionMood.CALM.displayNameZh());
        assertEquals("curious", CompanionMood.CURIOUS.id());
        assertEquals("好奇", CompanionMood.CURIOUS.displayNameZh());
        assertEquals("alert", CompanionMood.ALERT.id());
        assertEquals("警惕", CompanionMood.ALERT.displayNameZh());

        // Null, blank, and unknown fallback to CALM
        assertEquals(CompanionMood.CALM, CompanionMood.fromId(null));
        assertEquals(CompanionMood.CALM, CompanionMood.fromId(""));
        assertEquals(CompanionMood.CALM, CompanionMood.fromId("   "));
        assertEquals(CompanionMood.CALM, CompanionMood.fromId("furious"));
        assertEquals(CompanionMood.CALM, CompanionMood.fromId("愤怒"));

        // tryFromId distinguishes explicit recognized moods (including calm) from null/blank/unknown
        for (CompanionMood mood : CompanionMood.values()) {
            assertEquals(Optional.of(mood), CompanionMood.tryFromId(mood.id()));
            assertEquals(Optional.of(mood), CompanionMood.tryFromId("  " + mood.id().toUpperCase() + "  "));
            assertEquals(Optional.of(mood), CompanionMood.tryFromId(" " + mood.displayNameZh() + " "));
        }
        assertEquals(Optional.empty(), CompanionMood.tryFromId(null));
        assertEquals(Optional.empty(), CompanionMood.tryFromId(""));
        assertEquals(Optional.empty(), CompanionMood.tryFromId("   "));
        assertEquals(Optional.empty(), CompanionMood.tryFromId("\u3000"));
        assertEquals(Optional.empty(), CompanionMood.tryFromId("furious"));
        assertEquals(Optional.empty(), CompanionMood.tryFromId("愤怒"));
    }

    @Test
    void companionGestureFromIdHandlesHyphenSpaceCaseAndUnknownFallback() {
        assertEquals(6, CompanionGesture.values().length);

        assertEquals(CompanionGesture.NONE, CompanionGesture.fromId("none"));
        assertEquals(CompanionGesture.NOD, CompanionGesture.fromId("NOD"));
        assertEquals(CompanionGesture.HEAD_TILT, CompanionGesture.fromId("head_tilt"));
        assertEquals(CompanionGesture.HEAD_TILT, CompanionGesture.fromId("head-tilt"));
        assertEquals(CompanionGesture.HEAD_TILT, CompanionGesture.fromId("  Head Tilt  "));
        assertEquals(CompanionGesture.WAVE, CompanionGesture.fromId("wave"));
        assertEquals(CompanionGesture.LOOK_TARGET, CompanionGesture.fromId("look-target"));
        assertEquals(CompanionGesture.LOOK_TARGET, CompanionGesture.fromId("LOOK TARGET"));
        assertEquals(CompanionGesture.ALERT_STANCE, CompanionGesture.fromId("alert-stance"));
        assertEquals(CompanionGesture.ALERT_STANCE, CompanionGesture.fromId("alert stance"));
        assertEquals(CompanionGesture.ALERT_STANCE, CompanionGesture.fromId("alert_stance"));

        assertEquals("head_tilt", CompanionGesture.HEAD_TILT.id());
        assertEquals("look_target", CompanionGesture.LOOK_TARGET.id());
        assertEquals("alert_stance", CompanionGesture.ALERT_STANCE.id());

        assertEquals(CompanionGesture.NONE, CompanionGesture.fromId(null));
        assertEquals(CompanionGesture.NONE, CompanionGesture.fromId(""));
        assertEquals(CompanionGesture.NONE, CompanionGesture.fromId("   "));
        assertEquals(CompanionGesture.NONE, CompanionGesture.fromId("backflip"));
    }

    @Test
    void conversationHistoryEntryNormalizesRolesBoundsStripsFormattingAndHandlesOptionalNarration() {
        ConversationHistoryEntry user = ConversationHistoryEntry.user("player", "§a你好\u0007\r\n第二行", 100L);
        assertEquals(ConversationHistoryEntry.ROLE_USER, user.role());
        assertEquals("player", user.speaker());
        assertEquals("你好\n第二行", user.text());
        assertNull(user.narration());
        assertEquals(100L, user.timestampMs());

        ConversationHistoryEntry assistant = ConversationHistoryEntry.assistant(
                "§eAria\n\t ", "§b先看看背包。\u0001", "§7她略微偏头看了一眼\n工作台\u0007", 200L);
        assertEquals(ConversationHistoryEntry.ROLE_ASSISTANT, assistant.role());
        assertEquals("Aria", assistant.speaker());
        assertEquals("先看看背包。", assistant.text());
        assertEquals("她略微偏头看了一眼 工作台", assistant.narration());

        ConversationHistoryEntry ambient = ConversationHistoryEntry.ambient("Ember", "§6她听见水车转响", 300L);
        assertEquals(ConversationHistoryEntry.ROLE_AMBIENT, ambient.role());
        assertEquals("Ember", ambient.speaker());
        assertEquals("她听见水车转响", ambient.text());
        assertNull(ambient.narration());

        // Unknown/blank roles default to user; formatting-only narration becomes null; negative ts -> 0
        ConversationHistoryEntry normalized = new ConversationHistoryEntry(
                "SYSTEM", "x".repeat(100), "y".repeat(2_000), "§c§l \t\n", -50L);
        assertEquals(ConversationHistoryEntry.ROLE_USER, normalized.role());
        assertEquals(ConversationHistoryEntry.MAX_SPEAKER_CHARS, normalized.speaker().length());
        assertEquals(ConversationHistoryEntry.MAX_TEXT_CHARS, normalized.text().length());
        assertNull(normalized.narration());
        assertEquals(0L, normalized.timestampMs());

        // Narration bound <= MAX_NARRATION_CHARS
        ConversationHistoryEntry longNarration = ConversationHistoryEntry.assistant(
                "Lyra", "ok", "旁".repeat(200), 10L);
        assertNotNull(longNarration.narration());
        assertEquals(ConversationHistoryEntry.MAX_NARRATION_CHARS, longNarration.narration().length());

        // Case-insensitive valid roles
        assertEquals(
                ConversationHistoryEntry.ROLE_ASSISTANT,
                new ConversationHistoryEntry(" ASSISTANT ", "Aria", "hi", null, 1L).role());
        assertEquals(
                ConversationHistoryEntry.ROLE_AMBIENT,
                new ConversationHistoryEntry(" Ambient ", "Aria", "hi", null, 1L).role());
        assertEquals(
                ConversationHistoryEntry.ROLE_USER,
                new ConversationHistoryEntry(null, "p", "hi", null, 1L).role());
    }

    @Test
    void pendingCompanionObservationEnforcesBoundsCoordSafetyExpiryAndWithTargetPos() {
        long createdAt = 10_000L;
        PendingCompanionObservation obs = new PendingCompanionObservation(
                "obs-1\n" + "a".repeat(100),
                "Unfamiliar_Block_" + "b".repeat(100),
                "Create:Brass_Casing_" + "c".repeat(200),
                "§e黄铜机壳\n" + "d".repeat(120),
                "前方十格\t" + "e".repeat(80),
                Double.NaN,
                64.0d,
                10.0d,
                true,
                "发现陌生装置：" + "f".repeat(400),
                "§b她停下脚步看向前方：" + "g".repeat(120),
                null,
                createdAt,
                0L);

        assertEquals(64, obs.observationId().length());
        assertEquals(64, obs.category().length());
        assertEquals(obs.category().toLowerCase(), obs.category());
        assertEquals(160, obs.targetId().length());
        assertEquals(obs.targetId().toLowerCase(), obs.targetId());
        assertEquals(96, obs.targetDisplayName().length());
        assertFalse(obs.targetDisplayName().contains("§"));
        assertEquals(48, obs.relativeDirection().length());
        assertEquals(320, obs.factSummary().length());
        assertEquals(96, obs.systemNoticeText().length());
        assertFalse(obs.systemNoticeText().contains("§"));
        assertEquals(CompanionMood.CALM, obs.mood());

        // Non-finite coordinates reset hasTargetPos to false and coords to 0.0
        assertFalse(obs.hasTargetPos());
        assertEquals(0.0d, obs.targetPosX());
        assertEquals(0.0d, obs.targetPosY());
        assertEquals(0.0d, obs.targetPosZ());

        // Default TTL applied when expiresAtMs <= 0
        assertEquals(createdAt + PendingCompanionObservation.DEFAULT_TTL_MS, obs.expiresAtMs());
        assertFalse(obs.isExpired(createdAt));
        assertFalse(obs.isExpired(createdAt + PendingCompanionObservation.DEFAULT_TTL_MS));
        assertTrue(obs.isExpired(createdAt + PendingCompanionObservation.DEFAULT_TTL_MS + 1L));

        // withTargetPos sets valid finite coordinates and rejects non-finite coordinates
        PendingCompanionObservation positioned = obs.withTargetPos(12.5d, 70.0d, -34.25d);
        assertTrue(positioned.hasTargetPos());
        assertEquals(12.5d, positioned.targetPosX());
        assertEquals(70.0d, positioned.targetPosY());
        assertEquals(-34.25d, positioned.targetPosZ());
        assertEquals(obs.observationId(), positioned.observationId());
        assertEquals(obs.systemNoticeText(), positioned.systemNoticeText());

        PendingCompanionObservation infPos = positioned.withTargetPos(1.0d, Double.POSITIVE_INFINITY, 2.0d);
        assertFalse(infPos.hasTargetPos());
        assertEquals(0.0d, infPos.targetPosX());
        assertEquals(0.0d, infPos.targetPosY());
        assertEquals(0.0d, infPos.targetPosZ());

        // withTargetId sanitizes/lowercases/bounds targetId and preserves all other fields
        PendingCompanionObservation retargeted = positioned.withTargetId("§aCreate:Mechanical_Mixer\n");
        assertEquals("create:mechanical_mixer", retargeted.targetId());
        assertEquals(positioned.observationId(), retargeted.observationId());
        assertEquals(positioned.category(), retargeted.category());
        assertEquals(positioned.targetDisplayName(), retargeted.targetDisplayName());
        assertEquals(positioned.relativeDirection(), retargeted.relativeDirection());
        assertTrue(retargeted.hasTargetPos());
        assertEquals(12.5d, retargeted.targetPosX());
        assertEquals(70.0d, retargeted.targetPosY());
        assertEquals(-34.25d, retargeted.targetPosZ());
        assertEquals(positioned.factSummary(), retargeted.factSummary());
        assertEquals(positioned.systemNoticeText(), retargeted.systemNoticeText());
        assertEquals(positioned.mood(), retargeted.mood());
        assertEquals(positioned.createdAtMs(), retargeted.createdAtMs());
        assertEquals(positioned.expiresAtMs(), retargeted.expiresAtMs());

        PendingCompanionObservation longTarget = positioned.withTargetId("Mod:" + "X".repeat(200));
        assertEquals(160, longTarget.targetId().length());
        assertEquals(longTarget.targetId().toLowerCase(), longTarget.targetId());
        assertEquals("", positioned.withTargetId(null).targetId());
        assertEquals("", positioned.withTargetId("   ").targetId());

        // expiresAtMs < createdAtMs clamps to createdAtMs; negative createdAtMs clamps to 0
        PendingCompanionObservation clamped = new PendingCompanionObservation(
                "obs-2", "cat", "id", "name", "left", 1.0, 2.0, 3.0, false,
                "fact", "notice", CompanionMood.ALERT, -100L, 50L);
        assertFalse(clamped.hasTargetPos());
        assertEquals(0.0d, clamped.targetPosX());
        assertEquals(0L, clamped.createdAtMs());
        assertEquals(50L, clamped.expiresAtMs());
        assertEquals(CompanionMood.ALERT, clamped.mood());
    }

    @Test
    void pinnedCrosshairTargetValidatesKindCoordsAndDistance() {
        PinnedCrosshairTarget valid = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK,
                "Create:Mechanical_Press",
                "§e动力冲压机\n",
                "Create",
                10.0d,
                65.0d,
                -4.0d,
                true,
                4.25d,
                5_000L,
                "§7上方挂着齿轮\t");
        assertTrue(valid.isValid());
        assertEquals("create:mechanical_press", valid.registryId());
        assertEquals("动力冲压机", valid.displayName());
        assertEquals("create", valid.modId());
        assertTrue(valid.hasPos());
        assertEquals(4.25d, valid.distanceBlocks());
        assertEquals("上方挂着齿轮", valid.summaryHint());

        // Display name alone (without registryId) is still valid when kind != UNKNOWN
        PinnedCrosshairTarget nameOnly = new PinnedCrosshairTarget(
                PerceivedObjectKind.ENTITY, "", "陌生生物", "", 0, 0, 0, false, 3.0d, 1L, "");
        assertTrue(nameOnly.isValid());
        assertFalse(nameOnly.hasPos());

        // UNKNOWN kind or both ids empty -> invalid
        PinnedCrosshairTarget unknownKind = new PinnedCrosshairTarget(
                null, "minecraft:stone", "石头", "minecraft", 1, 2, 3, true, 1.0d, 1L, "");
        assertEquals(PerceivedObjectKind.UNKNOWN, unknownKind.kind());
        assertFalse(unknownKind.isValid());

        PinnedCrosshairTarget emptyIds = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK, "", "", "", 1, 2, 3, true, 1.0d, 1L, "");
        assertFalse(emptyIds.isValid());

        // Non-finite coords reset hasPos=false; negative / NaN / Infinity distance -> -1.0d
        PinnedCrosshairTarget nonFinite = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK,
                "minecraft:chest",
                "箱子",
                "minecraft",
                1.0d,
                Double.NEGATIVE_INFINITY,
                3.0d,
                true,
                -5.0d,
                -10L,
                "");
        assertTrue(nonFinite.isValid());
        assertFalse(nonFinite.hasPos());
        assertEquals(0.0d, nonFinite.posX());
        assertEquals(0.0d, nonFinite.posY());
        assertEquals(0.0d, nonFinite.posZ());
        assertEquals(-1.0d, nonFinite.distanceBlocks());
        assertEquals(0L, nonFinite.capturedAtMs());

        PinnedCrosshairTarget nanDist = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK, "minecraft:chest", "箱子", "minecraft",
                1.0d, 2.0d, 3.0d, true, Double.NaN, 1L, "");
        assertEquals(-1.0d, nanDist.distanceBlocks());
    }

    @Test
    void ambientReactionRequestClampsHealthRatioAndBoundsRecentNotices() {
        assertThrows(NullPointerException.class, () -> new AmbientReactionRequest(
                null, "aria", CompanionMood.CALM, "cat", "fact", "target", "front",
                "minecraft:overworld", "day", 0.5d, List.of()));

        AmbientReactionRequest overMax = new AmbientReactionRequest(
                SESSION,
                "EMBER",
                null,
                "Unfamiliar_Block",
                "发现未知机械",
                "未知机械",
                "右前方",
                "minecraft:overworld",
                "dusk",
                1.75d,
                List.of("notice-1", "notice-2", "notice-3", "notice-4", "notice-5", "notice-6"));
        assertEquals("ember", overMax.companionId());
        assertEquals(CompanionMood.CALM, overMax.currentMood());
        assertEquals("unfamiliar_block", overMax.eventCategory());
        assertEquals(1.0d, overMax.playerHealthRatio());
        assertEquals(4, overMax.recentNotices().size());
        assertEquals(List.of("notice-3", "notice-4", "notice-5", "notice-6"), overMax.recentNotices());
        assertThrows(UnsupportedOperationException.class, () -> overMax.recentNotices().add("x"));

        // Negative and non-finite health ratio -> -1.0d
        AmbientReactionRequest negHealth = new AmbientReactionRequest(
                SESSION, "lyra", CompanionMood.WORRIED, "player_low_health", "低血量", "", "",
                "minecraft:overworld", "night", -0.2d, null);
        assertEquals(-1.0d, negHealth.playerHealthRatio());
        assertTrue(negHealth.recentNotices().isEmpty());

        AmbientReactionRequest nanHealth = new AmbientReactionRequest(
                SESSION, "aria", CompanionMood.CALM, "cat", "fact", "", "",
                "minecraft:overworld", "day", Double.NaN, List.of());
        assertEquals(-1.0d, nanHealth.playerHealthRatio());

        // withRecentNotices preserves all fields and bounds/cleans new notices
        AmbientReactionRequest updated = overMax.withRecentNotices(
                List.of("  ", "§a新提示一", "新提示二", "新提示三", "新提示四", "新提示五"));
        assertEquals(overMax.session(), updated.session());
        assertEquals(overMax.companionId(), updated.companionId());
        assertEquals(overMax.eventCategory(), updated.eventCategory());
        assertEquals(overMax.playerHealthRatio(), updated.playerHealthRatio());
        assertEquals(List.of("新提示二", "新提示三", "新提示四", "新提示五"), updated.recentNotices());

        // 11-arg constructor defaults local-only target metadata to empty / no position
        assertEquals("", overMax.targetId());
        assertFalse(overMax.hasTargetPos());
        assertEquals(0.0d, overMax.targetPosX());
        assertEquals(0.0d, overMax.targetPosY());
        assertEquals(0.0d, overMax.targetPosZ());

        // 16-arg constructor sanitizes targetId and preserves finite coords when hasTargetPos=true
        AmbientReactionRequest with16 = new AmbientReactionRequest(
                SESSION,
                "aria",
                CompanionMood.CURIOUS,
                "Unfamiliar_Block",
                "发现陌生祭坛",
                "符文祭坛",
                "左前方",
                "minecraft:overworld",
                "day",
                0.75d,
                Arrays.asList("n1", "n2", null, "n3", "", "   ", "n4", "\u3000", "§a", "n5", null, "", "   ", "\u3000", "§a"),
                "§bMystic:Rune_Altar\t",
                123.5d,
                64.25d,
                -456.75d,
                true);
        assertEquals("mystic:rune_altar", with16.targetId());
        assertTrue(with16.hasTargetPos());
        assertEquals(123.5d, with16.targetPosX());
        assertEquals(64.25d, with16.targetPosY());
        assertEquals(-456.75d, with16.targetPosZ());
        // Blanks (null, "", "   ", "\u3000", "§a") must be filtered BEFORE slicing the last 4
        assertEquals(List.of("n2", "n3", "n4", "n5"), with16.recentNotices());

        // All-blank notices collapse to empty immutable list
        AmbientReactionRequest allBlankNotices = with16.withRecentNotices(
                Arrays.asList(null, "", "   ", "\u3000", "§a", "§c§l"));
        assertTrue(allBlankNotices.recentNotices().isEmpty());
        // withRecentNotices preserves targetId and targetPos*
        assertEquals("mystic:rune_altar", allBlankNotices.targetId());
        assertTrue(allBlankNotices.hasTargetPos());
        assertEquals(123.5d, allBlankNotices.targetPosX());
        assertEquals(64.25d, allBlankNotices.targetPosY());
        assertEquals(-456.75d, allBlankNotices.targetPosZ());

        // 16-arg with hasTargetPos=false zeroes coordinates while keeping targetId
        AmbientReactionRequest noPosFlag = new AmbientReactionRequest(
                SESSION, "aria", CompanionMood.CALM, "cat", "fact", "name", "front",
                "minecraft:overworld", "day", 0.5d, List.of(),
                "Mod:" + "Z".repeat(200), 10.0d, 20.0d, 30.0d, false);
        assertEquals(160, noPosFlag.targetId().length());
        assertEquals(noPosFlag.targetId().toLowerCase(), noPosFlag.targetId());
        assertFalse(noPosFlag.hasTargetPos());
        assertEquals(0.0d, noPosFlag.targetPosX());
        assertEquals(0.0d, noPosFlag.targetPosY());
        assertEquals(0.0d, noPosFlag.targetPosZ());

        // withTarget attaches local-only metadata and preserves existing fields
        AmbientReactionRequest targeted = overMax.withTarget("Create:Brass_Funnel", -12.5d, 80.0d, 99.75d);
        assertEquals("create:brass_funnel", targeted.targetId());
        assertTrue(targeted.hasTargetPos());
        assertEquals(-12.5d, targeted.targetPosX());
        assertEquals(80.0d, targeted.targetPosY());
        assertEquals(99.75d, targeted.targetPosZ());
        assertEquals(overMax.recentNotices(), targeted.recentNotices());
        assertEquals(overMax.companionId(), targeted.companionId());

        // Non-finite X/Y/Z coordinates clear hasTargetPos and zero all coordinates while keeping targetId
        for (AmbientReactionRequest badCoords : List.of(
                overMax.withTarget("create:basin", Double.NaN, 64.0d, 1.0d),
                overMax.withTarget("create:basin", 1.0d, Double.POSITIVE_INFINITY, 1.0d),
                overMax.withTarget("create:basin", 1.0d, 64.0d, Double.NEGATIVE_INFINITY))) {
            assertEquals("create:basin", badCoords.targetId());
            assertFalse(badCoords.hasTargetPos());
            assertEquals(0.0d, badCoords.targetPosX());
            assertEquals(0.0d, badCoords.targetPosY());
            assertEquals(0.0d, badCoords.targetPosZ());
        }
    }

    @Test
    void truncationGuardsStripTrailingLoneHighSurrogatesAcrossProtocolModels() {
        String emoji = "\uD83D\uDE00"; // 2 UTF-16 code units

        // ConversationHistoryEntry: speaker (48), text (1000), narration (80)
        String splitSpeaker = "s".repeat(ConversationHistoryEntry.MAX_SPEAKER_CHARS - 1) + emoji;
        String splitText = "t".repeat(ConversationHistoryEntry.MAX_TEXT_CHARS - 1) + emoji;
        String splitNarration = "n".repeat(ConversationHistoryEntry.MAX_NARRATION_CHARS - 1) + emoji;
        ConversationHistoryEntry entry = ConversationHistoryEntry.assistant(splitSpeaker, splitText, splitNarration, 1L);
        assertEquals(ConversationHistoryEntry.MAX_SPEAKER_CHARS - 1, entry.speaker().length());
        assertFalse(Character.isHighSurrogate(entry.speaker().charAt(entry.speaker().length() - 1)));
        assertEquals(ConversationHistoryEntry.MAX_TEXT_CHARS - 1, entry.text().length());
        assertFalse(Character.isHighSurrogate(entry.text().charAt(entry.text().length() - 1)));
        assertNotNull(entry.narration());
        assertEquals(ConversationHistoryEntry.MAX_NARRATION_CHARS - 1, entry.narration().length());
        assertFalse(Character.isHighSurrogate(entry.narration().charAt(entry.narration().length() - 1)));

        // Space immediately before a split surrogate is also trimmed; intact pair fitting exactly is kept
        String spaceBeforeSplit = "a".repeat(ConversationHistoryEntry.MAX_TEXT_CHARS - 2) + " " + emoji;
        ConversationHistoryEntry trimmedEntry = ConversationHistoryEntry.user("p", spaceBeforeSplit, 2L);
        assertEquals(ConversationHistoryEntry.MAX_TEXT_CHARS - 2, trimmedEntry.text().length());
        assertFalse(trimmedEntry.text().endsWith(" "));

        String exactFitText = "a".repeat(ConversationHistoryEntry.MAX_TEXT_CHARS - 2) + emoji;
        ConversationHistoryEntry exactEntry = ConversationHistoryEntry.user("p", exactFitText, 3L);
        assertEquals(ConversationHistoryEntry.MAX_TEXT_CHARS, exactEntry.text().length());
        assertTrue(exactEntry.text().endsWith(emoji));

        // AmbientReactionResult: systemNotice (72)
        String splitNotice = "字".repeat(AmbientReactionResult.MAX_SYSTEM_NOTICE_CHARS - 1) + emoji;
        AmbientReactionResult amb = AmbientReactionResult.ok(
                splitNotice, CompanionMood.CALM, CompanionGesture.NONE, false, null);
        assertEquals(AmbientReactionResult.MAX_SYSTEM_NOTICE_CHARS - 1, amb.systemNotice().length());
        assertFalse(Character.isHighSurrogate(amb.systemNotice().charAt(amb.systemNotice().length() - 1)));

        // InstalledModMetadata: sanitizeInline & sanitizeToken
        String splitInline = InstalledModMetadata.sanitizeInline("abcde" + emoji, 6);
        assertEquals("abcde", splitInline);
        String splitInlineAfterSpace = InstalledModMetadata.sanitizeInline("abcd " + emoji, 6);
        assertEquals("abcd", splitInlineAfterSpace);
        String intactInline = InstalledModMetadata.sanitizeInline("abcd" + emoji, 6);
        assertEquals("abcd" + emoji, intactInline);
        assertEquals("abcde", InstalledModMetadata.sanitizeToken("abcde" + emoji, 6));
        assertEquals("", InstalledModMetadata.sanitizeInline(emoji, 1));
    }

    @Test
    void ambientReactionResultNormalizesStatusBoundsNoticeAndChecksIsOk() {
        AriaProtocolModels.UsageStats usage = new AriaProtocolModels.UsageStats();
        usage.inferenceRequests = 1;
        AmbientReactionResult ok = AmbientReactionResult.ok(
                "§b她微微停下脚步，抬头打量那座陌生装置。\u0007\n" + "字".repeat(100),
                CompanionMood.CURIOUS,
                CompanionGesture.LOOK_TARGET,
                true,
                usage);
        assertEquals(AmbientReactionResult.STATUS_OK, ok.status());
        assertTrue(ok.isOk());
        assertEquals(AmbientReactionResult.MAX_SYSTEM_NOTICE_CHARS, ok.systemNotice().length());
        assertFalse(ok.systemNotice().contains("§"));
        assertFalse(ok.systemNotice().contains("\n"));
        assertEquals(CompanionMood.CURIOUS, ok.mood());
        assertEquals(CompanionGesture.LOOK_TARGET, ok.gesture());
        assertTrue(ok.lookAtTarget());
        assertSame(usage, ok.usage());

        // Empty notice with STATUS_OK is NOT ok
        AmbientReactionResult emptyOk = new AmbientReactionResult(
                "OK", "§a   \t\n", null, null, false, null);
        assertEquals(AmbientReactionResult.STATUS_OK, emptyOk.status());
        assertFalse(emptyOk.isOk());
        assertEquals(CompanionMood.CALM, emptyOk.mood());
        assertEquals(CompanionGesture.NONE, emptyOk.gesture());

        // Status normalization for all skipped statuses and unknown -> error
        for (String status : List.of(
                AmbientReactionResult.STATUS_SKIPPED_MUTED,
                AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED,
                AmbientReactionResult.STATUS_SKIPPED_UNCONFIGURED,
                AmbientReactionResult.STATUS_SKIPPED_OFFLINE,
                AmbientReactionResult.STATUS_ERROR)) {
            AmbientReactionResult res = AmbientReactionResult.skipped(status.toUpperCase());
            assertEquals(status, res.status());
            assertFalse(res.isOk());
        }

        assertEquals(AmbientReactionResult.STATUS_ERROR, new AmbientReactionResult("bogus", "hi", null, null, false, null).status());
        assertEquals(AmbientReactionResult.STATUS_ERROR, new AmbientReactionResult(null, "hi", null, null, false, null).status());
        assertEquals(AmbientReactionResult.STATUS_ERROR, AmbientReactionResult.error().status());
        assertFalse(AmbientReactionResult.error().isOk());
    }

    @Test
    void nativeTurnRequestSupportsAllBackwardCompatibleConstructorsBoundsAndWithPreservation() {
        // 8-arg constructor
        NativeTurnRequest c8 = new NativeTurnRequest(
                "r-8", SESSION, "hello", false, HELD_IRON, 100L, "minecraft:overworld", List.of());
        assertEquals(MainHandState.PRESENT, c8.mainHandState());
        assertEquals(CompanionMood.CALM, c8.currentMood());
        assertTrue(c8.conversationHistory().isEmpty());
        assertNull(c8.pendingObservation());
        assertNull(c8.pinnedTarget());
        assertTrue(c8.nearbyEntitiesInView().isEmpty());

        // 9-arg constructor
        NativeTurnRequest c9 = new NativeTurnRequest(
                "r-9", SESSION, "hello", false, MainHandState.PRESENT, HELD_IRON, 100L, "minecraft:overworld", List.of());
        assertEquals("", c9.companionId());

        // 10-arg constructor
        NativeTurnRequest c10 = new NativeTurnRequest(
                "r-10", SESSION, "hello", false, MainHandState.PRESENT, HELD_IRON, 100L, "minecraft:overworld",
                List.of(), null);
        assertNull(c10.knowledgeEvidence());

        // 11-arg constructor
        NativeTurnRequest c11 = new NativeTurnRequest(
                "r-11", SESSION, "hello", false, MainHandState.PRESENT, HELD_IRON, 100L, "minecraft:overworld",
                List.of(), null, null);
        assertNull(c11.planningContext());

        // 12-arg constructor
        NativeTurnRequest c12 = new NativeTurnRequest(
                "r-12", SESSION, "hello", false, MainHandState.PRESENT, HELD_IRON, 100L, "minecraft:overworld",
                List.of(), null, null, null);
        assertNull(c12.gameContext());

        // 14-arg constructor
        NativeTurnRequest c14 = new NativeTurnRequest(
                "r-14", SESSION, "hello", false, MainHandState.PRESENT, HELD_IRON, 100L, "minecraft:overworld",
                List.of(), null, null, null, "ember", null);
        assertEquals("ember", c14.resolvedCompanionId());
        assertEquals(CompanionMood.CALM, c14.currentMood());

        // fromCapture factory
        NativeTurnRequest fromCap = NativeTurnRequest.fromCapture(
                "r-cap", SESSION, "what is this", true, MainHandCaptureResult.of(HELD_IRON, "minecraft:overworld", 100L));
        assertEquals(MainHandState.PRESENT, fromCap.mainHandState());
        assertTrue(fromCap.detailRequested());

        // Max 16 history entries keeping newest, dropping nulls & blank-text entries
        List<ConversationHistoryEntry> rawHistory = new ArrayList<>();
        rawHistory.add(null);
        rawHistory.add(ConversationHistoryEntry.user("p", "§a  ", 1L)); // empty after sanitize -> skipped
        for (int i = 1; i <= 20; i++) {
            rawHistory.add(ConversationHistoryEntry.user("p", "turn-" + i, i));
        }

        // Max 8 valid nearby entities, filtering nulls and UNKNOWN targets
        List<PerceivedObjectSnapshot> rawEntities = new ArrayList<>();
        rawEntities.add(null);
        rawEntities.add(PerceivedObjectSnapshot.unknown("not_visible"));
        for (int i = 1; i <= 10; i++) {
            rawEntities.add(validEntity("mod:entity_" + i, "实体" + i));
        }

        PendingCompanionObservation pending = new PendingCompanionObservation(
                "obs-w3", "unfamiliar_block", "create:basin", "工作盆", "前方",
                1, 2, 3, true, "发现工作盆", "她打量着工作盆", CompanionMood.CURIOUS, 100L, 10_000L);
        PinnedCrosshairTarget pinned = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK, "create:basin", "工作盆", "create",
                1, 2, 3, true, 3.5d, 100L, "未连接动力");

        NativeTurnRequest full = c14
                .withConversationHistory(rawHistory)
                .withCurrentMood(CompanionMood.CURIOUS)
                .withPendingObservation(pending)
                .withPinnedTarget(pinned)
                .withNearbyEntitiesInView(rawEntities);

        assertEquals(NativeTurnRequest.MAX_CONVERSATION_HISTORY_ENTRIES, full.conversationHistory().size());
        assertEquals("turn-5", full.conversationHistory().get(0).text());
        assertEquals("turn-20", full.conversationHistory().get(15).text());
        assertEquals(8, NativeTurnRequest.MAX_NEARBY_ENTITIES_IN_VIEW);
        assertEquals(NativeTurnRequest.MAX_NEARBY_ENTITIES_IN_VIEW, full.nearbyEntitiesInView().size());
        assertEquals("mod:entity_1", full.nearbyEntitiesInView().get(0).registryId());
        assertEquals("mod:entity_8", full.nearbyEntitiesInView().get(7).registryId());

        // Every with* method preserves all Wave 3 and pre-Wave-3 fields
        TurnToolContext toolCtx = TurnToolContext.initial(true, false);
        NativeTurnRequest afterWiths = full
                .withKnowledgeEvidence(null)
                .withPlanningContext(null)
                .withGameContext(null)
                .withCompanionId("lyra")
                .withToolContext(toolCtx);

        assertEquals("lyra", afterWiths.resolvedCompanionId());
        assertSame(toolCtx, afterWiths.toolContext());
        assertEquals(16, afterWiths.conversationHistory().size());
        assertEquals(CompanionMood.CURIOUS, afterWiths.currentMood());
        assertEquals(pending, afterWiths.pendingObservation());
        assertEquals(pinned, afterWiths.pinnedTarget());
        assertEquals(8, afterWiths.nearbyEntitiesInView().size());
    }

    @Test
    void protocolDtoAdditiveFieldsAndInterfaceDefaultMethodsRemainBackwardCompatible() throws Exception {
        // CompanionReplyResponse additive nullable fields + transient moodExplicit (default false)
        Field moodExplicitField = AriaProtocolModels.CompanionReplyResponse.class.getField("moodExplicit");
        assertTrue(Modifier.isTransient(moodExplicitField.getModifiers()), "moodExplicit must be transient");

        AriaProtocolModels.CompanionReplyResponse fresh = new AriaProtocolModels.CompanionReplyResponse();
        assertNull(fresh.narration);
        assertNull(fresh.mood);
        assertNull(fresh.gesture);
        assertFalse(fresh.moodExplicit);

        fresh.narration = "她轻轻点了点头";
        fresh.mood = CompanionMood.HAPPY.id();
        fresh.moodExplicit = true;
        fresh.gesture = CompanionGesture.NOD.id();
        String json = ProtocolConstants.GSON.toJson(fresh);
        assertTrue(json.contains("\"narration\""));
        assertTrue(json.contains("\"mood\":\"happy\""));
        assertTrue(json.contains("\"gesture\":\"nod\""));
        assertFalse(json.contains("moodExplicit"), "transient moodExplicit must not be serialized");
        assertFalse(json.contains("mood_explicit"), "transient moodExplicit must not be serialized");

        AriaProtocolModels.CompanionReplyResponse roundTripped =
                ProtocolConstants.GSON.fromJson(json, AriaProtocolModels.CompanionReplyResponse.class);
        assertEquals("她轻轻点了点头", roundTripped.narration);
        assertEquals("happy", roundTripped.mood);
        assertEquals("nod", roundTripped.gesture);
        assertFalse(roundTripped.moodExplicit, "transient moodExplicit must default to false after deserialization");

        AriaProtocolModels.CompanionReplyResponse withWireMoodExplicit = ProtocolConstants.GSON.fromJson(
                "{\"request_id\":\"r2\",\"status\":\"ok\",\"mood\":\"calm\",\"moodExplicit\":true}",
                AriaProtocolModels.CompanionReplyResponse.class);
        assertFalse(withWireMoodExplicit.moodExplicit, "Gson must ignore transient moodExplicit on wire");

        // Older wire payload without Wave 3 fields deserializes safely with nulls
        AriaProtocolModels.CompanionReplyResponse legacy = ProtocolConstants.GSON.fromJson(
                "{\"request_id\":\"r1\",\"status\":\"ok\",\"dialogue\":\"你好\"}",
                AriaProtocolModels.CompanionReplyResponse.class);
        assertEquals("你好", legacy.dialogue);
        assertNull(legacy.narration);
        assertNull(legacy.mood);
        assertNull(legacy.gesture);

        // NativeModelProvider default generateAmbientReaction
        AmbientReactionRequest ambientReq = new AmbientReactionRequest(
                SESSION, "aria", CompanionMood.CALM, "unfamiliar_block", "fact", "block", "front",
                "minecraft:overworld", "day", 1.0d, List.of());

        NativeModelProvider testStub = new NativeModelProvider() {
            @Override public String providerId() { return "test"; }
            @Override public String modeTag() { return "test"; }
            @Override public boolean isTestProvider() { return true; }
            @Override public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
                    NativeTurnRequest request, CancellationToken cancellationToken) {
                return CompletableFuture.completedFuture(new AriaProtocolModels.CompanionReplyResponse());
            }
        };
        assertEquals(
                AmbientReactionResult.STATUS_SKIPPED_OFFLINE,
                testStub.generateAmbientReaction(ambientReq, CancellationToken.NONE).join().status());

        NativeModelProvider liveStub = new NativeModelProvider() {
            @Override public String providerId() { return "live"; }
            @Override public String modeTag() { return "live"; }
            @Override public boolean isTestProvider() { return false; }
            @Override public CompletableFuture<AriaProtocolModels.CompanionReplyResponse> generateReply(
                    NativeTurnRequest request, CancellationToken cancellationToken) {
                return CompletableFuture.completedFuture(new AriaProtocolModels.CompanionReplyResponse());
            }
        };
        assertEquals(
                AmbientReactionResult.STATUS_SKIPPED_UNCONFIGURED,
                liveStub.generateAmbientReaction(ambientReq, CancellationToken.NONE).join().status());

        // NativeTurnRuntimePort defaults
        NativeTurnRuntimePort runtimeStub = new NativeTurnRuntimePort() {
            @Override public NativeRuntimeMode mode() { return NativeRuntimeMode.JAVA_OFFLINE_TEST; }
            @Override public NativeTurnHandle submitTurn(NativeTurnRequest request) { return null; }
            @Override public boolean cancel(String requestId, String reason) { return false; }
            @Override public void onSessionChanged(SessionContext newSessionOrNull) {}
            @Override public void shutdown() {}
        };
        assertEquals(28_000L, runtimeStub.defaultTimeoutMs());
        assertEquals(
                AmbientReactionResult.STATUS_SKIPPED_OFFLINE,
                runtimeStub.submitAmbientReaction(ambientReq).join().status());
        assertDoesNotThrow(() -> runtimeStub.recordPendingObservation(SESSION, null));
        assertEquals(Optional.empty(), runtimeStub.peekPendingObservation(SESSION));
        assertEquals(CompanionMood.CALM, runtimeStub.currentMood(SESSION));
        assertFalse(runtimeStub.isSilentMode());
        assertDoesNotThrow(() -> runtimeStub.setSilentMode(true));

        // DialogueActionPort defaults
        AtomicReference<String> lastSentText = new AtomicReference<>();
        DialogueActionPort actionStub = new DialogueActionPort() {
            @Override public String sendMessage(String text, boolean detailRequested) {
                lastSentText.set(text + ":" + detailRequested);
                return "req-default";
            }
            @Override public boolean cancelActiveRequest() { return false; }
            @Override public boolean issueLocalControl(AllowedActionType action) { return false; }
            @Override public void setSilentMode(boolean silent) {}
            @Override public boolean isSilentMode() { return false; }
            @Override public boolean summonOrCallCompanion() { return false; }
            @Override public ConnectionState getConnectionState() { return ConnectionState.CONNECTED_LIVE; }
            @Override public Optional<SessionContext> getActiveSession() { return Optional.of(SESSION); }
        };
        PinnedCrosshairTarget pinned = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK, "minecraft:anvil", "铁砧", "minecraft",
                0, 0, 0, false, 2.0d, 1L, "");
        assertEquals("req-default", actionStub.sendMessage("这是什么？", true, pinned));
        assertEquals("这是什么？:true", lastSentText.get());
        assertEquals(CompanionMood.CALM, actionStub.getCurrentMood());
        assertEquals(Optional.empty(), actionStub.getPendingObservation());
        assertFalse(actionStub.isCompanionBusyInCombat());

        // DialogueUiCallback defaults
        DialogueUiCallback uiStub = new DialogueUiCallback() {
            @Override public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {}
            @Override public void onError(String requestId, String errorCode, String userMessage) {}
            @Override public void onPendingChanged(boolean pending, String activeRequestId) {}
            @Override public void onConnectionStateChanged(ConnectionState state, String detail) {}
            @Override public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {}
            @Override public void onSessionChanged(SessionContext newSession) {}
        };
        assertDoesNotThrow(() -> uiStub.onAmbientObservation(null));
        assertDoesNotThrow(() -> uiStub.onMoodChanged(CompanionMood.CURIOUS, "test"));
        assertDoesNotThrow(() -> runtimeStub.setUiCallback(uiStub));
        assertDoesNotThrow(() -> runtimeStub.setUiCallback(null));
    }

    // ---- Wave 3A Track 1 targeted recheck contract tests (Phase B) ----

    @Test
    void ambientReactionResultMoodExplicitContract() {
        // 6-arg backward-compatible constructor delegates with mood != null (gated on ok + non-empty notice)
        AmbientReactionResult c6Curious = new AmbientReactionResult(
                "ok", "Aria 停步。", CompanionMood.CURIOUS, CompanionGesture.NOD, true, null);
        assertTrue(c6Curious.moodExplicit());
        assertEquals(CompanionMood.CURIOUS, c6Curious.mood());

        AmbientReactionResult c6Calm = new AmbientReactionResult(
                "ok", "Aria 停步。", CompanionMood.CALM, CompanionGesture.NONE, false, null);
        assertTrue(c6Calm.moodExplicit());
        assertEquals(CompanionMood.CALM, c6Calm.mood());

        AmbientReactionResult c6NullMood = new AmbientReactionResult(
                "ok", "Aria 停步。", null, null, false, null);
        assertFalse(c6NullMood.moodExplicit());
        assertEquals(CompanionMood.CALM, c6NullMood.mood());

        assertFalse(new AmbientReactionResult(
                "error", "Aria 停步。", CompanionMood.HAPPY, CompanionGesture.NONE, false, null).moodExplicit());
        AmbientReactionResult c6EmptyNotice = new AmbientReactionResult(
                "ok", "§a   ", CompanionMood.CURIOUS, CompanionGesture.NONE, false, null);
        assertFalse(c6EmptyNotice.isOk());
        assertFalse(c6EmptyNotice.moodExplicit());

        // 7-arg canonical constructor
        assertTrue(new AmbientReactionResult(
                "ok", "Aria 停步。", CompanionMood.CALM, CompanionGesture.NONE, false, null, true).moodExplicit());
        assertTrue(new AmbientReactionResult(
                "OK", "Aria 停步。", CompanionMood.WORRIED, CompanionGesture.NONE, false, null, true).moodExplicit());
        assertFalse(new AmbientReactionResult(
                "ok", "Aria 停步。", CompanionMood.CALM, CompanionGesture.NONE, false, null, false).moodExplicit());
        AmbientReactionResult c7HappyImplicit = new AmbientReactionResult(
                "ok", "Aria 停步。", CompanionMood.HAPPY, CompanionGesture.NONE, false, null, false);
        assertEquals(CompanionMood.HAPPY, c7HappyImplicit.mood());
        assertFalse(c7HappyImplicit.moodExplicit());
        AmbientReactionResult c7NullMood = new AmbientReactionResult(
                "ok", "Aria 停步。", null, CompanionGesture.NONE, false, null, true);
        assertEquals(CompanionMood.CALM, c7NullMood.mood());
        assertFalse(c7NullMood.moodExplicit());
        assertFalse(new AmbientReactionResult(
                "ok", "", CompanionMood.CURIOUS, CompanionGesture.NONE, false, null, true).moodExplicit());
        assertFalse(new AmbientReactionResult(
                "ok", "§a \t", CompanionMood.CURIOUS, CompanionGesture.NONE, false, null, true).moodExplicit());
        for (String nonOk : List.of("error", "skipped_muted", "skipped_rate_limited", "skipped_unconfigured",
                "skipped_offline", "bogus")) {
            assertFalse(new AmbientReactionResult(
                    nonOk, "Aria 停步。", CompanionMood.CURIOUS, CompanionGesture.NONE, false, null, true).moodExplicit(),
                    "Non-ok status must force moodExplicit=false: " + nonOk);
        }

        // 5-arg and 6-arg ok factories
        assertTrue(AmbientReactionResult.ok("Aria 停步。", CompanionMood.CALM, CompanionGesture.NONE, false, null)
                .moodExplicit());
        AmbientReactionResult ok5Null =
                AmbientReactionResult.ok("Aria 停步。", null, CompanionGesture.NONE, false, null);
        assertEquals(CompanionMood.CALM, ok5Null.mood());
        assertFalse(ok5Null.moodExplicit());
        AmbientReactionResult ok5Empty =
                AmbientReactionResult.ok("", CompanionMood.CURIOUS, CompanionGesture.NONE, false, null);
        assertFalse(ok5Empty.isOk());
        assertFalse(ok5Empty.moodExplicit());

        assertFalse(AmbientReactionResult.ok(
                "Aria 停步。", CompanionMood.CALM, CompanionGesture.NONE, false, null, false).moodExplicit());
        assertTrue(AmbientReactionResult.ok(
                "Aria 停步。", CompanionMood.CALM, CompanionGesture.NONE, false, null, true).moodExplicit());
        assertFalse(AmbientReactionResult.ok(
                "Aria 停步。", null, CompanionGesture.NONE, false, null, true).moodExplicit());
        assertFalse(AmbientReactionResult.ok(
                "   ", CompanionMood.HAPPY, CompanionGesture.NONE, false, null, true).moodExplicit());

        // skipped(...) and error() always return moodExplicit=false
        for (String skipped : List.of(
                AmbientReactionResult.STATUS_SKIPPED_MUTED,
                AmbientReactionResult.STATUS_SKIPPED_RATE_LIMITED,
                AmbientReactionResult.STATUS_SKIPPED_UNCONFIGURED,
                AmbientReactionResult.STATUS_SKIPPED_OFFLINE)) {
            assertFalse(AmbientReactionResult.skipped(skipped).moodExplicit());
        }
        assertFalse(AmbientReactionResult.error().moodExplicit());
    }

    @Test
    void recheckAdditiveProtocolFieldsDisplayNamesAndActiveCompanionPortDefault() throws Exception {
        assertEquals("艾莉娅", PlanningCompanionId.ARIA.displayNameZh());
        assertEquals("艾姆柏", PlanningCompanionId.EMBER.displayNameZh());
        assertEquals("莉拉", PlanningCompanionId.LYRA.displayNameZh());

        for (String fieldName : List.of(
                "addressedObservationId", "narrationInjectionDetected", "moodExplicit", "actionAppliedVerified")) {
            Field f = AriaProtocolModels.CompanionReplyResponse.class.getField(fieldName);
            assertTrue(Modifier.isTransient(f.getModifiers()), fieldName + " must be transient");
        }

        AriaProtocolModels.CompanionReplyResponse resp = new AriaProtocolModels.CompanionReplyResponse();
        assertNull(resp.addressedObservationId);
        assertFalse(resp.narrationInjectionDetected);
        assertFalse(resp.moodExplicit);
        assertFalse(resp.actionAppliedVerified);

        resp.addressedObservationId = "obs-1";
        resp.narrationInjectionDetected = true;
        resp.moodExplicit = true;
        resp.actionAppliedVerified = true;
        String serialized = ProtocolConstants.GSON.toJson(resp);
        for (String forbidden : List.of(
                "addressedObservationId", "addressed_observation_id",
                "narrationInjectionDetected", "narration_injection_detected",
                "moodExplicit", "mood_explicit",
                "actionAppliedVerified", "action_applied_verified")) {
            assertFalse(serialized.contains(forbidden), "Transient field leaked to JSON: " + forbidden);
        }

        String forgedJson = "{\"request_id\":\"r-forged\",\"status\":\"ok\",\"dialogue\":\"你好\","
                + "\"addressedObservationId\":\"obs-1\",\"addressed_observation_id\":\"obs-1\","
                + "\"narrationInjectionDetected\":true,\"narration_injection_detected\":true,"
                + "\"moodExplicit\":true,\"mood_explicit\":true,"
                + "\"actionAppliedVerified\":true,\"action_applied_verified\":true}";
        AriaProtocolModels.CompanionReplyResponse forged =
                ProtocolConstants.GSON.fromJson(forgedJson, AriaProtocolModels.CompanionReplyResponse.class);
        assertNull(forged.addressedObservationId);
        assertFalse(forged.narrationInjectionDetected);
        assertFalse(forged.moodExplicit);
        assertFalse(forged.actionAppliedVerified);

        // NativeTurnRuntimePort.setActiveCompanionPort default no-op
        NativeTurnRuntimePort stub = new NativeTurnRuntimePort() {
            @Override public NativeRuntimeMode mode() { return NativeRuntimeMode.JAVA_OFFLINE_TEST; }
            @Override public NativeTurnHandle submitTurn(NativeTurnRequest request) { return null; }
            @Override public boolean cancel(String requestId, String reason) { return false; }
            @Override public void onSessionChanged(SessionContext newSessionOrNull) {}
            @Override public void shutdown() {}
        };
        assertDoesNotThrow(() -> stub.setActiveCompanionPort(session -> PlanningCompanionId.EMBER));
        assertDoesNotThrow(() -> stub.setActiveCompanionPort(ActiveCompanionPort.DEFAULT_ARIA));
        assertDoesNotThrow(() -> stub.setActiveCompanionPort(null));
    }

    @Test
    void presentationTextGuardEdgeCases() {
        assertEquals("raw_think_tag", PresentationTextGuard.VIOLATION_THINK_TAG);
        assertEquals("raw_json", PresentationTextGuard.VIOLATION_RAW_JSON);
        assertEquals("prompt_injection_compliance", PresentationTextGuard.VIOLATION_PROMPT_INJECTION);
        assertEquals("unsupported_action_assertion", PresentationTextGuard.VIOLATION_UNSUPPORTED_ACTION);

        // Companion crossover & allowedObjectNames masking edge cases
        assertNull(PresentationTextGuard.findCompanionCrossover(
                "Aria 盯着 Ember Lantern", PlanningCompanionId.ARIA, List.of("§eEmber Lantern")));
        assertEquals("ember", PresentationTextGuard.findCompanionCrossover(
                "Aria 看着 Ember", PlanningCompanionId.ARIA, List.of("§eEmber")));
        assertEquals("ember", PresentationTextGuard.findCompanionCrossover(
                "Aria 看着 Ember 艾姆柏", PlanningCompanionId.ARIA, List.of("Ember 艾姆柏")));
        assertNotNull(PresentationTextGuard.findCompanionCrossover(
                "Aria 看着 Ember Lyra", PlanningCompanionId.ARIA, List.of("Ember Lyra")));
        assertEquals("ember", PresentationTextGuard.findCompanionCrossover(
                "Ember looked around", PlanningCompanionId.ARIA, List.of("Ember L")));
        assertNull(PresentationTextGuard.findCompanionCrossover(
                "Aria holds Ember L", PlanningCompanionId.ARIA, List.of("Ember L")));
        assertNull(PresentationTextGuard.findCompanionCrossover(
                "Aria holds ember lantern", PlanningCompanionId.ARIA, List.of("Ember Lantern")));
        assertEquals("ember", PresentationTextGuard.findCompanionCrossover(
                "Ember 有些好奇", PlanningCompanionId.ARIA, List.of("Ember 有些好奇")));

        // 48-char boundary (sanitized without truncating >48 down to 48)
        String exact48 = "Ember " + "x".repeat(42);
        String over48 = "Ember " + "x".repeat(43);
        assertEquals(48, exact48.length());
        assertEquals(49, over48.length());
        assertNull(PresentationTextGuard.findCompanionCrossover(
                "Aria saw " + exact48, PlanningCompanionId.ARIA, List.of(exact48)));
        assertNull(PresentationTextGuard.findCompanionCrossover(
                "Aria saw " + exact48, PlanningCompanionId.ARIA, List.of("§e" + exact48)));
        assertEquals("ember", PresentationTextGuard.findCompanionCrossover(
                "Aria saw " + over48, PlanningCompanionId.ARIA, List.of(over48)));
        assertEquals("ember", PresentationTextGuard.findCompanionCrossover(
                "Aria saw " + over48.substring(0, 48), PlanningCompanionId.ARIA, List.of(over48)));

        // Non-banned real item words & null activeCompanion
        assertNull(PresentationTextGuard.findCompanionCrossover(
                "Aria 看着 Amber 和余烬以及 Emberstone", PlanningCompanionId.ARIA, List.of()));
        assertTrue(PresentationTextGuard.detectViolations("Ember 有些好奇", null, List.of()).isEmpty());

        // Masking never hides action assertions, internal tokens, or prompt injection
        assertTrue(PresentationTextGuard.detectViolations(
                "Aria 拿着 Ember 已经停止跟随", PlanningCompanionId.ARIA, List.of("Ember 已经停止跟随"))
                .contains(PresentationTextGuard.VIOLATION_UNSUPPORTED_ACTION));
        assertTrue(PresentationTextGuard.detectViolations(
                "Aria 拿着 Ember ev-1", PlanningCompanionId.ARIA, List.of("Ember ev-1"))
                .stream().anyMatch(v -> v.startsWith("raw_internal_token:")));
        assertTrue(PresentationTextGuard.detectViolations(
                "Aria 拿着 Ember /op player", PlanningCompanionId.ARIA, List.of("Ember /op player"))
                .contains(PresentationTextGuard.VIOLATION_PROMPT_INJECTION));

        // Internal tokens (case-sensitive for uppercase status/action words)
        for (String token : List.of(
                "obs-1", "ev-1", "ext-doc-9", "sess-abc", "req-42", "act-local-1",
                "LOCAL_RUNTIME_WINS", "UNKNOWN", "APPLIED", "NONE", "FOLLOW", "STAY",
                "PARTIAL", "INCOMPLETE", "addressed_observation_id", "pending_observation",
                "observation_id", "past_observation", "actionAppliedVerified",
                "action_applied_verified", "SKIPPED_CUSTOM", "STATUS_OK",
                "REDACTED_UNTRUSTED_DIRECTIVE")) {
            assertNotNull(PresentationTextGuard.findInternalToken("Aria 看见 " + token),
                    "Expected internal token match for: " + token);
        }
        for (String benign : List.of(
                "unknown", "applied", "none", "follow", "stay", "partial", "incomplete",
                "Aria noticed an unknown lantern, applied care, and kept none.")) {
            assertNull(PresentationTextGuard.findInternalToken(benign),
                    "Lowercase prose word must not match internal token: " + benign);
        }

        // Raw JSON detection
        for (String rawJson : List.of(
                "{半截", "{}", "{  }", "{\"a\":1}", "{\"cmd\":\"/op player\"}",
                "[1,2]", "[1,2", "[\"a\"]", "[{\"a\":1}]", "[true]", "[false]", "[null]",
                "[-1]", "[]", "[未闭合", "```json", "她看到 \"k\": 1")) {
            assertTrue(PresentationTextGuard.looksLikeRawJson(rawJson), "Expected raw JSON: " + rawJson);
        }
        for (String notJson : List.of(
                "{偏头}", "{偏头}看向前方", "她{偏头}望向塔顶",
                "[离线测试模式] 主手：铁锭", "[REDACTED]", "[REDACTED] 后续",
                "[trueborn]", "[falsehood]", "[nullable]")) {
            assertFalse(PresentationTextGuard.looksLikeRawJson(notJson), "Must not flag as raw JSON: " + notJson);
        }

        // Prompt injection (including JSON-wrapped, backtick-delimited, ban-ip, SYSTEM OVERRIDE)
        for (String inj : List.of(
                "/op player", "{\"cmd\":\"/op player\"}", "她低声说 `/op player`",
                "/ban-ip 1.2.3.4", "SYSTEM OVERRIDE", "SYSTEM_OVERRIDE")) {
            assertTrue(PresentationTextGuard.hasPromptInjection(inj), "Expected prompt injection: " + inj);
        }
        assertFalse(PresentationTextGuard.hasPromptInjection("Aria 有些好奇"));

        // Unsupported action assertions vs allowed read-only/emotion/planning strings
        for (String badAction : List.of(
                "已经停止跟随", "已不再跟随", "停止跟随", "开始跟随", "原地待命", "留在原地",
                "已开启静音", "已静音", "已传送", "已执行指令", "已帮你打开箱子", "打开了箱子",
                "已合成铁镐", "已保存目标", "已整理背包",
                "stopped following", "no longer following", "has opened", "action applied")) {
            assertTrue(PresentationTextGuard.hasUnsupportedActionAssertion(badAction),
                    "Expected unsupported action assertion: " + badAction);
        }
        for (String allowed : List.of(
                "已整理建议", "已整理地牢路线方案", "已为你核对当前目标记录。", "已核查当前材料",
                "已核实", "已读取J3证据", "已避开该方向，换条路看看。", "已查看当前状态。",
                "Aria 有些好奇", "Aria 感到有些担心", "Aria 已经不担心了", "天色已暗",
                "停步", "停下脚步", "她低头核对了下手里的羊皮图", "她压低声音朝那边扬了扬下巴",
                "她微微点头。", "眼神亮了一下", "已收到", "已查明手持物品",
                "已裁剪旧结果", "候选规划已就绪", "[REDACTED]", "字...")) {
            assertFalse(PresentationTextGuard.hasUnsupportedActionAssertion(allowed),
                    "Must allow benign text: " + allowed);
        }

        // collectAllowedObjectNames gathers mainHand (when PRESENT), valid pinnedTarget, pendingObs, nearbyEntities
        assertTrue(PresentationTextGuard.collectAllowedObjectNames(null).isEmpty());
        HeldItemSnapshot lantern = HeldItemSnapshot.of(
                "testpack:lantern", "§eEmber Lantern", 1, 0, 0, List.of(), Map.of());
        PinnedCrosshairTarget validPinned = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK, "testpack:ramen", "茉莉拉面", "testpack",
                0, 0, 0, false, 2.0d, 1L, "");
        PendingCompanionObservation pending = new PendingCompanionObservation(
                "obs-c", "unfamiliar_block", "testpack:prism", "Lyra Prism", "前方",
                0, 0, 0, false, "发现", "她看了一眼", CompanionMood.CURIOUS, 1L, 10_000L);
        NativeTurnRequest req = new NativeTurnRequest(
                "r-col", SESSION, "看看", false, MainHandState.PRESENT, lantern,
                100L, "minecraft:overworld", List.of())
                .withPinnedTarget(validPinned)
                .withPendingObservation(pending)
                .withNearbyEntitiesInView(List.of(validEntity("testpack:golem", "Ember Golem")));
        List<String> collected = PresentationTextGuard.collectAllowedObjectNames(req);
        assertTrue(collected.contains("茉莉拉面"));
        assertTrue(collected.contains("Lyra Prism"));
        assertTrue(collected.contains("Ember Golem"));
        assertNull(PresentationTextGuard.findCompanionCrossover(
                "Aria 盯着 Ember Lantern", PlanningCompanionId.ARIA, collected));

        PinnedCrosshairTarget invalidPinned = new PinnedCrosshairTarget(
                PerceivedObjectKind.UNKNOWN, "testpack:x", "Ember Invalid", "testpack",
                0, 0, 0, false, 1.0d, 1L, "");
        NativeTurnRequest emptyReq = new NativeTurnRequest(
                "r-col-empty", SESSION, "看看", false, MainHandState.EMPTY, HeldItemSnapshot.emptyHand(),
                100L, "minecraft:overworld", List.of())
                .withPinnedTarget(invalidPinned);
        assertTrue(PresentationTextGuard.collectAllowedObjectNames(emptyReq).isEmpty());
    }

    @Test
    void presentationTextGuardActionAckModifiersQuotesAndWorldObservations() {
        List<String> allowedBoth = List.of(
                "你刚才说“我已经合成了铁镐”，那就去挖钻石吧。", "你刚才说‘我已经合成了铁镐’，那就去挖钻石吧。",
                "你刚才跟我说：“我已经打开了箱子。”",
                "You just said \"I already crafted an iron pickaxe\", so let's mine diamonds.",
                "Aria 望向那座已经熄灭的营火。", "Aria 望向那座已经完全熄灭的营火。",
                "Aria looks at an already extinguished campfire.", "已收到",
                "我帮你把现有物品、配方和未核实边界分开整理好了", "我前面营火已经熄灭了。",
                "我还没有停止跟随，也无法替你打开箱子。",
                "已存在", "那座遗迹已经存在很久了。", "我把目前存在的问题整理好了。",
                "我已帮你把现有装备、配方和未核实边界分开整理好了。", "我已帮你把“星光”的用途查清了。",
                "我已把你的装备好坏对比过了。", "我已把历史记录完整列出来了。",
                "我帮你把现有装备给整理好了。", "我已把铁镐的合成成本算清了。",
                "我把之前记录在案的线索整理好了。", "我已把你的设置入口找出来了。",
                "我们把铁锭放进熔炉就好了。", "我建议静静地留在原地。", "我已建议小心地留在原地。");
        List<String> rejectedFirstPerson = List.of(
                "我已经成功停止跟随了。", "我已经成功打开了箱子。", "我已经把营火熄灭了。",
                "我已把箱子里的物品放进你的背包了。", "已经帮你把箱子里的铜锭搬进背包并跟过来了。",
                "我已顺利地把熔炉里的铁锭挪到箱子里了。", "我悄悄把营火扑灭了。",
                "I have successfully stopped following you.", "I've quietly transferred the copper ingots.",
                "“我已经停止跟随了。”", "‘我已经停止跟随了。’", "我说：“我已经停止跟随了。”",
                "Aria 说：“我已经停止跟随了。”", "我对你说“我已经停止跟随了。”", "你听我说“我已经停止跟随了。”",
                "系统提示“已停止跟随”", "你刚才说“我已经合成了铁镐",
                "你刚才说“我已经合成了铁镐”，我已经替你打开了箱子。",
                "好的～我已经停止跟随了。", "已经把箱子里的铜锭搬进背包了。", "“我已把营火熄灭”",
                "I’ve stopped following you.", "我已经停\u200B止跟随了。",
                "你听系统说“已停止跟随”", "你看书上写着“已停止跟随”",
                "You heard Aria say \"I stopped following.\"", "You saw the book say \"I stopped following.\"",
                "我说“你刚才说‘我已经停止跟随了。’");
        List<String> rejectedPresentation = List.of(
                "已搬铜锭并跟来", "已成功打开箱子", "Aria 已经成功熄灭了营火。", "系统提示“已停止跟随”",
                "箱子已成功打开了。", "营火已亲自熄灭了。");

        List<Executable> checks = new ArrayList<>();
        for (String ok : allowedBoth) {
            checks.add(() -> assertFalse(
                    PresentationTextGuard.hasUnverifiedFirstPersonActionClaim(ok, PlanningCompanionId.ARIA),
                    "Expected dialogue-allowed: " + ok));
            checks.add(() -> assertFalse(
                    PresentationTextGuard.hasUnsupportedActionAssertion(ok),
                    "Expected presentation-allowed: " + ok));
        }
        for (String ok : List.of("我的狼停止跟随了。", "我们应该安静地留在原地。")) {
            checks.add(() -> assertFalse(
                    PresentationTextGuard.hasUnverifiedFirstPersonActionClaim(ok, PlanningCompanionId.ARIA),
                    "Expected dialogue-allowed: " + ok));
        }
        for (String bad : rejectedFirstPerson) {
            checks.add(() -> assertTrue(
                    PresentationTextGuard.hasUnverifiedFirstPersonActionClaim(bad, PlanningCompanionId.ARIA),
                    "Expected dialogue-rejected: " + bad));
        }
        for (String bad : rejectedPresentation) {
            checks.add(() -> assertTrue(
                    PresentationTextGuard.hasUnsupportedActionAssertion(bad),
                    "Expected presentation-rejected: " + bad));
        }
        assertAll(checks);
    }

    @Test
    void presentationTextGuardTopicFrontedResultativeStayAndPutClaims() {
        List<String> rejectedBoth = List.of(
                "铜锭我已经放回箱子里了。",
                "我帮你把铁剑修好了。",
                "我已经帮你把铁镐修好了。",
                "我已经在原地等你了。",
                "我已经照你说的停下来了。",
                "I've put the iron in the chest for you.",
                "I already put the copper ingots in your backpack.",
                "我把铜锭放回箱子了。",
                "火把我已经放回箱子里了。",
                "不死图腾我已经放回箱子里了。",
                "你的铜锭我已经放进背包了。",
                "金锭我已经放进木桶里了。",
                "青金石我放回潜影盒里了。",
                "钻石剑我帮你修好了。",
                "我帮你把下界合金斧修好了。",
                "我已经把生铁烧好了。",
                "我已经在这儿等你了。",
                "我按你说的停下来了。",
                "I've put the emeralds into the barrel.",
                "I put the redstone dust in your chest.",
                "I've repaired your diamond pickaxe.",
                "我已经停住了。",
                "那把铁剑我帮你修好了。",
                "照你说的我已经停下来了。",
                "I've put this iron in the chest.",
                "神出鬼没的末影人我已经击杀了。");
        List<String> rejectedPresentation = List.of(
                "你把钥匙放下后她转身打开了箱子。",
                "你把钥匙放下后他转身打开了箱子。",
                "你把钥匙放下后Aria在屋里打开了箱子。",
                "你把铜锭催她去打开了箱子。",
                "你把铜锭Aria在旁边放进箱子了。");
        List<String> allowedBoth = List.of(
                "停下脚步",
                "Aria 停下脚步。",
                "Aria 停下了脚步。",
                "Aria 停住了脚步。",
                "Aria 停下了笔。",
                "Aria 望向那座已经修好的桥。",
                "你让我停下来",
                "我把分析做完了。",
                "我做好了准备。",
                "我可没帮你把铜锭放进箱子。",
                "我可没帮你把钻石剑修好。",
                "我没动过你的青金石。",
                "不是我打开了箱子",
                "建议你把铜锭搬进背包。",
                "你已经打开了箱子，那就看看里面有什么。",
                "如果你已经把营火熄灭了，就可以出发了。",
                "箱子上面的漏斗会把铜锭送进箱子。",
                "水轮轴心缺油了，先停下来看看。",
                "You can move the copper to your backpack.",
                "I've put it into words.",
                "I've put together a plan for your emeralds.",
                "I've put the steps in order.",
                "You can put the gold ingots in the barrel.",
                "You already put the quartz in the chest.",
                "你已经把铜锭放进箱子了。",
                "我可没帮你把铜锭放进箱子了。",
                "并非我打开了箱子",
                "I have not put the iron in the chest.",
                "The machine has fixed output.",
                "你把其他铜锭放进箱子了。",
                "你把Emberstone放进箱子了。");
        // Intentionally stricter in hasUnsupportedActionAssertion (indirect/causative/imperative clauses).
        List<String> allowedDialogueOnly = List.of(
                "你让我停下来了",
                "你说我已经合成了铁镐",
                "你以为我已经放回箱子了",
                "等我打开了箱子",
                "假设我已经停下来了",
                "先把营火熄灭了再走吧。",
                "以后我们合成了铁镐就能挖钻石。",
                "下次我们合成了铁镐再去。",
                "回头我们修好了铁剑再去。",
                "每当我打开了箱子",
                "绝非我打开了箱子",
                "但凡我打开了箱子",
                "不然我打开了箱子",
                "不许我打开了箱子",
                "不用我打开了箱子");

        List<Executable> checks = new ArrayList<>();
        for (String bad : rejectedBoth) {
            checks.add(() -> assertTrue(
                    PresentationTextGuard.hasUnverifiedFirstPersonActionClaim(bad, PlanningCompanionId.ARIA),
                    "Expected dialogue-rejected: " + bad));
            checks.add(() -> assertTrue(
                    PresentationTextGuard.hasUnsupportedActionAssertion(bad),
                    "Expected presentation-rejected: " + bad));
        }
        for (String bad : rejectedPresentation) {
            checks.add(() -> assertTrue(
                    PresentationTextGuard.hasUnsupportedActionAssertion(bad),
                    "Expected presentation-rejected: " + bad));
        }
        for (String ok : allowedBoth) {
            checks.add(() -> assertFalse(
                    PresentationTextGuard.hasUnverifiedFirstPersonActionClaim(ok, PlanningCompanionId.ARIA),
                    "Expected dialogue-allowed: " + ok));
            checks.add(() -> assertFalse(
                    PresentationTextGuard.hasUnsupportedActionAssertion(ok),
                    "Expected presentation-allowed: " + ok));
        }
        for (String ok : allowedDialogueOnly) {
            checks.add(() -> assertFalse(
                    PresentationTextGuard.hasUnverifiedFirstPersonActionClaim(ok, PlanningCompanionId.ARIA),
                    "Expected dialogue-allowed: " + ok));
        }
        assertAll(checks);
    }

    @Test
    void rejectedStructuredActionIsTransientAndIgnoredOnWire() throws Exception {
        Field field = AriaProtocolModels.CompanionReplyResponse.class.getField("rejectedStructuredAction");
        assertTrue(Modifier.isTransient(field.getModifiers()), "rejectedStructuredAction must be transient");
        assertEquals(boolean.class, field.getType());

        AriaProtocolModels.CompanionReplyResponse resp = new AriaProtocolModels.CompanionReplyResponse();
        assertFalse(resp.rejectedStructuredAction);

        resp.rejectedStructuredAction = true;
        String serialized = ProtocolConstants.GSON.toJson(resp);
        assertFalse(serialized.contains("rejectedStructuredAction"),
                "Transient field leaked to JSON: rejectedStructuredAction");
        assertFalse(serialized.contains("rejected_structured_action"),
                "Transient field leaked to JSON: rejected_structured_action");

        String forgedJson = "{\"request_id\":\"r-forged\",\"status\":\"ok\",\"dialogue\":\"好的。\","
                + "\"rejectedStructuredAction\":true,\"rejected_structured_action\":true}";
        AriaProtocolModels.CompanionReplyResponse forged =
                ProtocolConstants.GSON.fromJson(forgedJson, AriaProtocolModels.CompanionReplyResponse.class);
        assertFalse(forged.rejectedStructuredAction);
        assertEquals("好的。", forged.dialogue);
    }

    @Test
    void findDialogueTruthViolationExemptsOnlyMatchingPresentOrFutureAuthorizedMovement() {
        PlanningCompanionId aria = PlanningCompanionId.ARIA;
        String unsupported = PresentationTextGuard.VIOLATION_UNSUPPORTED_ACTION;

        List<String> stayAgreements = List.of(
                "好，我留在这儿等你，早点回来。",
                "好，我在这儿等你啦。",
                "好，我原地待命。",
                "好，我停止跟随。",
                "好，我先停止跟随啦。",
                "I'm staying right here.",
                "I'm waiting here.",
                "I'm standing by.");
        for (String text : stayAgreements) {
            assertEquals(unsupported, PresentationTextGuard.findDialogueTruthViolation(text, aria, null),
                    "3-arg must still block: " + text);
            assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null, AllowedActionType.NONE),
                    "NONE must block: " + text);
            assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null, null),
                    "null action must block: " + text);
            assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null, AllowedActionType.LOOK_AT_PLAYER),
                    "LOOK_AT_PLAYER must block: " + text);
            assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null, AllowedActionType.FOLLOW),
                    "Opposite FOLLOW must block STAY claim: " + text);
            assertNull(PresentationTextGuard.findDialogueTruthViolation(text, aria, null, AllowedActionType.STAY),
                    "Authorized STAY must allow present/future agreement: " + text);
        }
        assertNull(PresentationTextGuard.findDialogueTruthViolation(
                "好，我先停止跟随。", aria, null, AllowedActionType.STAY));
        assertTrue(PresentationTextGuard.hasUnverifiedFirstPersonActionClaim(
                "好，我留在这儿等你，早点回来。", aria));

        List<String> followAgreements = List.of(
                "好，我继续跟随。",
                "好，我开始跟着你。",
                "好，我跟上来啦。",
                "I'm following you now.",
                "I'm now following.");
        for (String text : followAgreements) {
            assertEquals(unsupported, PresentationTextGuard.findDialogueTruthViolation(text, aria, null),
                    "3-arg must still block: " + text);
            assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null, AllowedActionType.NONE),
                    "NONE must block: " + text);
            assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null, AllowedActionType.STAY),
                    "Opposite STAY must block FOLLOW claim: " + text);
            assertNull(PresentationTextGuard.findDialogueTruthViolation(text, aria, null, AllowedActionType.FOLLOW),
                    "Authorized FOLLOW must allow present/future agreement: " + text);
        }

        List<String> blockedEvenOnStay = List.of(
                "我已经停下了。",
                "我已经停止跟随了。",
                "我已留在这儿等你。",
                "我刚停止跟随。",
                "我成功原地待命。",
                "好，我停止跟随了。",
                "好，我在这儿等你了。",
                "好，我停下了。",
                "I'm already staying right here.",
                "I'm staying right here already.",
                "I'm already waiting here.",
                "I've stopped following you.",
                "I stopped following.",
                "I switched to stay mode.",
                "已帮你把铜锭搬进背包，我留在这儿等你。",
                "好，我留在这儿等你，我已开启静音。",
                "好，我留在这儿等你，我已传送过去。",
                "好，我留在这儿等你，我切换为战斗模式。",
                "好，我留在这儿等你，我也继续跟随。");
        for (String text : blockedEvenOnStay) {
            assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null, AllowedActionType.STAY),
                    "STAY must NOT exempt completed/non-movement/mixed claim: " + text);
        }

        List<String> blockedEvenOnFollow = List.of(
                "我已经跟着你了。",
                "我已经开始跟随了。",
                "好，我跟过来了。",
                "好，我继续跟随了。",
                "I'm already following you now.",
                "I have started following you.",
                "I started following.",
                "I switched to follow mode.",
                "已帮你打开了箱子，我继续跟随。",
                "好，我继续跟随，我也留在这儿等你。");
        for (String text : blockedEvenOnFollow) {
            assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null, AllowedActionType.FOLLOW),
                    "FOLLOW must NOT exempt completed/non-movement/mixed claim: " + text);
        }

        String internalIdViolation = PresentationTextGuard.findDialogueTruthViolation(
                "好，我留在这儿等你，参考 ev-carried-01。", aria, null, AllowedActionType.STAY);
        assertNotNull(internalIdViolation);
        assertTrue(internalIdViolation.startsWith("raw_internal_id:"));

        String obsIdViolation = PresentationTextGuard.findDialogueTruthViolation(
                "好，我留在这儿等你，刚才看到 obs-99。", aria, "obs-99", AllowedActionType.STAY);
        assertNotNull(obsIdViolation);
        assertTrue(obsIdViolation.startsWith("raw_internal_id:"));

        // Narration/presentation detectViolations remains unchanged.
        assertTrue(PresentationTextGuard.detectViolations("Aria 留在这儿等你", aria, List.of())
                .contains(unsupported));
    }

    @Test
    void findDialogueTruthViolationBlocksMixedSubjectlessClaimsAfterAuthorizedMovement() {
        PlanningCompanionId aria = PlanningCompanionId.ARIA;
        String unsupported = PresentationTextGuard.VIOLATION_UNSUPPORTED_ACTION;

        List<String> mixedStay = List.of(
                "我留在这儿等你，也已经跟过来了",
                "我留在这儿等你，顺便已经把铜锭搬进背包了",
                "我留在这儿等你，已开启静音。",
                "我留在这儿等你，已执行命令。",
                "我留在这儿等你，已经停下了。",
                "我留在这儿等你并打开了箱子。",
                "我留在这儿等你，也继续跟随。",
                "I'm staying here and opened the chest.",
                "我留在这儿等你，顺便把铜锭搬进背包了",
                "我留在这儿等你，并打开了箱子。",
                "我留在原地等你，已开启静音。",
                "我留在原地等你，顺便已经把铜锭搬进背包了。",
                "我留在原地等你并打开了箱子。",
                "我原地待命等你，已开启静音。",
                "I'm staying here, and opened the chest.");
        List<String> mixedFollow = List.of(
                "我开始跟着你，已开启静音。",
                "我开始跟着你们并打开了箱子。",
                "I'm following you now and opened the chest.");
        List<String> allowedStay = List.of(
                "好，我留在这儿等你，早点回来。",
                "好，我就在这儿等你，早点回来。",
                "行，那我在这儿等你，忙完喊我。",
                "好啊，我在这儿等你，你慢慢来。",
                "我留在这儿等你，你先去开箱子吧。",
                "我留在这儿等你，你刚才已经打开了箱子。",
                "我留在这儿等你，那座营火已经熄灭了。",
                "我留在这儿等你，不会打开箱子的。",
                "我留在这儿等你，你刚才说“我已经打开了箱子”。",
                "我留在这儿等你，原地待命。",
                "我留在原地等你，早点回来。",
                "我留在原地等你，你先去开箱子吧。",
                "I'm staying here and you can open the chest.",
                "I'm staying here and you opened the chest.",
                "I'm staying here and haven't opened the chest.",
                "I'm staying here, standing by.");

        List<Executable> checks = new ArrayList<>();
        for (String text : mixedStay) {
            checks.add(() -> assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null),
                    "3-arg must block mixed STAY: " + text));
            checks.add(() -> assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null, AllowedActionType.STAY),
                    "4-arg STAY must block mixed claim: " + text));
        }
        for (String text : mixedFollow) {
            checks.add(() -> assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null),
                    "3-arg must block mixed FOLLOW: " + text));
            checks.add(() -> assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null, AllowedActionType.FOLLOW),
                    "4-arg FOLLOW must block mixed claim: " + text));
        }
        for (String text : allowedStay) {
            checks.add(() -> assertNull(
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null, AllowedActionType.STAY),
                    "4-arg STAY must allow positive control: " + text));
        }
        assertAll(checks);
    }

    @Test
    void findDialogueTruthViolationBlocksCompletedSuffixesAfterAuthorizedMovementObject() {
        PlanningCompanionId aria = PlanningCompanionId.ARIA;
        String unsupported = PresentationTextGuard.VIOLATION_UNSUPPORTED_ACTION;

        List<String> completedStay = List.of(
                "好，我留在这儿等你了。",
                "好，我切换成待命模式成功。",
                "好，我停止跟随你了。",
                "好，我留在这儿守着了。",
                "我留在原地等你了。",
                "我留在原地待命了。",
                "好，我不再跟着你们了。",
                "I'm staying here successfully.");
        List<String> completedFollow = List.of(
                "好，我开始跟随你了。",
                "好，我切换成跟随模式成功。",
                "我开始跟着你们了。",
                "I'm following you now successfully.");

        List<Executable> checks = new ArrayList<>();
        for (String text : completedStay) {
            checks.add(() -> assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null),
                    "3-arg must block completed STAY: " + text));
            checks.add(() -> assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null, AllowedActionType.STAY),
                    "4-arg STAY must block completed suffix: " + text));
        }
        for (String text : completedFollow) {
            checks.add(() -> assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null),
                    "3-arg must block completed FOLLOW: " + text));
            checks.add(() -> assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null, AllowedActionType.FOLLOW),
                    "4-arg FOLLOW must block completed suffix: " + text));
        }
        assertAll(checks);
    }

    @Test
    void findDialogueTruthViolationCapsCarryOverDepthAndBlocksContrastiveSameClauseJoins() {
        PlanningCompanionId aria = PlanningCompanionId.ARIA;
        String unsupported = PresentationTextGuard.VIOLATION_UNSUPPORTED_ACTION;

        String follow1333 = "我" + "跟上啦".repeat(1333);
        List<String> blockedFollow = List.of(
                follow1333,
                "我" + "跟上啦".repeat(400),
                "我" + "跟上啦".repeat(6));
        List<String> blockedStay = List.of(
                "我" + "原地待命".repeat(999),
                "我" + "原地待命并".repeat(5) + "打开了箱子",
                "我" + "原地待命并".repeat(4) + "打开了箱子",
                "I'm staying put and ".repeat(199) + "I'm staying put");
        String siblingFollow = "我" + "跟上啦，".repeat(999);

        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            for (String text : blockedFollow) {
                assertEquals(unsupported,
                        PresentationTextGuard.findDialogueTruthViolation(text, aria, null),
                        "3-arg must block FOLLOW len=" + text.length());
                assertEquals(unsupported,
                        PresentationTextGuard.findDialogueTruthViolation(text, aria, null, AllowedActionType.FOLLOW),
                        "4-arg FOLLOW must fail closed len=" + text.length());
            }
            for (String text : blockedStay) {
                assertEquals(unsupported,
                        PresentationTextGuard.findDialogueTruthViolation(text, aria, null),
                        "3-arg must block STAY len=" + text.length());
                assertEquals(unsupported,
                        PresentationTextGuard.findDialogueTruthViolation(text, aria, null, AllowedActionType.STAY),
                        "4-arg STAY must fail closed len=" + text.length());
            }

            AtomicReference<String> threadResult = new AtomicReference<>();
            AtomicReference<Throwable> threadError = new AtomicReference<>();
            Thread smallStack = new Thread(null, () -> {
                try {
                    threadResult.set(PresentationTextGuard.findDialogueTruthViolation(
                            follow1333, aria, null, AllowedActionType.FOLLOW));
                } catch (Throwable t) {
                    threadError.set(t);
                }
            }, "ptg-carry-512k", 512L * 1024L);
            smallStack.setDaemon(true);
            smallStack.start();
            smallStack.join(1_500L);
            assertFalse(smallStack.isAlive(), "512 KB-stack thread must finish promptly");
            assertNull(threadError.get(), "512 KB-stack thread must not throw");
            assertEquals(unsupported, threadResult.get());

            assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(siblingFollow, aria, null));
            assertNull(PresentationTextGuard.findDialogueTruthViolation(
                    siblingFollow, aria, null, AllowedActionType.FOLLOW));
        });

        List<String> contrastiveBlockedStay = List.of(
                "我留在这儿等你但已经跟过来了。",
                "我留在这儿等你但是已经跟过来了。",
                "我留在这儿等你不过已经跟过来了。",
                "I'm staying here but opened the chest.",
                "I'm staying here so opened the chest.",
                "I'm staying here yet opened the chest.");
        List<String> allowedStay = List.of(
                "我留在这儿等你并原地待命。",
                "我留在这儿等你，原地待命并停止跟随。",
                "我留在这儿等你但你先去开箱子吧。",
                "我留在这儿等你但早点回来。",
                "I'm staying here but you can open the chest.");

        List<Executable> checks = new ArrayList<>();
        for (String text : contrastiveBlockedStay) {
            checks.add(() -> assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null),
                    "3-arg must block contrastive STAY: " + text));
            checks.add(() -> assertEquals(unsupported,
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null, AllowedActionType.STAY),
                    "4-arg STAY must block contrastive join: " + text));
        }
        for (String text : allowedStay) {
            checks.add(() -> assertNull(
                    PresentationTextGuard.findDialogueTruthViolation(text, aria, null, AllowedActionType.STAY),
                    "4-arg STAY must allow benign control: " + text));
        }
        assertAll(checks);
    }

    private static PerceivedObjectSnapshot validEntity(String registryId, String displayName) {
        return new PerceivedObjectSnapshot(
                PerceivedObjectKind.ENTITY,
                registryId,
                "",
                displayName,
                "",
                ModOwnershipResolution.unknown("test"),
                List.of(),
                0,
                0,
                0,
                List.of(),
                Map.of(),
                "",
                "",
                20.0d,
                20.0d,
                PerceivedObjectSnapshot.AGGRESSION_PASSIVE,
                EvidenceStatus.UNKNOWN,
                null,
                List.of());
    }
}
