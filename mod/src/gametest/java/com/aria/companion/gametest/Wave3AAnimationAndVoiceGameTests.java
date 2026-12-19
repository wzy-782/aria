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
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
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

    @GameTest(template = "empty", batch = "wave3a_04", timeoutTicks = 120)
    public static void w3a04CombatExitMoodDiscardAndMultiMobVictory(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = chunkCenterBase(helper, 12);
        UUID ownerUuid = UUID.randomUUID();
        ServerPlayer owner = FakePlayerFactory.get(level, new GameProfile(ownerUuid, "AriaW3A04Owner"));
        owner.setGameMode(GameType.SURVIVAL);

        CompanionVoiceDispatcher dispatcher = CompanionVoiceDispatcher.getDefault();
        AriaBridgeService bridge = McRegistrationHooks.getOrCreateBridgeService();
        boolean prevEnabled = dispatcher.isVoiceCuesEnabled();
        boolean prevMuted = dispatcher.isMuted();
        boolean prevOwnerMuted = dispatcher.isOwnerMuted(ownerUuid);
        boolean prevSilentMode = bridge.isSilentMode();

        buildEnclosedRoofedArena(level, base, 5, 5);
        positionPlayer(owner, base.getX() + 0.5D, base.getY() + 1.0D, base.getZ() + 0.5D, -90.0F, 0.0F);
        AriaWorldData.get(server).setCompanionMode(ownerUuid, AriaCompanionMode.FOLLOW);

        List<Entity> spawnedMobs = new ArrayList<>();
        List<ResourceLocation> heardSounds = new CopyOnWriteArrayList<>();
        ResourceLocation combatStartLoc =
                AriaSounds.soundLocation(PlanningCompanionId.ARIA, CompanionVoiceCue.COMBAT_START);
        ResourceLocation combatDoneLoc =
                AriaSounds.soundLocation(PlanningCompanionId.ARIA, CompanionVoiceCue.COMBAT_DONE);
        ResourceLocation confirmLoc =
                AriaSounds.soundLocation(PlanningCompanionId.ARIA, CompanionVoiceCue.CONFIRM);

        Consumer<PlayLevelSoundEvent.AtPosition> soundListener = event -> {
            if (event.getLevel() == level && event.getSound() != null) {
                if (event.getPosition().distanceToSqr(base.getX() + 0.5D, base.getY() + 1.0D, base.getZ() + 0.5D) < 100.0D) {
                    heardSounds.add(event.getSound().value().getLocation());
                }
            }
        };
        NeoForge.EVENT_BUS.addListener(PlayLevelSoundEvent.AtPosition.class, soundListener);

        Runnable cleanup = () -> {
            NeoForge.EVENT_BUS.unregister(soundListener);
            dispatcher.setVoiceCuesEnabled(prevEnabled);
            dispatcher.setMuted(prevMuted);
            dispatcher.setOwnerMuted(ownerUuid, prevOwnerMuted);
            dispatcher.resetCooldowns();
            bridge.setSilentMode(prevSilentMode);
            for (Entity mob : spawnedMobs) {
                if (!mob.isRemoved()) {
                    mob.discard();
                }
            }
            AriaCompanionEntity.clearFakeOwnerBinding(server, ownerUuid);
            discardCompanionsFor(server, ownerUuid);
            clearRegion(level, base, 6, -1, 6);
        };

        AriaCompanionEntity companion;
        Zombie zombieA;
        try {
            dispatcher.setVoiceCuesEnabled(true);
            dispatcher.setMuted(false);
            dispatcher.setOwnerMuted(ownerUuid, false);
            bridge.setSilentMode(false);

            AriaCompanionEntity.SummonResult summon = AriaCompanionEntity.summonOrRecall(owner);
            helper.assertTrue(summon.safeSpotFound() && summon.companion() != null, "w3a04 summon failed");
            companion = summon.companion();
            companion.moveTo(base.getX() - 2.5D, base.getY() + 1.0D, base.getZ() + 0.5D, 0.0F, 0.0F);
            companion.setActiveCharacter(PlanningCompanionId.ARIA);

            zombieA = spawnStationaryZombie(level, base.getX() + 3.5D, base.getY() + 1.0D, base.getZ() + 0.5D);
            helper.assertTrue(zombieA != null, "w3a04 failed to create zombieA");
            spawnedMobs.add(zombieA);

            // A. Disengage via setTarget(null) while zombieA is alive -> MOOD_CALM, no NOD, no COMBAT_DONE.
            companion.setCompanionMode(AriaCompanionMode.FOLLOW);
            companion.setTarget(zombieA);
            helper.assertTrue(AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()), "Expected MOOD_ALERT");
            companion.triggerGesture(AriaCompanionEntity.GESTURE_NONE, 0);
            dispatcher.resetCooldowns(companion.getUUID());
            heardSounds.clear();
            companion.setTarget(null);
            helper.assertTrue(AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                    "setTarget(null) while alive must clear MOOD_ALERT -> MOOD_CALM");
            helper.assertTrue(AriaCompanionEntity.GESTURE_NONE.equals(companion.getActiveGestureId()),
                    "Disengage must not trigger GESTURE_NOD");
            helper.assertTrue(!heardSounds.contains(combatDoneLoc), "Disengage must not fire COMBAT_DONE");

            // B. setCompanionMode(STAY) clears MOOD_ALERT without COMBAT_DONE or NOD.
            companion.setTarget(zombieA);
            helper.assertTrue(AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()), "Expected MOOD_ALERT");
            companion.triggerGesture(AriaCompanionEntity.GESTURE_NONE, 0);
            dispatcher.resetCooldowns(companion.getUUID());
            heardSounds.clear();
            companion.setCompanionMode(AriaCompanionMode.STAY);
            helper.assertTrue(companion.getTarget() == null, "STAY must clear target");
            helper.assertTrue(AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                    "setCompanionMode(STAY) must restore MOOD_CALM");
            helper.assertTrue(AriaCompanionEntity.GESTURE_NONE.equals(companion.getActiveGestureId()),
                    "setCompanionMode(STAY) must not trigger GESTURE_NOD");
            helper.assertTrue(!heardSounds.contains(combatDoneLoc), "setCompanionMode(STAY) must not fire COMBAT_DONE");

            // C. applyAction(STAY) clears MOOD_ALERT without COMBAT_DONE (fires CONFIRM instead).
            companion.setCompanionMode(AriaCompanionMode.FOLLOW);
            companion.setTarget(zombieA);
            helper.assertTrue(AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()), "Expected MOOD_ALERT");
            dispatcher.resetCooldowns(companion.getUUID());
            heardSounds.clear();
            helper.assertTrue(AriaCompanionEntity.applyAction(owner, AllowedActionType.STAY), "applyAction(STAY) failed");
            helper.assertTrue(AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                    "applyAction(STAY) must restore MOOD_CALM");
            helper.assertTrue(!heardSounds.contains(combatDoneLoc), "applyAction(STAY) must not fire COMBAT_DONE");
            helper.assertTrue(heardSounds.contains(confirmLoc),
                    "Expected PlayLevelSoundEvent listener to observe CONFIRM on applyAction(STAY)");

            // D. Real /aria stay command clears MOOD_ALERT without COMBAT_DONE.
            companion.setCompanionMode(AriaCompanionMode.FOLLOW);
            companion.setTarget(zombieA);
            helper.assertTrue(AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()), "Expected MOOD_ALERT");
            dispatcher.resetCooldowns(companion.getUUID());
            heardSounds.clear();
            int stayRc = server.getCommands().getDispatcher().execute("aria stay", owner.createCommandSourceStack());
            helper.assertTrue(stayRc >= 1, "Expected /aria stay to succeed, got " + stayRc);
            helper.assertTrue(companion.getCompanionMode() == AriaCompanionMode.STAY, "Expected STAY mode");
            helper.assertTrue(companion.getTarget() == null, "/aria stay must clear target");
            helper.assertTrue(AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                    "/aria stay must restore MOOD_CALM");
            helper.assertTrue(!heardSounds.contains(combatDoneLoc), "/aria stay must not fire COMBAT_DONE");

            // E. Leash disengage: move live zombieA > 14 blocks away and let server tick drop it.
            companion.setCompanionMode(AriaCompanionMode.FOLLOW);
            companion.setTarget(zombieA);
            helper.assertTrue(AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()), "Expected MOOD_ALERT");
            companion.triggerGesture(AriaCompanionEntity.GESTURE_NONE, 0);
            dispatcher.resetCooldowns(companion.getUUID());
            heardSounds.clear();
            zombieA.setPos(base.getX() + 0.5D, base.getY() + 20.0D, base.getZ() + 0.5D);
        } catch (CommandSyntaxException | RuntimeException ex) {
            cleanup.run();
            throw ex instanceof RuntimeException re ? re : new RuntimeException(ex);
        }

        // Tick 2: assert leash disengage, then test F: discard() on tracked hostile zombie.
        helper.runAfterDelay(2, () -> {
            try {
                helper.assertTrue(companion.getTarget() == null, "Target beyond 14-block leash must clear");
                helper.assertTrue(AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                        "Leash disengage must restore MOOD_CALM");
                helper.assertTrue(AriaCompanionEntity.GESTURE_NONE.equals(companion.getActiveGestureId()),
                        "Leash disengage must not trigger GESTURE_NOD");
                helper.assertTrue(!heardSounds.contains(combatDoneLoc), "Leash disengage must not fire COMBAT_DONE");

                zombieA.setPos(base.getX() + 3.5D, base.getY() + 1.0D, base.getZ() + 0.5D);
                companion.setTarget(zombieA);
                helper.assertTrue(AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()), "Expected MOOD_ALERT");
                companion.triggerGesture(AriaCompanionEntity.GESTURE_NONE, 0);
                dispatcher.resetCooldowns(companion.getUUID());
                heardSounds.clear();
                zombieA.discard();
            } catch (RuntimeException ex) {
                cleanup.run();
                throw ex;
            }
        });

        List<Zombie> multiZombies = new ArrayList<>();
        // Tick 5: assert discard() did not celebrate, then start G: 2-zombie multi-mob fight.
        helper.runAfterDelay(5, () -> {
            try {
                helper.assertTrue(companion.getTarget() == null, "Discarded zombie target must clear");
                helper.assertTrue(AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                        "discard() must restore MOOD_CALM");
                helper.assertTrue(AriaCompanionEntity.GESTURE_NONE.equals(companion.getActiveGestureId()),
                        "discard() must not trigger GESTURE_NOD");
                helper.assertTrue(!heardSounds.contains(combatDoneLoc), "discard() must not fire COMBAT_DONE");
                helper.assertTrue(
                        dispatcher.tryAcquireCue(
                                        companion.getUUID(), ownerUuid, PlanningCompanionId.ARIA,
                                        CompanionVoiceCue.COMBAT_DONE, false)
                                .played(),
                        "discard() must not consume COMBAT_DONE cooldown");

                companion.moveTo(base.getX() - 2.5D, base.getY() + 1.0D, base.getZ() + 0.5D, 0.0F, 0.0F);
                Zombie zombie1 = spawnStationaryZombie(level, base.getX() + 3.5D, base.getY() + 1.0D, base.getZ() - 1.5D);
                Zombie zombie2 = spawnStationaryZombie(level, base.getX() + 3.5D, base.getY() + 1.0D, base.getZ() + 2.5D);
                helper.assertTrue(zombie1 != null && zombie2 != null, "Failed to spawn multi-mob zombies");
                spawnedMobs.add(zombie1);
                spawnedMobs.add(zombie2);
                multiZombies.add(zombie1);
                multiZombies.add(zombie2);

                zombie1.setTarget(owner);
                zombie2.setTarget(owner);
                helper.assertTrue(zombie1.getTarget() == owner && zombie2.getTarget() == owner,
                        "Both zombies must actively target owner");

                companion.setTarget(zombie1);
                helper.assertTrue(AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()), "Expected MOOD_ALERT");
                companion.triggerGesture(AriaCompanionEntity.GESTURE_NONE, 0);
                dispatcher.resetCooldowns(companion.getUUID());
                heardSounds.clear();

                // Kill zombie1 and exercise setTarget(null) while zombie2 is still targeting owner within leash.
                zombie1.kill();
                companion.setTarget(null);
                helper.assertTrue(AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                        "Killing zombie1 with zombie2 active must keep MOOD_ALERT");
                helper.assertTrue(AriaCompanionEntity.GESTURE_NONE.equals(companion.getActiveGestureId()),
                        "Killing zombie1 with zombie2 active must not trigger GESTURE_NOD");
                helper.assertTrue(!heardSounds.contains(combatDoneLoc),
                        "Killing zombie1 with zombie2 active must not fire COMBAT_DONE");
            } catch (RuntimeException ex) {
                cleanup.run();
                throw ex;
            }
        });

        // Tick 11 (6 ticks after zombie1 kill): verify natural acquisition of zombie2 without double COMBAT_START.
        helper.runAfterDelay(11, () -> {
            try {
                Zombie zombie2 = multiZombies.get(1);
                helper.assertTrue(zombie2.isAlive(), "zombie2 should still be alive");
                helper.assertTrue(!heardSounds.contains(combatDoneLoc),
                        "No mid-fight COMBAT_DONE before zombie2 dies, heard=" + heardSounds);
                helper.assertTrue(AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                        "MOOD_ALERT must persist into zombie2 engagement, got " + companion.getActiveMoodId());
                helper.assertTrue(companion.getTarget() == zombie2,
                        "Companion must naturally acquire zombie2 within 6 ticks without forced setTarget, got "
                                + companion.getTarget());
                helper.assertTrue(!heardSounds.contains(combatStartLoc),
                        "Handoff from zombie1 to zombie2 must not double-play COMBAT_START, heard=" + heardSounds);
                companion.triggerGesture(AriaCompanionEntity.GESTURE_NONE, 0);
                dispatcher.resetCooldowns(companion.getUUID());
                heardSounds.clear();
                zombie2.kill();
            } catch (RuntimeException ex) {
                cleanup.run();
                throw ex;
            }
        });

        // Tick 14: killing final zombie2 DOES trigger GESTURE_NOD, restore MOOD_CALM, and fire COMBAT_DONE.
        helper.runAfterDelay(14, () -> {
            try {
                helper.assertTrue(companion.getTarget() == null, "Final dead zombie2 target must clear");
                helper.assertTrue(AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                        "Killing final zombie2 must restore MOOD_CALM");
                helper.assertTrue(AriaCompanionEntity.GESTURE_NOD.equals(companion.getActiveGestureId()),
                        "Killing final zombie2 must trigger GESTURE_NOD");
                helper.assertTrue(heardSounds.contains(combatDoneLoc),
                        "Killing final zombie2 must fire COMBAT_DONE, heard=" + heardSounds);
                LOGGER.info("[ARIA_WAVE3A_GT] w3a04 PASS: STAY/disengage/leash/discard restore CALM without COMBAT_DONE; multi-mob celebrates only on final kill");
                helper.succeed();
            } finally {
                cleanup.run();
            }
        });
    }

    @GameTest(template = "empty", batch = "wave3a_05", timeoutTicks = 120)
    public static void w3a05ZeroDamageFriendlyFireAndIframeHitsIgnored(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = chunkCenterBase(helper, 12);
        UUID ownerUuid = UUID.randomUUID();
        ServerPlayer owner = FakePlayerFactory.get(level, new GameProfile(ownerUuid, "AriaW3A05Owner"));

        CompanionVoiceDispatcher dispatcher = CompanionVoiceDispatcher.getDefault();
        AriaBridgeService bridge = McRegistrationHooks.getOrCreateBridgeService();
        boolean prevEnabled = dispatcher.isVoiceCuesEnabled();
        boolean prevMuted = dispatcher.isMuted();
        boolean prevOwnerMuted = dispatcher.isOwnerMuted(ownerUuid);
        boolean prevSilentMode = bridge.isSilentMode();

        buildEnclosedRoofedArena(level, base, 4, 5);
        positionPlayer(owner, base.getX() + 0.5D, base.getY() + 1.0D, base.getZ() + 0.5D, 0.0F, 0.0F);
        AriaWorldData.get(server).setCompanionMode(ownerUuid, AriaCompanionMode.IDLE);

        List<ResourceLocation> heardSounds = new CopyOnWriteArrayList<>();
        ResourceLocation hurtLoc = AriaSounds.soundLocation(PlanningCompanionId.ARIA, CompanionVoiceCue.HURT);
        Consumer<PlayLevelSoundEvent.AtPosition> soundListener = event -> {
            if (event.getLevel() == level && event.getSound() != null) {
                if (event.getPosition().distanceToSqr(base.getX() + 0.5D, base.getY() + 1.0D, base.getZ() + 0.5D) < 100.0D) {
                    heardSounds.add(event.getSound().value().getLocation());
                }
            }
        };
        NeoForge.EVENT_BUS.addListener(PlayLevelSoundEvent.AtPosition.class, soundListener);

        Zombie zombie = null;
        try {
            dispatcher.setVoiceCuesEnabled(true);
            dispatcher.setMuted(false);
            dispatcher.setOwnerMuted(ownerUuid, false);
            bridge.setSilentMode(false);

            AriaCompanionEntity.SummonResult summon = AriaCompanionEntity.summonOrRecall(owner);
            helper.assertTrue(summon.safeSpotFound() && summon.companion() != null, "w3a05 summon failed");
            AriaCompanionEntity companion = summon.companion();
            companion.setActiveCharacter(PlanningCompanionId.ARIA);

            zombie = spawnStationaryZombie(level, base.getX() + 2.5D, base.getY() + 1.0D, base.getZ() + 0.5D);
            helper.assertTrue(zombie != null, "w3a05 failed to create zombie");

            dispatcher.resetCooldowns(companion.getUUID());
            heardSounds.clear();
            helper.assertTrue(!companion.isBusyInCombat(), "Precondition: calm companion");

            // 1. Zero-damage hostile hit (0.0F).
            float hp0 = companion.getHealth() + companion.getAbsorptionAmount();
            companion.hurt(level.damageSources().mobAttack(zombie), 0.0F);
            helper.assertTrue(companion.getHealth() + companion.getAbsorptionAmount() == hp0, "0.0F hit changed HP");
            helper.assertTrue(!companion.isBusyInCombat(), "0.0F hit must not set isBusyInCombat");
            helper.assertTrue(!heardSounds.contains(hurtLoc), "0.0F hit must not play HURT");
            companion.invulnerableTime = 0;

            // 2. Friendly-fire (owner melee hit).
            boolean ownerHurt = companion.hurt(level.damageSources().playerAttack(owner), 3.0F);
            helper.assertTrue(!ownerHurt, "Owner friendly-fire must be blocked");
            helper.assertTrue(!companion.isBusyInCombat(), "Owner hit must not set isBusyInCombat");
            helper.assertTrue(!heardSounds.contains(hurtLoc), "Owner hit must not play HURT");
            companion.invulnerableTime = 0;

            // 3. Zero-health-delta hit via Resistance V (100% reduction).
            companion.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 200, 4));
            float hpBeforeRes = companion.getHealth() + companion.getAbsorptionAmount();
            companion.hurt(level.damageSources().mobAttack(zombie), 2.0F);
            helper.assertTrue(companion.getHealth() + companion.getAbsorptionAmount() == hpBeforeRes,
                    "Resistance V should yield zero health delta");
            helper.assertTrue(!companion.isBusyInCombat(), "Zero-health-delta hit must not set isBusyInCombat");
            helper.assertTrue(!heardSounds.contains(hurtLoc), "Zero-health-delta hit must not play HURT");
            companion.removeEffect(MobEffects.DAMAGE_RESISTANCE);
            companion.invulnerableTime = 0;

            // 4. I-frame hit: prime invulnerableTime=20 / lastHurt=4.0F via non-entity generic damage on calm companion.
            boolean genericOk = companion.hurt(level.damageSources().generic(), 4.0F);
            helper.assertTrue(genericOk && companion.invulnerableTime > 10, "Expected generic hit to prime i-frames");
            helper.assertTrue(!companion.isBusyInCombat(), "Non-entity generic damage must keep companion non-busy");
            helper.assertTrue(!heardSounds.contains(hurtLoc), "Non-entity generic damage must not play HURT");

            float hpBeforeIframe = companion.getHealth() + companion.getAbsorptionAmount();
            // 2.0F stays <= 4.0F even under a 1.5x ApothicAttributes crit (3.0F).
            boolean iframeHurt = companion.hurt(level.damageSources().mobAttack(zombie), 2.0F);
            helper.assertTrue(!iframeHurt, "Expected i-frame hit to be rejected");
            helper.assertTrue(companion.getHealth() + companion.getAbsorptionAmount() == hpBeforeIframe,
                    "I-frame hit must not reduce HP");
            helper.assertTrue(!companion.isBusyInCombat(), "I-frame hit must not set isBusyInCombat");
            helper.assertTrue(!heardSounds.contains(hurtLoc), "I-frame hit must not play HURT");

            // 5. Positive control: real 2.0F hostile hit sets isBusyInCombat and plays HURT (cooldown still fresh).
            companion.invulnerableTime = 0;
            float hpBeforeReal = companion.getHealth() + companion.getAbsorptionAmount();
            boolean realHurt = companion.hurt(level.damageSources().mobAttack(zombie), 2.0F);
            helper.assertTrue(realHurt && companion.getHealth() + companion.getAbsorptionAmount() < hpBeforeReal,
                    "Expected positive-control hostile hit to reduce HP");
            helper.assertTrue(companion.isBusyInCombat(), "Real hostile hit must set isBusyInCombat");
            helper.assertTrue(heardSounds.contains(hurtLoc),
                    "Real hostile hit must play HURT, heard=" + heardSounds);

            LOGGER.info("[ARIA_WAVE3A_GT] w3a05 PASS: 0.0F, friendly-fire, Resistance V, and i-frame hits ignored; real hit triggered busy + HURT");
            helper.succeed();
        } finally {
            NeoForge.EVENT_BUS.unregister(soundListener);
            dispatcher.setVoiceCuesEnabled(prevEnabled);
            dispatcher.setMuted(prevMuted);
            dispatcher.setOwnerMuted(ownerUuid, prevOwnerMuted);
            dispatcher.resetCooldowns();
            bridge.setSilentMode(prevSilentMode);
            if (zombie != null && !zombie.isRemoved()) {
                zombie.discard();
            }
            AriaCompanionEntity.clearFakeOwnerBinding(server, ownerUuid);
            discardCompanionsFor(server, ownerUuid);
            clearRegion(level, base, 5, -1, 6);
        }
    }

    @GameTest(template = "empty", batch = "wave3a_06", timeoutTicks = 120)
    public static void w3a06LookTargetBoundsDoubleSyncAndExplicitClears(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = chunkCenterBase(helper, 12);
        UUID ownerUuid = UUID.randomUUID();
        ServerPlayer owner = FakePlayerFactory.get(level, new GameProfile(ownerUuid, "AriaW3A06Owner"));

        clearRegion(level, base, 5, -1, 5);
        buildFlatStonePlatform(level, base, 4);
        positionPlayer(owner, base.getX() + 0.5D, base.getY() + 1.0D, base.getZ() + 0.5D, 0.0F, 0.0F);
        AriaWorldData.get(server).setCompanionMode(ownerUuid, AriaCompanionMode.STAY);

        Runnable cleanup = () -> {
            CompanionVoiceDispatcher.getDefault().resetCooldowns();
            AriaCompanionEntity.clearFakeOwnerBinding(server, ownerUuid);
            discardCompanionsFor(server, ownerUuid);
            clearRegion(level, base, 5, -1, 5);
        };

        AriaCompanionEntity companion;
        try {
            AriaCompanionEntity.SummonResult summon = AriaCompanionEntity.summonOrRecall(owner);
            helper.assertTrue(summon.safeSpotFound() && summon.companion() != null, "w3a06 summon failed");
            companion = summon.companion();

            double validX = base.getX() + 2.5D;
            double validY = base.getY() + 2.0D;
            double validZ = base.getZ() + 2.5D;

            // 1. Explicit clearLookTarget() across all 4 owner-attention entry points.
            companion.lookAtWorldPoint(validX, validY, validZ, 100);
            helper.assertTrue(companion.hasLookTarget(), "Precondition: look target active before recall");
            AriaCompanionEntity.SummonResult recall = AriaCompanionEntity.summonOrRecall(owner);
            helper.assertTrue(recall.safeSpotFound() && !recall.newlySpawned(), "Expected recall of existing companion");
            helper.assertTrue(!recall.companion().hasLookTarget(), "summonOrRecall (recall) must clear look target");
            helper.assertTrue(recall.companion().getLookTargetX() == 0.0D
                    && recall.companion().getLookTargetY() == 0.0D
                    && recall.companion().getLookTargetZ() == 0.0D, "Cleared look target must reset to 0.0");

            companion.lookAtWorldPoint(validX, validY, validZ, 100);
            AriaCompanionEntity.SummonResult relocated = AriaCompanionEntity.relocateSurvivingCompanion(owner);
            helper.assertTrue(relocated.safeSpotFound(), "Expected relocateSurvivingCompanion to succeed");
            helper.assertTrue(!relocated.companion().hasLookTarget(), "relocateSurvivingCompanion must clear look target");

            companion.lookAtWorldPoint(validX, validY, validZ, 100);
            helper.assertTrue(AriaCompanionEntity.applyAction(owner, AllowedActionType.LOOK_AT_PLAYER),
                    "applyAction(LOOK_AT_PLAYER) must succeed");
            helper.assertTrue(!companion.hasLookTarget(), "applyAction(LOOK_AT_PLAYER) must clear look target");

            companion.lookAtWorldPoint(validX, validY, validZ, 100);
            InteractionResult interactRes = companion.interact(owner, InteractionHand.MAIN_HAND);
            helper.assertTrue(interactRes.consumesAction(), "Expected mobInteract to consume MAIN_HAND, got " + interactRes);
            helper.assertTrue(!companion.hasLookTarget(), "Server-side mobInteract must clear look target");

            // 2. Reject out-of-bounds and non-finite coordinates, clearing any previously active target.
            double[][] invalidCoords = {
                {1e39D, 64.0D, 0.0D},
                {1e155D, 64.0D, 0.0D},
                {30_000_001.0D, 64.0D, 0.0D},
                {-30_000_001.0D, 64.0D, 0.0D},
                {0.0D, 64.0D, 30_000_001.0D},
                {0.0D, 64.0D, -30_000_001.0D},
                {0.0D, 20_000_001.0D, 0.0D},
                {0.0D, -20_000_001.0D, 0.0D},
                {Double.NaN, 64.0D, 0.0D},
                {0.0D, Double.POSITIVE_INFINITY, 0.0D},
                {0.0D, 64.0D, Double.NEGATIVE_INFINITY}
            };
            for (double[] bad : invalidCoords) {
                companion.lookAtWorldPoint(validX, validY, validZ, 60);
                helper.assertTrue(companion.hasLookTarget(), "Precondition failed before invalid coord");
                companion.lookAtWorldPoint(bad[0], bad[1], bad[2], 60);
                helper.assertTrue(!companion.hasLookTarget(),
                        "Invalid look target was accepted: (" + bad[0] + ", " + bad[1] + ", " + bad[2] + ")");
                helper.assertTrue(companion.getLookTargetX() == 0.0D
                        && companion.getLookTargetY() == 0.0D
                        && companion.getLookTargetZ() == 0.0D, "Rejected look target must reset coords to 0.0");
                helper.assertTrue(Float.isFinite(companion.getYHeadRot()) && Float.isFinite(companion.yBodyRot),
                        "yHeadRot/yBodyRot must remain finite after invalid look target");
            }

            // 3. Accept exact boundary coordinates (±30,000,000 X/Z, ±20,000,000 Y).
            companion.lookAtWorldPoint(30_000_000.0D, 20_000_000.0D, -30_000_000.0D, 60);
            helper.assertTrue(companion.hasLookTarget()
                    && companion.getLookTargetX() == 30_000_000.0D
                    && companion.getLookTargetY() == 20_000_000.0D
                    && companion.getLookTargetZ() == -30_000_000.0D, "Exact positive boundary must be accepted");
            companion.lookAtWorldPoint(-30_000_000.0D, -20_000_000.0D, 30_000_000.0D, 60);
            helper.assertTrue(companion.hasLookTarget()
                    && companion.getLookTargetX() == -30_000_000.0D
                    && companion.getLookTargetY() == -20_000_000.0D
                    && companion.getLookTargetZ() == 30_000_000.0D, "Exact negative boundary must be accepted");

            // 4. Exact double round-trip via SynchedEntityData (packDirty & getNonDefaultValues -> assignValues).
            companion.clearLookTarget();
            companion.getEntityData().packDirty(); // drain earlier dirty values

            double exactX = 20_000_000.25D;
            double exactY = -19_000_000.125D;
            double exactZ = -20_000_000.75D;
            helper.assertTrue((double) (float) exactX != exactX, "exactX must exceed 32-bit float precision");
            helper.assertTrue((double) (float) exactY != exactY, "exactY must exceed 32-bit float precision");
            helper.assertTrue((double) (float) exactZ != exactZ, "exactZ must exceed 32-bit float precision");

            companion.lookAtWorldPoint(exactX, exactY, exactZ, 60);
            List<SynchedEntityData.DataValue<?>> dirty = companion.getEntityData().packDirty();
            helper.assertTrue(dirty != null && !dirty.isEmpty(), "Expected dirty SynchedEntityData entries");

            long bitsX = Double.doubleToRawLongBits(exactX);
            long bitsY = Double.doubleToRawLongBits(exactY);
            long bitsZ = Double.doubleToRawLongBits(exactZ);
            boolean sawLongX = false;
            boolean sawLongY = false;
            boolean sawLongZ = false;
            for (SynchedEntityData.DataValue<?> dv : dirty) {
                if (dv.serializer() == EntityDataSerializers.LONG && dv.value() instanceof Long lv) {
                    if (lv == bitsX) {
                        sawLongX = true;
                    } else if (lv == bitsY) {
                        sawLongY = true;
                    } else if (lv == bitsZ) {
                        sawLongZ = true;
                    }
                }
            }
            helper.assertTrue(sawLongX && sawLongY && sawLongZ,
                    "All 3 look-target coords must sync via EntityDataSerializers.LONG (saw="
                            + sawLongX + "," + sawLongY + "," + sawLongZ + ")");

            AriaCompanionEntity dirtyReplica = AriaEntities.ARIA_COMPANION.get().create(level);
            helper.assertTrue(dirtyReplica != null, "Failed to create dirtyReplica");
            dirtyReplica.getEntityData().assignValues(dirty);
            helper.assertTrue(dirtyReplica.hasLookTarget(), "dirtyReplica must receive hasLookTarget=true");
            helper.assertTrue(
                    Double.doubleToRawLongBits(dirtyReplica.getLookTargetX()) == bitsX
                            && Double.doubleToRawLongBits(dirtyReplica.getLookTargetY()) == bitsY
                            && Double.doubleToRawLongBits(dirtyReplica.getLookTargetZ()) == bitsZ,
                    "packDirty -> assignValues lost double precision");

            List<SynchedEntityData.DataValue<?>> nonDefault = companion.getEntityData().getNonDefaultValues();
            helper.assertTrue(nonDefault != null && !nonDefault.isEmpty(), "Expected non-default synced entries");
            AriaCompanionEntity snapshotReplica = AriaEntities.ARIA_COMPANION.get().create(level);
            helper.assertTrue(snapshotReplica != null, "Failed to create snapshotReplica");
            snapshotReplica.getEntityData().assignValues(nonDefault);
            helper.assertTrue(snapshotReplica.hasLookTarget(), "snapshotReplica must receive hasLookTarget=true");
            helper.assertTrue(
                    Double.doubleToRawLongBits(snapshotReplica.getLookTargetX()) == bitsX
                            && Double.doubleToRawLongBits(snapshotReplica.getLookTargetY()) == bitsY
                            && Double.doubleToRawLongBits(snapshotReplica.getLookTargetZ()) == bitsZ,
                    "getNonDefaultValues -> assignValues lost double precision");
        } catch (RuntimeException ex) {
            cleanup.run();
            throw ex;
        }

        // Tick 3 ticks with the far look target active to confirm LookControl keeps rotations finite.
        helper.runAfterDelay(3, () -> {
            try {
                helper.assertTrue(
                        Float.isFinite(companion.getYHeadRot())
                                && Float.isFinite(companion.yBodyRot)
                                && Float.isFinite(companion.getXRot()),
                        "Rotations must stay finite after ticking toward far look target");
                LOGGER.info("[ARIA_WAVE3A_GT] w3a06 PASS: 4/4 explicit look-target clears, 11/11 invalid coords rejected, boundaries accepted, exact LONG double sync");
                helper.succeed();
            } finally {
                cleanup.run();
            }
        });
    }

    @GameTest(template = "empty", batch = "wave3a_07", timeoutTicks = 200)
    public static void w3a07CombatHandoffGapStayLossAndExternalMood(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = chunkCenterBase(helper, 12);
        UUID ownerUuid = UUID.randomUUID();
        ServerPlayer owner = FakePlayerFactory.get(level, new GameProfile(ownerUuid, "AriaW3A07Owner"));
        owner.setGameMode(GameType.SURVIVAL);

        CompanionVoiceDispatcher dispatcher = CompanionVoiceDispatcher.getDefault();
        AriaBridgeService bridge = McRegistrationHooks.getOrCreateBridgeService();
        boolean prevEnabled = dispatcher.isVoiceCuesEnabled();
        boolean prevMuted = dispatcher.isMuted();
        boolean prevOwnerMuted = dispatcher.isOwnerMuted(ownerUuid);
        boolean prevSilentMode = bridge.isSilentMode();

        buildEnclosedRoofedArena(level, base, 5, 5);
        positionPlayer(owner, base.getX() + 0.5D, base.getY() + 1.0D, base.getZ() + 0.5D, -90.0F, 0.0F);
        AriaWorldData.get(server).setCompanionMode(ownerUuid, AriaCompanionMode.FOLLOW);

        List<Entity> spawnedMobs = new ArrayList<>();
        List<ResourceLocation> heardSounds = new CopyOnWriteArrayList<>();
        List<String> failures = new ArrayList<>();
        ResourceLocation combatDoneLoc =
                AriaSounds.soundLocation(PlanningCompanionId.ARIA, CompanionVoiceCue.COMBAT_DONE);

        Consumer<PlayLevelSoundEvent.AtPosition> soundListener = event -> {
            if (event.getLevel() == level && event.getSound() != null
                    && event.getPosition().distanceToSqr(base.getX() + 0.5D, base.getY() + 1.0D, base.getZ() + 0.5D) < 100.0D) {
                heardSounds.add(event.getSound().value().getLocation());
            }
        };
        NeoForge.EVENT_BUS.addListener(PlayLevelSoundEvent.AtPosition.class, soundListener);

        Runnable cleanup = () -> {
            NeoForge.EVENT_BUS.unregister(soundListener);
            dispatcher.setVoiceCuesEnabled(prevEnabled);
            dispatcher.setMuted(prevMuted);
            dispatcher.setOwnerMuted(ownerUuid, prevOwnerMuted);
            dispatcher.resetCooldowns();
            bridge.setSilentMode(prevSilentMode);
            for (Entity mob : spawnedMobs) {
                if (!mob.isRemoved()) {
                    mob.discard();
                }
            }
            AriaCompanionEntity.clearFakeOwnerBinding(server, ownerUuid);
            discardCompanionsFor(server, ownerUuid);
            clearRegion(level, base, 6, -1, 6);
        };

        AriaCompanionEntity companion;
        int nonceAfterStay;
        int startTick;
        Vec3 stayPos;
        String moodRightAfterStay;
        try {
            dispatcher.setVoiceCuesEnabled(true);
            dispatcher.setMuted(false);
            dispatcher.setOwnerMuted(ownerUuid, false);
            bridge.setSilentMode(false);

            AriaCompanionEntity.SummonResult summon = AriaCompanionEntity.summonOrRecall(owner);
            helper.assertTrue(summon.safeSpotFound() && summon.companion() != null, "w3a07 summon failed");
            companion = summon.companion();
            companion.moveTo(base.getX() - 2.5D, base.getY() + 1.0D, base.getZ() + 0.5D, 0.0F, 0.0F);
            companion.setDeltaMovement(Vec3.ZERO);
            companion.setActiveCharacter(PlanningCompanionId.ARIA);
            companion.setMoodState(AriaCompanionEntity.MOOD_CALM);

            // 1. Lead's exact repro: /aria stay during handoff gap + discard zombie2 + >= 70 ticks.
            Zombie z1 = spawnStationaryZombie(level, base.getX() + 3.5D, base.getY() + 1.0D, base.getZ() - 1.5D);
            Zombie z2 = spawnStationaryZombie(level, base.getX() + 3.5D, base.getY() + 1.0D, base.getZ() + 2.5D);
            helper.assertTrue(z1 != null && z2 != null, "w3a07 failed to spawn sub1 zombies");
            spawnedMobs.add(z1);
            spawnedMobs.add(z2);
            z1.setTarget(owner);
            z2.setTarget(owner);

            companion.setTarget(z1);
            recordCheck(failures, AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                    "sub1 pre: expected alert on z1, got " + companion.getActiveMoodId());
            companion.triggerGesture(AriaCompanionEntity.GESTURE_NONE, 0);
            dispatcher.resetCooldowns(companion.getUUID());
            heardSounds.clear();

            z1.kill();
            companion.setTarget(null);
            recordCheck(failures, AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                    "sub1 gap: expected alert, got " + companion.getActiveMoodId());
            recordCheck(failures, AriaCompanionEntity.GESTURE_NONE.equals(companion.getActiveGestureId()),
                    "sub1 gap: expected gesture none, got " + companion.getActiveGestureId());
            recordCheck(failures, !heardSounds.contains(combatDoneLoc),
                    "sub1 gap: unexpected COMBAT_DONE");

            // Same tick, before reacquiring z2: issue /aria stay (16-tick ack nod + CONFIRM, not 18-tick victory nod).
            int stayRc = server.getCommands().getDispatcher().execute("aria stay", owner.createCommandSourceStack());
            recordCheck(failures, stayRc >= 1, "sub1 /aria stay rc=" + stayRc);
            recordCheck(failures, companion.getGestureDurationTicks() != 18,
                    "sub1 /aria stay produced 18-tick victory nod duration");
            recordCheck(failures, !heardSounds.contains(combatDoneLoc),
                    "sub1 /aria stay fired COMBAT_DONE");
            nonceAfterStay = companion.getGestureTriggerNonce();
            moodRightAfterStay = companion.getActiveMoodId();
            stayPos = companion.position();
            startTick = companion.tickCount;
            // Clear CONFIRM's global cooldown so any delayed COMBAT_DONE over the next 74 ticks is observable.
            dispatcher.resetCooldowns(companion.getUUID());
            z2.discard();
        } catch (CommandSyntaxException | RuntimeException ex) {
            cleanup.run();
            throw ex instanceof RuntimeException re ? re : new RuntimeException(ex);
        }

        // Tick 74: verify sub1 (>= 70 ticks), run sub1b (setCompanionMode(STAY) in gap), and start sub2 (FOLLOW gap loss).
        helper.runAfterDelay(74, () -> {
            try {
                int elapsed = companion.tickCount - startTick;
                double moveDistSqr = companion.position().distanceToSqr(stayPos);
                boolean heardDone = heardSounds.contains(combatDoneLoc);
                LOGGER.info(
                        "[ARIA_WAVE3A_GT] w3a07 sub1(elapsed={}): target={} busy={} mode={} moodAfterStay={} moodNow={} "
                                + "gesture={} nonce={}->{} combatDone={} moveDistSqr={}",
                        elapsed, companion.getTarget(), companion.isBusyInCombat(), companion.getCompanionMode(),
                        moodRightAfterStay, companion.getActiveMoodId(), companion.getActiveGestureId(),
                        nonceAfterStay, companion.getGestureTriggerNonce(), heardDone, moveDistSqr);
                recordCheck(failures, elapsed >= 70, "sub1 elapsed < 70: " + elapsed);
                recordCheck(failures, companion.getTarget() == null, "sub1 target=" + companion.getTarget());
                recordCheck(failures, !companion.isBusyInCombat(), "sub1 still busyInCombat");
                recordCheck(failures, companion.getCompanionMode() == AriaCompanionMode.STAY,
                        "sub1 mode=" + companion.getCompanionMode());
                recordCheck(failures, AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                        "sub1 mood after " + elapsed + " ticks expected calm, got " + companion.getActiveMoodId());
                recordCheck(failures, !heardDone, "sub1 fired COMBAT_DONE");
                recordCheck(failures, companion.getGestureTriggerNonce() == nonceAfterStay,
                        "sub1 extra gesture after /aria stay: nonce " + nonceAfterStay + " -> "
                                + companion.getGestureTriggerNonce());
                recordCheck(failures, moveDistSqr < 0.01D, "sub1 companion moved: distSqr=" + moveDistSqr);

                // 1b. Direct setCompanionMode(STAY) during handoff gap: zero NOD, zero COMBAT_DONE, mood -> calm.
                companion.setCompanionMode(AriaCompanionMode.FOLLOW);
                companion.setMoodState(AriaCompanionEntity.MOOD_CALM);
                companion.triggerGesture(AriaCompanionEntity.GESTURE_NONE, 0);
                Zombie z1b = spawnStationaryZombie(level, base.getX() + 3.5D, base.getY() + 1.0D, base.getZ() - 1.5D);
                Zombie z2b = spawnStationaryZombie(level, base.getX() + 3.5D, base.getY() + 1.0D, base.getZ() + 2.5D);
                helper.assertTrue(z1b != null && z2b != null, "w3a07 failed to spawn sub1b zombies");
                spawnedMobs.add(z1b);
                spawnedMobs.add(z2b);
                z1b.setTarget(owner);
                z2b.setTarget(owner);
                companion.setTarget(z1b);
                dispatcher.resetCooldowns(companion.getUUID());
                heardSounds.clear();
                z1b.kill();
                companion.setTarget(null);
                companion.setCompanionMode(AriaCompanionMode.STAY);
                LOGGER.info("[ARIA_WAVE3A_GT] w3a07 sub1b(setCompanionMode STAY): mood={} gesture={} combatDone={}",
                        companion.getActiveMoodId(), companion.getActiveGestureId(), heardSounds.contains(combatDoneLoc));
                recordCheck(failures, AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                        "sub1b expected calm, got " + companion.getActiveMoodId());
                recordCheck(failures, AriaCompanionEntity.GESTURE_NONE.equals(companion.getActiveGestureId()),
                        "sub1b expected gesture none, got " + companion.getActiveGestureId());
                recordCheck(failures, !heardSounds.contains(combatDoneLoc), "sub1b fired COMBAT_DONE");
                z1b.discard();
                z2b.discard();

                // 2. Candidate loss during gap in FOLLOW (no STAY): discard z2c in the same tick.
                companion.setCompanionMode(AriaCompanionMode.FOLLOW);
                companion.setMoodState(AriaCompanionEntity.MOOD_CALM);
                companion.triggerGesture(AriaCompanionEntity.GESTURE_NONE, 0);
                Zombie z1c = spawnStationaryZombie(level, base.getX() + 3.5D, base.getY() + 1.0D, base.getZ() - 1.5D);
                Zombie z2c = spawnStationaryZombie(level, base.getX() + 3.5D, base.getY() + 1.0D, base.getZ() + 2.5D);
                helper.assertTrue(z1c != null && z2c != null, "w3a07 failed to spawn sub2 zombies");
                spawnedMobs.add(z1c);
                spawnedMobs.add(z2c);
                z1c.setTarget(owner);
                z2c.setTarget(owner);
                companion.setTarget(z1c);
                dispatcher.resetCooldowns(companion.getUUID());
                heardSounds.clear();
                z1c.kill();
                companion.setTarget(null);
                recordCheck(failures, AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                        "sub2 gap: expected alert, got " + companion.getActiveMoodId());
                recordCheck(failures, AriaCompanionEntity.GESTURE_NONE.equals(companion.getActiveGestureId()),
                        "sub2 gap: expected gesture none, got " + companion.getActiveGestureId());
                recordCheck(failures, !heardSounds.contains(combatDoneLoc), "sub2 gap: unexpected COMBAT_DONE");
                z2c.discard();
            } catch (RuntimeException ex) {
                cleanup.run();
                throw ex;
            }
        });

        List<Zombie> extHolder = new ArrayList<>();
        // Tick 79 (5 ticks after sub2 gap loss): verify sub2, then start sub3a (external MOOD_ALERT set while idle).
        helper.runAfterDelay(79, () -> {
            try {
                boolean heardDone = heardSounds.contains(combatDoneLoc);
                LOGGER.info("[ARIA_WAVE3A_GT] w3a07 sub2(FOLLOW loss +5t): target={} mood={} gesture={} combatDone={}",
                        companion.getTarget(), companion.getActiveMoodId(), companion.getActiveGestureId(), heardDone);
                recordCheck(failures, companion.getTarget() == null, "sub2 target=" + companion.getTarget());
                recordCheck(failures, AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                        "sub2 expected calm, got " + companion.getActiveMoodId());
                recordCheck(failures, AriaCompanionEntity.GESTURE_NONE.equals(companion.getActiveGestureId()),
                        "sub2 expected gesture none, got " + companion.getActiveGestureId());
                recordCheck(failures, !heardDone, "sub2 fired COMBAT_DONE");

                // 3a. External MOOD_ALERT set while idle survives engage -> disengage and subsequent idle ticks.
                Zombie zExt = spawnStationaryZombie(level, base.getX() + 3.5D, base.getY() + 1.0D, base.getZ() + 0.5D);
                helper.assertTrue(zExt != null, "w3a07 failed to spawn zExt");
                spawnedMobs.add(zExt);
                extHolder.add(zExt);
                companion.setCompanionMode(AriaCompanionMode.FOLLOW);
                companion.setMoodState(AriaCompanionEntity.MOOD_ALERT);
                companion.setTarget(zExt);
                companion.setTarget(null);
                recordCheck(failures, AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                        "sub3a immediate: external alert overwritten to " + companion.getActiveMoodId());
            } catch (RuntimeException ex) {
                cleanup.run();
                throw ex;
            }
        });

        // Tick 85 (6 idle ticks later): verify sub3a persisted, then test sub3b (alert set in combat) and sub3c (curious).
        helper.runAfterDelay(85, () -> {
            try {
                Zombie zExt = extHolder.get(0);
                String mood3a = companion.getActiveMoodId();
                recordCheck(failures, companion.getTarget() == null, "sub3a unexpected target=" + companion.getTarget());
                recordCheck(failures, AriaCompanionEntity.MOOD_ALERT.equals(mood3a),
                        "sub3a +6t: external alert overwritten to " + mood3a);

                // 3b. setMoodState(MOOD_ALERT) called during combat stays MOOD_ALERT after disengage.
                companion.setMoodState(AriaCompanionEntity.MOOD_CALM);
                companion.setTarget(zExt);
                companion.setMoodState(AriaCompanionEntity.MOOD_ALERT);
                companion.setTarget(null);
                String mood3b = companion.getActiveMoodId();
                recordCheck(failures, AriaCompanionEntity.MOOD_ALERT.equals(mood3b),
                        "sub3b: in-combat external alert overwritten to " + mood3b);

                // 3c. setMoodState(MOOD_CURIOUS) called during combat stays MOOD_CURIOUS after disengage.
                companion.setMoodState(AriaCompanionEntity.MOOD_CALM);
                companion.setTarget(zExt);
                companion.setMoodState(AriaCompanionEntity.MOOD_CURIOUS);
                companion.setTarget(null);
                String mood3c = companion.getActiveMoodId();
                recordCheck(failures, AriaCompanionEntity.MOOD_CURIOUS.equals(mood3c),
                        "sub3c: in-combat curious overwritten to " + mood3c);

                LOGGER.info("[ARIA_WAVE3A_GT] w3a07 sub3(external mood): 3a(+6t)={} 3b(in-combat alert)={} 3c(curious)={}",
                        mood3a, mood3b, mood3c);
                if (!failures.isEmpty()) {
                    helper.fail("w3a07 failed (" + failures.size() + "): " + String.join("; ", failures));
                    return;
                }
                LOGGER.info("[ARIA_WAVE3A_GT] w3a07 PASS: handoff gap STAY/loss cleared cleanly, external moods preserved");
                helper.succeed();
            } finally {
                cleanup.run();
            }
        });
    }

    // --- Shared Arena & Cleanup Helpers ---

    private static void recordCheck(List<String> failures, boolean condition, String message) {
        if (!condition) {
            failures.add(message);
        }
    }

    private static Zombie spawnStationaryZombie(ServerLevel level, double x, double y, double z) {
        Zombie zombie = EntityType.ZOMBIE.create(level);
        if (zombie == null) {
            return null;
        }
        zombie.moveTo(x, y, z, 0.0F, 0.0F);
        zombie.setNoAi(true);
        zombie.setNoGravity(true);
        level.addFreshEntity(zombie);
        return zombie;
    }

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
