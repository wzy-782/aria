package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.mojang.authlib.GameProfile;
import com.mojang.serialization.Lifecycle;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.server.network.TextFilter;
import net.minecraft.server.players.PlayerList;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.util.RandomSource;
import net.minecraft.util.Unit;
import net.minecraft.util.profiling.InactiveProfiler;
import net.minecraft.util.valueproviders.ConstantInt;
import net.minecraft.world.Difficulty;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.TickRateManager;
import net.minecraft.world.damagesource.DamageSources;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionBrewing;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.entity.TrialSpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.entity.LevelEntityGetter;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.level.storage.WritableLevelData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.ticks.BlackholeTickAccess;
import net.minecraft.world.ticks.LevelTickAccess;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.common.CommonHooks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Wave 3C pure unit tests covering:
 * - {@link DataComponents#FIRE_RESISTANT} extraction across {@link SnapshotCapture} and
 *   {@link GenericObjectPerceptionCapture} without {@code custom_effects} confusion
 * - {@link NearbyConeEntityCapture} 360-deg + sheep colors (including sheared white) + hint bounds
 *   + per-entity foreground companion occlusion
 * - {@link AmbientObservationTracker#isSpawnerBlock(BlockState)} and landmark constants
 * - {@link AriaCompanionEntity#lerpTo} >8 block teleport snap vs <=8 smooth interpolation and
 *   {@link AriaCompanionEntity#buildExplicitSummonOffsets(double, double)} front-flank ordering
 */
class Wave3CPerceptionAndSummonUnitTest {

    private static RegistryAccess.Frozen registries;
    private static Holder<Biome> plainsBiome;
    private static EntityType<AriaCompanionEntity> companionType;
    private static Object sunUnsafe;
    private static Method allocateInstance;

    @BeforeAll
    @SuppressWarnings("unchecked")
    static synchronized void bootstrapRegistries() throws Exception {
        SharedConstants.tryDetectVersion();
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        Bootstrap.bootStrap();

        ResourceLocation companionKey = ResourceLocation.parse("aria:companion");
        if (AriaEntities.ARIA_COMPANION.isBound()) {
            companionType = AriaEntities.ARIA_COMPANION.get();
        } else if (BuiltInRegistries.ENTITY_TYPE.containsKey(companionKey)) {
            companionType = (EntityType<AriaCompanionEntity>) BuiltInRegistries.ENTITY_TYPE.get(companionKey);
        } else {
            companionType = registerTestEntityType(
                    companionKey,
                    () -> EntityType.Builder.of(AriaCompanionEntity::new, MobCategory.CREATURE)
                            .sized(0.6F, 1.8F)
                            .eyeHeight(1.62F)
                            .build("companion"));
        }

        Field forgeAttrsField = CommonHooks.class.getDeclaredField("FORGE_ATTRIBUTES");
        forgeAttrsField.setAccessible(true);
        Map<EntityType<? extends LivingEntity>, AttributeSupplier> forgeAttrs =
                (Map<EntityType<? extends LivingEntity>, AttributeSupplier>) forgeAttrsField.get(null);
        if (!DefaultAttributes.hasSupplier(companionType)) {
            forgeAttrs.put(companionType, AriaCompanionEntity.createAttributes().build());
        }

        HolderLookup.Provider vanillaLookup = VanillaRegistries.createLookup();
        Map<ResourceKey<? extends Registry<?>>, Registry<?>> regMap = new LinkedHashMap<>();
        for (Registry<?> reg : BuiltInRegistries.REGISTRY) {
            regMap.put(reg.key(), reg);
        }
        copyDatapackRegistry(vanillaLookup, Registries.DAMAGE_TYPE, regMap);
        copyDatapackRegistry(vanillaLookup, Registries.WOLF_VARIANT, regMap);
        copyDatapackRegistry(vanillaLookup, Registries.CAT_VARIANT, regMap);
        copyDatapackRegistry(vanillaLookup, Registries.FROG_VARIANT, regMap);
        copyDatapackRegistry(vanillaLookup, Registries.PAINTING_VARIANT, regMap);
        copyDatapackRegistry(vanillaLookup, Registries.BIOME, regMap);
        registries = new RegistryAccess.ImmutableRegistryAccess(regMap).freeze();
        plainsBiome = registries.registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.PLAINS);

        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field theUnsafe = unsafeClass.getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        sunUnsafe = theUnsafe.get(null);
        allocateInstance = unsafeClass.getMethod("allocateInstance", Class.class);
    }

    private static <E extends Entity> EntityType<E> registerTestEntityType(
            ResourceLocation key, Supplier<EntityType<E>> typeSupplier) {
        if (BuiltInRegistries.ENTITY_TYPE instanceof MappedRegistry<EntityType<?>> mapped) {
            mapped.unfreeze();
        }
        try {
            return Registry.register(BuiltInRegistries.ENTITY_TYPE, key, typeSupplier.get());
        } finally {
            BuiltInRegistries.ENTITY_TYPE.freeze();
        }
    }

    private static <T> void copyDatapackRegistry(
            HolderLookup.Provider source,
            ResourceKey<Registry<T>> registryKey,
            Map<ResourceKey<? extends Registry<?>>, Registry<?>> out) {
        MappedRegistry<T> copy = new MappedRegistry<>(registryKey, Lifecycle.stable());
        source.lookupOrThrow(registryKey).listElements().forEach(ref ->
                Registry.register(copy, ref.key(), ref.value()));
        copy.freeze();
        out.put(registryKey, copy);
    }

    @Test
    void fireResistantComponentUsesItemFireImmuneAndNotCustomEffectsInBothCaptures() {
        ItemStack customFireStick = new ItemStack(Items.STICK);
        customFireStick.set(DataComponents.FIRE_RESISTANT, Unit.INSTANCE);
        ItemStack netheriteSword = new ItemStack(Items.NETHERITE_SWORD);

        for (ItemStack stack : List.of(customFireStick, netheriteSword)) {
            AriaProtocolModels.ItemStackSummary summary = SnapshotCapture.summarizeItemStack(stack);
            assertNotNull(summary);
            assertNull(summary.components.get("custom_effects"),
                    "FIRE_RESISTANT must NOT populate custom_effects for " + stack.getItem());
            Object fireImmuneObj = summary.components.get("item_fire_immune");
            assertInstanceOf(List.class, fireImmuneObj,
                    "Expected item_fire_immune list in SnapshotCapture for " + stack.getItem());
            List<?> fireImmune = (List<?>) fireImmuneObj;
            assertEquals(1, fireImmune.size());
            assertTrue(String.valueOf(fireImmune.get(0)).contains("item_immune_to_fire_and_lava"),
                    "Unexpected item_fire_immune text: " + fireImmune);

            HeldItemSnapshot heldSummary = SnapshotCapture.summarizeMainHand(stack);
            assertNull(heldSummary.components().get("custom_effects"));
            assertNotNull(heldSummary.components().get("item_fire_immune"));

            PerceivedObjectSnapshot genericSnap = GenericObjectPerceptionCapture.captureHeldOrInspectItem(
                    stack, GenericObjectPerceptionCapture.defaultOwnershipLookup());
            assertNotNull(genericSnap);
            assertTrue(genericSnap.tooltipSummaries().stream()
                            .anyMatch(line -> line.contains("item_immune_to_fire_and_lava")),
                    "Expected item_immune_to_fire_and_lava in GenericObjectPerceptionCapture: "
                            + genericSnap.tooltipSummaries());
            assertTrue(genericSnap.tooltipSummaries().stream()
                            .noneMatch(line -> line.contains("custom_effects")),
                    "FIRE_RESISTANT must not look like custom_effects: " + genericSnap.tooltipSummaries());
        }

        // Control check: an actual Fire Resistance potion must NOT produce item_fire_immune.
        ItemStack firePotion = PotionContents.createItemStack(Items.POTION, Potions.FIRE_RESISTANCE);
        AriaProtocolModels.ItemStackSummary potionSummary = SnapshotCapture.summarizeItemStack(firePotion);
        assertNull(potionSummary.components.get("item_fire_immune"));
        PerceivedObjectSnapshot potionGeneric = GenericObjectPerceptionCapture.captureHeldOrInspectItem(
                firePotion, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertTrue(potionGeneric.tooltipSummaries().stream()
                .noneMatch(line -> line.contains("item_immune_to_fire_and_lava")));
    }

    @Test
    void nearbyCaptureIncludesSheepColorsShearedWhiteSafeHintsAndPerEntityCompanionOcclusion() {
        StubLevel level = new StubLevel(registries);
        level.setChunkLoaded(0, 0, true);

        UUID viewerUuid = UUID.randomUUID();
        TestPlayer viewer = new TestPlayer(
                level, new BlockPos(8, 64, 8), -90.0F, new GameProfile(viewerUuid, "HintViewer"));
        viewer.setPos(8.5D, 64.0D, 8.5D);
        viewer.setYRot(-90.0F); // facing +X
        viewer.setYHeadRot(-90.0F);
        viewer.setXRot(0.0F);

        AriaCompanionEntity companion = new AriaCompanionEntity(companionType, level);
        companion.setPos(10.0D, 64.0D, 8.5D); // directly ahead (+X)
        level.addEntity(companion);

        // Directly behind companion along +X -> occluded by foreground companion.
        Sheep occludedBehindCompanion = new Sheep(EntityType.SHEEP, level);
        occludedBehindCompanion.setColor(DyeColor.LIME);
        occludedBehindCompanion.setPos(12.5D, 64.0D, 8.5D);
        level.addEntity(occludedBehindCompanion);

        // Right (+Z, 3 blocks): sheared white sheep -> MUST NOT be occluded by companion ahead and MUST report "白色".
        Sheep shearedWhiteSheep = new Sheep(EntityType.SHEEP, level);
        shearedWhiteSheep.setColor(DyeColor.WHITE);
        shearedWhiteSheep.setSheared(true);
        shearedWhiteSheep.setPos(8.5D, 64.0D, 11.5D);
        level.addEntity(shearedWhiteSheep);

        // Behind (-X, 2 blocks): red sheep -> MUST be captured with "正后方" + "红色".
        Sheep redSheep = new Sheep(EntityType.SHEEP, level);
        redSheep.setColor(DyeColor.RED);
        redSheep.setPos(6.5D, 64.0D, 8.5D);
        level.addEntity(redSheep);

        // Left (-Z, 4 blocks): blue sheep -> MUST be captured with "左侧" + "蓝色".
        Sheep blueSheep = new Sheep(EntityType.SHEEP, level);
        blueSheep.setColor(DyeColor.BLUE);
        blueSheep.setPos(8.5D, 64.0D, 4.5D);
        level.addEntity(blueSheep);

        List<PerceivedObjectSnapshot> captured = NearbyConeEntityCapture.capture(
                level, viewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());

        assertEquals(3, captured.size(),
                () -> "Only the 3 unoccluded non-companion sheep should appear, got " + captured);

        for (PerceivedObjectSnapshot snap : captured) {
            assertEquals("minecraft:sheep", snap.registryId());
            String hint = snap.interactionHint();
            assertNotNull(hint);
            assertFalse(hint.isBlank());
            assertTrue(hint.length() <= 96, "interactionHint must stay <= 96 chars: " + hint);
            assertFalse(hint.contains(viewerUuid.toString()));
            assertFalse(hint.contains(companion.getUUID().toString()));
            assertFalse(hint.contains("64"), "Hint must contain zero coordinates: " + hint);
            assertFalse(hint.contains("11.5"), "Hint must contain zero coordinates: " + hint);
            assertFalse(hint.contains("8.5"), "Hint must contain zero coordinates: " + hint);
            assertFalse(hint.contains("外观：黄绿色"), "Lime sheep behind companion must remain occluded");
        }

        assertEquals("正后方，约 2 格，外观：红色", captured.get(0).interactionHint());
        assertEquals("右侧，约 3 格，外观：白色", captured.get(1).interactionHint());
        assertEquals("左侧，约 4 格，外观：蓝色", captured.get(2).interactionHint());
    }

    @Test
    void shearedDyedSheepReportsWhiteAppearanceNotWoolDyeColor() {
        StubLevel level = new StubLevel(registries);
        level.setChunkLoaded(0, 0, true);

        TestPlayer viewer = new TestPlayer(
                level, new BlockPos(8, 64, 8), -90.0F, new GameProfile(UUID.randomUUID(), "ShearViewer"));
        viewer.setPos(8.5D, 64.0D, 8.5D);
        viewer.setYRot(-90.0F);
        viewer.setYHeadRot(-90.0F);
        viewer.setXRot(0.0F);

        Sheep shearedRedSheep = new Sheep(EntityType.SHEEP, level);
        shearedRedSheep.setColor(DyeColor.RED);
        shearedRedSheep.setSheared(true);
        shearedRedSheep.setPos(8.5D, 64.0D, 11.5D);
        level.addEntity(shearedRedSheep);

        List<PerceivedObjectSnapshot> captured = NearbyConeEntityCapture.capture(
                level, viewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());

        assertEquals(1, captured.size());
        String hint = captured.get(0).interactionHint();
        assertTrue(hint.contains("外观：白色"), "Sheared red sheep must emit white appearance, got: " + hint);
        assertFalse(hint.contains("红色"), "Sheared red sheep must not report pre-shear dye color: " + hint);
    }

    @Test
    void ambientSpawnerClassifierAndLandmarkConstants() {
        assertEquals("structure_or_landmark", AmbientObservationTracker.CATEGORY_STRUCTURE_OR_LANDMARK);
        assertEquals(12.0D, AmbientObservationTracker.MAX_SPAWNER_AMBIENT_DISTANCE_BLOCKS);
        assertEquals(16, AmbientObservationTracker.MAX_SPAWNER_LOS_CHECKS);
        assertTrue(AmbientObservationTracker.isSpawnerBlock(Blocks.SPAWNER.defaultBlockState()));
        assertTrue(AmbientObservationTracker.isSpawnerBlock(Blocks.TRIAL_SPAWNER.defaultBlockState()));
        assertFalse(AmbientObservationTracker.isSpawnerBlock(Blocks.CHEST.defaultBlockState()));
        assertFalse(AmbientObservationTracker.isSpawnerBlock(Blocks.STONE.defaultBlockState()));
        assertFalse(AmbientObservationTracker.isSpawnerBlock(null));

        // Null-safe rollback helper does not throw.
        AmbientObservationTracker tracker = new AmbientObservationTracker();
        tracker.rollbackSkippedEmit(null);
    }

    @Test
    void onVisibleSpawnerTickTrackedPreChecksCooldownAndCapsLosRaycastsAt16() throws Exception {
        StubMinecraftServer server = createStubServer(true);
        StubServerLevel level = createStubServerLevel(server, Level.OVERWORLD, registries);
        level.setChunkLoaded(0, 0, true);
        TrackingLevelChunk chunk00 = new TrackingLevelChunk(level, new ChunkPos(0, 0));
        level.registerChunk(chunk00);

        TestServerPlayer player = new TestServerPlayer(
                server, level, new GameProfile(UUID.randomUUID(), "SpawnerCapTester"));
        player.setPos(8.5D, 64.0D, 8.5D);
        player.setYRot(-90.0F);
        player.setYHeadRot(-90.0F);
        player.setXRot(0.0F);
        SessionContext session = new SessionContext("sess-w3c-spawner", "save-w3c-spawner", player.getUUID().toString());

        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
                1L, 1_000_000L, List.of(), Map.of(), List.of(), List.of(), true, List.of(), List.of()));
        try {
            var ownership = GenericObjectPerceptionCapture.ownershipLookupFrom(knowledge);

            // Continuous stone barrier at z=10 blocks LOS from player eye (8.5, 65.62, 8.5) to z>=11.
            for (int x = 0; x <= 15; x++) {
                level.setBlock(new BlockPos(x, 65, 10), Blocks.STONE.defaultBlockState(), 3);
            }

            // 16 closer occluded spawners (dist <= 7.62) sorted ahead of the 17th unobstructed spawner at (15,65,0) (dist ~10.63).
            List<BlockPos> occludedPositions = new ArrayList<>();
            for (int x = 1; x <= 14; x++) {
                occludedPositions.add(new BlockPos(x, 65, 11));
            }
            occludedPositions.add(new BlockPos(4, 65, 12));
            occludedPositions.add(new BlockPos(5, 65, 12));

            for (BlockPos pos : occludedPositions) {
                BlockState state = Blocks.SPAWNER.defaultBlockState();
                level.setBlock(pos, state, 3);
                SpawnerBlockEntity be = new SpawnerBlockEntity(pos, state);
                be.setLevel(level);
                chunk00.trackedBlockEntities.put(pos, be);
            }

            BlockPos visibleFartherPos = new BlockPos(15, 65, 0);
            BlockState visibleState = Blocks.SPAWNER.defaultBlockState();
            level.setBlock(visibleFartherPos, visibleState, 3);
            SpawnerBlockEntity visibleBe = new SpawnerBlockEntity(visibleFartherPos, visibleState);
            visibleBe.setLevel(level);
            chunk00.trackedBlockEntities.put(visibleFartherPos, visibleBe);

            AtomicLong clockMs = new AtomicLong(100_000L);
            AmbientObservationTracker tracker =
                    new AmbientObservationTracker(clockMs::get, 5_000L, 60_000L, 20);

            BlockPos playerEyeBlock = BlockPos.containing(player.getEyePosition());
            level.setTrackedOriginPos(playerEyeBlock);
            level.queriedBlockStatePositions.clear();
            level.resetTrackingCounters();
            Optional<AmbientObservationTracker.TrackedAmbientRequest> capped = tracker.onVisibleSpawnerTickTracked(
                    player, session, null, knowledge, ownership);
            assertTrue(capped.isEmpty(),
                    "16 occluded closer spawners must exhaust MAX_SPAWNER_LOS_CHECKS before reaching 17th visible spawner");
            assertFalse(level.queriedBlockStatePositions.contains(visibleFartherPos),
                    "17th candidate beyond MAX_SPAWNER_LOS_CHECKS=16 must not be LOS-raycast");
            assertEquals(AmbientObservationTracker.MAX_SPAWNER_LOS_CHECKS, level.getTrackedOriginQueryCount(),
                    "Expected exactly 16 spawner candidates to be LOS-checked before cap");

            // Remove 1 occluded spawner (now 15 occluded + 1 unobstructed = 16 total) -> 16th candidate emits!
            BlockPos removedOccluded = occludedPositions.remove(0);
            chunk00.trackedBlockEntities.remove(removedOccluded);
            level.setBlock(removedOccluded, Blocks.AIR.defaultBlockState(), 3);

            level.queriedBlockStatePositions.clear();
            level.resetTrackingCounters();
            Optional<AmbientObservationTracker.TrackedAmbientRequest> sixteenthVisible =
                    tracker.onVisibleSpawnerTickTracked(player, session, null, knowledge, ownership);
            assertTrue(sixteenthVisible.isPresent(),
                    "16th candidate (index 15) within MAX_SPAWNER_LOS_CHECKS=16 must be LOS-checked and emit");
            assertEquals(AmbientObservationTracker.MAX_SPAWNER_LOS_CHECKS, level.getTrackedOriginQueryCount());
            assertTrue(level.queriedBlockStatePositions.contains(visibleFartherPos));

            // While within 5s minEmitIntervalMs cooldown, onVisibleSpawnerTickTracked must pre-check and scan 0 chunks/BEs.
            clockMs.addAndGet(1_000L);
            level.resetTrackingCounters();
            chunk00.blockEntityScanCount.set(0);
            Optional<AmbientObservationTracker.TrackedAmbientRequest> onCooldown =
                    tracker.onVisibleSpawnerTickTracked(player, session, null, knowledge, ownership);
            assertTrue(onCooldown.isEmpty(), "Cooldown tick must emit nothing");
            assertEquals(0, level.getChunkNowCallCount(),
                    "Cooldown pre-check must return before querying chunks");
            assertEquals(0, chunk00.blockEntityScanCount.get(),
                    "Cooldown pre-check must perform <= 0 block-entity scans while rate-limited");

            // Advancing past cooldown restores chunk/BE scanning and emits a newly placed visible trial spawner.
            clockMs.addAndGet(5_000L);
            BlockPos nextVisiblePos = new BlockPos(8, 65, 3);
            BlockState trialState = Blocks.TRIAL_SPAWNER.defaultBlockState();
            level.setBlock(nextVisiblePos, trialState, 3);
            TrialSpawnerBlockEntity nextBe = new TrialSpawnerBlockEntity(nextVisiblePos, trialState);
            nextBe.setLevel(level);
            chunk00.trackedBlockEntities.put(nextVisiblePos, nextBe);

            Optional<AmbientObservationTracker.TrackedAmbientRequest> afterCooldown =
                    tracker.onVisibleSpawnerTickTracked(player, session, null, knowledge, ownership);
            assertTrue(afterCooldown.isPresent(),
                    "After cooldown expires, spawner tick must resume scanning and emit new visible trial spawner");
            assertTrue(chunk00.blockEntityScanCount.get() > 0);
        } finally {
            knowledge.shutdown();
        }
    }

    @Test
    void findSafeSummonPositionNearAtUnloadedChunkCornerNeverTouchesUnloadedChunks() throws Exception {
        StubMinecraftServer server = createStubServer(true);
        StubServerLevel level = createStubServerLevel(server, Level.OVERWORLD, registries);
        // Load chunk (0,0) and diagonal chunk (1,1), leaving (1,0) and (0,1) UNLOADED.
        level.setChunkLoaded(0, 0, true);
        level.setChunkLoaded(1, 1, true);
        level.registerChunk(new TrackingLevelChunk(level, new ChunkPos(0, 0)));
        level.registerChunk(new TrackingLevelChunk(level, new ChunkPos(1, 1)));

        for (int x = 12; x <= 15; x++) {
            for (int z = 12; z <= 15; z++) {
                level.setBlock(new BlockPos(x, 63, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        for (int x = 16; x <= 18; x++) {
            for (int z = 16; z <= 18; z++) {
                level.setBlock(new BlockPos(x, 63, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }

        TestServerPlayer player = new TestServerPlayer(
                server, level, new GameProfile(UUID.randomUUID(), "CornerSummonTester"));
        // Corner inside loaded chunk (0,0), looking South-East toward unloaded (1,0)/(0,1) and loaded (1,1).
        player.setPos(15.5D, 64.0D, 14.5D);
        player.setYRot(-45.0F);
        player.setYHeadRot(-45.0F);
        player.setXRot(0.0F);

        level.resetTrackingCounters();
        Optional<Vec3> visibleLoadedPos = AriaCompanionEntity.findSafeSummonPositionNear(level, player);
        assertEquals(0, level.getForceChunkLoadCount(),
                "findSafeSummonPositionNear must never force-load unloaded chunks");
        assertEquals(0, level.getUnloadedBlockAccessCount(),
                "findSafeSummonPositionNear must never read blocks/BEs/getChunkNow from unloaded chunks");
        assertTrue(visibleLoadedPos.isPresent(), "Expected loaded visible summon spot inside chunk (0,0)");
        BlockPos chosen = BlockPos.containing(visibleLoadedPos.get());
        assertEquals(0, chosen.getX() >> 4,
                "Rays crossing unloaded (1,0)/(0,1) into (1,1) must be treated as obstructed; expected (0,0) spot, got "
                        + chosen);
        assertEquals(0, chosen.getZ() >> 4,
                "Expected loaded visible spot inside chunk (0,0), got " + chosen);

        // Even when only diagonal chunk (1,1) has safe spots (so all LOS rays cross unloaded chunks),
        // no-LOS fallback still succeeds without touching or force-loading (1,0) / (0,1).
        for (int x = 12; x <= 15; x++) {
            for (int z = 12; z <= 15; z++) {
                if (x == 15 && z == 14) {
                    continue;
                }
                level.setBlock(new BlockPos(x, 63, z), Blocks.AIR.defaultBlockState(), 3);
            }
        }
        level.resetTrackingCounters();
        Optional<Vec3> fallbackAcrossUnloaded = AriaCompanionEntity.findSafeSummonPositionNear(level, player);
        assertEquals(0, level.getForceChunkLoadCount(),
                "Fallback summon search must never force-load unloaded chunks");
        assertEquals(0, level.getUnloadedBlockAccessCount(),
                "Fallback summon search must never read blocks/BEs/getChunkNow from unloaded chunks");
        assertTrue(fallbackAcrossUnloaded.isPresent(),
                "Fallback summon search must still find safe loaded spot in (1,1)");
    }

    @Test
    void lerpToSnapsWhenJumpExceeds8BlocksAndDelegatesSmoothlyWithin8Blocks() throws Exception {
        StubLevel level = new StubLevel(registries);
        AriaCompanionEntity companion = new AriaCompanionEntity(companionType, level);
        Field lerpStepsField = LivingEntity.class.getDeclaredField("lerpSteps");
        lerpStepsField.setAccessible(true);

        // > 8 blocks -> immediate snap + lerpSteps == 0
        companion.setPos(0.0D, 64.0D, 0.0D);
        companion.lerpTo(10.0D, 64.0D, 0.0D, 45.0F, 5.0F, 3);
        assertEquals(10.0D, companion.getX(), 1.0E-6D);
        assertEquals(64.0D, companion.getY(), 1.0E-6D);
        assertEquals(0.0D, companion.getZ(), 1.0E-6D);
        assertEquals(0, lerpStepsField.getInt(companion), ">8 block jump must snap with lerpSteps == 0");

        // 8.1 blocks -> > 8 boundary snaps immediately
        companion.setPos(0.0D, 64.0D, 0.0D);
        companion.lerpTo(8.1D, 64.0D, 0.0D, 0.0F, 0.0F, 3);
        assertEquals(8.1D, companion.getX(), 1.0E-6D);
        assertEquals(0, lerpStepsField.getInt(companion), "8.1 block jump must snap with lerpSteps == 0");

        // Exact 8.0 blocks -> <= 8 delegates to smooth lerp
        companion.setPos(0.0D, 64.0D, 0.0D);
        companion.lerpTo(8.0D, 64.0D, 0.0D, 30.0F, 0.0F, 3);
        assertEquals(3, lerpStepsField.getInt(companion), "Exact 8.0 block move must delegate smoothly");
        assertEquals(0.0D, companion.getX(), 1.0E-6D, "Smooth lerp must not instant-setPos");

        // <= 8 blocks (4.0 blocks) -> delegates smoothly
        companion.setPos(10.0D, 64.0D, 0.0D);
        companion.lerpTo(14.0D, 64.0D, 0.0D, 90.0F, 0.0F, 3);
        assertEquals(3, lerpStepsField.getInt(companion), "<=8 block move must keep lerpSteps == 3");
        assertEquals(10.0D, companion.getX(), 1.0E-6D);
    }

    @Test
    void buildExplicitSummonOffsetsRanksFrontFlankAheadOfDirectFrontSideAndRear() {
        List<int[]> eastOffsets = AriaCompanionEntity.buildExplicitSummonOffsets(1.0D, 0.0D);
        assertFalse(eastOffsets.isEmpty());
        int[] first = eastOffsets.get(0);
        assertTrue(first[0] == 2 && Math.abs(first[1]) == 1,
                () -> "Top summon offset for East look must be {2,+-1} in [0.60,0.90] band, got {"
                        + first[0] + "," + first[1] + "}");

        int firstStraightFrontIdx = -1;
        int firstSideOrRearIdx = -1;
        int lastFrontFlankIdx = -1;
        for (int i = 0; i < eastOffsets.size(); i++) {
            int dx = eastOffsets.get(i)[0];
            int dz = eastOffsets.get(i)[1];
            double norm = Math.hypot(dx, dz);
            double cos = dx / norm;
            if (cos >= 0.60D && cos <= 0.90D) {
                lastFrontFlankIdx = i;
            } else if (cos > 0.90D && firstStraightFrontIdx < 0) {
                firstStraightFrontIdx = i;
            } else if (cos < 0.60D && firstSideOrRearIdx < 0) {
                firstSideOrRearIdx = i;
            }
        }
        assertTrue(lastFrontFlankIdx >= 0 && firstStraightFrontIdx > lastFrontFlankIdx,
                "All [0.60, 0.90] front-flank offsets must precede straight-ahead (>0.90) crosshair offsets");
        assertTrue(firstSideOrRearIdx > firstStraightFrontIdx,
                "Side/rear (<0.60) offsets must follow front-flank and front offsets");

        // Diagonal look (+X, +Z) also ranks [0.60, 0.90] front-flank first.
        List<int[]> diagOffsets = AriaCompanionEntity.buildExplicitSummonOffsets(1.0D, 1.0D);
        int[] diagFirst = diagOffsets.get(0);
        double diagNorm = Math.hypot(diagFirst[0], diagFirst[1]);
        double diagCos = (diagFirst[0] + diagFirst[1]) / (Math.sqrt(2.0D) * diagNorm);
        assertTrue(diagCos >= 0.60D && diagCos <= 0.90D,
                "Top summon offset for diagonal look must fall in [0.60, 0.90] front-flank band, cos=" + diagCos);
    }

    private static final class TestPlayer extends Player {
        TestPlayer(Level level, BlockPos pos, float yRot, GameProfile profile) {
            super(level, pos, yRot, profile);
        }

        @Override
        public boolean isSpectator() {
            return false;
        }

        @Override
        public boolean isCreative() {
            return false;
        }
    }

    private static final class StubLevel extends Level {
        private final RegistryAccess.Frozen access;
        private final Map<BlockPos, BlockState> blocks = new HashMap<>();
        private final Map<BlockPos, BlockEntity> blockEntities = new HashMap<>();
        private final Set<Long> unloadedChunks = new HashSet<>();
        private final List<Entity> entities = new ArrayList<>();
        private final Scoreboard scoreboard = new Scoreboard();
        private final RecipeManager recipeManager;
        private final TickRateManager tickRateManager = new TickRateManager();
        private final ChunkSource chunkSource;
        private final LevelEntityGetter<Entity> entityGetter;

        StubLevel(RegistryAccess.Frozen access) {
            super(
                    new StubWritableLevelData(),
                    Level.OVERWORLD,
                    access,
                    Holder.direct(new DimensionType(
                            OptionalLong.empty(),
                            true,
                            false,
                            false,
                            true,
                            1.0d,
                            true,
                            false,
                            -64,
                            384,
                            384,
                            BlockTags.INFINIBURN_OVERWORLD,
                            BuiltinDimensionTypes.OVERWORLD_EFFECTS,
                            0.0f,
                            new DimensionType.MonsterSettings(false, true, ConstantInt.of(0), 0))),
                    () -> InactiveProfiler.INSTANCE,
                    false,
                    false,
                    0L,
                    1000);
            this.access = access;
            this.recipeManager = new RecipeManager(access);
            this.chunkSource = new ChunkSource() {
                private final LevelLightEngine lightEngine = new LevelLightEngine(this, false, false);

                @Override
                public ChunkAccess getChunk(int x, int z, ChunkStatus status, boolean load) {
                    return null;
                }

                @Override
                public boolean hasChunk(int x, int z) {
                    return !unloadedChunks.contains(ChunkPos.asLong(x, z));
                }

                @Override
                public void tick(BooleanSupplier hasTimeLeft, boolean tickChunks) {}

                @Override
                public String gatherStats() {
                    return "stub";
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
                    return StubLevel.this;
                }
            };
            this.entityGetter = new LevelEntityGetter<>() {
                @Override
                public Entity get(int id) {
                    for (Entity e : entities) {
                        if (e.getId() == id) {
                            return e;
                        }
                    }
                    return null;
                }

                @Override
                public Entity get(UUID uuid) {
                    for (Entity e : entities) {
                        if (uuid.equals(e.getUUID())) {
                            return e;
                        }
                    }
                    return null;
                }

                @Override
                public Iterable<Entity> getAll() {
                    return entities;
                }

                @Override
                public <U extends Entity> void get(
                        EntityTypeTest<Entity, U> test, AbortableIterationConsumer<U> consumer) {
                    for (Entity e : entities) {
                        U cast = test.tryCast(e);
                        if (cast != null && consumer.accept(cast) == AbortableIterationConsumer.Continuation.ABORT) {
                            break;
                        }
                    }
                }

                @Override
                public void get(AABB box, Consumer<Entity> consumer) {
                    for (Entity e : entities) {
                        if (e.getBoundingBox().intersects(box)) {
                            consumer.accept(e);
                        }
                    }
                }

                @Override
                public <U extends Entity> void get(
                        EntityTypeTest<Entity, U> test, AABB box, AbortableIterationConsumer<U> consumer) {
                    for (Entity e : entities) {
                        U cast = test.tryCast(e);
                        if (cast != null && e.getBoundingBox().intersects(box)
                                && consumer.accept(cast) == AbortableIterationConsumer.Continuation.ABORT) {
                            break;
                        }
                    }
                }
            };
        }

        void setChunkLoaded(int chunkX, int chunkZ, boolean loaded) {
            long key = ChunkPos.asLong(chunkX, chunkZ);
            if (loaded) {
                unloadedChunks.remove(key);
            } else {
                unloadedChunks.add(key);
            }
        }

        void addEntity(Entity e) {
            entities.add(e);
        }

        @Override
        public boolean isLoaded(BlockPos pos) {
            return !unloadedChunks.contains(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            if (!isLoaded(pos)) {
                return Blocks.VOID_AIR.defaultBlockState();
            }
            return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState());
        }

        @Override
        public net.minecraft.world.level.material.FluidState getFluidState(BlockPos pos) {
            if (!isLoaded(pos)) {
                return Blocks.VOID_AIR.defaultBlockState().getFluidState();
            }
            return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState()).getFluidState();
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            if (!isLoaded(pos)) {
                return null;
            }
            return blockEntities.get(pos);
        }

        @Override
        public boolean setBlock(BlockPos pos, BlockState state, int flags, int recursionLeft) {
            blocks.put(pos.immutable(), state);
            return true;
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
            return "stub";
        }

        @Override
        public Entity getEntity(int id) {
            return entityGetter.get(id);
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
            return 0.0f;
        }

        @Override
        public float getDayTimePerTick() {
            return 1.0f;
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
        public LevelTickAccess<net.minecraft.world.level.material.Fluid> getFluidTicks() {
            return BlackholeTickAccess.emptyLevelList();
        }

        @Override
        public DifficultyInstance getCurrentDifficultyAt(BlockPos pos) {
            return new DifficultyInstance(Difficulty.NORMAL, 0L, 0L, 0.0f);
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
            return 1.0f;
        }

        @Override
        public BiomeManager getBiomeManager() {
            return new BiomeManager(this, 0L);
        }

        @Override
        public int getSeaLevel() {
            return 63;
        }

        @Override
        public List<Entity> getEntities(Entity entity, AABB area, Predicate<? super Entity> predicate) {
            List<Entity> matched = new ArrayList<>();
            for (Entity e : entities) {
                if (e != entity && e.getBoundingBox().intersects(area) && predicate.test(e)) {
                    matched.add(e);
                }
            }
            return matched;
        }

        @Override
        public <T extends Entity> List<T> getEntities(
                EntityTypeTest<Entity, T> entityTypeTest, AABB area, Predicate<? super T> predicate) {
            List<T> matched = new ArrayList<>();
            for (Entity e : entities) {
                T cast = entityTypeTest.tryCast(e);
                if (cast != null && e.getBoundingBox().intersects(area) && predicate.test(cast)) {
                    matched.add(cast);
                }
            }
            return matched;
        }
    }

    private static final class StubWritableLevelData implements WritableLevelData {
        private final GameRules gameRules = new GameRules();
        private BlockPos spawnPos = BlockPos.ZERO;
        private float spawnAngle = 0.0f;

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

    @SuppressWarnings("unchecked")
    private static <T> T allocateUnsafe(Class<T> clazz) throws Exception {
        return (T) allocateInstance.invoke(sunUnsafe, clazz);
    }

    private static void setFieldInHierarchy(Object target, Class<?> holder, String name, Object value)
            throws Exception {
        Field f = holder.getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static StubMinecraftServer createStubServer(boolean sameThread) throws Exception {
        StubMinecraftServer srv = allocateUnsafe(StubMinecraftServer.class);
        srv.sameThread = sameThread;
        srv.playerListStub = allocateUnsafe(StubPlayerList.class);
        srv.stubLevels = new HashMap<>();
        setFieldInHierarchy(srv, MinecraftServer.class, "levels", srv.stubLevels);
        return srv;
    }

    private static StubServerLevel createStubServerLevel(
            StubMinecraftServer server, ResourceKey<Level> dimKey, RegistryAccess.Frozen access)
            throws Exception {
        StubServerLevel lvl = allocateUnsafe(StubServerLevel.class);
        lvl.init(server, dimKey, access);
        if (server != null && server.stubLevels != null) {
            server.stubLevels.put(dimKey, lvl);
        }
        return lvl;
    }

    private static final class TestServerPlayer extends ServerPlayer {
        TestServerPlayer(MinecraftServer server, ServerLevel level, GameProfile profile) {
            super(server, level, profile, ClientInformation.createDefault());
        }

        @Override
        public BlockPos adjustSpawnLocation(ServerLevel level, BlockPos pos) {
            return pos;
        }
    }

    private static final class StubPlayerList extends PlayerList {
        private StubPlayerList() {
            super(null, null, null, 0);
        }

        @Override
        public ServerStatsCounter getPlayerStats(Player player) {
            return null;
        }

        @Override
        public PlayerAdvancements getPlayerAdvancements(ServerPlayer player) {
            return null;
        }
    }

    private static final class StubMinecraftServer extends MinecraftServer {
        volatile boolean sameThread = true;
        volatile StubPlayerList playerListStub;
        Map<ResourceKey<Level>, ServerLevel> stubLevels;

        private StubMinecraftServer() {
            super(null, null, null, null, null, null, null, null);
        }

        @Override
        public boolean isSameThread() {
            return sameThread;
        }

        @Override
        public boolean isTickTimeLoggingEnabled() {
            return false;
        }

        @Override
        protected net.minecraft.util.debugchart.SampleLogger getTickTimeLogger() {
            return null;
        }

        @Override
        public ServerLevel getLevel(ResourceKey<Level> dimension) {
            return stubLevels == null ? null : stubLevels.get(dimension);
        }

        @Override
        public TextFilter createTextFilterForPlayer(ServerPlayer player) {
            return TextFilter.DUMMY;
        }

        @Override
        public ServerPlayerGameMode createGameModeForPlayer(ServerPlayer player) {
            return new ServerPlayerGameMode(player);
        }

        @Override
        public PlayerList getPlayerList() {
            return playerListStub;
        }

        @Override
        public RegistryAccess.Frozen registryAccess() {
            return registries;
        }

        @Override
        protected boolean initServer() {
            return true;
        }

        @Override
        public int getOperatorUserPermissionLevel() {
            return 4;
        }

        @Override
        public int getFunctionCompilationLevel() {
            return 4;
        }

        @Override
        public boolean shouldRconBroadcast() {
            return false;
        }

        @Override
        public boolean shouldInformAdmins() {
            return false;
        }

        @Override
        public net.minecraft.SystemReport fillServerSystemReport(net.minecraft.SystemReport report) {
            return report;
        }

        @Override
        public boolean isDedicatedServer() {
            return false;
        }

        @Override
        public int getRateLimitPacketsPerSecond() {
            return 0;
        }

        @Override
        public boolean isEpollEnabled() {
            return false;
        }

        @Override
        public boolean isCommandBlockEnabled() {
            return false;
        }

        @Override
        public boolean isPublished() {
            return false;
        }

        @Override
        public boolean forceSynchronousWrites() {
            return false;
        }

        @Override
        public boolean isSingleplayerOwner(GameProfile profile) {
            return false;
        }
    }

    private static final class TrackingLevelChunk extends LevelChunk {
        final StubServerLevel ownerLevel;
        final AtomicInteger blockEntityScanCount = new AtomicInteger(0);
        final Map<BlockPos, BlockEntity> trackedBlockEntities = new LinkedHashMap<>();

        TrackingLevelChunk(StubServerLevel level, ChunkPos pos) {
            super(level, pos);
            this.ownerLevel = level;
        }

        @Override
        public Map<BlockPos, BlockEntity> getBlockEntities() {
            blockEntityScanCount.incrementAndGet();
            return trackedBlockEntities;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return ownerLevel.getBlockState(pos);
        }
    }

    private static final class StubServerChunkCache extends ServerChunkCache {
        StubServerLevel ownerLevel;
        Map<Long, LevelChunk> chunksByPos;
        AtomicInteger forceLoadCalls;
        AtomicInteger chunkNowCalls;
        AtomicInteger unloadedAccessCalls;

        private StubServerChunkCache() {
            super(null, null, null, null, null, null, 0, 0, false, null, null, null);
        }

        @Override
        public ChunkAccess getChunk(int x, int z, ChunkStatus status, boolean load) {
            if (load) {
                forceLoadCalls.incrementAndGet();
            }
            if (!hasChunk(x, z)) {
                return null;
            }
            return chunksByPos.get(ChunkPos.asLong(x, z));
        }

        @Override
        public LevelChunk getChunkNow(int x, int z) {
            chunkNowCalls.incrementAndGet();
            if (!hasChunk(x, z)) {
                unloadedAccessCalls.incrementAndGet();
                return null;
            }
            return chunksByPos.get(ChunkPos.asLong(x, z));
        }

        @Override
        public boolean hasChunk(int x, int z) {
            return ownerLevel != null && ownerLevel.loadedChunks.contains(ChunkPos.asLong(x, z));
        }

        @Override
        public ServerLevel getLevel() {
            return ownerLevel;
        }
    }

    private static final class StubServerLevel extends ServerLevel {
        private StubMinecraftServer server;
        private RegistryAccess.Frozen access;
        private ResourceKey<Level> dimKey;
        private Map<BlockPos, BlockState> blocks;
        private Map<BlockPos, BlockEntity> blockEntities;
        private Set<Long> loadedChunks;
        private Set<BlockPos> queriedBlockStatePositions;
        private List<Entity> entities;
        private StubServerChunkCache chunkCache;
        private LevelEntityGetter<Entity> entityGetter;
        private Holder<Biome> defaultBiome;
        private ServerScoreboard scoreboard;
        private RecipeManager recipeManager;
        private TickRateManager tickRateManager;
        private WritableLevelData stubLevelData;
        private WorldBorder stubWorldBorder;
        private AtomicInteger unloadedBlockAccessCalls;
        private BlockPos trackedOriginPos;
        private AtomicInteger trackedOriginQueryCount;

        private StubServerLevel() {
            super(null, null, null, null, null, null, null, false, 0L, null, false, null);
        }

        void init(StubMinecraftServer server, ResourceKey<Level> dimKey, RegistryAccess.Frozen access)
                throws Exception {
            this.server = server;
            this.dimKey = dimKey;
            this.access = access;
            this.blocks = new HashMap<>();
            this.blockEntities = new HashMap<>();
            this.loadedChunks = new HashSet<>();
            this.queriedBlockStatePositions = new HashSet<>();
            this.entities = new ArrayList<>();
            this.scoreboard = new ServerScoreboard(server);
            this.recipeManager = new RecipeManager(access);
            this.tickRateManager = new TickRateManager();
            this.stubLevelData = new StubWritableLevelData();
            this.stubWorldBorder = new WorldBorder();
            this.defaultBiome = plainsBiome;
            this.unloadedBlockAccessCalls = new AtomicInteger(0);
            this.trackedOriginQueryCount = new AtomicInteger(0);

            this.chunkCache = allocateUnsafe(StubServerChunkCache.class);
            this.chunkCache.ownerLevel = this;
            this.chunkCache.chunksByPos = new HashMap<>();
            this.chunkCache.forceLoadCalls = new AtomicInteger(0);
            this.chunkCache.chunkNowCalls = new AtomicInteger(0);
            this.chunkCache.unloadedAccessCalls = new AtomicInteger(0);

            Holder<DimensionType> dimTypeHolder = Holder.direct(new DimensionType(
                    OptionalLong.empty(),
                    false,
                    false,
                    false,
                    true,
                    1.0D,
                    true,
                    false,
                    -64,
                    384,
                    384,
                    BlockTags.INFINIBURN_OVERWORLD,
                    BuiltinDimensionTypes.OVERWORLD_EFFECTS,
                    0.0F,
                    new DimensionType.MonsterSettings(false, true, ConstantInt.of(0), 0)));

            setFieldInHierarchy(this, Level.class, "isClientSide", false);
            setFieldInHierarchy(this, Level.class, "random", RandomSource.create());
            setFieldInHierarchy(this, Level.class, "threadSafeRandom", RandomSource.createThreadSafe());
            setFieldInHierarchy(this, Level.class, "dimension", dimKey);
            setFieldInHierarchy(this, Level.class, "dimensionTypeRegistration", dimTypeHolder);
            setFieldInHierarchy(this, Level.class, "levelData", this.stubLevelData);
            setFieldInHierarchy(this, Level.class, "worldBorder", this.stubWorldBorder);
            setFieldInHierarchy(this, Level.class, "damageSources", new DamageSources(access));

            this.entityGetter = new LevelEntityGetter<>() {
                @Override
                public Entity get(int id) {
                    for (Entity e : entities) {
                        if (e.getId() == id) {
                            return e;
                        }
                    }
                    return null;
                }

                @Override
                public Entity get(UUID uuid) {
                    for (Entity e : entities) {
                        if (uuid.equals(e.getUUID())) {
                            return e;
                        }
                    }
                    return null;
                }

                @Override
                public Iterable<Entity> getAll() {
                    return entities;
                }

                @Override
                public <U extends Entity> void get(
                        EntityTypeTest<Entity, U> test, AbortableIterationConsumer<U> consumer) {
                    for (Entity e : entities) {
                        U cast = test.tryCast(e);
                        if (cast != null && consumer.accept(cast) == AbortableIterationConsumer.Continuation.ABORT) {
                            break;
                        }
                    }
                }

                @Override
                public void get(AABB box, Consumer<Entity> consumer) {
                    for (Entity e : entities) {
                        if (e.getBoundingBox().intersects(box)) {
                            consumer.accept(e);
                        }
                    }
                }

                @Override
                public <U extends Entity> void get(
                        EntityTypeTest<Entity, U> test, AABB box, AbortableIterationConsumer<U> consumer) {
                    for (Entity e : entities) {
                        U cast = test.tryCast(e);
                        if (cast != null && e.getBoundingBox().intersects(box)
                                && consumer.accept(cast) == AbortableIterationConsumer.Continuation.ABORT) {
                            break;
                        }
                    }
                }
            };
        }

        void setChunkLoaded(int cx, int cz, boolean loaded) {
            long key = ChunkPos.asLong(cx, cz);
            if (loaded) {
                loadedChunks.add(key);
            } else {
                loadedChunks.remove(key);
            }
        }

        void registerChunk(LevelChunk chunk) {
            chunkCache.chunksByPos.put(chunk.getPos().toLong(), chunk);
        }

        void resetTrackingCounters() {
            chunkCache.forceLoadCalls.set(0);
            chunkCache.chunkNowCalls.set(0);
            chunkCache.unloadedAccessCalls.set(0);
            unloadedBlockAccessCalls.set(0);
            trackedOriginQueryCount.set(0);
        }

        void setTrackedOriginPos(BlockPos pos) {
            this.trackedOriginPos = pos == null ? null : pos.immutable();
        }

        int getTrackedOriginQueryCount() {
            return trackedOriginQueryCount.get();
        }

        int getForceChunkLoadCount() {
            return chunkCache.forceLoadCalls.get();
        }

        int getChunkNowCallCount() {
            return chunkCache.chunkNowCalls.get();
        }

        int getUnloadedBlockAccessCount() {
            return chunkCache.unloadedAccessCalls.get() + unloadedBlockAccessCalls.get();
        }

        @Override
        public MinecraftServer getServer() {
            return server;
        }

        @Override
        public ResourceKey<Level> dimension() {
            return dimKey;
        }

        @Override
        public BlockPos getSharedSpawnPos() {
            return BlockPos.ZERO;
        }

        @Override
        public float getSharedSpawnAngle() {
            return 0.0F;
        }

        @Override
        public boolean isLoaded(BlockPos pos) {
            return loadedChunks.contains(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            if (!isLoaded(pos)) {
                unloadedBlockAccessCalls.incrementAndGet();
                return Blocks.VOID_AIR.defaultBlockState();
            }
            if (trackedOriginPos != null && trackedOriginPos.equals(pos)) {
                trackedOriginQueryCount.incrementAndGet();
            }
            queriedBlockStatePositions.add(pos.immutable());
            return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState());
        }

        @Override
        public net.minecraft.world.level.material.FluidState getFluidState(BlockPos pos) {
            if (!isLoaded(pos)) {
                return Blocks.VOID_AIR.defaultBlockState().getFluidState();
            }
            return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState()).getFluidState();
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            if (!isLoaded(pos)) {
                unloadedBlockAccessCalls.incrementAndGet();
                return null;
            }
            LevelChunk chunk = chunkCache.chunksByPos.get(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
            if (chunk instanceof TrackingLevelChunk tracking && tracking.trackedBlockEntities.containsKey(pos)) {
                return tracking.trackedBlockEntities.get(pos);
            }
            return blockEntities.get(pos);
        }

        @Override
        public boolean setBlock(BlockPos pos, BlockState state, int flags, int recursionLeft) {
            blocks.put(pos.immutable(), state);
            return true;
        }

        @Override
        public ServerChunkCache getChunkSource() {
            return chunkCache;
        }

        @Override
        public Holder<Biome> getBiome(BlockPos pos) {
            return defaultBiome;
        }

        @Override
        public Holder<Biome> getUncachedNoiseBiome(int x, int y, int z) {
            return defaultBiome;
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
        public ServerScoreboard getScoreboard() {
            return scoreboard;
        }

        @Override
        public RecipeManager getRecipeManager() {
            return recipeManager;
        }

        @Override
        public TickRateManager tickRateManager() {
            return tickRateManager;
        }

        @Override
        public WorldBorder getWorldBorder() {
            return stubWorldBorder;
        }

        @Override
        public LevelEntityGetter<Entity> getEntities() {
            return entityGetter;
        }

        @Override
        public List<Entity> getEntities(Entity entity, AABB area, Predicate<? super Entity> predicate) {
            return List.of();
        }

        @Override
        public <T extends Entity> List<T> getEntities(
                EntityTypeTest<Entity, T> test, AABB area, Predicate<? super T> predicate) {
            return List.of();
        }

        @Override
        public boolean isInWorldBounds(BlockPos pos) {
            return pos != null && pos.getY() >= -64 && pos.getY() < 320;
        }

        @Override
        public long getDayTime() {
            return 6_000L;
        }

        @Override
        public long getGameTime() {
            return 100L;
        }

        @Override
        public void playSeededSound(
                Player player, double x, double y, double z, Holder<SoundEvent> sound,
                SoundSource source, float volume, float pitch, long seed) {}

        @Override
        public void playSeededSound(
                Player player, Entity entity, Holder<SoundEvent> sound,
                SoundSource source, float volume, float pitch, long seed) {}
    }
}
