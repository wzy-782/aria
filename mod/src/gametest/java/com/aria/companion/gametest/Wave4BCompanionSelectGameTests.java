package com.aria.companion.gametest;

import com.aria.companion.game.ActiveCompanionRegistry;
import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaWorldData;
import com.aria.companion.game.CompanionSelectNetwork;
import com.aria.companion.game.CompanionSelectNetwork.SelectCompanionPayload;
import com.aria.companion.game.GameEventCapture;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.memory.FileSharedMemoryStore;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SharedMemoryPort;
import com.mojang.authlib.GameProfile;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Headless NeoForge 1.21.1 GameTest for Wave 4B Track 2 {@link CompanionSelectNetwork}.
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class Wave4BCompanionSelectGameTests {
    private static final int BLOCK_FLAGS = 2 | 16;
    private static final int PLATFORM_RADIUS = 5;

    private Wave4BCompanionSelectGameTests() {}

    @GameTest(template = "empty", batch = "wave4b_select_01", timeoutTicks = 240)
    public static void w4b_selectCompanionPayloadSwitchesEquipmentAndCreatesNoMemory(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos abs = helper.absolutePos(BlockPos.ZERO);
        BlockPos base = new BlockPos((abs.getX() & ~15) + 8, abs.getY() + 14, (abs.getZ() & ~15) + 8);
        UUID ownerId = UUID.randomUUID();
        UUID removedId = UUID.randomUUID();
        RecordingFakePlayer owner = new RecordingFakePlayer(level, new GameProfile(ownerId, "W4BSelect"));
        RecordingFakePlayer removed = new RecordingFakePlayer(level, new GameProfile(removedId, "W4BSelectRem"));

        GameEventCapture globalCapture = McRegistrationHooks.getEventCapture();
        helper.assertTrue(globalCapture != null, "Expected registered global GameEventCapture");
        SharedMemoryPort prevShared = globalCapture.getSharedMemoryPort();
        Path tempDir = null;

        try {
            tempDir = Files.createTempDirectory("aria-w4b-select-");
            FileSharedMemoryStore isolatedShared =
                    FileSharedMemoryStore.underPlanningMemoryDir(tempDir.resolve("mem"));
            globalCapture.setSharedMemoryPort(isolatedShared);

            buildArena(level, base);
            owner.moveTo(base.getX() + 0.5D, base.getY() + 1, base.getZ() + 0.5D, 0.0F, 0.0F);
            owner.setOldPosAndRot();

            AriaWorldData worldData = AriaWorldData.get(server);
            String saveId = worldData.getSaveId();
            SessionContext session = new SessionContext("sess-w4b-select", saveId, ownerId.toString());

            AriaCompanionEntity.SummonResult summoned = AriaCompanionEntity.summonOrRecall(owner);
            helper.assertTrue(summoned.safeSpotFound() && summoned.companion() != null, "summonOrRecall must succeed");
            AriaCompanionEntity companion = summoned.companion();
            helper.assertTrue(worldData.getActiveCharacter(ownerId) == PlanningCompanionId.ARIA, "Starts as ARIA");
            helper.assertTrue(companion.getActiveCharacter() == PlanningCompanionId.ARIA, "Entity starts as ARIA");
            companion.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));

            // ARIA -> EMBER via handleSelectCompanion.
            dispatch(helper, owner, new SelectCompanionPayload("ember"));
            assertActive(helper, worldData, session, ownerId, companion, PlanningCompanionId.EMBER);
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.MAINHAND).isEmpty(),
                    "Ember must not inherit Aria's iron sword");
            companion.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.GOLDEN_HELMET));

            // EMBER -> LYRA (with trim/case normalization).
            owner.messages.clear();
            dispatch(helper, owner, new SelectCompanionPayload(" LYRA "));
            assertActive(helper, worldData, session, ownerId, companion, PlanningCompanionId.LYRA);
            helper.assertTrue(!owner.messages.isEmpty(), "Expected character_switched message on EMBER -> LYRA");
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.MAINHAND).isEmpty()
                            && companion.getItemBySlot(EquipmentSlot.HEAD).isEmpty(),
                    "Lyra must start with empty equipment");
            companion.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.DIAMOND_BOOTS));

            // Same-character payload (e.g. fast double-click) is a silent no-op without duplicate message.
            owner.messages.clear();
            dispatch(helper, owner, new SelectCompanionPayload("lyra"));
            assertActive(helper, worldData, session, ownerId, companion, PlanningCompanionId.LYRA);
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.FEET).is(Items.DIAMOND_BOOTS),
                    "Same-character no-op must keep Lyra's boots");
            helper.assertTrue(owner.messages.isEmpty(),
                    "Same-character payload must not emit duplicate message, got " + owner.messages);

            // Invalid/blank companionIds and null payload leave LYRA active without switching or messaging.
            owner.messages.clear();
            for (String invalid : new String[] {null, "", "   ", "lira", "amber", "unknown", "艾莉娅"}) {
                dispatch(helper, owner, new SelectCompanionPayload(invalid));
                assertActive(helper, worldData, session, ownerId, companion, PlanningCompanionId.LYRA);
                helper.assertTrue(companion.getItemBySlot(EquipmentSlot.FEET).is(Items.DIAMOND_BOOTS),
                        "Invalid ID must keep Lyra's boots: " + invalid);
            }
            CompanionSelectNetwork.handleSelectCompanion(null, stubContext(owner, new AtomicInteger()));
            helper.assertTrue(owner.messages.isEmpty(),
                    "Invalid/blank companionId must be ignored silently, got " + owner.messages);

            // Removed ServerPlayer is ignored.
            removed.discard();
            dispatch(helper, removed, new SelectCompanionPayload("ember"));
            helper.assertTrue(worldData.getActiveCharacter(removedId) == PlanningCompanionId.ARIA,
                    "Removed player must not switch companion");

            // Switch back to ARIA to confirm live equipment restoration, and verify Ember/Lyra stored slots.
            dispatch(helper, owner, new SelectCompanionPayload("aria"));
            assertActive(helper, worldData, session, ownerId, companion, PlanningCompanionId.ARIA);
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.MAINHAND).is(Items.IRON_SWORD),
                    "Aria's iron sword must be restored");
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.HEAD).isEmpty()
                            && companion.getItemBySlot(EquipmentSlot.FEET).isEmpty(),
                    "Aria must not inherit Ember/Lyra armor");
            helper.assertTrue(
                    worldData.getCompanionEquipmentSlot(ownerId, PlanningCompanionId.EMBER, EquipmentSlot.HEAD)
                            .is(Items.GOLDEN_HELMET),
                    "Ember's golden helmet must remain persisted");
            helper.assertTrue(
                    worldData.getCompanionEquipmentSlot(ownerId, PlanningCompanionId.LYRA, EquipmentSlot.FEET)
                            .is(Items.DIAMOND_BOOTS),
                    "Lyra's diamond boots must remain persisted");

            // Canon invariant: zero shared-memory entries created for any companion.
            SharedMemoryPort globalShared = McRegistrationHooks.getOrCreateSharedMemoryStore();
            for (PlanningCompanionId id : PlanningCompanionId.values()) {
                SharedMemoryPort.ScopeSnapshot isoSnap = isolatedShared.loadSnapshot(session, id.id());
                helper.assertTrue(isoSnap.isEmpty() && isoSnap.entries().isEmpty(),
                        "Expected zero isolated shared-memory entries for " + id + ", got " + isoSnap);
                SharedMemoryPort.ScopeSnapshot globalSnap = globalShared.loadSnapshot(session, id.id());
                helper.assertTrue(globalSnap.isEmpty() && globalSnap.entries().isEmpty(),
                        "Expected zero global shared-memory entries for " + id + ", got " + globalSnap);
            }

            helper.succeed();
        } catch (Exception ex) {
            helper.fail("w4b_selectCompanionPayload failed: " + ex);
        } finally {
            globalCapture.setSharedMemoryPort(prevShared);
            deleteRecursively(tempDir);
            cleanup(level, server, base, ownerId, removedId);
        }
    }

    private static void dispatch(GameTestHelper helper, ServerPlayer player, SelectCompanionPayload payload) {
        AtomicInteger enqueues = new AtomicInteger();
        IPayloadContext ctx = stubContext(player, enqueues);
        CompanionSelectNetwork.handleSelectCompanion(payload, ctx);
        helper.assertTrue(enqueues.get() == 1, "Expected enqueueWork called once, got " + enqueues.get());
    }

    private static IPayloadContext stubContext(ServerPlayer player, AtomicInteger enqueues) {
        return (IPayloadContext) Proxy.newProxyInstance(
                IPayloadContext.class.getClassLoader(),
                new Class<?>[] {IPayloadContext.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "enqueueWork" -> {
                        enqueues.incrementAndGet();
                        ((Runnable) args[0]).run();
                        yield CompletableFuture.completedFuture(null);
                    }
                    case "player" -> player;
                    default -> throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                });
    }

    private static void assertActive(
            GameTestHelper helper,
            AriaWorldData worldData,
            SessionContext session,
            UUID ownerId,
            AriaCompanionEntity companion,
            PlanningCompanionId expected) {
        helper.assertTrue(worldData.getActiveCharacter(ownerId) == expected,
                "Expected AriaWorldData " + expected + ", got " + worldData.getActiveCharacter(ownerId));
        helper.assertTrue(ActiveCompanionRegistry.resolve(session) == expected,
                "Expected ActiveCompanionRegistry " + expected + ", got " + ActiveCompanionRegistry.resolve(session));
        helper.assertTrue(companion.getActiveCharacter() == expected,
                "Expected entity " + expected + ", got " + companion.getActiveCharacter());
    }

    private static void buildArena(ServerLevel level, BlockPos base) {
        for (int dx = -PLATFORM_RADIUS; dx <= PLATFORM_RADIUS; dx++) {
            for (int dz = -PLATFORM_RADIUS; dz <= PLATFORM_RADIUS; dz++) {
                level.setBlock(base.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), BLOCK_FLAGS);
                for (int dy = 1; dy <= 4; dy++) {
                    level.setBlock(base.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), BLOCK_FLAGS);
                }
            }
        }
    }

    private static void cleanup(ServerLevel level, MinecraftServer server, BlockPos base, UUID... owners) {
        AriaWorldData worldData = AriaWorldData.get(server);
        for (UUID ownerId : owners) {
            for (ServerLevel lvl : server.getAllLevels()) {
                List<AriaCompanionEntity> toDiscard = new ArrayList<>();
                for (Entity entity : lvl.getAllEntities()) {
                    if (entity instanceof AriaCompanionEntity c && c.getOwnerUuid().map(ownerId::equals).orElse(false)) {
                        toDiscard.add(c);
                    }
                }
                toDiscard.forEach(Entity::discard);
            }
            for (PlanningCompanionId id : PlanningCompanionId.values()) {
                worldData.setCompanionEquipment(ownerId, id, Map.of());
            }
            worldData.setActiveCharacter(ownerId, PlanningCompanionId.ARIA);
            worldData.clearCompanionUuid(ownerId);
            ActiveCompanionRegistry.clearOwner(ownerId);
        }
        AABB box = new AABB(base).inflate(PLATFORM_RADIUS + 3, 6, PLATFORM_RADIUS + 3);
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, box, e -> !e.isRemoved())) {
            item.discard();
        }
        for (int dx = -PLATFORM_RADIUS; dx <= PLATFORM_RADIUS; dx++) {
            for (int dz = -PLATFORM_RADIUS; dz <= PLATFORM_RADIUS; dz++) {
                for (int dy = 0; dy <= 4; dy++) {
                    level.setBlock(base.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), BLOCK_FLAGS);
                }
            }
        }
    }

    private static void deleteRecursively(@Nullable Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        } catch (IOException ignored) {
            // Best-effort temp cleanup.
        }
    }

    private static final class RecordingFakePlayer extends FakePlayer {
        final List<Component> messages = new ArrayList<>();

        RecordingFakePlayer(ServerLevel level, GameProfile profile) {
            super(level, profile);
        }

        @Override
        public void displayClientMessage(Component chatComponent, boolean actionBar) {
            this.messages.add(chatComponent);
        }

        @Override
        public void sendSystemMessage(Component component) {
            this.messages.add(component);
        }

        @Override
        public void sendSystemMessage(Component component, boolean bypassHiddenChat) {
            this.messages.add(component);
        }
    }
}
