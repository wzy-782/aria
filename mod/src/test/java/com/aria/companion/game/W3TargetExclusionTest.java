package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.CompletenessInfo;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservation.EncounterState;
import com.aria.companion.protocol.ExplorationObservation.ObservationKind;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.OwnershipConfidence;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import com.aria.companion.tools.DefaultExternalKnowledgeLookupService;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.aria.companion.tools.ObjectTargetingResolver;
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
import java.util.concurrent.atomic.AtomicInteger;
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
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.AbortableIterationConsumer;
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
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.entity.monster.Skeleton;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionBrewing;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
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
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.ticks.BlackholeTickAccess;
import net.minecraft.world.ticks.LevelTickAccess;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.common.CommonHooks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Full Stage 2 JUnit 5 verification suite for {@link TargetEntityExclusion},
 * {@link GenericObjectPerceptionCapture}, {@link ExplorationObservationRecorder},
 * {@link ObjectTargetingResolver}, and {@link DefaultTurnEvidenceProvider}.
 */
class W3TargetExclusionTest {

    private static RegistryAccess.Frozen registries;
    private static EntityType<AriaCompanionEntity> companionType;
    private static EntityType<Wolf> syntheticUnseenHoundType;
    private static EntityType<?> customPlayerEntityType;
    private static Item syntheticEmberLanternItem;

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

        // Synthetic invented namespace entity for unseen-namespace evidence-boundary testing only.
        ResourceLocation unseenHoundKey = ResourceLocation.parse("unseen_lore:astral_hound");
        if (BuiltInRegistries.ENTITY_TYPE.containsKey(unseenHoundKey)) {
            syntheticUnseenHoundType = (EntityType<Wolf>) BuiltInRegistries.ENTITY_TYPE.get(unseenHoundKey);
        } else {
            syntheticUnseenHoundType = registerTestEntityType(
                    unseenHoundKey,
                    () -> EntityType.Builder.of(Wolf::new, MobCategory.CREATURE)
                            .sized(0.6F, 0.85F)
                            .build("astral_hound"));
        }

        // Synthetic non-vanilla EntityType used to simulate a modded Player subclass override.
        ResourceLocation customPlayerKey = ResourceLocation.parse("fake_mod:custom_player");
        if (BuiltInRegistries.ENTITY_TYPE.containsKey(customPlayerKey)) {
            customPlayerEntityType = BuiltInRegistries.ENTITY_TYPE.get(customPlayerKey);
        } else {
            customPlayerEntityType = registerTestEntityType(
                    customPlayerKey,
                    () -> EntityType.Builder.createNothing(MobCategory.MISC)
                            .sized(0.6F, 1.8F)
                            .build("custom_player"));
        }

        ResourceLocation emberLanternKey = ResourceLocation.parse("w3_test:ember_lantern");
        if (BuiltInRegistries.ITEM.containsKey(emberLanternKey)) {
            syntheticEmberLanternItem = BuiltInRegistries.ITEM.get(emberLanternKey);
        } else {
            if (BuiltInRegistries.ITEM instanceof MappedRegistry<Item> mapped) {
                mapped.unfreeze();
            }
            try {
                syntheticEmberLanternItem = Registry.register(
                        BuiltInRegistries.ITEM,
                        emberLanternKey,
                        new Item(new Item.Properties()) {
                            @Override
                            public Component getName(ItemStack stack) {
                                return Component.literal("Ember Lantern");
                            }

                            @Override
                            public Component getDescription() {
                                return Component.literal("Ember Lantern");
                            }
                        });
            } finally {
                BuiltInRegistries.ITEM.freeze();
            }
        }

