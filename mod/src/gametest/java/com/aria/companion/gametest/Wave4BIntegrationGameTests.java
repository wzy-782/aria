package com.aria.companion.gametest;

import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.game.ActiveCompanionRegistry;
import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.AriaWorldData;
import com.aria.companion.game.CompanionEquipmentMenu;
import com.aria.companion.game.GameEventCapture;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.game.SnapshotCapture;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.memory.FilePlanningMemoryStore;
import com.aria.companion.memory.FileSharedMemoryStore;
import com.aria.companion.protocol.InventoryEvidenceSnapshot;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnHandle;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.NativeTurnRuntimePort;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningGoalStatus;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlanningMemoryPort.HomeCoordinate;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SharedMemoryPort;
import com.aria.companion.protocol.SharedMemoryPort.TurnCommitInput;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.TurnGameContextCapture.CompanionEquipmentEntry;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.CommandDispatcher;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;
import javax.annotation.Nullable;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.BusBuilder;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Headless NeoForge 1.21.1 integration GameTests for Wave 4B Track 1:
 * (1) CompanionEquipmentMenu exclusion from container capture + chest positive control + companionEquipment capture;
 * (2) /aria memory (status, export, reset, reset confirm) and /aria equipment commands;
 * (3) switchCompanionCharacter helper and one-time first-join hint.
 */
@GameTestHolder(AriaGameTestMod.MOD_ID)
@PrefixGameTestTemplate(false)
public final class Wave4BIntegrationGameTests {
    private static final int BLOCK_FLAGS = 2 | 16;
    private static final int PLATFORM_RADIUS = 5;

    private Wave4BIntegrationGameTests() {}

    @GameTest(template = "empty", batch = "wave4b_int_01", timeoutTicks = 240)
    public static void w4b_01EquipmentMenuExcludedChestCapturedAndEquipmentAwareness(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = arenaBase(helper, 14);
        BlockPos chestPos = base.offset(1, 1, 0);
        UUID ownerId = UUID.randomUUID();
        MenuFakePlayer owner = new MenuFakePlayer(level, new GameProfile(ownerId, "W4BOwner1"));
        AriaBridgeService bridge = null;
        IEventBus localBus = null;

        try {
            buildArena(level, base);
            placePlayer(owner, base.above());

            // Place a real chest holding emeralds right next to the player and companion.
            level.setBlock(chestPos, Blocks.CHEST.defaultBlockState(), BLOCK_FLAGS);
            ChestBlockEntity chestBe = (ChestBlockEntity) level.getBlockEntity(chestPos);
            helper.assertTrue(chestBe != null, "Expected ChestBlockEntity at " + chestPos);
            chestBe.setItem(0, new ItemStack(Items.EMERALD, 7));

            AriaCompanionEntity companion = summonReady(helper, owner);
            ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
            sword.setDamageValue(61);
            sword.set(DataComponents.CUSTOM_NAME, Component.literal("§b晨星 (1200, 64, -3400)"));
            companion.setItemSlot(EquipmentSlot.MAINHAND, sword);
            companion.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.TORCH, 12));

            SaveScopedInventoryService inv = new SaveScopedInventoryService();
            bridge = new AriaBridgeService(noopRuntime());
            GameEventCapture capture = new GameEventCapture(bridge);
            capture.setInventoryAwarenessPort(inv);
            localBus = BusBuilder.builder().build();
            capture.register(localBus);
            localBus.post(new ServerStartedEvent(server));
            localBus.post(new PlayerEvent.PlayerLoggedInEvent(owner));

            String saveId = AriaWorldData.get(server).getSaveId();
            SessionContext session = bridge.getActiveSession()
                    .orElse(new SessionContext("sess-w4b-01", saveId, ownerId.toString()));

