package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.ProtocolConstants;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import org.junit.jupiter.api.Test;

/**
 * Pure-Java headless unit tests for Wave 3A Track 2 voice cue definitions, {@link AriaSounds}
 * registry contract, {@code assets/aria/sounds.json} zero-warning layout,
 * {@link CompanionVoiceDispatcher} throttling/mute/pitch invariants, and {@link AriaCompanionEntity}
 * gesture/mood normalization helpers.
 */
class AriaSoundsAndVoiceDispatcherTest {

    @Test
    void companionVoiceCueDefinesExactEightCuesCooldownsCombatClassificationAndFromKey() {
        assertEquals(8, CompanionVoiceCue.values().length);

        assertEquals("greet", CompanionVoiceCue.GREET.cueKey());
        assertEquals(10_000L, CompanionVoiceCue.GREET.perCueCooldownMs());
        assertFalse(CompanionVoiceCue.GREET.isCombatCategory());

        assertEquals("curious", CompanionVoiceCue.CURIOUS.cueKey());
        assertEquals(10_000L, CompanionVoiceCue.CURIOUS.perCueCooldownMs());
        assertFalse(CompanionVoiceCue.CURIOUS.isCombatCategory());

        assertEquals("confirm", CompanionVoiceCue.CONFIRM.cueKey());
        assertEquals(10_000L, CompanionVoiceCue.CONFIRM.perCueCooldownMs());
        assertFalse(CompanionVoiceCue.CONFIRM.isCombatCategory());

        assertEquals("alert", CompanionVoiceCue.ALERT.cueKey());
        assertEquals(10_000L, CompanionVoiceCue.ALERT.perCueCooldownMs());
        assertFalse(CompanionVoiceCue.ALERT.isCombatCategory());

        assertEquals("worried", CompanionVoiceCue.WORRIED.cueKey());
        assertEquals(10_000L, CompanionVoiceCue.WORRIED.perCueCooldownMs());
        assertFalse(CompanionVoiceCue.WORRIED.isCombatCategory());

        assertEquals("combat_start", CompanionVoiceCue.COMBAT_START.cueKey());
        assertEquals(12_000L, CompanionVoiceCue.COMBAT_START.perCueCooldownMs());
        assertTrue(CompanionVoiceCue.COMBAT_START.isCombatCategory());

        assertEquals("combat_done", CompanionVoiceCue.COMBAT_DONE.cueKey());
        assertEquals(12_000L, CompanionVoiceCue.COMBAT_DONE.perCueCooldownMs());
        assertTrue(CompanionVoiceCue.COMBAT_DONE.isCombatCategory());

        assertEquals("hurt", CompanionVoiceCue.HURT.cueKey());
        assertEquals(12_000L, CompanionVoiceCue.HURT.perCueCooldownMs());
        assertTrue(CompanionVoiceCue.HURT.isCombatCategory());

        // Case-insensitive & trimmed lookup; invalid values return empty.
        assertEquals(Optional.of(CompanionVoiceCue.GREET), CompanionVoiceCue.fromKey("greet"));
        assertEquals(Optional.of(CompanionVoiceCue.COMBAT_START), CompanionVoiceCue.fromKey("  COMBAT_START  "));
        assertEquals(Optional.of(CompanionVoiceCue.COMBAT_DONE), CompanionVoiceCue.fromKey("Combat_Done"));
        assertEquals(Optional.of(CompanionVoiceCue.HURT), CompanionVoiceCue.fromKey("HURT"));
        assertEquals(Optional.empty(), CompanionVoiceCue.fromKey(null));
        assertEquals(Optional.empty(), CompanionVoiceCue.fromKey(""));
        assertEquals(Optional.empty(), CompanionVoiceCue.fromKey("   "));
        assertEquals(Optional.empty(), CompanionVoiceCue.fromKey("unknown_cue"));
    }