        Field forgeAttrsField = CommonHooks.class.getDeclaredField("FORGE_ATTRIBUTES");
        forgeAttrsField.setAccessible(true);
        Map<EntityType<? extends LivingEntity>, AttributeSupplier> forgeAttrs =
                (Map<EntityType<? extends LivingEntity>, AttributeSupplier>) forgeAttrsField.get(null);
        if (!DefaultAttributes.hasSupplier(companionType)) {
            forgeAttrs.put(companionType, AriaCompanionEntity.createAttributes().build());
        }
        if (!DefaultAttributes.hasSupplier(syntheticUnseenHoundType)) {
            forgeAttrs.put(syntheticUnseenHoundType, Wolf.createAttributes().build());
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
    void companionAcrossAllThreeAppearancesAndPlayerSubclassesAreExcluded() {
        StubLevel level = new StubLevel(registries);
        level.setChunkLoaded(0, 0, true);

        TestPlayer viewer = new TestPlayer(level, new BlockPos(8, 63, 8), -90.0F,
                new GameProfile(UUID.randomUUID(), "ViewerPlayer"));
        viewer.setPos(8.5, 64.0, 8.5);
        viewer.setYRot(-90.0F);
        viewer.setYHeadRot(-90.0F);
        viewer.setXRot(0.0F);

        AriaCompanionEntity companion = new AriaCompanionEntity(companionType, level);
        companion.setPos(10.5, 64.0, 8.5);
        level.addEntity(companion);

        for (PlanningCompanionId appearance : PlanningCompanionId.values()) {
            companion.setActiveCharacter(appearance);
            assertEquals(
                    TargetEntityExclusion.ExclusionKind.COMPANION,
                    TargetEntityExclusion.classifyExcludedEntity(companion),
                    "Expected COMPANION exclusion for appearance " + appearance);
            assertTrue(TargetEntityExclusion.isExcludedEntity(companion));

            PerceivedObjectSnapshot direct = GenericObjectPerceptionCapture.captureTargetedEntity(companion);
            assertNotNull(direct);
            assertEquals(PerceivedObjectKind.UNKNOWN, direct.objectKind());
            assertFalse(direct.isValidTarget());
            assertTrue(direct.unknownFields().contains(TargetEntityExclusion.REASON_COMPANION_SELF_EXCLUDED));

            PerceivedObjectSnapshot ray = GenericObjectPerceptionCapture.captureCrosshairTarget(
                    level, viewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
            assertNotNull(ray);
            assertEquals(PerceivedObjectKind.UNKNOWN, ray.objectKind());
            assertFalse(ray.isValidTarget());
            assertTrue(ray.unknownFields().contains(TargetEntityExclusion.REASON_COMPANION_SELF_EXCLUDED));
        }

        // Standard Player
        level.clearEntities();
        TestPlayer standardPlayer = new TestPlayer(level, new BlockPos(10, 63, 8), 0.0F,
                new GameProfile(UUID.randomUUID(), "OtherPlayer"));
        standardPlayer.setPos(10.5, 64.0, 8.5);
        level.addEntity(standardPlayer);

        assertEquals(
                TargetEntityExclusion.ExclusionKind.PLAYER,
                TargetEntityExclusion.classifyExcludedEntity(standardPlayer));
        PerceivedObjectSnapshot directPlayer = GenericObjectPerceptionCapture.captureTargetedEntity(standardPlayer);
        assertEquals(PerceivedObjectKind.UNKNOWN, directPlayer.objectKind());
        assertFalse(directPlayer.isValidTarget());
        assertTrue(directPlayer.unknownFields().contains(TargetEntityExclusion.REASON_PLAYER_TARGET_EXCLUDED));

        PerceivedObjectSnapshot rayPlayer = GenericObjectPerceptionCapture.captureCrosshairTarget(
                level, viewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(PerceivedObjectKind.UNKNOWN, rayPlayer.objectKind());
        assertFalse(rayPlayer.isValidTarget());
        assertTrue(rayPlayer.unknownFields().contains(TargetEntityExclusion.REASON_PLAYER_TARGET_EXCLUDED));

        // Custom Player subclass with non-vanilla EntityType ("fake_mod:custom_player")
        level.clearEntities();
        TestCustomTypePlayer customPlayer = new TestCustomTypePlayer(
                level, new BlockPos(10, 63, 8), 0.0F, new GameProfile(UUID.randomUUID(), "ModdedPlayer"));
        customPlayer.setPos(10.5, 64.0, 8.5);
        level.addEntity(customPlayer);

        assertEquals(
                TargetEntityExclusion.ExclusionKind.PLAYER,
                TargetEntityExclusion.classifyExcludedEntity(customPlayer),
                "instanceof Player must catch custom Player subclasses regardless of EntityType");
        PerceivedObjectSnapshot directCustomPlayer =
                GenericObjectPerceptionCapture.captureTargetedEntity(customPlayer);
        assertEquals(PerceivedObjectKind.UNKNOWN, directCustomPlayer.objectKind());
        assertTrue(directCustomPlayer.unknownFields().contains(TargetEntityExclusion.REASON_PLAYER_TARGET_EXCLUDED));

        PerceivedObjectSnapshot rayCustomPlayer = GenericObjectPerceptionCapture.captureCrosshairTarget(
                level, viewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(PerceivedObjectKind.UNKNOWN, rayCustomPlayer.objectKind());
        assertTrue(rayCustomPlayer.unknownFields().contains(TargetEntityExclusion.REASON_PLAYER_TARGET_EXCLUDED));
    }

    @Test
    void occlusionZeroDistanceEyeInsideCompanionAmbiguityAndUnloadedBoundary() {
        StubLevel level = new StubLevel(registries);
        level.setChunkLoaded(0, 0, true);
        level.setChunkLoaded(1, 0, false);

        TestPlayer viewer = new TestPlayer(level, new BlockPos(8, 63, 8), -90.0F,
                new GameProfile(UUID.randomUUID(), "RayViewer"));
        viewer.setPos(8.5, 64.0, 8.5);
        viewer.setYRot(-90.0F); // +X
        viewer.setYHeadRot(-90.0F);
        viewer.setXRot(0.0F);

        // 1. Companion standing in front of Zombie -> UNKNOWN companion_self_excluded, NO fall-through
        AriaCompanionEntity companion = new AriaCompanionEntity(companionType, level);
        companion.setPos(10.0, 64.0, 8.5);
        Zombie behindZombie = new Zombie(EntityType.ZOMBIE, level);
        behindZombie.setPos(12.0, 64.0, 8.5);
        level.addEntity(companion);
        level.addEntity(behindZombie);

        PerceivedObjectSnapshot compBlocksZombie = GenericObjectPerceptionCapture.captureCrosshairTarget(
                level, viewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(PerceivedObjectKind.UNKNOWN, compBlocksZombie.objectKind());
        assertFalse(compBlocksZombie.isValidTarget());
        assertTrue(compBlocksZombie.unknownFields().contains(TargetEntityExclusion.REASON_COMPANION_SELF_EXCLUDED));

        // 2. Companion standing in front of unopened loot Chest -> companion_self_excluded, loot untouched
        level.clearEntities();
        level.addEntity(companion);
        BlockPos chestPos = new BlockPos(12, 65, 8);
        BlockState chestState = Blocks.CHEST.defaultBlockState();
        ChestBlockEntity lootChest = new ChestBlockEntity(chestPos, chestState);
        ResourceKey<LootTable> dungeonLoot = ResourceKey.create(
                Registries.LOOT_TABLE, ResourceLocation.parse("minecraft:chests/simple_dungeon"));
        lootChest.setLootTable(dungeonLoot, 77L);
        level.putBlock(chestPos, chestState, lootChest);

        PerceivedObjectSnapshot compBlocksChest = GenericObjectPerceptionCapture.captureCrosshairTarget(
                level, viewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(PerceivedObjectKind.UNKNOWN, compBlocksChest.objectKind());
        assertTrue(compBlocksChest.unknownFields().contains(TargetEntityExclusion.REASON_COMPANION_SELF_EXCLUDED));
        assertFalse(compBlocksChest.unknownFields().contains("unopened_loot_container_restricted"));
        assertEquals(dungeonLoot, lootChest.getLootTable());

        // 3. Player standing in front of Zombie & unopened loot Chest -> player_target_excluded, NO fall-through
        level.clearEntities();
        TestPlayer blockingPlayer = new TestPlayer(level, new BlockPos(10, 63, 8), 0.0F,
                new GameProfile(UUID.randomUUID(), "BlockingPlayer"));
        blockingPlayer.setPos(10.0, 64.0, 8.5);
        level.addEntity(blockingPlayer);
        level.addEntity(behindZombie);

        PerceivedObjectSnapshot playerBlocksZombieAndChest = GenericObjectPerceptionCapture.captureCrosshairTarget(
                level, viewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(PerceivedObjectKind.UNKNOWN, playerBlocksZombieAndChest.objectKind());
        assertTrue(playerBlocksZombieAndChest.unknownFields()
                .contains(TargetEntityExclusion.REASON_PLAYER_TARGET_EXCLUDED));

        // 4. Eye inside companion (dist == 0.0) with Zombie further along ray -> companion_self_excluded
        level.clearBlocks();
        level.clearEntities();
        AriaCompanionEntity enclosingCompanion = new AriaCompanionEntity(companionType, level);
        enclosingCompanion.setPos(8.5, 64.0, 8.5);
        assertTrue(
                enclosingCompanion.getBoundingBox().inflate(enclosingCompanion.getPickRadius())
                        .contains(viewer.getEyePosition()),
                "Test precondition: viewer eyePos must be inside companion AABB for dist == 0.0 regression");
        Zombie farZombie = new Zombie(EntityType.ZOMBIE, level);
        farZombie.setPos(11.0, 64.0, 8.5);
        level.addEntity(farZombie);
        level.addEntity(enclosingCompanion);

        PerceivedObjectSnapshot zeroDistEye = GenericObjectPerceptionCapture.captureCrosshairTarget(
                level, viewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(PerceivedObjectKind.UNKNOWN, zeroDistEye.objectKind());
        assertTrue(zeroDistEye.unknownFields().contains(TargetEntityExclusion.REASON_COMPANION_SELF_EXCLUDED));

        // 5. Ordinary Zombie in front of stone wall -> minecraft:zombie
        level.clearEntities();
        BlockPos wallPos = new BlockPos(12, 65, 8);
        level.putBlock(wallPos, Blocks.STONE.defaultBlockState(), null);
        Zombie frontZombie = new Zombie(EntityType.ZOMBIE, level);
        frontZombie.setPos(10.0, 64.0, 8.5);
        level.addEntity(frontZombie);

        PerceivedObjectSnapshot zombieBeforeWall = GenericObjectPerceptionCapture.captureCrosshairTarget(
                level, viewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(PerceivedObjectKind.ENTITY, zombieBeforeWall.objectKind());
        assertEquals("minecraft:zombie", zombieBeforeWall.registryId());

        // 6. Stone wall blocking Zombie -> minecraft:stone
        level.clearEntities();
        BlockPos frontWallPos = new BlockPos(10, 65, 8);
        level.putBlock(frontWallPos, Blocks.STONE.defaultBlockState(), null);
        Zombie behindWallZombie = new Zombie(EntityType.ZOMBIE, level);
        behindWallZombie.setPos(13.5, 64.0, 8.5);
        level.addEntity(behindWallZombie);

        PerceivedObjectSnapshot wallBlocksZombie = GenericObjectPerceptionCapture.captureCrosshairTarget(
                level, viewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(PerceivedObjectKind.BLOCK, wallBlocksZombie.objectKind());
        assertEquals("minecraft:stone", wallBlocksZombie.registryId());

        // 7. Ambiguous overlapping entities within 0.05 blocks -> target_ray_ambiguous regardless of entity order
        level.clearBlocks();
        level.clearEntities();
        Zombie zOverlap = new Zombie(EntityType.ZOMBIE, level);
        zOverlap.setPos(11.0, 64.0, 8.5);
        Skeleton sOverlap = new Skeleton(EntityType.SKELETON, level);
        sOverlap.setPos(11.02, 64.0, 8.5);
        level.addEntity(zOverlap);
        level.addEntity(sOverlap);

        PerceivedObjectSnapshot ambig1 = GenericObjectPerceptionCapture.captureCrosshairTarget(
                level, viewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(PerceivedObjectKind.UNKNOWN, ambig1.objectKind());
        assertTrue(ambig1.unknownFields().contains(TargetEntityExclusion.REASON_TARGET_RAY_AMBIGUOUS));

        level.clearEntities();
        level.addEntity(sOverlap);
        level.addEntity(zOverlap);
        PerceivedObjectSnapshot ambig2 = GenericObjectPerceptionCapture.captureCrosshairTarget(
                level, viewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(PerceivedObjectKind.UNKNOWN, ambig2.objectKind());
        assertTrue(ambig2.unknownFields().contains(TargetEntityExclusion.REASON_TARGET_RAY_AMBIGUOUS));

        // Companion overlapping Zombie within tie tolerance -> companion_self_excluded wins, never falls back
        level.clearEntities();
        level.addEntity(zOverlap);
        AriaCompanionEntity tiedCompanion = new AriaCompanionEntity(companionType, level);
        tiedCompanion.setPos(11.02, 64.0, 8.5);
        level.addEntity(tiedCompanion);
        PerceivedObjectSnapshot tiedExcl = GenericObjectPerceptionCapture.captureCrosshairTarget(
                level, viewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(PerceivedObjectKind.UNKNOWN, tiedExcl.objectKind());
        assertTrue(tiedExcl.unknownFields().contains(TargetEntityExclusion.REASON_COMPANION_SELF_EXCLUDED));

        // 8. Unloaded chunk boundary -> entry AABB stopLoc, chunk_unloaded, never loads chunk, never hits entity beyond
        level.clearEntities();
        viewer.setPos(14.5, 64.0, 8.5);
        Zombie beyondBoundaryZombie = new Zombie(EntityType.ZOMBIE, level);
        beyondBoundaryZombie.setPos(16.5, 64.0, 8.5); // minX = 16.2 > unloaded chunk entry x = 16.0
        level.addEntity(beyondBoundaryZombie);

        Vec3 eyePos = viewer.getEyePosition();
        Vec3 endPos = eyePos.add(viewer.getViewVector(1.0F).scale(6.0D));
        boolean[] hitUnloaded = new boolean[] {false};
        BlockHitResult boundaryClip = GenericObjectPerceptionCapture.clipLoadedBlocksOnly(
                level, viewer, eyePos, endPos, hitUnloaded);
        assertTrue(hitUnloaded[0]);
        assertEquals(16.0D, boundaryClip.getLocation().x, 1e-4,
                "clipLoadedBlocksOnly must stop at unloaded block entry AABB (x=16.0), not block center");

        int chunkCallsBefore = level.getChunkCallCount();
        PerceivedObjectSnapshot unloadedAim = GenericObjectPerceptionCapture.captureCrosshairTarget(
                level, viewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(chunkCallsBefore, level.getChunkCallCount(),
                "Crosshair raycast must never call getChunk on unloaded chunks");
        assertEquals(PerceivedObjectKind.UNKNOWN, unloadedAim.objectKind());
        assertTrue(unloadedAim.unknownFields().contains("chunk_unloaded"));
    }

    @Test
    void negativeControlsAndSyntheticUnseenNamespaceRemainValid() {
        StubLevel level = new StubLevel(registries);

        // 1. Zombie custom-named "Aria" -> still identified as ENTITY minecraft:zombie (never excluded by name)
        Zombie namedAriaZombie = new Zombie(EntityType.ZOMBIE, level);
        namedAriaZombie.setCustomName(Component.literal("Aria"));
        assertEquals(
                TargetEntityExclusion.ExclusionKind.NONE,
                TargetEntityExclusion.classifyExcludedEntity(namedAriaZombie));
        PerceivedObjectSnapshot ariaZombieSnap =
                GenericObjectPerceptionCapture.captureTargetedEntity(namedAriaZombie);
        assertEquals(PerceivedObjectKind.ENTITY, ariaZombieSnap.objectKind());
        assertEquals("minecraft:zombie", ariaZombieSnap.registryId());
        assertEquals("Zombie", ariaZombieSnap.displayName());
        assertTrue(ariaZombieSnap.isValidTarget());

        // 2. Item named "Ember Lantern" -> still valid ITEM and never excluded by ExplorationObservation filter
        ItemStack lanternStack = new ItemStack(syntheticEmberLanternItem, 1);
        PerceivedObjectSnapshot lanternSnap = GenericObjectPerceptionCapture.captureHeldOrInspectItem(lanternStack);
        assertEquals(PerceivedObjectKind.ITEM, lanternSnap.objectKind());
        assertEquals("w3_test:ember_lantern", lanternSnap.registryId());
        assertEquals("Ember Lantern", lanternSnap.displayName());
        assertTrue(lanternSnap.isValidTarget());

        ExplorationObservation lanternItemObs = new ExplorationObservation(
                ObservationKind.ITEM_OBSERVED, "w3_test:ember_lantern", "Ember Lantern", "w3_test",
                "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED,
                VisibilityLevel.PUBLIC, 1000L, 1000L, 1, "item_observed");
        ExplorationObservation lanternBlockObs = new ExplorationObservation(
                ObservationKind.BLOCK_OBSERVED, "w3_test:ember_lantern", "Ember Lantern", "w3_test",
                "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED,
                VisibilityLevel.PUBLIC, 1000L, 1000L, 1, "block_targeted");
        assertFalse(TargetEntityExclusion.isExcludedObservation(lanternItemObs, true));
        assertFalse(TargetEntityExclusion.isExcludedObservation(lanternBlockObs, true));

        // 3. Synthetic invented unseen-namespace entity "unseen_lore:astral_hound" -> ENTITY with INFERRED ownership
        Wolf syntheticHound = new Wolf(syntheticUnseenHoundType, level);
        assertEquals(
                TargetEntityExclusion.ExclusionKind.NONE,
                TargetEntityExclusion.classifyExcludedEntity(syntheticHound));
        PerceivedObjectSnapshot houndSnap = GenericObjectPerceptionCapture.captureTargetedEntity(syntheticHound);
        assertEquals(PerceivedObjectKind.ENTITY, houndSnap.objectKind());
        assertEquals("unseen_lore:astral_hound", houndSnap.registryId());
        assertEquals("unseen_lore", houndSnap.namespace());
        assertEquals(OwnershipConfidence.INFERRED, houndSnap.ownership().confidence());
        assertTrue(houndSnap.isValidTarget());
    }

    @Test
    void recorderHydrationFiltersLegacyCompanionAndTurnEvidenceFallsBackCleanlyToHeldItem() {
        UUID playerUuid = UUID.randomUUID();
        SessionContext session = new SessionContext("sess-w3-unit", "save-w3-unit", playerUuid.toString());

        // 1. ExplorationObservationRecorder.hydrateFilteredObservations filters persisted legacy & current exclusions
        SaveScopedExplorationService explorationService =
                new SaveScopedExplorationService(new DefaultInformationVisibilityPolicy());
        ExplorationObservationRecorder recorder = new ExplorationObservationRecorder(explorationService, false);

        ExplorationObservation legacyCompanion = new ExplorationObservation(
                ObservationKind.ENTITY_ENCOUNTERED, "aria:aria_companion", "Aria", "aria",
                "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED,
                VisibilityLevel.PUBLIC, 100L, 100L, 1, "legacy");
        ExplorationObservation canonicalCompanion = new ExplorationObservation(
                ObservationKind.ENTITY_ENCOUNTERED, "aria:companion", "Aria", "aria",
                "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED,
                VisibilityLevel.PUBLIC, 200L, 200L, 1, "canonical");
        ExplorationObservation playerObs = new ExplorationObservation(
                ObservationKind.ENTITY_ENCOUNTERED, "minecraft:player", "Player", "minecraft",
                "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED,
                VisibilityLevel.PUBLIC, 300L, 300L, 1, "player");
        ExplorationObservation zombieObs = new ExplorationObservation(
                ObservationKind.ENTITY_ENCOUNTERED, "minecraft:zombie", "Zombie", "minecraft",
                "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED,
                VisibilityLevel.PUBLIC, 400L, 400L, 1, "entity_encountered");
        ExplorationObservation emberLanternObs = new ExplorationObservation(
                ObservationKind.ITEM_OBSERVED, "w3_test:ember_lantern", "Ember Lantern", "w3_test",
                "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED,
                VisibilityLevel.PUBLIC, 500L, 500L, 1, "item_observed");

        List<ExplorationObservation> persistedImmutable = List.of(
                legacyCompanion, canonicalCompanion, playerObs, zombieObs, emberLanternObs);
        recorder.hydrateFilteredObservations(persistedImmutable, session);

        List<ExplorationObservation> hydrated = explorationService.getVisibleObservations(session, null, 32);
        List<String> hydratedIds = hydrated.stream().map(ExplorationObservation::registryId).toList();
        assertEquals(2, hydrated.size());
        assertTrue(hydratedIds.contains("minecraft:zombie"));
        assertTrue(hydratedIds.contains("w3_test:ember_lantern"));
        assertFalse(hydratedIds.contains("aria:aria_companion"));
        assertFalse(hydratedIds.contains("aria:companion"));
        assertFalse(hydratedIds.contains("minecraft:player"));
        assertEquals(5, persistedImmutable.size(), "Persisted source records must remain untouched");

        // 2. DefaultTurnEvidenceProvider + ObjectTargetingResolver with companion-occluded sight target
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(
                new RuntimeKnowledgeCapture(
                        1L,
                        1_000_000L,
                        List.of(new ItemIdentity(
                                "minecraft:diamond_pickaxe", "minecraft", "diamond_pickaxe",
                                "Diamond Pickaxe", "", List.of(), true)),
                        Map.of(),
                        List.of(),
                        List.of(),
                        true,
                        List.of(),
                        List.of()));
        try {
            SaveScopedInventoryService inventoryService =
                    new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy());
            DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                    knowledge, inventoryService, new DefaultInformationVisibilityPolicy(),
                    null, new DefaultExternalKnowledgeLookupService(), explorationService);

            PerceivedObjectSnapshot occludedUnknown =
                    PerceivedObjectSnapshot.unknown(TargetEntityExclusion.REASON_COMPANION_SELF_EXCLUDED);

            // Empty-handed + companion-occluded -> NO_HAND_OR_SIGHT_TARGET, zero companion/zombie leak
            TurnGameContextCapture emptyHandOccluded = new TurnGameContextCapture(
                    MainHandCaptureResult.empty("minecraft:overworld", 1_000L),
                    null, List.of(), List.of(),
                    com.aria.companion.protocol.EvidenceStatus.VERIFIED_CURRENT,
                    "none", "", "", null, null, null, null, null,
                    1_000L, "minecraft:overworld",
                    List.of(TargetEntityExclusion.REASON_COMPANION_SELF_EXCLUDED),
                    null, occludedUnknown, "minecraft:plains");

            ObjectTargetingResolver.TargetingResolution emptyRes =
                    ObjectTargetingResolver.resolve("What is this?", emptyHandOccluded, knowledge);
            assertEquals(ObjectTargetingResolver.ResolutionStatus.NO_HAND_OR_SIGHT_TARGET, emptyRes.status());
            assertFalse(emptyRes.hasResolvedTarget());
            assertTrue(emptyRes.candidates().isEmpty());

            KnowledgeEvidenceBundle emptyBundle =
                    provider.resolveEvidence(session, "What is this?", emptyHandOccluded);
            assertTrue(emptyBundle.perceivedObjects().isEmpty());
            assertTrue(emptyBundle.externalLookupDescriptors().isEmpty());
            assertEquals("", emptyBundle.resolvedSubjectId());
            String emptyDump = emptyBundle.toString();
            assertFalse(emptyDump.contains("aria:companion"));
            assertFalse(emptyDump.contains("minecraft:zombie"));

            // Held Diamond Pickaxe + companion-occluded -> RESOLVED_HAND_ITEM fallback for EN + ZH
            ItemStack pickStack = new ItemStack(Items.DIAMOND_PICKAXE, 1);
            PerceivedObjectSnapshot heldPick = GenericObjectPerceptionCapture.captureHeldOrInspectItem(
                    pickStack, knowledge);
            TurnGameContextCapture heldOccluded = new TurnGameContextCapture(
                    MainHandCaptureResult.of(SnapshotCapture.summarizeMainHand(pickStack), "minecraft:overworld", 2_000L),
                    null, List.of(), List.of(),
                    com.aria.companion.protocol.EvidenceStatus.VERIFIED_CURRENT,
                    "none", "", "", null, null, null, null, null,
                    2_000L, "minecraft:overworld",
                    List.of(TargetEntityExclusion.REASON_COMPANION_SELF_EXCLUDED),
                    heldPick, occludedUnknown, "minecraft:plains");

            for (String query : List.of("What is this?", "这是什么？")) {
                ObjectTargetingResolver.TargetingResolution heldRes =
                        ObjectTargetingResolver.resolve(query, heldOccluded, knowledge);
                assertEquals(ObjectTargetingResolver.ResolutionStatus.RESOLVED_HAND_ITEM, heldRes.status(),
                        "Expected RESOLVED_HAND_ITEM for query: " + query);
                assertTrue(heldRes.hasResolvedTarget());
                assertEquals("minecraft:diamond_pickaxe", heldRes.primaryTarget().registryId());

                KnowledgeEvidenceBundle heldBundle = provider.resolveEvidence(session, query, heldOccluded);
                assertEquals(1, heldBundle.perceivedObjects().size());
                assertEquals("minecraft:diamond_pickaxe", heldBundle.perceivedObjects().get(0).registryId());
                assertEquals("minecraft:diamond_pickaxe", heldBundle.resolvedSubjectId());
                assertFalse(heldBundle.toString().contains("aria:companion"));
                assertFalse(heldBundle.toString().contains("minecraft:zombie"));
            }

            // Explicit sight-only query does NOT fall back to held item when sight is companion-occluded
            ObjectTargetingResolver.TargetingResolution sightOnlyRes =
                    ObjectTargetingResolver.resolve("What am I looking at?", heldOccluded, knowledge);
            assertEquals(ObjectTargetingResolver.ResolutionStatus.NO_SIGHT_TARGET, sightOnlyRes.status());
            assertFalse(sightOnlyRes.hasResolvedTarget());
        } finally {
            knowledge.shutdown();
        }
    }

    @Test
    void boatCoPassengersAndZeroTUnloadedBoundaryPreserveCleanEvidence() {
        // 1. Same-Boat co-passengers: companion & player occlude Zombie; non-occluding control skips Boat
        StubLevel boatLevel = new StubLevel(registries);
        boatLevel.setChunkLoaded(0, 0, true);
        Boat boat = new Boat(EntityType.BOAT, boatLevel);
        boat.setPos(8.875, 64.0, 8.5);
        TestPlayer boatViewer = new TestPlayer(boatLevel, new BlockPos(8, 64, 8), -90.0F,
                new GameProfile(UUID.randomUUID(), "BoatViewer"));
        AriaCompanionEntity boatCompanion = new AriaCompanionEntity(companionType, boatLevel);
        assertTrue(boatViewer.startRiding(boat, true));
        assertTrue(boatCompanion.startRiding(boat, true));
        boatViewer.setPos(8.5, 64.0, 8.5);
        boatViewer.setYRot(-90.0F);
        boatViewer.setYHeadRot(-90.0F);
        boatViewer.setXRot(0.0F);
        boatCompanion.setPos(9.25, 64.0, 8.5);
        assertSame(boat, boatViewer.getRootVehicle());
        assertSame(boatViewer.getRootVehicle(), boatCompanion.getRootVehicle());
        assertFalse(boatCompanion.canRiderInteract());

        Zombie behindZombie = new Zombie(EntityType.ZOMBIE, boatLevel);
        behindZombie.setPos(11.5, 64.0, 8.5);
        boatLevel.addEntity(boat);
        boatLevel.addEntity(boatCompanion);
        boatLevel.addEntity(behindZombie);

        PerceivedObjectSnapshot boatCompSnap = GenericObjectPerceptionCapture.captureCrosshairTarget(
                boatLevel, boatViewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(PerceivedObjectKind.UNKNOWN, boatCompSnap.objectKind());
        assertTrue(boatCompSnap.unknownFields().contains(TargetEntityExclusion.REASON_COMPANION_SELF_EXCLUDED));

        // Player co-passenger in same Boat -> player_target_excluded (no fall-through to Zombie)
        boatCompanion.stopRiding();
        boatLevel.clearEntities();
        TestPlayer coPlayer = new TestPlayer(boatLevel, new BlockPos(9, 64, 8), 0.0F,
                new GameProfile(UUID.randomUUID(), "BoatCoPlayer"));
        assertTrue(coPlayer.startRiding(boat, true));
        coPlayer.setPos(9.25, 64.0, 8.5);
        assertSame(boat, coPlayer.getRootVehicle());
        assertFalse(coPlayer.canRiderInteract());
        boatLevel.addEntity(boat);
        boatLevel.addEntity(coPlayer);
        boatLevel.addEntity(behindZombie);

        PerceivedObjectSnapshot boatPlayerSnap = GenericObjectPerceptionCapture.captureCrosshairTarget(
                boatLevel, boatViewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(PerceivedObjectKind.UNKNOWN, boatPlayerSnap.objectKind());
        assertTrue(boatPlayerSnap.unknownFields().contains(TargetEntityExclusion.REASON_PLAYER_TARGET_EXCLUDED));

        // Non-occluding Boat co-passenger control: Boat sits directly on +X ray while co-passenger is behind viewer
        boat.setPos(9.25, 65.1, 8.5);
        assertTrue(boat.isPickable() && !boat.canRiderInteract());
        coPlayer.setPos(7.75, 64.0, 8.5);
        PerceivedObjectSnapshot nonOccludingPlayerCtrl = GenericObjectPerceptionCapture.captureCrosshairTarget(
                boatLevel, boatViewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(PerceivedObjectKind.ENTITY, nonOccludingPlayerCtrl.objectKind());
        assertEquals("minecraft:zombie", nonOccludingPlayerCtrl.registryId());

        coPlayer.stopRiding();
        assertTrue(boatCompanion.startRiding(boat, true));
        boatCompanion.setPos(7.75, 64.0, 8.5);
        boatLevel.clearEntities();
        boatLevel.addEntity(boat);
        boatLevel.addEntity(boatCompanion);
        boatLevel.addEntity(behindZombie);
        PerceivedObjectSnapshot nonOccludingCompCtrl = GenericObjectPerceptionCapture.captureCrosshairTarget(
                boatLevel, boatViewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(PerceivedObjectKind.ENTITY, nonOccludingCompCtrl.objectKind());
        assertEquals("minecraft:zombie", nonOccludingCompCtrl.registryId());

        // 2. Zero-t unloaded chunk boundary vs foreground hit control
        StubLevel boundaryLevel = new StubLevel(registries);
        boundaryLevel.setChunkLoaded(0, 0, false);
        boundaryLevel.setChunkLoaded(1, 0, true);
        boundaryLevel.setChunkLoaded(0, 1, true);
        boundaryLevel.setChunkLoaded(1, 1, true);
        TestPlayer boundaryViewer = new TestPlayer(boundaryLevel, new BlockPos(16, 64, 15), 45.0F,
                new GameProfile(UUID.randomUUID(), "BoundaryViewer"));
        boundaryViewer.setPos(16.0, 64.0, 15.9);
        boundaryViewer.setYRot(45.0F);
        boundaryViewer.setYHeadRot(45.0F);
        boundaryViewer.setXRot(0.0F);
        Zombie loadedChunkZombie = new Zombie(EntityType.ZOMBIE, boundaryLevel);
        loadedChunkZombie.setPos(15.8, 64.0, 16.4);
        boundaryLevel.addEntity(loadedChunkZombie);

        Vec3 eyePos = boundaryViewer.getEyePosition();
        Vec3 endPos = eyePos.add(boundaryViewer.getViewVector(1.0F).scale(5.0D));
        boolean[] hitUnloaded = new boolean[] {false};
        BlockHitResult zeroTClip = GenericObjectPerceptionCapture.clipLoadedBlocksOnly(
                boundaryLevel, boundaryViewer, eyePos, endPos, hitUnloaded);
        assertTrue(hitUnloaded[0]);
        assertTrue(eyePos.distanceTo(zeroTClip.getLocation()) < 1.0e-6,
                "Zero-t unloaded clip must terminate at eyePos, got " + zeroTClip.getLocation());

        int chunkCallsBefore = boundaryLevel.getChunkCallCount();
        PerceivedObjectSnapshot boundarySnap = GenericObjectPerceptionCapture.captureCrosshairTarget(
                boundaryLevel, boundaryViewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(chunkCallsBefore, boundaryLevel.getChunkCallCount());
        assertEquals(PerceivedObjectKind.UNKNOWN, boundarySnap.objectKind());
        assertTrue(boundarySnap.unknownFields().contains("chunk_unloaded"));

        // Ordinary foreground hit strictly before unloaded chunk (0,0) -> ENTITY minecraft:zombie
        boundaryViewer.setPos(17.2, 64.0, 14.7);
        Zombie foregroundZombie = new Zombie(EntityType.ZOMBIE, boundaryLevel);
        foregroundZombie.setPos(16.6, 64.0, 15.3);
        boundaryLevel.clearEntities();
        boundaryLevel.addEntity(foregroundZombie);
        PerceivedObjectSnapshot foregroundHit = GenericObjectPerceptionCapture.captureCrosshairTarget(
                boundaryLevel, boundaryViewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(chunkCallsBefore, boundaryLevel.getChunkCallCount());
        assertEquals(PerceivedObjectKind.ENTITY, foregroundHit.objectKind());
        assertEquals("minecraft:zombie", foregroundHit.registryId());

        // t >= 1.0 endpoint touching unloaded chunk (1,0): preserves endPos for foreground Zombie, open-air is chunk_unloaded
        StubLevel endBoundaryLevel = new StubLevel(registries);
        endBoundaryLevel.setChunkLoaded(0, 0, true);
        endBoundaryLevel.setChunkLoaded(1, 0, false);
        TestPlayer endViewer = new TestPlayer(endBoundaryLevel, new BlockPos(10, 64, 8), -90.0F,
                new GameProfile(UUID.randomUUID(), "EndBoundaryViewer"));
        endViewer.setPos(10.0, 64.0, 8.5);
        endViewer.setYRot(-90.0F);
        endViewer.setYHeadRot(-90.0F);
        endViewer.setXRot(0.0F);
        Vec3 endEye = endViewer.getEyePosition();
        Vec3 endReach = endEye.add(endViewer.getViewVector(1.0F).scale(6.0D));
        boolean[] endHitUnloaded = new boolean[] {false};
        BlockHitResult endBoundaryClip = GenericObjectPerceptionCapture.clipLoadedBlocksOnly(
                endBoundaryLevel, endViewer, endEye, endReach, endHitUnloaded);
        assertTrue(endHitUnloaded[0]);
        assertTrue(endBoundaryClip.getLocation().x >= 16.0D - 1.0e-6,
                "Endpoint-touching unloaded clip must preserve endPos, got " + endBoundaryClip.getLocation());

        int endChunkCallsBefore = endBoundaryLevel.getChunkCallCount();
        PerceivedObjectSnapshot openAirEndBoundary = GenericObjectPerceptionCapture.captureCrosshairTarget(
                endBoundaryLevel, endViewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(endChunkCallsBefore, endBoundaryLevel.getChunkCallCount());
        assertEquals(PerceivedObjectKind.UNKNOWN, openAirEndBoundary.objectKind());
        assertTrue(openAirEndBoundary.unknownFields().contains("chunk_unloaded"));

        Zombie loadedForegroundZombie = new Zombie(EntityType.ZOMBIE, endBoundaryLevel);
        loadedForegroundZombie.setPos(13.0, 64.0, 8.5);
        endBoundaryLevel.addEntity(loadedForegroundZombie);
        PerceivedObjectSnapshot endBoundaryForeground = GenericObjectPerceptionCapture.captureCrosshairTarget(
                endBoundaryLevel, endViewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(endChunkCallsBefore, endBoundaryLevel.getChunkCallCount());
        assertEquals(PerceivedObjectKind.ENTITY, endBoundaryForeground.objectKind());
        assertEquals("minecraft:zombie", endBoundaryForeground.registryId());

        // 3. Non-leak through TurnGameContextCapture, ObjectTargetingResolver, DefaultTurnEvidenceProvider & Recorder
        assertTurnAndRecorderNonLeak(
                boatCompSnap, TargetEntityExclusion.REASON_COMPANION_SELF_EXCLUDED,
                boatPlayerSnap, TargetEntityExclusion.REASON_PLAYER_TARGET_EXCLUDED,
                boundarySnap, "chunk_unloaded");
    }

    private static void assertTurnAndRecorderNonLeak(
            PerceivedObjectSnapshot snap1, String reason1,
            PerceivedObjectSnapshot snap2, String reason2,
            PerceivedObjectSnapshot snap3, String reason3) {
        UUID playerUuid = UUID.randomUUID();
        SessionContext session = new SessionContext("sess-w3-s2", "save-w3-s2", playerUuid.toString());
        SaveScopedExplorationService explorationService =
                new SaveScopedExplorationService(new DefaultInformationVisibilityPolicy());
        ExplorationObservationRecorder recorder = new ExplorationObservationRecorder(explorationService, false);
        recorder.hydrateFilteredObservations(List.of(
                new ExplorationObservation(
                        ObservationKind.ENTITY_ENCOUNTERED, "aria:aria_companion", "Aria", "aria",
                        "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED,
                        VisibilityLevel.PUBLIC, 100L, 100L, 1, "legacy"),
                new ExplorationObservation(
                        ObservationKind.ENTITY_ENCOUNTERED, "aria:companion", "Aria", "aria",
                        "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED,
                        VisibilityLevel.PUBLIC, 200L, 200L, 1, "canonical"),
                new ExplorationObservation(
                        ObservationKind.ENTITY_ENCOUNTERED, "minecraft:player", "Player", "minecraft",
                        "minecraft:overworld", "minecraft:plains", EncounterState.OBSERVED,
                        VisibilityLevel.PUBLIC, 300L, 300L, 1, "player")),
                session);
        assertTrue(explorationService.getVisibleObservations(session, null, 32).isEmpty());

        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(
                new RuntimeKnowledgeCapture(1L, 1_000_000L, List.of(), Map.of(), List.of(), List.of(), true,
                        List.of(), List.of()));
        try {
            DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                    knowledge, new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy()),
                    new DefaultInformationVisibilityPolicy(), null,
                    new DefaultExternalKnowledgeLookupService(), explorationService);
            for (Map.Entry<PerceivedObjectSnapshot, String> entry : List.of(
                    Map.entry(snap1, reason1),
                    Map.entry(snap2, reason2),
                    Map.entry(snap3, reason3))) {
                TurnGameContextCapture ctx = new TurnGameContextCapture(
                        MainHandCaptureResult.empty("minecraft:overworld", 1_000L),
                        null, List.of(), List.of(),
                        com.aria.companion.protocol.EvidenceStatus.VERIFIED_CURRENT,
                        "none", "", "", null, null, null, null, null,
                        1_000L, "minecraft:overworld", List.of(entry.getValue()),
                        null, entry.getKey(), "minecraft:plains");
                ObjectTargetingResolver.TargetingResolution res =
                        ObjectTargetingResolver.resolve("What am I looking at?", ctx, knowledge);
                ObjectTargetingResolver.ResolutionStatus expectedStatus = "chunk_unloaded".equals(entry.getValue())
                        ? ObjectTargetingResolver.ResolutionStatus.UNAVAILABLE
                        : ObjectTargetingResolver.ResolutionStatus.NO_SIGHT_TARGET;
                assertEquals(expectedStatus, res.status());
                assertFalse(res.hasResolvedTarget());
                KnowledgeEvidenceBundle bundle = provider.resolveEvidence(session, "What is this?", ctx);
                assertTrue(bundle.perceivedObjects().isEmpty());
                assertEquals("", bundle.resolvedSubjectId());
                String dump = bundle.toString();
                assertFalse(dump.contains("minecraft:zombie"));
                assertFalse(dump.contains("aria:companion"));
                assertFalse(dump.contains("minecraft:player"));
            }
        } finally {
            knowledge.shutdown();
        }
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

    private static final class TestCustomTypePlayer extends Player {
        TestCustomTypePlayer(Level level, BlockPos pos, float yRot, GameProfile profile) {
            super(level, pos, yRot, profile);
        }

        @Override
        public EntityType<?> getType() {
            return customPlayerEntityType;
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
        private final AtomicInteger chunkCallCount = new AtomicInteger(0);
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
                    chunkCallCount.incrementAndGet();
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

        int getChunkCallCount() {
            return chunkCallCount.get();
        }

        void setChunkLoaded(int chunkX, int chunkZ, boolean loaded) {
            long key = ChunkPos.asLong(chunkX, chunkZ);
            if (loaded) {
                unloadedChunks.remove(key);
            } else {
                unloadedChunks.add(key);
            }
        }

        void putBlock(BlockPos pos, BlockState state, BlockEntity be) {
            BlockPos imm = pos.immutable();
            blocks.put(imm, state);
            if (be != null) {
                be.setLevel(this);
                blockEntities.put(imm, be);
            }
        }

        void clearBlocks() {
            blocks.clear();
            blockEntities.clear();
        }

        void addEntity(Entity e) {
            entities.add(e);
        }

        void clearEntities() {
            entities.clear();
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