            // Open CompanionEquipmentMenu right next to the chest: must be ignored by SnapshotCapture & InventoryAwarenessPort.
            helper.assertTrue(companion.openEquipmentMenu(owner), "Expected equipment menu to open");
            helper.assertTrue(owner.containerMenu instanceof CompanionEquipmentMenu, "Expected CompanionEquipmentMenu");
            AbstractContainerMenu eqMenu = owner.containerMenu;
            long now = System.currentTimeMillis();
            helper.assertTrue(
                    SnapshotCapture.captureOpenContainerOnServerThread(owner, session, eqMenu, now, false) == null,
                    "CompanionEquipmentMenu must return null on open capture");
            helper.assertTrue(
                    SnapshotCapture.captureOpenContainerOnServerThread(owner, session, eqMenu, now + 1L, true) == null,
                    "CompanionEquipmentMenu must return null on close capture");

            localBus.post(new PlayerContainerEvent.Open(owner, eqMenu));
            localBus.post(new PlayerContainerEvent.Close(owner, eqMenu));
            owner.closeContainer();

            TurnGameContextCapture ctxAria = SnapshotCapture.captureTurnContextOnServerThread(owner, session);
            InventoryEvidenceSnapshot afterEq = inv.inspectInventory(session, ctxAria, null, null, 16, 64);
            helper.assertTrue(afterEq.containers().isEmpty(),
                    "CompanionEquipmentMenu must not be recorded as an observed container: " + afterEq.containers());

            // Positive control: opening the real chest IS captured and recorded.
            helper.assertTrue(owner.openMenu(chestBe).isPresent(), "Expected chest menu to open");
            AbstractContainerMenu chestMenu = owner.containerMenu;
            ObservedContainerRecord chestRec = SnapshotCapture.captureOpenContainerOnServerThread(
                    owner, session, chestMenu, now + 10L, false);
            helper.assertTrue(chestRec != null, "Expected non-null ObservedContainerRecord for real chest");
            helper.assertTrue(
                    chestRec.stacks().stream().anyMatch(s -> "minecraft:emerald".equals(s.itemId()) && s.count() == 7),
                    "Expected 7 emeralds in chest capture, got " + chestRec.stacks());
            localBus.post(new PlayerContainerEvent.Open(owner, chestMenu));
            localBus.post(new PlayerContainerEvent.Close(owner, chestMenu));
            owner.closeContainer();

            InventoryEvidenceSnapshot afterChest = inv.inspectInventory(session, ctxAria, null, null, 16, 64);
            helper.assertTrue(
                    afterChest.containers().stream()
                            .flatMap(c -> c.stacks().stream())
                            .anyMatch(s -> "minecraft:emerald".equals(s.itemId())),
                    "Expected chest emerald in InventoryAwarenessPort");
            helper.assertTrue(
                    afterChest.containers().stream()
                            .flatMap(c -> c.stacks().stream())
                            .noneMatch(s -> "minecraft:diamond_sword".equals(s.itemId())),
                    "Companion sword must never appear in observed containers");

            // companionEquipment captures durability, count, and sanitized custom name for Aria.
            helper.assertTrue(ctxAria.companionEquipment().size() == 2,
                    "Expected 2 Aria equipment entries, got " + ctxAria.companionEquipment());
            CompanionEquipmentEntry mainEntry = findSlot(ctxAria.companionEquipment(), "mainhand");
            CompanionEquipmentEntry offEntry = findSlot(ctxAria.companionEquipment(), "offhand");
            helper.assertTrue(mainEntry != null
                            && "minecraft:diamond_sword".equals(mainEntry.itemId())
                            && mainEntry.maxDamage() == sword.getMaxDamage()
                            && mainEntry.durabilityRemaining() == sword.getMaxDamage() - 61
                            && mainEntry.displayName().contains("晨星")
                            && !mainEntry.displayName().contains("§")
                            && !mainEntry.displayName().contains("1200"),
                    "Unexpected mainhand entry: " + mainEntry);
            helper.assertTrue(offEntry != null
                            && "minecraft:torch".equals(offEntry.itemId())
                            && offEntry.count() == 12
                            && offEntry.maxDamage() == 0,
                    "Unexpected offhand entry: " + offEntry);