    @Test
    void ariaSoundsRegistersExactTwentyFourUniqueCharacterCueEventsAndDefaultsNullToAria() {
        assertEquals(3, PlanningCompanionId.values().length);
        assertEquals(24, AriaSounds.allVoiceHolders().size());
        assertEquals(24, AriaSounds.allVoiceSoundKeys().size());
        assertEquals(24, AriaSounds.SOUND_EVENTS.getEntries().size());

        Set<ResourceLocation> seenLocations = new LinkedHashSet<>();
        for (PlanningCompanionId character : PlanningCompanionId.values()) {
            for (CompanionVoiceCue cue : CompanionVoiceCue.values()) {
                String expectedKey = "voice." + character.id() + "." + cue.cueKey();
                assertEquals(expectedKey, AriaSounds.soundKey(character, cue));
                assertTrue(AriaSounds.allVoiceSoundKeys().contains(expectedKey));

                ResourceLocation expectedLoc =
                        ResourceLocation.fromNamespaceAndPath(ProtocolConstants.MOD_ID, expectedKey);
                assertEquals(expectedLoc, AriaSounds.soundLocation(character, cue));

                DeferredHolder<SoundEvent, SoundEvent> holder = AriaSounds.getVoiceHolder(character, cue);
                assertNotNull(holder, "Missing holder for " + expectedKey);
                assertEquals(expectedLoc, holder.getId());
                assertTrue(seenLocations.add(holder.getId()), "Duplicate voice sound id: " + holder.getId());
            }
        }
        assertEquals(24, seenLocations.size());

        // Null character cleanly defaults to ARIA; null cue fails fast.
        assertEquals("voice.aria.greet", AriaSounds.soundKey(null, CompanionVoiceCue.GREET));
        assertEquals(
                AriaSounds.soundLocation(PlanningCompanionId.ARIA, CompanionVoiceCue.ALERT),
                AriaSounds.soundLocation(null, CompanionVoiceCue.ALERT));
        assertSame(
                AriaSounds.getVoiceHolder(PlanningCompanionId.ARIA, CompanionVoiceCue.CONFIRM),
                AriaSounds.getVoiceHolder(null, CompanionVoiceCue.CONFIRM));
        assertThrows(NullPointerException.class, () -> AriaSounds.soundKey(PlanningCompanionId.ARIA, null));
        assertThrows(NullPointerException.class, () -> AriaSounds.getVoiceHolder(PlanningCompanionId.ARIA, null));
    }

    @Test
    void soundsJsonOnClasspathHasExactTwentyFourEmptySoundEntriesAndNoSubtitles() throws Exception {
        String resourcePath = "assets/" + ProtocolConstants.MOD_ID + "/sounds.json";
        String jsonText;
        try (InputStream in = AriaSounds.class.getClassLoader().getResourceAsStream(resourcePath)) {
            assertNotNull(in, "Missing classpath resource: " + resourcePath);
            jsonText = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }

        JsonElement parsed = JsonParser.parseString(jsonText);
        assertTrue(parsed.isJsonObject(), "sounds.json root must be a JSON object");
        JsonObject root = parsed.getAsJsonObject();

        assertEquals(
                AriaSounds.allVoiceSoundKeys(),
                root.keySet(),
                "sounds.json keys must match AriaSounds.allVoiceSoundKeys() 1-to-1");
        assertEquals(24, root.size());

        for (String key : AriaSounds.allVoiceSoundKeys()) {
            JsonObject entry = root.getAsJsonObject(key);
            assertNotNull(entry, "Entry must be a JSON object for key: " + key);
            assertTrue(entry.has("sounds") && entry.get("sounds").isJsonArray(), "Missing sounds array for " + key);
            JsonArray sounds = entry.getAsJsonArray("sounds");
            assertEquals(0, sounds.size(), "Default sounds array must be empty (zero missing-file warnings) for " + key);
            assertFalse(
                    entry.has("subtitle"),
                    "sounds.json must NOT declare subtitle for " + key + " (avoids missing-subtitle warnings)");
        }
    }

