package com.aria.companion.gametest;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.client.dialogue.DialogueViewState;
import com.aria.companion.client.dialogue.OverheadBubbleState;
import com.aria.companion.game.ActiveCompanionRegistry;
import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaCompanionMode;
import com.aria.companion.game.AriaEntities;
import com.aria.companion.game.AriaWorldData;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.game.SnapshotCapture;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.providers.CloudConfigManager;
import com.mojang.authlib.GameProfile;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.animal.Panda;
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.monster.ZombifiedPiglin;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.ThrownPotion;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Live headless NeoForge 1.21.1 GameTests covering Team G Wave 1 companion behavior:
 * 1) Hazard terrain rejection, safe rear-flank 40-tick zero-damage landing, and no unsafe slab/lava fallback;
 * 2) Unloaded-chunk non-force-load guard and open-ground East crosshair avoidance;
 * 3) Offline-owner regen freeze over 80 ticks and non-cloning surviving-companion relocation;
 * 4) Safe FOLLOW owner-defense combat, calm neutral/villager/ally immunity, and STAY no-pursuit;
 * 5) Owner direct/indirect friendly-fire & harmful splash/lingering potion protection, hostile 4.0F cap & bypass;
 * 6) Real /aria stay, /aria follow, /aria summon command honest feedback, negative phrase rejection, and 0 cloud HTTP calls.
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class AriaCompanionBehaviorGameTests {
    private static final Logger LOGGER = LoggerFactory.getLogger("aria_gametest.companion");
    private static final int BLOCK_FLAGS = 2;

    private AriaCompanionBehaviorGameTests() {}

    /**
     * Centers every test arena inside the GameTest structure's own guaranteed entity-ticking chunk
     * so no entity or landing cell ever crosses into a non-entity-ticking border chunk.
     */
    private static BlockPos chunkCenterBase(GameTestHelper helper, int yOffset) {
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        ChunkPos cp = new ChunkPos(origin);
        return new BlockPos(cp.getMinBlockX() + 8, origin.getY() + yOffset, cp.getMinBlockZ() + 8);
    }

    @GameTest(template = "empty", batch = "companion_g01", timeoutTicks = 240)
    public static void g01HazardTerrainRejectionSafeRearFlankAndNoUnsafeFallback(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = chunkCenterBase(helper, 12);
        BlockPos lavaBase = base.offset(0, 14, 0);
        BlockPos safeHome = base.offset(0, 26, 0);

        UUID hazardPlayerUuid = UUID.randomUUID();
        UUID slabNewPlayerUuid = UUID.randomUUID();
        UUID slabExistingPlayerUuid = UUID.randomUUID();
        ServerPlayer hazardPlayer = FakePlayerFactory.get(level, new GameProfile(hazardPlayerUuid, "AriaG01Hazard"));
        ServerPlayer slabNewPlayer = FakePlayerFactory.get(level, new GameProfile(slabNewPlayerUuid, "AriaG01SlabNew"));
        ServerPlayer slabExistingPlayer =
                FakePlayerFactory.get(level, new GameProfile(slabExistingPlayerUuid, "AriaG01SlabExisting"));

        clearRegion(level, base, 6, -2, 6);
        clearRegion(level, lavaBase, 5, -3, 5);
        clearRegion(level, safeHome, 3, -2, 4);

        List<String> failures = new ArrayList<>();

        // Part 1A: Probe all required hazard blocks via isSafeStandPos.
        BlockPos probeBase = base.offset(-5, 1, -5);
        checkHazardProbe(level, probeBase.offset(0, 0, 0), Blocks.MAGMA_BLOCK.defaultBlockState(), Blocks.AIR.defaultBlockState(), "MAGMA_BLOCK_FLOOR", failures);
        checkHazardProbe(level, probeBase.offset(1, 0, 0), Blocks.STONE.defaultBlockState(), Blocks.FIRE.defaultBlockState(), "FIRE_FEET", failures);
        checkHazardProbe(level, probeBase.offset(2, 0, 0), Blocks.SOUL_SOIL.defaultBlockState(), Blocks.SOUL_FIRE.defaultBlockState(), "SOUL_FIRE_FEET", failures);
        checkHazardProbe(level, probeBase.offset(3, 0, 0), Blocks.STONE.defaultBlockState(), Blocks.CAMPFIRE.defaultBlockState(), "CAMPFIRE_FEET", failures);
        checkHazardProbe(level, probeBase.offset(4, 0, 0), Blocks.CAMPFIRE.defaultBlockState(), Blocks.AIR.defaultBlockState(), "CAMPFIRE_FLOOR", failures);
        checkHazardProbe(level, probeBase.offset(5, 0, 0), Blocks.DIRT.defaultBlockState(), Blocks.WITHER_ROSE.defaultBlockState(), "WITHER_ROSE_FEET", failures);
        checkHazardProbe(level, probeBase.offset(6, 0, 0), Blocks.STONE.defaultBlockState(), Blocks.POWDER_SNOW.defaultBlockState(), "POWDER_SNOW_FEET", failures);
        checkHazardProbe(level, probeBase.offset(7, 0, 0), Blocks.SAND.defaultBlockState(), Blocks.CACTUS.defaultBlockState(), "CACTUS_FEET", failures);
        checkHazardProbe(level, probeBase.offset(8, 0, 0), Blocks.CACTUS.defaultBlockState(), Blocks.AIR.defaultBlockState(), "CACTUS_FLOOR", failures);
        checkHazardProbe(level, probeBase.offset(9, 0, 0), Blocks.DIRT.defaultBlockState(), Blocks.SWEET_BERRY_BUSH.defaultBlockState(), "SWEET_BERRY_BUSH_FEET", failures);

        // Sanity check: ordinary solid stone with air at feet and head must be accepted.
        BlockPos sanityPos = probeBase.offset(10, 0, 0);
        level.setBlock(sanityPos.below(), Blocks.STONE.defaultBlockState(), BLOCK_FLAGS);
        level.setBlock(sanityPos, Blocks.AIR.defaultBlockState(), BLOCK_FLAGS);
        level.setBlock(sanityPos.above(), Blocks.AIR.defaultBlockState(), BLOCK_FLAGS);
        if (!AriaCompanionEntity.isSafeStandPos(level, sanityPos)) {
            failures.add("SANITY_STONE_SAFE returned false");
        }

        // Part 1B: Hazard ring around player with ONLY ONE safe rear-flank cell (-1, 0, -2).
        clearRegion(level, base, 6, -2, 6);
        BlockPos playerPos = base.offset(0, 1, 0);
        BlockPos onlySafeCell = playerPos.offset(-1, 0, -2);
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                BlockPos floorPos = base.offset(dx, 0, dz);
                if ((dx == 0 && dz == 0) || (dx == -1 && dz == -2)) {
                    level.setBlock(floorPos, Blocks.STONE.defaultBlockState(), BLOCK_FLAGS);
                } else {
                    level.setBlock(floorPos, Blocks.MAGMA_BLOCK.defaultBlockState(), BLOCK_FLAGS);
                    if (dx > 0) {
                        level.setBlock(floorPos.above(), Blocks.FIRE.defaultBlockState(), BLOCK_FLAGS);
                    }
                }
            }
        }

        AriaWorldData.get(server).setCompanionMode(hazardPlayerUuid, AriaCompanionMode.STAY);
        positionPlayer(hazardPlayer, playerPos.getX() + 0.5D, playerPos.getY(), playerPos.getZ() + 0.5D, -90.0F, 0.0F);
        AriaCompanionEntity.SummonResult rearFlankResult = AriaCompanionEntity.summonOrRecall(hazardPlayer);
        AriaCompanionEntity rearFlankCompanion = rearFlankResult.companion();
        if (!rearFlankResult.safeSpotFound() || rearFlankCompanion == null) {
            failures.add("summonOrRecall failed despite safe rear-flank cell at " + onlySafeCell);
        } else if (!rearFlankCompanion.blockPosition().equals(onlySafeCell)) {
            failures.add("summonOrRecall landed at " + rearFlankCompanion.blockPosition()
                    + " instead of only safe cell " + onlySafeCell);
        }

        // Part 1C: 1x1 bottom slab suspended over lava -> refuse unsafe fallback to player.position().
        buildOneByOneBottomSlabOverLava(level, lavaBase);
        buildFlatStonePlatform(level, safeHome, 1);

        positionPlayer(slabNewPlayer, lavaBase.getX() + 0.5D, lavaBase.getY() + 0.5D, lavaBase.getZ() + 0.5D, -90.0F, 0.0F);
        AriaCompanionEntity.SummonResult newSlabResult = AriaCompanionEntity.summonOrRecall(slabNewPlayer);
        if (newSlabResult.safeSpotFound()
                || newSlabResult.newlySpawned()
                || newSlabResult.companion() != null
                || AriaCompanionEntity.findOrDeduplicateCompanion(server, slabNewPlayerUuid).isPresent()) {
            failures.add("Unsafe 1x1 slab over lava force-spawned a new companion: " + newSlabResult);
        }

        AriaWorldData.get(server).setCompanionMode(slabExistingPlayerUuid, AriaCompanionMode.STAY);
        positionPlayer(slabExistingPlayer, safeHome.getX() + 0.5D, safeHome.getY() + 1.0D, safeHome.getZ() + 0.5D, -90.0F, 0.0F);
        AriaCompanionEntity.SummonResult initialSafe = AriaCompanionEntity.summonOrRecall(slabExistingPlayer);
        if (!initialSafe.safeSpotFound() || initialSafe.companion() == null) {
            failures.add("Initial safe summon on safeHome failed");
        } else {
            AriaCompanionEntity existingCompanion = initialSafe.companion();
            Vec3 priorSafePos = existingCompanion.position();
            positionPlayer(slabExistingPlayer, lavaBase.getX() + 0.5D, lavaBase.getY() + 0.5D, lavaBase.getZ() + 0.5D, -90.0F, 0.0F);
            AriaCompanionEntity.SummonResult recallOnLava = AriaCompanionEntity.summonOrRecall(slabExistingPlayer);
            if (recallOnLava.safeSpotFound()) {
                failures.add("Recall from 1x1 bottom slab over lava falsely reported safeSpotFound=true");
            }
            if (existingCompanion.position().distanceTo(priorSafePos) > 0.25D) {
                failures.add("Existing safe companion moved into danger from " + priorSafePos + " to " + existingCompanion.position());
            }
        }

        if (!failures.isEmpty()) {
            discardCompanionsFor(server, hazardPlayerUuid);
            discardCompanionsFor(server, slabNewPlayerUuid);
            discardCompanionsFor(server, slabExistingPlayerUuid);
            clearRegion(level, base, 6, -2, 6);
            clearRegion(level, lavaBase, 5, -3, 5);
            clearRegion(level, safeHome, 3, -2, 4);
            helper.fail("g01 failed: " + String.join("; ", failures));
            return;
        }

        float initialHealth = rearFlankCompanion.getHealth();
        helper.runAfterDelay(40, () -> {
            try {
                helper.assertTrue(rearFlankCompanion.tickCount >= 35,
                        "Expected rear-flank companion to actively tick for ~40 ticks, got " + rearFlankCompanion.tickCount);
                helper.assertTrue(rearFlankCompanion.isAlive(), "Companion must remain alive after 40 ticks on safe rear-flank cell");
                helper.assertTrue(
                        rearFlankCompanion.getHealth() >= initialHealth,
                        "Companion took damage on safe cell: before=" + initialHealth + ", after=" + rearFlankCompanion.getHealth());
                helper.assertTrue(
                        rearFlankCompanion.blockPosition().equals(onlySafeCell),
                        "Companion moved off safe cell " + onlySafeCell + " to " + rearFlankCompanion.blockPosition());
                LOGGER.info("[ARIA_COMPANION_GT] g01 PASS: hazards rejected, 0 damage over {} ticks, slab/lava fallback refused",
                        rearFlankCompanion.tickCount);
                helper.succeed();
            } finally {
                discardCompanionsFor(server, hazardPlayerUuid);
                discardCompanionsFor(server, slabNewPlayerUuid);
                discardCompanionsFor(server, slabExistingPlayerUuid);
                clearRegion(level, base, 6, -2, 6);
                clearRegion(level, lavaBase, 5, -3, 5);
                clearRegion(level, safeHome, 3, -2, 4);
            }
        });
    }

    @GameTest(template = "empty", batch = "companion_g02", timeoutTicks = 200)
    public static void g02UnloadedChunkNoForceLoadAndEastCrosshairAvoidance(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        BlockPos base = chunkCenterBase(helper, 12);
        UUID playerUuid = UUID.randomUUID();
        ServerPlayer player = FakePlayerFactory.get(level, new GameProfile(playerUuid, "AriaG02EastUnloaded"));

        try {
            // Part 2A: Unloaded chunk must return false without force-loading.
            BlockPos farUnloaded = origin.offset(4096, 0, 4096);
            helper.assertTrue(!level.isLoaded(farUnloaded), "Precondition failed: far position must start unloaded: " + farUnloaded);

            boolean safe = AriaCompanionEntity.isSafeStandPos(level, farUnloaded);
            boolean loadedAfter = level.isLoaded(farUnloaded);
            helper.assertTrue(!safe && !loadedAfter,
                    "isSafeStandPos must return false without force-loading: safe=" + safe + ", loadedAfter=" + loadedAfter);

            BlockPos belowWorld = new BlockPos(origin.getX(), level.getMinBuildHeight() - 10, origin.getZ());
            BlockPos aboveWorld = new BlockPos(origin.getX(), level.getMaxBuildHeight() + 10, origin.getZ());
            helper.assertTrue(!AriaCompanionEntity.isSafeStandPos(level, belowWorld), "Below minBuildHeight must be unsafe");
            helper.assertTrue(!AriaCompanionEntity.isSafeStandPos(level, aboveWorld), "Above maxBuildHeight must be unsafe");

            // Part 2B: Open flat ground facing East avoids {+2,0}/{+1,0} crosshair center.
            clearRegion(level, base, 5, -1, 5);
            buildFlatStonePlatform(level, base, 4);

            BlockPos playerStand = base.above();
            positionPlayer(player, playerStand.getX() + 0.5D, playerStand.getY(), playerStand.getZ() + 0.5D, -90.0F, 0.0F);

            Vec3 look = player.getLookAngle();
            helper.assertTrue(look.x > 0.99D && Math.abs(look.z) < 0.01D, "Expected due-East look (+1,0,0), got " + look);

            Optional<Vec3> safePosOpt = AriaCompanionEntity.findSafePositionNearSafe(level, player);
            helper.assertTrue(safePosOpt.isPresent(), "Expected safe landing position on open 9x9 stone platform");
            BlockPos chosenBlock = BlockPos.containing(safePosOpt.get());
            int dx = chosenBlock.getX() - playerStand.getX();
            int dz = chosenBlock.getZ() - playerStand.getZ();
            helper.assertTrue(AriaCompanionEntity.isSafeStandPos(level, chosenBlock), "Chosen position must satisfy isSafeStandPos");
            helper.assertTrue(!(dx == 2 && dz == 0) && !(dx == 1 && dz == 0),
                    "Open flat ground landing must avoid East crosshair {+2,0}/{+1,0}, got {" + dx + "," + dz + "}");
            helper.assertTrue(dx <= 0, "Expected flank/rear-flank landing (dx <= 0 facing East), got {" + dx + "," + dz + "}");

            AriaCompanionEntity.SummonResult summon = AriaCompanionEntity.summonOrRecall(player);
            helper.assertTrue(summon.safeSpotFound() && summon.companion() != null, "Expected summonOrRecall to succeed");
            BlockPos actualBlock = summon.companion().blockPosition();
            int actualDx = actualBlock.getX() - playerStand.getX();
            int actualDz = actualBlock.getZ() - playerStand.getZ();
            helper.assertTrue(!(actualDx == 2 && actualDz == 0) && !(actualDx == 1 && actualDz == 0),
                    "summonOrRecall landed in East crosshair {" + actualDx + "," + actualDz + "}");
            helper.assertTrue(actualDx > 0 && actualDz != 0,
                    "summonOrRecall must prefer front-flank, got {" + actualDx + "," + actualDz + "}");

            LOGGER.info("[ARIA_COMPANION_GT] g02 PASS: unloaded chunk stayed unloaded, East landing at offset={{ {}, {} }}",
                    actualDx, actualDz);
            helper.succeed();
        } finally {
            discardCompanionsFor(server, playerUuid);
            clearRegion(level, base, 5, -1, 5);
        }
    }

    @GameTest(template = "empty", batch = "companion_g03", timeoutTicks = 240)
    public static void g03OfflineOwnerRegenFreezeAndNoCloneRelocation(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos baseA = chunkCenterBase(helper, 12);
        BlockPos baseB = baseA.offset(0, 12, 0);

        UUID absentUuid = UUID.randomUUID();
        UUID relocateUuid = UUID.randomUUID();
        UUID offlineOwnerUuid = UUID.randomUUID();
        ServerPlayer absentPlayer = FakePlayerFactory.get(level, new GameProfile(absentUuid, "AriaG03Absent"));
        ServerPlayer relocatePlayer = FakePlayerFactory.get(level, new GameProfile(relocateUuid, "AriaG03Relocate"));

        clearRegion(level, baseA, 4, -1, 5);
        clearRegion(level, baseB, 4, -1, 5);
        buildFlatStonePlatform(level, baseA, 3);
        buildFlatStonePlatform(level, baseB, 3);

        // Part 3A: relocateSurvivingCompanion must NOT clone/create an entity when no surviving companion exists.
        positionPlayer(absentPlayer, baseA.getX() + 0.5D, baseA.getY() + 1.0D, baseA.getZ() + 0.5D, -90.0F, 0.0F);
        AriaCompanionEntity.SummonResult absentRelocate = AriaCompanionEntity.relocateSurvivingCompanion(absentPlayer);
        helper.assertTrue(
                absentRelocate.companion() == null && !absentRelocate.newlySpawned() && !absentRelocate.safeSpotFound(),
                "relocateSurvivingCompanion must not create an entity when absent: " + absentRelocate);
        helper.assertTrue(
                AriaCompanionEntity.findOrDeduplicateCompanion(server, absentUuid).isEmpty(),
                "No companion should exist for absent player after relocateSurvivingCompanion");

        // Part 3B: relocateSurvivingCompanion relocates damaged surviving companion preserving UUID, HP, and mode.
        AriaWorldData.get(server).setCompanionMode(relocateUuid, AriaCompanionMode.FOLLOW);
        positionPlayer(relocatePlayer, baseA.getX() + 0.5D, baseA.getY() + 1.0D, baseA.getZ() + 0.5D, -90.0F, 0.0F);
        AriaCompanionEntity.SummonResult summoned = AriaCompanionEntity.summonOrRecall(relocatePlayer);
        helper.assertTrue(summoned.safeSpotFound() && summoned.companion() != null, "Initial summon for relocatePlayer failed");
        AriaCompanionEntity damagedCompanion = summoned.companion();
        UUID originalUuid = damagedCompanion.getUUID();
        damagedCompanion.setHealth(24.0F);

        positionPlayer(relocatePlayer, baseB.getX() + 0.5D, baseB.getY() + 1.0D, baseB.getZ() + 0.5D, -90.0F, 0.0F);
        AriaCompanionEntity.SummonResult relocated = AriaCompanionEntity.relocateSurvivingCompanion(relocatePlayer);
        helper.assertTrue(
                relocated.safeSpotFound() && !relocated.newlySpawned() && relocated.companion() != null,
                "Expected surviving companion relocation to succeed without spawning new entity: " + relocated);
        helper.assertTrue(
                originalUuid.equals(relocated.companion().getUUID()),
                "Relocation must preserve original UUID " + originalUuid + ", got " + relocated.companion().getUUID());
        helper.assertTrue(
                Math.abs(relocated.companion().getHealth() - 24.0F) < 0.05F,
                "Relocation must preserve damaged HP 24.0F, got " + relocated.companion().getHealth());
        helper.assertTrue(
                relocated.companion().getCompanionMode() == AriaCompanionMode.FOLLOW,
                "Relocation must preserve FOLLOW mode");
        helper.assertTrue(
                relocated.companion().position().distanceTo(relocatePlayer.position()) <= 4.5D,
                "Relocated companion did not arrive near baseB: dist="
                        + relocated.companion().position().distanceTo(relocatePlayer.position()));
        helper.assertTrue(countCompanionsFor(server, relocateUuid) == 1, "Relocation must leave exactly 1 companion (no clone)");

        // Clear fake owner binding simulates logout and immediately clears resolveOnlineOwner().
        AriaCompanionEntity.clearFakeOwnerBinding(server, relocateUuid);
        helper.assertTrue(
                relocated.companion().resolveOnlineOwner() == null,
                "clearFakeOwnerBinding must make resolveOnlineOwner() return null");

        // Part 3C: Offline owner UUID -> resolveOnlineOwner() == null -> 0 passive regen over 80 ticks.
        AriaCompanionEntity offlineCompanion = AriaEntities.ARIA_COMPANION.get().create(level);
        helper.assertTrue(offlineCompanion != null, "Failed to create offline companion");
        offlineCompanion.moveTo(baseA.getX() + 0.5D, baseA.getY() + 1.0D, baseA.getZ() + 0.5D, 0.0F, 0.0F);
        offlineCompanion.setOwnerUuid(offlineOwnerUuid);
        offlineCompanion.setCompanionMode(AriaCompanionMode.STAY);
        offlineCompanion.setHealth(20.0F);
        level.addFreshEntity(offlineCompanion);
        AriaWorldData.get(server).setCompanionUuid(offlineOwnerUuid, offlineCompanion.getUUID());

        helper.assertTrue(
                offlineCompanion.resolveOnlineOwner() == null,
                "Companion owned by offline UUID must have resolveOnlineOwner() == null");
        float startHp = offlineCompanion.getHealth();

        helper.runAfterDelay(80, () -> {
            try {
                helper.assertTrue(
                        offlineCompanion.tickCount >= 75,
                        "Expected offline companion to genuinely tick ~80 ticks, got " + offlineCompanion.tickCount);
                helper.assertTrue(offlineCompanion.isAlive(), "Offline companion must stay alive on safe platform");
                helper.assertTrue(
                        offlineCompanion.resolveOnlineOwner() == null,
                        "Offline owner must still resolve to null after 80 ticks");
                helper.assertTrue(
                        Math.abs(offlineCompanion.getHealth() - startHp) < 0.001F,
                        "Offline companion must regenerate 0 HP over 80 ticks: start=" + startHp
                                + ", after=" + offlineCompanion.getHealth());
                LOGGER.info("[ARIA_COMPANION_GT] g03 PASS: 0 HP regen over {}t offline, no-clone relocation preserved UUID & HP",
                        offlineCompanion.tickCount);
                helper.succeed();
            } finally {
                discardCompanionsFor(server, absentUuid);
                discardCompanionsFor(server, relocateUuid);
                discardCompanionsFor(server, offlineOwnerUuid);
                clearRegion(level, baseA, 4, -1, 5);
                clearRegion(level, baseB, 4, -1, 5);
            }
        });
    }

    @GameTest(template = "empty", batch = "companion_g04", timeoutTicks = 360)
    public static void g04SafeOwnerDefenseCombatCalmNeutralAllyImmunityAndStayNoPursuit(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = chunkCenterBase(helper, 12);
        UUID ownerUuid = UUID.randomUUID();
        RecordingFakePlayer owner = new RecordingFakePlayer(level, new GameProfile(ownerUuid, "AriaG04CombatOwner"));
        owner.setGameMode(GameType.SURVIVAL);

        List<Entity> spawnedEntities = new ArrayList<>();
        buildEnclosedRoofedArena(level, base, 6, 5);

        BlockPos ownerStand = base.offset(0, 1, 0);
        positionPlayer(owner, ownerStand.getX() + 0.5D, ownerStand.getY(), ownerStand.getZ() + 0.5D, -90.0F, 0.0F);
        AriaWorldData.get(server).setCompanionMode(ownerUuid, AriaCompanionMode.FOLLOW);
        AriaCompanionEntity.SummonResult summon = AriaCompanionEntity.summonOrRecall(owner);
        helper.assertTrue(summon.safeSpotFound() && summon.companion() != null, "Failed to summon combat companion");
        AriaCompanionEntity companion = summon.companion();
        helper.assertTrue(AriaCompanionEntity.applyAction(owner, AllowedActionType.FOLLOW), "applyAction(FOLLOW) failed");
        helper.assertTrue(companion.resolveOnlineOwner() == owner, "Expected FakePlayer owner binding to resolve");

        // Phase 4A: Calm Wolf, IronGolem, ZombifiedPiglin, Villager, and tamed Wolf near FOLLOW companion.
        // Place IronGolem (-4,-4) and calm ZombifiedPiglin (+4,+4) 11.3 blocks apart (both ~5.6 blocks from owner/Aria)
        // so the golem cannot cross to hit the piglin during the 25-tick neutral observation window.
        Wolf calmWolf = EntityType.WOLF.create(level);
        IronGolem ironGolem = EntityType.IRON_GOLEM.create(level);
        ZombifiedPiglin calmPiglin = EntityType.ZOMBIFIED_PIGLIN.create(level);
        Villager villager = EntityType.VILLAGER.create(level);
        Wolf tamedWolf = EntityType.WOLF.create(level);
        helper.assertTrue(
                calmWolf != null && ironGolem != null && calmPiglin != null && villager != null && tamedWolf != null,
                "Failed to instantiate neutral/ally test entities");

        calmWolf.moveTo(base.getX() - 3.5D, base.getY() + 1.0D, base.getZ() + 3.5D, 0.0F, 0.0F);
        calmWolf.setRemainingPersistentAngerTime(0);
        calmWolf.setTarget(null);

        ironGolem.moveTo(base.getX() - 4.0D, base.getY() + 1.0D, base.getZ() - 4.0D, 0.0F, 0.0F);
        ironGolem.setPlayerCreated(true);
        ironGolem.setRemainingPersistentAngerTime(0);
        ironGolem.setTarget(null);

        calmPiglin.moveTo(base.getX() + 4.0D, base.getY() + 1.0D, base.getZ() + 4.0D, 0.0F, 0.0F);
        calmPiglin.setRemainingPersistentAngerTime(0);
        calmPiglin.setTarget(null);

        villager.moveTo(base.getX() + 3.5D, base.getY() + 1.0D, base.getZ() - 3.5D, 0.0F, 0.0F);

        tamedWolf.moveTo(base.getX() - 1.5D, base.getY() + 1.0D, base.getZ() + 3.5D, 0.0F, 0.0F);
        tamedWolf.setTame(true, false);
        tamedWolf.setOwnerUUID(ownerUuid);

        level.addFreshEntity(calmWolf);
        level.addFreshEntity(ironGolem);
        level.addFreshEntity(calmPiglin);
        level.addFreshEntity(villager);
        level.addFreshEntity(tamedWolf);
        spawnedEntities.addAll(List.of(calmWolf, ironGolem, calmPiglin, villager, tamedWolf));

        float wolfInitHp = calmWolf.getHealth();
        float golemInitHp = ironGolem.getHealth();
        float piglinInitHp = calmPiglin.getHealth();
        float villagerInitHp = villager.getHealth();
        float tamedWolfInitHp = tamedWolf.getHealth();

        // Direct guard verification: doHurtTarget and isProtectedFromAttack reject owner, neutrals, villager, allies.
        for (Entity protectedEntity : List.of(owner, calmWolf, ironGolem, calmPiglin, villager, tamedWolf)) {
            helper.assertTrue(
                    companion.isProtectedFromAttack(protectedEntity, owner),
                    "Entity must be protected from attack: " + protectedEntity.getType());
            helper.assertTrue(
                    !companion.doHurtTarget(protectedEntity),
                    "doHurtTarget must return false for protected entity: " + protectedEntity.getType());
        }

        Runnable cleanupAll = () -> {
            for (Entity e : spawnedEntities) {
                if (e != null && !e.isRemoved()) {
                    e.discard();
                }
            }
            discardCompanionsFor(server, ownerUuid);
            clearRegion(level, base, 7, -1, 6);
        };

        helper.runAfterDelay(25, () -> {
            try {
                helper.assertTrue(
                        companion.tickCount >= 20,
                        "Expected FOLLOW companion to actively tick during Phase 4A, got " + companion.tickCount);
                helper.assertTrue(
                        companion.getTarget() == null,
                        "FOLLOW companion must ignore calm neutrals/villagers, got target=" + companion.getTarget());
                helper.assertTrue(calmWolf.isAlive() && calmWolf.getHealth() >= wolfInitHp, "Calm wolf took damage");
                helper.assertTrue(ironGolem.isAlive() && ironGolem.getHealth() >= golemInitHp, "Iron golem took damage");
                helper.assertTrue(calmPiglin.isAlive() && calmPiglin.getHealth() >= piglinInitHp, "Calm ZombifiedPiglin took damage");
                helper.assertTrue(villager.isAlive() && villager.getHealth() >= villagerInitHp, "Villager took damage");
                helper.assertTrue(tamedWolf.isAlive() && tamedWolf.getHealth() >= tamedWolfInitHp, "Tamed wolf took damage");

                // Remove IronGolem, Villager, and TamedWolf before spawning Zombie so only Aria can damage the Zombie;
                // keep calmWolf and calmPiglin alive inside the arena throughout live combat!
                ironGolem.discard();
                villager.discard();
                tamedWolf.discard();

                // Phase 4B: Hostile Zombie targets owner inside roofed arena -> FOLLOW companion locks on and damages/kills it.
                Zombie hostileZombie = EntityType.ZOMBIE.create(level);
                helper.assertTrue(hostileZombie != null, "Failed to create hostile Zombie");
                hostileZombie.moveTo(base.getX() + 3.5D, base.getY() + 1.0D, base.getZ() + 0.5D, 0.0F, 0.0F);
                hostileZombie.setTarget(owner);
                level.addFreshEntity(hostileZombie);
                spawnedEntities.add(hostileZombie);

                float zombieInitHp = hostileZombie.getHealth();
                AtomicBoolean observedTargetLock = new AtomicBoolean(false);

                helper.runAfterDelay(20, () -> {
                    if (companion.getTarget() == hostileZombie
                            || !hostileZombie.isAlive()
                            || hostileZombie.getHealth() < zombieInitHp) {
                        observedTargetLock.set(true);
                    }
                });

                helper.runAfterDelay(110, () -> {
                    try {
                        boolean damagedOrKilled = !hostileZombie.isAlive()
                                || hostileZombie.getHealth() <= zombieInitHp - 4.0F;
                        helper.assertTrue(
                                observedTargetLock.get() || damagedOrKilled,
                                "FOLLOW companion did not lock onto hostile Zombie targeting owner"
                                        + " (compTarget=" + companion.getTarget()
                                        + ", zombieTarget=" + hostileZombie.getTarget()
                                        + ", zombieAlive=" + hostileZombie.isAlive()
                                        + ", zombieHp=" + hostileZombie.getHealth()
                                        + ", compTick=" + companion.tickCount
                                        + ", zombieTick=" + hostileZombie.tickCount + ")");
                        helper.assertTrue(
                                damagedOrKilled,
                                "FOLLOW companion failed to damage/kill hostile Zombie: alive=" + hostileZombie.isAlive()
                                        + ", hp=" + hostileZombie.getHealth() + "/" + zombieInitHp);
                        helper.assertTrue(
                                calmWolf.isAlive() && calmWolf.getHealth() >= wolfInitHp,
                                "Calm wolf was harmed during combat");
                        helper.assertTrue(
                                calmPiglin.isAlive() && calmPiglin.getHealth() >= piglinInitHp,
                                "Calm ZombifiedPiglin was harmed during combat");

                        // Phase 4C: STAY pauses target acquisition & pursuit and holds position.
                        if (hostileZombie.isAlive()) {
                            hostileZombie.discard();
                        }
                        if (!calmWolf.isRemoved()) {
                            calmWolf.discard();
                        }
                        if (!calmPiglin.isRemoved()) {
                            calmPiglin.discard();
                        }
                        companion.teleportTo(base.getX() - 3.5D, base.getY() + 1.0D, base.getZ() + 0.5D);
                        helper.assertTrue(AriaCompanionEntity.applyAction(owner, AllowedActionType.STAY), "applyAction(STAY) failed");
                        Vec3 stayAnchor = companion.position();

                        positionPlayer(owner, base.getX() + 4.5D, base.getY() + 1.0D, base.getZ() + 0.5D, 90.0F, 0.0F);
                        Zombie stayZombie = EntityType.ZOMBIE.create(level);
                        helper.assertTrue(stayZombie != null, "Failed to create STAY test Zombie");
                        stayZombie.moveTo(base.getX() + 1.5D, base.getY() + 1.0D, base.getZ() + 0.5D, 0.0F, 0.0F);
                        stayZombie.setTarget(owner);
                        level.addFreshEntity(stayZombie);
                        spawnedEntities.add(stayZombie);
                        float stayZombieInitHp = stayZombie.getHealth();

                        // Direct setTarget during STAY must be rejected immediately.
                        companion.setTarget(stayZombie);
                        helper.assertTrue(companion.getTarget() == null, "STAY mode must reject setTarget");

                        helper.runAfterDelay(40, () -> {
                            try {
                                double stayDrift = companion.position().distanceTo(stayAnchor);
                                helper.assertTrue(
                                        companion.getCompanionMode() == AriaCompanionMode.STAY,
                                        "Expected companion to remain in STAY mode");
                                helper.assertTrue(
                                        companion.getTarget() == null,
                                        "STAY companion must not acquire combat target, got " + companion.getTarget());
                                helper.assertTrue(
                                        stayDrift < 0.75D,
                                        "STAY companion chased away from anchor: drift=" + stayDrift);
                                helper.assertTrue(
                                        stayZombie.isAlive() && stayZombie.getHealth() >= stayZombieInitHp,
                                        "STAY companion must not damage nearby zombie while staying");
                                LOGGER.info("[ARIA_COMPANION_GT] g04 PASS: FOLLOW defended owner against Zombie (alive={}, hp={}), neutrals/villager untouched, STAY held pos (drift={})",
                                        hostileZombie.isAlive(), hostileZombie.getHealth(), stayDrift);
                                helper.succeed();
                            } finally {
                                cleanupAll.run();
                            }
                        });
                    } catch (Throwable ex) {
                        cleanupAll.run();
                        throw ex;
                    }
                });
            } catch (Throwable ex) {
                cleanupAll.run();
                throw ex;
            }
        });
    }

    @GameTest(template = "empty", batch = "companion_g05", timeoutTicks = 240)
    public static void g05FriendlyFireAndOwnerPotionProtectionWithHostileCapAndBypass(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = chunkCenterBase(helper, 12);
        UUID ownerUuid = UUID.randomUUID();
        RecordingFakePlayer owner = new RecordingFakePlayer(level, new GameProfile(ownerUuid, "AriaG05FFOwner"));
        owner.setGameMode(GameType.SURVIVAL);

        List<Entity> spawnedEntities = new ArrayList<>();
        buildEnclosedRoofedArena(level, base, 4, 5);
        positionPlayer(owner, base.getX() + 0.5D, base.getY() + 1.0D, base.getZ() + 0.5D, -90.0F, 0.0F);
        AriaWorldData.get(server).setCompanionMode(ownerUuid, AriaCompanionMode.STAY);
        AriaCompanionEntity.SummonResult summon = AriaCompanionEntity.summonOrRecall(owner);
        helper.assertTrue(summon.safeSpotFound() && summon.companion() != null, "Failed to summon g05 companion");
        AriaCompanionEntity companion = summon.companion();
        companion.teleportTo(base.getX() + 0.5D, base.getY() + 1.0D, base.getZ() + 2.5D);
        companion.setHealth(companion.getMaxHealth());

        Runnable cleanupAll = () -> {
            for (Entity e : spawnedEntities) {
                if (e != null && !e.isRemoved()) {
                    e.discard();
                }
            }
            discardCompanionsFor(server, ownerUuid);
            clearRegion(level, base, 5, -1, 6);
        };

        try {
            float fullHp = companion.getHealth();

            // 1. Direct owner melee (playerAttack) -> 0 damage.
            boolean meleeHurt = companion.hurt(level.damageSources().playerAttack(owner), 8.0F);
            helper.assertTrue(!meleeHurt && companion.getHealth() == fullHp,
                    "Direct playerAttack from owner must deal 0 damage");

            // 2. Owner-attributed Arrow (both causingEntity=owner and directEntity-only tracing) -> 0 damage.
            Arrow ownerArrow = new Arrow(EntityType.ARROW, level);
            ownerArrow.setOwner(owner);
            boolean arrowHurt = companion.hurt(level.damageSources().arrow(ownerArrow, owner), 8.0F);
            boolean arrowDirectOnlyHurt = companion.hurt(level.damageSources().arrow(ownerArrow, null), 8.0F);
            helper.assertTrue(!arrowHurt && !arrowDirectOnlyHurt && companion.getHealth() == fullHp,
                    "Owner-attributed Arrow must deal 0 damage");

            // 3. Beneficial owner effect AND hostile-mob harmful effect must remain functional.
            boolean speedApplied = companion.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 60, 0), owner);
            helper.assertTrue(speedApplied && companion.hasEffect(MobEffects.MOVEMENT_SPEED),
                    "Beneficial effect from owner must still apply");
            companion.removeEffect(MobEffects.MOVEMENT_SPEED);

            Zombie hostileSource = EntityType.ZOMBIE.create(level);
            helper.assertTrue(hostileSource != null, "Failed to create hostile source zombie");
            boolean hostileWeaknessApplied =
                    companion.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 40, 0), hostileSource);
            helper.assertTrue(hostileWeaknessApplied && companion.hasEffect(MobEffects.WEAKNESS),
                    "Harmful effect from hostile mob must still apply");
            companion.removeEffect(MobEffects.WEAKNESS);

            // 4. Live owner-attributed splash ThrownPotion (POISON & HARMING) + lingering AreaEffectCloud (POISON & WITHER).
            ThrownPotion poisonSplash = new ThrownPotion(level, owner);
            poisonSplash.setItem(PotionContents.createItemStack(Items.SPLASH_POTION, Potions.POISON));
            poisonSplash.setPos(companion.getX(), companion.getY() + 0.9D, companion.getZ());
            poisonSplash.setDeltaMovement(0.0D, -0.8D, 0.0D);
            level.addFreshEntity(poisonSplash);
            spawnedEntities.add(poisonSplash);

            ThrownPotion harmingSplash = new ThrownPotion(level, owner);
            harmingSplash.setItem(PotionContents.createItemStack(Items.SPLASH_POTION, Potions.HARMING));
            harmingSplash.setPos(companion.getX(), companion.getY() + 1.1D, companion.getZ());
            harmingSplash.setDeltaMovement(0.0D, -0.8D, 0.0D);
            level.addFreshEntity(harmingSplash);
            spawnedEntities.add(harmingSplash);

            AreaEffectCloud ownerCloud = new AreaEffectCloud(level, companion.getX(), companion.getY(), companion.getZ());
            ownerCloud.setOwner(owner);
            ownerCloud.setRadius(3.0F);
            ownerCloud.setDuration(100);
            ownerCloud.setWaitTime(0);
            ownerCloud.addEffect(new MobEffectInstance(MobEffects.POISON, 200, 1));
            ownerCloud.addEffect(new MobEffectInstance(MobEffects.WITHER, 200, 0));
            level.addFreshEntity(ownerCloud);
            spawnedEntities.add(ownerCloud);

            helper.runAfterDelay(25, () -> {
                try {
                    helper.assertTrue(!poisonSplash.isAlive(), "Expected owner POISON splash potion to impact and shatter");
                    helper.assertTrue(!harmingSplash.isAlive(), "Expected owner HARMING splash potion to impact and shatter");
                    helper.assertTrue(ownerCloud.tickCount >= 10, "Expected owner AreaEffectCloud to tick over companion");
                    helper.assertTrue(!companion.hasEffect(MobEffects.POISON), "Owner POISON splash/cloud must be blocked");
                    helper.assertTrue(!companion.hasEffect(MobEffects.WITHER), "Owner WITHER cloud must be blocked");
                    helper.assertTrue(
                            companion.getHealth() >= fullHp,
                            "Owner melee/arrow/potions/cloud must cause 0 damage, got hp=" + companion.getHealth() + "/" + fullHp);

                    // 5. Ordinary hostile damage remains capped at 4.0F.
                    companion.setHealth(40.0F);
                    companion.invulnerableTime = 0;
                    boolean hostileHurt = companion.hurt(level.damageSources().mobAttack(hostileSource), 15.0F);
                    helper.assertTrue(hostileHurt, "Hostile mobAttack must deal damage");
                    helper.assertTrue(
                            Math.abs(companion.getHealth() - 36.0F) < 0.01F,
                            "Hostile non-bypass damage must be capped at 4.0F (expected 36.0F), got " + companion.getHealth());

                    // 6. BYPASSES_INVULNERABILITY (/kill / genericKill) penetrates cleanly.
                    companion.invulnerableTime = 0;
                    boolean bypassKill = companion.hurt(level.damageSources().genericKill(), 100.0F);
                    helper.assertTrue(bypassKill && !companion.isAlive(),
                            "BYPASSES_INVULNERABILITY damage must bypass cap and kill companion");

                    LOGGER.info("[ARIA_COMPANION_GT] g05 PASS: owner melee/arrow/splash/cloud blocked, hostile capped 4.0F, bypass penetrated");
                    helper.succeed();
                } finally {
                    cleanupAll.run();
                }
            });
        } catch (Throwable ex) {
            cleanupAll.run();
            throw ex;
        }
    }

    @GameTest(template = "empty", batch = "companion_g06", timeoutTicks = 240)
    public static void g06AbsentCommandHonestFeedbackNoSafeSummonAndZeroCloudRequests(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos safeBase = chunkCenterBase(helper, 12);
        BlockPos lavaBase = safeBase.offset(0, 14, 0);

        UUID playerUuid = UUID.randomUUID();
        RecordingFakePlayer player = new RecordingFakePlayer(level, new GameProfile(playerUuid, "AriaG06Commands"));
        SessionContext session = new SessionContext("sess-companion-g06", "save-companion-g06", playerUuid.toString());

        HttpServer trapServer = null;
        CloudConfigManager configManager = CloudConfigManager.forInMemory(NativeRuntimeMode.JAVA_LIVE);
        AriaBridgeService bridge = McRegistrationHooks.createBridgeService(
                AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 5_000), configManager);
        AtomicInteger outboundRequests = new AtomicInteger(0);

        try {
            clearRegion(level, safeBase, 4, -1, 5);
            clearRegion(level, lavaBase, 5, -3, 5);
            buildFlatStonePlatform(level, safeBase, 3);
            buildOneByOneBottomSlabOverLava(level, lavaBase);

            // 1. Companion absent -> /aria stay and /aria follow return 0 with honest deferred messages and NO clone.
            helper.assertTrue(
                    AriaCompanionEntity.findOrDeduplicateCompanion(server, playerUuid).isEmpty(),
                    "Precondition failed: companion must start absent");

            player.clearMessages();
            int stayAbsentRc = server.getCommands().getDispatcher().execute("aria stay", player.createCommandSourceStack());
            helper.assertTrue(stayAbsentRc == 0, "Expected /aria stay when absent to return 0, got " + stayAbsentRc);
            helper.assertTrue(
                    player.hasTranslationKey("message.aria.stay_deferred_absent"),
                    "Expected message.aria.stay_deferred_absent, got " + player.receivedKeys());
            helper.assertTrue(
                    !player.hasTranslationKey("message.aria.stay_set"),
                    "Absent /aria stay must NOT falsely report message.aria.stay_set");
            helper.assertTrue(
                    AriaWorldData.get(server).getCompanionMode(playerUuid) == AriaCompanionMode.STAY,
                    "Absent /aria stay should still persist STAY mode preference");
            helper.assertTrue(
                    AriaCompanionEntity.findOrDeduplicateCompanion(server, playerUuid).isEmpty(),
                    "Absent /aria stay must NOT spawn a companion");

            player.clearMessages();
            int followAbsentRc = server.getCommands().getDispatcher().execute("aria follow", player.createCommandSourceStack());
            helper.assertTrue(followAbsentRc == 0, "Expected /aria follow when absent to return 0, got " + followAbsentRc);
            helper.assertTrue(
                    player.hasTranslationKey("message.aria.follow_deferred_absent"),
                    "Expected message.aria.follow_deferred_absent, got " + player.receivedKeys());
            helper.assertTrue(
                    !player.hasTranslationKey("message.aria.follow_set"),
                    "Absent /aria follow must NOT falsely report message.aria.follow_set");
            helper.assertTrue(
                    AriaWorldData.get(server).getCompanionMode(playerUuid) == AriaCompanionMode.FOLLOW,
                    "Absent /aria follow should still persist FOLLOW mode preference");
            helper.assertTrue(
                    AriaCompanionEntity.findOrDeduplicateCompanion(server, playerUuid).isEmpty(),
                    "Absent /aria follow must NOT silently summon/clone a companion");

            // 2. /aria summon on 1x1 bottom slab over lava -> returns 0 with message.aria.no_safe_landing.
            positionPlayer(player, lavaBase.getX() + 0.5D, lavaBase.getY() + 0.5D, lavaBase.getZ() + 0.5D, -90.0F, 0.0F);
            player.clearMessages();
            int summonUnsafeRc = server.getCommands().getDispatcher().execute("aria summon", player.createCommandSourceStack());
            helper.assertTrue(summonUnsafeRc == 0, "Expected unsafe /aria summon to return 0, got " + summonUnsafeRc);
            helper.assertTrue(
                    player.hasTranslationKey("message.aria.no_safe_landing"),
                    "Expected message.aria.no_safe_landing, got " + player.receivedKeys());
            helper.assertTrue(
                    !player.hasTranslationKey("message.aria.summoned")
                            && !player.hasTranslationKey("message.aria.moved_to_player"),
                    "Unsafe /aria summon must NOT claim summoned/moved_to_player");
            helper.assertTrue(
                    AriaCompanionEntity.findOrDeduplicateCompanion(server, playerUuid).isEmpty(),
                    "Unsafe /aria summon must NOT spawn companion");

            // 3. Move to safe platform -> /aria summon, /aria stay, /aria follow all succeed honestly.
            positionPlayer(player, safeBase.getX() + 0.5D, safeBase.getY() + 1.0D, safeBase.getZ() + 0.5D, -90.0F, 0.0F);
            player.clearMessages();
            int summonSafeRc = server.getCommands().getDispatcher().execute("aria summon", player.createCommandSourceStack());
            helper.assertTrue(summonSafeRc == 1 && player.hasTranslationKey("message.aria.summoned"),
                    "Expected safe /aria summon to succeed with message.aria.summoned");
            AriaCompanionEntity companion = AriaCompanionEntity.findOrDeduplicateCompanion(server, playerUuid).orElse(null);
            helper.assertTrue(companion != null, "Expected companion entity after safe /aria summon");

            player.clearMessages();
            int stayPresentRc = server.getCommands().getDispatcher().execute("aria stay", player.createCommandSourceStack());
            helper.assertTrue(stayPresentRc == 1 && player.hasTranslationKey("message.aria.stay_set")
                    && companion.getCompanionMode() == AriaCompanionMode.STAY,
                    "Expected present /aria stay to succeed with message.aria.stay_set");

            player.clearMessages();
            int followPresentRc = server.getCommands().getDispatcher().execute("aria follow", player.createCommandSourceStack());
            helper.assertTrue(followPresentRc == 1 && player.hasTranslationKey("message.aria.follow_set")
                    && companion.getCompanionMode() == AriaCompanionMode.FOLLOW,
                    "Expected present /aria follow to succeed with message.aria.follow_set");

            // 4. Local controls + negative phrase non-trigger + no-key JAVA_LIVE -> 0 outbound cloud HTTP requests.
            trapServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            int port = trapServer.getAddress().getPort();
            trapServer.createContext("/", exchange -> {
                outboundRequests.incrementAndGet();
                byte[] body = "{\"error\":\"unexpected_outbound_call\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(500, body.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(body);
                }
            });
            trapServer.start();

            configManager.saveConfiguration(
                    new CloudProviderConfig(
                            CloudProviderPreset.OPENAI_COMPATIBLE,
                            "http://127.0.0.1:" + port + "/v1",
                            "no-key-trap-model",
                            5_000,
                            256),
                    "",
                    false);
            bridge.syncNativeConnectionState(configManager.currentConnectionState(), configManager.currentStatusDetail());
            helper.assertTrue(!configManager.hasCredentialForCurrentEndpoint(), "Precondition: no API key must be set");
            helper.assertTrue(
                    configManager.currentConnectionState() == ConnectionState.DEGRADED,
                    "Expected DEGRADED state without API key");

            bridge.setGameBridge(new GameThreadBridge() {
                @Override
                public void runOnServerThread(Runnable task) {
                    if (server.isSameThread()) {
                        task.run();
                    } else {
                        server.execute(task);
                    }
                }

                @Override
                public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext s) {
                    return GameThreadBridge.NO_OP.captureSnapshotAsync(s);
                }

                @Override
                public CompletableFuture<MainHandCaptureResult> captureMainHandAsync(SessionContext s) {
                    return CompletableFuture.completedFuture(SnapshotCapture.captureMainHandOnServerThread(player));
                }

                @Override
                public ApplyOutcome applyCompanionActionOnServerThread(
                        SessionContext s, AllowedActionType action, String reason) {
                    return AriaCompanionEntity.applyAction(player, action)
                            ? ApplyOutcome.APPLIED
                            : ApplyOutcome.FAILED_UNAVAILABLE;
                }

                @Override
                public boolean summonOrCallCompanion(SessionContext s) {
                    return AriaCompanionEntity.summonOrRecall(player).safeSpotFound();
                }

                @Override
                public void showOverheadBubbleOnCompanion(SessionContext s, String bubbleText, long durationMs) {
                    AriaCompanionEntity.findOrDeduplicateCompanion(server, playerUuid)
                            .ifPresent(c -> c.setOverheadBubble(bubbleText, durationMs));
                }

                @Override
                public boolean isSessionStillCurrent(SessionContext s) {
                    return session.equals(s);
                }
            });
            bridge.setUiExecutor(Runnable::run);

            AtomicReference<CountDownLatch> latchRef = new AtomicReference<>(new CountDownLatch(1));
            AtomicReference<AriaProtocolModels.CompanionReplyResponse> lastReply = new AtomicReference<>();
            AtomicReference<String> lastErrorCode = new AtomicReference<>("");
            bridge.setUiCallback(new DialogueUiCallback() {
                @Override
                public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                    lastReply.set(reply);
                    latchRef.get().countDown();
                }

                @Override
                public void onError(String requestId, String errorCode, String userMessage) {
                    lastErrorCode.set(errorCode);
                    latchRef.get().countDown();
                }

                @Override public void onPendingChanged(boolean pending, String activeRequestId) {}
                @Override public void onConnectionStateChanged(ConnectionState state, String detail) {}
                @Override public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {}
                @Override public void onSessionChanged(SessionContext newSession) {}
            });
            bridge.onSessionStarted(session);

            helper.assertTrue(bridge.issueLocalControl(AllowedActionType.STAY), "issueLocalControl(STAY) failed");
            helper.assertTrue(bridge.issueLocalControl(AllowedActionType.FOLLOW), "issueLocalControl(FOLLOW) failed");
            helper.assertTrue(bridge.summonOrCallCompanion(), "summonOrCallCompanion failed");

            // Positive standalone "别动" triggers local STAY.
            sendAndAwait(helper, bridge, latchRef, lastReply, lastErrorCode, "别动");
            helper.assertTrue(
                    lastReply.get() != null && "local_command".equals(lastReply.get().mode)
                            && companion.getCompanionMode() == AriaCompanionMode.STAY,
                    "Expected standalone '别动' to trigger local STAY");

            // Negative follow phrases ("别跟着我", "don't follow me") MUST NOT flip companion back to FOLLOW.
            for (String negFollow : List.of("别跟着我", "don't follow me")) {
                sendAndAwait(helper, bridge, latchRef, lastReply, lastErrorCode, negFollow);
                helper.assertTrue(
                        lastReply.get() == null && "missing_api_key".equals(lastErrorCode.get()),
                        "Negative phrase '" + negFollow + "' must not trigger local_command, got err=" + lastErrorCode.get());
                helper.assertTrue(
                        companion.getCompanionMode() == AriaCompanionMode.STAY,
                        "Negative phrase '" + negFollow + "' must NOT switch STAY to FOLLOW");
            }

            // Positive "跟我来" triggers local FOLLOW.
            sendAndAwait(helper, bridge, latchRef, lastReply, lastErrorCode, "跟我来");
            helper.assertTrue(
                    lastReply.get() != null && "local_command".equals(lastReply.get().mode)
                            && companion.getCompanionMode() == AriaCompanionMode.FOLLOW,
                    "Expected '跟我来' to trigger local FOLLOW");

            // Negative stay phrase ("不用在这里等我") MUST NOT flip FOLLOW to STAY.
            sendAndAwait(helper, bridge, latchRef, lastReply, lastErrorCode, "不用在这里等我");
            helper.assertTrue(
                    lastReply.get() == null && "missing_api_key".equals(lastErrorCode.get())
                            && companion.getCompanionMode() == AriaCompanionMode.FOLLOW,
                    "Negative stay phrase must not switch FOLLOW to STAY");

            // General question without API key fails closed with 0 outbound HTTP calls.
            sendAndAwait(helper, bridge, latchRef, lastReply, lastErrorCode, "这里安全吗？");
            helper.assertTrue(
                    lastReply.get() == null && "missing_api_key".equals(lastErrorCode.get()),
                    "Expected missing_api_key for general question without API key");
            helper.assertTrue(
                    outboundRequests.get() == 0,
                    "Expected 0 outbound cloud HTTP requests, got " + outboundRequests.get());

            LOGGER.info("[ARIA_COMPANION_GT] g06 PASS: absent/unsafe commands honest, negative phrases blocked, 0 cloud HTTP calls");
            helper.succeed();
        } catch (Exception ex) {
            helper.fail("g06 threw exception: " + ex.getMessage());
        } finally {
            discardCompanionsFor(server, playerUuid);
            clearRegion(level, safeBase, 4, -1, 5);
            clearRegion(level, lavaBase, 5, -3, 5);
            bridge.shutdown();
            configManager.shutdown();
            if (trapServer != null) {
                trapServer.stop(0);
            }
        }
    }

    @GameTest(template = "empty", batch = "companion_g07", timeoutTicks = 240)
    public static void g07TypedFollowHonestFeedbackWhenAbsentAndPresent(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos safeBase = chunkCenterBase(helper, 12);

        UUID playerUuid = UUID.randomUUID();
        RecordingFakePlayer player = new RecordingFakePlayer(level, new GameProfile(playerUuid, "AriaG07HonestUi"));
        AriaWorldData worldData = AriaWorldData.get(server);
        String saveId = worldData.getSaveId();
        SessionContext session = new SessionContext("sess-companion-g07", saveId, playerUuid.toString());

        HttpServer trapServer = null;
        CloudConfigManager configManager = CloudConfigManager.forInMemory(NativeRuntimeMode.JAVA_LIVE);
        AriaBridgeService bridge = McRegistrationHooks.createBridgeService(
                AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 5_000), configManager);
        AtomicInteger outboundRequests = new AtomicInteger(0);

        try {
            String apiKeyEnv = System.getenv("ARIA_LLM_API_KEY");
            helper.assertTrue(
                    apiKeyEnv == null || apiKeyEnv.isBlank(),
                    "g07 must run with ARIA_LLM_API_KEY unset");

            clearRegion(level, safeBase, 4, -1, 5);
            buildFlatStonePlatform(level, safeBase, 3);
            positionPlayer(player, safeBase.getX() + 0.5D, safeBase.getY() + 1.0D, safeBase.getZ() + 0.5D, -90.0F, 0.0F);
            ActiveCompanionRegistry.put(saveId, playerUuid, worldData.getActiveCharacter(playerUuid));

            trapServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            int port = trapServer.getAddress().getPort();
            trapServer.createContext("/", exchange -> {
                outboundRequests.incrementAndGet();
                byte[] body = "{\"error\":\"unexpected_outbound_call\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(500, body.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(body);
                }
            });
            trapServer.start();

            configManager.saveConfiguration(
                    new CloudProviderConfig(
                            CloudProviderPreset.OPENAI_COMPATIBLE,
                            "http://127.0.0.1:" + port + "/v1",
                            "g07-no-key-trap",
                            5_000,
                            256),
                    "",
                    false);
            bridge.syncNativeConnectionState(configManager.currentConnectionState(), configManager.currentStatusDetail());
            helper.assertTrue(!configManager.hasCredentialForCurrentEndpoint(), "Precondition: no API key");

            bridge.setGameBridge(new GameThreadBridge() {
                @Override
                public void runOnServerThread(Runnable task) {
                    if (server.isSameThread()) {
                        task.run();
                    } else {
                        server.execute(task);
                    }
                }

                @Override
                public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext s) {
                    return GameThreadBridge.NO_OP.captureSnapshotAsync(s);
                }

                @Override
                public CompletableFuture<MainHandCaptureResult> captureMainHandAsync(SessionContext s) {
                    return CompletableFuture.completedFuture(SnapshotCapture.captureMainHandOnServerThread(player));
                }

                @Override
                public ApplyOutcome applyCompanionActionOnServerThread(
                        SessionContext s, AllowedActionType action, String reason) {
                    return AriaCompanionEntity.applyAction(player, action)
                            ? ApplyOutcome.APPLIED
                            : ApplyOutcome.FAILED_UNAVAILABLE;
                }

                @Override
                public boolean summonOrCallCompanion(SessionContext s) {
                    return AriaCompanionEntity.summonOrRecall(player).safeSpotFound();
                }

                @Override
                public void showOverheadBubbleOnCompanion(SessionContext s, String bubbleText, long durationMs) {
                    AriaCompanionEntity.findOrDeduplicateCompanion(server, playerUuid)
                            .ifPresent(c -> c.setOverheadBubble(bubbleText, durationMs));
                }

                @Override
                public boolean isSessionStillCurrent(SessionContext s) {
                    return session.equals(s);
                }

                @Override
                public PlanningCompanionId activeCompanion(SessionContext s) {
                    return ActiveCompanionRegistry.resolve(s);
                }
            });
            bridge.setUiExecutor(Runnable::run);

            OverheadBubbleState bubbleState = new OverheadBubbleState(System::currentTimeMillis);
            DialogueViewState viewState = new DialogueViewState(bubbleState);
            bridge.setUiCallback(viewState);
            bridge.onSessionStarted(session);

            // 1. Companion absent: typed "跟我来" via DialogueViewState.submitDraft -> honest ERROR, 0 bubbles, 0 spawn.
            helper.assertTrue(
                    AriaCompanionEntity.findOrDeduplicateCompanion(server, playerUuid).isEmpty(),
                    "Companion must start absent in g07");
            viewState.setDraftInput("跟我来");
            DialogueViewState.SubmitOutcome absentOutcome = viewState.submitDraft(bridge, false);
            helper.assertTrue(
                    absentOutcome == DialogueViewState.SubmitOutcome.LOCAL_CONTROL_HANDLED,
                    "Expected LOCAL_CONTROL_HANDLED for typed '跟我来', got " + absentOutcome);
            helper.assertTrue(viewState.getEntries().size() == 2,
                    "Expected [PLAYER, ERROR] entries when absent, got " + viewState.getEntries());
            helper.assertTrue(
                    viewState.getEntries().get(0).role() == DialogueViewState.EntryRole.PLAYER
                            && viewState.getEntries().get(1).role() == DialogueViewState.EntryRole.ERROR,
                    "Expected chronological [PLAYER, ERROR] when absent, got " + viewState.getEntries());
            String absentText = viewState.getEntries().get(1).text();
            helper.assertTrue(
                    absentText.contains("Aria") && absentText.contains("/aria summon") && !absentText.contains("好，我跟着你。"),
                    "Absent error must honestly mention Aria + /aria summon and never fake success: " + absentText);
            helper.assertTrue(bubbleState.getActiveBubble().isEmpty(), "Expected 0 UI bubbles when companion absent");
            helper.assertTrue(
                    AriaCompanionEntity.findOrDeduplicateCompanion(server, playerUuid).isEmpty(),
                    "Typed '跟我来' when absent must NOT spawn companion");

            // 2. Switch to ember, summon companion, set STAY, then typed "跟我来" -> FOLLOW + single Ember confirmation.
            int switchRc = server.getCommands().getDispatcher()
                    .execute("aria character ember", player.createCommandSourceStack());
            helper.assertTrue(switchRc == 1, "Expected /aria character ember to succeed");
            helper.assertTrue(
                    ActiveCompanionRegistry.resolve(session) == PlanningCompanionId.EMBER,
                    "Expected ActiveCompanionRegistry to resolve EMBER");

            int summonRc = server.getCommands().getDispatcher()
                    .execute("aria summon", player.createCommandSourceStack());
            helper.assertTrue(summonRc == 1, "Expected /aria summon to succeed on safe platform");
            AriaCompanionEntity companion = AriaCompanionEntity.findOrDeduplicateCompanion(server, playerUuid).orElse(null);
            helper.assertTrue(companion != null, "Expected summoned companion");
            helper.assertTrue(companion.getActiveCharacter() == PlanningCompanionId.EMBER, "Expected EMBER companion");
            helper.assertTrue(AriaCompanionEntity.applyAction(player, AllowedActionType.STAY), "Pre-test STAY failed");
            bubbleState.clear();

            int entriesBefore = viewState.getEntries().size();
            viewState.setDraftInput("跟我来");
            DialogueViewState.SubmitOutcome presentOutcome = viewState.submitDraft(bridge, false);
            helper.assertTrue(
                    presentOutcome == DialogueViewState.SubmitOutcome.LOCAL_CONTROL_HANDLED,
                    "Expected LOCAL_CONTROL_HANDLED when present");
            helper.assertTrue(
                    companion.getCompanionMode() == AriaCompanionMode.FOLLOW,
                    "Expected companion to switch to FOLLOW mode");
            helper.assertTrue(
                    viewState.getEntries().size() == entriesBefore + 2,
                    "Expected EXACTLY [PLAYER, ARIA] (+2 entries, no duplicates), got delta="
                            + (viewState.getEntries().size() - entriesBefore));
            DialogueViewState.DialogueEntry playerEcho = viewState.getEntries().get(entriesBefore);
            DialogueViewState.DialogueEntry emberConfirm = viewState.getEntries().get(entriesBefore + 1);
            helper.assertTrue(playerEcho.role() == DialogueViewState.EntryRole.PLAYER, "Expected PLAYER echo first");
            helper.assertTrue(
                    emberConfirm.role() == DialogueViewState.EntryRole.ARIA
                            && "Ember".equals(emberConfirm.speaker())
                            && "好，我跟着你。".equals(emberConfirm.text()),
                    "Expected single Ember confirmation entry, got " + emberConfirm);
            helper.assertTrue(
                    bubbleState.getActiveBubble().isPresent()
                            && "Ember".equals(bubbleState.getActiveBubble().get().speaker()),
                    "Expected UI overhead bubble with speaker Ember");
            helper.assertTrue(
                    "好，我跟着你。".equals(companion.getOverheadBubbleText()),
                    "Expected live companion synced overhead bubble, got '" + companion.getOverheadBubbleText() + "'");
            helper.assertTrue(
                    outboundRequests.get() == 0,
                    "Expected 0 outbound cloud HTTP requests, got " + outboundRequests.get());

            LOGGER.info("[ARIA_COMPANION_GT] g07 PASS: absent typed FOLLOW honest error, present Ember FOLLOW single confirmation & synced bubble, 0 cloud HTTP calls");
            helper.succeed();
        } catch (Exception ex) {
            helper.fail("g07 threw exception: " + ex.getMessage());
        } finally {
            ActiveCompanionRegistry.clear(saveId, playerUuid);
            discardCompanionsFor(server, playerUuid);
            clearRegion(level, safeBase, 4, -1, 5);
            bridge.shutdown();
            configManager.shutdown();
            if (trapServer != null) {
                trapServer.stop(0);
            }
        }
    }

    @GameTest(template = "empty", batch = "companion_g08", timeoutTicks = 240)
    public static void g08CharacterSwitchCommandPersistenceAndNextSummon(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos safeBase = chunkCenterBase(helper, 12);

        UUID playerUuid = UUID.randomUUID();
        RecordingFakePlayer player = new RecordingFakePlayer(level, new GameProfile(playerUuid, "AriaG08Character"));
        AriaWorldData worldData = AriaWorldData.get(server);
        String saveId = worldData.getSaveId();
        SessionContext session = new SessionContext("sess-companion-g08", saveId, playerUuid.toString());

        try {
            clearRegion(level, safeBase, 4, -1, 5);
            buildFlatStonePlatform(level, safeBase, 3);
            positionPlayer(player, safeBase.getX() + 0.5D, safeBase.getY() + 1.0D, safeBase.getZ() + 0.5D, -90.0F, 0.0F);

            // 1. Companion absent: /aria character shows default Aria; /aria character ember persists without spawning.
            helper.assertTrue(
                    AriaCompanionEntity.findOrDeduplicateCompanion(server, playerUuid).isEmpty(),
                    "Companion must start absent in g08");

            player.clearMessages();
            int showRc = server.getCommands().getDispatcher()
                    .execute("aria character", player.createCommandSourceStack());
            helper.assertTrue(showRc == 1, "Expected /aria character to return 1, got " + showRc);
            helper.assertTrue(
                    player.hasTranslationWithArg("message.aria.character_current", "Aria"),
                    "Expected default character_current Aria, got " + player.receivedKeys());

            player.clearMessages();
            int emberAbsentRc = server.getCommands().getDispatcher()
                    .execute("aria character ember", player.createCommandSourceStack());
            helper.assertTrue(emberAbsentRc == 1, "Expected /aria character ember to return 1, got " + emberAbsentRc);
            helper.assertTrue(
                    player.hasTranslationWithArg("message.aria.character_switched_absent", "Ember"),
                    "Expected message.aria.character_switched_absent(Ember), got " + player.receivedKeys());
            helper.assertTrue(
                    worldData.getActiveCharacter(playerUuid) == PlanningCompanionId.EMBER,
                    "Expected AriaWorldData active character EMBER");
            helper.assertTrue(
                    ActiveCompanionRegistry.resolve(session) == PlanningCompanionId.EMBER,
                    "Expected ActiveCompanionRegistry active character EMBER");
            helper.assertTrue(
                    AriaCompanionEntity.findOrDeduplicateCompanion(server, playerUuid).isEmpty(),
                    "/aria character ember while absent must spawn 0 companions");

            // 2. Next /aria summon spawns EMBER with synced character id + custom name "Ember".
            player.clearMessages();
            int summonRc = server.getCommands().getDispatcher()
                    .execute("aria summon", player.createCommandSourceStack());
            helper.assertTrue(summonRc == 1, "Expected /aria summon to return 1");
            AriaCompanionEntity companion = AriaCompanionEntity.findOrDeduplicateCompanion(server, playerUuid).orElse(null);
            helper.assertTrue(companion != null, "Expected companion after /aria summon");
            helper.assertTrue(
                    companion.getActiveCharacter() == PlanningCompanionId.EMBER
                            && "ember".equals(companion.getCharacterId())
                            && companion.getCustomName() != null
                            && "Ember".equals(companion.getCustomName().getString()),
                    "Expected spawned companion to be EMBER/'ember'/'Ember', got char="
                            + companion.getActiveCharacter() + ", id=" + companion.getCharacterId()
                            + ", name=" + companion.getCustomName());

            // 3. Companion present: /aria character lyra updates synced data & name; then switch back to ember.
            player.clearMessages();
            int lyraPresentRc = server.getCommands().getDispatcher()
                    .execute("aria character lyra", player.createCommandSourceStack());
            helper.assertTrue(lyraPresentRc == 1, "Expected /aria character lyra to return 1");
            helper.assertTrue(
                    player.hasTranslationWithArg("message.aria.character_switched", "Lyra"),
                    "Expected message.aria.character_switched(Lyra), got " + player.receivedKeys());
            helper.assertTrue(
                    companion.getActiveCharacter() == PlanningCompanionId.LYRA
                            && "lyra".equals(companion.getCharacterId())
                            && companion.getCustomName() != null
                            && "Lyra".equals(companion.getCustomName().getString()),
                    "Expected live companion switched to LYRA/'lyra'/'Lyra'");
            helper.assertTrue(
                    ActiveCompanionRegistry.resolve(session) == PlanningCompanionId.LYRA,
                    "Expected ActiveCompanionRegistry updated to LYRA");

            player.clearMessages();
            int emberBackRc = server.getCommands().getDispatcher()
                    .execute("aria character ember", player.createCommandSourceStack());
            helper.assertTrue(emberBackRc == 1
                    && player.hasTranslationWithArg("message.aria.character_switched", "Ember")
                    && companion.getActiveCharacter() == PlanningCompanionId.EMBER
                    && companion.getCustomName() != null
                    && "Ember".equals(companion.getCustomName().getString()),
                    "Expected switch back to EMBER/'Ember'");

            // 4. NBT save/reload roundtrip preserves EMBER, while legacy NBT without CharacterId defaults to ARIA.
            CompoundTag savedNbt = companion.saveWithoutId(new CompoundTag());
            AriaCompanionEntity reloaded = AriaEntities.ARIA_COMPANION.get().create(level);
            helper.assertTrue(reloaded != null, "Failed to allocate fresh companion for NBT reload");
            reloaded.load(savedNbt);
            helper.assertTrue(
                    reloaded.getActiveCharacter() == PlanningCompanionId.EMBER
                            && "ember".equals(reloaded.getCharacterId())
                            && reloaded.getCustomName() != null
                            && "Ember".equals(reloaded.getCustomName().getString()),
                    "NBT reload must preserve EMBER/'ember'/'Ember', got " + reloaded.getActiveCharacter()
                            + " / " + reloaded.getCustomName());

            CompoundTag legacyNbt = savedNbt.copy();
            legacyNbt.remove("CharacterId");
            AriaCompanionEntity legacyReloaded = AriaEntities.ARIA_COMPANION.get().create(level);
            helper.assertTrue(legacyReloaded != null, "Failed to allocate fresh companion for legacy NBT reload");
            legacyReloaded.load(legacyNbt);
            helper.assertTrue(
                    legacyReloaded.getActiveCharacter() == PlanningCompanionId.ARIA
                            && "aria".equals(legacyReloaded.getCharacterId())
                            && legacyReloaded.getCustomName() != null
                            && "Aria".equals(legacyReloaded.getCustomName().getString()),
                    "Legacy NBT without CharacterId must default to ARIA/'aria'/'Aria', got "
                            + legacyReloaded.getActiveCharacter() + " / " + legacyReloaded.getCustomName());

            LOGGER.info("[ARIA_COMPANION_GT] g08 PASS: /aria character absent/present switching, next summon EMBER, NBT & legacy NBT verified");
            helper.succeed();
        } catch (Exception ex) {
            helper.fail("g08 threw exception: " + ex.getMessage());
        } finally {
            ActiveCompanionRegistry.clear(saveId, playerUuid);
            discardCompanionsFor(server, playerUuid);
            clearRegion(level, safeBase, 4, -1, 5);
        }
    }

    @GameTest(template = "empty", batch = "companion_g09", timeoutTicks = 300)
    public static void g09GenericNonEnemyNonNeutralThreatRuleAndAllyProtection(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = chunkCenterBase(helper, 12);

        String apiKeyEnv = System.getenv("ARIA_LLM_API_KEY");
        helper.assertTrue(
                apiKeyEnv == null || apiKeyEnv.isBlank(),
                "g09 must run with ARIA_LLM_API_KEY unset (0 cloud calls)");

        UUID ownerUuid = UUID.randomUUID();
        RecordingFakePlayer owner = new RecordingFakePlayer(level, new GameProfile(ownerUuid, "AriaG09PandaOwner"));
        owner.setGameMode(GameType.SURVIVAL);

        List<Entity> spawnedEntities = new ArrayList<>();
        buildEnclosedRoofedArena(level, base, 6, 5);

        BlockPos ownerStand = base.offset(0, 1, 0);
        positionPlayer(owner, ownerStand.getX() + 0.5D, ownerStand.getY(), ownerStand.getZ() + 0.5D, -90.0F, 0.0F);
        AriaWorldData.get(server).setCompanionMode(ownerUuid, AriaCompanionMode.FOLLOW);
        AriaCompanionEntity.SummonResult summon = AriaCompanionEntity.summonOrRecall(owner);
        helper.assertTrue(summon.safeSpotFound() && summon.companion() != null, "Failed to summon g09 companion");
        AriaCompanionEntity companion = summon.companion();
        helper.assertTrue(AriaCompanionEntity.applyAction(owner, AllowedActionType.FOLLOW), "applyAction(FOLLOW) failed");
        helper.assertTrue(companion.resolveOnlineOwner() == owner, "Expected FakePlayer owner binding to resolve");

        Villager villager = EntityType.VILLAGER.create(level);
        Wolf tamedWolf = EntityType.WOLF.create(level);
        Panda calmPanda = EntityType.PANDA.create(level);
        helper.assertTrue(villager != null && tamedWolf != null && calmPanda != null,
                "Failed to instantiate g09 control entities");
        helper.assertTrue(
                !(calmPanda instanceof Enemy) && !(calmPanda instanceof NeutralMob),
                "Precondition failed: Panda must be neither Enemy nor NeutralMob");

        villager.moveTo(base.getX() - 3.5D, base.getY() + 1.0D, base.getZ() - 3.5D, 0.0F, 0.0F);
        tamedWolf.moveTo(base.getX() - 3.5D, base.getY() + 1.0D, base.getZ() + 3.5D, 0.0F, 0.0F);
        tamedWolf.setTame(true, false);
        tamedWolf.setOwnerUUID(ownerUuid);
        tamedWolf.setOrderedToSit(true);
        tamedWolf.setInSittingPose(true);
        calmPanda.moveTo(base.getX() + 3.5D, base.getY() + 1.0D, base.getZ() + 3.5D, 0.0F, 0.0F);
        calmPanda.setMainGene(Panda.Gene.NORMAL);
        calmPanda.setHiddenGene(Panda.Gene.NORMAL);
        calmPanda.setTarget(null);

        level.addFreshEntity(villager);
        level.addFreshEntity(tamedWolf);
        level.addFreshEntity(calmPanda);
        spawnedEntities.addAll(List.of(villager, tamedWolf, calmPanda));

        float villagerInitHp = villager.getHealth();
        float tamedWolfInitHp = tamedWolf.getHealth();
        float calmPandaInitHp = calmPanda.getHealth();

        for (Entity protectedEntity : List.of(owner, villager, tamedWolf, calmPanda)) {
            helper.assertTrue(
                    companion.isProtectedFromAttack(protectedEntity, owner),
                    "Protected entity must not be attackable: " + protectedEntity.getType());
            helper.assertTrue(
                    !companion.doHurtTarget(protectedEntity),
                    "doHurtTarget must return false for protected entity: " + protectedEntity.getType());
        }

        Runnable cleanupAll = () -> {
            for (Entity e : spawnedEntities) {
                if (e != null && !e.isRemoved()) {
                    e.discard();
                }
            }
            discardCompanionsFor(server, ownerUuid);
            clearRegion(level, base, 7, -1, 6);
        };

        // Phase 9A: 20 ticks observing zero aggression against Villager, tamed Wolf, and calm Panda.
        helper.runAfterDelay(20, () -> {
            try {
                helper.assertTrue(companion.tickCount >= 15, "Expected companion to tick during Phase 9A");
                helper.assertTrue(
                        companion.getTarget() == null,
                        "FOLLOW companion must ignore calm Panda/Villager/tamed Wolf, got target=" + companion.getTarget());
                helper.assertTrue(villager.isAlive() && villager.getHealth() >= villagerInitHp, "Villager took damage");
                helper.assertTrue(tamedWolf.isAlive() && tamedWolf.getHealth() >= tamedWolfInitHp, "Tamed wolf took damage");
                helper.assertTrue(calmPanda.isAlive() && calmPanda.getHealth() >= calmPandaInitHp, "Calm panda took damage");

                // Phase 9B: Spawn hostile non-Enemy non-NeutralMob Panda (Gene.AGGRESSIVE) targeting owner.
                Panda hostilePanda = EntityType.PANDA.create(level);
                helper.assertTrue(hostilePanda != null, "Failed to create aggressive Panda");
                helper.assertTrue(
                        !(hostilePanda instanceof Enemy) && !(hostilePanda instanceof NeutralMob),
                        "Aggressive Panda must be neither Enemy nor NeutralMob");
                hostilePanda.setMainGene(Panda.Gene.AGGRESSIVE);
                hostilePanda.setHiddenGene(Panda.Gene.AGGRESSIVE);
                hostilePanda.moveTo(base.getX() + 3.0D, base.getY() + 1.0D, base.getZ() + 0.5D, 0.0F, 0.0F);
                hostilePanda.setTarget(owner);
                level.addFreshEntity(hostilePanda);
                spawnedEntities.add(hostilePanda);

                helper.assertTrue(
                        !companion.isProtectedFromAttack(hostilePanda, owner),
                        "Actively hostile non-Enemy non-NeutralMob Panda targeting owner must be engageable");

                float hostileInitHp = hostilePanda.getHealth();
                AtomicBoolean observedLock = new AtomicBoolean(false);
                helper.runAfterDelay(20, () -> {
                    if (companion.getTarget() == hostilePanda
                            || !hostilePanda.isAlive()
                            || hostilePanda.getHealth() < hostileInitHp) {
                        observedLock.set(true);
                    }
                });

                helper.runAfterDelay(110, () -> {
                    try {
                        boolean damagedOrKilled = !hostilePanda.isAlive()
                                || hostilePanda.getHealth() <= hostileInitHp - 4.0F;
                        helper.assertTrue(
                                observedLock.get() || damagedOrKilled,
                                "FOLLOW companion did not lock onto hostile non-Enemy non-NeutralMob Panda");
                        helper.assertTrue(
                                damagedOrKilled,
                                "FOLLOW companion failed to damage/kill aggressive Panda: alive="
                                        + hostilePanda.isAlive() + ", hp=" + hostilePanda.getHealth() + "/" + hostileInitHp);
                        helper.assertTrue(
                                villager.isAlive() && villager.getHealth() >= villagerInitHp,
                                "Villager was harmed during aggressive Panda combat");
                        helper.assertTrue(
                                tamedWolf.isAlive() && tamedWolf.getHealth() >= tamedWolfInitHp,
                                "Tamed wolf was harmed during aggressive Panda combat");
                        helper.assertTrue(
                                calmPanda.isAlive() && calmPanda.getHealth() >= calmPandaInitHp,
                                "Calm normal Panda was harmed during aggressive Panda combat");
                        helper.assertTrue(
                                companion.isProtectedFromAttack(calmPanda, owner),
                                "Calm normal Panda must remain protected after combat");
                        LOGGER.info("[ARIA_COMPANION_GT] g09 PASS: engaged hostile non-Enemy non-NeutralMob Panda (alive={}, hp={}), calm Panda/Villager/tamed Wolf untouched",
                                hostilePanda.isAlive(), hostilePanda.getHealth());
                        helper.succeed();
                    } finally {
                        cleanupAll.run();
                    }
                });
            } catch (Throwable ex) {
                cleanupAll.run();
                throw ex;
            }
        });
    }

    @GameTest(template = "empty", batch = "companion_g10", timeoutTicks = 200)
    public static void g10DamageCapHoldsAcrossTwoThousandZombieHits(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = chunkCenterBase(helper, 12);
        clearRegion(level, base, 4, -1, 5);
        buildFlatStonePlatform(level, base, 3);

        AriaCompanionEntity companion = null;
        Zombie zombie = null;
        try {
            companion = AriaEntities.ARIA_COMPANION.get().create(level);
            zombie = EntityType.ZOMBIE.create(level);
            helper.assertTrue(companion != null && zombie != null, "Failed to instantiate companion or zombie for g10");

            companion.moveTo(base.getX() + 0.5D, base.getY() + 1.0D, base.getZ() + 0.5D, 0.0F, 0.0F);
            companion.setCompanionMode(AriaCompanionMode.STAY);
            zombie.moveTo(base.getX() + 2.5D, base.getY() + 1.0D, base.getZ() + 0.5D, 0.0F, 0.0F);
            level.addFreshEntity(companion);
            level.addFreshEntity(zombie);

            final int totalHits = 2000;
            int withinCapCount = 0;
            int overCapCount = 0;
            int approxSixCount = 0;
            float maxRemoved = 0.0F;

            for (int i = 0; i < totalHits; i++) {
                companion.setHealth(companion.getMaxHealth());
                companion.invulnerableTime = 0;
                boolean hurtOk = companion.hurt(level.damageSources().mobAttack(zombie), 15.0F);
                float removed = companion.getMaxHealth() - companion.getHealth();
                helper.assertTrue(hurtOk && removed > 0.0F,
                        "Expected Zombie mobAttack hit #" + i + " to deal positive damage, hurtOk=" + hurtOk + ", removed=" + removed);
                if (removed > maxRemoved) {
                    maxRemoved = removed;
                }
                if (removed <= 4.001F) {
                    withinCapCount++;
                } else {
                    overCapCount++;
                    if (removed >= 5.5F) {
                        approxSixCount++;
                    }
                }
            }

            LOGGER.info("[ARIA_COMPANION_GT] g10 2000-hit stats: total={}, withinCap<=4.0={}, overCap>4.0={}, approxSix>=5.5={}, maxRemoved={}",
                    totalHits, withinCapCount, overCapCount, approxSixCount, maxRemoved);

            helper.assertTrue(
                    overCapCount == 0,
                    "Damage cap breached on " + overCapCount + "/" + totalHits
                            + " Zombie hits (withinCap=" + withinCapCount
                            + ", approxSix=" + approxSixCount
                            + ", maxRemoved=" + maxRemoved + ")");

            // Verify Resistance II (amplifier 1 = 40% reduction) reduces damage strictly below 4.0F
            // even on an Apothic 1.5x crit (4.0 * 0.6 = 2.4F; 4.0 * 1.5 * 0.6 = 3.6F < 4.0F -> 0% flake).
            companion.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 200, 1));
            float minResistedRemoved = Float.MAX_VALUE;
            float maxResistedRemoved = 0.0F;
            for (int i = 0; i < 20; i++) {
                companion.setHealth(companion.getMaxHealth());
                companion.invulnerableTime = 0;
                boolean hurtOk = companion.hurt(level.damageSources().mobAttack(zombie), 15.0F);
                float removed = companion.getMaxHealth() - companion.getHealth();
                helper.assertTrue(hurtOk && removed > 0.0F, "Expected resisted hit #" + i + " to deal damage");
                minResistedRemoved = Math.min(minResistedRemoved, removed);
                maxResistedRemoved = Math.max(maxResistedRemoved, removed);
            }
            helper.assertTrue(
                    maxResistedRemoved <= 3.65F && minResistedRemoved >= 2.35F,
                    "Expected Resistance II to keep every hit strictly below 4.0F (2.4F-3.6F): min="
                            + minResistedRemoved + ", max=" + maxResistedRemoved);

            // Verify owner-attributed damage remains strictly 0.0F.
            companion.removeEffect(MobEffects.DAMAGE_RESISTANCE);
            UUID ownerUuid = UUID.randomUUID();
            ServerPlayer owner = FakePlayerFactory.get(level, new GameProfile(ownerUuid, "AriaG10Owner"));
            companion.setOwnerUuid(ownerUuid);
            companion.setHealth(companion.getMaxHealth());
            companion.invulnerableTime = 0;
            boolean ownerHurt = companion.hurt(level.damageSources().playerAttack(owner), 15.0F);
            helper.assertTrue(
                    !ownerHurt && companion.getHealth() == companion.getMaxHealth(),
                    "Owner-attributed melee hit must remain 0.0F damage");

            // Verify BYPASSES_INVULNERABILITY (genericKill / /kill) remains uncapped.
            companion.setHealth(companion.getMaxHealth());
            companion.invulnerableTime = 0;
            boolean bypassKilled = companion.hurt(level.damageSources().genericKill(), 100.0F);
            helper.assertTrue(bypassKilled && !companion.isAlive(),
                    "BYPASSES_INVULNERABILITY must remain uncapped and kill companion");

            LOGGER.info("[ARIA_COMPANION_GT] g10 PASS: 2000/2000 Zombie hits <= 4.0F (max={}), Resistance II [{}, {}], owner 0.0F, bypass uncapped",
                    maxRemoved, minResistedRemoved, maxResistedRemoved);
            helper.succeed();
        } finally {
            if (companion != null && !companion.isRemoved()) {
                companion.discard();
            }
            if (zombie != null && !zombie.isRemoved()) {
                zombie.discard();
            }
            clearRegion(level, base, 4, -1, 5);
        }
    }

    @GameTest(template = "empty", batch = "companion_g11", timeoutTicks = 200)
    public static void g11CommandCharacterNamesAndSingleApplyNoDialogueDuplicate(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos safeBase = chunkCenterBase(helper, 12);
        BlockPos lavaBase = safeBase.offset(0, 14, 0);

        String apiKeyEnv = System.getenv("ARIA_LLM_API_KEY");
        helper.assertTrue(
                apiKeyEnv == null || apiKeyEnv.isBlank(),
                "g11 must run with ARIA_LLM_API_KEY unset (0 cloud requests)");

        UUID playerUuid = UUID.randomUUID();
        RecordingFakePlayer player = new RecordingFakePlayer(level, new GameProfile(playerUuid, "AriaG11Commands"));
        AriaWorldData worldData = AriaWorldData.get(server);
        String saveId = worldData.getSaveId();
        SessionContext session = new SessionContext("sess-companion-g11", saveId, playerUuid.toString());
        AriaBridgeService globalBridge = McRegistrationHooks.getOrCreateBridgeService();
        List<AriaProtocolModels.CompanionReplyResponse> recordedUiReplies = new ArrayList<>();
        boolean prevSilentMode = globalBridge.isSilentMode();

        try {
            clearRegion(level, safeBase, 4, -1, 5);
            clearRegion(level, lavaBase, 5, -3, 5);
            buildFlatStonePlatform(level, safeBase, 3);
            buildOneByOneBottomSlabOverLava(level, lavaBase);
            positionPlayer(player, safeBase.getX() + 0.5D, safeBase.getY() + 1.0D, safeBase.getZ() + 0.5D, -90.0F, 0.0F);

            // 1. Switch active character to Ember.
            player.clearMessages();
            int switchRc = server.getCommands().getDispatcher()
                    .execute("aria character ember", player.createCommandSourceStack());
            helper.assertTrue(switchRc == 1, "Expected /aria character ember to return 1");
            helper.assertTrue(
                    worldData.getActiveCharacter(playerUuid) == PlanningCompanionId.EMBER,
                    "Expected AriaWorldData active character EMBER");

            // 2. Absent /aria follow & /aria stay -> name "Ember" with NO gendered pronouns (她/他/her/him).
            player.clearMessages();
            int followAbsentRc = server.getCommands().getDispatcher()
                    .execute("aria follow", player.createCommandSourceStack());
            helper.assertTrue(followAbsentRc == 0, "Expected absent /aria follow to return 0");
            helper.assertTrue(
                    player.hasTranslationWithArg("message.aria.follow_deferred_absent", "Ember"),
                    "Absent /aria follow must use follow_deferred_absent(Ember), got " + player.receivedKeys());
            String followAbsentRendered = player.renderedMessagesJoined();
            helper.assertTrue(
                    followAbsentRendered.contains("Ember") && !followAbsentRendered.contains("Aria"),
                    "Absent /aria follow must name Ember not Aria: " + followAbsentRendered);
            helper.assertTrue(
                    containsNoGenderedPronoun(followAbsentRendered),
                    "Absent /aria follow must not contain gendered pronouns: " + followAbsentRendered);

            player.clearMessages();
            int stayAbsentRc = server.getCommands().getDispatcher()
                    .execute("aria stay", player.createCommandSourceStack());
            helper.assertTrue(stayAbsentRc == 0, "Expected absent /aria stay to return 0");
            helper.assertTrue(
                    player.hasTranslationWithArg("message.aria.stay_deferred_absent", "Ember"),
                    "Absent /aria stay must use stay_deferred_absent(Ember), got " + player.receivedKeys());
            String stayAbsentRendered = player.renderedMessagesJoined();
            helper.assertTrue(
                    stayAbsentRendered.contains("Ember") && !stayAbsentRendered.contains("Aria"),
                    "Absent /aria stay must name Ember not Aria: " + stayAbsentRendered);
            helper.assertTrue(
                    containsNoGenderedPronoun(stayAbsentRendered),
                    "Absent /aria stay must not contain gendered pronouns: " + stayAbsentRendered);

            // 3. Unsafe 1x1 slab over lava /aria summon -> no_safe_landing names "Ember".
            positionPlayer(player, lavaBase.getX() + 0.5D, lavaBase.getY() + 0.5D, lavaBase.getZ() + 0.5D, -90.0F, 0.0F);
            player.clearMessages();
            int unsafeSummonRc = server.getCommands().getDispatcher()
                    .execute("aria summon", player.createCommandSourceStack());
            helper.assertTrue(unsafeSummonRc == 0, "Expected unsafe /aria summon to return 0");
            helper.assertTrue(
                    player.hasTranslationWithArg("message.aria.no_safe_landing", "Ember"),
                    "Unsafe /aria summon must use no_safe_landing(Ember), got " + player.receivedKeys());

            // 4. Safe platform /aria summon (first = summoned, second = moved_to_player), both naming "Ember".
            positionPlayer(player, safeBase.getX() + 0.5D, safeBase.getY() + 1.0D, safeBase.getZ() + 0.5D, -90.0F, 0.0F);
            player.clearMessages();
            int summonRc = server.getCommands().getDispatcher()
                    .execute("aria summon", player.createCommandSourceStack());
            helper.assertTrue(summonRc == 1 && player.hasTranslationWithArg("message.aria.summoned", "Ember"),
                    "Safe /aria summon must use summoned(Ember), got " + player.receivedKeys());
            AriaCompanionEntity companion = AriaCompanionEntity.findOrDeduplicateCompanion(server, playerUuid).orElse(null);
            helper.assertTrue(companion != null, "Expected spawned Ember companion");

            player.clearMessages();
            int recallRc = server.getCommands().getDispatcher()
                    .execute("aria summon", player.createCommandSourceStack());
            helper.assertTrue(recallRc == 1 && player.hasTranslationWithArg("message.aria.moved_to_player", "Ember"),
                    "Second /aria summon must use moved_to_player(Ember), got " + player.receivedKeys());

            // 5. /aria mute and /aria status name "Ember" and NOT "Aria".
            player.clearMessages();
            int muteRc = server.getCommands().getDispatcher()
                    .execute("aria mute on", player.createCommandSourceStack());
            String muteText = player.renderedMessagesJoined();
            helper.assertTrue(muteRc == 1 && muteText.contains("Ember") && !muteText.contains("Aria"),
                    "/aria mute must name Ember not Aria: " + muteText);

            player.clearMessages();
            int statusRc = server.getCommands().getDispatcher()
                    .execute("aria status", player.createCommandSourceStack());
            String statusText = player.renderedMessagesJoined();
            helper.assertTrue(statusRc == 1 && statusText.contains("Ember") && !statusText.contains("Aria"),
                    "/aria status must name Ember not Aria: " + statusText);

            // 6. Present /aria follow & /aria stay: applied EXACTLY ONCE, companion bubble set,
            // 0 dialogue replies on UI callback, and 1 control event enqueued per command.
            McRegistrationHooks.setUiCallback(new DialogueUiCallback() {
                @Override
                public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                    recordedUiReplies.add(reply);
                }

                @Override public void onError(String requestId, String errorCode, String userMessage) {}
                @Override public void onPendingChanged(boolean pending, String activeRequestId) {}
                @Override public void onConnectionStateChanged(ConnectionState state, String detail) {}
                @Override public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {}
                @Override public void onSessionChanged(SessionContext newSession) {}
            });
            globalBridge.onSessionStarted(session);
            companion.setCompanionMode(AriaCompanionMode.STAY);

            int applyBeforeFollow = companion.getAppliedActionCount();
            int eventsBeforeFollow = globalBridge.pendingEventCount();
            player.clearMessages();
            int followRc = server.getCommands().getDispatcher()
                    .execute("aria follow", player.createCommandSourceStack());
            helper.assertTrue(followRc == 1 && player.hasTranslationWithArg("message.aria.follow_set", "Ember"),
                    "Present /aria follow must return 1 with follow_set(Ember), got " + player.receivedKeys());
            helper.assertTrue(companion.getCompanionMode() == AriaCompanionMode.FOLLOW,
                    "Expected companion mode FOLLOW after /aria follow");
            helper.assertTrue(
                    companion.getAppliedActionCount() == applyBeforeFollow + 1,
                    "Expected /aria follow to apply action EXACTLY ONCE, delta="
                            + (companion.getAppliedActionCount() - applyBeforeFollow));
            helper.assertTrue(
                    "好，我跟着你。".equals(companion.getOverheadBubbleText()),
                    "Expected companion overhead bubble after /aria follow, got '" + companion.getOverheadBubbleText() + "'");
            helper.assertTrue(
                    recordedUiReplies.isEmpty(),
                    "Expected 0 dialogue replies from /aria follow command, got " + recordedUiReplies.size());
            helper.assertTrue(
                    globalBridge.pendingEventCount() == eventsBeforeFollow + 1,
                    "Expected /aria follow to enqueue exactly 1 control event, delta="
                            + (globalBridge.pendingEventCount() - eventsBeforeFollow));

            int applyBeforeStay = companion.getAppliedActionCount();
            int eventsBeforeStay = globalBridge.pendingEventCount();
            player.clearMessages();
            int stayRc = server.getCommands().getDispatcher()
                    .execute("aria stay", player.createCommandSourceStack());
            helper.assertTrue(stayRc == 1 && player.hasTranslationWithArg("message.aria.stay_set", "Ember"),
                    "Present /aria stay must return 1 with stay_set(Ember), got " + player.receivedKeys());
            helper.assertTrue(companion.getCompanionMode() == AriaCompanionMode.STAY,
                    "Expected companion mode STAY after /aria stay");
            helper.assertTrue(
                    companion.getAppliedActionCount() == applyBeforeStay + 1,
                    "Expected /aria stay to apply action EXACTLY ONCE, delta="
                            + (companion.getAppliedActionCount() - applyBeforeStay));
            helper.assertTrue(
                    "行，我先在这儿等你。".equals(companion.getOverheadBubbleText()),
                    "Expected companion overhead bubble after /aria stay, got '" + companion.getOverheadBubbleText() + "'");
            helper.assertTrue(
                    recordedUiReplies.isEmpty(),
                    "Expected 0 dialogue replies from /aria stay command, got " + recordedUiReplies.size());
            helper.assertTrue(
                    globalBridge.pendingEventCount() == eventsBeforeStay + 1,
                    "Expected /aria stay to enqueue exactly 1 control event, delta="
                            + (globalBridge.pendingEventCount() - eventsBeforeStay));

            LOGGER.info("[ARIA_COMPANION_GT] g11 PASS: Ember named across all /aria commands, single apply (+1/+1), synced bubbles, 0 dialogue replies, +1/+1 events");
            helper.succeed();
        } catch (Exception ex) {
            helper.fail("g11 threw exception: " + ex.getMessage());
        } finally {
            globalBridge.setSilentMode(prevSilentMode);
            McRegistrationHooks.setUiCallback(null);
            globalBridge.onSessionEnded();
            ActiveCompanionRegistry.clear(saveId, playerUuid);
            discardCompanionsFor(server, playerUuid);
            clearRegion(level, safeBase, 4, -1, 5);
            clearRegion(level, lavaBase, 5, -3, 5);
        }
    }

    private static boolean containsNoGenderedPronoun(String text) {
        if (text == null) {
            return true;
        }
        return !text.contains("她")
                && !text.contains("他")
                && !text.matches("(?i).*\\b(her|him|she|he)\\b.*");
    }

    private static void sendAndAwait(
            GameTestHelper helper,
            AriaBridgeService bridge,
            AtomicReference<CountDownLatch> latchRef,
            AtomicReference<AriaProtocolModels.CompanionReplyResponse> lastReply,
            AtomicReference<String> lastErrorCode,
            String message) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        latchRef.set(latch);
        lastReply.set(null);
        lastErrorCode.set("");
        bridge.sendMessage(message, false);
        helper.assertTrue(latch.await(5, TimeUnit.SECONDS), "Timed out waiting for bridge response to: " + message);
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

    private static void buildOneByOneBottomSlabOverLava(ServerLevel level, BlockPos center) {
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                level.setBlock(center.offset(dx, -2, dz), Blocks.OBSIDIAN.defaultBlockState(), BLOCK_FLAGS);
                if (Math.abs(dx) == 4 || Math.abs(dz) == 4) {
                    level.setBlock(center.offset(dx, -1, dz), Blocks.OBSIDIAN.defaultBlockState(), BLOCK_FLAGS);
                } else {
                    level.setBlock(center.offset(dx, -1, dz), Blocks.LAVA.defaultBlockState(), BLOCK_FLAGS);
                }
            }
        }
        BlockState bottomSlab = Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM);
        level.setBlock(center, bottomSlab, BLOCK_FLAGS);
    }

    private static void checkHazardProbe(
            ServerLevel level,
            BlockPos feetPos,
            BlockState belowState,
            BlockState feetState,
            String label,
            List<String> failures) {
        level.setBlock(feetPos.below(), belowState, BLOCK_FLAGS);
        level.setBlock(feetPos, feetState, BLOCK_FLAGS);
        level.setBlock(feetPos.above(), Blocks.AIR.defaultBlockState(), BLOCK_FLAGS);
        if (AriaCompanionEntity.isSafeStandPos(level, feetPos)) {
            failures.add(label + " falsely accepted as safe at " + feetPos);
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

    private static int countCompanionsFor(MinecraftServer server, UUID ownerUuid) {
        int count = 0;
        for (ServerLevel lvl : server.getAllLevels()) {
            for (Entity entity : lvl.getAllEntities()) {
                if (entity instanceof AriaCompanionEntity companion
                        && companion.isAlive()
                        && companion.getOwnerUuid().map(ownerUuid::equals).orElse(false)) {
                    count++;
                }
            }
        }
        return count;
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

    private static final class RecordingFakePlayer extends FakePlayer {
        private final List<Component> messages = new ArrayList<>();

        RecordingFakePlayer(ServerLevel level, GameProfile profile) {
            super(level, profile);
        }

        @Override
        public void sendSystemMessage(Component message) {
            if (message != null) {
                messages.add(message);
            }
        }

        @Override
        public void sendSystemMessage(Component message, boolean bypassHiddenChat) {
            if (message != null) {
                messages.add(message);
            }
        }

        void clearMessages() {
            messages.clear();
        }

        boolean hasTranslationKey(String key) {
            for (Component c : messages) {
                if (c.getContents() instanceof TranslatableContents tc && key.equals(tc.getKey())) {
                    return true;
                }
            }
            return false;
        }

        boolean hasTranslationWithArg(String key, String expectedArg) {
            for (Component c : messages) {
                if (c.getContents() instanceof TranslatableContents tc && key.equals(tc.getKey())) {
                    for (Object arg : tc.getArgs()) {
                        String text = arg instanceof Component comp ? comp.getString() : String.valueOf(arg);
                        if (expectedArg.equals(text)) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        List<String> receivedKeys() {
            List<String> keys = new ArrayList<>();
            for (Component c : messages) {
                if (c.getContents() instanceof TranslatableContents tc) {
                    keys.add(tc.getKey());
                } else {
                    keys.add(c.getString());
                }
            }
            return keys;
        }

        String renderedMessagesJoined() {
            StringBuilder sb = new StringBuilder();
            for (Component c : messages) {
                if (sb.length() > 0) {
                    sb.append(" | ");
                }
                sb.append(c.getString());
            }
            return sb.toString();
        }
    }
}
