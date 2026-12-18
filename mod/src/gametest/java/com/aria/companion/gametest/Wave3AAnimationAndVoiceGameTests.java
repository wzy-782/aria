package com.aria.companion.gametest;

import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaCompanionMode;
import com.aria.companion.game.AriaEntities;
import com.aria.companion.game.AriaSounds;
import com.aria.companion.game.AriaWorldData;
import com.aria.companion.game.CompanionVoiceCue;
import com.aria.companion.game.CompanionVoiceDispatcher;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.PlanningCompanionId;
import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.registries.DeferredHolder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Live headless NeoForge 1.21.1 GameTests for Wave 3A Track 2:
 * 1) Clean human/player sound overrides, all 24 bound AriaSounds registry entries, and live
 *    CompanionVoiceDispatcher cooldown &amp; mute/silent-mode enforcement;
 * 2) Synced combat-busy state, 60-tick post-combat linger expiration, and combat-end NOD + CALM
 *    zero-cloud micro-reaction;
 * 3) Synced gestures (including repeated-gesture nonce increment &amp; auto-expiration), mood
 *    normalization, world &amp; entity look targets, dialogue-focus &gt;16-block auto-clear,
 *    transient-only NBT hygiene, and summon/action micro-reactions with zero cloud calls.
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class Wave3AAnimationAndVoiceGameTests {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria_gametest.wave3a");
    private static final int BLOCK_FLAGS = 2;

    private Wave3AAnimationAndVoiceGameTests() {}

    /**
     * Centers every test arena inside the GameTest structure's own guaranteed entity-ticking chunk
     * so no entity ever crosses into a non-entity-ticking border chunk.
     */
    private static BlockPos chunkCenterBase(GameTestHelper helper, int yOffset) {
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        ChunkPos cp = new ChunkPos(origin);
        return new BlockPos(cp.getMinBlockX() + 8, origin.getY() + yOffset, cp.getMinBlockZ() + 8);
    }

    @GameTest(template = "empty", batch = "wave3a_01", timeoutTicks = 120)
    public static void w3a01CleanHumanSoundOverridesAndVoiceRegistry(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = chunkCenterBase(helper, 12);
        UUID ownerUuid = UUID.randomUUID();
        ServerPlayer owner = FakePlayerFactory.get(level, new GameProfile(ownerUuid, "AriaW3A01Owner"));

        CompanionVoiceDispatcher dispatcher = CompanionVoiceDispatcher.getDefault();
        AriaBridgeService bridge = McRegistrationHooks.getOrCreateBridgeService();
        boolean prevEnabled = dispatcher.isVoiceCuesEnabled();
        boolean prevMuted = dispatcher.isMuted();
        boolean prevOwnerMuted = dispatcher.isOwnerMuted(ownerUuid);
        boolean prevSilentMode = bridge.isSilentMode();

        clearRegion(level, base, 4, -1, 5);
        buildFlatStonePlatform(level, base, 3);
        positionPlayer(owner, base.getX() + 0.5D, base.getY() + 1.0D, base.getZ() + 0.5D, 0.0F, 0.0F);
        AriaWorldData.get(server).setCompanionMode(ownerUuid, AriaCompanionMode.STAY);

        try {
            AriaCompanionEntity.SummonResult summon = AriaCompanionEntity.summonOrRecall(owner);
            helper.assertTrue(
                    summon.safeSpotFound() && summon.companion() != null,
                    "Expected companion to summon cleanly on stone platform");
            AriaCompanionEntity companion = summon.companion();

            // 1. Clean vanilla human/player sound overrides.
            helper.assertTrue(
                    companion.getSoundSource() == SoundSource.NEUTRAL,
                    "Expected SoundSource.NEUTRAL, got " + companion.getSoundSource());
            helper.assertTrue(
                    companion.getAmbientSound() == null,
                    "Expected null ambient sound, got " + companion.getAmbientSound());
            helper.assertTrue(
                    companion.getHurtSound(level.damageSources().generic()) == SoundEvents.PLAYER_HURT,
                    "Expected SoundEvents.PLAYER_HURT");
            helper.assertTrue(
                    companion.getDeathSound() == SoundEvents.PLAYER_DEATH,
                    "Expected SoundEvents.PLAYER_DEATH");

            // 2. All 24 AriaSounds holders are bound and present in BuiltInRegistries.SOUND_EVENT.
            helper.assertTrue(
                    AriaSounds.allVoiceHolders().size() == 24,
                    "Expected 24 voice sound holders, got " + AriaSounds.allVoiceHolders().size());
            for (PlanningCompanionId character : PlanningCompanionId.values()) {
                for (CompanionVoiceCue cue : CompanionVoiceCue.values()) {
                    DeferredHolder<SoundEvent, SoundEvent> holder = AriaSounds.getVoiceHolder(character, cue);
                    helper.assertTrue(holder.isBound(), "Unbound sound holder: " + holder.getId());
                    helper.assertTrue(
                            BuiltInRegistries.SOUND_EVENT.containsKey(holder.getId()),
                            "Missing from BuiltInRegistries.SOUND_EVENT: " + holder.getId());
                    SoundEvent registryEvent = BuiltInRegistries.SOUND_EVENT.get(holder.getId());
                    SoundEvent resolvedEvent = AriaSounds.getVoiceEvent(character, cue);
                    helper.assertTrue(
                            registryEvent != null && registryEvent == holder.get() && registryEvent == resolvedEvent,
                            "Registry sound event mismatch for " + holder.getId());
                }
            }

            // 3. Live ServerLevel CompanionVoiceDispatcher execution, cooldowns, and mute/silent-mode gates.
            dispatcher.setVoiceCuesEnabled(true);
            dispatcher.setMuted(false);
            dispatcher.setOwnerMuted(ownerUuid, false);
            bridge.setSilentMode(false);
            dispatcher.resetCooldowns(companion.getUUID());

            helper.assertTrue(
                    CompanionVoiceDispatcher.playCue(companion, CompanionVoiceCue.GREET),
                    "First live playCue(GREET) must succeed on ServerLevel");
            helper.assertTrue(
                    !CompanionVoiceDispatcher.playCue(companion, CompanionVoiceCue.CONFIRM),
                    "Immediate second playCue must be throttled by 3500ms global cooldown");

            // Mute flags & live /aria mute silent mode must suppress dispatch.
            dispatcher.resetCooldowns(companion.getUUID());
            dispatcher.setVoiceCuesEnabled(false);
            helper.assertTrue(
                    !CompanionVoiceDispatcher.playCue(companion, CompanionVoiceCue.CONFIRM),
                    "Disabled voice cues must suppress live playCue");
            dispatcher.setVoiceCuesEnabled(true);

            dispatcher.setMuted(true);
            helper.assertTrue(
                    !CompanionVoiceDispatcher.playCue(companion, CompanionVoiceCue.CONFIRM),
                    "Global mute must suppress live playCue");
            dispatcher.setMuted(false);

            dispatcher.setOwnerMuted(ownerUuid, true);
            helper.assertTrue(
                    !CompanionVoiceDispatcher.playCue(companion, CompanionVoiceCue.CONFIRM),
                    "Owner mute must suppress live playCue");
            dispatcher.setOwnerMuted(ownerUuid, false);

            bridge.setSilentMode(true);
            helper.assertTrue(
                    !CompanionVoiceDispatcher.playCue(companion, CompanionVoiceCue.CONFIRM),
                    "Live /aria mute silent mode must suppress playCue");
            bridge.setSilentMode(false);

            // Verify per-character playback (EMBER & LYRA) succeeds without exception.
            companion.setActiveCharacter(PlanningCompanionId.EMBER);
            dispatcher.resetCooldowns(companion.getUUID());
            helper.assertTrue(
                    CompanionVoiceDispatcher.playCue(companion, CompanionVoiceCue.CURIOUS),
                    "Ember live playCue(CURIOUS) must succeed");

            companion.setActiveCharacter(PlanningCompanionId.LYRA);
            dispatcher.resetCooldowns(companion.getUUID());
            helper.assertTrue(
                    CompanionVoiceDispatcher.playCue(companion, CompanionVoiceCue.ALERT),
                    "Lyra live playCue(ALERT) must succeed");

            LOGGER.info("[ARIA_WAVE3A_GT] w3a01 PASS: clean human sounds, 24/24 bound voice events, live dispatcher cooldowns & mute gates");
            helper.succeed();
        } finally {
            dispatcher.setVoiceCuesEnabled(prevEnabled);
            dispatcher.setMuted(prevMuted);
            dispatcher.setOwnerMuted(ownerUuid, prevOwnerMuted);
            dispatcher.resetCooldowns();
            bridge.setSilentMode(prevSilentMode);
            AriaCompanionEntity.clearFakeOwnerBinding(server, ownerUuid);
            discardCompanionsFor(server, ownerUuid);
            clearRegion(level, base, 4, -1, 5);
        }
    }

    @GameTest(template = "empty", batch = "wave3a_02", timeoutTicks = 200)
    public static void w3a02CombatBusyStateAndCombatEndMicroReaction(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = chunkCenterBase(helper, 12);
        UUID ownerUuid = UUID.randomUUID();
        ServerPlayer owner = FakePlayerFactory.get(level, new GameProfile(ownerUuid, "AriaW3A02Owner"));

        buildEnclosedRoofedArena(level, base, 5, 5);
        positionPlayer(owner, base.getX() + 0.5D, base.getY() + 1.0D, base.getZ() + 0.5D, -90.0F, 0.0F);
        AriaWorldData.get(server).setCompanionMode(ownerUuid, AriaCompanionMode.FOLLOW);

        AriaCompanionEntity.SummonResult summon = AriaCompanionEntity.summonOrRecall(owner);
        if (!summon.safeSpotFound() || summon.companion() == null) {
            clearRegion(level, base, 6, -1, 6);
            helper.fail("w3a02 failed to summon companion");
            return;
        }
        AriaCompanionEntity companion = summon.companion();
        companion.moveTo(base.getX() - 2.5D, base.getY() + 1.0D, base.getZ() + 0.5D, 0.0F, 0.0F);
        companion.setCompanionMode(AriaCompanionMode.FOLLOW);
        companion.setMoodState(AriaCompanionEntity.MOOD_CALM);
        companion.triggerGesture(AriaCompanionEntity.GESTURE_NONE, 0);

        Zombie zombie = EntityType.ZOMBIE.create(level);
        if (zombie == null) {
            discardCompanionsFor(server, ownerUuid);
            clearRegion(level, base, 6, -1, 6);
            helper.fail("w3a02 failed to create Zombie");
            return;
        }
        zombie.moveTo(base.getX() + 3.5D, base.getY() + 1.0D, base.getZ() + 0.5D, 0.0F, 0.0F);
        zombie.setNoAi(true);
        level.addFreshEntity(zombie);

        Runnable cleanup = () -> {
            CompanionVoiceDispatcher.getDefault().resetCooldowns();
            if (!zombie.isRemoved()) {
                zombie.discard();
            }
            AriaCompanionEntity.clearFakeOwnerBinding(server, ownerUuid);
            discardCompanionsFor(server, ownerUuid);
            clearRegion(level, base, 6, -1, 6);
        };

        try {
            // 1. At rest before targeting: not busy in combat, calm mood.
            helper.assertTrue(!companion.isBusyInCombat(), "Companion must NOT be busyInCombat at rest");
            helper.assertTrue(
                    AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                    "Expected MOOD_CALM at rest, got " + companion.getActiveMoodId());

            // 2. Acquire live hostile target -> busyInCombat == true and MOOD_ALERT micro-reaction.
            companion.setTarget(zombie);
            helper.assertTrue(companion.isBusyInCombat(), "Companion must be busyInCombat when targeting live Zombie");
            helper.assertTrue(
                    AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                    "Combat start must set MOOD_ALERT, got " + companion.getActiveMoodId());
        } catch (RuntimeException ex) {
            cleanup.run();
            throw ex;
        }

        AtomicInteger combatHitTick = new AtomicInteger(-1);

        // Tick 2: verify target still active, apply a real hostile hit, then defeat the Zombie.
        helper.runAfterDelay(2, () -> {
            try {
                helper.assertTrue(companion.isBusyInCombat(), "Companion must stay busyInCombat while Zombie is alive");
                helper.assertTrue(companion.getTarget() == zombie, "Expected companion target to remain Zombie");

                boolean hurtApplied = companion.hurt(level.damageSources().mobAttack(zombie), 2.0F);
                helper.assertTrue(hurtApplied, "Expected hostile Zombie hit to register on companion");
                combatHitTick.set(companion.tickCount);
                helper.assertTrue(companion.isBusyInCombat(), "Companion must be busyInCombat after hostile hit");

                zombie.kill();
            } catch (RuntimeException ex) {
                cleanup.run();
                throw ex;
            }
        });

        // Tick 6 (4 ticks after zombie defeat): verify combat-end NOD + CALM restore + linger still active.
        helper.runAfterDelay(6, () -> {
            try {
                helper.assertTrue(companion.getTarget() == null, "Defeated Zombie target must clear on server tick");
                helper.assertTrue(
                        AriaCompanionEntity.GESTURE_NOD.equals(companion.getActiveGestureId()),
                        "Combat end must trigger GESTURE_NOD, got " + companion.getActiveGestureId());
                helper.assertTrue(
                        AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                        "Combat end must restore MOOD_ALERT -> MOOD_CALM, got " + companion.getActiveMoodId());
                helper.assertTrue(
                        companion.isBusyInCombat(),
                        "busyInCombat must linger for 60 ticks after combat hit (elapsed="
                                + (companion.tickCount - combatHitTick.get()) + ")");
            } catch (RuntimeException ex) {
                cleanup.run();
                throw ex;
            }
        });

        // Tick 72 (70 ticks after hit > 60-tick COMBAT_BUSY_LINGER_TICKS): linger must expire cleanly to false.
        helper.runAfterDelay(72, () -> {
            try {
                int elapsed = companion.tickCount - combatHitTick.get();
                helper.assertTrue(
                        elapsed >= AriaCompanionEntity.COMBAT_BUSY_LINGER_TICKS,
                        "Expected >= 60 ticks elapsed since hostile hit, got " + elapsed);
                helper.assertTrue(
                        !companion.isBusyInCombat(),
                        "busyInCombat must expire back to false after 60-tick linger (elapsed=" + elapsed + ")");
                helper.assertTrue(
                        AriaCompanionEntity.GESTURE_NONE.equals(companion.getActiveGestureId()),
                        "18-tick combat-end NOD should have auto-expired by tick 72, got " + companion.getActiveGestureId());
                LOGGER.info("[ARIA_WAVE3A_GT] w3a02 PASS: combat-busy active -> NOD+CALM on kill -> linger expired at +{} ticks", elapsed);
                helper.succeed();
            } finally {
                cleanup.run();
            }
        });
    }

    @GameTest(template = "empty", batch = "wave3a_03", timeoutTicks = 200)
    public static void w3a03SyncedGestureMoodLookTargetAndDialogueFocus(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = chunkCenterBase(helper, 12);
        UUID ownerUuid = UUID.randomUUID();
        ServerPlayer owner = FakePlayerFactory.get(level, new GameProfile(ownerUuid, "AriaW3A03Owner"));

        clearRegion(level, base, 6, -1, 5);
        buildFlatStonePlatform(level, base, 5);
        positionPlayer(owner, base.getX() + 0.5D, base.getY() + 1.0D, base.getZ() + 0.5D, 0.0F, 0.0F);
        AriaWorldData.get(server).setCompanionMode(ownerUuid, AriaCompanionMode.STAY);

        // Zero-cloud contract check: API key must be unset during offline GameTest execution.
        String apiKey = System.getenv("ARIA_LLM_API_KEY");
        if (apiKey != null && !apiKey.isBlank()) {
            clearRegion(level, base, 6, -1, 5);
            helper.fail("ARIA_LLM_API_KEY must be unset during Wave 3A GameTests");
            return;
        }

        AriaCompanionEntity.SummonResult summon = AriaCompanionEntity.summonOrRecall(owner);
        if (!summon.safeSpotFound() || summon.companion() == null) {
            clearRegion(level, base, 6, -1, 5);
            helper.fail("w3a03 failed to summon companion");
            return;
        }
        AriaCompanionEntity companion = summon.companion();

        ArmorStand lookProp = EntityType.ARMOR_STAND.create(level);
        if (lookProp == null) {
            discardCompanionsFor(server, ownerUuid);
            clearRegion(level, base, 6, -1, 5);
            helper.fail("w3a03 failed to create ArmorStand look target");
            return;
        }
        lookProp.moveTo(base.getX() + 3.5D, base.getY() + 1.0D, base.getZ() + 0.5D, 0.0F, 0.0F);
        lookProp.setNoGravity(true);
        level.addFreshEntity(lookProp);

        Runnable cleanup = () -> {
            CompanionVoiceDispatcher.getDefault().resetCooldowns();
            if (!lookProp.isRemoved()) {
                lookProp.discard();
            }
            AriaCompanionEntity.clearFakeOwnerBinding(server, ownerUuid);
            discardCompanionsFor(server, ownerUuid);
            clearRegion(level, base, 6, -1, 5);
        };

        try {
            // 1. summonOrRecall triggers GESTURE_WAVE (22 ticks) with zero cloud calls.
            helper.assertTrue(
                    AriaCompanionEntity.GESTURE_WAVE.equals(companion.getActiveGestureId()),
                    "summonOrRecall must trigger GESTURE_WAVE, got " + companion.getActiveGestureId());
            helper.assertTrue(
                    companion.getGestureDurationTicks() == 22,
                    "Expected summon wave duration 22, got " + companion.getGestureDurationTicks());
            helper.assertTrue(companion.getGestureTriggerNonce() >= 1, "Expected gesture nonce >= 1 after summon");

            // 2. applyAction(FOLLOW) and applyAction(STAY) both trigger GESTURE_NOD (16 ticks) and increment nonce.
            int nonceBeforeFollow = companion.getGestureTriggerNonce();
            helper.assertTrue(
                    AriaCompanionEntity.applyAction(owner, AllowedActionType.FOLLOW),
                    "applyAction(FOLLOW) must succeed");
            helper.assertTrue(
                    AriaCompanionEntity.GESTURE_NOD.equals(companion.getActiveGestureId()),
                    "applyAction(FOLLOW) must trigger GESTURE_NOD");
            helper.assertTrue(
                    companion.getGestureTriggerNonce() == nonceBeforeFollow + 1,
                    "applyAction(FOLLOW) must increment gesture nonce");

            int nonceBeforeStay = companion.getGestureTriggerNonce();
            helper.assertTrue(
                    AriaCompanionEntity.applyAction(owner, AllowedActionType.STAY),
                    "applyAction(STAY) must succeed");
            helper.assertTrue(
                    AriaCompanionEntity.GESTURE_NOD.equals(companion.getActiveGestureId()),
                    "applyAction(STAY) must trigger GESTURE_NOD");
            helper.assertTrue(
                    companion.getGestureTriggerNonce() == nonceBeforeStay + 1,
                    "Repeated GESTURE_NOD from applyAction(STAY) must still increment gesture nonce");

            // 3. Direct repeated identical triggerGesture("nod", 10) increments nonce monotonically.
            int nonceBeforeFirstNod = companion.getGestureTriggerNonce();
            companion.triggerGesture("  NOD  ", 10);
            int nonceAfterFirstNod = companion.getGestureTriggerNonce();
            companion.triggerGesture("nod", 10);
            int nonceAfterSecondNod = companion.getGestureTriggerNonce();
            helper.assertTrue(nonceAfterFirstNod == nonceBeforeFirstNod + 1, "First direct nod must increment nonce");
            helper.assertTrue(nonceAfterSecondNod == nonceAfterFirstNod + 1, "Second identical nod must increment nonce");
            helper.assertTrue(companion.getGestureDurationTicks() == 10, "Expected duration 10");

            // 4. Mood normalization & sync.
            companion.setMoodState("  CURIOUS ");
            helper.assertTrue(AriaCompanionEntity.MOOD_CURIOUS.equals(companion.getActiveMoodId()), "Expected curious");
            companion.setMoodState("nonexistent_mood");
            helper.assertTrue(AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()), "Unknown mood must normalize to calm");
            companion.setMoodState(AriaCompanionEntity.MOOD_FOCUSED);
            helper.assertTrue(AriaCompanionEntity.MOOD_FOCUSED.equals(companion.getActiveMoodId()), "Expected focused");

            // 5. lookAtWorldPoint sync + non-finite rejection + re-arm for auto-expiration.
            double targetX = base.getX() + 4.25D;
            double targetY = base.getY() + 2.5D;
            double targetZ = base.getZ() - 3.75D;
            companion.lookAtWorldPoint(targetX, targetY, targetZ, 12);
            helper.assertTrue(companion.hasLookTarget(), "lookAtWorldPoint must set hasLookTarget=true");
            helper.assertTrue(Math.abs(companion.getLookTargetX() - targetX) < 1e-3D, "lookTargetX mismatch");
            helper.assertTrue(Math.abs(companion.getLookTargetY() - targetY) < 1e-3D, "lookTargetY mismatch");
            helper.assertTrue(Math.abs(companion.getLookTargetZ() - targetZ) < 1e-3D, "lookTargetZ mismatch");

            companion.lookAtWorldPoint(Double.NaN, targetY, targetZ, 12);
            helper.assertTrue(!companion.hasLookTarget(), "Non-finite lookAtWorldPoint must clear look target");
            companion.lookAtWorldPoint(targetX, targetY, targetZ, 12);
            helper.assertTrue(companion.hasLookTarget(), "Re-armed lookAtWorldPoint must be active");

            // 6. Dialogue focus sync.
            companion.setDialogueFocused(true);
            helper.assertTrue(companion.isDialogueFocused(), "setDialogueFocused(true) must sync true");

            // 7. Transient animation/mood/look/dialogue fields must NOT bloat entity NBT save.
            CompoundTag saved = new CompoundTag();
            companion.addAdditionalSaveData(saved);
            for (String key : saved.getAllKeys()) {
                String lower = key.toLowerCase(Locale.ROOT);
                helper.assertTrue(
                        !lower.contains("gesture")
                                && !lower.contains("mood")
                                && !lower.contains("look")
                                && !lower.contains("dialogue")
                                && !lower.contains("busy"),
                        "Transient animation state leaked into entity NBT key: " + key);
            }
            AriaCompanionEntity freshReload = AriaEntities.ARIA_COMPANION.get().create(level);
            helper.assertTrue(freshReload != null, "Failed to instantiate fresh AriaCompanionEntity for NBT check");
            freshReload.readAdditionalSaveData(saved);
            helper.assertTrue(
                    freshReload.getOwnerUuid().map(ownerUuid::equals).orElse(false),
                    "Persistent OwnerUUID must survive NBT round-trip");
            helper.assertTrue(
                    freshReload.getCompanionMode() == AriaCompanionMode.STAY,
                    "Persistent CompanionMode must survive NBT round-trip");
            helper.assertTrue(
                    AriaCompanionEntity.GESTURE_NONE.equals(freshReload.getActiveGestureId())
                            && freshReload.getGestureTriggerNonce() == 0
                            && freshReload.getGestureDurationTicks() == 0
                            && AriaCompanionEntity.MOOD_CALM.equals(freshReload.getActiveMoodId())
                            && !freshReload.hasLookTarget()
                            && !freshReload.isDialogueFocused()
                            && !freshReload.isBusyInCombat(),
                    "Fresh entity after readAdditionalSaveData must keep all transient animation fields at defaults");
        } catch (RuntimeException ex) {
            cleanup.run();
            throw ex;
        }

        // Tick 16: 10-tick gesture and 12-tick world look target must both have auto-expired;
        // then arm lookAtEntityBriefly(12) + move target + move owner > 16 blocks to auto-clear dialogue focus.
        helper.runAfterDelay(16, () -> {
            try {
                helper.assertTrue(
                        AriaCompanionEntity.GESTURE_NONE.equals(companion.getActiveGestureId()),
                        "10-tick gesture must auto-expire to GESTURE_NONE, got " + companion.getActiveGestureId());
                helper.assertTrue(
                        companion.getGestureDurationTicks() == 0,
                        "Expired gesture duration must reset to 0");
                helper.assertTrue(
                        !companion.hasLookTarget(),
                        "12-tick lookAtWorldPoint must auto-expire");
                helper.assertTrue(
                        companion.isDialogueFocused(),
                        "Dialogue focus must stay true while owner remains within 16 blocks");

                companion.lookAtEntityBriefly(lookProp, 12);
                helper.assertTrue(companion.hasLookTarget(), "lookAtEntityBriefly must activate hasLookTarget");
                // Move look target entity so live tracking updates on next server tick.
                lookProp.setPos(base.getX() + 3.5D, base.getY() + 1.0D, base.getZ() + 2.5D);
                // Move owner > 16 blocks away so dialogue focus auto-clears on server tick.
                positionPlayer(owner, base.getX() + 20.5D, base.getY() + 1.0D, base.getZ() + 0.5D, 0.0F, 0.0F);
            } catch (RuntimeException ex) {
                cleanup.run();
                throw ex;
            }
        });

        // Tick 20: verify dialogue focus auto-cleared (>16 blocks) & lookAtEntityBriefly tracked moved ArmorStand.
        helper.runAfterDelay(20, () -> {
            try {
                helper.assertTrue(
                        !companion.isDialogueFocused(),
                        "Dialogue focus must auto-clear once owner moves > 16 blocks away");
                helper.assertTrue(companion.hasLookTarget(), "lookAtEntityBriefly must still be active at +4 ticks");
                helper.assertTrue(
                        Math.abs(companion.getLookTargetZ() - lookProp.getZ()) < 0.1D,
                        "lookAtEntityBriefly must track moved entity Z=" + lookProp.getZ()
                                + ", got " + companion.getLookTargetZ());
            } catch (RuntimeException ex) {
                cleanup.run();
                throw ex;
            }
        });

        // Tick 34: 12-tick lookAtEntityBriefly must have auto-expired cleanly.
        helper.runAfterDelay(34, () -> {
            try {
                helper.assertTrue(
                        !companion.hasLookTarget(),
                        "12-tick lookAtEntityBriefly must auto-expire cleanly");
                LOGGER.info("[ARIA_WAVE3A_GT] w3a03 PASS: gesture nonce/expiry, mood sync, world+entity look target, >16m dialogue auto-clear, clean NBT, zero-cloud reactions");
                helper.succeed();
            } finally {
                cleanup.run();
            }
        });
    }

    // --- Shared Arena & Cleanup Helpers ---

    private static void positionPlayer(ServerPlayer player, double x, double y, double z, float yRot, float xRot) {
        player.setPos(x, y, z);
        player.setYRot(yRot);
        player.setYHeadRot(yRot);
        player.setXRot(xRot);
        player.setOnGround(true);
    }

    private static void buildFlatStonePlatform(ServerLevel level, BlockPos center, int radiusXZ) {
        for (int dx = -radiusXZ; dx <= radiusXZ; dx++) {
            for (int dz = -radiusXZ; dz <= radiusXZ; dz++) {
                level.setBlock(center.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), BLOCK_FLAGS);
            }
        }
    }

    private static void buildEnclosedRoofedArena(ServerLevel level, BlockPos center, int radiusXZ, int roofDy) {
        clearRegion(level, center, radiusXZ + 1, -1, roofDy + 1);
        for (int dx = -radiusXZ; dx <= radiusXZ; dx++) {
            for (int dz = -radiusXZ; dz <= radiusXZ; dz++) {
                level.setBlock(center.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), BLOCK_FLAGS);
                level.setBlock(center.offset(dx, roofDy, dz), Blocks.STONE.defaultBlockState(), BLOCK_FLAGS);
                boolean isPerimeter = Math.abs(dx) == radiusXZ || Math.abs(dz) == radiusXZ;
                if (isPerimeter) {
                    for (int dy = 1; dy < roofDy; dy++) {
                        level.setBlock(center.offset(dx, dy, dz), Blocks.STONE.defaultBlockState(), BLOCK_FLAGS);
                    }
                }
            }
        }
    }

    private static void clearRegion(ServerLevel level, BlockPos center, int radiusXZ, int minDy, int maxDy) {
        for (int dx = -radiusXZ; dx <= radiusXZ; dx++) {
            for (int dz = -radiusXZ; dz <= radiusXZ; dz++) {
                for (int dy = maxDy; dy >= minDy; dy--) {
                    level.setBlock(center.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), BLOCK_FLAGS);
                }
            }
        }
    }

    private static void discardCompanionsFor(MinecraftServer server, UUID ownerUuid) {
        for (ServerLevel lvl : server.getAllLevels()) {
            List<AriaCompanionEntity> toDiscard = new ArrayList<>();
            for (Entity entity : lvl.getAllEntities()) {
                if (entity instanceof AriaCompanionEntity companion
                        && companion.getOwnerUuid().map(ownerUuid::equals).orElse(false)) {
                    toDiscard.add(companion);
                }
            }
            toDiscard.forEach(Entity::discard);
        }
    }
}