    @Test
    void voiceDispatcherEnforcesGlobalPerCueAndCombatCategoryCooldownsDeterministically() {
        assertEquals(3_500L, CompanionVoiceDispatcher.GLOBAL_COOLDOWN_MS);
        assertEquals(10_000L, CompanionVoiceDispatcher.DEFAULT_PER_CUE_COOLDOWN_MS);
        assertEquals(6_000L, CompanionVoiceDispatcher.COMBAT_CATEGORY_COOLDOWN_MS);
        assertEquals(0.85F, CompanionVoiceDispatcher.VOICE_VOLUME, 1e-6F);
        assertEquals(0.97F, CompanionVoiceDispatcher.MIN_VOICE_PITCH, 1e-6F);
        assertEquals(1.03F, CompanionVoiceDispatcher.MAX_VOICE_PITCH, 1e-6F);

        AtomicLong nowMs = new AtomicLong(10_000L);
        CompanionVoiceDispatcher dispatcher = new CompanionVoiceDispatcher(nowMs::get, () -> 0.5D);
        UUID companionA = UUID.randomUUID();
        UUID companionB = UUID.randomUUID();
        UUID ownerA = UUID.randomUUID();

        // 1. Initial play succeeds with expected sound location, volume, and pitch.
        CompanionVoiceDispatcher.DispatchResult r1 =
                dispatcher.tryAcquireCue(companionA, ownerA, PlanningCompanionId.EMBER, CompanionVoiceCue.GREET, false);
        assertTrue(r1.played());
        assertEquals("played", r1.reason());
        assertEquals("aria:voice.ember.greet", r1.soundLocation().toString());
        assertEquals(0.85F, r1.volume(), 1e-6F);
        assertEquals(1.00F, r1.pitch(), 1e-5F);

        // 2. Global cooldown (3,500 ms): +3,499 ms rejected, +3,500 ms allowed for a different cue.
        nowMs.set(13_499L);
        CompanionVoiceDispatcher.DispatchResult tooSoonGlobal =
                dispatcher.tryAcquireCue(companionA, ownerA, PlanningCompanionId.EMBER, CompanionVoiceCue.CONFIRM, false);
        assertFalse(tooSoonGlobal.played());
        assertEquals("global_cooldown", tooSoonGlobal.reason());

        // Independent companion B is unaffected by companion A's cooldown.
        CompanionVoiceDispatcher.DispatchResult otherComp =
                dispatcher.tryAcquireCue(companionB, ownerA, PlanningCompanionId.LYRA, CompanionVoiceCue.GREET, false);
        assertTrue(otherComp.played());
        assertEquals("aria:voice.lyra.greet", otherComp.soundLocation().toString());

        nowMs.set(13_500L);
        CompanionVoiceDispatcher.DispatchResult allowedGlobal =
                dispatcher.tryAcquireCue(companionA, ownerA, PlanningCompanionId.EMBER, CompanionVoiceCue.CONFIRM, false);
        assertTrue(allowedGlobal.played());

        // 3. Per-cue cooldown for non-combat (10,000 ms): GREET played at 10,000 -> rejected at 19,999, allowed at 20,000.
        nowMs.set(19_999L);
        CompanionVoiceDispatcher.DispatchResult tooSoonPerCue =
                dispatcher.tryAcquireCue(companionA, ownerA, PlanningCompanionId.EMBER, CompanionVoiceCue.GREET, false);
        assertFalse(tooSoonPerCue.played());
        assertEquals("per_cue_cooldown", tooSoonPerCue.reason());

        nowMs.set(20_000L);
        CompanionVoiceDispatcher.DispatchResult allowedPerCue =
                dispatcher.tryAcquireCue(companionA, ownerA, PlanningCompanionId.EMBER, CompanionVoiceCue.GREET, false);
        assertTrue(allowedPerCue.played());

        // 4. Combat-category cooldown (6,000 ms): COMBAT_START at 50,000 -> HURT at +4,000 & +5,999 rejected, +6,000 allowed.
        nowMs.set(50_000L);
        assertTrue(dispatcher
                .tryAcquireCue(companionA, ownerA, PlanningCompanionId.ARIA, CompanionVoiceCue.COMBAT_START, false)
                .played());

        nowMs.set(54_000L);
        CompanionVoiceDispatcher.DispatchResult combatCatRejected4s =
                dispatcher.tryAcquireCue(companionA, ownerA, PlanningCompanionId.ARIA, CompanionVoiceCue.HURT, false);
        assertFalse(combatCatRejected4s.played());
        assertEquals("combat_category_cooldown", combatCatRejected4s.reason());

        nowMs.set(55_999L);
        CompanionVoiceDispatcher.DispatchResult combatCatRejected5999 =
                dispatcher.tryAcquireCue(companionA, ownerA, PlanningCompanionId.ARIA, CompanionVoiceCue.HURT, false);
        assertFalse(combatCatRejected5999.played());
        assertEquals("combat_category_cooldown", combatCatRejected5999.reason());

        // Non-combat cue at +4,000 ms (before 6,000 ms combat-category cooldown) is NOT blocked by combat-category cooldown.
        nowMs.set(54_000L);
        assertTrue(dispatcher
                .tryAcquireCue(companionA, ownerA, PlanningCompanionId.ARIA, CompanionVoiceCue.CURIOUS, false)
                .played());
        // Wait past global cooldown from CURIOUS (54,000 + 3,500 = 57,500 >= 56,000) -> HURT allowed.
        nowMs.set(57_500L);
        assertTrue(dispatcher
                .tryAcquireCue(companionA, ownerA, PlanningCompanionId.ARIA, CompanionVoiceCue.HURT, false)
                .played());

        // Direct 6,000 ms boundary test on fresh companion B.
        nowMs.set(80_000L);
        assertTrue(dispatcher
                .tryAcquireCue(companionB, ownerA, PlanningCompanionId.ARIA, CompanionVoiceCue.COMBAT_START, false)
                .played());
        nowMs.set(86_000L);
        assertTrue(dispatcher
                .tryAcquireCue(companionB, ownerA, PlanningCompanionId.ARIA, CompanionVoiceCue.HURT, false)
                .played());

        // 5. Combat per-cue cooldown (12,000 ms): COMBAT_START played at 100,000 -> rejected at 111,999, allowed at 112,000.
        nowMs.set(100_000L);
        assertTrue(dispatcher
                .tryAcquireCue(companionA, ownerA, PlanningCompanionId.ARIA, CompanionVoiceCue.COMBAT_START, false)
                .played());
        nowMs.set(111_999L);
        CompanionVoiceDispatcher.DispatchResult combatPerCueTooSoon =
                dispatcher.tryAcquireCue(companionA, ownerA, PlanningCompanionId.ARIA, CompanionVoiceCue.COMBAT_START, false);
        assertFalse(combatPerCueTooSoon.played());
        assertEquals("per_cue_cooldown", combatPerCueTooSoon.reason());
        nowMs.set(112_000L);
        assertTrue(dispatcher
                .tryAcquireCue(companionA, ownerA, PlanningCompanionId.ARIA, CompanionVoiceCue.COMBAT_START, false)
                .played());

        // 6. resetCooldowns restores immediate playback.
        dispatcher.resetCooldowns(companionA);
        assertTrue(dispatcher
                .tryAcquireCue(companionA, ownerA, PlanningCompanionId.ARIA, CompanionVoiceCue.COMBAT_START, false)
                .played());
        dispatcher.resetCooldowns();
        assertTrue(dispatcher
                .tryAcquireCue(companionA, ownerA, PlanningCompanionId.ARIA, CompanionVoiceCue.COMBAT_START, false)
                .played());
    }

