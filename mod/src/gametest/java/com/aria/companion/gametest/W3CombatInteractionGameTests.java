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
import com.aria.companion.protocol.PlanningCompanionId;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.util.profiling.InactiveProfiler;
import net.minecraft.world.Difficulty;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.TickRateManager;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionBrewing;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.entity.LevelEntityGetter;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.level.storage.WritableLevelData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.ticks.BlackholeTickAccess;
import net.minecraft.world.ticks.LevelTickAccess;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Live headless NeoForge 1.21.1 GameTests for Team G combat-interaction guard:
 * pending-handoff busy state (server + synced {@code DATA_BUSY_IN_COMBAT} via a common-only
 * {@code StubClientLevel} replica), 10-tick expiry, threat loss and mode-transition refreshes,
 * third-hostile replacement without deadline extension, 60-tick damage linger, negative controls,
 * and paired server/logical-client interaction semantics (stale-side matrix, ownership, two hands,
 * held-item non-leakage, recall, and quick-ask handler preservation).
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class W3CombatInteractionGameTests {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria_gametest.w3_combat");
    private static final int BLOCK_FLAGS = 2;
    private static final int ARENA_RADIUS = 6;
    private static final int ARENA_ROOF_DY = 5;
    private static final String BUSY_KEY = "message.aria.companion_busy";
    private static final String BUSY_FALLBACK = "%s 正在战斗，顾不上说话。";
    private static final double COORD_EPS = 1.0e-6D;

    private W3CombatInteractionGameTests() {}

    @GameTest(template = "empty", batch = "w3_combat_01", timeoutTicks = 120)
    public static void w3c01HandoffGapAndNaturalAcquisition(GameTestHelper helper) {
        TestHarness h = new TestHarness(helper, "AriaW3C01", true);
        List<String> failures = new ArrayList<>();
        AtomicInteger opens = new AtomicInteger();
        AtomicBoolean finished = new AtomicBoolean();
        AtomicInteger gapStartTick = new AtomicInteger(-1);
        AtomicInteger nonceBeforeGap = new AtomicInteger();
        AtomicInteger acquiredAtDelay = new AtomicInteger(-1);
        List<Zombie> z2Holder = new ArrayList<>();

        ResourceLocation combatStartLoc =
                AriaSounds.soundLocation(PlanningCompanionId.ARIA, CompanionVoiceCue.COMBAT_START);
        ResourceLocation combatDoneLoc =
                AriaSounds.soundLocation(PlanningCompanionId.ARIA, CompanionVoiceCue.COMBAT_DONE);

        RecordingFakePlayer bystander = h.newServerPlayer("AriaW3C01By");
        positionPlayer(h.owner, h.base.getX() - 0.5D, h.base.getY() + 1.0D, h.base.getZ() + 0.5D);
        positionPlayer(bystander, h.base.getX() - 0.5D, h.base.getY() + 1.0D, h.base.getZ() - 2.5D);

        AriaCompanionEntity companion;
        try {
            McRegistrationHooks.setDialogueOpenHandler(opens::incrementAndGet);
            companion = h.spawnOwnedCompanion(
                    h.owner,
                    h.base.getX() - 4.5D,
                    h.base.getY() + 1.0D,
                    h.base.getZ() + 0.5D,
                    AriaCompanionMode.FOLLOW,
                    PlanningCompanionId.ARIA);
        } catch (RuntimeException ex) {
            h.cleanup();
            throw ex;
        }

        double lx = h.base.getX() - 4.5D;
        double ly = h.base.getY() + 3.0D;
        double lz = h.base.getZ() - 3.5D;

        helper.runAfterDelay(2, () -> {
            if (finished.get()) {
                return;
            }
            try {
                companion.moveTo(h.base.getX() - 4.5D, h.base.getY() + 1.0D, h.base.getZ() + 0.5D, 0.0F, 0.0F);
                companion.getNavigation().stop();
                recordCheck(failures, !companion.isActivelyLookingAtOwner(),
                        "setup: isActivelyLookingAtOwner should start false");

                Zombie z1 = h.spawnStationaryZombie(h.base.getX() + 3.5D, h.base.getY() + 1.0D, h.base.getZ() - 2.5D);
                Zombie z2 = h.spawnStationaryZombie(h.base.getX() + 4.5D, h.base.getY() + 1.0D, h.base.getZ() + 2.5D);
                z1.setTarget(h.owner);
                z2.setTarget(h.owner);
                z2Holder.add(z2);

                companion.lookAtWorldPoint(lx, ly, lz, 80);
                companion.getLookControl().setLookAt(lx, ly, lz, 25.0F, 40.0F);
                double wx = companion.getLookControl().getWantedX();
                double wy = companion.getLookControl().getWantedY();
                double wz = companion.getLookControl().getWantedZ();

                companion.setTarget(z1);
                recordCheck(failures, companion.isBusyInCombat() && h.isSyncedBusy(companion),
                        "active z1: expected server and synced busy=true");
                companion.triggerGesture(AriaCompanionEntity.GESTURE_NONE, 0);
                nonceBeforeGap.set(companion.getGestureTriggerNonce());
                h.dispatcher.resetCooldowns(companion.getUUID());
                h.heardSounds.clear();

                // Enter pending-handoff gap with no melee hit.
                z1.kill();
                companion.setTarget(null);
                gapStartTick.set(companion.tickCount);

                AriaCompanionEntity gapReplica = h.freshClientReplica(companion);
                recordCheck(failures, companion.getTarget() == null, "gap: target must be null");
                recordCheck(failures, AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                        "gap: expected MOOD_ALERT, got " + companion.getActiveMoodId());
                recordCheck(failures, companion.isBusyInCombat(), "gap: server isBusyInCombat must be true");
                recordCheck(failures, gapReplica.isBusyInCombat(), "gap: synced DATA_BUSY_IN_COMBAT must be true");
                recordCheck(failures, companion.getGestureTriggerNonce() == nonceBeforeGap.get(),
                        "gap: unexpected gesture nonce change");
                recordCheck(failures, AriaCompanionEntity.GESTURE_NONE.equals(companion.getActiveGestureId()),
                        "gap: unexpected victory gesture " + companion.getActiveGestureId());
                recordCheck(failures, !h.heardSounds.contains(combatDoneLoc), "gap: unexpected COMBAT_DONE");

                // Paired client + server right-click inside the handoff gap must be blocked.
                opens.set(0);
                h.clientOwner.messages.clear();
                h.owner.messages.clear();
                bystander.messages.clear();
                InteractionResult clientRes = h.clientOwner.interactOn(gapReplica, InteractionHand.MAIN_HAND);
                InteractionResult serverRes = h.owner.interactOn(companion, InteractionHand.MAIN_HAND);
                recordCheck(failures, clientRes == InteractionResult.CONSUME_PARTIAL,
                        "gap click: client expected CONSUME_PARTIAL, got " + clientRes);
                recordCheck(failures, serverRes == InteractionResult.CONSUME_PARTIAL,
                        "gap click: server expected CONSUME_PARTIAL, got " + serverRes);
                recordCheck(failures, opens.get() == 0, "gap click: expected 0 opens, got " + opens.get());
                checkSingleBusyHint(failures, "gap click", h.clientOwner.messages, "Aria");
                recordCheck(failures, h.owner.messages.isEmpty(),
                        "gap click: server owner must receive 0 hints, got " + h.owner.messages.size());
                recordCheck(failures, bystander.messages.isEmpty(),
                        "gap click: bystander must receive 0 hints, got " + bystander.messages.size());
                checkLookPreserved(failures, "gap click", companion, lx, ly, lz, wx, wy, wz, false, false);

                // Verify bindFakeOwnerIfApplicable runs before isBusyInCombat() for an owned FakePlayer.
                companion.clearFakeOwnerBinding(h.ownerUuid);
                recordCheck(failures, !companion.isBusyInCombat(),
                        "gap rebind pre-check: expected busy=false while FakePlayer owner is unbound");
                InteractionResult rebindRes = h.owner.interactOn(companion, InteractionHand.MAIN_HAND);
                recordCheck(failures, rebindRes == InteractionResult.CONSUME_PARTIAL,
                        "gap rebind click: expected CONSUME_PARTIAL after rebinding FakePlayer, got " + rebindRes);
                recordCheck(failures, companion.resolveOnlineOwner() == h.owner,
                        "gap rebind click: expected FakePlayer owner rebound");
                companion.bindTestOwner(h.owner);

                h.dispatcher.resetCooldowns(companion.getUUID());
                h.heardSounds.clear();
            } catch (RuntimeException ex) {
                finished.set(true);
                h.cleanup();
                throw ex;
            }
        });

        for (int delay = 3; delay <= 16; delay++) {
            final int currentDelay = delay;
            helper.runAfterDelay(currentDelay, () -> {
                if (finished.get()) {
                    return;
                }
                try {
                    Zombie z2 = z2Holder.get(0);
                    int elapsed = companion.tickCount - gapStartTick.get();
                    LivingEntity target = companion.getTarget();
                    boolean serverBusy = companion.isBusyInCombat();
                    boolean syncedBusy = h.isSyncedBusy(companion);

                    if (acquiredAtDelay.get() < 0) {
                        recordCheck(failures, serverBusy,
                                "delay=" + currentDelay + " elapsed=" + elapsed + " target=" + target
                                        + ": server busy dropped to false");
                        recordCheck(failures, syncedBusy,
                                "delay=" + currentDelay + " elapsed=" + elapsed + " target=" + target
                                        + ": synced busy dropped to false");
                        recordCheck(failures, !h.heardSounds.contains(combatStartLoc),
                                "delay=" + currentDelay + ": duplicate COMBAT_START during handoff");
                        recordCheck(failures, !h.heardSounds.contains(combatDoneLoc),
                                "delay=" + currentDelay + ": premature COMBAT_DONE during handoff");
                        recordCheck(failures, companion.getGestureTriggerNonce() == nonceBeforeGap.get(),
                                "delay=" + currentDelay + ": unexpected gesture during handoff");
                        if (target == z2) {
                            acquiredAtDelay.set(currentDelay);
                            recordCheck(failures, elapsed < 10,
                                    "natural acquisition exceeded 10-tick handoff window: elapsed=" + elapsed);
                            recordCheck(failures, AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                                    "on acquire z2: expected MOOD_ALERT, got " + companion.getActiveMoodId());
                            if (currentDelay < 16) {
                                return;
                            }
                        } else {
                            if (currentDelay == 16) {
                                recordCheck(failures, false,
                                        "vanilla AI did not naturally acquire z2 by delay 16 (elapsed=" + elapsed + ")");
                                finishTest(helper, h, finished, failures, "w3c01");
                            }
                            return;
                        }
                    }

                    // One tick after natural acquisition: confirm busy stays true, then finish z2 cleanly.
                    recordCheck(failures, target == z2, "post-acquire: expected target z2, got " + target);
                    recordCheck(failures, serverBusy && syncedBusy,
                            "post-acquire: expected server=" + serverBusy + " synced=" + syncedBusy + " both true");
                    recordCheck(failures, !h.heardSounds.contains(combatStartLoc),
                            "post-acquire: duplicate COMBAT_START");
                    recordCheck(failures, z2.getHealth() == z2.getMaxHealth(),
                            "post-acquire: companion unexpectedly damaged z2 before final kill");

                    AriaCompanionEntity liveReplica = h.freshClientReplica(companion);
                    syncDirty(companion, liveReplica);
                    h.dispatcher.resetCooldowns(companion.getUUID());
                    h.heardSounds.clear();

                    z2.kill();
                    companion.setTarget(null);
                    syncDirty(companion, liveReplica);

                    recordCheck(failures, AriaCompanionEntity.GESTURE_NOD.equals(companion.getActiveGestureId()),
                            "final kill: expected GESTURE_NOD, got " + companion.getActiveGestureId());
                    recordCheck(failures, companion.getGestureDurationTicks() == 18,
                            "final kill: expected 18-tick victory nod, got " + companion.getGestureDurationTicks());
                    recordCheck(failures, companion.getGestureTriggerNonce() == nonceBeforeGap.get() + 1,
                            "final kill: expected nonce " + (nonceBeforeGap.get() + 1)
                                    + ", got " + companion.getGestureTriggerNonce());
                    recordCheck(failures, h.heardSounds.contains(combatDoneLoc),
                            "final kill: expected COMBAT_DONE sound");
                    recordCheck(failures, AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                            "final kill: expected MOOD_CALM, got " + companion.getActiveMoodId());
                    recordCheck(failures, !companion.isBusyInCombat(),
                            "final kill: expected server busy=false");
                    recordCheck(failures, !liveReplica.isBusyInCombat(),
                            "final kill: expected packDirty replica busy=false");
                    recordCheck(failures, !h.isSyncedBusy(companion),
                            "final kill: expected fresh synced replica busy=false");

                    // Noncombat right-click recovers.
                    companion.lookAtWorldPoint(lx, ly, lz, 80);
                    opens.set(0);
                    h.clientOwner.messages.clear();
                    h.owner.messages.clear();
                    bystander.messages.clear();
                    InteractionResult calmClient = h.clientOwner.interactOn(liveReplica, InteractionHand.MAIN_HAND);
                    InteractionResult calmServer = h.owner.interactOn(companion, InteractionHand.MAIN_HAND);
                    recordCheck(failures, calmClient == InteractionResult.SUCCESS,
                            "recovery: client expected SUCCESS, got " + calmClient);
                    recordCheck(failures, calmServer == InteractionResult.CONSUME,
                            "recovery: server expected CONSUME, got " + calmServer);
                    recordCheck(failures, opens.get() == 1, "recovery: expected 1 open, got " + opens.get());
                    recordCheck(failures, h.clientOwner.messages.isEmpty() && h.owner.messages.isEmpty()
                            && bystander.messages.isEmpty(), "recovery: expected 0 hints");
                    recordCheck(failures, !companion.hasLookTarget(), "recovery: expected look target cleared");
                    recordCheck(failures, companion.isActivelyLookingAtOwner(),
                            "recovery: expected isActivelyLookingAtOwner=true");

                    finishTest(helper, h, finished, failures, "w3c01");
                } catch (RuntimeException ex) {
                    finished.set(true);
                    h.cleanup();
                    throw ex;
                }
            });
        }
    }

    @GameTest(template = "empty", batch = "w3_combat_02", timeoutTicks = 120)
    public static void w3c02PendingHandoffTenTickExpiryUnderNoAi(GameTestHelper helper) {
        TestHarness h = new TestHarness(helper, "AriaW3C02", true);
        List<String> failures = new ArrayList<>();
        AtomicBoolean finished = new AtomicBoolean();
        AtomicInteger gapStartTick = new AtomicInteger(-1);
        AtomicInteger nonceBeforeGap = new AtomicInteger();
        AtomicInteger maxElapsed = new AtomicInteger();
        Set<Integer> seenElapsed = new LinkedHashSet<>();
        ResourceLocation combatDoneLoc =
                AriaSounds.soundLocation(PlanningCompanionId.ARIA, CompanionVoiceCue.COMBAT_DONE);

        positionPlayer(h.owner, h.base.getX() + 0.5D, h.base.getY() + 1.0D, h.base.getZ() + 0.5D);
        AriaCompanionEntity companion;
        try {
            companion = h.spawnOwnedCompanion(
                    h.owner,
                    h.base.getX() - 3.5D,
                    h.base.getY() + 1.0D,
                    h.base.getZ() + 0.5D,
                    AriaCompanionMode.FOLLOW,
                    PlanningCompanionId.ARIA);
            companion.setNoAi(true);
        } catch (RuntimeException ex) {
            h.cleanup();
            throw ex;
        }

        helper.runAfterDelay(2, () -> {
            try {
                Zombie z1 = h.spawnStationaryZombie(h.base.getX() + 3.5D, h.base.getY() + 1.0D, h.base.getZ() - 1.5D);
                Zombie z2 = h.spawnStationaryZombie(h.base.getX() + 3.5D, h.base.getY() + 1.0D, h.base.getZ() + 2.5D);
                z1.setTarget(h.owner);
                z2.setTarget(h.owner);

                companion.setTarget(z1);
                companion.triggerGesture(AriaCompanionEntity.GESTURE_NONE, 0);
                nonceBeforeGap.set(companion.getGestureTriggerNonce());
                h.dispatcher.resetCooldowns(companion.getUUID());
                h.heardSounds.clear();

                z1.kill();
                companion.setTarget(null);
                gapStartTick.set(companion.tickCount);

                recordCheck(failures, companion.isBusyInCombat(), "elapsed=0: server busy must be true");
                recordCheck(failures, h.isSyncedBusy(companion), "elapsed=0: synced busy must be true");
                recordCheck(failures, AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                        "elapsed=0: expected MOOD_ALERT, got " + companion.getActiveMoodId());
            } catch (RuntimeException ex) {
                finished.set(true);
                h.cleanup();
                throw ex;
            }
        });

        for (int delay = 3; delay <= 16; delay++) {
            final int currentDelay = delay;
            helper.runAfterDelay(currentDelay, () -> {
                if (finished.get()) {
                    return;
                }
                try {
                    int elapsed = companion.tickCount - gapStartTick.get();
                    seenElapsed.add(elapsed);
                    maxElapsed.accumulateAndGet(elapsed, Math::max);
                    recordCheck(failures, companion.getTarget() == null,
                            "elapsed=" + elapsed + ": NoAI companion must not acquire z2");
                    recordCheck(failures, companion.getGestureTriggerNonce() == nonceBeforeGap.get(),
                            "elapsed=" + elapsed + ": unexpected gesture during/after expiry");
                    recordCheck(failures, !h.heardSounds.contains(combatDoneLoc),
                            "elapsed=" + elapsed + ": unexpected COMBAT_DONE");

                    if (elapsed < 10) {
                        recordCheck(failures, companion.isBusyInCombat(),
                                "elapsed=" + elapsed + ": server busy must stay true before +10");
                        recordCheck(failures, h.isSyncedBusy(companion),
                                "elapsed=" + elapsed + ": synced busy must stay true before +10");
                        recordCheck(failures, AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                                "elapsed=" + elapsed + ": expected MOOD_ALERT, got " + companion.getActiveMoodId());
                    } else {
                        recordCheck(failures, !companion.isBusyInCombat(),
                                "elapsed=" + elapsed + ": server busy must be false at/after +10");
                        recordCheck(failures, !h.isSyncedBusy(companion),
                                "elapsed=" + elapsed + ": synced busy must be false at/after +10");
                        recordCheck(failures, AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                                "elapsed=" + elapsed + ": expected MOOD_CALM, got " + companion.getActiveMoodId());
                    }

                    if (currentDelay == 16) {
                        recordCheck(failures, maxElapsed.get() >= 12,
                                "tickCount did not advance as expected under setNoAi(true): maxElapsed="
                                        + maxElapsed.get());
                        recordCheck(failures, seenElapsed.contains(9) && seenElapsed.contains(10),
                                "expected to observe exact boundary ticks 9 and 10, saw " + seenElapsed);
                        finishTest(helper, h, finished, failures, "w3c02");
                    }
                } catch (RuntimeException ex) {
                    finished.set(true);
                    h.cleanup();
                    throw ex;
                }
            });
        }
    }

    @GameTest(template = "empty", batch = "w3_combat_03", timeoutTicks = 120)
    public static void w3c03ThreatLossAndModeTransitionsClearBusy(GameTestHelper helper) {
        TestHarness h = new TestHarness(helper, "AriaW3C03", true);
        List<String> failures = new ArrayList<>();
        AtomicBoolean finished = new AtomicBoolean();
        AtomicInteger stage = new AtomicInteger();
        AtomicInteger tickBeforeDiscard = new AtomicInteger(-1);
        AtomicInteger nonceBeforeDiscard = new AtomicInteger();
        List<Entity> stageMobs = new ArrayList<>();
        ResourceLocation combatDoneLoc =
                AriaSounds.soundLocation(PlanningCompanionId.ARIA, CompanionVoiceCue.COMBAT_DONE);
        ResourceLocation confirmLoc =
                AriaSounds.soundLocation(PlanningCompanionId.ARIA, CompanionVoiceCue.CONFIRM);

        positionPlayer(h.owner, h.base.getX() + 0.5D, h.base.getY() + 1.0D, h.base.getZ() + 0.5D);
        AriaCompanionEntity companion;
        try {
            companion = h.spawnOwnedCompanion(
                    h.owner,
                    h.base.getX() - 2.5D,
                    h.base.getY() + 1.0D,
                    h.base.getZ() + 0.5D,
                    AriaCompanionMode.FOLLOW,
                    PlanningCompanionId.ARIA);
            companion.setNoAi(true);
        } catch (RuntimeException ex) {
            h.cleanup();
            throw ex;
        }

        helper.runAfterDelay(2, () -> {
            try {
                // A. Real /aria stay command during handoff gap: exact +1 nonce (16-tick CONFIRM nod), immediate false.
                Zombie[] pairA = enterGap(h, companion, AriaCompanionMode.FOLLOW, h.owner, 3.5D, 2.5D);
                AriaCompanionEntity repA = h.freshClientReplica(companion);
                syncDirty(companion, repA);
                recordCheck(failures, companion.isBusyInCombat() && repA.isBusyInCombat(),
                        "subA(/aria stay) gap: expected server & synced busy=true");
                int nonceBeforeStay = companion.getGestureTriggerNonce();
                int stayRc = h.server.getCommands().getDispatcher()
                        .execute("aria stay", h.owner.createCommandSourceStack());
                syncDirty(companion, repA);
                recordCheck(failures, stayRc >= 1, "subA: /aria stay failed rc=" + stayRc);
                recordCheck(failures, companion.getCompanionMode() == AriaCompanionMode.STAY, "subA: expected STAY");
                recordCheck(failures, AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                        "subA: expected MOOD_CALM, got " + companion.getActiveMoodId());
                recordCheck(failures, companion.getGestureTriggerNonce() == nonceBeforeStay + 1,
                        "subA: expected exact nonce " + (nonceBeforeStay + 1)
                                + ", got " + companion.getGestureTriggerNonce());
                recordCheck(failures, companion.getGestureDurationTicks() == 16,
                        "subA: expected 16-tick nod duration, got " + companion.getGestureDurationTicks());
                recordCheck(failures, !h.heardSounds.contains(combatDoneLoc), "subA: unexpected COMBAT_DONE");
                recordCheck(failures, !companion.isBusyInCombat(), "subA: server busy must be false immediately");
                recordCheck(failures, !repA.isBusyInCombat() && !h.isSyncedBusy(companion),
                        "subA: synced busy must be false immediately");
                discardAll(pairA);

                // B. Direct setCompanionMode(STAY) during handoff gap: nonce delta 0, immediate false.
                Zombie[] pairB = enterGap(h, companion, AriaCompanionMode.FOLLOW, h.owner, 3.5D, 2.5D);
                AriaCompanionEntity repB = h.freshClientReplica(companion);
                syncDirty(companion, repB);
                recordCheck(failures, companion.isBusyInCombat() && repB.isBusyInCombat(),
                        "subB(STAY gap) gap: expected server & synced busy=true");
                int nonceB = companion.getGestureTriggerNonce();
                companion.setCompanionMode(AriaCompanionMode.STAY);
                syncDirty(companion, repB);
                recordCheck(failures, companion.getGestureTriggerNonce() == nonceB,
                        "subB: expected nonce delta 0, got " + (companion.getGestureTriggerNonce() - nonceB));
                recordCheck(failures, AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                        "subB: expected MOOD_CALM, got " + companion.getActiveMoodId());
                recordCheck(failures, !h.heardSounds.contains(combatDoneLoc), "subB: unexpected COMBAT_DONE");
                recordCheck(failures, !companion.isBusyInCombat(), "subB: server busy must be false immediately");
                recordCheck(failures, !repB.isBusyInCombat() && !h.isSyncedBusy(companion),
                        "subB: synced busy must be false immediately");
                discardAll(pairB);

                // C. Direct setCompanionMode(STAY) while z1 is alive (no hit linger): nonce delta 0, immediate false.
                companion.setCompanionMode(AriaCompanionMode.FOLLOW);
                companion.setMoodState(AriaCompanionEntity.MOOD_CALM);
                companion.triggerGesture(AriaCompanionEntity.GESTURE_NONE, 0);
                Zombie zAlive = h.spawnStationaryZombie(h.base.getX() + 3.5D, h.base.getY() + 1.0D, h.base.getZ() + 0.5D);
                zAlive.setTarget(h.owner);
                companion.setTarget(zAlive);
                h.dispatcher.resetCooldowns(companion.getUUID());
                h.heardSounds.clear();
                AriaCompanionEntity repC = h.freshClientReplica(companion);
                syncDirty(companion, repC);
                recordCheck(failures, companion.isBusyInCombat() && repC.isBusyInCombat(),
                        "subC(STAY alive): expected server & synced busy=true");
                int nonceC = companion.getGestureTriggerNonce();
                companion.setCompanionMode(AriaCompanionMode.STAY);
                syncDirty(companion, repC);
                recordCheck(failures, companion.getTarget() == null, "subC: target must be null");
                recordCheck(failures, companion.getGestureTriggerNonce() == nonceC, "subC: expected nonce delta 0");
                recordCheck(failures, AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                        "subC: expected MOOD_CALM, got " + companion.getActiveMoodId());
                recordCheck(failures, !h.heardSounds.contains(combatDoneLoc), "subC: unexpected COMBAT_DONE");
                recordCheck(failures, !companion.isBusyInCombat(), "subC: server busy must be false immediately");
                recordCheck(failures, !repC.isBusyInCombat() && !h.isSyncedBusy(companion),
                        "subC: synced busy must be false immediately");
                zAlive.discard();

                // D. setCompanionMode(IDLE) during gap when z2 directly threatens companion (within 8 blocks).
                Zombie[] pairD = enterGap(h, companion, AriaCompanionMode.FOLLOW, companion, 2.5D, 0.5D);
                AriaCompanionEntity repD = h.freshClientReplica(companion);
                syncDirty(companion, repD);
                recordCheck(failures, companion.distanceToSqr(pairD[1]) <= 64.0D,
                        "subD setup: z2 must be within 8 blocks of companion");
                recordCheck(failures, AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                        "subD gap: expected MOOD_ALERT, got " + companion.getActiveMoodId());
                recordCheck(failures, companion.isBusyInCombat() && repD.isBusyInCombat(),
                        "subD(IDLE direct threat) gap: expected server & synced busy=true");
                int nonceD = companion.getGestureTriggerNonce();
                companion.setCompanionMode(AriaCompanionMode.IDLE);
                syncDirty(companion, repD);
                recordCheck(failures, !companion.isBusyInCombat(),
                        "subD: server busy must be false immediately before next tick");
                recordCheck(failures, !repD.isBusyInCombat() && !h.isSyncedBusy(companion),
                        "subD: synced busy must be false immediately before next tick");
                recordCheck(failures, AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                        "subD: expected MOOD_CALM, got " + companion.getActiveMoodId());
                recordCheck(failures, companion.getGestureTriggerNonce() == nonceD, "subD: expected nonce delta 0");
                recordCheck(failures, !h.heardSounds.contains(combatDoneLoc), "subD: unexpected COMBAT_DONE");
                discardAll(pairD);

                // E. setCompanionMode(FOLLOW) from IDLE when pending z2 is outside the 14-block owner leash.
                // Same chunk: companion=(-2.5, +1), owner=(-6.5, +12) [dist=11.7<=16], z2=(+3.5, +1) [6<=8, 14.87>14].
                positionPlayer(h.owner, h.base.getX() - 6.5D, h.base.getY() + 12.0D, h.base.getZ() + 0.5D);
                Zombie[] pairE = enterGap(h, companion, AriaCompanionMode.IDLE, companion, 3.5D, 0.5D);
                recordCheck(failures, pairE[1].distanceToSqr(companion) <= 64.0D
                                && pairE[1].distanceToSqr(h.owner) > 196.0D
                                && companion.distanceToSqr(h.owner) <= 256.0D,
                        "subE setup: unexpected leash distances");
                AriaCompanionEntity repE = h.freshClientReplica(companion);
                syncDirty(companion, repE);
                recordCheck(failures, companion.isBusyInCombat() && repE.isBusyInCombat(),
                        "subE(IDLE->FOLLOW) gap: expected server & synced busy=true in IDLE");
                companion.setCompanionMode(AriaCompanionMode.FOLLOW);
                syncDirty(companion, repE);
                recordCheck(failures, !companion.isBusyInCombat(),
                        "subE: server busy must be false immediately after switching to FOLLOW");
                recordCheck(failures, !repE.isBusyInCombat() && !h.isSyncedBusy(companion),
                        "subE: synced busy must be false immediately after switching to FOLLOW");
                discardAll(pairE);
                companion.setCompanionMode(AriaCompanionMode.STAY);
                positionPlayer(h.owner, h.base.getX() + 0.5D, h.base.getY() + 1.0D, h.base.getZ() + 0.5D);

                // F. Discard z2 in gap (no z3): server false immediately; synced stays true until next tick().
                Zombie[] pairF = enterGap(h, companion, AriaCompanionMode.FOLLOW, h.owner, 3.5D, 2.5D);
                recordCheck(failures, companion.isBusyInCombat() && h.isSyncedBusy(companion),
                        "subF(discard) gap: expected server & synced busy=true");
                nonceBeforeDiscard.set(companion.getGestureTriggerNonce());
                tickBeforeDiscard.set(companion.tickCount);
                pairF[1].discard();
                stageMobs.add(pairF[0]);
                recordCheck(failures, !companion.isBusyInCombat(),
                        "subF: server busy must be false immediately after z2.discard()");
                recordCheck(failures, h.isSyncedBusy(companion),
                        "subF: getter must not write entityData before next tick()");
            } catch (CommandSyntaxException | RuntimeException ex) {
                finished.set(true);
                h.cleanup();
                throw ex instanceof RuntimeException re ? re : new RuntimeException(ex);
            }
        });

        for (int delay = 3; delay <= 20; delay++) {
            final int currentDelay = delay;
            helper.runAfterDelay(currentDelay, () -> {
                if (finished.get()) {
                    return;
                }
                try {
                    int currentStage = stage.get();
                    if (currentStage == 0) {
                        if (companion.tickCount <= tickBeforeDiscard.get() && currentDelay < 6) {
                            return;
                        }
                        recordCheck(failures, companion.tickCount > tickBeforeDiscard.get(),
                                "subF: companion did not tick after discard");
                        recordCheck(failures, !companion.isBusyInCombat(), "subF +1t: server busy must be false");
                        recordCheck(failures, !h.isSyncedBusy(companion), "subF +1t: synced busy must be false");
                        recordCheck(failures, AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                                "subF +1t: expected MOOD_CALM, got " + companion.getActiveMoodId());
                        recordCheck(failures, companion.getGestureTriggerNonce() == nonceBeforeDiscard.get(),
                                "subF +1t: unexpected victory gesture");
                        recordCheck(failures, !h.heardSounds.contains(combatDoneLoc),
                                "subF +1t: unexpected COMBAT_DONE");
                        discardAndClear(stageMobs);

                        // G-K. Pre-clear mode cancellation, solo defeats, and pending aggro-loss matrix.
                        runPreClearAndAggroLossChecks(failures, h, companion, combatDoneLoc, confirmLoc);

                        // L. Tick reconciliation of z2.setTarget(null) (no z3, z2 kept alive & nearby).
                        Zombie[] pairL = enterGap(h, companion, AriaCompanionMode.FOLLOW, h.owner, 3.5D, 2.5D);
                        recordCheck(failures, companion.isBusyInCombat() && h.isSyncedBusy(companion),
                                "subL gap: expected server & synced busy=true");
                        nonceBeforeDiscard.set(companion.getGestureTriggerNonce());
                        tickBeforeDiscard.set(companion.tickCount);
                        pairL[1].setTarget(null);
                        recordCheck(failures, pairL[1].isAlive() && !companion.isBusyInCombat()
                                        && h.isSyncedBusy(companion),
                                "subL: expected live z2, server=false, synced=true before tick");
                        stageMobs.add(pairL[0]);
                        stageMobs.add(pairL[1]);
                        stage.set(1);
                    } else if (currentStage == 1) {
                        if (companion.tickCount <= tickBeforeDiscard.get() && currentDelay < 20) {
                            return;
                        }
                        recordCheck(failures, companion.tickCount > tickBeforeDiscard.get(),
                                "subL: companion did not tick after aggro loss");
                        recordCheck(failures, stageMobs.get(1).isAlive(), "subL +1t: z2 must stay alive");
                        recordCheck(failures, !companion.isBusyInCombat(), "subL +1t: server busy must be false");
                        recordCheck(failures, !h.isSyncedBusy(companion), "subL +1t: synced busy must be false");
                        recordCheck(failures, AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                                "subL +1t: expected MOOD_CALM, got " + companion.getActiveMoodId());
                        recordCheck(failures, companion.getGestureTriggerNonce() == nonceBeforeDiscard.get(),
                                "subL +1t: unexpected gesture");
                        recordCheck(failures, !h.heardSounds.contains(combatDoneLoc),
                                "subL +1t: unexpected COMBAT_DONE");
                        discardAndClear(stageMobs);
                        companion.setCompanionMode(AriaCompanionMode.STAY);

                        // M. Active combat is NOT weakened when the active target has no target or recent hit.
                        companion.setCompanionMode(AriaCompanionMode.FOLLOW);
                        companion.setMoodState(AriaCompanionEntity.MOOD_CALM);
                        Zombie zActive = h.spawnStationaryZombie(
                                h.base.getX() + 3.5D, h.base.getY() + 1.0D, h.base.getZ() + 0.5D);
                        companion.setTarget(zActive);
                        recordCheck(failures, zActive.getTarget() == null && companion.getTarget() == zActive
                                        && companion.isBusyInCombat() && h.isSyncedBusy(companion),
                                "subM: active unaggroed zombie must stay busy");
                        stageMobs.add(zActive);
                        tickBeforeDiscard.set(companion.tickCount);
                        stage.set(2);
                    } else if (currentStage == 2) {
                        if (companion.tickCount <= tickBeforeDiscard.get() && currentDelay < 20) {
                            return;
                        }
                        recordCheck(failures, companion.tickCount > tickBeforeDiscard.get(),
                                "subM: companion did not tick");
                        recordCheck(failures, companion.getTarget() == stageMobs.get(0),
                                "subM +1t: active target must remain zActive");
                        recordCheck(failures, companion.isBusyInCombat() && h.isSyncedBusy(companion),
                                "subM +1t: active unaggroed zombie must stay busy");
                        companion.setTarget(null);
                        discardAndClear(stageMobs);

                        // N. Natural-tick solo final defeat (AriaCompanionEntity.tick clears dead target under NoAI).
                        Zombie[] soloN = killFirstBeforeClear(
                                h, companion, AriaCompanionMode.FOLLOW, h.owner, 0.0D, 0.0D,
                                AriaCompanionEntity.MOOD_CALM, null, false);
                        recordCheck(failures, companion.getTarget() == soloN[0] && !soloN[0].isAlive(),
                                "subN: expected dead solo z1 still targeted");
                        stageMobs.add(soloN[0]);
                        nonceBeforeDiscard.set(companion.getGestureTriggerNonce());
                        tickBeforeDiscard.set(companion.tickCount);
                        stage.set(3);
                    } else {
                        if (companion.tickCount <= tickBeforeDiscard.get() && currentDelay < 20) {
                            return;
                        }
                        recordCheck(failures, companion.tickCount > tickBeforeDiscard.get(),
                                "subN: companion did not tick");
                        recordCheck(failures, companion.getTarget() == null, "subN +1t: target must clear");
                        recordCheck(failures, companion.getGestureTriggerNonce() == nonceBeforeDiscard.get() + 1,
                                "subN +1t: expected nonce +1");
                        recordCheck(failures, AriaCompanionEntity.GESTURE_NOD.equals(companion.getActiveGestureId())
                                        && companion.getGestureDurationTicks() == 18,
                                "subN +1t: expected 18-tick GESTURE_NOD, got " + companion.getActiveGestureId()
                                        + "/" + companion.getGestureDurationTicks());
                        recordCheck(failures, h.heardSounds.contains(combatDoneLoc),
                                "subN +1t: expected COMBAT_DONE");
                        recordCheck(failures, AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                                "subN +1t: expected MOOD_CALM, got " + companion.getActiveMoodId());
                        recordCheck(failures, !companion.isBusyInCombat() && !h.isSyncedBusy(companion),
                                "subN +1t: expected busy=false");
                        discardAndClear(stageMobs);
                        finishTest(helper, h, finished, failures, "w3c03");
                    }

                    if (currentDelay == 20 && !finished.get()) {
                        recordCheck(failures, false, "w3c03 did not finish all stages (stage=" + stage.get() + ")");
                        finishTest(helper, h, finished, failures, "w3c03");
                    }
                } catch (CommandSyntaxException | RuntimeException ex) {
                    finished.set(true);
                    h.cleanup();
                    throw ex instanceof RuntimeException re ? re : new RuntimeException(ex);
                }
            });
        }
    }

    @GameTest(template = "empty", batch = "w3_combat_04", timeoutTicks = 120)
    public static void w3c04ThirdHostileReplacementPreservesOriginalDeadline(GameTestHelper helper) {
        TestHarness h = new TestHarness(helper, "AriaW3C04", true);
        List<String> failures = new ArrayList<>();
        AtomicBoolean finished = new AtomicBoolean();
        AtomicBoolean discarded = new AtomicBoolean();
        AtomicInteger gapStartTick = new AtomicInteger(-1);
        AtomicInteger nonceBefore = new AtomicInteger();
        AtomicInteger maxElapsed = new AtomicInteger();
        Set<Integer> seenElapsed = new LinkedHashSet<>();
        List<Zombie> z2Holder = new ArrayList<>();
        List<Entity> phase1Mobs = new ArrayList<>();

        ResourceLocation combatStartLoc =
                AriaSounds.soundLocation(PlanningCompanionId.ARIA, CompanionVoiceCue.COMBAT_START);
        ResourceLocation combatDoneLoc =
                AriaSounds.soundLocation(PlanningCompanionId.ARIA, CompanionVoiceCue.COMBAT_DONE);

        positionPlayer(h.owner, h.base.getX() - 1.5D, h.base.getY() + 1.0D, h.base.getZ() + 0.5D);
        AriaCompanionEntity companion;
        try {
            companion = h.spawnOwnedCompanion(
                    h.owner,
                    h.base.getX() - 3.5D,
                    h.base.getY() + 1.0D,
                    h.base.getZ() + 0.5D,
                    AriaCompanionMode.FOLLOW,
                    PlanningCompanionId.ARIA);
            companion.setNoAi(true);
        } catch (RuntimeException ex) {
            h.cleanup();
            throw ex;
        }

        helper.runAfterDelay(2, () -> {
            try {
                // z2 is strictly closer to BOTH owner (3.0 vs 6.71) and companion (5.0 vs 8.54) than z3.
                Zombie z1 = h.spawnStationaryZombie(h.base.getX() + 1.5D, h.base.getY() + 1.0D, h.base.getZ() - 2.5D);
                Zombie z2 = h.spawnStationaryZombie(h.base.getX() + 1.5D, h.base.getY() + 1.0D, h.base.getZ() + 0.5D);
                Zombie z3 = h.spawnStationaryZombie(h.base.getX() + 4.5D, h.base.getY() + 1.0D, h.base.getZ() + 3.5D);
                z1.setTarget(h.owner);
                z2.setTarget(h.owner);
                z3.setTarget(h.owner);
                z2Holder.add(z2);
                phase1Mobs.addAll(List.of(z1, z2, z3));

                companion.setTarget(z1);
                companion.triggerGesture(AriaCompanionEntity.GESTURE_NONE, 0);
                nonceBefore.set(companion.getGestureTriggerNonce());
                h.dispatcher.resetCooldowns(companion.getUUID());
                h.heardSounds.clear();

                z1.kill();
                companion.setTarget(null);
                gapStartTick.set(companion.tickCount);

                recordCheck(failures, AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                        "elapsed=0: expected MOOD_ALERT");
                recordCheck(failures, companion.isBusyInCombat() && h.isSyncedBusy(companion),
                        "elapsed=0: expected server & synced busy=true");
            } catch (RuntimeException ex) {
                finished.set(true);
                h.cleanup();
                throw ex;
            }
        });

        for (int delay = 3; delay <= 16; delay++) {
            final int currentDelay = delay;
            helper.runAfterDelay(currentDelay, () -> {
                if (finished.get()) {
                    return;
                }
                try {
                    int elapsed = companion.tickCount - gapStartTick.get();
                    seenElapsed.add(elapsed);
                    maxElapsed.accumulateAndGet(elapsed, Math::max);
                    recordCheck(failures, companion.getGestureTriggerNonce() == nonceBefore.get(),
                            "elapsed=" + elapsed + ": unexpected gesture");
                    recordCheck(failures, !h.heardSounds.contains(combatDoneLoc),
                            "elapsed=" + elapsed + ": unexpected COMBAT_DONE");
                    recordCheck(failures, !h.heardSounds.contains(combatStartLoc),
                            "elapsed=" + elapsed + ": duplicate COMBAT_START");

                    if (elapsed == 4 && !discarded.get()) {
                        recordCheck(failures, companion.isBusyInCombat() && h.isSyncedBusy(companion),
                                "elapsed=4 pre-discard: expected server & synced busy=true");
                        z2Holder.get(0).discard();
                        discarded.set(true);
                        recordCheck(failures, !companion.isBusyInCombat(),
                                "elapsed=4 post-discard: server busy must be false immediately (no world scan)");
                        recordCheck(failures, h.isSyncedBusy(companion),
                                "elapsed=4 post-discard: synced busy must stay true before next tick()");
                    } else if (elapsed < 10) {
                        if (!discarded.get() || elapsed > 4) {
                            recordCheck(failures, companion.isBusyInCombat(),
                                    "elapsed=" + elapsed + ": server busy must be true (z2/z3 handoff)");
                            recordCheck(failures, h.isSyncedBusy(companion),
                                    "elapsed=" + elapsed + ": synced busy must be true (z2/z3 handoff)");
                            recordCheck(failures, AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                                    "elapsed=" + elapsed + ": expected MOOD_ALERT, got " + companion.getActiveMoodId());
                        }
                    } else {
                        recordCheck(failures, !companion.isBusyInCombat(),
                                "elapsed=" + elapsed + ": server busy must expire at original +10 (not +14)");
                        recordCheck(failures, !h.isSyncedBusy(companion),
                                "elapsed=" + elapsed + ": synced busy must expire at original +10 (not +14)");
                        recordCheck(failures, AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                                "elapsed=" + elapsed + ": expected MOOD_CALM, got " + companion.getActiveMoodId());
                    }

                    if (currentDelay == 16) {
                        recordCheck(failures, discarded.get(), "z2 was never discarded at elapsed=4");
                        recordCheck(failures, seenElapsed.contains(4) && seenElapsed.contains(5)
                                        && seenElapsed.contains(9) && seenElapsed.contains(10),
                                "expected to observe ticks 4, 5, 9, 10, saw " + seenElapsed);
                        recordCheck(failures, maxElapsed.get() >= 12,
                                "expected maxElapsed >= 12, got " + maxElapsed.get());
                        discardAndClear(phase1Mobs);
                    }
                } catch (RuntimeException ex) {
                    finished.set(true);
                    h.cleanup();
                    throw ex;
                }
            });
        }

        // Phase 2: z2 loses aggro (setTarget(null), stays alive) instead of being discarded; replaced by z3.
        AtomicBoolean p2Cleared = new AtomicBoolean();
        AtomicInteger p2StartTick = new AtomicInteger(-1);
        AtomicInteger p2Nonce = new AtomicInteger();
        AtomicInteger p2Max = new AtomicInteger();
        Set<Integer> p2Seen = new LinkedHashSet<>();
        List<Zombie> p2Mobs = new ArrayList<>();

        helper.runAfterDelay(18, () -> {
            if (finished.get()) {
                return;
            }
            try {
                companion.setCompanionMode(AriaCompanionMode.STAY);
                companion.setCompanionMode(AriaCompanionMode.FOLLOW);
                companion.setMoodState(AriaCompanionEntity.MOOD_CALM);
                Zombie z1 = h.spawnStationaryZombie(h.base.getX() + 1.5D, h.base.getY() + 1.0D, h.base.getZ() - 2.5D);
                Zombie z2 = h.spawnStationaryZombie(h.base.getX() + 1.5D, h.base.getY() + 1.0D, h.base.getZ() + 0.5D);
                Zombie z3 = h.spawnStationaryZombie(h.base.getX() + 4.5D, h.base.getY() + 1.0D, h.base.getZ() + 3.5D);
                z1.setTarget(h.owner);
                z2.setTarget(h.owner);
                z3.setTarget(h.owner);
                p2Mobs.addAll(List.of(z1, z2, z3));

                companion.setTarget(z1);
                companion.triggerGesture(AriaCompanionEntity.GESTURE_NONE, 0);
                p2Nonce.set(companion.getGestureTriggerNonce());
                h.dispatcher.resetCooldowns(companion.getUUID());
                h.heardSounds.clear();

                z1.kill();
                companion.setTarget(null);
                p2StartTick.set(companion.tickCount);

                recordCheck(failures, AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                        "p2 elapsed=0: expected MOOD_ALERT");
                recordCheck(failures, companion.isBusyInCombat() && h.isSyncedBusy(companion),
                        "p2 elapsed=0: expected server & synced busy=true");
            } catch (RuntimeException ex) {
                finished.set(true);
                h.cleanup();
                throw ex;
            }
        });

        for (int delay = 19; delay <= 32; delay++) {
            final int currentDelay = delay;
            helper.runAfterDelay(currentDelay, () -> {
                if (finished.get()) {
                    return;
                }
                try {
                    Zombie z2 = p2Mobs.get(1);
                    int elapsed = companion.tickCount - p2StartTick.get();
                    p2Seen.add(elapsed);
                    p2Max.accumulateAndGet(elapsed, Math::max);
                    recordCheck(failures, companion.getGestureTriggerNonce() == p2Nonce.get(),
                            "p2 elapsed=" + elapsed + ": unexpected gesture");
                    recordCheck(failures, !h.heardSounds.contains(combatDoneLoc),
                            "p2 elapsed=" + elapsed + ": unexpected COMBAT_DONE");
                    recordCheck(failures, !h.heardSounds.contains(combatStartLoc),
                            "p2 elapsed=" + elapsed + ": duplicate COMBAT_START");

                    if (elapsed == 4 && !p2Cleared.get()) {
                        recordCheck(failures, companion.isBusyInCombat() && h.isSyncedBusy(companion),
                                "p2 elapsed=4 pre-clear: expected server & synced busy=true");
                        z2.setTarget(null);
                        p2Cleared.set(true);
                        recordCheck(failures, z2.isAlive(), "p2 elapsed=4: z2 must stay alive");
                        recordCheck(failures, !companion.isBusyInCombat(),
                                "p2 elapsed=4 post-clear: server busy must be false immediately");
                        recordCheck(failures, h.isSyncedBusy(companion),
                                "p2 elapsed=4 post-clear: synced busy must stay true before next tick()");
                    } else if (elapsed < 10) {
                        if (!p2Cleared.get() || elapsed > 4) {
                            if (p2Cleared.get()) {
                                recordCheck(failures, z2.isAlive() && z2.getTarget() == null,
                                        "p2 elapsed=" + elapsed + ": z2 must stay alive and unaggroed");
                            }
                            recordCheck(failures, companion.isBusyInCombat(),
                                    "p2 elapsed=" + elapsed + ": server busy must be true (z2/z3 handoff)");
                            recordCheck(failures, h.isSyncedBusy(companion),
                                    "p2 elapsed=" + elapsed + ": synced busy must be true (z2/z3 handoff)");
                            recordCheck(failures, AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                                    "p2 elapsed=" + elapsed + ": expected MOOD_ALERT, got "
                                            + companion.getActiveMoodId());
                        }
                    } else {
                        recordCheck(failures, !companion.isBusyInCombat(),
                                "p2 elapsed=" + elapsed + ": server busy must expire at original +10 (not +14)");
                        recordCheck(failures, !h.isSyncedBusy(companion),
                                "p2 elapsed=" + elapsed + ": synced busy must expire at original +10 (not +14)");
                        recordCheck(failures, AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                                "p2 elapsed=" + elapsed + ": expected MOOD_CALM, got " + companion.getActiveMoodId());
                    }

                    if (currentDelay == 32) {
                        recordCheck(failures, p2Cleared.get(), "p2: z2 aggro was never cleared at elapsed=4");
                        recordCheck(failures, p2Seen.contains(4) && p2Seen.contains(5)
                                        && p2Seen.contains(9) && p2Seen.contains(10),
                                "p2: expected ticks 4, 5, 9, 10, saw " + p2Seen);
                        recordCheck(failures, p2Max.get() >= 12,
                                "p2: expected maxElapsed >= 12, got " + p2Max.get());
                        discardAndClear(p2Mobs);
                        finishTest(helper, h, finished, failures, "w3c04");
                    }
                } catch (RuntimeException ex) {
                    finished.set(true);
                    h.cleanup();
                    throw ex;
                }
            });
        }
    }

    @GameTest(template = "empty", batch = "w3_combat_05", timeoutTicks = 200)
    public static void w3c05GenuineDamageLingerSurvivesStayAndIdleThenExpires(GameTestHelper helper) {
        TestHarness h = new TestHarness(helper, "AriaW3C05", false);
        List<String> failures = new ArrayList<>();
        AtomicBoolean finished = new AtomicBoolean();
        AtomicInteger opens = new AtomicInteger();
        AtomicInteger hitTick = new AtomicInteger(-1);

        RecordingFakePlayer bystander = h.newServerPlayer("AriaW3C05By");
        positionPlayer(h.owner, h.base.getX() + 0.5D, h.base.getY() + 1.0D, h.base.getZ() + 0.5D);
        positionPlayer(bystander, h.base.getX() + 0.5D, h.base.getY() + 1.0D, h.base.getZ() - 2.5D);

        AriaCompanionEntity companion;
        try {
            McRegistrationHooks.setDialogueOpenHandler(opens::incrementAndGet);
            companion = h.spawnOwnedCompanion(
                    h.owner,
                    h.base.getX() - 2.5D,
                    h.base.getY() + 1.0D,
                    h.base.getZ() + 0.5D,
                    AriaCompanionMode.FOLLOW,
                    PlanningCompanionId.ARIA);
        } catch (RuntimeException ex) {
            h.cleanup();
            throw ex;
        }

        double lx = h.base.getX() - 4.0D;
        double ly = h.base.getY() + 3.0D;
        double lz = h.base.getZ() - 3.0D;

        helper.runAfterDelay(2, () -> {
            try {
                Zombie attacker = h.spawnStationaryZombie(
                        h.base.getX() + 3.5D, h.base.getY() + 1.0D, h.base.getZ() + 0.5D);
                float hpBefore = companion.getHealth();
                boolean hurt = companion.hurt(h.level.damageSources().mobAttack(attacker), 2.0F);
                hitTick.set(companion.tickCount);
                recordCheck(failures, hurt && companion.getHealth() < hpBefore,
                        "expected real hostile damage to reduce health");
                recordCheck(failures, companion.isBusyInCombat() && h.isSyncedBusy(companion),
                        "after hit: expected server & synced busy=true");

                attacker.discard();
                // Pending candidate losing aggro must not clear an active 60-tick damage linger.
                Zombie[] lingerPair = enterGap(h, companion, AriaCompanionMode.FOLLOW, h.owner, 3.5D, 2.5D);
                lingerPair[1].setTarget(null);
                recordCheck(failures, lingerPair[1].isAlive() && companion.getTarget() == null,
                        "linger aggro loss: expected live z2 and null target");
                recordCheck(failures, companion.isBusyInCombat() && h.isSyncedBusy(companion),
                        "linger aggro loss: 60-tick linger must keep server & synced busy=true");
                discardAll(lingerPair);
                companion.setCompanionMode(AriaCompanionMode.STAY);
                recordCheck(failures, companion.isBusyInCombat() && h.isSyncedBusy(companion),
                        "after STAY: 60-tick linger must keep server & synced busy=true");
                companion.setCompanionMode(AriaCompanionMode.IDLE);
                recordCheck(failures, companion.isBusyInCombat() && h.isSyncedBusy(companion),
                        "after IDLE: 60-tick linger must keep server & synced busy=true");
                companion.setCompanionMode(AriaCompanionMode.STAY);

                companion.lookAtWorldPoint(lx, ly, lz, 100);
                companion.getLookControl().setLookAt(lx, ly, lz, 25.0F, 40.0F);
                opens.set(0);
                h.clientOwner.messages.clear();
                h.owner.messages.clear();
                bystander.messages.clear();
                InteractionResult cRes = h.clientOwner.interactOn(
                        h.freshClientReplica(companion), InteractionHand.MAIN_HAND);
                InteractionResult sRes = h.owner.interactOn(companion, InteractionHand.MAIN_HAND);
                recordCheck(failures, cRes == InteractionResult.CONSUME_PARTIAL,
                        "linger+0 client: expected CONSUME_PARTIAL, got " + cRes);
                recordCheck(failures, sRes == InteractionResult.CONSUME_PARTIAL,
                        "linger+0 server: expected CONSUME_PARTIAL, got " + sRes);
                recordCheck(failures, opens.get() == 0, "linger+0: expected 0 opens");
                checkSingleBusyHint(failures, "linger+0", h.clientOwner.messages, "Aria");
                recordCheck(failures, h.owner.messages.isEmpty() && bystander.messages.isEmpty(),
                        "linger+0: server/bystander must receive 0 hints");
                checkLookPreserved(failures, "linger+0", companion, lx, ly, lz, lx, ly, lz, false, false);
            } catch (RuntimeException ex) {
                finished.set(true);
                h.cleanup();
                throw ex;
            }
        });

        helper.runAfterDelay(32, () -> {
            if (finished.get()) {
                return;
            }
            try {
                int elapsed = companion.tickCount - hitTick.get();
                recordCheck(failures, elapsed > 0 && elapsed < AriaCompanionEntity.COMBAT_BUSY_LINGER_TICKS,
                        "mid-linger: unexpected elapsed=" + elapsed);
                recordCheck(failures, companion.isBusyInCombat() && h.isSyncedBusy(companion),
                        "mid-linger (elapsed=" + elapsed + "): expected server & synced busy=true");
                opens.set(0);
                h.clientOwner.messages.clear();
                h.owner.messages.clear();
                InteractionResult cRes = h.clientOwner.interactOn(
                        h.freshClientReplica(companion), InteractionHand.MAIN_HAND);
                InteractionResult sRes = h.owner.interactOn(companion, InteractionHand.MAIN_HAND);
                recordCheck(failures, cRes == InteractionResult.CONSUME_PARTIAL
                                && sRes == InteractionResult.CONSUME_PARTIAL,
                        "mid-linger: expected CONSUME_PARTIAL on both sides, got " + cRes + "/" + sRes);
                recordCheck(failures, opens.get() == 0, "mid-linger: expected 0 opens");
                checkSingleBusyHint(failures, "mid-linger", h.clientOwner.messages, "Aria");
                recordCheck(failures, h.owner.messages.isEmpty(), "mid-linger: server must emit 0 hints");
            } catch (RuntimeException ex) {
                finished.set(true);
                h.cleanup();
                throw ex;
            }
        });

        helper.runAfterDelay(68, () -> {
            if (finished.get()) {
                return;
            }
            try {
                int elapsed = companion.tickCount - hitTick.get();
                recordCheck(failures, elapsed >= AriaCompanionEntity.COMBAT_BUSY_LINGER_TICKS,
                        "post-linger: expected elapsed >= 60, got " + elapsed);
                recordCheck(failures, !companion.isBusyInCombat() && !h.isSyncedBusy(companion),
                        "post-linger (elapsed=" + elapsed + "): expected server & synced busy=false");

                companion.lookAtWorldPoint(lx, ly, lz, 80);
                opens.set(0);
                h.clientOwner.messages.clear();
                h.owner.messages.clear();
                InteractionResult cRes = h.clientOwner.interactOn(
                        h.freshClientReplica(companion), InteractionHand.MAIN_HAND);
                InteractionResult sRes = h.owner.interactOn(companion, InteractionHand.MAIN_HAND);
                recordCheck(failures, cRes == InteractionResult.SUCCESS,
                        "post-linger client: expected SUCCESS, got " + cRes);
                recordCheck(failures, sRes == InteractionResult.CONSUME,
                        "post-linger server: expected CONSUME, got " + sRes);
                recordCheck(failures, opens.get() == 1, "post-linger: expected 1 open, got " + opens.get());
                recordCheck(failures, h.clientOwner.messages.isEmpty() && h.owner.messages.isEmpty(),
                        "post-linger: expected 0 hints");
                recordCheck(failures, !companion.hasLookTarget(), "post-linger: look target must clear");
                recordCheck(failures, companion.isActivelyLookingAtOwner(),
                        "post-linger: isActivelyLookingAtOwner must be true");
                finishTest(helper, h, finished, failures, "w3c05");
            } catch (RuntimeException ex) {
                finished.set(true);
                h.cleanup();
                throw ex;
            }
        });
    }

    @GameTest(template = "empty", batch = "w3_combat_06", timeoutTicks = 120)
    public static void w3c06NoDamageNeutralFriendlyAndExternalAlertNegativeControls(GameTestHelper helper) {
        TestHarness h = new TestHarness(helper, "AriaW3C06", false);
        List<String> failures = new ArrayList<>();
        AtomicInteger opens = new AtomicInteger();
        AtomicBoolean finished = new AtomicBoolean();

        try {
            McRegistrationHooks.setDialogueOpenHandler(opens::incrementAndGet);
            positionPlayer(h.owner, h.base.getX() + 0.5D, h.base.getY() + 1.0D, h.base.getZ() + 0.5D);
            AriaCompanionEntity companion = h.spawnOwnedCompanion(
                    h.owner,
                    h.base.getX() - 2.5D,
                    h.base.getY() + 1.0D,
                    h.base.getZ() + 0.5D,
                    AriaCompanionMode.FOLLOW,
                    PlanningCompanionId.ARIA);
            Zombie zombie = h.spawnStationaryZombie(h.base.getX() + 3.5D, h.base.getY() + 1.0D, h.base.getZ() + 0.5D);

            // 1. 0.0F zombie hit.
            float hp0 = companion.getHealth() + companion.getAbsorptionAmount();
            companion.hurt(h.level.damageSources().mobAttack(zombie), 0.0F);
            recordCheck(failures, companion.getHealth() + companion.getAbsorptionAmount() == hp0,
                    "0.0F hit changed health");
            checkCalmAndOpens(failures, "0.0F hit", h, companion, opens);

            // 2. Resistance V (amplifier 4) fully absorbed hit.
            companion.invulnerableTime = 0;
            companion.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 200, 4));
            float hpRes = companion.getHealth() + companion.getAbsorptionAmount();
            companion.hurt(h.level.damageSources().mobAttack(zombie), 4.0F);
            companion.removeEffect(MobEffects.DAMAGE_RESISTANCE);
            recordCheck(failures, companion.getHealth() + companion.getAbsorptionAmount() == hpRes,
                    "Resistance V hit changed health");
            checkCalmAndOpens(failures, "Resistance V hit", h, companion, opens);

            // 3. Owner friendly-fire hit.
            companion.invulnerableTime = 0;
            boolean ff = companion.hurt(h.level.damageSources().playerAttack(h.owner), 4.0F);
            recordCheck(failures, !ff, "owner friendly-fire must be rejected");
            checkCalmAndOpens(failures, "owner friendly-fire", h, companion, opens);

            // 4. Calm neutrals: untamed Wolf, non-angry IronGolem, Villager.
            Wolf wolf = h.spawnStationary(EntityType.WOLF, h.base.getX() + 2.5D, h.base.getY() + 1.0D, h.base.getZ() - 2.5D);
            IronGolem golem = h.spawnStationary(
                    EntityType.IRON_GOLEM, h.base.getX() + 2.5D, h.base.getY() + 1.0D, h.base.getZ() + 2.5D);
            golem.setPlayerCreated(false);
            Villager villager = h.spawnStationary(
                    EntityType.VILLAGER, h.base.getX() - 0.5D, h.base.getY() + 1.0D, h.base.getZ() + 3.5D);
            for (Mob neutral : List.of(wolf, golem, villager)) {
                companion.setTarget(neutral);
                recordCheck(failures, companion.getTarget() == null,
                        "calm neutral " + neutral.getType() + " must be rejected as target");
                checkCalmAndOpens(failures, "calm " + neutral.getType(), h, companion, opens);
            }

            // 5. External MOOD_ALERT alone stays non-busy, opens normally, and survives combat start/end.
            companion.setMoodState(AriaCompanionEntity.MOOD_ALERT);
            recordCheck(failures, AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                    "external MOOD_ALERT should be active");
            checkCalmAndOpens(failures, "external MOOD_ALERT", h, companion, opens);

            companion.setTarget(zombie);
            recordCheck(failures, companion.isBusyInCombat() && h.isSyncedBusy(companion),
                    "external alert + live zombie: expected busy=true");
            companion.setTarget(null);
            recordCheck(failures, !companion.isBusyInCombat() && !h.isSyncedBusy(companion),
                    "external alert after disengage: expected busy=false");
            recordCheck(failures, AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                    "external MOOD_ALERT must survive disengage, got " + companion.getActiveMoodId());

            companion.setTarget(zombie);
            zombie.kill();
            companion.setTarget(null);
            recordCheck(failures, !companion.isBusyInCombat() && !h.isSyncedBusy(companion),
                    "external alert after kill: expected busy=false");
            recordCheck(failures, AriaCompanionEntity.MOOD_ALERT.equals(companion.getActiveMoodId()),
                    "external MOOD_ALERT must survive kill, got " + companion.getActiveMoodId());

            finishTest(helper, h, finished, failures, "w3c06");
        } catch (RuntimeException ex) {
            finished.set(true);
            h.cleanup();
            throw ex;
        }
    }

    @GameTest(template = "empty", batch = "w3_combat_07", timeoutTicks = 120)
    public static void w3c07PairedInteractionStaleMatrixOwnershipHandsAndRecall(GameTestHelper helper) {
        TestHarness h = new TestHarness(helper, "AriaW3C07", false);
        List<String> failures = new ArrayList<>();
        AtomicInteger opens = new AtomicInteger();
        AtomicBoolean finished = new AtomicBoolean();

        try {
            // Register once and never re-register so later checks prove busy clicks never clear the hook.
            Runnable dialogueOpenHandler = opens::incrementAndGet;
            McRegistrationHooks.setDialogueOpenHandler(dialogueOpenHandler);

            RecordingFakePlayer other = h.newServerPlayer("AriaW3C07Other");
            RecordingFakePlayer bystander = h.newServerPlayer("AriaW3C07By");
            RecordingFakePlayer claimer = h.newServerPlayer("AriaW3C07Claim");
            RecordingClientPlayer clientOther = new RecordingClientPlayer(h.clientLevel, other.getUUID(), "Other");
            RecordingClientPlayer clientClaimer = new RecordingClientPlayer(h.clientLevel, claimer.getUUID(), "Claim");

            positionPlayer(h.owner, h.base.getX() + 0.5D, h.base.getY() + 1.0D, h.base.getZ() + 0.5D);
            positionPlayer(other, h.base.getX() + 0.5D, h.base.getY() + 1.0D, h.base.getZ() + 2.5D);
            positionPlayer(bystander, h.base.getX() + 0.5D, h.base.getY() + 1.0D, h.base.getZ() - 2.5D);
            positionPlayer(claimer, h.base.getX() - 1.5D, h.base.getY() + 1.0D, h.base.getZ() + 2.5D);
            h.owner.getFoodData().setFoodLevel(10);
            h.clientOwner.getFoodData().setFoodLevel(10);

            AriaWorldData worldData = AriaWorldData.get(h.server);
            AriaCompanionEntity companion = h.spawnOwnedCompanion(
                    h.owner,
                    h.base.getX() - 2.5D,
                    h.base.getY() + 1.0D,
                    h.base.getZ() + 0.5D,
                    AriaCompanionMode.FOLLOW,
                    PlanningCompanionId.EMBER);
            Zombie zombie = h.spawnStationaryZombie(h.base.getX() + 4.5D, h.base.getY() + 1.0D, h.base.getZ() + 0.5D);

            double lx = h.base.getX() - 4.25D;
            double ly = h.base.getY() + 3.25D;
            double lz = h.base.getZ() - 3.75D;
            double wx = h.base.getX() + 4.5D;
            double wy = h.base.getY() + 2.5D;
            double wz = h.base.getZ() - 4.5D;

            // Snapshot calm replica before entering combat.
            AriaCompanionEntity staleCalmReplica = h.freshClientReplica(companion);
            recordCheck(failures, !staleCalmReplica.isBusyInCombat(), "setup: staleCalmReplica must be calm");
            recordCheck(failures, !companion.isActivelyLookingAtOwner(), "setup: lookAtOwner must start false");
            recordCheck(failures, !companion.isDialogueFocused(), "setup: dialogueFocused must start false");

            // 1. Active combat paired (T, T) with Ember.
            armLook(companion, lx, ly, lz, wx, wy, wz);
            companion.setTarget(zombie);
            AriaCompanionEntity busyReplica = h.freshClientReplica(companion);
            recordCheck(failures, companion.isBusyInCombat() && busyReplica.isBusyInCombat(),
                    "(T,T) setup: expected both busy");
            clearMessages(opens, h.clientOwner, clientOther, clientClaimer, h.owner, other, bystander, claimer);
            InteractionResult ttClient = h.clientOwner.interactOn(busyReplica, InteractionHand.MAIN_HAND);
            InteractionResult ttServer = h.owner.interactOn(companion, InteractionHand.MAIN_HAND);
            recordCheck(failures, ttClient == InteractionResult.CONSUME_PARTIAL, "(T,T) client=" + ttClient);
            recordCheck(failures, ttServer == InteractionResult.CONSUME_PARTIAL, "(T,T) server=" + ttServer);
            recordCheck(failures, opens.get() == 0, "(T,T) opens=" + opens.get());
            checkSingleBusyHint(failures, "(T,T) active", h.clientOwner.messages, "Ember");
            recordCheck(failures, h.owner.messages.isEmpty() && bystander.messages.isEmpty() && other.messages.isEmpty(),
                    "(T,T) server owner/bystander/other must receive 0 hints");
            checkLookPreserved(failures, "(T,T) active", companion, lx, ly, lz, wx, wy, wz, false, false);

            // 2. Stale (F, T): client calm, server busy.
            armLook(companion, lx, ly, lz, wx, wy, wz);
            clearMessages(opens, h.clientOwner, clientOther, clientClaimer, h.owner, other, bystander, claimer);
            InteractionResult ftClient = h.clientOwner.interactOn(staleCalmReplica, InteractionHand.MAIN_HAND);
            InteractionResult ftServer = h.owner.interactOn(companion, InteractionHand.MAIN_HAND);
            recordCheck(failures, ftClient == InteractionResult.SUCCESS, "(F,T) client=" + ftClient);
            recordCheck(failures, ftServer == InteractionResult.CONSUME_PARTIAL, "(F,T) server=" + ftServer);
            recordCheck(failures, opens.get() == 1, "(F,T) opens=" + opens.get());
            recordCheck(failures, h.clientOwner.messages.isEmpty() && h.owner.messages.isEmpty()
                    && bystander.messages.isEmpty(), "(F,T) expected 0 hints total");
            checkLookPreserved(failures, "(F,T)", companion, lx, ly, lz, wx, wy, wz, false, false);

            // 3. Other player while busy (both hands, both sides) -> PASS, no changes, no hints.
            checkOtherPlayerIgnored(failures, "other/busy", companion, busyReplica,
                    other, clientOther, h.owner, h.clientOwner, bystander, worldData, opens, lx, ly, lz, wx, wy, wz);

            // 4. Two hands & held-item non-leakage while busy.
            record HeldSpec(Item item, int count, boolean stopsUseItem) {}
            List<HeldSpec> mainSpecs = List.of(
                    new HeldSpec(Items.ENDER_PEARL, 4, true),
                    new HeldSpec(Items.GOLDEN_APPLE, 3, true),
                    new HeldSpec(Items.SHEARS, 1, false),
                    new HeldSpec(Items.NAME_TAG, 2, false),
                    new HeldSpec(Items.AIR, 0, false));
            List<HeldSpec> offSpecs = List.of(
                    new HeldSpec(Items.SHIELD, 1, true),
                    new HeldSpec(Items.GOLDEN_APPLE, 2, true));
            for (HeldSpec mainSpec : mainSpecs) {
                for (HeldSpec offSpec : offSpecs) {
                    String label = "held[" + mainSpec.item() + "+" + offSpec.item() + "]";
                    h.clientOwner.setItemInHand(InteractionHand.MAIN_HAND, toStack(mainSpec.item(), mainSpec.count()));
                    h.clientOwner.setItemInHand(InteractionHand.OFF_HAND, toStack(offSpec.item(), offSpec.count()));
                    h.owner.setItemInHand(InteractionHand.MAIN_HAND, toStack(mainSpec.item(), mainSpec.count()));
                    h.owner.setItemInHand(InteractionHand.OFF_HAND, toStack(offSpec.item(), offSpec.count()));
                    clearMessages(opens, h.clientOwner, clientOther, clientClaimer, h.owner, other, bystander, claimer);

                    InteractionResult cMain = InteractionResult.PASS;
                    boolean offReached = false;
                    boolean useReached = false;
                    for (InteractionHand hand : InteractionHand.values()) {
                        if (hand == InteractionHand.OFF_HAND) {
                            offReached = true;
                        }
                        InteractionResult res = h.clientOwner.interactOn(busyReplica, hand);
                        if (hand == InteractionHand.MAIN_HAND) {
                            cMain = res;
                        }
                        if (res.consumesAction()) {
                            break;
                        }
                        if (!h.clientOwner.getItemInHand(hand).isEmpty()) {
                            useReached = true;
                            boolean stops = hand == InteractionHand.MAIN_HAND
                                    ? mainSpec.stopsUseItem() : offSpec.stopsUseItem();
                            if (stops) {
                                break;
                            }
                        }
                    }
                    InteractionResult sMain = h.owner.interactOn(companion, InteractionHand.MAIN_HAND);
                    int hintsAfterMain = h.clientOwner.messages.size();
                    recordCheck(failures, cMain == InteractionResult.CONSUME_PARTIAL
                                    && cMain.consumesAction() && !cMain.shouldSwing() && !cMain.indicateItemUse(),
                            label + " client MAIN=" + cMain);
                    recordCheck(failures, sMain == InteractionResult.CONSUME_PARTIAL, label + " server MAIN=" + sMain);
                    recordCheck(failures, !offReached, label + " leaked into OFF_HAND");
                    recordCheck(failures, !useReached, label + " leaked into useItem");
                    recordCheck(failures, hintsAfterMain == 1, label + " hintsAfterMain=" + hintsAfterMain);

                    InteractionResult cOff = h.clientOwner.interactOn(busyReplica, InteractionHand.OFF_HAND);
                    InteractionResult sOff = h.owner.interactOn(companion, InteractionHand.OFF_HAND);
                    recordCheck(failures, cOff == InteractionResult.CONSUME_PARTIAL, label + " client OFF=" + cOff);
                    recordCheck(failures, sOff == InteractionResult.CONSUME_PARTIAL, label + " server OFF=" + sOff);
                    recordCheck(failures, h.clientOwner.messages.size() == hintsAfterMain,
                            label + " direct OFF_HAND must be silent");
                    recordCheck(failures, h.owner.messages.isEmpty() && bystander.messages.isEmpty(),
                            label + " server/bystander must emit 0 hints");
                    recordCheck(failures, opens.get() == 0, label + " opens=" + opens.get());
                    recordCheck(failures,
                            h.clientOwner.getItemInHand(InteractionHand.MAIN_HAND).getCount() == mainSpec.count()
                                    && h.clientOwner.getItemInHand(InteractionHand.OFF_HAND).getCount() == offSpec.count()
                                    && h.owner.getItemInHand(InteractionHand.MAIN_HAND).getCount() == mainSpec.count()
                                    && h.owner.getItemInHand(InteractionHand.OFF_HAND).getCount() == offSpec.count(),
                            label + " stack count changed");
                    recordCheck(failures, !h.clientOwner.isUsingItem() && !h.owner.isUsingItem(),
                            label + " player started using item");
                    recordCheck(failures,
                            "Ember".equals(customNameOf(companion)) && "Ember".equals(customNameOf(busyReplica)),
                            label + " custom name changed");
                }
            }
            h.clientOwner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            h.clientOwner.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            h.owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            h.owner.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);

            // 5. Return to calm; check other player while calm, then stale (T, F), then calm (F, F).
            companion.setTarget(null);
            AriaCompanionEntity freshCalmReplica = h.freshClientReplica(companion);
            recordCheck(failures, !companion.isBusyInCombat() && !freshCalmReplica.isBusyInCombat(),
                    "calm setup: expected both calm");

            checkOtherPlayerIgnored(failures, "other/calm", companion, freshCalmReplica,
                    other, clientOther, h.owner, h.clientOwner, bystander, worldData, opens, lx, ly, lz, wx, wy, wz);

            // Stale (T, F): client still busy, server calm.
            armLook(companion, lx, ly, lz, wx, wy, wz);
            clearMessages(opens, h.clientOwner, clientOther, clientClaimer, h.owner, other, bystander, claimer);
            InteractionResult tfClient = h.clientOwner.interactOn(busyReplica, InteractionHand.MAIN_HAND);
            InteractionResult tfServer = h.owner.interactOn(companion, InteractionHand.MAIN_HAND);
            recordCheck(failures, tfClient == InteractionResult.CONSUME_PARTIAL, "(T,F) client=" + tfClient);
            recordCheck(failures, tfServer == InteractionResult.CONSUME, "(T,F) server=" + tfServer);
            recordCheck(failures, opens.get() == 0, "(T,F) opens=" + opens.get());
            checkSingleBusyHint(failures, "(T,F)", h.clientOwner.messages, "Ember");
            recordCheck(failures, h.owner.messages.isEmpty() && bystander.messages.isEmpty(),
                    "(T,F) server/bystander must emit 0 hints");
            recordCheck(failures, !companion.hasLookTarget(), "(T,F) server must clear look target");
            recordCheck(failures, companion.isActivelyLookingAtOwner(), "(T,F) server must trigger lookAtOwner");
            recordCheck(failures,
                    Math.abs(companion.getLookControl().getWantedX() - h.owner.getX()) < COORD_EPS
                            && Math.abs(companion.getLookControl().getWantedZ() - h.owner.getZ()) < COORD_EPS,
                    "(T,F) server lookControl must point at owner");

            // Calm (F, F): both calm (MAIN_HAND + OFF_HAND).
            armLook(companion, lx, ly, lz, wx, wy, wz);
            clearMessages(opens, h.clientOwner, clientOther, clientClaimer, h.owner, other, bystander, claimer);
            InteractionResult ffClient = h.clientOwner.interactOn(freshCalmReplica, InteractionHand.MAIN_HAND);
            InteractionResult ffServer = h.owner.interactOn(companion, InteractionHand.MAIN_HAND);
            InteractionResult ffClientOff = h.clientOwner.interactOn(freshCalmReplica, InteractionHand.OFF_HAND);
            InteractionResult ffServerOff = h.owner.interactOn(companion, InteractionHand.OFF_HAND);
            recordCheck(failures, ffClient == InteractionResult.SUCCESS, "(F,F) client=" + ffClient);
            recordCheck(failures, ffServer == InteractionResult.CONSUME, "(F,F) server=" + ffServer);
            recordCheck(failures, ffClientOff == InteractionResult.PASS && ffServerOff == InteractionResult.PASS,
                    "(F,F) OFF_HAND expected PASS, got " + ffClientOff + "/" + ffServerOff);
            recordCheck(failures, opens.get() == 1, "(F,F) opens=" + opens.get());
            recordCheck(failures, h.clientOwner.messages.isEmpty() && h.owner.messages.isEmpty()
                    && bystander.messages.isEmpty(), "(F,F) expected 0 hints");
            recordCheck(failures, !companion.hasLookTarget() && companion.isActivelyLookingAtOwner(),
                    "(F,F) expected look target cleared and lookAtOwner active");
            recordCheck(failures,
                    Math.abs(companion.getLookControl().getWantedX() - h.owner.getX()) < COORD_EPS
                            && Math.abs(companion.getLookControl().getWantedZ() - h.owner.getZ()) < COORD_EPS,
                    "(F,F) server lookControl must point at owner");

            // 6. Linger paired (T, T) with Ember (also verifies isDialogueFocused=true is preserved).
            companion.setDialogueFocused(true);
            boolean lookingBeforeLinger = companion.isActivelyLookingAtOwner();
            boolean hurt = companion.hurt(h.level.damageSources().mobAttack(zombie), 2.0F);
            recordCheck(failures, hurt && companion.getTarget() == null && companion.isBusyInCombat(),
                    "(T,T) linger setup: expected target=null and busy=true");
            armLook(companion, lx, ly, lz, wx, wy, wz);
            AriaCompanionEntity lingerReplica = h.freshClientReplica(companion);
            recordCheck(failures, lingerReplica.isBusyInCombat(), "(T,T) linger: synced busy must be true");
            clearMessages(opens, h.clientOwner, clientOther, clientClaimer, h.owner, other, bystander, claimer);
            InteractionResult ltClient = h.clientOwner.interactOn(lingerReplica, InteractionHand.MAIN_HAND);
            InteractionResult ltServer = h.owner.interactOn(companion, InteractionHand.MAIN_HAND);
            recordCheck(failures, ltClient == InteractionResult.CONSUME_PARTIAL, "(T,T) linger client=" + ltClient);
            recordCheck(failures, ltServer == InteractionResult.CONSUME_PARTIAL, "(T,T) linger server=" + ltServer);
            recordCheck(failures, opens.get() == 0, "(T,T) linger opens=" + opens.get());
            checkSingleBusyHint(failures, "(T,T) linger", h.clientOwner.messages, "Ember");
            recordCheck(failures, h.owner.messages.isEmpty() && bystander.messages.isEmpty(),
                    "(T,T) linger: server/bystander must emit 0 hints");
            checkLookPreserved(failures, "(T,T) linger", companion, lx, ly, lz, wx, wy, wz, lookingBeforeLinger, true);

            // 7. Unowned companion: busy stays unowned; calm claims owner; second player cannot claim.
            AriaCompanionEntity unowned = AriaEntities.ARIA_COMPANION.get().create(h.level);
            helper.assertTrue(unowned != null, "failed to create unowned companion");
            unowned.moveTo(h.base.getX() - 2.5D, h.base.getY() + 1.0D, h.base.getZ() + 2.5D, 0.0F, 0.0F);
            unowned.setActiveCharacter(PlanningCompanionId.ARIA);
            unowned.setCompanionMode(AriaCompanionMode.FOLLOW);
            h.level.addFreshEntity(unowned);
            h.spawnedEntities.add(unowned);

            unowned.setTarget(zombie);
            AriaCompanionEntity unownedBusy = h.freshClientReplica(unowned);
            recordCheck(failures, unowned.isBusyInCombat() && unownedBusy.isBusyInCombat(),
                    "unowned/busy setup: expected busy=true");
            clearMessages(opens, h.clientOwner, clientOther, clientClaimer, h.owner, other, bystander, claimer);
            InteractionResult ubClient = clientClaimer.interactOn(unownedBusy, InteractionHand.MAIN_HAND);
            InteractionResult ubServer = claimer.interactOn(unowned, InteractionHand.MAIN_HAND);
            InteractionResult ubClientOff = clientClaimer.interactOn(unownedBusy, InteractionHand.OFF_HAND);
            InteractionResult ubServerOff = claimer.interactOn(unowned, InteractionHand.OFF_HAND);
            recordCheck(failures, ubClient == InteractionResult.CONSUME_PARTIAL
                            && ubServer == InteractionResult.CONSUME_PARTIAL,
                    "unowned/busy MAIN: expected CONSUME_PARTIAL, got " + ubClient + "/" + ubServer);
            recordCheck(failures, ubClientOff == InteractionResult.CONSUME_PARTIAL
                            && ubServerOff == InteractionResult.CONSUME_PARTIAL,
                    "unowned/busy OFF: expected CONSUME_PARTIAL, got " + ubClientOff + "/" + ubServerOff);
            recordCheck(failures, opens.get() == 0, "unowned/busy opens=" + opens.get());
            checkSingleBusyHint(failures, "unowned/busy", clientClaimer.messages, "Aria");
            recordCheck(failures, claimer.messages.isEmpty(), "unowned/busy server must emit 0 hints");
            recordCheck(failures, unowned.getOwnerUuid().isEmpty(),
                    "unowned/busy must stay unowned, got " + unowned.getOwnerUuid());
            recordCheck(failures, worldData.getCompanionUuid(claimer.getUUID()).isEmpty(),
                    "unowned/busy must not populate AriaWorldData");

            unowned.setTarget(null);
            AriaCompanionEntity unownedCalm = h.freshClientReplica(unowned);
            recordCheck(failures, !unowned.isBusyInCombat() && !unownedCalm.isBusyInCombat(),
                    "unowned/calm setup: expected busy=false");
            clearMessages(opens, h.clientOwner, clientOther, clientClaimer, h.owner, other, bystander, claimer);
            InteractionResult ucClient = clientClaimer.interactOn(unownedCalm, InteractionHand.MAIN_HAND);
            InteractionResult ucServer = claimer.interactOn(unowned, InteractionHand.MAIN_HAND);
            recordCheck(failures, ucClient == InteractionResult.SUCCESS && ucServer == InteractionResult.CONSUME,
                    "unowned/calm: expected SUCCESS/CONSUME, got " + ucClient + "/" + ucServer);
            recordCheck(failures, opens.get() == 1, "unowned/calm opens=" + opens.get());
            recordCheck(failures, clientClaimer.messages.isEmpty() && claimer.messages.isEmpty(),
                    "unowned/calm expected 0 hints");
            recordCheck(failures, unowned.getOwnerUuid().equals(Optional.of(claimer.getUUID())),
                    "unowned/calm must claim owner, got " + unowned.getOwnerUuid());
            recordCheck(failures, worldData.getCompanionUuid(claimer.getUUID()).equals(Optional.of(unowned.getUUID())),
                    "unowned/calm must record companion in AriaWorldData");
            recordCheck(failures, unowned.resolveOnlineOwner() == claimer,
                    "unowned/calm must bind claimed FakePlayer owner");

            AriaCompanionEntity claimedReplica = h.freshClientReplica(unowned);
            clearMessages(opens, h.clientOwner, clientOther, clientClaimer, h.owner, other, bystander, claimer);
            InteractionResult secondClient = clientOther.interactOn(claimedReplica, InteractionHand.MAIN_HAND);
            InteractionResult secondServer = other.interactOn(unowned, InteractionHand.MAIN_HAND);
            recordCheck(failures, secondClient == InteractionResult.PASS && secondServer == InteractionResult.PASS,
                    "claimed/secondPlayer: expected PASS/PASS, got " + secondClient + "/" + secondServer);
            recordCheck(failures, opens.get() == 0 && clientOther.messages.isEmpty() && other.messages.isEmpty(),
                    "claimed/secondPlayer: expected 0 opens and 0 hints");
            recordCheck(failures, unowned.getOwnerUuid().equals(Optional.of(claimer.getUUID()))
                            && worldData.getCompanionUuid(other.getUUID()).isEmpty(),
                    "claimed/secondPlayer must not steal ownership");

            // 8. Recall & registered dialogue-open handler unaffected while busy in combat.
            companion.setTarget(zombie);
            recordCheck(failures, companion.isBusyInCombat(), "recall setup: companion must be busy");
            companion.moveTo(h.base.getX() - 4.5D, h.base.getY() + 1.0D, h.base.getZ() - 4.5D, 0.0F, 0.0F);
            double distBeforeSqr = companion.distanceToSqr(h.owner);
            AriaCompanionEntity.SummonResult recall = AriaCompanionEntity.summonOrRecall(h.owner);
            recordCheck(failures, recall.safeSpotFound() && recall.companion() != null && !recall.newlySpawned()
                            && recall.companion().getUUID().equals(companion.getUUID()),
                    "recall while busy must succeed for existing companion");
            recordCheck(failures, recall.companion() != null
                            && recall.companion().getActiveCharacter() == PlanningCompanionId.EMBER,
                    "recall while busy must preserve EMBER");
            recordCheck(failures, recall.companion() != null && recall.companion().isBusyInCombat(),
                    "recall while busy must remain busy in combat");
            recordCheck(failures, recall.companion() != null
                            && recall.companion().distanceToSqr(h.owner) < distBeforeSqr,
                    "recall while busy must move companion closer to owner");

            // McRegistrationHooks.triggerDialogueOpen() is package-private (tested directly in W3CombatInteractionTest)
            // and backs right-click dialogue opening; AriaClientKeybinds.OPEN_DIALOGUE_KEY is client-only and separate.
            // Verify the registered dialogueOpenHandler remains intact without re-registering after a busy click.
            clearMessages(opens, h.clientOwner, clientOther, clientClaimer, h.owner, other, bystander, claimer);
            h.clientOwner.interactOn(busyReplica, InteractionHand.MAIN_HAND);
            recordCheck(failures, opens.get() == 0, "dialogue-open hook pre-check: busy click must not open");
            int beforeHook = opens.get();
            InteractionResult hookCheck = clientClaimer.interactOn(claimedReplica, InteractionHand.MAIN_HAND);
            recordCheck(failures, hookCheck == InteractionResult.SUCCESS && opens.get() == beforeHook + 1,
                    "registered McRegistrationHooks handler must remain intact after busy click");

            finishTest(helper, h, finished, failures, "w3c07");
        } catch (RuntimeException ex) {
            finished.set(true);
            h.cleanup();
            throw ex;
        }
    }

    // --- Shared Helpers ---

    private static void runPreClearAndAggroLossChecks(
            List<String> failures,
            TestHarness h,
            AriaCompanionEntity companion,
            ResourceLocation combatDoneLoc,
            ResourceLocation confirmLoc) throws CommandSyntaxException {
        // G. Pre-clear /aria stay (two zombies, no prior setTarget(null)) and external mood preservation.
        Zombie[] pairG = killFirstBeforeClear(
                h, companion, AriaCompanionMode.FOLLOW, h.owner, 3.5D, 2.5D,
                AriaCompanionEntity.MOOD_CALM, null, true);
        recordCheck(failures, pairG[1].getTarget() == h.owner, "subG: z2 must target owner");
        checkPreClearAriaStay(failures, "subG", h, companion, pairG[0],
                AriaCompanionEntity.MOOD_CALM, combatDoneLoc, confirmLoc);
        discardAll(pairG);

        Zombie[] pairG2 = killFirstBeforeClear(
                h, companion, AriaCompanionMode.FOLLOW, h.owner, 3.5D, 2.5D,
                AriaCompanionEntity.MOOD_ALERT, null, true);
        checkPreClearAriaStay(failures, "subG2(ext alert)", h, companion, pairG2[0],
                AriaCompanionEntity.MOOD_ALERT, combatDoneLoc, confirmLoc);
        discardAll(pairG2);

        Zombie[] pairG3 = killFirstBeforeClear(
                h, companion, AriaCompanionMode.FOLLOW, h.owner, 3.5D, 2.5D,
                AriaCompanionEntity.MOOD_CALM, AriaCompanionEntity.MOOD_CURIOUS, true);
        checkPreClearAriaStay(failures, "subG3(ext curious)", h, companion, pairG3[0],
                AriaCompanionEntity.MOOD_CURIOUS, combatDoneLoc, confirmLoc);
        discardAll(pairG3);
        companion.setMoodState(AriaCompanionEntity.MOOD_CALM);

        // H. Pre-clear setCompanionMode(IDLE) (two zombies, z1 dead, z2 targeting owner).
        Zombie[] pairH = killFirstBeforeClear(
                h, companion, AriaCompanionMode.FOLLOW, h.owner, 3.5D, 2.5D,
                AriaCompanionEntity.MOOD_CALM, null, true);
        recordCheck(failures, companion.getTarget() == pairH[0] && !pairH[0].isAlive()
                        && pairH[1].getTarget() == h.owner,
                "subH: expected dead z1 targeted and z2 targeting owner");
        AriaCompanionEntity repH = h.freshClientReplica(companion);
        syncDirty(companion, repH);
        recordCheck(failures, repH.isBusyInCombat(), "subH: expected synced busy=true before IDLE");
        int nonceH = companion.getGestureTriggerNonce();
        companion.setCompanionMode(AriaCompanionMode.IDLE);
        syncDirty(companion, repH);
        recordCheck(failures, companion.getCompanionMode() == AriaCompanionMode.IDLE, "subH: expected IDLE");
        recordCheck(failures, companion.getTarget() == null, "subH: target must be null");
        recordCheck(failures, companion.getGestureTriggerNonce() == nonceH,
                "subH: expected nonce delta 0, got " + (companion.getGestureTriggerNonce() - nonceH));
        recordCheck(failures, !h.heardSounds.contains(combatDoneLoc), "subH: unexpected COMBAT_DONE");
        recordCheck(failures, AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId()),
                "subH: expected MOOD_CALM, got " + companion.getActiveMoodId());
        recordCheck(failures, !companion.isBusyInCombat(), "subH: server busy must be false");
        recordCheck(failures, !repH.isBusyInCombat() && !h.isSyncedBusy(companion),
                "subH: synced busy must be false");
        discardAll(pairH);

        // I. Pre-clear solo z1 /aria stay vs real solo final defeat (calm and external MOOD_ALERT).
        Zombie[] soloA = killFirstBeforeClear(
                h, companion, AriaCompanionMode.FOLLOW, h.owner, 0.0D, 0.0D,
                AriaCompanionEntity.MOOD_CALM, null, false);
        checkPreClearAriaStay(failures, "subIa(solo stay)", h, companion, soloA[0],
                AriaCompanionEntity.MOOD_CALM, combatDoneLoc, confirmLoc);
        discardAll(soloA);

        for (String expectedMood : List.of(AriaCompanionEntity.MOOD_CALM, AriaCompanionEntity.MOOD_ALERT)) {
            String tag = "subIb(solo defeat/" + expectedMood + ")";
            Zombie[] solo = killFirstBeforeClear(
                    h, companion, AriaCompanionMode.FOLLOW, h.owner, 0.0D, 0.0D,
                    expectedMood, null, false);
            int nonceBefore = companion.getGestureTriggerNonce();
            companion.setTarget(null);
            recordCheck(failures, companion.getGestureTriggerNonce() == nonceBefore + 1,
                    tag + ": expected nonce +1");
            recordCheck(failures, AriaCompanionEntity.GESTURE_NOD.equals(companion.getActiveGestureId())
                            && companion.getGestureDurationTicks() == 18,
                    tag + ": expected 18-tick GESTURE_NOD");
            recordCheck(failures, h.heardSounds.contains(combatDoneLoc), tag + ": expected COMBAT_DONE");
            recordCheck(failures, expectedMood.equals(companion.getActiveMoodId()),
                    tag + ": expected mood " + expectedMood + ", got " + companion.getActiveMoodId());
            recordCheck(failures, !companion.isBusyInCombat() && !h.isSyncedBusy(companion),
                    tag + ": expected busy=false");
            discardAll(solo);
        }
        companion.setMoodState(AriaCompanionEntity.MOOD_CALM);

        // J. Pending z2 aggro loss in FOLLOW: immediate drop, retarget, recent-hit/assist, STAY & IDLE sync.
        Zombie[] pairJ = enterGap(h, companion, AriaCompanionMode.FOLLOW, h.owner, 3.5D, 2.5D);
        Zombie z2 = pairJ[1];
        AriaCompanionEntity repJ = h.freshClientReplica(companion);
        syncDirty(companion, repJ);
        recordCheck(failures, companion.isBusyInCombat() && repJ.isBusyInCombat(),
                "subJ gap: expected server & synced busy=true");

        z2.setTarget(null);
        recordCheck(failures, z2.isAlive() && companion.getTarget() == null,
                "subJ: expected live z2 and null target");
        recordCheck(failures, !companion.isBusyInCombat(),
                "subJ: server busy must be false immediately after z2.setTarget(null)");
        recordCheck(failures, h.isSyncedBusy(companion),
                "subJ: synced busy must stay true before tick (no getter write)");

        z2.setTarget(h.owner);
        recordCheck(failures, companion.isBusyInCombat(), "subJ: retarget owner must be busy");
        z2.setTarget(companion);
        recordCheck(failures, companion.isBusyInCombat(), "subJ: retarget companion must be busy");
        z2.setTarget(null);
        recordCheck(failures, !companion.isBusyInCombat(), "subJ: cleared retarget must not be busy");

        int savedOwnerTick = h.owner.tickCount;
        try {
            h.owner.setLastHurtByMob(z2);
            recordCheck(failures, companion.isBusyInCombat(), "subJ: recent owner.lastHurtByMob must be busy");
            h.owner.tickCount = savedOwnerTick + 101;
            recordCheck(failures, !companion.isBusyInCombat(), "subJ: stale owner.lastHurtByMob must not be busy");
            h.owner.tickCount = savedOwnerTick;
            h.owner.setLastHurtByMob(null);

            h.owner.setLastHurtMob(z2);
            recordCheck(failures, companion.isBusyInCombat(), "subJ: recent owner.lastHurtMob (Enemy) must be busy");
            h.owner.tickCount = savedOwnerTick + 101;
            recordCheck(failures, !companion.isBusyInCombat(), "subJ: stale owner.lastHurtMob must not be busy");
            h.owner.tickCount = savedOwnerTick;
            h.owner.setLastHurtMob(null);

            companion.setLastHurtByMob(z2);
            recordCheck(failures, companion.isBusyInCombat(), "subJ: recent companion.lastHurtByMob must be busy");
            companion.setLastHurtByMob(null);
            recordCheck(failures, !companion.isBusyInCombat(), "subJ: cleared companion.lastHurtByMob must not be busy");
        } finally {
            h.owner.tickCount = savedOwnerTick;
            h.owner.setLastHurtByMob(null);
            h.owner.setLastHurtMob(null);
            companion.setLastHurtByMob(null);
        }

        int nonceJ = companion.getGestureTriggerNonce();
        companion.setCompanionMode(AriaCompanionMode.STAY);
        syncDirty(companion, repJ);
        recordCheck(failures, !companion.isBusyInCombat() && !repJ.isBusyInCombat() && !h.isSyncedBusy(companion),
                "subJ STAY: expected immediate server & synced busy=false");
        recordCheck(failures, AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId())
                        && companion.getGestureTriggerNonce() == nonceJ
                        && !h.heardSounds.contains(combatDoneLoc),
                "subJ STAY: expected MOOD_CALM, nonce delta 0, no COMBAT_DONE");
        discardAll(pairJ);

        Zombie[] pairJ2 = enterGap(h, companion, AriaCompanionMode.FOLLOW, h.owner, 3.5D, 2.5D);
        AriaCompanionEntity repJ2 = h.freshClientReplica(companion);
        syncDirty(companion, repJ2);
        pairJ2[1].setTarget(null);
        recordCheck(failures, !companion.isBusyInCombat() && repJ2.isBusyInCombat(),
                "subJ2: expected server=false, synced=true before IDLE");
        int nonceJ2 = companion.getGestureTriggerNonce();
        companion.setCompanionMode(AriaCompanionMode.IDLE);
        syncDirty(companion, repJ2);
        recordCheck(failures, !companion.isBusyInCombat() && !repJ2.isBusyInCombat() && !h.isSyncedBusy(companion),
                "subJ2 IDLE: expected immediate server & synced busy=false");
        recordCheck(failures, AriaCompanionEntity.MOOD_CALM.equals(companion.getActiveMoodId())
                        && companion.getGestureTriggerNonce() == nonceJ2
                        && !h.heardSounds.contains(combatDoneLoc),
                "subJ2 IDLE: expected MOOD_CALM, nonce delta 0, no COMBAT_DONE");
        discardAll(pairJ2);

        // K. IDLE pending aggro loss: server false immediately, synced true until mode change/tick.
        Zombie[] pairK = enterGap(h, companion, AriaCompanionMode.IDLE, companion, 2.5D, 0.5D);
        recordCheck(failures, companion.isBusyInCombat() && h.isSyncedBusy(companion),
                "subK gap: expected server & synced busy=true");
        pairK[1].setTarget(null);
        recordCheck(failures, !companion.isBusyInCombat(),
                "subK: IDLE server busy must be false immediately after z2.setTarget(null)");
        recordCheck(failures, h.isSyncedBusy(companion),
                "subK: IDLE synced busy must stay true before mode change/tick");
        discardAll(pairK);
        companion.setCompanionMode(AriaCompanionMode.STAY);
    }

    private static void checkPreClearAriaStay(
            List<String> failures,
            String label,
            TestHarness h,
            AriaCompanionEntity companion,
            Zombie z1,
            String expectedMood,
            ResourceLocation combatDoneLoc,
            ResourceLocation confirmLoc) throws CommandSyntaxException {
        recordCheck(failures, companion.getTarget() == z1 && !z1.isAlive(),
                label + ": expected dead z1 still targeted");
        AriaCompanionEntity rep = h.freshClientReplica(companion);
        syncDirty(companion, rep);
        recordCheck(failures, rep.isBusyInCombat(), label + ": expected synced busy=true before /aria stay");
        int nonceBefore = companion.getGestureTriggerNonce();
        int rc = h.server.getCommands().getDispatcher()
                .execute("aria stay", h.owner.createCommandSourceStack());
        syncDirty(companion, rep);
        recordCheck(failures, rc >= 1, label + ": /aria stay rc=" + rc);
        recordCheck(failures, companion.getCompanionMode() == AriaCompanionMode.STAY, label + ": expected STAY");
        recordCheck(failures, companion.getTarget() == null, label + ": target must be null");
        recordCheck(failures, companion.getGestureTriggerNonce() == nonceBefore + 1,
                label + ": expected nonce " + (nonceBefore + 1) + ", got " + companion.getGestureTriggerNonce());
        recordCheck(failures, AriaCompanionEntity.GESTURE_NOD.equals(companion.getActiveGestureId()),
                label + ": expected GESTURE_NOD, got " + companion.getActiveGestureId());
        recordCheck(failures, companion.getGestureDurationTicks() == 16,
                label + ": expected duration 16, got " + companion.getGestureDurationTicks());
        recordCheck(failures, !h.heardSounds.contains(combatDoneLoc), label + ": unexpected COMBAT_DONE");
        recordCheck(failures, h.heardSounds.contains(confirmLoc), label + ": expected CONFIRM");
        recordCheck(failures, expectedMood.equals(companion.getActiveMoodId()),
                label + ": expected mood " + expectedMood + ", got " + companion.getActiveMoodId());
        recordCheck(failures, !companion.isBusyInCombat(), label + ": server busy must be false");
        recordCheck(failures, !rep.isBusyInCombat() && !h.isSyncedBusy(companion),
                label + ": synced busy must be false");
    }

    private static Zombie[] killFirstBeforeClear(
            TestHarness h,
            AriaCompanionEntity companion,
            AriaCompanionMode mode,
            LivingEntity victim,
            double z2Dx,
            double z2Dz,
            String preTargetMood,
            String inCombatMood,
            boolean spawnSecond) {
        companion.setCompanionMode(mode);
        companion.setMoodState(preTargetMood);
        companion.triggerGesture(AriaCompanionEntity.GESTURE_NONE, 0);
        Zombie z1 = h.spawnStationaryZombie(h.base.getX() + 2.5D, h.base.getY() + 1.0D, h.base.getZ() - 1.5D);
        z1.setTarget(victim);
        Zombie z2 = null;
        if (spawnSecond) {
            z2 = h.spawnStationaryZombie(h.base.getX() + z2Dx, h.base.getY() + 1.0D, h.base.getZ() + z2Dz);
            z2.setTarget(victim);
        }
        companion.setTarget(z1);
        if (inCombatMood != null) {
            companion.setMoodState(inCombatMood);
        }
        h.dispatcher.resetCooldowns(companion.getUUID());
        h.heardSounds.clear();
        z1.kill();
        return new Zombie[] {z1, z2};
    }

    private static Zombie[] enterGap(
            TestHarness h,
            AriaCompanionEntity companion,
            AriaCompanionMode mode,
            LivingEntity victim,
            double z2Dx,
            double z2Dz) {
        Zombie[] pair = killFirstBeforeClear(
                h, companion, mode, victim, z2Dx, z2Dz, AriaCompanionEntity.MOOD_CALM, null, true);
        companion.setTarget(null);
        return pair;
    }

    private static void discardAndClear(List<? extends Entity> entities) {
        for (Entity entity : entities) {
            if (entity != null && !entity.isRemoved()) {
                entity.discard();
            }
        }
        entities.clear();
    }

    private static void discardAll(Entity... entities) {
        for (Entity entity : entities) {
            if (entity != null && !entity.isRemoved()) {
                entity.discard();
            }
        }
    }

    private static void armLook(
            AriaCompanionEntity companion,
            double lx, double ly, double lz,
            double wx, double wy, double wz) {
        companion.lookAtWorldPoint(lx, ly, lz, 100);
        companion.getLookControl().setLookAt(wx, wy, wz, 25.0F, 40.0F);
    }

    private static void checkLookPreserved(
            List<String> failures,
            String label,
            AriaCompanionEntity companion,
            double lx, double ly, double lz,
            double wx, double wy, double wz,
            boolean expectedLookingAtOwner,
            boolean expectedDialogueFocused) {
        recordCheck(failures, companion.hasLookTarget(), label + ": hasLookTarget was cleared");
        recordCheck(failures,
                Math.abs(companion.getLookTargetX() - lx) < COORD_EPS
                        && Math.abs(companion.getLookTargetY() - ly) < COORD_EPS
                        && Math.abs(companion.getLookTargetZ() - lz) < COORD_EPS,
                label + ": lookTarget coords changed");
        recordCheck(failures, companion.isActivelyLookingAtOwner() == expectedLookingAtOwner,
                label + ": isActivelyLookingAtOwner expected " + expectedLookingAtOwner
                        + ", got " + companion.isActivelyLookingAtOwner());
        recordCheck(failures,
                Math.abs(companion.getLookControl().getWantedX() - wx) < COORD_EPS
                        && Math.abs(companion.getLookControl().getWantedY() - wy) < COORD_EPS
                        && Math.abs(companion.getLookControl().getWantedZ() - wz) < COORD_EPS,
                label + ": lookControl wanted coords changed");
        recordCheck(failures, companion.isDialogueFocused() == expectedDialogueFocused,
                label + ": isDialogueFocused expected " + expectedDialogueFocused
                        + ", got " + companion.isDialogueFocused());
    }

    private static void checkOtherPlayerIgnored(
            List<String> failures,
            String label,
            AriaCompanionEntity companion,
            AriaCompanionEntity replica,
            RecordingFakePlayer other,
            RecordingClientPlayer clientOther,
            RecordingFakePlayer owner,
            RecordingClientPlayer clientOwner,
            RecordingFakePlayer bystander,
            AriaWorldData worldData,
            AtomicInteger opens,
            double lx, double ly, double lz,
            double wx, double wy, double wz) {
        for (InteractionHand hand : InteractionHand.values()) {
            armLook(companion, lx, ly, lz, wx, wy, wz);
            opens.set(0);
            clientOther.messages.clear();
            other.messages.clear();
            clientOwner.messages.clear();
            owner.messages.clear();
            bystander.messages.clear();
            InteractionResult cRes = clientOther.interactOn(replica, hand);
            InteractionResult sRes = other.interactOn(companion, hand);
            String tag = label + "/" + hand;
            recordCheck(failures, cRes == InteractionResult.PASS, tag + " client=" + cRes);
            recordCheck(failures, sRes == InteractionResult.PASS, tag + " server=" + sRes);
            recordCheck(failures, opens.get() == 0, tag + " opens=" + opens.get());
            recordCheck(failures,
                    clientOther.messages.isEmpty() && other.messages.isEmpty()
                            && clientOwner.messages.isEmpty() && owner.messages.isEmpty()
                            && bystander.messages.isEmpty(),
                    tag + " expected 0 hints");
            recordCheck(failures, companion.getOwnerUuid().equals(Optional.of(owner.getUUID())),
                    tag + " owner UUID changed");
            recordCheck(failures,
                    worldData.getCompanionUuid(owner.getUUID()).equals(Optional.of(companion.getUUID()))
                            && worldData.getCompanionUuid(other.getUUID()).isEmpty(),
                    tag + " AriaWorldData changed");
            checkLookPreserved(failures, tag, companion, lx, ly, lz, wx, wy, wz, false, false);
        }
    }

    private static void checkCalmAndOpens(
            List<String> failures,
            String label,
            TestHarness h,
            AriaCompanionEntity companion,
            AtomicInteger opens) {
        AriaCompanionEntity replica = h.freshClientReplica(companion);
        recordCheck(failures, !companion.isBusyInCombat(), label + ": server busy must be false");
        recordCheck(failures, !replica.isBusyInCombat(), label + ": synced busy must be false");
        opens.set(0);
        h.clientOwner.messages.clear();
        h.owner.messages.clear();
        InteractionResult cRes = h.clientOwner.interactOn(replica, InteractionHand.MAIN_HAND);
        InteractionResult sRes = h.owner.interactOn(companion, InteractionHand.MAIN_HAND);
        recordCheck(failures, cRes == InteractionResult.SUCCESS && sRes == InteractionResult.CONSUME,
                label + ": expected SUCCESS/CONSUME, got " + cRes + "/" + sRes);
        recordCheck(failures, opens.get() == 1, label + ": expected 1 open, got " + opens.get());
        recordCheck(failures, h.clientOwner.messages.isEmpty() && h.owner.messages.isEmpty(),
                label + ": expected 0 hints");
    }

    private static void checkSingleBusyHint(
            List<String> failures, String label, List<RecordedMessage> messages, String expectedName) {
        if (messages.size() != 1) {
            failures.add(label + ": expected 1 client action-bar hint, got " + messages.size());
            return;
        }
        RecordedMessage msg = messages.get(0);
        recordCheck(failures, msg.actionBar(), label + ": expected actionBar=true");
        if (msg.component().getContents() instanceof TranslatableContents tc) {
            recordCheck(failures, BUSY_KEY.equals(tc.getKey()), label + ": key=" + tc.getKey());
            recordCheck(failures, BUSY_FALLBACK.equals(tc.getFallback()), label + ": fallback=" + tc.getFallback());
            recordCheck(failures, Arrays.equals(new Object[] {expectedName}, tc.getArgs()),
                    label + ": args=" + Arrays.toString(tc.getArgs()));
        } else {
            failures.add(label + ": expected TranslatableContents, got " + msg.component().getContents().getClass());
        }
        String rendered = msg.component().getString();
        if (!Language.getInstance().has(BUSY_KEY)) {
            String expectedText = expectedName + " 正在战斗，顾不上说话。";
            recordCheck(failures, expectedText.equals(rendered),
                    label + ": text=" + rendered);
        } else {
            String expectedTranslated = Component.translatable(BUSY_KEY, expectedName).getString();
            recordCheck(failures,
                    rendered.equals(expectedTranslated) && !BUSY_KEY.equals(rendered)
                            && rendered.contains(expectedName),
                    label + ": translated text=" + rendered + " (expected " + expectedTranslated + ")");
        }
    }

    private static void clearMessages(AtomicInteger opens, Object... players) {
        opens.set(0);
        for (Object p : players) {
            if (p instanceof RecordingClientPlayer cp) {
                cp.messages.clear();
            } else if (p instanceof RecordingFakePlayer fp) {
                fp.messages.clear();
            }
        }
    }

    private static ItemStack toStack(Item item, int count) {
        return item == Items.AIR || count <= 0 ? ItemStack.EMPTY : new ItemStack(item, count);
    }

    private static String customNameOf(Entity entity) {
        return entity.getCustomName() != null ? entity.getCustomName().getString() : "";
    }

    private static void syncDirty(AriaCompanionEntity server, AriaCompanionEntity replica) {
        List<SynchedEntityData.DataValue<?>> dirty = server.getEntityData().packDirty();
        if (dirty != null) {
            replica.getEntityData().assignValues(dirty);
        }
    }

    private static void recordCheck(List<String> failures, boolean condition, String message) {
        if (!condition) {
            failures.add(message);
        }
    }

    private static void finishTest(
            GameTestHelper helper,
            TestHarness h,
            AtomicBoolean finished,
            List<String> failures,
            String name) {
        if (!finished.compareAndSet(false, true)) {
            return;
        }
        try {
            if (!failures.isEmpty()) {
                helper.fail(name + " failed (" + failures.size() + "): " + String.join("; ", failures));
                return;
            }
            LOGGER.info("[ARIA_W3_COMBAT_GT] {} PASS", name);
            helper.succeed();
        } finally {
            h.cleanup();
        }
    }

    private static BlockPos chunkCenterBase(GameTestHelper helper, int yOffset) {
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        ChunkPos cp = new ChunkPos(origin);
        return new BlockPos(cp.getMinBlockX() + 8, origin.getY() + yOffset, cp.getMinBlockZ() + 8);
    }

    private static void positionPlayer(ServerPlayer player, double x, double y, double z) {
        player.setPos(x, y, z);
        player.setYRot(-90.0F);
        player.setYHeadRot(-90.0F);
        player.setXRot(0.0F);
        player.setOnGround(true);
    }

    private static void buildEnclosedRoofedArena(ServerLevel level, BlockPos center, int radiusXZ, int roofDy) {
        clearRegion(level, center, radiusXZ + 1, -1, roofDy + 1);
        for (int dx = -radiusXZ; dx <= radiusXZ; dx++) {
            for (int dz = -radiusXZ; dz <= radiusXZ; dz++) {
                level.setBlock(center.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), BLOCK_FLAGS);
                level.setBlock(center.offset(dx, roofDy, dz), Blocks.STONE.defaultBlockState(), BLOCK_FLAGS);
                if (Math.abs(dx) == radiusXZ || Math.abs(dz) == radiusXZ) {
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

    private static final class TestHarness {
        final ServerLevel level;
        final MinecraftServer server;
        final BlockPos base;
        final StubClientLevel clientLevel;
        final UUID ownerUuid;
        final RecordingFakePlayer owner;
        final RecordingClientPlayer clientOwner;
        final CompanionVoiceDispatcher dispatcher;
        final AriaBridgeService bridge;
        final List<Entity> spawnedEntities = new ArrayList<>();
        final List<UUID> trackedOwners = new ArrayList<>();
        final List<ResourceLocation> heardSounds = new CopyOnWriteArrayList<>();
        private final boolean prevEnabled;
        private final boolean prevMuted;
        private final boolean prevOwnerMuted;
        private final boolean prevSilentMode;
        private final Consumer<PlayLevelSoundEvent.AtPosition> soundListener;
        private final AtomicBoolean cleaned = new AtomicBoolean();

        TestHarness(GameTestHelper helper, String ownerName, boolean recordSounds) {
            this.level = helper.getLevel();
            this.server = level.getServer();
            this.base = chunkCenterBase(helper, 12);
            this.clientLevel = new StubClientLevel(level);
            this.owner = newServerPlayer(ownerName);
            this.ownerUuid = owner.getUUID();
            this.clientOwner = new RecordingClientPlayer(clientLevel, ownerUuid, ownerName);

            this.dispatcher = CompanionVoiceDispatcher.getDefault();
            this.bridge = McRegistrationHooks.getOrCreateBridgeService();
            this.prevEnabled = dispatcher.isVoiceCuesEnabled();
            this.prevMuted = dispatcher.isMuted();
            this.prevOwnerMuted = dispatcher.isOwnerMuted(ownerUuid);
            this.prevSilentMode = bridge.isSilentMode();
            dispatcher.setVoiceCuesEnabled(true);
            dispatcher.setMuted(false);
            dispatcher.setOwnerMuted(ownerUuid, false);
            bridge.setSilentMode(false);

            buildEnclosedRoofedArena(level, base, ARENA_RADIUS, ARENA_ROOF_DY);

            if (recordSounds) {
                this.soundListener = event -> {
                    if (event.getLevel() == level && event.getSound() != null
                            && event.getPosition().distanceToSqr(
                                    base.getX() + 0.5D, base.getY() + 1.0D, base.getZ() + 0.5D) < 225.0D) {
                        heardSounds.add(event.getSound().value().getLocation());
                    }
                };
                NeoForge.EVENT_BUS.addListener(PlayLevelSoundEvent.AtPosition.class, this.soundListener);
            } else {
                this.soundListener = null;
            }
        }

        RecordingFakePlayer newServerPlayer(String name) {
            UUID uuid = UUID.randomUUID();
            trackedOwners.add(uuid);
            RecordingFakePlayer player = new RecordingFakePlayer(level, new GameProfile(uuid, name));
            player.setGameMode(GameType.SURVIVAL);
            return player;
        }

        /**
         * Spawns directly (instead of {@code summonOrRecall}) so {@code isActivelyLookingAtOwner()}
         * starts {@code false} and tests can detect unwanted {@code triggerLookAtPlayer} calls.
         */
        AriaCompanionEntity spawnOwnedCompanion(
                ServerPlayer companionOwner,
                double x, double y, double z,
                AriaCompanionMode mode,
                PlanningCompanionId character) {
            AriaCompanionEntity companion = AriaEntities.ARIA_COMPANION.get().create(level);
            if (companion == null) {
                throw new IllegalStateException("Failed to create AriaCompanionEntity");
            }
            companion.moveTo(x, y, z, 0.0F, 0.0F);
            companion.setOwnerUuid(companionOwner.getUUID());
            companion.bindTestOwner(companionOwner);
            companion.setActiveCharacter(character);
            companion.setPersistenceRequired();
            companion.setCompanionMode(mode);
            companion.setMoodState(AriaCompanionEntity.MOOD_CALM);
            companion.triggerGesture(AriaCompanionEntity.GESTURE_NONE, 0);
            level.addFreshEntity(companion);
            spawnedEntities.add(companion);

            AriaWorldData worldData = AriaWorldData.get(server);
            worldData.setCompanionUuid(companionOwner.getUUID(), companion.getUUID());
            worldData.setCompanionMode(companionOwner.getUUID(), mode);
            worldData.setActiveCharacter(companionOwner.getUUID(), character);
            return companion;
        }

        Zombie spawnStationaryZombie(double x, double y, double z) {
            return spawnStationary(EntityType.ZOMBIE, x, y, z);
        }

        <T extends Mob> T spawnStationary(EntityType<T> type, double x, double y, double z) {
            T mob = type.create(level);
            if (mob == null) {
                throw new IllegalStateException("Failed to create " + type);
            }
            mob.moveTo(x, y, z, 0.0F, 0.0F);
            mob.setNoAi(true);
            mob.setNoGravity(true);
            level.addFreshEntity(mob);
            spawnedEntities.add(mob);
            return mob;
        }

        AriaCompanionEntity freshClientReplica(AriaCompanionEntity serverCompanion) {
            AriaCompanionEntity replica = new AriaCompanionEntity(AriaEntities.ARIA_COMPANION.get(), clientLevel);
            List<SynchedEntityData.DataValue<?>> nonDefault = serverCompanion.getEntityData().getNonDefaultValues();
            if (nonDefault != null) {
                replica.getEntityData().assignValues(nonDefault);
            }
            return replica;
        }

        boolean isSyncedBusy(AriaCompanionEntity serverCompanion) {
            return freshClientReplica(serverCompanion).isBusyInCombat();
        }

        void cleanup() {
            if (!cleaned.compareAndSet(false, true)) {
                return;
            }
            McRegistrationHooks.setDialogueOpenHandler(null);
            if (soundListener != null) {
                NeoForge.EVENT_BUS.unregister(soundListener);
            }
            dispatcher.setVoiceCuesEnabled(prevEnabled);
            dispatcher.setMuted(prevMuted);
            dispatcher.setOwnerMuted(ownerUuid, prevOwnerMuted);
            dispatcher.resetCooldowns();
            bridge.setSilentMode(prevSilentMode);

            AriaWorldData worldData = AriaWorldData.get(server);
            for (UUID uuid : trackedOwners) {
                AriaCompanionEntity.clearFakeOwnerBinding(server, uuid);
            }
            for (Entity entity : spawnedEntities) {
                if (!entity.isRemoved()) {
                    entity.discard();
                }
            }
            for (UUID uuid : trackedOwners) {
                for (ServerLevel lvl : server.getAllLevels()) {
                    List<AriaCompanionEntity> toDiscard = new ArrayList<>();
                    for (Entity entity : lvl.getAllEntities()) {
                        if (entity instanceof AriaCompanionEntity c && c.getOwnerUuid().map(uuid::equals).orElse(false)) {
                            toDiscard.add(c);
                        }
                    }
                    toDiscard.forEach(Entity::discard);
                }
                worldData.clearCompanionUuid(uuid);
            }
            clearRegion(level, base, ARENA_RADIUS + 1, -1, ARENA_ROOF_DY + 1);
        }
    }

    private record RecordedMessage(Component component, boolean actionBar) {}

    private static final class RecordingFakePlayer extends FakePlayer {
        final List<RecordedMessage> messages = new ArrayList<>();

        RecordingFakePlayer(ServerLevel level, GameProfile profile) {
            super(level, profile);
        }

        @Override
        public void displayClientMessage(Component chatComponent, boolean actionBar) {
            messages.add(new RecordedMessage(chatComponent, actionBar));
        }

        @Override
        public void sendSystemMessage(Component component) {
            messages.add(new RecordedMessage(component, false));
        }

        @Override
        public void sendSystemMessage(Component component, boolean bypassHiddenChat) {
            messages.add(new RecordedMessage(component, bypassHiddenChat));
        }
    }

    private static final class RecordingClientPlayer extends Player {
        final List<RecordedMessage> messages = new ArrayList<>();

        RecordingClientPlayer(Level level, UUID uuid, String name) {
            super(level, BlockPos.ZERO, 0.0F, new GameProfile(uuid, name));
        }

        @Override
        public boolean isSpectator() {
            return false;
        }

        @Override
        public boolean isCreative() {
            return false;
        }

        @Override
        public void displayClientMessage(Component chatComponent, boolean actionBar) {
            messages.add(new RecordedMessage(chatComponent, actionBar));
        }

        @Override
        public void sendSystemMessage(Component component) {
            messages.add(new RecordedMessage(component, false));
        }
    }

    private static final class StubClientLevel extends Level {
        private final RegistryAccess access;
        private final Scoreboard scoreboard = new Scoreboard();
        private final RecipeManager recipeManager;
        private final TickRateManager tickRateManager = new TickRateManager();
        private final ChunkSource chunkSource;
        private final LevelEntityGetter<Entity> entityGetter;

        StubClientLevel(ServerLevel backing) {
            super(
                    new StubWritableLevelData(),
                    backing.dimension(),
                    backing.registryAccess(),
                    backing.dimensionTypeRegistration(),
                    () -> InactiveProfiler.INSTANCE,
                    true,
                    false,
                    0L,
                    1000);
            this.access = backing.registryAccess();
            this.recipeManager = new RecipeManager(this.access);
            this.chunkSource = new ChunkSource() {
                private final LevelLightEngine lightEngine = new LevelLightEngine(this, false, false);

                @Override
                public ChunkAccess getChunk(int x, int z, ChunkStatus status, boolean load) {
                    return null;
                }

                @Override
                public boolean hasChunk(int x, int z) {
                    return true;
                }

                @Override
                public void tick(BooleanSupplier hasTimeLeft, boolean tickChunks) {}

                @Override
                public String gatherStats() {
                    return "stub-client";
                }

                @Override
                public int getLoadedChunksCount() {
                    return 0;
                }

                @Override
                public LevelLightEngine getLightEngine() {
                    return lightEngine;
                }

                @Override
                public Level getLevel() {
                    return StubClientLevel.this;
                }
            };
            this.entityGetter = new LevelEntityGetter<>() {
                @Override
                public Entity get(int id) {
                    return null;
                }

                @Override
                public Entity get(UUID uuid) {
                    return null;
                }

                @Override
                public Iterable<Entity> getAll() {
                    return List.of();
                }

                @Override
                public <U extends Entity> void get(
                        EntityTypeTest<Entity, U> test, AbortableIterationConsumer<U> consumer) {}

                @Override
                public void get(AABB box, Consumer<Entity> consumer) {}

                @Override
                public <U extends Entity> void get(
                        EntityTypeTest<Entity, U> test, AABB box, AbortableIterationConsumer<U> consumer) {}
            };
        }

        @Override
        public boolean isLoaded(BlockPos pos) {
            return true;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return Blocks.AIR.defaultBlockState();
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return Blocks.AIR.defaultBlockState().getFluidState();
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public boolean setBlock(BlockPos pos, BlockState state, int flags, int recursionLeft) {
            return false;
        }

        @Override
        public LevelChunk getChunkAt(BlockPos pos) {
            return new LevelChunk(this, new ChunkPos(pos));
        }

        @Override
        public void sendBlockUpdated(BlockPos pos, BlockState oldState, BlockState newState, int flags) {}

        @Override
        public void playSeededSound(
                Player player, double x, double y, double z, Holder<SoundEvent> sound,
                SoundSource source, float volume, float pitch, long seed) {}

        @Override
        public void playSeededSound(
                Player player, Entity entity, Holder<SoundEvent> sound,
                SoundSource source, float volume, float pitch, long seed) {}

        @Override
        public String gatherChunkSourceStats() {
            return "stub-client";
        }

        @Override
        public Entity getEntity(int id) {
            return null;
        }

        @Override
        public TickRateManager tickRateManager() {
            return tickRateManager;
        }

        @Override
        public MapItemSavedData getMapData(MapId mapId) {
            return null;
        }

        @Override
        public void setMapData(MapId mapId, MapItemSavedData mapData) {}

        @Override
        public MapId getFreeMapId() {
            return new MapId(0);
        }

        @Override
        public void destroyBlockProgress(int breakerId, BlockPos pos, int progress) {}

        @Override
        public Scoreboard getScoreboard() {
            return scoreboard;
        }

        @Override
        public RecipeManager getRecipeManager() {
            return recipeManager;
        }

        @Override
        protected LevelEntityGetter<Entity> getEntities() {
            return entityGetter;
        }

        @Override
        public PotionBrewing potionBrewing() {
            return PotionBrewing.EMPTY;
        }

        @Override
        public void setDayTimeFraction(float dayTimeFraction) {}

        @Override
        public float getDayTimeFraction() {
            return 0.0F;
        }

        @Override
        public float getDayTimePerTick() {
            return 1.0F;
        }

        @Override
        public void setDayTimePerTick(float dayTimePerTick) {}

        @Override
        public long nextSubTickCount() {
            return 0L;
        }

        @Override
        public LevelTickAccess<Block> getBlockTicks() {
            return BlackholeTickAccess.emptyLevelList();
        }

        @Override
        public LevelTickAccess<Fluid> getFluidTicks() {
            return BlackholeTickAccess.emptyLevelList();
        }

        @Override
        public DifficultyInstance getCurrentDifficultyAt(BlockPos pos) {
            return new DifficultyInstance(Difficulty.NORMAL, 0L, 0L, 0.0F);
        }

        @Override
        public MinecraftServer getServer() {
            return null;
        }

        @Override
        public ChunkSource getChunkSource() {
            return chunkSource;
        }

        @Override
        public void levelEvent(Player player, int type, BlockPos pos, int data) {}

        @Override
        public void gameEvent(Holder<GameEvent> event, Vec3 pos, GameEvent.Context context) {}

        @Override
        public List<? extends Player> players() {
            return List.of();
        }

        @Override
        public Holder<Biome> getUncachedNoiseBiome(int x, int y, int z) {
            return Holder.direct(null);
        }

        @Override
        public RegistryAccess registryAccess() {
            return access;
        }

        @Override
        public FeatureFlagSet enabledFeatures() {
            return FeatureFlags.VANILLA_SET;
        }

        @Override
        public float getShade(Direction direction, boolean shade) {
            return 1.0F;
        }

        @Override
        public BiomeManager getBiomeManager() {
            return new BiomeManager(this, 0L);
        }

        @Override
        public List<Entity> getEntities(Entity entity, AABB area, Predicate<? super Entity> predicate) {
            return List.of();
        }

        @Override
        public <T extends Entity> List<T> getEntities(
                EntityTypeTest<Entity, T> entityTypeTest, AABB area, Predicate<? super T> predicate) {
            return List.of();
        }
    }

    private static final class StubWritableLevelData implements WritableLevelData {
        private final GameRules gameRules = new GameRules();
        private BlockPos spawnPos = BlockPos.ZERO;
        private float spawnAngle = 0.0F;

        @Override
        public void setSpawn(BlockPos spawnPos, float spawnAngle) {
            this.spawnPos = spawnPos;
            this.spawnAngle = spawnAngle;
        }

        @Override
        public BlockPos getSpawnPos() {
            return spawnPos;
        }

        @Override
        public float getSpawnAngle() {
            return spawnAngle;
        }

        @Override
        public long getGameTime() {
            return 100L;
        }

        @Override
        public long getDayTime() {
            return 6000L;
        }

        @Override
        public boolean isThundering() {
            return false;
        }

        @Override
        public boolean isRaining() {
            return false;
        }

        @Override
        public void setRaining(boolean isRaining) {}

        @Override
        public boolean isHardcore() {
            return false;
        }

        @Override
        public GameRules getGameRules() {
            return gameRules;
        }

        @Override
        public Difficulty getDifficulty() {
            return Difficulty.NORMAL;
        }

        @Override
        public boolean isDifficultyLocked() {
            return false;
        }
    }
}
