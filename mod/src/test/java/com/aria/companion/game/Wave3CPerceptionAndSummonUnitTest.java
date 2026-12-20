package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.mojang.authlib.GameProfile;
import com.mojang.serialization.Lifecycle;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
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
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.util.Unit;
import net.minecraft.util.profiling.InactiveProfiler;
import net.minecraft.util.valueproviders.ConstantInt;
import net.minecraft.world.Difficulty;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.TickRateManager;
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
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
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
    private static EntityType<AriaCompanionEntity> companionType;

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
            assertFalse(hint.contains("外观：淡绿色"), "Lime sheep behind companion must remain occluded");
        }

        assertEquals("正后方，约 2 格，外观：红色", captured.get(0).interactionHint());
        assertEquals("右侧，约 3 格，外观：白色", captured.get(1).interactionHint());
        assertEquals("左侧，约 4 格，外观：蓝色", captured.get(2).interactionHint());
    }

    @Test
    void ambientSpawnerClassifierAndLandmarkConstants() {
        assertEquals("structure_or_landmark", AmbientObservationTracker.CATEGORY_STRUCTURE_OR_LANDMARK);
        assertEquals(12.0D, AmbientObservationTracker.MAX_SPAWNER_AMBIENT_DISTANCE_BLOCKS);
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
        assertTrue(first[0] > 0 && first[1] != 0,
                () -> "Top summon offset for East look must be front-flank, got {" + first[0] + "," + first[1] + "}");

        int firstStraightFrontIdx = -1;
        int firstSideOrRearIdx = -1;
        int lastFrontFlankIdx = -1;
        for (int i = 0; i < eastOffsets.size(); i++) {
            int dx = eastOffsets.get(i)[0];
            int dz = eastOffsets.get(i)[1];
            double norm = Math.hypot(dx, dz);
            double cos = dx / norm;
            if (cos >= 0.35D && cos <= 0.88D) {
                lastFrontFlankIdx = i;
            } else if (cos > 0.88D && firstStraightFrontIdx < 0) {
                firstStraightFrontIdx = i;
            } else if (cos < 0.35D && firstSideOrRearIdx < 0) {
                firstSideOrRearIdx = i;
            }
        }
        assertTrue(lastFrontFlankIdx >= 0 && firstStraightFrontIdx > lastFrontFlankIdx,
                "All front-flank offsets must precede straight-ahead crosshair offsets");
        assertTrue(firstSideOrRearIdx > firstStraightFrontIdx,
                "Side/rear offsets must follow front-flank and front offsets");

        // Diagonal look (+X, +Z) also ranks front-flank first.
        List<int[]> diagOffsets = AriaCompanionEntity.buildExplicitSummonOffsets(1.0D, 1.0D);
        int[] diagFirst = diagOffsets.get(0);
        double diagNorm = Math.hypot(diagFirst[0], diagFirst[1]);
        double diagCos = (diagFirst[0] + diagFirst[1]) / (Math.sqrt(2.0D) * diagNorm);
        assertTrue(diagCos >= 0.35D && diagCos <= 0.88D,
                "Top summon offset for diagonal look must fall in front-flank band, cos=" + diagCos);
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
            return getBlockState(pos).getFluidState();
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
}