    @Test
    void voiceDispatcherEnforcesAllMuteFlagsAndClampsAdversarialPitchValues() {
        AtomicLong nowMs = new AtomicLong(1_000L);
        AtomicReference<Double> randVal = new AtomicReference<>(0.0D);
        CompanionVoiceDispatcher dispatcher = new CompanionVoiceDispatcher(nowMs::get, randVal::get);

        UUID companion = UUID.randomUUID();
        UUID owner1 = UUID.randomUUID();
        UUID owner2 = UUID.randomUUID();

        // 1. Voice cues disabled.
        dispatcher.setVoiceCuesEnabled(false);
        assertFalse(dispatcher.isVoiceCuesEnabled());
        CompanionVoiceDispatcher.DispatchResult disabled =
                dispatcher.tryAcquireCue(companion, owner1, PlanningCompanionId.ARIA, CompanionVoiceCue.GREET, false);
        assertFalse(disabled.played());
        assertEquals("voice_cues_disabled", disabled.reason());
        dispatcher.setVoiceCuesEnabled(true);

        // 2. Global mute.
        dispatcher.setMuted(true);
        assertTrue(dispatcher.isMuted());
        CompanionVoiceDispatcher.DispatchResult globalMuted =
                dispatcher.tryAcquireCue(companion, owner1, PlanningCompanionId.ARIA, CompanionVoiceCue.GREET, false);
        assertFalse(globalMuted.played());
        assertEquals("global_muted", globalMuted.reason());
        dispatcher.setMuted(false);

        // 3. Owner mute suppresses owner1 while allowing owner2 on a separate companion.
        UUID owner2Companion = UUID.randomUUID();
        dispatcher.setOwnerMuted(owner1, true);
        assertTrue(dispatcher.isOwnerMuted(owner1));
        assertFalse(dispatcher.isOwnerMuted(owner2));
        CompanionVoiceDispatcher.DispatchResult ownerMuted =
                dispatcher.tryAcquireCue(companion, owner1, PlanningCompanionId.ARIA, CompanionVoiceCue.GREET, false);
        assertFalse(ownerMuted.played());
        assertEquals("owner_muted", ownerMuted.reason());
        CompanionVoiceDispatcher.DispatchResult owner2Allowed =
                dispatcher.tryAcquireCue(owner2Companion, owner2, PlanningCompanionId.ARIA, CompanionVoiceCue.GREET, false);
        assertTrue(owner2Allowed.played(), "Muting owner1 must not suppress owner2");
        assertEquals("played", owner2Allowed.reason());
        dispatcher.setOwnerMuted(owner1, false);
        assertFalse(dispatcher.isOwnerMuted(owner1));

        // 4. External /aria mute silent mode.
        CompanionVoiceDispatcher.DispatchResult silent =
                dispatcher.tryAcquireCue(companion, owner1, PlanningCompanionId.ARIA, CompanionVoiceCue.GREET, true);
        assertFalse(silent.played());
        assertEquals("silent_mode", silent.reason());

        // 5. Invalid arguments.
        assertEquals("invalid_args", dispatcher.tryAcquireCue(null, owner1, PlanningCompanionId.ARIA, CompanionVoiceCue.GREET, false).reason());
        assertEquals("invalid_args", dispatcher.tryAcquireCue(companion, owner1, PlanningCompanionId.ARIA, null, false).reason());

        // None of the rejected dispatches consumed cooldown, so the very next call at the same timestamp plays.
        // Test boundary + adversarial random pitch inputs.
        double[] randomInputs = {0.0D, 0.5D, 1.0D, -5.0D, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 2.0D};
        float[] expectedPitches = {0.97F, 1.00F, 1.03F, 0.97F, 1.00F, 1.00F, 1.00F, 1.03F};
        for (int i = 0; i < randomInputs.length; i++) {
            randVal.set(randomInputs[i]);
            CompanionVoiceDispatcher.DispatchResult res =
                    dispatcher.tryAcquireCue(companion, owner1, null, CompanionVoiceCue.GREET, false);
            assertTrue(res.played(), "Expected play for random input " + randomInputs[i]);
            assertEquals("aria:voice.aria.greet", res.soundLocation().toString(), "null character must default to aria");
            assertEquals(0.85F, res.volume(), 1e-6F);
            assertTrue(
                    res.pitch() >= CompanionVoiceDispatcher.MIN_VOICE_PITCH
                            && res.pitch() <= CompanionVoiceDispatcher.MAX_VOICE_PITCH,
                    "Pitch out of [0.97, 1.03] for rand=" + randomInputs[i] + ": " + res.pitch());
            assertEquals(expectedPitches[i], res.pitch(), 1e-5F, "Unexpected pitch for rand=" + randomInputs[i]);
            dispatcher.resetCooldowns();
        }
    }

