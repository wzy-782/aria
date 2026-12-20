package com.aria.companion.game;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.memory.FilePlanningMemoryStore;
import com.aria.companion.memory.FileSharedMemoryStore;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SharedMemoryPort;
import com.aria.companion.protocol.TurnEvidenceProvider;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.TurnPlanningProvider;
import com.aria.companion.providers.CloudConfigManager;
import java.nio.file.Path;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class Wave4SnapshotAndSavedDataTest {

    @TempDir
    Path tempDir;

    @Test
    void isAriaOwnedMenuSkipsAriaNamespaceAndHandlesUnregisteredMenuType() {
        MenuType<DummyMenu> dummyType = new MenuType<>((id, inv) -> new DummyMenu(null, id), FeatureFlags.VANILLA_SET);
        AbstractContainerMenu typedMenu = new DummyMenu(dummyType, 1);
        AbstractContainerMenu untypedMenu = new DummyMenu(null, 2);

        assertTrue(SnapshotCapture.isAriaOwnedMenu(
                typedMenu, t -> ResourceLocation.fromNamespaceAndPath(ProtocolConstants.MOD_ID, "custom_panel")));
        assertFalse(SnapshotCapture.isAriaOwnedMenu(
                typedMenu, t -> ResourceLocation.fromNamespaceAndPath("minecraft", "generic_9x3")));
        assertFalse(SnapshotCapture.isAriaOwnedMenu(
                typedMenu, t -> ResourceLocation.fromNamespaceAndPath("other_mod", "crate")));
        assertFalse(SnapshotCapture.isAriaOwnedMenu(typedMenu, t -> null));
        // AbstractContainerMenu(null, id).getType() throws UnsupportedOperationException.
        assertFalse(SnapshotCapture.isAriaOwnedMenu(
                untypedMenu, t -> ResourceLocation.fromNamespaceAndPath(ProtocolConstants.MOD_ID, "custom_panel")));
        assertFalse(SnapshotCapture.isAriaOwnedMenu(null, t -> null));
    }

    @Test
    void createBridgeServiceAutoWiresSharedMemoryOnlyForDiskBackedPlanningStore() {
        CloudConfigManager cfg = new CloudConfigManager(
                NativeRuntimeMode.JAVA_LIVE, tempDir.resolve("cloud.json"));
        AriaBridgeService diskBridge = null;
        AriaBridgeService memBridge = null;
        try {
            Path memDir = tempDir.resolve("planning_mem");
            diskBridge = McRegistrationHooks.createBridgeService(
                    AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 5_000),
                    cfg,
                    TurnEvidenceProvider.NONE,
                    providerWith(new FilePlanningMemoryStore(memDir)));
            assertInstanceOf(FileSharedMemoryStore.class, diskBridge.getSharedMemoryPort());
            assertEquals(
                    memDir.toAbsolutePath().normalize().resolve(FileSharedMemoryStore.SUBDIR_NAME),
                    ((FileSharedMemoryStore) diskBridge.getSharedMemoryPort()).storageRootDir().orElseThrow());

            memBridge = McRegistrationHooks.createBridgeService(
                    AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 5_000),
                    cfg,
                    TurnEvidenceProvider.NONE,
                    providerWith(FilePlanningMemoryStore.inMemory()));
            assertSame(SharedMemoryPort.NONE, memBridge.getSharedMemoryPort());
        } finally {
            if (diskBridge != null) {
                diskBridge.shutdown();
            }
            if (memBridge != null) {
                memBridge.shutdown();
            }
            cfg.shutdown();
        }
    }

    private static TurnPlanningProvider providerWith(PlanningMemoryPort memoryPort) {
        return new TurnPlanningProvider() {
            @Override
            public PlanningTurnBundle preparePlanningTurn(
                    String requestId,
                    SessionContext session,
                    String playerMessage,
                    TurnGameContextCapture gameContext,
                    KnowledgeEvidenceBundle evidence) {
                return null;
            }

            @Override
            public PlanningMemoryPort memoryPort() {
                return memoryPort;
            }
        };
    }

    private static final class DummyMenu extends AbstractContainerMenu {
        DummyMenu(MenuType<?> menuType, int containerId) {
            super(menuType, containerId);
        }

        @Override
        public ItemStack quickMoveStack(Player player, int index) {
            return ItemStack.EMPTY;
        }

        @Override
        public boolean stillValid(Player player) {
            return true;
        }
    }
}