            // Character switch isolates Ember's equipment from Aria's and restores Aria's on switch back.
            helper.assertTrue(capture.switchCompanionCharacter(owner, PlanningCompanionId.EMBER), "Switch to Ember");
            TurnGameContextCapture ctxEmberEmpty = SnapshotCapture.captureTurnContextOnServerThread(owner, session);
            helper.assertTrue(ctxEmberEmpty.companionEquipment().isEmpty(),
                    "Ember should start with empty equipment, got " + ctxEmberEmpty.companionEquipment());
            companion.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.GOLDEN_HELMET));
            TurnGameContextCapture ctxEmber = SnapshotCapture.captureTurnContextOnServerThread(owner, session);
            helper.assertTrue(ctxEmber.companionEquipment().size() == 1
                            && "minecraft:golden_helmet".equals(ctxEmber.companionEquipment().get(0).itemId()),
                    "Expected Ember golden helmet, got " + ctxEmber.companionEquipment());

            helper.assertTrue(capture.switchCompanionCharacter(owner, PlanningCompanionId.ARIA), "Switch back to Aria");
            TurnGameContextCapture ctxAriaBack = SnapshotCapture.captureTurnContextOnServerThread(owner, session);
            helper.assertTrue(ctxAriaBack.companionEquipment().size() == 2
                            && findSlot(ctxAriaBack.companionEquipment(), "mainhand") != null,
                    "Expected Aria equipment restored, got " + ctxAriaBack.companionEquipment());

            // Fallback to AriaWorldData when the live companion entity is discarded/unloaded.
            companion.discard();
            TurnGameContextCapture ctxFallback = SnapshotCapture.captureTurnContextOnServerThread(owner, session);
            helper.assertTrue(ctxFallback.companionEquipment().size() == 2,
                    "Expected AriaWorldData fallback when companion absent, got " + ctxFallback.companionEquipment());

            // Re-summon and unequip -> empty companionEquipment.
            AriaCompanionEntity resummoned = summonReady(helper, owner);
            resummoned.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            resummoned.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            TurnGameContextCapture ctxEmpty = SnapshotCapture.captureTurnContextOnServerThread(owner, session);
            helper.assertTrue(ctxEmpty.companionEquipment().isEmpty(),
                    "Expected empty companionEquipment after unequipping, got " + ctxEmpty.companionEquipment());

            helper.succeed();
        } finally {
            if (localBus != null) {
                localBus.post(new ServerStoppingEvent(server));
            }
            if (bridge != null) {
                bridge.shutdown();
            }
            if (level.getBlockEntity(chestPos) instanceof ChestBlockEntity cbe) {
                cbe.clearContent();
            }
            cleanup(level, server, base, ownerId);
        }
    }

    @GameTest(template = "empty", batch = "wave4b_int_02", timeoutTicks = 240)
    public static void w4b_02MemoryAndEquipmentCommands(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = arenaBase(helper, 14);
        UUID ownerId = UUID.randomUUID();
        UUID otherId = UUID.randomUUID();
        MenuFakePlayer owner = new MenuFakePlayer(level, new GameProfile(ownerId, "W4BOwner2"));

        GameEventCapture globalCapture = McRegistrationHooks.getEventCapture();
        helper.assertTrue(globalCapture != null, "Expected registered global GameEventCapture");
        SharedMemoryPort prevShared = globalCapture.getSharedMemoryPort();
        PlanningMemoryPort prevPlanning = globalCapture.getPlanningMemoryPort();
        Path prevExportDir = globalCapture.getMemoryExportDir();
        helper.assertTrue(prevPlanning != null, "Expected registerCommon to wire PlanningMemoryPort");

        Path tempDir = null;
        try {
            tempDir = Files.createTempDirectory("aria-w4b-cmd-");
            Path exportDir = tempDir.resolve("exports");
            FileSharedMemoryStore sharedStore = FileSharedMemoryStore.underPlanningMemoryDir(tempDir.resolve("mem"));
            FilePlanningMemoryStore planningStore = new FilePlanningMemoryStore(tempDir.resolve("plan"));
            globalCapture.setSharedMemoryPort(sharedStore);
            globalCapture.setPlanningMemoryPort(planningStore);
            globalCapture.setMemoryExportDir(exportDir);

            buildArena(level, base);
            placePlayer(owner, base.above());

            String saveId = AriaWorldData.get(server).getSaveId();
            SessionContext sOwner = new SessionContext("sess-w4b-02", saveId, ownerId.toString());
            SessionContext sOther = new SessionContext("sess-w4b-02-other", saveId, otherId.toString());
            long now = System.currentTimeMillis();
            TurnGameContextCapture followCtx = TurnGameContextCapture.fromMainHand(
                    MainHandCaptureResult.empty("minecraft:overworld", now)).withWorldClockAndMode(0L, "FOLLOW");

            // Seed Aria, Ember, and other player + shared home.
            sharedStore.commitTurn(new TurnCommitInput(
                    sOwner, "aria", "r1", "说定了，等把水车装好就去松针灯塔。", followCtx, List.of(), List.of(), false, now));
            sharedStore.recordWitnessedRespawn(sOwner, "aria", 10L, now + 10L);
            sharedStore.commitTurn(new TurnCommitInput(
                    sOwner, "ember", "r2", "说定了，等铁够了就去熔岩锻炉。", followCtx, List.of(), List.of(), false, now));
            sharedStore.commitTurn(new TurnCommitInput(
                    sOther, "aria", "r3", "说定了，等船好了就去雾港。", followCtx, List.of(), List.of(), false, now));

            planningStore.applyGuardedMutation(sOwner, "aria",
                    PendingMemoryMutation.confirmSelectedGoal(sOwner, "g1", goal("g-aria", "制作铁盾", now), false), true);
            planningStore.applyGuardedMutation(sOwner, "aria",
                    new PendingMemoryMutation(sOwner.sessionId(), saveId, ownerId.toString(), "p1", false, null,
                            PlanningGoalAction.NONE, null, false, "", "", null,
                            new PlayerPreferenceProfile("aria", 20, List.of("优先探索"), List.of(), List.of(),
                                    PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED), true), true);
            planningStore.applyGuardedMutation(sOwner, "ember",
                    PendingMemoryMutation.confirmSelectedGoal(sOwner, "g2", goal("g-ember", "制作高炉", now), false), true);
            HomeCoordinate home = new HomeCoordinate("minecraft:overworld", 4321, 70, -8765);
            planningStore.setHome(sOwner, home);

            CommandDispatcher<CommandSourceStack> dispatcher = server.getCommands().getDispatcher();
            CommandSourceStack console = server.createCommandSourceStack();
            CommandSourceStack playerSrc = owner.createCommandSourceStack();

            // Console fails cleanly for player-only commands.
            helper.assertTrue(dispatcher.execute("aria memory", console) == 0, "Console /aria memory must return 0");
            helper.assertTrue(dispatcher.execute("aria memory export", console) == 0, "Console export must return 0");
            helper.assertTrue(dispatcher.execute("aria memory reset", console) == 0, "Console reset must return 0");
            helper.assertTrue(dispatcher.execute("aria memory reset confirm", console) == 0, "Console confirm must return 0");
            helper.assertTrue(dispatcher.execute("aria equipment", console) == 0, "Console /aria equipment must return 0");

            // /aria equipment when absent returns 0.
            helper.assertTrue(dispatcher.execute("aria equipment", playerSrc) == 0,
                    "/aria equipment must return 0 when companion absent");

            // Summon and equip Aria.
            AriaCompanionEntity companion = summonReady(helper, owner);
            companion.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));

            // /aria equipment when nearby returns 1 and opens CompanionEquipmentMenu.
            helper.assertTrue(dispatcher.execute("aria equipment", playerSrc) == 1,
                    "/aria equipment must return 1 when nearby");
            helper.assertTrue(owner.containerMenu instanceof CompanionEquipmentMenu,
                    "/aria equipment must open CompanionEquipmentMenu");
            owner.closeContainer();

            // /aria equipment when too far returns 0.
            placePlayer(owner, base.offset(0, 15, 0));
            helper.assertTrue(dispatcher.execute("aria equipment", playerSrc) == 0,
                    "/aria equipment must return 0 when too far");
            placePlayer(owner, base.above());

            // /aria memory and /aria memory status.
            owner.messages.clear();
            helper.assertTrue(dispatcher.execute("aria memory", playerSrc) == 1, "/aria memory failed");
            assertHasKey(helper, owner, "message.aria.memory_status");
            owner.messages.clear();
            helper.assertTrue(dispatcher.execute("aria memory status", playerSrc) == 1, "/aria memory status failed");
            TranslatableContents statusTc = findKey(owner, "message.aria.memory_status");
            helper.assertTrue(statusTc != null && statusTc.getArgs().length == 7, "Expected 7 status args");
            helper.assertTrue("1".equals(String.valueOf(statusTc.getArgs()[1]))
                            && "1".equals(String.valueOf(statusTc.getArgs()[4]))
                            && "1".equals(String.valueOf(statusTc.getArgs()[5]))
                            && "1".equals(String.valueOf(statusTc.getArgs()[6])),
                    "Unexpected memory_status args: " + List.of(statusTc.getArgs()));

            // /aria memory export prints relative path, valid JSON, no home, no Ember/other-player data.
            owner.messages.clear();
            helper.assertTrue(dispatcher.execute("aria memory export", playerSrc) == 1, "/aria memory export failed");
            TranslatableContents expTc = findKey(owner, "message.aria.memory_exported");
            helper.assertTrue(expTc != null, "Expected message.aria.memory_exported");
            String printedPath = String.valueOf(expTc.getArgs()[1]);
            helper.assertTrue(printedPath.startsWith(".aria_runtime/exports/aria-memory-aria-"),
                    "Expected relative export path, got " + printedPath);
            helper.assertTrue(!printedPath.contains(tempDir.toAbsolutePath().toString()),
                    "Export message must never include absolute host path: " + printedPath);

            List<Path> exportedFiles;
            try (Stream<Path> stream = Files.list(exportDir)) {
                exportedFiles = stream.filter(Files::isRegularFile).toList();
            }
            helper.assertTrue(exportedFiles.size() == 1, "Expected 1 exported file, got " + exportedFiles);
            String rawJson = Files.readString(exportedFiles.get(0), StandardCharsets.UTF_8);
            JsonObject parsed = JsonParser.parseString(rawJson).getAsJsonObject();
            helper.assertTrue(parsed.get("schema_version").getAsInt() == 1, "Expected schema_version 1");
            helper.assertTrue(rawJson.contains("松针灯塔") && rawJson.contains("制作铁盾"), "Expected Aria data in export");
            helper.assertTrue(!rawJson.contains("熔岩锻炉") && !rawJson.contains("制作高炉") && !rawJson.contains("雾港"),
                    "Export must not contain Ember or other-player data");
            helper.assertTrue(!rawJson.contains("4321") && !rawJson.contains("-8765"),
                    "Export must not contain home coordinates");

            // /aria memory reset is a no-op.
            owner.messages.clear();
            helper.assertTrue(dispatcher.execute("aria memory reset", playerSrc) == 1, "/aria memory reset failed");
            assertHasKey(helper, owner, "message.aria.memory_reset_prompt");
            helper.assertTrue(!sharedStore.loadSnapshot(sOwner, "aria").entries().isEmpty(),
                    "/aria memory reset must not delete shared memory");
            helper.assertTrue(planningStore.loadSnapshot(sOwner, "aria").persistedGoals().size() == 1,
                    "/aria memory reset must not delete planning goals");

            // /aria memory reset confirm clears ONLY Aria, preserving Ember, other player, home, and equipment.
            owner.messages.clear();
            helper.assertTrue(dispatcher.execute("aria memory reset confirm", playerSrc) == 1,
                    "/aria memory reset confirm failed");
            assertHasKey(helper, owner, "message.aria.memory_reset_done");
            helper.assertTrue(sharedStore.loadSnapshot(sOwner, "aria").entries().isEmpty(), "Aria shared cleared");
            helper.assertTrue(sharedStore.loadSnapshot(sOwner, "aria").witnessedRespawnCount() == 0, "Aria respawns cleared");
            helper.assertTrue(planningStore.loadSnapshot(sOwner, "aria").persistedGoals().isEmpty(), "Aria goals cleared");
            helper.assertTrue(planningStore.loadSnapshot(sOwner, "aria").preferences().statedPreferences().isEmpty(),
                    "Aria preferences cleared");
            helper.assertTrue(home.equals(planningStore.getHome(sOwner).orElse(null)), "Shared home must be preserved");
            helper.assertTrue(sharedStore.loadSnapshot(sOwner, "ember").entries().size() == 1, "Ember shared preserved");
            helper.assertTrue(planningStore.loadSnapshot(sOwner, "ember").persistedGoals().size() == 1, "Ember goals preserved");
            helper.assertTrue(sharedStore.loadSnapshot(sOther, "aria").entries().size() == 1, "Other player preserved");
            helper.assertTrue(companion.getItemBySlot(EquipmentSlot.HEAD).is(Items.IRON_HELMET),
                    "Aria equipment must be preserved on memory reset");

            // Partial failure (sharedStore returns false while planningStore succeeds) -> 0 + memory_reset_failed.
            Path sharedAriaFile = sharedStore.storageFileFor(saveId, ownerId.toString(), "aria").orElseThrow();
            Files.createDirectories(sharedAriaFile);
            Files.writeString(sharedAriaFile.resolve("blocker.txt"), "x", StandardCharsets.UTF_8);
            owner.messages.clear();
            helper.assertTrue(dispatcher.execute("aria memory reset confirm", playerSrc) == 0,
                    "Partial failure on /aria memory reset confirm must return 0");
            assertHasKey(helper, owner, "message.aria.memory_reset_failed");
            helper.assertTrue(home.equals(planningStore.getHome(sOwner).orElse(null)),
                    "Shared home must stay preserved after partial failure");

            helper.succeed();
        } catch (Exception ex) {
            helper.fail("w4b_02 failed: " + ex);
        } finally {
            globalCapture.setSharedMemoryPort(prevShared);
            globalCapture.setPlanningMemoryPort(prevPlanning);
            globalCapture.setMemoryExportDir(prevExportDir);
            deleteRecursively(tempDir);
            cleanup(level, server, base, ownerId, otherId);
        }
    }

    @GameTest(template = "empty", batch = "wave4b_int_03", timeoutTicks = 240)
    public static void w4b_03SwitchCharacterHelperAndFirstJoinHint(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = arenaBase(helper, 14);
        UUID switchId = UUID.randomUUID();
        UUID joinId = UUID.randomUUID();
        UUID removedId = UUID.randomUUID();
        MenuFakePlayer switchPlayer = new MenuFakePlayer(level, new GameProfile(switchId, "W4BSwitch"));
        MenuFakePlayer joinPlayer = new MenuFakePlayer(level, new GameProfile(joinId, "W4BJoin"));
        MenuFakePlayer removedPlayer = new MenuFakePlayer(level, new GameProfile(removedId, "W4BRemoved"));
        AriaBridgeService bridge = null;
        IEventBus localBus = null;

        try {
            buildArena(level, base);
            placePlayer(switchPlayer, base.above());
            AriaWorldData worldData = AriaWorldData.get(server);
            String saveId = worldData.getSaveId();
            SessionContext switchSession = new SessionContext("sess-w4b-sw", saveId, switchId.toString());

            bridge = new AriaBridgeService(noopRuntime());
            GameEventCapture capture = new GameEventCapture(bridge);
            localBus = BusBuilder.builder().build();
            capture.register(localBus);
            localBus.post(new ServerStartedEvent(server));

            // Null and removed-player guards.
            removedPlayer.discard();
            helper.assertTrue(!capture.switchCompanionCharacter(null, PlanningCompanionId.EMBER), "null player");
            helper.assertTrue(!capture.switchCompanionCharacter(switchPlayer, null), "null character");
            helper.assertTrue(!capture.switchCompanionCharacter(removedPlayer, PlanningCompanionId.EMBER), "removed player");
            helper.assertTrue(!McRegistrationHooks.switchCompanionCharacter(null, PlanningCompanionId.EMBER), "hook null player");
            helper.assertTrue(!McRegistrationHooks.switchCompanionCharacter(switchPlayer, null), "hook null char");
            helper.assertTrue(!McRegistrationHooks.switchCompanionCharacter(removedPlayer, PlanningCompanionId.EMBER),
                    "hook removed player");

            // Switch while companion is absent updates world data, registry, and sends a message.
            switchPlayer.messages.clear();
            helper.assertTrue(capture.switchCompanionCharacter(switchPlayer, PlanningCompanionId.EMBER),
                    "Switch while absent should succeed");
            helper.assertTrue(worldData.getActiveCharacter(switchId) == PlanningCompanionId.EMBER, "WorldData Ember");
            helper.assertTrue(ActiveCompanionRegistry.resolve(switchSession) == PlanningCompanionId.EMBER, "Registry Ember");
            helper.assertTrue(!switchPlayer.messages.isEmpty(), "Expected feedback message when switching absent");

            // Switch via McRegistrationHooks while live companion is present.
            AriaCompanionEntity companion = summonReady(helper, switchPlayer);
            helper.assertTrue(McRegistrationHooks.switchCompanionCharacter(switchPlayer, PlanningCompanionId.LYRA),
                    "McRegistrationHooks.switchCompanionCharacter should succeed");
            helper.assertTrue(companion.getActiveCharacter() == PlanningCompanionId.LYRA, "Live entity Lyra");
            helper.assertTrue(worldData.getActiveCharacter(switchId) == PlanningCompanionId.LYRA, "WorldData Lyra");
            helper.assertTrue(ActiveCompanionRegistry.resolve(switchSession) == PlanningCompanionId.LYRA, "Registry Lyra");

            // First-join hint (a): open air with no safe landing spot -> no_safe_spot hint, companionUuid remains empty.
            int skyY = Math.min(200, level.getMaxBuildHeight() - 20);
            placePlayer(joinPlayer, new BlockPos(base.getX(), skyY, base.getZ()));
            joinPlayer.messages.clear();
            localBus.post(new PlayerEvent.PlayerLoggedInEvent(joinPlayer));
            helper.assertTrue(countKey(joinPlayer, "message.aria.first_join_no_safe_spot") == 1,
                    "Expected 1 first_join_no_safe_spot message, got " + joinPlayer.messages);
            helper.assertTrue(countKey(joinPlayer, "message.aria.first_join_hint") == 0,
                    "Did not expect first_join_hint without safe spot");
            helper.assertTrue(worldData.getCompanionUuid(joinId).isEmpty(),
                    "companionUuid must stay empty when no safe spot found");

            // First-join hint (b): safe platform -> first_join_hint once, companion spawned & UUID recorded.
            placePlayer(joinPlayer, base.above());
            joinPlayer.messages.clear();
            localBus.post(new PlayerEvent.PlayerLoggedInEvent(joinPlayer));
            helper.assertTrue(countKey(joinPlayer, "message.aria.first_join_hint") == 1,
                    "Expected 1 first_join_hint message, got " + joinPlayer.messages);
            helper.assertTrue(countKey(joinPlayer, "message.aria.first_join_no_safe_spot") == 0,
                    "Did not expect first_join_no_safe_spot on safe platform");
            UUID spawnedUuid = worldData.getCompanionUuid(joinId).orElse(null);
            helper.assertTrue(spawnedUuid != null, "Expected companionUuid recorded on first join");

            // First-join hint (c): subsequent login with companion present -> silent.
            joinPlayer.messages.clear();
            localBus.post(new PlayerEvent.PlayerLoggedInEvent(joinPlayer));
            helper.assertTrue(countKey(joinPlayer, "message.aria.first_join_hint") == 0
                            && countKey(joinPlayer, "message.aria.first_join_no_safe_spot") == 0,
                    "Subsequent login with companion present must not repeat hint: " + joinPlayer.messages);

            // Subsequent login with companion discarded while companionUuid remains recorded -> silent.
            Entity spawned = level.getEntity(spawnedUuid);
            if (spawned != null) {
                spawned.discard();
            }
            helper.assertTrue(worldData.getCompanionUuid(joinId).isPresent(), "companionUuid stays set");
            joinPlayer.messages.clear();
            localBus.post(new PlayerEvent.PlayerLoggedInEvent(joinPlayer));
            helper.assertTrue(countKey(joinPlayer, "message.aria.first_join_hint") == 0
                            && countKey(joinPlayer, "message.aria.first_join_no_safe_spot") == 0,
                    "Subsequent login with recorded companionUuid must not repeat hint: " + joinPlayer.messages);

            helper.succeed();
        } finally {
            if (localBus != null) {
                localBus.post(new ServerStoppingEvent(server));
            }
            if (bridge != null) {
                bridge.shutdown();
            }
            cleanup(level, server, base, switchId, joinId, removedId);
        }
    }

    private static NativeTurnRuntimePort noopRuntime() {
        return new NativeTurnRuntimePort() {
            @Override
            public NativeRuntimeMode mode() {
                return NativeRuntimeMode.JAVA_LIVE;
            }

            @Override
            public NativeTurnHandle submitTurn(NativeTurnRequest request) {
                throw new UnsupportedOperationException("No turns expected in GameTest");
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
    }

    private static PersistedGoalRecord goal(String id, String title, long now) {
        return new PersistedGoalRecord(
                id, "route-" + id, title, PlanningGoalStatus.ACCEPTED, true,
                "理由", List.of("ev-1"), List.of(), List.of(), "下一步", "", now, now);
    }

    private static CompanionEquipmentEntry findSlot(List<CompanionEquipmentEntry> entries, String slot) {
        return entries.stream().filter(e -> slot.equals(e.slot())).findFirst().orElse(null);
    }

    private static void assertHasKey(GameTestHelper helper, MenuFakePlayer player, String key) {
        helper.assertTrue(findKey(player, key) != null, "Expected message key " + key + ", got " + player.messages);
    }

    @Nullable
    private static TranslatableContents findKey(MenuFakePlayer player, String key) {
        for (Component c : player.messages) {
            if (c.getContents() instanceof TranslatableContents tc && key.equals(tc.getKey())) {
                return tc;
            }
        }
        return null;
    }

    private static int countKey(MenuFakePlayer player, String key) {
        int count = 0;
        for (Component c : player.messages) {
            if (c.getContents() instanceof TranslatableContents tc && key.equals(tc.getKey())) {
                count++;
            }
        }
        return count;
    }

    private static BlockPos arenaBase(GameTestHelper helper, int yOffset) {
        BlockPos abs = helper.absolutePos(BlockPos.ZERO);
        return new BlockPos((abs.getX() & ~15) + 8, abs.getY() + yOffset, (abs.getZ() & ~15) + 8);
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

    private static void placePlayer(FakePlayer player, BlockPos stand) {
        player.moveTo(stand.getX() + 0.5D, stand.getY(), stand.getZ() + 0.5D, 0.0F, 0.0F);
        player.setOldPosAndRot();
    }

    private static AriaCompanionEntity summonReady(GameTestHelper helper, MenuFakePlayer owner) {
        AriaCompanionEntity.SummonResult res = AriaCompanionEntity.summonOrRecall(owner);
        helper.assertTrue(res.safeSpotFound() && res.companion() != null, "summonOrRecall must succeed");
        return res.companion();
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

    private static final class MenuFakePlayer extends FakePlayer {
        final List<Component> messages = new ArrayList<>();
        private int nextId = 1;

        MenuFakePlayer(ServerLevel level, GameProfile profile) {
            super(level, profile);
        }

        @Override
        public OptionalInt openMenu(@Nullable MenuProvider menuProvider) {
            return openMenu(menuProvider, (Consumer<RegistryFriendlyByteBuf>) null);
        }

        @Override
        public OptionalInt openMenu(
                @Nullable MenuProvider menuProvider, @Nullable Consumer<RegistryFriendlyByteBuf> extraDataWriter) {
            if (menuProvider == null) {
                return OptionalInt.empty();
            }
            if (this.containerMenu != this.inventoryMenu) {
                this.closeContainer();
            }
            int id = this.nextId++;
            AbstractContainerMenu created = menuProvider.createMenu(id, this.getInventory(), this);
            if (created == null) {
                return OptionalInt.empty();
            }
            if (extraDataWriter != null) {
                RegistryFriendlyByteBuf buf =
                        new RegistryFriendlyByteBuf(Unpooled.buffer(), this.serverLevel().registryAccess());
                try {
                    extraDataWriter.accept(buf);
                    if (buf.isReadable()) {
                        buf.readVarInt();
                    }
                } finally {
                    buf.release();
                }
            }
            this.containerMenu = created;
            return OptionalInt.of(id);
        }

        @Override
        public void closeContainer() {
            this.doCloseContainer();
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