    @Test
    void voiceDispatcherEvictsLeastRecentlyUsedCompanionPast256Cap() {
        AtomicLong nowMs = new AtomicLong(10_000L);
        CompanionVoiceDispatcher dispatcher = new CompanionVoiceDispatcher(nowMs::get, () -> 0.5D);
        UUID owner = UUID.randomUUID();

        for (int i = 1; i <= 256; i++) {
            assertTrue(
                    dispatcher.tryAcquireCue(new UUID(0L, i), owner, PlanningCompanionId.ARIA, CompanionVoiceCue.GREET, false)
                            .played(),
                    "Initial insert for companion " + i + " must play");
        }

        // Touch entry 1 (still on global cooldown) so entry 2 becomes the eldest LRU entry.
        nowMs.set(10_001L);
        CompanionVoiceDispatcher.DispatchResult touch1 = dispatcher.tryAcquireCue(
                new UUID(0L, 1L), owner, PlanningCompanionId.ARIA, CompanionVoiceCue.CONFIRM, false);
        assertFalse(touch1.played());
        assertEquals("global_cooldown", touch1.reason());

        // Inserting entry 257 must evict entry 2 while keeping entry 1 and entry 3 on cooldown.
        assertTrue(dispatcher.tryAcquireCue(
                        new UUID(0L, 257L), owner, PlanningCompanionId.ARIA, CompanionVoiceCue.GREET, false)
                .played());

        CompanionVoiceDispatcher.DispatchResult still1 = dispatcher.tryAcquireCue(
                new UUID(0L, 1L), owner, PlanningCompanionId.ARIA, CompanionVoiceCue.CONFIRM, false);
        assertFalse(still1.played(), "Recently touched companion 1 must remain on cooldown");
        assertEquals("global_cooldown", still1.reason());

        CompanionVoiceDispatcher.DispatchResult still3 = dispatcher.tryAcquireCue(
                new UUID(0L, 3L), owner, PlanningCompanionId.ARIA, CompanionVoiceCue.CONFIRM, false);
        assertFalse(still3.played(), "Companion 3 must remain on cooldown before re-inserting companion 2");
        assertEquals("global_cooldown", still3.reason());

        CompanionVoiceDispatcher.DispatchResult evicted2 = dispatcher.tryAcquireCue(
                new UUID(0L, 2L), owner, PlanningCompanionId.ARIA, CompanionVoiceCue.GREET, false);
        assertTrue(evicted2.played(), "Eldest untouched companion 2 must be evicted when inserting companion 257");
    }

