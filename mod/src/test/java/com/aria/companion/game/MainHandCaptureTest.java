package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.MainHandState;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.SessionContext;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Pure JUnit 5 tests for J1 immutable main-hand item capture ({@link SnapshotCapture},
 * {@link GameThreadBridge#captureMainHandAsync}, and {@link GameEventCapture.LiveGameThreadBridge}).
 */
class MainHandCaptureTest {
    private static final SessionContext SESSION_ALPHA = new SessionContext(
            "sess-j1-alpha-001",
            "save-j1-alpha-0001",
            "11111111-2222-3333-4444-555555555555");

    @BeforeAll
    static void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void emptyHandAndAirStacksNormalizeToCanonicalEmptySnapshot() {
        assertEquals(HeldItemSnapshot.emptyHand(), SnapshotCapture.summarizeMainHand(null));
        assertEquals(HeldItemSnapshot.emptyHand(), SnapshotCapture.summarizeMainHand(ItemStack.EMPTY));
        assertEquals(HeldItemSnapshot.emptyHand(), SnapshotCapture.summarizeMainHand(new ItemStack(Items.AIR, 1)));
        assertEquals(HeldItemSnapshot.emptyHand(), SnapshotCapture.summarizeMainHand(new ItemStack(Items.COMPASS, 0)));

        HeldItemSnapshot empty = SnapshotCapture.summarizeMainHand(ItemStack.EMPTY);
        assertTrue(empty.empty());
        assertEquals("", empty.itemId());
        assertEquals("", empty.displayName());
        assertEquals(0, empty.count());
        assertEquals(0, empty.damage());
        assertEquals(0, empty.maxDamage());
        assertTrue(empty.enchantments().isEmpty());
        assertTrue(empty.components().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> empty.enchantments().add("x"));
        assertThrows(UnsupportedOperationException.class, () -> empty.components().put("k", "v"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void switchingItemsProducesDistinctDeeplyImmutableSnapshotsUnaffectedBySourceMutation() {
        // Item A: customized compass with lore and custom_data keys.
        ItemStack itemA = new ItemStack(Items.COMPASS, 1);
        itemA.set(DataComponents.CUSTOM_NAME, Component.literal("指南针"));
        itemA.set(DataComponents.RARITY, Rarity.UNCOMMON);
        itemA.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("指向世界出生点"))));
        CompoundTag rawTag = new CompoundTag();
        rawTag.putString("waypoint_hint", "raw_value_must_not_leak");
        itemA.set(DataComponents.CUSTOM_DATA, CustomData.of(rawTag));

        HeldItemSnapshot snapA = SnapshotCapture.summarizeMainHand(itemA);

        // Mutate the source ItemStack A aggressively after capture.
        itemA.setCount(42);
        itemA.set(DataComponents.CUSTOM_NAME, Component.literal("被修改后的名字"));
        itemA.set(DataComponents.LORE, new ItemLore(List.of(Component.literal("修改后的描述"))));

        assertFalse(snapA.empty());
        assertEquals("minecraft:compass", snapA.itemId());
        assertEquals("指南针", snapA.displayName());
        assertEquals(1, snapA.count());
        assertEquals("uncommon", snapA.components().get("rarity"));
        List<String> loreA = (List<String>) snapA.components().get("lore");
        assertEquals(List.of("指向世界出生点"), loreA);
        assertThrows(UnsupportedOperationException.class, () -> loreA.add("mutated"));
        assertThrows(UnsupportedOperationException.class, () -> snapA.components().put("extra", true));
        assertThrows(UnsupportedOperationException.class, () -> snapA.enchantments().add("fake"));

        // Switch to Item B: damaged diamond sword with distinct metadata.
        ItemStack itemB = new ItemStack(Items.DIAMOND_SWORD, 1);
        itemB.setDamageValue(120);
        itemB.set(DataComponents.CUSTOM_NAME, Component.literal("探险之刃"));
        itemB.set(DataComponents.RARITY, Rarity.RARE);

        HeldItemSnapshot snapB = SnapshotCapture.summarizeMainHand(itemB);

        // Mutate source ItemStack B after capture.
        itemB.setDamageValue(999);
        itemB.setCount(0);

        assertFalse(snapB.empty());
        assertEquals("minecraft:diamond_sword", snapB.itemId());
        assertEquals("探险之刃", snapB.displayName());
        assertEquals(1, snapB.count());
        assertEquals(120, snapB.damage());
        assertEquals(1561, snapB.maxDamage());
        assertEquals("rare", snapB.components().get("rarity"));

        // Item A and Item B snapshots are strictly distinct and independent.
        assertNotEquals(snapA, snapB);
        assertNotEquals(snapA.itemId(), snapB.itemId());

        // Switching to empty hand yields canonical empty snapshot.
        HeldItemSnapshot snapEmpty = SnapshotCapture.summarizeMainHand(ItemStack.EMPTY);
        assertTrue(snapEmpty.empty());
        assertNotEquals(snapB, snapEmpty);
    }

    @Test
    void captureMainHandOnServerThreadRejectsNullPlayer() {
        assertThrows(NullPointerException.class, () -> SnapshotCapture.captureMainHandOnServerThread(null));
    }

    @Test
    void defaultGameThreadBridgeDelegatesToCaptureSnapshotAsyncAndDeeplyFreezesResult() {
        AriaProtocolModels.ItemStackSummary mutableMainHand = new AriaProtocolModels.ItemStackSummary();
        mutableMainHand.itemId = "create:brass_hand";
        mutableMainHand.displayName = "黄铜手部零件";
        mutableMainHand.count = 2;
        mutableMainHand.enchantments = new ArrayList<>(List.of("minecraft:unbreaking 1"));
        Map<String, Object> nested = new HashMap<>();
        nested.put("tier", "brass");
        mutableMainHand.components = new HashMap<>();
        mutableMainHand.components.put("rarity", "uncommon");
        mutableMainHand.components.put("meta", nested);

        // Legacy implementation overriding only pre-J1 methods must remain 100% compatible.
        GameThreadBridge legacyBridge = new GameThreadBridge() {
            @Override
            public void runOnServerThread(Runnable task) {
                task.run();
            }

            @Override
            public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session) {
                AriaProtocolModels.WorldSnapshot snap = new AriaProtocolModels.WorldSnapshot();
                snap.dimension = "minecraft:the_nether";
                snap.capturedAtMs = 1_765_793_500_000L;
                snap.equipment.mainHand = mutableMainHand;
                snap.unknownFields.add("curios_not_installed");
                return CompletableFuture.completedFuture(snap);
            }

            @Override
            public ApplyOutcome applyCompanionActionOnServerThread(
                    SessionContext session, AllowedActionType action, String reason) {
                return ApplyOutcome.APPLIED;
            }

            @Override
            public boolean summonOrCallCompanion(SessionContext session) {
                return false;
            }

            @Override
            public void showOverheadBubbleOnCompanion(SessionContext session, String bubbleText, long durationMs) {}

            @Override
            public boolean isSessionStillCurrent(SessionContext session) {
                return true;
            }
        };

        MainHandCaptureResult result = legacyBridge.captureMainHandAsync(SESSION_ALPHA).join();

        // Mutate the source DTO after capture to verify deep immutability.
        mutableMainHand.itemId = "minecraft:dirt";
        mutableMainHand.enchantments.add("mutated");
        nested.put("tier", "mutated");

        assertFalse(result.mainHandItem().empty());
        assertEquals(MainHandState.PRESENT, result.captureState());
        assertEquals("create:brass_hand", result.mainHandItem().itemId());
        assertEquals("黄铜手部零件", result.mainHandItem().displayName());
        assertEquals(2, result.mainHandItem().count());
        assertEquals(List.of("minecraft:unbreaking 1"), result.mainHandItem().enchantments());
        assertEquals("brass", ((Map<?, ?>) result.mainHandItem().components().get("meta")).get("tier"));
        assertEquals("minecraft:the_nether", result.dimension());
        assertEquals(1_765_793_500_000L, result.capturedAtMs());
        assertEquals(List.of("curios_not_installed"), result.unknownFields());
        assertThrows(UnsupportedOperationException.class, () -> result.unknownFields().add("x"));

        // Null session degrades safely to UNKNOWN without throwing.
        MainHandCaptureResult nullSessionResult = legacyBridge.captureMainHandAsync(null).join();
        assertTrue(nullSessionResult.mainHandItem().empty());
        assertEquals(MainHandState.UNKNOWN, nullSessionResult.captureState());
        assertTrue(nullSessionResult.unknownFields().contains("session_null"));

        // NO_OP bridge also reports UNKNOWN (server_unavailable) cleanly, distinct from confirmed EMPTY.
        MainHandCaptureResult noopResult = GameThreadBridge.NO_OP.captureMainHandAsync(SESSION_ALPHA).join();
        assertTrue(noopResult.mainHandItem().empty());
        assertEquals(MainHandState.UNKNOWN, noopResult.captureState());
        assertEquals("unknown", noopResult.dimension());
        assertTrue(noopResult.unknownFields().contains("server_unavailable"));

        // Confirmed empty hand returns EMPTY, not UNKNOWN.
        MainHandCaptureResult confirmedEmpty = MainHandCaptureResult.empty("minecraft:overworld", 1_765_793_500_000L);
        assertEquals(MainHandState.EMPTY, confirmedEmpty.captureState());
        assertTrue(confirmedEmpty.mainHandItem().empty());
    }

    @Test
    void liveGameThreadBridgeHandlesMissingServerAndNullSessionWithoutThrowing() {
        NativeTurnRuntimePort dummyRuntime = new NativeTurnRuntimePort() {
            @Override
            public NativeRuntimeMode mode() {
                return NativeRuntimeMode.JAVA_OFFLINE_TEST;
            }

            @Override
            public NativeTurnHandle submitTurn(NativeTurnRequest request) {
                throw new AssertionError("No turn should be submitted in bridge unavailable test");
            }

            @Override
            public boolean cancel(String requestId, String reason) {
                return false;
            }

            @Override
            public void onSessionChanged(SessionContext newSessionOrNull) {}

            @Override
            public void shutdown() {}
        };
        AriaBridgeService bridgeService = new AriaBridgeService(dummyRuntime);
        try {
            GameEventCapture capture = new GameEventCapture(bridgeService);
            GameEventCapture.LiveGameThreadBridge liveBridge = capture.new LiveGameThreadBridge();

            MainHandCaptureResult noServer = liveBridge.captureMainHandAsync(SESSION_ALPHA).join();
            assertTrue(noServer.mainHandItem().empty());
            assertEquals(MainHandState.UNKNOWN, noServer.captureState());
            assertEquals("unknown", noServer.dimension());
            assertTrue(noServer.unknownFields().contains("server_unavailable"));

            MainHandCaptureResult nullSession = liveBridge.captureMainHandAsync(null).join();
            assertTrue(nullSession.mainHandItem().empty());
            assertEquals(MainHandState.UNKNOWN, nullSession.captureState());
            assertTrue(nullSession.unknownFields().contains("session_null"));

            assertFalse(liveBridge.isSessionStillCurrent(SESSION_ALPHA));
        } finally {
            bridgeService.shutdown();
        }
    }
}
