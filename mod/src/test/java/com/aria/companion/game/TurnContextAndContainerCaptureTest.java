package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.CompletenessInfo;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InventoryAwarenessPort;
import com.aria.companion.protocol.InventoryEvidenceSnapshot;
import com.aria.companion.protocol.MainHandState;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ResultContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.items.SlotItemHandler;
import net.neoforged.neoforge.items.wrapper.InvWrapper;
import net.neoforged.neoforge.items.wrapper.PlayerInvWrapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * JUnit 5 tests for J3 server-thread turn context capture, double-chest canonicalization,
 * unopened loot chest guards, player-slot exclusion, break invalidation, and reload lifecycle hooks.
 */
class TurnContextAndContainerCaptureTest {
    private static final SessionContext SESSION_ALPHA = new SessionContext(
            "sess-j3-mc-001", "save-j3-mc-001", "11111111-2222-3333-4444-555555555555");

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void doubleChestCanonicalIdentityIsIdenticalRegardlessOfWhichHalfIsOpened() {
        BlockPos leftPos = new BlockPos(10, 64, 20);
        BlockPos rightPos = new BlockPos(11, 64, 20);
        BlockState leftState = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.TYPE, ChestType.LEFT);
        BlockState rightState = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.TYPE, ChestType.RIGHT);
        ChestBlockEntity leftBe = new ChestBlockEntity(leftPos, leftState);
        ChestBlockEntity rightBe = new ChestBlockEntity(rightPos, rightState);

        ContainerIdentity fromLeft = SnapshotCapture.buildDeterministicDoubleIdentity(
                "save-1", "player-1", "minecraft:overworld",
                leftPos, leftState, leftBe, rightPos, rightState, rightBe);
        ContainerIdentity fromRight = SnapshotCapture.buildDeterministicDoubleIdentity(
                "save-1", "player-1", "minecraft:overworld",
                rightPos, rightState, rightBe, leftPos, leftState, leftBe);

        assertEquals(fromLeft.canonicalKey(), fromRight.canonicalKey());
        assertTrue(fromLeft.doubleContainer());
        assertTrue(fromLeft.occupiesBlock("minecraft:overworld", 10, 64, 20));
        assertTrue(fromLeft.occupiesBlock("minecraft:overworld", 11, 64, 20));
        assertFalse(fromLeft.occupiesBlock("minecraft:overworld", 12, 64, 20));
    }

    @Test
    void unopenedLootChestIsDetectedWithoutUnpackingLootTable() {
        ChestBlockEntity lootChest = new ChestBlockEntity(BlockPos.ZERO, Blocks.CHEST.defaultBlockState());
        ResourceKey<net.minecraft.world.level.storage.loot.LootTable> dungeonLoot = ResourceKey.create(
                Registries.LOOT_TABLE, ResourceLocation.parse("minecraft:chests/simple_dungeon"));
        lootChest.setLootTable(dungeonLoot, 42L);

        assertTrue(SnapshotCapture.isUnopenedLootContainer(lootChest));
        assertEquals(dungeonLoot, lootChest.getLootTable(), "Check must NOT unpack or clear lootTable");

        ChestBlockEntity normalChest = new ChestBlockEntity(BlockPos.ZERO, Blocks.CHEST.defaultBlockState());
        assertFalse(SnapshotCapture.isUnopenedLootContainer(normalChest));
    }

    @Test
    void playerAndTransientSlotsAreExcludedWhileExternalContainerSlotsRemainIncluded() {
        Inventory playerInv = new Inventory(null);
        assertTrue(SnapshotCapture.isPlayerOrTransientSlot(null, new Slot(playerInv, 0, 0, 0)));
        assertTrue(SnapshotCapture.isPlayerOrTransientSlot(
                null, new SlotItemHandler(new PlayerInvWrapper(playerInv), 0, 0, 0)));
        assertTrue(SnapshotCapture.isPlayerOrTransientSlot(
                null, new SlotItemHandler(new InvWrapper(playerInv), 0, 0, 0)));
        assertTrue(SnapshotCapture.isPlayerOrTransientSlot(null, new Slot(new ResultContainer(), 0, 0, 0)));

        SimpleContainer chest = new SimpleContainer(27);
        assertFalse(SnapshotCapture.isPlayerOrTransientSlot(null, new Slot(chest, 0, 0, 0)));
        assertFalse(SnapshotCapture.isPlayerOrTransientSlot(
                null, new SlotItemHandler(new ItemStackHandler(27), 0, 0, 0)));
    }

    @Test
    void summarizeStackComponentsForRecipeDistinguishesVariantsAndSanitizesUntrustedFields() {
        assertTrue(SnapshotCapture.summarizeStackComponentsForRecipe(new ItemStack(Items.IRON_INGOT)).isEmpty());
        assertTrue(SnapshotCapture.summarizeStackComponentsForRecipe(new ItemStack(Items.APPLE)).isEmpty());

        ItemStack heal = PotionContents.createItemStack(Items.POTION, Potions.STRONG_HEALING);
        ItemStack poison = PotionContents.createItemStack(Items.POTION, Potions.POISON);
        Map<String, Object> healComp = SnapshotCapture.summarizeStackComponentsForRecipe(heal);
        Map<String, Object> poisonComp = SnapshotCapture.summarizeStackComponentsForRecipe(poison);
        assertFalse(healComp.isEmpty());
        assertNotEquals(healComp, poisonComp);

        ItemStack named = new ItemStack(Items.DIAMOND);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("§b星辰钻石 /op player"));
        CompoundTag raw = new CompoundTag();
        raw.putString("secret_tag", "RAW_VALUE_MUST_NOT_LEAK");
        named.set(DataComponents.CUSTOM_DATA, CustomData.of(raw));
        Map<String, Object> namedComp = SnapshotCapture.summarizeStackComponentsForRecipe(named);
        assertEquals(Boolean.TRUE, namedComp.get("has_custom_name"));
        assertFalse(String.valueOf(namedComp.get("custom_name")).contains("/op"));
        assertFalse(namedComp.toString().contains("RAW_VALUE_MUST_NOT_LEAK"));
    }

    @Test
    void liveAndNoOpBridgesReturnUnknownTurnContextWhenUnavailableOrNullSession() {
        TurnGameContextCapture noop = GameThreadBridge.NO_OP.captureTurnContextAsync(SESSION_ALPHA).join();
        assertEquals(MainHandState.UNKNOWN, noop.mainHand().captureState());
        assertEquals(EvidenceStatus.UNKNOWN, noop.carriedStatus());
        assertTrue(noop.unknownFields().contains("server_unavailable"));

        AriaBridgeService bridgeService = new AriaBridgeService(new DummyRuntime());
        try {
            GameEventCapture capture = new GameEventCapture(bridgeService);
            GameEventCapture.LiveGameThreadBridge liveBridge = capture.new LiveGameThreadBridge();

            TurnGameContextCapture noServer = liveBridge.captureTurnContextAsync(SESSION_ALPHA).join();
            assertEquals(MainHandState.UNKNOWN, noServer.mainHand().captureState());
            assertEquals(EvidenceStatus.UNKNOWN, noServer.carriedStatus());
            assertTrue(noServer.unknownFields().contains("server_unavailable"));

            TurnGameContextCapture nullSession = liveBridge.captureTurnContextAsync(null).join();
            assertEquals(MainHandState.UNKNOWN, nullSession.mainHand().captureState());
            assertEquals(EvidenceStatus.UNKNOWN, nullSession.carriedStatus());
            assertTrue(nullSession.unknownFields().contains("session_null"));
        } finally {
            bridgeService.shutdown();
        }
    }

    @Test
    void reloadAndBreakHooksDispatchSafelyWithZeroCloudCalls() {
        AtomicInteger runtimeCalls = new AtomicInteger(0);
        AriaBridgeService bridgeService = new AriaBridgeService(new NativeTurnRuntimePort() {
            @Override
            public NativeRuntimeMode mode() {
                return NativeRuntimeMode.JAVA_OFFLINE_TEST;
            }

            @Override
            public NativeTurnHandle submitTurn(NativeTurnRequest request) {
                runtimeCalls.incrementAndGet();
                throw new AssertionError("Reload/break events MUST NEVER invoke runtime/cloud calls");
            }

            @Override
            public boolean cancel(String requestId, String reason) {
                return false;
            }

            @Override
            public void onSessionChanged(SessionContext newSessionOrNull) {}

            @Override
            public void shutdown() {}
        });

        try {
            GameEventCapture capture = new GameEventCapture(bridgeService);
            List<String> invalidatedContainers = new ArrayList<>();
            capture.setInventoryAwarenessPort(new InventoryAwarenessPort() {
                @Override
                public void recordContainerObservation(SessionContext session, ObservedContainerRecord observation) {}

                @Override
                public void invalidateContainerAt(
                        String saveId, String playerUuid, String dimension, int x, int y, int z, String reason) {
                    invalidatedContainers.add(saveId + "|" + playerUuid + "|" + dimension + ":" + x + "," + y + "," + z + "|" + reason);
                }

                @Override
                public void markContainerUnloaded(String saveId, String playerUuid, ContainerIdentity identity) {}

                @Override
                public void recordUnsupportedStorage(
                        String saveId, String playerUuid, ContainerIdentity identity, String systemName, String reason) {}

                @Override
                public void onSessionEnded(SessionContext session) {}

                @Override
                public Optional<ObservedContainerRecord> inspectContainer(
                        SessionContext session, ContainerIdentity identity, ObservedContainerRecord liveOpenContainerOrNull) {
                    return Optional.empty();
                }

                @Override
                public InventoryEvidenceSnapshot inspectInventory(
                        SessionContext session, TurnGameContextCapture gameContext, String itemFilterOrNull,
                        ContainerIdentity containerFilterOrNull, int maxContainers, int maxItems) {
                    return null;
                }

                @Override
                public List<AggregatedItemCount> countItems(
                        SessionContext session, TurnGameContextCapture gameContext,
                        Collection<String> targetItemIdsOrTags, Map<String, Set<String>> tagMembers) {
                    return List.of();
                }
            });

            AtomicInteger knowledgeUpdates = new AtomicInteger(0);
            AtomicReference<String> lastInvalidationReason = new AtomicReference<>("");
            capture.setModpackKnowledgePort(new ModpackKnowledgePort() {
                @Override
                public void updateFromCapture(RuntimeKnowledgeCapture c) {
                    knowledgeUpdates.incrementAndGet();
                }

                @Override
                public void invalidate(String reason) {
                    lastInvalidationReason.set(reason);
                }

                @Override
                public long currentGeneration() {
                    return 0;
                }

                @Override
                public ItemLookupResult inspectItem(String queryOrItemId, int maxResults) {
                    return new ItemLookupResult(DataFreshness.unknown("test", "test"), CompletenessInfo.complete(0), List.of());
                }

                @Override
                public RecipeQueryResult findRecipes(String outputItemOrQuery, boolean includePartialAndUnsupported, int maxRecipes) {
                    return new RecipeQueryResult(DataFreshness.unknown("test", "test"), CompletenessInfo.complete(0), List.of(), List.of());
                }

                @Override
                public UsageQueryResult findItemUses(String inputItemOrQuery, boolean includePartialAndUnsupported, int maxUsages) {
                    return new UsageQueryResult(DataFreshness.unknown("test", "test"), CompletenessInfo.complete(0), List.of(), List.of());
                }

                @Override
                public IngredientResolutionResult resolveIngredient(RecipeIngredientSpec ingredient, int maxAlternatives) {
                    return new IngredientResolutionResult(DataFreshness.unknown("test", "test"), CompletenessInfo.complete(0), ingredient, List.of(), false, "");
                }

                @Override
                public List<String> getRecipeInputsSummary(RecipeRecord recipe, int maxInputs) {
                    return List.of();
                }

                @Override
                public List<String> getRecipeOutputsSummary(RecipeRecord recipe, int maxOutputs) {
                    return List.of();
                }

                @Override
                public List<IngredientAlternative> getAvailableAlternatives(
                        RecipeIngredientSpec ingredient, InventoryEvidenceSnapshot inventoryOrNull, int maxAlternatives) {
                    return List.of();
                }

                @Override
                public List<String> resolveTagMembers(String tagId, int maxMembers) {
                    return List.of();
                }

                @Override
                public KnowledgeMetrics getMetrics() {
                    return new KnowledgeMetrics(0, false, 0, 0, 0, 0, 0, 0, 0, Map.of(), "");
                }
            });

            List<Long> listenerGens = new ArrayList<>();
            capture.setKnowledgeCaptureListener(c -> listenerGens.add(c.generation()));

            long beforeGen = capture.getKnowledgeGeneration();
            capture.handleServerTagsReload();
            assertEquals(beforeGen + 1, capture.getKnowledgeGeneration());
            assertEquals("tags_updated_before_server_start", lastInvalidationReason.get());
            assertEquals(List.of(beforeGen + 1), listenerGens);

            RuntimeKnowledgeCapture syntheticCap = RuntimeKnowledgeCapture.empty(beforeGen + 2, "test_ready");
            capture.dispatchKnowledgeCapture(syntheticCap);
            assertEquals(1, knowledgeUpdates.get());
            assertEquals(List.of(beforeGen + 1, beforeGen + 2), listenerGens);

            bridgeService.onSessionStarted(SESSION_ALPHA);
            capture.handleBlockBreakInvalidation(
                    "minecraft:overworld",
                    10,
                    64,
                    20,
                    java.util.UUID.fromString(SESSION_ALPHA.playerUuid()),
                    SESSION_ALPHA.saveId());
            assertEquals(1, invalidatedContainers.size());
            assertTrue(invalidatedContainers.get(0).contains("save-j3-mc-001|" + SESSION_ALPHA.playerUuid()));
            assertTrue(invalidatedContainers.get(0).endsWith("|container_destroyed"));
            assertEquals(0, runtimeCalls.get());
        } finally {
            bridgeService.shutdown();
        }
    }

    @Test
    void asyncKnowledgePortDispatchAndInvalidateNeverBlockServerThreadUnderBarrier() throws Exception {
        java.util.concurrent.CountDownLatch buildEntered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch releaseBuild = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        com.aria.companion.tools.LocalModpackKnowledgeService backend =
                com.aria.companion.tools.LocalModpackKnowledgeService.createForLifecycleTesting(pool, cap -> {
                    buildEntered.countDown();
                    try {
                        releaseBuild.await();
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                });
        ModpackKnowledgePort asyncPort = new McRegistrationHooks.AsyncIndexingKnowledgePort(backend);
        AriaBridgeService bridgeService = new AriaBridgeService(new DummyRuntime());
        try {
            GameEventCapture capture = new GameEventCapture(bridgeService);
            capture.setModpackKnowledgePort(asyncPort);
            RuntimeKnowledgeCapture gen1 = new RuntimeKnowledgeCapture(
                    1L,
                    1_000L,
                    List.of(
                            new com.aria.companion.protocol.ItemIdentity(
                                    "minecraft:iron_ingot",
                                    "minecraft",
                                    "iron_ingot",
                                    "Iron Ingot",
                                    "",
                                    List.of(),
                                    true)),
                    Map.of(),
                    List.of(),
                    List.of(),
                    true,
                    List.of());

            // Dispatch on simulated server thread MUST return immediately even while indexer blocks at barrier.
            capture.dispatchKnowledgeCapture(gen1);
            assertTrue(buildEntered.await(5, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(1L, asyncPort.requestedGeneration());
            assertEquals(0L, asyncPort.publishedGeneration());
            assertNotEquals(
                    EvidenceStatus.VERIFIED_CURRENT,
                    asyncPort.inspectItem("minecraft:iron_ingot", 4).freshness().status());

            // Stopping/reloading invalidates immediately without blocking, and prevents gen1 from republishing later.
            asyncPort.invalidate("server_stopping");
            assertEquals(EvidenceStatus.UNKNOWN, asyncPort.inspectItem("minecraft:iron_ingot", 4).freshness().status());

            releaseBuild.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS));

            assertEquals(0L, asyncPort.publishedGeneration());
            assertFalse(asyncPort.getMetrics().indexReady());
            assertEquals(EvidenceStatus.UNKNOWN, asyncPort.inspectItem("minecraft:iron_ingot", 4).freshness().status());
        } finally {
            releaseBuild.countDown();
            backend.shutdown();
            pool.shutdownNow();
            bridgeService.shutdown();
        }
    }

    private static final class DummyRuntime implements NativeTurnRuntimePort {
        @Override
        public NativeRuntimeMode mode() {
            return NativeRuntimeMode.JAVA_OFFLINE_TEST;
        }

        @Override
        public NativeTurnHandle submitTurn(NativeTurnRequest request) {
            throw new AssertionError("No turn expected");
        }

        @Override
        public boolean cancel(String requestId, String reason) {
            return false;
        }

        @Override
        public void onSessionChanged(SessionContext newSessionOrNull) {}

        @Override
        public void shutdown() {}
    }
}
