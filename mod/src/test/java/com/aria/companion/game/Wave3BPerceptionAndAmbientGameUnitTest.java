package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.protocol.AmbientReactionRequest;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExplorationObservation.ObservationKind;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.OwnershipConfidence;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.mojang.authlib.GameProfile;
import com.mojang.serialization.Lifecycle;
import java.lang.reflect.Field;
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
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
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
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.util.RandomSource;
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
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.animal.Wolf;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionBrewing;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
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
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.ticks.BlackholeTickAccess;
import net.minecraft.world.ticks.LevelTickAccess;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.common.CommonHooks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Pure JUnit 5 game-layer verification suite for Wave 3B:
 * - {@link NearbyConeEntityCapture}
 * - {@link PinnedTargetReconciler} + {@link SnapshotCapture#captureTurnContextOnServerThread}
 * - {@link AmbientObservationTracker}
 * - {@link McRegistrationHooks#wrapUiCallbackForTest}
 * - {@link ExplorationObservationRecorder} non-recording of unverified/past pinned targets
 */
class Wave3BPerceptionAndAmbientGameUnitTest {

    private static RegistryAccess.Frozen registries;
    private static EntityType<AriaCompanionEntity> companionType;
    private static EntityType<Zombie> voidStalkerType;
    private static EntityType<Cow> starCalfType;
    private static EntityType<?> customPlayerType;
    private static Block starAltarBlock;
    private static Block starChestBlock;
    private static Holder<Biome> plainsBiome;
    private static Holder<Biome> cherryBiome;
    private static Object sunUnsafe;
    private static java.lang.reflect.Method allocateInstance;

    private final List<LocalModpackKnowledgeService> knowledgeServices = new ArrayList<>();

    @BeforeAll
    @SuppressWarnings("unchecked")
    static synchronized void bootstrapRegistries() throws Exception {
        SharedConstants.tryDetectVersion();
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        Bootstrap.bootStrap();

        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field theUnsafeField = unsafeClass.getDeclaredField("theUnsafe");
        theUnsafeField.setAccessible(true);
        sunUnsafe = theUnsafeField.get(null);
        allocateInstance = unsafeClass.getMethod("allocateInstance", Class.class);

        ResourceLocation companionKey = ResourceLocation.parse("aria:companion");
        if (AriaEntities.ARIA_COMPANION.isBound()) {
            companionType = AriaEntities.ARIA_COMPANION.get();
        } else if (BuiltInRegistries.ENTITY_TYPE.containsKey(companionKey)) {
            companionType = (EntityType<AriaCompanionEntity>) BuiltInRegistries.ENTITY_TYPE.get(companionKey);
        } else {
            companionType = registerEntityType(
                    companionKey,
                    () -> EntityType.Builder.of(AriaCompanionEntity::new, MobCategory.CREATURE)
                            .sized(0.6F, 1.8F)
                            .eyeHeight(1.62F)
                            .build("companion"));
        }

        ResourceLocation stalkerKey = ResourceLocation.parse("astral_fauna:void_stalker");
        if (BuiltInRegistries.ENTITY_TYPE.containsKey(stalkerKey)) {
            voidStalkerType = (EntityType<Zombie>) BuiltInRegistries.ENTITY_TYPE.get(stalkerKey);
        } else {
            voidStalkerType = registerEntityType(
                    stalkerKey,
                    () -> EntityType.Builder.<Zombie>of((type, lvl) -> new Zombie(type, lvl), MobCategory.MONSTER)
                            .sized(0.6F, 1.95F)
                            .build("void_stalker"));
        }

        ResourceLocation customPlayerKey = ResourceLocation.parse("astral_fauna:synthetic_player");
        if (BuiltInRegistries.ENTITY_TYPE.containsKey(customPlayerKey)) {
            customPlayerType = BuiltInRegistries.ENTITY_TYPE.get(customPlayerKey);
        } else {
            customPlayerType = registerEntityType(
                    customPlayerKey,
                    () -> EntityType.Builder.createNothing(MobCategory.MISC)
                            .sized(0.6F, 1.8F)
                            .build("synthetic_player"));
        }

        ResourceLocation starCalfKey = ResourceLocation.parse("astral_fauna:star_calf");
        if (BuiltInRegistries.ENTITY_TYPE.containsKey(starCalfKey)) {
            starCalfType = (EntityType<Cow>) BuiltInRegistries.ENTITY_TYPE.get(starCalfKey);
        } else {
            starCalfType = registerEntityType(
                    starCalfKey,
                    () -> EntityType.Builder.<Cow>of((type, lvl) -> new Cow(type, lvl), MobCategory.CREATURE)
                            .sized(0.9F, 1.4F)
                            .build("star_calf"));
        }

        ResourceLocation altarKey = ResourceLocation.parse("lumina_flora:star_altar");
        if (BuiltInRegistries.BLOCK.containsKey(altarKey)) {
            starAltarBlock = BuiltInRegistries.BLOCK.get(altarKey);
        } else {
            if (BuiltInRegistries.BLOCK instanceof MappedRegistry<Block> mapped) {
                mapped.unfreeze();
            }
            try {
                starAltarBlock = Registry.register(
                        BuiltInRegistries.BLOCK,
                        altarKey,
                        new Block(BlockBehaviour.Properties.of()) {
                            @Override
                            public net.minecraft.network.chat.MutableComponent getName() {
                                return Component.literal("Star Altar");
                            }
                        });
            } finally {
                BuiltInRegistries.BLOCK.freeze();
            }
        }

        ResourceLocation starChestKey = ResourceLocation.parse("lumina_flora:star_chest");
        if (BuiltInRegistries.BLOCK.containsKey(starChestKey)) {
            starChestBlock = BuiltInRegistries.BLOCK.get(starChestKey);
        } else {
            if (BuiltInRegistries.BLOCK instanceof MappedRegistry<Block> mapped) {
                mapped.unfreeze();
            }
            try {
                starChestBlock = Registry.register(
                        BuiltInRegistries.BLOCK,
                        starChestKey,
                        new TestModdedChestBlock(BlockBehaviour.Properties.of()));
            } finally {
                BuiltInRegistries.BLOCK.freeze();
            }
        }

        Field forgeAttrsField = CommonHooks.class.getDeclaredField("FORGE_ATTRIBUTES");
        forgeAttrsField.setAccessible(true);
        Map<EntityType<? extends LivingEntity>, AttributeSupplier> forgeAttrs =
                (Map<EntityType<? extends LivingEntity>, AttributeSupplier>) forgeAttrsField.get(null);
        if (!DefaultAttributes.hasSupplier(companionType)) {
            forgeAttrs.put(companionType, AriaCompanionEntity.createAttributes().build());
        }
        if (!DefaultAttributes.hasSupplier(voidStalkerType)) {
            forgeAttrs.put(voidStalkerType, Zombie.createAttributes().build());
        }
        if (!DefaultAttributes.hasSupplier(starCalfType)) {
            forgeAttrs.put(starCalfType, Cow.createAttributes().build());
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

        Registry<Biome> biomeReg = registries.registryOrThrow(Registries.BIOME);
        plainsBiome = biomeReg.getHolderOrThrow(Biomes.PLAINS);
        cherryBiome = biomeReg.getHolderOrThrow(Biomes.CHERRY_GROVE);
    }

    @AfterEach
    void tearDown() {
        for (LocalModpackKnowledgeService k : knowledgeServices) {
            try {
                k.shutdown();
            } catch (Exception ignored) {
                // Best-effort cleanup.
            }
        }
        knowledgeServices.clear();
        ActiveCompanionRegistry.clearAll();
    }

    @Test
    void nearbyCaptureKeepsTamingStateAndOnlyBarePublicVariantKeys() {
        StubLevel level = new StubLevel(registries);
        level.setChunkLoaded(0, 0, true);
        Cow viewer = new Cow(EntityType.COW, level);
        viewer.setPos(2.5D, 64.0D, 8.5D);
        Wolf wolf = new Wolf(EntityType.WOLF, level);
        wolf.setPos(4.5D, 64.0D, 8.5D);
        level.addEntity(wolf);
        String variantKey = "astral_fauna.star_calf_breed.silver$spotted_mountain_forest_lake";
        Cow calf = new Cow(starCalfType, level) {
            @Override
            protected Component getTypeName() {
                return Component.translatable(variantKey);
            }
        };
        // A two-digit distance and a 64-character key overflow the hint with living_entity.
        calf.setPos(14.5D, 64.0D, 12.5D);
        level.addEntity(calf);
        List<PerceivedObjectSnapshot> nearby = NearbyConeEntityCapture.capture(level, viewer, null);
        assertEquals(2, nearby.size());
        assertTrue(nearby.getFirst().interactionHint().contains("tamable(untamed)"));
        assertTrue(nearby.getFirst().interactionHint().contains("格"));
        String hint = nearby.getLast().interactionHint();
        assertTrue(hint.contains("variant=" + variantKey), hint);
        assertTrue(hint.length() <= 96);
        assertFalse(hint.contains("living_entity"));
        assertFalse(nearby.getLast().displayName().contains(variantKey));
        assertFalse(nearby.getLast().translationKey().contains(variantKey));
        assertEquals(PerceivedObjectSnapshot.AGGRESSION_UNKNOWN, nearby.getLast().behaviorOrAggressionState());
        wolf.setTame(true, false);
        wolf.setTarget(calf);
        assertTrue(GenericObjectPerceptionCapture.captureTargetedEntity(wolf).interactionHint().contains("tamable(tamed)"));

        calf.setCustomName(Component.translatable("astral_fauna.star_calf_breed.secret"));
        PerceivedObjectSnapshot renamed = GenericObjectPerceptionCapture.captureTargetedEntity(calf);
        assertFalse(renamed.interactionHint().contains("variant="));
        assertFalse(renamed.toString().contains("secret"));
        for (Component unsafe : List.of(Component.literal("secret"), Component.translatable("other.secret"),
                Component.translatable(variantKey, "secret"), Component.translatable(variantKey).append("secret"),
                Component.translatable("astral_fauna.star_calf.12345678-1234-1234-1234-123456789012"),
                Component.translatable("astral_fauna.star_calf_secret"),
                Component.translatableWithFallback(variantKey, "secret"))) {
            Cow unsafeName = new Cow(starCalfType, level) {
                @Override
                protected Component getTypeName() {
                    return unsafe;
                }
            };
            PerceivedObjectSnapshot snapshot = GenericObjectPerceptionCapture.captureTargetedEntity(unsafeName);
            assertFalse(snapshot.interactionHint().contains("variant="));
            assertFalse(snapshot.toString().contains("secret"));
        }
    }

    @Test
    void nearbyConeEntityCaptureEnforces360ReachCapOrderingExclusionLoadedChunksAndLos() {
        StubLevel level = new StubLevel(registries);
        level.setChunkLoaded(0, 0, true);
        level.setChunkLoaded(1, 0, false); // x >= 16 unloaded

        TestPlayer viewer = new TestPlayer(
                level, new BlockPos(2, 64, 8), -90.0F, new GameProfile(UUID.randomUUID(), "ConeViewer"));
        viewer.setPos(2.5D, 64.0D, 8.5D);
        viewer.setYRot(-90.0F); // facing +X
        viewer.setYHeadRot(-90.0F);
        viewer.setXRot(0.0F);

        // Excluded entities: companion across all appearances, standard player, custom player subclass
        AriaCompanionEntity companion = new AriaCompanionEntity(companionType, level);
        companion.setActiveCharacter(PlanningCompanionId.EMBER);
        companion.setPos(4.0D, 64.0D, 8.5D);
        level.addEntity(companion);

        TestPlayer otherPlayer = new TestPlayer(
                level, new BlockPos(5, 64, 6), 0.0F, new GameProfile(UUID.randomUUID(), "OtherPlayer"));
        otherPlayer.setPos(5.0D, 64.0D, 6.5D);
        level.addEntity(otherPlayer);

        TestCustomPlayer customPlayer = new TestCustomPlayer(
                level, new BlockPos(5, 64, 10), 0.0F, new GameProfile(UUID.randomUUID(), "CustomPlayer"));
        customPlayer.setPos(5.0D, 64.0D, 10.5D);
        level.addEntity(customPlayer);

        // Entity occluded directly behind foreground companion along +X line of sight -> MUST be excluded!
        Zombie occludedByCompanion = new Zombie(voidStalkerType, level);
        occludedByCompanion.setPos(6.5D, 64.0D, 8.5D);
        level.addEntity(occludedByCompanion);

        // Entity occluded behind stone wall -> MUST be excluded!
        level.putBlock(new BlockPos(6, 65, 11), Blocks.STONE.defaultBlockState(), null);
        Zombie behindWall = new Zombie(voidStalkerType, level);
        behindWall.setPos(7.5D, 64.0D, 11.8D);
        level.addEntity(behindWall);

        // Entity in unloaded chunk (1,0) -> MUST be excluded with 0 getChunk calls!
        Zombie unloadedMob = new Zombie(voidStalkerType, level);
        unloadedMob.setPos(17.5D, 64.0D, 12.5D);
        level.addEntity(unloadedMob);

        // 9 visible valid entities in 360 deg (behind at -X, right side at +Z proving companion occlusion is per-entity,
        // left side at -Z, plus 6 forward in clear lanes avoiding companion/otherPlayer/customPlayer/stone)
        // so nearest-8 cap (MAX_ENTITIES = 8) drops the 9th farthest entity.
        double[] visibleX = {0.5D, 2.5D, 2.5D, 5.5D, 6.0D, 7.5D, 9.5D, 12.0D, 14.5D};
        double[] visibleZ = {8.5D, 11.0D, 5.5D, 7.2D, 10.0D, 6.5D, 10.5D, 4.5D, 12.5D};
        for (int i = 0; i < visibleX.length; i++) {
            Zombie z = new Zombie(i % 2 == 0 ? EntityType.ZOMBIE : voidStalkerType, level);
            z.setPos(visibleX[i], 64.0D, visibleZ[i]);
            level.addEntity(z);
        }

        List<PerceivedObjectSnapshot> captured = NearbyConeEntityCapture.capture(
                level, viewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());

        assertEquals(8, NearbyConeEntityCapture.MAX_ENTITIES);
        assertEquals(20.0D, NearbyConeEntityCapture.MAX_DISTANCE_BLOCKS);
        assertEquals(NearbyConeEntityCapture.MAX_ENTITIES, captured.size(),
                () -> "Must cap at 8 nearest visible 360-deg entities, got " + captured);
        assertEquals(0, level.getChunkCallCount(), "Must never call ChunkSource.getChunk");
        assertTrue(captured.stream().noneMatch(s -> "aria:companion".equals(s.registryId())
                || "minecraft:player".equals(s.registryId())
                || "astral_fauna:synthetic_player".equals(s.registryId())));
        // Nearest 8 correspond to visibleX[0..7]: behind (-X), side (+Z), then forward indices 2..7
        assertEquals("minecraft:zombie", captured.get(0).registryId());
        assertEquals("astral_fauna:void_stalker", captured.get(1).registryId());
        assertEquals("minecraft:zombie", captured.get(2).registryId());
        assertEquals("astral_fauna:void_stalker", captured.get(3).registryId());
        assertEquals("minecraft:zombie", captured.get(4).registryId());
        assertEquals("astral_fauna:void_stalker", captured.get(5).registryId());
        assertEquals("minecraft:zombie", captured.get(6).registryId());
        assertEquals("astral_fauna:void_stalker", captured.get(7).registryId());
        assertTrue(captured.stream().allMatch(s -> s.interactionHint() != null
                && !s.interactionHint().isBlank()
                && s.interactionHint().length() <= 96));
        assertEquals("正后方，约 2 格", captured.get(0).interactionHint());
        assertEquals("右侧，约 3 格", captured.get(1).interactionHint());

        // Now verify unloaded chunk exclusion with zero getChunk calls, then exact 20.0 included vs 20.1 excluded.
        level.clearEntities();
        level.clearBlocks();
        viewer.setPos(0.5D, 64.0D, 8.5D);
        level.setChunkLoaded(1, 0, false);

        // Place mob at x=15.5 (loaded chunk 0,0, dist 15.0) and unloaded mob at x=16.5 (unloaded chunk 1,0, dist 16.0)
        Zombie loadedEdge = new Zombie(voidStalkerType, level);
        loadedEdge.setPos(15.5D, 64.0D, 8.5D);
        Zombie unloadedEdge = new Zombie(EntityType.ZOMBIE, level);
        unloadedEdge.setPos(16.5D, 64.0D, 8.5D);
        level.addEntity(loadedEdge);
        level.addEntity(unloadedEdge);

        List<PerceivedObjectSnapshot> loadedOnly = NearbyConeEntityCapture.capture(
                level, viewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(1, loadedOnly.size());
        assertEquals("astral_fauna:void_stalker", loadedOnly.get(0).registryId());
        assertEquals(0, level.getChunkCallCount());

        // Exact 20.0 vs 20.1 when chunk (1,0) is loaded
        level.setChunkLoaded(1, 0, true);
        level.clearEntities();
        Zombie at20 = new Zombie(voidStalkerType, level);
        at20.setPos(20.5D, 64.0D, 8.5D); // distance == 20.0
        Zombie at20_1 = new Zombie(EntityType.ZOMBIE, level);
        at20_1.setPos(20.6D, 64.0D, 8.5D); // distance == 20.1
        level.addEntity(at20);
        level.addEntity(at20_1);
        List<PerceivedObjectSnapshot> boundary = NearbyConeEntityCapture.capture(
                level, viewer, GenericObjectPerceptionCapture.defaultOwnershipLookup());
        assertEquals(1, boundary.size());
        assertEquals("astral_fauna:void_stalker", boundary.get(0).registryId());
    }

    @Test
    void pinnedTargetReconcilerAndSnapshotCaptureEnforceValidationAndPastUnverifiedContracts()
            throws Exception {
        StubMinecraftServer server = createStubServer(true);
        StubServerLevel level = createStubServerLevel(server, Level.OVERWORLD, registries);
        level.setChunkLoaded(0, 0, true);
        level.setChunkLoaded(1, 0, false);

        ServerPlayer player = createStubServerPlayer(
                server, level, new GameProfile(UUID.randomUUID(), "PinPlayer"));
        player.setPos(4.5D, 64.0D, 8.5D);
        player.setYRot(-90.0F);
        player.setYHeadRot(-90.0F);
        player.setXRot(0.0F);

        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(emptyKnowledge(
                List.of(InstalledModMetadata.minimal("astral_fauna", "Astral Fauna", "1.0.0", "1.21.1", "neoforge", true)),
                10L));
        knowledgeServices.add(knowledge);
        SessionContext session = new SessionContext("sess-pin-1", "save-pin-1", player.getUUID().toString());
        long nowMs = 500_000L;

        // 1. Drop invalid/excluded/stale/wrong-dim/out-of-range/missing-pos-block pins
        assertTrue(PinnedTargetReconciler.reconcile(player, server, null, knowledge, null, nowMs, 0L).isEmpty());
        assertTrue(PinnedTargetReconciler.reconcile(player, server,
                new PinnedCrosshairTarget(PerceivedObjectKind.ENTITY, "aria:companion", "Aria", "aria",
                        6.0D, 64.0D, 8.5D, true, 1.5D, nowMs - 100L, ""),
                knowledge, null, nowMs, 0L).isEmpty());
        assertTrue(PinnedTargetReconciler.reconcile(player, server,
                new PinnedCrosshairTarget(PerceivedObjectKind.ENTITY, "minecraft:player", "Player", "minecraft",
                        6.0D, 64.0D, 8.5D, true, 1.5D, nowMs - 100L, ""),
                knowledge, null, nowMs, 0L).isEmpty());
        assertTrue(PinnedTargetReconciler.reconcile(player, server,
                new PinnedCrosshairTarget(PerceivedObjectKind.ENTITY, "astral_fauna:void_stalker", "Stalker", "astral_fauna",
                        6.0D, 64.0D, 8.5D, true, 1.5D, nowMs - 200_000L, ""),
                knowledge, null, nowMs, 0L).isEmpty());
        assertTrue(PinnedTargetReconciler.reconcile(player, server,
                new PinnedCrosshairTarget(PerceivedObjectKind.ENTITY, "astral_fauna:void_stalker", "Stalker", "astral_fauna",
                        6.0D, 64.0D, 8.5D, true, 1.5D, nowMs - 1_000L, "dim=minecraft:the_nether"),
                knowledge, null, nowMs, 0L).isEmpty());
        assertTrue(PinnedTargetReconciler.reconcile(player, server,
                new PinnedCrosshairTarget(PerceivedObjectKind.ENTITY, "astral_fauna:void_stalker", "Stalker", "astral_fauna",
                        60.0D, 64.0D, 8.5D, true, 55.0D, nowMs - 100L, ""),
                knowledge, null, nowMs, 0L).isEmpty());
        assertTrue(PinnedTargetReconciler.reconcile(player, server,
                new PinnedCrosshairTarget(PerceivedObjectKind.BLOCK, "lumina_flora:star_altar", "Star Altar", "lumina_flora",
                        0.0D, 0.0D, 0.0D, false, 3.0D, nowMs - 100L, ""),
                knowledge, null, nowMs, 0L).isEmpty());

        // 2. Live ENTITY pin A stays pinned when crosshair points at entity B (Cow)
        Zombie stalkerA = new Zombie(voidStalkerType, level);
        stalkerA.setPos(8.5D, 64.0D, 11.5D);
        level.addEntity(stalkerA);
        Cow cowB = new Cow(EntityType.COW, level);
        cowB.setPos(7.5D, 64.0D, 8.5D); // directly ahead on crosshair
        level.addEntity(cowB);

        PinnedCrosshairTarget pinA = new PinnedCrosshairTarget(
                PerceivedObjectKind.ENTITY,
                "astral_fauna:void_stalker",
                "Void Stalker",
                "astral_fauna",
                7.5D, 64.0D, 11.0D, true, 3.5D, nowMs - 2_000L, "pinned");
        PinnedTargetReconciler.ReconciledPinnedTarget liveReconciled = PinnedTargetReconciler
                .reconcile(player, server, pinA, knowledge, null, nowMs, 0L)
                .orElseThrow();
        assertTrue(liveReconciled.verifiedLive());
        assertEquals("astral_fauna:void_stalker", liveReconciled.targetId());
        assertEquals(8.5D, liveReconciled.wirePin().posX(), 0.01D);

        TurnGameContextCapture liveCtx = SnapshotCapture.captureTurnContextOnServerThread(
                player, session, knowledge, null, liveReconciled);
        assertEquals("entity", liveCtx.targetKind());
        assertEquals("astral_fauna:void_stalker", liveCtx.targetId());
        assertEquals("astral_fauna:void_stalker", liveCtx.targetedObjectPerception().registryId());

        // 3. Vanished ENTITY pin A -> verifiedLive=false, health=null, AGGRESSION_UNKNOWN, never swapped to Cow B!
        level.clearEntities();
        level.addEntity(cowB);
        PinnedTargetReconciler.ReconciledPinnedTarget pastReconciled = PinnedTargetReconciler
                .reconcile(player, server, pinA, knowledge, null, nowMs, 0L)
                .orElseThrow();
        assertFalse(pastReconciled.verifiedLive());
        assertEquals("astral_fauna:void_stalker", pastReconciled.targetId());
        assertNull(pastReconciled.perceptionSnapshot().health());
        assertNull(pastReconciled.perceptionSnapshot().maxHealth());
        assertEquals(PerceivedObjectSnapshot.AGGRESSION_UNKNOWN,
                pastReconciled.perceptionSnapshot().behaviorOrAggressionState());
        assertEquals(EvidenceStatus.UNKNOWN, pastReconciled.perceptionSnapshot().possessionStatus());
        assertTrue(pastReconciled.perceptionSnapshot().unknownFields().contains("pinned_target_unverified_now"));
        assertTrue(pastReconciled.perceptionSnapshot().unknownFields().contains("past_observation"));
        assertTrue(pastReconciled.wirePin().summaryHint().contains("past_observation"));

        // 4. Unloaded BLOCK pin -> never calls getBlockState / getChunk; changed BLOCK -> pinned_target_changed_or_removed
        PinnedCrosshairTarget unloadedBlockPin = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK,
                "lumina_flora:star_altar",
                "Star Altar",
                "lumina_flora",
                18.5D, 64.0D, 8.5D, true, 14.0D, nowMs - 1_000L, "");
        PinnedTargetReconciler.ReconciledPinnedTarget unloadedBlock = PinnedTargetReconciler
                .reconcile(player, server, unloadedBlockPin, knowledge, null, nowMs, 0L)
                .orElseThrow();
        assertFalse(unloadedBlock.verifiedLive());
        assertTrue(unloadedBlock.perceptionSnapshot().unknownFields().contains("chunk_unloaded"));
        assertTrue(unloadedBlock.perceptionSnapshot().unknownFields().contains("pinned_target_unverified_now"));
        assertEquals(0, level.getChunkCallCount());

        BlockPos changedPos = new BlockPos(9, 64, 8);
        level.putBlock(changedPos, Blocks.STONE.defaultBlockState(), null);
        PinnedCrosshairTarget changedBlockPin = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK,
                "lumina_flora:star_altar",
                "Star Altar",
                "lumina_flora",
                9.5D, 64.5D, 8.5D, true, 5.0D, nowMs - 1_000L, "");
        PinnedTargetReconciler.ReconciledPinnedTarget changedBlock = PinnedTargetReconciler
                .reconcile(player, server, changedBlockPin, knowledge, null, nowMs, 0L)
                .orElseThrow();
        assertFalse(changedBlock.verifiedLive());
        assertEquals("lumina_flora:star_altar", changedBlock.targetId());
        assertTrue(changedBlock.perceptionSnapshot().unknownFields().contains("pinned_target_changed_or_removed"));
    }

    @Test
    void ambientObservationTrackerEnforcesBaselineTransitionsBlocksMobsAftermathLimitsAndClearPlayer()
            throws Exception {
        StubMinecraftServer server = createStubServer(true);
        StubServerLevel overworld = createStubServerLevel(server, Level.OVERWORLD, registries);
        StubServerLevel nether = createStubServerLevel(server, Level.NETHER, registries);
        overworld.setChunkLoaded(0, 0, true);
        overworld.setChunkLoaded(1, 0, false);
        nether.setChunkLoaded(0, 0, true);

        UUID playerUuid = UUID.randomUUID();
        TestServerPlayer player = createStubServerPlayer(
                server, overworld, new GameProfile(playerUuid, "SecretPlayerName99"));
        player.setPos(4.5D, 64.0D, 8.5D);
        player.setYRot(-90.0F);
        player.setYHeadRot(-90.0F);
        player.setXRot(0.0F);
        SessionContext session = new SessionContext("sess-amb-1", "save-amb-1", playerUuid.toString());

        AtomicLong nowMs = new AtomicLong(1_000_000L);
        AmbientObservationTracker tracker = new AmbientObservationTracker(nowMs::get, 5_000L, 180_000L, 3);
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(emptyKnowledge(
                List.of(
                        InstalledModMetadata.minimal("astral_fauna", "Astral Fauna", "1.0.0", "1.21.1", "neoforge", true),
                        InstalledModMetadata.minimal("lumina_flora", "Lumina Flora", "1.2.0", "1.21.1", "neoforge", true)),
                20L));
        knowledgeServices.add(knowledge);

        // 1. Login baseline produces 0 ambient reactions.
        overworld.setDefaultBiome(plainsBiome);
        tracker.recordLoginBaseline(player);
        assertTrue(tracker.onLocationTransition(player, session, null).isEmpty());

        // 2. Biome transition after baseline triggers 1 CATEGORY_BIOME_OR_DIMENSION.
        overworld.setDefaultBiome(cherryBiome);
        Optional<AmbientReactionRequest> biomeReq = tracker.onLocationTransition(player, session, null);
        assertTrue(biomeReq.isPresent());
        assertEquals(PendingCompanionObservation.CATEGORY_BIOME_OR_DIMENSION, biomeReq.get().eventCategory());
        assertFalse(biomeReq.get().factSummary().contains("SecretPlayerName99"));

        // 3. Modded block break/interact -> CATEGORY_UNFAMILIAR_BLOCK with target coords & relative direction;
        // unopened RandomizableContainer chest -> 0; vanilla stone -> 0; idle combat check -> 0.
        nowMs.addAndGet(6_000L);
        BlockPos altarPos = new BlockPos(7, 64, 8);
        overworld.putBlock(altarPos, starAltarBlock.defaultBlockState(), null);
        Optional<AmbientReactionRequest> blockReq = tracker.onBlockBreakOrInteract(
                player, session, overworld, altarPos, null, knowledge, null);
        assertTrue(blockReq.isPresent());
        assertEquals(PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK, blockReq.get().eventCategory());
        assertEquals("lumina_flora:star_altar", blockReq.get().targetId());
        assertTrue(blockReq.get().hasTargetPos());
        assertEquals("前方", blockReq.get().relativeDirection());
        assertFalse(blockReq.get().factSummary().contains("7"));
        assertFalse(blockReq.get().factSummary().contains("64"));
        assertFalse(blockReq.get().factSummary().contains("SecretPlayerName99"));

        nowMs.addAndGet(6_000L);
        BlockPos lootChestPos = new BlockPos(6, 64, 8);
        ChestBlockEntity lootChest = createUnrestrictedChestBe(lootChestPos, starChestBlock.defaultBlockState());
        lootChest.setLootTable(ResourceKey.create(
                Registries.LOOT_TABLE, ResourceLocation.parse("minecraft:chests/simple_dungeon")), 1L);
        overworld.putBlock(lootChestPos, starChestBlock.defaultBlockState(), lootChest);
        assertTrue(tracker.onBlockBreakOrInteract(
                player, session, overworld, lootChestPos, null, knowledge, null).isEmpty(),
                "Unopened modded loot container must trigger 0 ambient requests");

        BlockPos stonePos = new BlockPos(5, 64, 8);
        overworld.putBlock(stonePos, Blocks.STONE.defaultBlockState(), null);
        assertTrue(tracker.onBlockBreakOrInteract(
                player, session, overworld, stonePos, null, knowledge, null).isEmpty(),
                "Vanilla stone must trigger 0 ambient requests");
        assertTrue(tracker.onCombatAftermath(player, session, null, null, knowledge, null).isEmpty(),
                "Idle aftermath without combat must trigger 0 ambient requests");

        // 4. Unfamiliar/threatening mob engagement respects excluded entities, loaded chunks, block LOS,
        // and hourly cap (maxEventsPerHour = 3 -> 2 used so far: biomeReq + blockReq, 1 remaining!).
        AriaCompanionEntity companion = new AriaCompanionEntity(companionType, overworld);
        companion.setPos(6.5D, 64.0D, 8.5D);
        assertTrue(tracker.onEntityEngaged(player, session, companion, null, knowledge, null).isEmpty());
        assertTrue(tracker.onEntityEngaged(player, session, player, null, knowledge, null).isEmpty());

        Zombie unloadedStalker = new Zombie(voidStalkerType, overworld);
        unloadedStalker.setPos(17.5D, 64.0D, 8.5D); // in unloaded chunk (1,0)
        assertTrue(tracker.onEntityEngaged(player, session, unloadedStalker, null, knowledge, null).isEmpty());
        assertEquals(0, overworld.getChunkCallCount());

        // Occluded by stone wall -> 0
        Zombie occludedStalker = new Zombie(voidStalkerType, overworld);
        occludedStalker.setPos(9.5D, 64.0D, 8.5D);
        overworld.putBlock(new BlockPos(7, 65, 8), Blocks.STONE.defaultBlockState(), null);
        assertTrue(tracker.onEntityEngaged(player, session, occludedStalker, null, knowledge, null).isEmpty());

        // Clear LOS to unfamiliar modded mob -> emits #3 (hitting hourly cap 3!)
        overworld.clearBlocks();
        occludedStalker.setCustomName(Component.literal("PlayerSecretBoss"));
        Optional<AmbientReactionRequest> mobReq = tracker.onEntityEngaged(
                player, session, occludedStalker, null, knowledge, null);
        assertTrue(mobReq.isPresent());
        assertEquals(PendingCompanionObservation.CATEGORY_UNFAMILIAR_ENTITY, mobReq.get().eventCategory());
        assertEquals("astral_fauna:void_stalker", mobReq.get().targetId());
        assertTrue(mobReq.get().hasTargetPos());
        assertFalse(mobReq.get().factSummary().contains("SecretPlayerName99"));
        assertFalse(mobReq.get().factSummary().contains("PlayerSecretBoss"));
        assertFalse(mobReq.get().factSummary().contains("9.5"));

        // 5. Hourly cap reached (3/3): next distinct event within 1 hour is rate-limited!
        nowMs.addAndGet(10_000L);
        player.setLevelCompat(nether);
        assertTrue(tracker.onLocationTransition(player, session, null).isEmpty(),
                "Hourly cap must block 4th event within 1 hour");

        // Advance past 1 hour + test post-combat aftermath
        nowMs.addAndGet(3_600_001L);
        tracker.recordCombatEngaged(playerUuid, occludedStalker, null);
        Optional<AmbientReactionRequest> aftermathReq = tracker.onCombatAftermath(
                player, session, null, occludedStalker, knowledge, null);
        assertTrue(aftermathReq.isPresent());
        assertEquals(PendingCompanionObservation.CATEGORY_COMBAT_AFTERMATH, aftermathReq.get().eventCategory());

        // 6. clearPlayer resets player state cleanly (so next baseline/block can trigger after switch/logout).
        tracker.clearPlayer(playerUuid);
        player.setLevelCompat(overworld);
        overworld.setDefaultBiome(plainsBiome);
        tracker.recordLoginBaseline(player);
        overworld.putBlock(altarPos, starAltarBlock.defaultBlockState(), null);
        Optional<AmbientReactionRequest> afterClearBlock = tracker.onBlockBreakOrInteract(
                player, session, overworld, altarPos, null, knowledge, null);
        assertTrue(afterClearBlock.isPresent(),
                "clearPlayer on logout/switch must reset per-player dedup & baseline state");
    }

    @Test
    void ambientObservationTrackerEnforcesCombatAftermathGatingRollbackAndSessionScopedDedup()
            throws Exception {
        StubMinecraftServer server = createStubServer(true);
        StubServerLevel overworld = createStubServerLevel(server, Level.OVERWORLD, registries);
        overworld.setChunkLoaded(0, 0, true);
        overworld.setDefaultBiome(plainsBiome);

        UUID playerUuid = UUID.randomUUID();
        TestServerPlayer player = createStubServerPlayer(
                server, overworld, new GameProfile(playerUuid, "Wave3BCombatAndDedup"));
        player.setPos(4.5D, 64.0D, 8.5D);
        player.setYRot(-90.0F);
        player.setYHeadRot(-90.0F);
        player.setXRot(0.0F);
        SessionContext session = new SessionContext("sess-amb-2", "save-amb-2", playerUuid.toString());

        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService(emptyKnowledge(
                List.of(
                        InstalledModMetadata.minimal("astral_fauna", "Astral Fauna", "1.0.0", "1.21.1", "neoforge", true),
                        InstalledModMetadata.minimal("lumina_flora", "Lumina Flora", "1.2.0", "1.21.1", "neoforge", true)),
                21L));
        knowledgeServices.add(knowledge);

        AtomicLong nowMs = new AtomicLong(2_000_000L);
        AmbientObservationTracker tracker = new AmbientObservationTracker(nowMs::get, 5_000L, 180_000L, 24);
        tracker.recordLoginBaseline(player);

        // #10(a) positive control: modded EntityBlock chest WITHOUT loot table emits CATEGORY_UNFAMILIAR_BLOCK
        // (proving unopened lumina_flora:star_chest was blocked specifically by RandomizableContainer loot guard).
        BlockPos openModChestPos = new BlockPos(6, 64, 8);
        ChestBlockEntity openModChest = createUnrestrictedChestBe(openModChestPos, starChestBlock.defaultBlockState());
        overworld.putBlock(openModChestPos, starChestBlock.defaultBlockState(), openModChest);
        Optional<AmbientReactionRequest> openChestReq = tracker.onBlockBreakOrInteract(
                player, session, overworld, openModChestPos, null, knowledge, null);
        assertTrue(openChestReq.isPresent());
        assertEquals(PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK, openChestReq.get().eventCategory());
        assertEquals("lumina_flora:star_chest", openChestReq.get().targetId());
        overworld.clearBlocks();

        // Real AriaCompanionEntity whose combat busy/target state transitions via setTarget(...).
        AriaCompanionEntity companion = new AriaCompanionEntity(companionType, overworld);
        companion.setPos(6.5D, 64.0D, 8.5D);
        assertFalse(companion.isBusyInCombat());

        // #2(a): Observing a peaceful modded LivingEntity (never calling recordCombatEngaged)
        // and a non-living entity produces 0 combat_aftermath.
        nowMs.addAndGet(6_000L);
        Cow starCalf = new Cow(starCalfType, overworld);
        starCalf.setPos(7.5D, 64.0D, 8.5D);
        assertFalse(AmbientObservationTracker.isThreateningEntity(starCalf, null));
        Optional<AmbientReactionRequest> peacefulMobReq = tracker.onEntityEngaged(
                player, session, starCalf, companion, knowledge, null);
        assertTrue(peacefulMobReq.isPresent(), "First unfamiliar peaceful modded mob still emits unfamiliar_entity");
        assertTrue(tracker.onCompanionCombatState(player, session, companion, knowledge, null).isEmpty(),
                "Observing peaceful modded LivingEntity must emit 0 combat_aftermath");
        assertTrue(tracker.onCombatAftermath(player, session, companion, null, knowledge, null).isEmpty());
        assertTrue(tracker.onCombatAftermath(player, session, companion, starCalf, knowledge, null).isEmpty());

        ItemEntity droppedStick = new ItemEntity(overworld, 7.0D, 64.0D, 8.5D, new ItemStack(Items.STICK));
        assertFalse(AmbientObservationTracker.isThreateningEntity(droppedStick, null));
        assertTrue(tracker.onEntityEngaged(player, session, droppedStick, companion, knowledge, null).isEmpty());
        tracker.recordCombatEngaged(playerUuid, droppedStick, null);
        assertTrue(tracker.onCompanionCombatState(player, session, companion, knowledge, null).isEmpty(),
                "Non-living entity must never arm combat_aftermath");
        assertTrue(tracker.onCombatAftermath(player, session, companion, droppedStick, knowledge, null).isEmpty());

        // #2(b): Recording/killing a passive Cow via recordCombatEngaged is rejected and produces 0 combat_aftermath.
        Cow passiveCow = new Cow(EntityType.COW, overworld);
        passiveCow.setPos(7.5D, 64.0D, 9.5D);
        assertFalse(AmbientObservationTracker.isThreateningEntity(passiveCow, null));
        tracker.recordCombatEngaged(playerUuid, passiveCow, null);
        assertTrue(tracker.onCompanionCombatState(player, session, companion, knowledge, null).isEmpty());
        assertTrue(tracker.onCombatAftermath(player, session, companion, passiveCow, knowledge, null).isEmpty());
        assertTrue(tracker.onCombatAftermath(player, session, companion, null, knowledge, null).isEmpty());

        // #2(c): clearCombatState resets inCombat & companionWasBusyInCombat so returning produces 0 combat_aftermath.
        Zombie stalker = new Zombie(voidStalkerType, overworld);
        stalker.setPos(8.5D, 64.0D, 8.5D);
        assertTrue(AmbientObservationTracker.isThreateningEntity(stalker, null));
        tracker.recordCombatEngaged(playerUuid, stalker, null);
        companion.setTarget(stalker);
        assertTrue(companion.isBusyInCombat());
        assertTrue(tracker.onCompanionCombatState(player, session, companion, knowledge, null).isEmpty());
        tracker.clearCombatState(playerUuid);
        companion.setTarget(null);
        assertFalse(companion.isBusyInCombat());
        assertTrue(tracker.onCompanionCombatState(player, session, companion, knowledge, null).isEmpty(),
                "clearCombatState must suppress combat_aftermath after return");
        assertTrue(tracker.onCombatAftermath(player, session, companion, null, knowledge, null).isEmpty());

        // #2(d): Zombie merely targeting player while !companion.isBusyInCombat() must NOT emit premature combat_aftermath;
        // real busy -> idle transition on onCompanionCombatState DOES emit CATEGORY_COMBAT_AFTERMATH!
        nowMs.addAndGet(6_000L);
        stalker.setTarget(player);
        Optional<AmbientReactionRequest> aggroMobReq = tracker.onEntityEngaged(
                player, session, stalker, companion, knowledge, null);
        assertTrue(aggroMobReq.isPresent());
        assertEquals(PendingCompanionObservation.CATEGORY_UNFAMILIAR_ENTITY, aggroMobReq.get().eventCategory());
        assertTrue(tracker.onCompanionCombatState(player, session, companion, knowledge, null).isEmpty(),
                "Enemy targeting player while companion is idle must not emit premature combat_aftermath");

        nowMs.addAndGet(6_000L);
        companion.setTarget(stalker);
        assertTrue(companion.isBusyInCombat());
        assertTrue(tracker.onCompanionCombatState(player, session, companion, knowledge, null).isEmpty(),
                "Entering busy combat must record busy state without emitting aftermath yet");
        companion.setTarget(null);
        assertFalse(companion.isBusyInCombat());
        Optional<AmbientReactionRequest> realAftermath = tracker.onCompanionCombatState(
                player, session, companion, knowledge, null);
        assertTrue(realAftermath.isPresent(),
                "Real busy -> idle transition must emit combat_aftermath");
        assertEquals(PendingCompanionObservation.CATEGORY_COMBAT_AFTERMATH, realAftermath.get().eventCategory());
        assertEquals("astral_fauna:void_stalker", realAftermath.get().targetId());

        // #3: 25 rollbackSkippedEmit calls do NOT exhaust the 24/hr quota and do NOT permanently mark
        // the skipped unfamiliar block as seen (while still respecting short minEmitIntervalMs).
        tracker.clearPlayer(playerUuid);
        tracker.recordLoginBaseline(player);
        BlockPos altarPos = new BlockPos(7, 64, 8);
        overworld.putBlock(altarPos, starAltarBlock.defaultBlockState(), null);

        for (int i = 0; i < 25; i++) {
            int attempt = i + 1;
            nowMs.addAndGet(6_000L);
            Optional<AmbientObservationTracker.TrackedAmbientRequest> skippedTracked =
                    tracker.onBlockBreakOrInteractTracked(
                            player, session, overworld, altarPos, companion, knowledge, null);
            assertTrue(skippedTracked.isPresent(),
                    () -> "Rolled-back attempt #" + attempt + " should still acquire emit slot");
            tracker.rollbackSkippedEmit(skippedTracked.get());
        }

        // Still respects short minEmitIntervalMs (5_000L) right after rollback.
        nowMs.addAndGet(1_000L);
        assertTrue(tracker.onBlockBreakOrInteractTracked(
                player, session, overworld, altarPos, companion, knowledge, null).isEmpty(),
                "Short minEmitIntervalMs must still throttle immediately after rollback");

        // Next eligible call after minEmitIntervalMs succeeds (24/hr quota not exhausted & block not seen).
        nowMs.addAndGet(5_000L);
        Optional<AmbientObservationTracker.TrackedAmbientRequest> acceptedBlock =
                tracker.onBlockBreakOrInteractTracked(
                        player, session, overworld, altarPos, companion, knowledge, null);
        assertTrue(acceptedBlock.isPresent(),
                "Eligible event after 25 rollbacks must succeed without hitting 24/hr quota or dedup");

        // Also accept non-threatening modded entity once (not rolled back).
        nowMs.addAndGet(6_000L);
        Optional<AmbientReactionRequest> acceptedPassiveMob = tracker.onEntityEngaged(
                player, session, starCalf, companion, knowledge, null);
        assertTrue(acceptedPassiveMob.isPresent());

        // #7: After 3+ minutes (> 180_000L), accepted unfamiliar block and non-threatening modded entity
        // STILL return empty without re-emitting, until clearPlayer.
        nowMs.addAndGet(200_000L);
        BlockPos altarPos2 = new BlockPos(8, 64, 8);
        overworld.putBlock(altarPos2, starAltarBlock.defaultBlockState(), null);
        assertTrue(tracker.onBlockBreakOrInteract(
                player, session, overworld, altarPos2, companion, knowledge, null).isEmpty(),
                "Accepted unfamiliar block must remain session-deduped after >3 minutes");
        assertTrue(tracker.onEntityEngaged(
                player, session, starCalf, companion, knowledge, null).isEmpty(),
                "Accepted non-threatening modded entity must remain session-deduped after >3 minutes");

        // clearPlayer resets session-scoped once keys so both can emit again.
        tracker.clearPlayer(playerUuid);
        tracker.recordLoginBaseline(player);
        Optional<AmbientReactionRequest> afterClearAltar = tracker.onBlockBreakOrInteract(
                player, session, overworld, altarPos2, companion, knowledge, null);
        assertTrue(afterClearAltar.isPresent());
        nowMs.addAndGet(6_000L);
        Optional<AmbientReactionRequest> afterClearPassive = tracker.onEntityEngaged(
                player, session, starCalf, companion, knowledge, null);
        assertTrue(afterClearPassive.isPresent());
    }

    @Test
    void mcRegistrationHooksWrapUiCallbackForTestForwardsAmbientAndMoodWithoutDropping() {
        List<String> events = new ArrayList<>();
        DialogueUiCallback delegate = new DialogueUiCallback() {
            @Override
            public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                events.add("reply:" + reply.requestId);
            }

            @Override
            public void onError(String requestId, String errorCode, String userMessage) {
                events.add("error:" + errorCode);
            }

            @Override
            public void onPendingChanged(boolean pending, String activeRequestId) {
                events.add("pending:" + pending);
            }

            @Override
            public void onConnectionStateChanged(ConnectionState state, String detail) {
                events.add("conn:" + state);
            }

            @Override
            public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {
                events.add("bubble:" + bubbleText);
            }

            @Override
            public void onSessionChanged(SessionContext newSession) {
                events.add("session:" + (newSession == null ? "null" : newSession.sessionId()));
            }

            @Override
            public void onAmbientObservation(PendingCompanionObservation observation) {
                events.add("ambient:" + observation.observationId());
            }

            @Override
            public void onMoodChanged(CompanionMood mood, String reason) {
                events.add("mood:" + mood.id() + ":" + reason);
            }
        };

        DialogueUiCallback wrapped = McRegistrationHooks.wrapUiCallbackForTest(delegate);
        PendingCompanionObservation obs = new PendingCompanionObservation(
                "obs-wrap-1",
                PendingCompanionObservation.CATEGORY_UNFAMILIAR_BLOCK,
                "lumina_flora:star_altar",
                "Star Altar",
                "前方",
                1.0D, 64.0D, 2.0D, true,
                "发现星坛",
                "前面有星坛。",
                CompanionMood.CURIOUS,
                1_000L,
                100_000L);

        wrapped.onAmbientObservation(obs);
        wrapped.onMoodChanged(CompanionMood.CURIOUS, "ambient");
        wrapped.onPendingChanged(true, "req-1");
        wrapped.onConnectionStateChanged(ConnectionState.CONNECTED_LIVE, "ok");

        assertEquals(
                List.of("ambient:obs-wrap-1", "mood:curious:ambient", "pending:true", "conn:CONNECTED_LIVE"),
                events);
    }

    @Test
    void explorationObservationRecorderSkipsUnverifiedOrPastPinnedTargets() throws Exception {
        StubMinecraftServer server = createStubServer(true);
        StubServerLevel level = createStubServerLevel(server, Level.OVERWORLD, registries);
        level.setChunkLoaded(0, 0, true);
        level.setDefaultBiome(plainsBiome);

        UUID playerUuid = UUID.randomUUID();
        ServerPlayer player = createStubServerPlayer(
                server, level, new GameProfile(playerUuid, "RecorderPlayer"));
        player.setPos(4.5D, 64.0D, 8.5D);
        SessionContext session = new SessionContext("sess-rec-1", "save-rec-1", playerUuid.toString());

        SaveScopedExplorationService explorationService =
                new SaveScopedExplorationService(new DefaultInformationVisibilityPolicy());
        ExplorationObservationRecorder recorder =
                new ExplorationObservationRecorder(explorationService, () -> 1_000_000L, false);

        PerceivedObjectSnapshot pastUnverifiedEntity = new PerceivedObjectSnapshot(
                PerceivedObjectKind.ENTITY,
                "astral_fauna:void_stalker",
                "astral_fauna",
                "Void Stalker",
                "",
                ModOwnershipResolution.inferred("astral_fauna", "Astral Fauna", "1.21.1", "neoforge", "inferred"),
                List.of(),
                0, 0, 0,
                List.of(),
                Map.of(),
                "", "", null, null,
                PerceivedObjectSnapshot.AGGRESSION_UNKNOWN,
                EvidenceStatus.UNKNOWN,
                null,
                List.of("pinned_target_unverified_now", "past_observation", "realtime_state_unknown"));

        TurnGameContextCapture pastCtx = new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", 1_000_000L),
                null, List.of(), List.of(),
                EvidenceStatus.VERIFIED_CURRENT,
                "entity",
                "astral_fauna:void_stalker",
                "Void Stalker",
                null, null, null, null, null,
                1_000_000L,
                "minecraft:overworld",
                List.of("pinned_target_unverified_now", "past_observation"),
                null,
                pastUnverifiedEntity,
                "minecraft:plains");

        recorder.recordTurnContextPerception(player, session, pastCtx);

        assertTrue(explorationService.getVisibleObservations(session, ObservationKind.ENTITY_ENCOUNTERED, 32).isEmpty(),
                "Past/unverified pinned entity must NOT be recorded as live entity encounter");
        assertTrue(explorationService.getVisibleObservations(session, ObservationKind.BLOCK_OBSERVED, 32).isEmpty());

        // Block with pinned_target_changed_or_removed must also be skipped
        PerceivedObjectSnapshot changedBlock = new PerceivedObjectSnapshot(
                PerceivedObjectKind.BLOCK,
                "lumina_flora:star_altar",
                "lumina_flora",
                "Star Altar",
                "",
                ModOwnershipResolution.inferred("lumina_flora", "Lumina Flora", "1.21.1", "neoforge", "inferred"),
                List.of(),
                0, 0, 0,
                List.of(),
                Map.of(),
                "", "", null, null, "",
                EvidenceStatus.UNKNOWN,
                null,
                List.of("pinned_target_changed_or_removed", "pinned_target_unverified_now", "past_observation"));
        TurnGameContextCapture changedCtx = new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", 1_000_001L),
                null, List.of(), List.of(),
                EvidenceStatus.VERIFIED_CURRENT,
                "block",
                "lumina_flora:star_altar",
                "Star Altar",
                7, 64, 8, null, null,
                1_000_001L,
                "minecraft:overworld",
                List.of("pinned_target_changed_or_removed", "pinned_target_unverified_now", "past_observation"),
                null,
                changedBlock,
                "minecraft:plains");
        recorder.recordTurnContextPerception(player, session, changedCtx);
        assertTrue(explorationService.getVisibleObservations(session, ObservationKind.BLOCK_OBSERVED, 32).isEmpty(),
                "Changed/removed pinned block must NOT be recorded as live block observation");

        // Positive control: live verified target IS recorded.
        PerceivedObjectSnapshot liveEntity = new PerceivedObjectSnapshot(
                PerceivedObjectKind.ENTITY,
                "astral_fauna:void_stalker",
                "astral_fauna",
                "Void Stalker",
                "",
                ModOwnershipResolution.inferred("astral_fauna", "Astral Fauna", "1.21.1", "neoforge", "inferred"),
                List.of(),
                0, 0, 0,
                List.of(),
                Map.of(),
                "", "", 20.0D, 20.0D,
                PerceivedObjectSnapshot.AGGRESSION_HOSTILE_TYPE_IDLE,
                EvidenceStatus.UNKNOWN,
                null,
                List.of());
        TurnGameContextCapture liveCtx = new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", 1_000_002L),
                null, List.of(), List.of(),
                EvidenceStatus.VERIFIED_CURRENT,
                "entity",
                "astral_fauna:void_stalker",
                "Void Stalker",
                null, null, null, null, null,
                1_000_002L,
                "minecraft:overworld",
                List.of(),
                null,
                liveEntity,
                "minecraft:plains");
        recorder.recordTurnContextPerception(player, session, liveCtx);
        List<ExplorationObservation> recordedEntities = explorationService.getVisibleObservations(
                session, ObservationKind.ENTITY_ENCOUNTERED, 32);
        assertEquals(1, recordedEntities.size());
        assertEquals("astral_fauna:void_stalker", recordedEntities.get(0).registryId());
    }

    // -------------------------------------------------------------------------
    // Stub world & registry helpers
    // -------------------------------------------------------------------------

    private static ChestBlockEntity createUnrestrictedChestBe(BlockPos pos, BlockState state) {
        return new ChestBlockEntity(pos, state) {
            @Override
            public boolean isValidBlockState(BlockState candidate) {
                return true;
            }
        };
    }

    private static final class TestModdedChestBlock extends Block implements EntityBlock {
        TestModdedChestBlock(Properties properties) {
            super(properties);
        }

        @Override
        public net.minecraft.network.chat.MutableComponent getName() {
            return Component.literal("Star Chest");
        }

        @Override
        public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
            return createUnrestrictedChestBe(pos, state);
        }
    }

    private static RuntimeKnowledgeCapture emptyKnowledge(List<InstalledModMetadata> mods, long gen) {
        return new RuntimeKnowledgeCapture(
                gen, 1_000_000L, List.of(), Map.of(), List.of(), List.of(), true, List.of(), mods);
    }

    private static <E extends Entity> EntityType<E> registerEntityType(
            ResourceLocation key, Supplier<EntityType<E>> supplier) {
        if (BuiltInRegistries.ENTITY_TYPE instanceof MappedRegistry<EntityType<?>> mapped) {
            mapped.unfreeze();
        }
        try {
            return Registry.register(BuiltInRegistries.ENTITY_TYPE, key, supplier.get());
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

    @SuppressWarnings("unchecked")
    private static <T> T allocateUnsafe(Class<T> clazz) throws Exception {
        return (T) allocateInstance.invoke(sunUnsafe, clazz);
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

    private static TestServerPlayer createStubServerPlayer(
            StubMinecraftServer server, StubServerLevel level, GameProfile profile) {
        return new TestServerPlayer(server, level, profile);
    }

    private static void setFieldInHierarchy(Object target, Class<?> holder, String name, Object value)
            throws Exception {
        Field f = holder.getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static final class TestServerPlayer extends ServerPlayer {
        TestServerPlayer(MinecraftServer server, ServerLevel level, GameProfile profile) {
            super(server, level, profile, ClientInformation.createDefault());
        }

        @Override
        public BlockPos adjustSpawnLocation(ServerLevel level, BlockPos pos) {
            return pos;
        }

        void setLevelCompat(ServerLevel nextLevel) {
            this.setLevel(nextLevel);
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

    private static final class StubServerChunkCache extends ServerChunkCache {
        StubServerLevel ownerLevel;
        AtomicInteger chunkCalls;

        private StubServerChunkCache() {
            super(null, null, null, null, null, null, 0, 0, false, null, null, null);
        }

        @Override
        public ChunkAccess getChunk(int x, int z, ChunkStatus status, boolean load) {
            chunkCalls.incrementAndGet();
            return null;
        }

        @Override
        public LevelChunk getChunkNow(int x, int z) {
            return null;
        }

        @Override
        public boolean hasChunk(int x, int z) {
            return ownerLevel != null && !ownerLevel.unloadedChunks.contains(ChunkPos.asLong(x, z));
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
        private Set<Long> unloadedChunks;
        private List<Entity> entities;
        private StubServerChunkCache chunkCache;
        private LevelEntityGetter<Entity> entityGetter;
        private Holder<Biome> defaultBiome;
        private ServerScoreboard scoreboard;
        private RecipeManager recipeManager;
        private TickRateManager tickRateManager;
        private WritableLevelData stubLevelData;
        private WorldBorder stubWorldBorder;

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
            this.unloadedChunks = new HashSet<>();
            this.entities = new ArrayList<>();
            this.scoreboard = new ServerScoreboard(server);
            this.recipeManager = new RecipeManager(access);
            this.tickRateManager = new TickRateManager();
            this.stubLevelData = new StubWritableLevelData();
            this.stubWorldBorder = new WorldBorder();
            this.defaultBiome = plainsBiome;

            this.chunkCache = allocateUnsafe(StubServerChunkCache.class);
            this.chunkCache.ownerLevel = this;
            this.chunkCache.chunkCalls = new AtomicInteger(0);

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
                unloadedChunks.remove(key);
            } else {
                unloadedChunks.add(key);
            }
        }

        void setDefaultBiome(Holder<Biome> biome) {
            this.defaultBiome = biome;
        }

        int getChunkCallCount() {
            return chunkCache.chunkCalls.get();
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
                EntityTypeTest<Entity, T> test, AABB area, Predicate<? super T> predicate) {
            List<T> matched = new ArrayList<>();
            for (Entity e : entities) {
                T cast = test.tryCast(e);
                if (cast != null && e.getBoundingBox().intersects(area) && predicate.test(cast)) {
                    matched.add(cast);
                }
            }
            return matched;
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

    private static final class TestCustomPlayer extends Player {
        TestCustomPlayer(Level level, BlockPos pos, float yRot, GameProfile profile) {
            super(level, pos, yRot, profile);
        }

        @Override
        public EntityType<?> getType() {
            return customPlayerType;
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
                            1.0D,
                            true,
                            false,
                            -64,
                            384,
                            384,
                            BlockTags.INFINIBURN_OVERWORLD,
                            BuiltinDimensionTypes.OVERWORLD_EFFECTS,
                            0.0F,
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

        void setChunkLoaded(int cx, int cz, boolean loaded) {
            long key = ChunkPos.asLong(cx, cz);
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
        public LevelTickAccess<net.minecraft.world.level.material.Fluid> getFluidTicks() {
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
            return plainsBiome;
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
                EntityTypeTest<Entity, T> test, AABB area, Predicate<? super T> predicate) {
            List<T> matched = new ArrayList<>();
            for (Entity e : entities) {
                T cast = test.tryCast(e);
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