    @Test
    void companionEntityNormalizesGestureAndMoodIdsAndPreservesFrozenConstants() {
        assertEquals(60, AriaCompanionEntity.COMBAT_BUSY_LINGER_TICKS);
        assertEquals(24, AriaCompanionEntity.DEFAULT_GESTURE_DURATION_TICKS);
        assertEquals(100, AriaCompanionEntity.DEFAULT_LOOK_TARGET_TICKS);

        assertEquals(AriaCompanionEntity.GESTURE_NONE, AriaCompanionEntity.normalizeGestureId(null));
        assertEquals(AriaCompanionEntity.GESTURE_NONE, AriaCompanionEntity.normalizeGestureId(""));
        assertEquals(AriaCompanionEntity.GESTURE_NONE, AriaCompanionEntity.normalizeGestureId("   "));
        assertEquals(AriaCompanionEntity.GESTURE_NONE, AriaCompanionEntity.normalizeGestureId("backflip"));
        assertEquals(AriaCompanionEntity.GESTURE_NONE, AriaCompanionEntity.normalizeGestureId("NONE"));
        assertEquals(AriaCompanionEntity.GESTURE_NOD, AriaCompanionEntity.normalizeGestureId("  Nod  "));
        assertEquals(AriaCompanionEntity.GESTURE_HEAD_TILT, AriaCompanionEntity.normalizeGestureId("HEAD_TILT"));
        assertEquals(AriaCompanionEntity.GESTURE_WAVE, AriaCompanionEntity.normalizeGestureId("wave"));
        assertEquals(AriaCompanionEntity.GESTURE_LOOK_TARGET, AriaCompanionEntity.normalizeGestureId("look_target"));
        assertEquals(AriaCompanionEntity.GESTURE_ALERT_STANCE, AriaCompanionEntity.normalizeGestureId("Alert_Stance"));

        assertEquals(AriaCompanionEntity.MOOD_CALM, AriaCompanionEntity.normalizeMoodId(null));
        assertEquals(AriaCompanionEntity.MOOD_CALM, AriaCompanionEntity.normalizeMoodId(""));
        assertEquals(AriaCompanionEntity.MOOD_CALM, AriaCompanionEntity.normalizeMoodId("   "));
        assertEquals(AriaCompanionEntity.MOOD_CALM, AriaCompanionEntity.normalizeMoodId("furious"));
        assertEquals(AriaCompanionEntity.MOOD_CALM, AriaCompanionEntity.normalizeMoodId("CALM"));
        assertEquals(AriaCompanionEntity.MOOD_CURIOUS, AriaCompanionEntity.normalizeMoodId(" Curious "));
        assertEquals(AriaCompanionEntity.MOOD_HAPPY, AriaCompanionEntity.normalizeMoodId("HAPPY"));
        assertEquals(AriaCompanionEntity.MOOD_WORRIED, AriaCompanionEntity.normalizeMoodId("worried"));
        assertEquals(AriaCompanionEntity.MOOD_ALERT, AriaCompanionEntity.normalizeMoodId("Alert"));
        assertEquals(AriaCompanionEntity.MOOD_SURPRISED, AriaCompanionEntity.normalizeMoodId("SURPRISED"));
        assertEquals(AriaCompanionEntity.MOOD_FOCUSED, AriaCompanionEntity.normalizeMoodId("focused"));
    }
}
