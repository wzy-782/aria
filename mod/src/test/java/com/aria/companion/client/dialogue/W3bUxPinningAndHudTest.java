package com.aria.companion.client.dialogue;

import static com.aria.companion.client.dialogue.W3UxCameraAndLifecycleTest.*;
import static com.aria.companion.client.dialogue.W3UxDialogueBehaviorAndIsolationTest.MutableCloudConfigPort;
import static com.aria.companion.client.dialogue.W3UxDialogueBehaviorAndIsolationTest.extractTooltipText;
import static com.aria.companion.client.dialogue.W3UxDialogueLayoutTest.*;
import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.client.dialogue.CrosshairPinCapture.EntityCandidate;
import com.aria.companion.client.dialogue.DialogueSplitLayout.Rect;
import com.aria.companion.client.dialogue.DialogueViewState.DialogueEntry;
import com.aria.companion.client.dialogue.DialogueViewState.EntryRole;
import com.aria.companion.client.dialogue.DialogueViewState.SubmitOutcome;
import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudConnectionTestResult.CloudConfigPort;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.aria.companion.protocol.SessionContext;
import com.mojang.blaze3d.platform.InputConstants;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.locale.Language;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * Wave 3B Track 3 UX headless regression tests covering V/G keybinds, crosshair pin capture,
 * pin send/lifecycle/layout matrix, narration and verified local-action receipts, and ambient
 * inference disclosure &amp; mute controls (zero OpenGL, zero real keys, zero network).
 */
class W3bUxPinningAndHudTest {

    private static final String SYNTHETIC_SECRET = "sk-test-w3b-secret-1234567890";
    private static final UUID OTHER_PLAYER_UUID = UUID.fromString("33333333-4444-5555-6666-777777777777");
    private static final SessionContext SESSION_TWO =
            new SessionContext("sess-w3b-2", "save-w3b-2", OWNER_UUID.toString());

    private static final int[][] PIN_LAYOUT_SIZES = {
        {320, 240},
        {422, 240},
        {423, 240},
        {426, 270},
        {427, 270},
        {480, 270},
        {510, 270},
        {511, 270},
        {640, 360},
        {960, 540},
        {1280, 720}
    };

    private Language originalLanguage;
    private Minecraft originalMinecraft;

    @BeforeAll
    static synchronized void bootstrapRegistries() {
        Language preserved = Language.getInstance();
        try {
            SharedConstants.tryDetectVersion();
            if (LoadingModList.get() == null) {
                LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
            }
            Bootstrap.bootStrap();
        } finally {
            if (preserved != null) {
                Language.inject(preserved);
            }
        }
    }

    @BeforeEach
    void setUp() {
        this.originalLanguage = Language.getInstance();
        this.originalMinecraft = Minecraft.getInstance();
        Language.inject(emptyFallbackLanguage());
        resetGlobalClientState();
    }

    @AfterEach
    void tearDown() throws Exception {
        setMinecraftInstance(this.originalMinecraft);
        Language.inject(this.originalLanguage);
        resetGlobalClientState();
    }

    // --- 1. Keybinds V/G ---

    @Test
    void keybindsDefaultToVAndGSupportOverridesAndHaveNoHardcodedLegacyHints() throws Exception {
        assertEquals("key.aria.open_dialogue", AriaClientKeybinds.OPEN_DIALOGUE_KEY.getName());
        assertEquals("key.aria.summon_or_call", AriaClientKeybinds.SUMMON_OR_CALL_KEY.getName());
        assertEquals("key.categories.aria", AriaClientKeybinds.OPEN_DIALOGUE_KEY.getCategory());
        assertEquals("key.categories.aria", AriaClientKeybinds.SUMMON_OR_CALL_KEY.getCategory());
        assertEquals(KeyConflictContext.IN_GAME, AriaClientKeybinds.OPEN_DIALOGUE_KEY.getKeyConflictContext());
        assertEquals(KeyConflictContext.IN_GAME, AriaClientKeybinds.SUMMON_OR_CALL_KEY.getKeyConflictContext());
        assertEquals(InputConstants.KEY_V, AriaClientKeybinds.OPEN_DIALOGUE_KEY.getDefaultKey().getValue());
        assertEquals(InputConstants.KEY_G, AriaClientKeybinds.SUMMON_OR_CALL_KEY.getDefaultKey().getValue());
        assertEquals("V", AriaClientKeybinds.getOpenDialogueKeyLabel());
        assertEquals("G", AriaClientKeybinds.getSummonKeyLabel());

        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Map<String, String> en = loadLangFileStrict("en_us.json");
        Font font = createHeadlessFont();

        // Default DialogueViewState hint uses "G" and supports custom / blank / throwing suppliers.
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(DEFAULT_SESSION);
        FakeActionPort failingPort = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
        failingPort.localControlResult = false;
        assertFalse(state.issueLocalControl(failingPort, AllowedActionType.FOLLOW));
        assertEquals("当前无法执行同伴控制，请确认已进入存档，或按 G / 输入 /aria summon 呼唤同伴。", state.getStatusNotice());
        assertTrue(state.isLocalControlUnavailableNotice());

        // Anti-spoofing: an identical notice delivered via addLocalNotice/onError must not flag as keybind hint.
        String copied = state.getStatusNotice();
        state.addLocalNotice(copied);
        assertFalse(state.isLocalControlUnavailableNotice());
        state.onError("r-spoof", "provider_error", copied);
        assertFalse(state.isLocalControlUnavailableNotice());

        state.setSummonKeyLabelSupplier(() -> "H");
        assertFalse(state.issueLocalControl(failingPort, AllowedActionType.STAY));
        assertTrue(state.getStatusNotice().contains("按 H / 输入 /aria summon"));
        state.setSummonKeyLabelSupplier(() -> "   ");
        assertFalse(state.issueLocalControl(failingPort, AllowedActionType.STAY));
        assertTrue(state.getStatusNotice().contains("按 G / 输入 /aria summon"));
        state.setSummonKeyLabelSupplier(() -> {
            throw new IllegalStateException("boom");
        });
        assertFalse(state.issueLocalControl(failingPort, AllowedActionType.STAY));
        assertTrue(state.getStatusNotice().contains("按 G / 输入 /aria summon"));
        state.setSummonKeyLabelSupplier(() -> "%s");
        assertFalse(state.issueLocalControl(failingPort, AllowedActionType.STAY));
        AriaDialogueScreen fallbackScreen = new AriaDialogueScreen(
                state, failingPort, DialogueOpenOrigin.KEYBOARD, () -> null,
                () -> presentSnapshot("aria", "Aria"), s -> {}, null);
        initScreen(fallbackScreen, font, 640, 360);
        assertEquals(state.getStatusNotice(), fallbackScreen.getStatusBannerText());

        // Custom setKey override (restored in finally), plus UNKNOWN and non-keyboard fallback.
        try {
            AriaClientKeybinds.OPEN_DIALOGUE_KEY.setKey(InputConstants.Type.KEYSYM.getOrCreate(InputConstants.KEY_K));
            AriaClientKeybinds.SUMMON_OR_CALL_KEY.setKey(InputConstants.Type.KEYSYM.getOrCreate(InputConstants.KEY_J));
            assertEquals("K", AriaClientKeybinds.getOpenDialogueKeyLabel());
            assertEquals("J", AriaClientKeybinds.getSummonKeyLabel());

            DialogueViewState shared = UxClientHooks.getViewState();
            shared.onSessionChanged(DEFAULT_SESSION);
            assertFalse(shared.issueLocalControl(failingPort, AllowedActionType.FOLLOW));
            assertTrue(shared.getStatusNotice().contains("按 J / 输入 /aria summon"));

            AriaDialogueScreen screen = new AriaDialogueScreen(
                    shared, failingPort, DialogueOpenOrigin.KEYBOARD, () -> null,
                    () -> presentSnapshot("aria", "Aria"), s -> {}, null);
            initScreen(screen, font, 640, 360);
            Language.inject(mapLanguage(zh));
            assertEquals(
                    "当前无法执行同伴控制，请确认已进入存档，或按 J / 输入 /aria summon 呼唤同伴。",
                    screen.getStatusBannerText());
            Language.inject(mapLanguage(en));
            assertEquals(
                    "Cannot control companion right now. Make sure you are in a world, or press J / run /aria summon.",
                    screen.getStatusBannerText());

            AriaClientKeybinds.OPEN_DIALOGUE_KEY.setKey(InputConstants.UNKNOWN);
            AriaClientKeybinds.SUMMON_OR_CALL_KEY.setKey(InputConstants.Type.MOUSE.getOrCreate(0));
            assertEquals("V", AriaClientKeybinds.getOpenDialogueKeyLabel());
            assertEquals("G", AriaClientKeybinds.getSummonKeyLabel());
        } finally {
            AriaClientKeybinds.OPEN_DIALOGUE_KEY.setKey(AriaClientKeybinds.OPEN_DIALOGUE_KEY.getDefaultKey());
            AriaClientKeybinds.SUMMON_OR_CALL_KEY.setKey(AriaClientKeybinds.SUMMON_OR_CALL_KEY.getDefaultKey());
        }

        // Verify restored default labels in ZH/EN banner.
        Language.inject(mapLanguage(zh));
        assertEquals(
                "当前无法执行同伴控制，请确认已进入存档，或按 G / 输入 /aria summon 呼唤同伴。",
                fallbackScreen.getStatusBannerText());
        Language.inject(mapLanguage(en));
        assertEquals(
                "Cannot control companion right now. Make sure you are in a world, or press G / run /aria summon.",
                fallbackScreen.getStatusBannerText());

        // Zero hardcoded "按 J" / "按 K" in client/dialogue/ and lang/*.json.
        Path dialogueDir = resolveMainJavaRoot().resolve("client/dialogue");
        try (Stream<Path> walk = Files.walk(dialogueDir)) {
            for (Path file : walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".java")).toList()) {
                String code = stripJavaComments(Files.readString(file, StandardCharsets.UTF_8));
                assertFalse(code.contains("按 J") || code.contains("按 K"), "Legacy key hint in " + file.getFileName());
            }
        }
        for (String langName : List.of("zh_cn.json", "en_us.json")) {
            String raw = Files.readString(
                    resolveMainResourcesRoot().resolve("assets/aria/lang").resolve(langName),
                    StandardCharsets.UTF_8);
            assertFalse(raw.contains("按 J") || raw.contains("按 K"), "Legacy key hint in " + langName);
            assertFalse(raw.contains("press J") || raw.contains("press K"), "Legacy EN key hint in " + langName);
        }
    }

    // --- 2. CrosshairPinCapture ---

    @Test
    void crosshairPinCaptureHandlesBlocksExclusionsUnregisteredAndNeverReadsNbt() throws Exception {
        Language.inject(mapLanguage(Map.of("block.minecraft.diamond_ore", "钻石矿石")));
        PinStubLevel level = PinStubLevel.create(Level.OVERWORLD);
        StubLocalPlayer player = createPositionedPlayer(OWNER_UUID, level, new Vec3(0.5, 64.0, 0.0), 1.62F);
        StubMinecraft mc = StubMinecraft.create(player, level);
        BlockPos pos = new BlockPos(0, 65, 3);
        BlockHitResult blockHit = new BlockHitResult(new Vec3(0.5, 65.62, 3.0), Direction.NORTH, pos, false);
        level.blocks.put(pos, Blocks.DIAMOND_ORE.defaultBlockState());
        mc.hitResult = blockHit;

        // Valid block capture (and PinStubLevel.getBlockEntity throws AssertionError if called).
        PinnedCrosshairTarget valid = CrosshairPinCapture.capture(mc, 42_000L);
        assertNotNull(valid);
        assertEquals(PerceivedObjectKind.BLOCK, valid.kind());
        assertEquals("minecraft:diamond_ore", valid.registryId());
        assertEquals("minecraft", valid.modId());
        assertEquals("钻石矿石", valid.displayName());
        assertTrue(valid.hasPos());
        assertEquals(0.5, valid.posX(), 1e-9);
        assertEquals(65.5, valid.posY(), 1e-9);
        assertEquals(3.5, valid.posZ(), 1e-9);
        assertEquals(3.0, valid.distanceBlocks(), 1e-5);
        assertEquals(42_000L, valid.capturedAtMs());
        assertEquals("", valid.summaryHint());

        // Null / MISS / off-thread / dead / removed / cameraEntity != player.
        assertNull(CrosshairPinCapture.capture(null, 1L));
        assertNull(CrosshairPinCapture.capture(null, player, blockHit, 1L));
        assertNull(CrosshairPinCapture.capture(level, null, blockHit, 1L));
        assertNull(CrosshairPinCapture.capture(level, player, null, 1L));
        assertNull(CrosshairPinCapture.capture(
                level, player, BlockHitResult.miss(new Vec3(0, 65, 3), Direction.NORTH, pos), 1L));

        mc.sameThread = false;
        assertNull(CrosshairPinCapture.capture(mc, 1L));
        mc.sameThread = true;

        player.alive = false;
        assertNull(CrosshairPinCapture.capture(mc, 1L));
        player.alive = true;

        setEntityRemoved(player, Entity.RemovalReason.KILLED);
        assertNull(CrosshairPinCapture.capture(mc, 1L));
        setEntityRemoved(player, null);

        StubEntity otherCam = StubEntity.create(level, EntityType.COW, new Vec3(0, 64, 1));
        mc.cameraEntity = otherCam;
        assertNull(CrosshairPinCapture.capture(mc, 1L));
        mc.cameraEntity = player;
        assertNotNull(CrosshairPinCapture.capture(mc, 1L));

        // Air variants, unloaded, out-of-bounds.
        for (Block air : List.of(Blocks.AIR, Blocks.CAVE_AIR, Blocks.VOID_AIR)) {
            level.blocks.put(pos, air.defaultBlockState());
            assertNull(CrosshairPinCapture.capture(mc, 1L), "Expected null for " + air);
            assertNull(CrosshairPinCapture.capture(level, player, blockHit, 1L), "Expected null direct for " + air);
        }
        assertTrue(CrosshairPinCapture.isExcludedBlockId(null));
        assertTrue(CrosshairPinCapture.isExcludedBlockId("   "));
        assertTrue(CrosshairPinCapture.isExcludedBlockId("minecraft:air"));
        assertTrue(CrosshairPinCapture.isExcludedBlockId("minecraft:cave_air"));
        assertTrue(CrosshairPinCapture.isExcludedBlockId("minecraft:void_air"));
        assertTrue(CrosshairPinCapture.isExcludedBlockId("minecraft:§aair"));
        assertFalse(CrosshairPinCapture.isExcludedBlockId("minecraft:stone"));
        assertNull(CrosshairPinCapture.buildBlockTarget(
                "minecraft:cave_air", "minecraft", "Cave Air", true, true, false, 0, 0, 0, 1, 1));
        assertNull(CrosshairPinCapture.buildBlockTarget(
                "minecraft:stone", "minecraft", "Stone", true, true, true, 0, 0, 0, 1, 1));

        level.blocks.put(pos, Blocks.DIAMOND_ORE.defaultBlockState());
        level.loaded = false;
        assertNull(CrosshairPinCapture.capture(mc, 1L));
        assertNull(CrosshairPinCapture.capture(level, player, blockHit, 1L));
        level.loaded = true;
        level.inBounds = false;
        assertNull(CrosshairPinCapture.capture(mc, 1L));
        assertNull(CrosshairPinCapture.capture(level, player, blockHit, 1L));
        level.inBounds = true;

        // Unregistered block must NOT default-alias to minecraft:air (and must return null without touching registry).
        Block unregisteredBlock = allocateWithoutConstructor(Block.class);
        assertEquals(ResourceLocation.withDefaultNamespace("air"), BuiltInRegistries.BLOCK.getKey(unregisteredBlock));
        level.blocks.put(pos, StubBlockState.create(unregisteredBlock, false));
        assertNotNull(CrosshairPinCapture.raycastVisualTarget(level, player, CrosshairPinCapture.MAX_PIN_RAYCAST_BLOCKS));
        assertNull(CrosshairPinCapture.capture(mc, 1L));

        // Display name secret/§ redaction, blank name stays "" (never registryId), summaryHint stays "".
        PinnedCrosshairTarget redacted = CrosshairPinCapture.buildBlockTarget(
                "create:deployer", "CREATE", "§b机械手 sk-abc§adef123456 §sk-tail987654",
                true, true, false, Double.NaN, 1.0, 2.0, -5.0, 99L);
        assertNotNull(redacted);
        assertEquals("create", redacted.modId());
        assertFalse(redacted.displayName().contains("§"));
        assertFalse(redacted.displayName().contains("def123456"));
        assertFalse(redacted.displayName().contains("tail987654"));
        assertTrue(redacted.displayName().contains("[REDACTED]"));
        assertFalse(redacted.hasPos());
        assertEquals(-1.0, redacted.distanceBlocks());
        assertEquals("", redacted.summaryHint());

        PinnedCrosshairTarget blankName = CrosshairPinCapture.buildBlockTarget(
                "minecraft:stone", "minecraft", "§a   ", true, true, false, 1, 2, 3, 2.0, 10L);
        assertNotNull(blankName);
        assertEquals("", blankName.displayName());
    }

    @Test
    void crosshairPinCaptureHandlesEntitiesExclusionsPartUnwrapAndUnregistered() throws Exception {
        Language.inject(mapLanguage(Map.of(
                "entity.minecraft.cow", "牛",
                "entity.minecraft.ender_dragon", "末影龙")));
        PinStubLevel level = PinStubLevel.create(Level.OVERWORLD);
        PinStubLevel otherLevel = PinStubLevel.create(Level.NETHER);
        StubLocalPlayer player = createPositionedPlayer(OWNER_UUID, level, new Vec3(0.0, 64.0, 0.0), 1.62F);

        // Excluded entity IDs including §-split bypass attempts.
        for (String excluded : new String[] {
            null, "", "  ", "aria:companion", "ARIA:COMPANION", "aria:aria_companion",
            "aria:§acompanion", "aria:§§companion", "aria:§aaria_companion",
            "minecraft:player", "minecraft:§cplayer"
        }) {
            assertTrue(CrosshairPinCapture.isExcludedEntityId(excluded), "Must exclude " + excluded);
            assertNull(CrosshairPinCapture.buildEntityTarget(validCandidate(excluded)), "Must reject " + excluded);
        }
        assertFalse(CrosshairPinCapture.isExcludedEntityId("minecraft:cow"));

        // Valid entity capture (StubEntity throws AssertionError on customName/displayName/NBT reads).
        StubEntity cow = StubEntity.create(level, EntityType.COW, new Vec3(0.0, 64.0, 4.0));
        PinnedCrosshairTarget pinnedCow = CrosshairPinCapture.capture(
                level, player, new EntityHitResult(cow, new Vec3(0.0, 65.62, 4.0)), 777L);
        assertNotNull(pinnedCow);
        assertEquals(PerceivedObjectKind.ENTITY, pinnedCow.kind());
        assertEquals("minecraft:cow", pinnedCow.registryId());
        assertEquals("minecraft", pinnedCow.modId());
        assertEquals("牛", pinnedCow.displayName());
        assertEquals(4.0, pinnedCow.distanceBlocks(), 1e-5);
        assertEquals("", pinnedCow.summaryHint());

        // Self, other Player, minecraft:player EntityType, AriaCompanionEntity.
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(player, Vec3.ZERO), 1L));
        StubLocalPlayer otherPlayer = createPositionedPlayer(OTHER_PLAYER_UUID, level, new Vec3(1, 64, 1), 1.62F);
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(otherPlayer, Vec3.ZERO), 1L));
        StubEntity playerTyped = StubEntity.create(level, EntityType.PLAYER, new Vec3(1, 64, 1));
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(playerTyped, Vec3.ZERO), 1L));
        AriaCompanionEntity companion = allocateWithoutConstructor(AriaCompanionEntity.class);
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(companion, Vec3.ZERO), 1L));

        // Diff level, dead, removed, spectator, unpickable, invisible, invisibleToPlayer.
        cow.stubLevel = otherLevel;
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(cow, Vec3.ZERO), 1L));
        cow.stubLevel = level;

        cow.alive = false;
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(cow, Vec3.ZERO), 1L));
        cow.alive = true;

        setEntityRemoved(cow, Entity.RemovalReason.DISCARDED);
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(cow, Vec3.ZERO), 1L));
        setEntityRemoved(cow, null);

        cow.spectator = true;
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(cow, Vec3.ZERO), 1L));
        cow.spectator = false;

        cow.pickable = false;
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(cow, Vec3.ZERO), 1L));
        cow.pickable = true;

        cow.invisible = true;
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(cow, Vec3.ZERO), 1L));
        cow.invisible = false;

        cow.invisibleToPlayer = true;
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(cow, Vec3.ZERO), 1L));
        cow.invisibleToPlayer = false;

        // sameRootVehicle && !canRiderInteract (excluded) vs canRiderInteract (allowed).
        StubEntity boat = StubEntity.create(level, EntityType.BOAT, new Vec3(0, 64, 0));
        player.rootVehicle = boat;
        cow.rootVehicle = boat;
        cow.riderInteract = false;
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(cow, Vec3.ZERO), 1L));
        cow.riderInteract = true;
        assertNotNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(cow, Vec3.ZERO), 1L));
        player.rootVehicle = null;
        cow.rootVehicle = null;
        cow.riderInteract = false;

        // PartEntity unwrap: multipart unpickable parent allowed; non-multipart unpickable rejected.
        StubEntity dragon = StubEntity.create(level, EntityType.ENDER_DRAGON, new Vec3(5, 70, 5));
        dragon.pickable = false;
        dragon.multipart = true;
        StubPartEntity part = StubPartEntity.create(level, dragon);
        PinnedCrosshairTarget pinnedDragon = CrosshairPinCapture.capture(
                level, player, new EntityHitResult(part, new Vec3(5, 70, 5)), 1L);
        assertNotNull(pinnedDragon);
        assertEquals("minecraft:ender_dragon", pinnedDragon.registryId());
        assertEquals("末影龙", pinnedDragon.displayName());

        // Unpickable / invisible / removed / wrong-level raw part is rejected.
        part.pickable = false;
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(part, Vec3.ZERO), 1L));
        part.pickable = true;
        part.invisible = true;
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(part, Vec3.ZERO), 1L));
        part.invisible = false;
        part.stubLevel = otherLevel;
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(part, Vec3.ZERO), 1L));
        part.stubLevel = level;
        setEntityRemoved(part, Entity.RemovalReason.DISCARDED);
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(part, Vec3.ZERO), 1L));
        setEntityRemoved(part, null);

        // Non-multipart unpickable parent rejected; PartEntity of companion/player rejected.
        dragon.multipart = false;
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(part, Vec3.ZERO), 1L));
        dragon.multipart = true;
        assertNull(CrosshairPinCapture.capture(
                level, player, new EntityHitResult(StubPartEntity.create(level, companion), Vec3.ZERO), 1L));
        assertNull(CrosshairPinCapture.capture(
                level, player, new EntityHitResult(StubPartEntity.create(level, otherPlayer), Vec3.ZERO), 1L));

        // Null parent, self-cycle, 2-cycle, depth == 4 (allowed), depth == 5 (rejected).
        assertNull(CrosshairPinCapture.capture(
                level, player, new EntityHitResult(StubPartEntity.create(level, null), Vec3.ZERO), 1L));
        StubPartEntity selfCycle = StubPartEntity.create(level, null);
        selfCycle.parent = selfCycle;
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(selfCycle, Vec3.ZERO), 1L));
        StubPartEntity cycA = StubPartEntity.create(level, null);
        StubPartEntity cycB = StubPartEntity.create(level, cycA);
        cycA.parent = cycB;
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(cycA, Vec3.ZERO), 1L));

        Entity chain = dragon;
        for (int i = 0; i < 4; i++) {
            chain = StubPartEntity.create(level, chain);
        }
        assertNotNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(chain, Vec3.ZERO), 1L));
        Entity depth5 = StubPartEntity.create(level, chain);
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(depth5, Vec3.ZERO), 1L));

        // Unregistered EntityType must NOT default-alias to minecraft:pig.
        EntityType<?> unregisteredType = allocateWithoutConstructor(EntityType.class);
        assertEquals(ResourceLocation.withDefaultNamespace("pig"), BuiltInRegistries.ENTITY_TYPE.getKey(unregisteredType));
        StubEntity unregistered = StubEntity.create(level, unregisteredType, new Vec3(0, 64, 2));
        assertNull(CrosshairPinCapture.capture(level, player, new EntityHitResult(unregistered, Vec3.ZERO), 1L));

        // Bytecode check: CrosshairPinCapture never references custom-name/BlockEntity/NBT/pick/chunk-load APIs
        // (Level.clip and AABB.clip are allowed for the 20-block loaded-chunk visual raycast).
        byte[] bytes = Files.readAllBytes(
                resolveMainClassesRoot().resolve("client/dialogue/CrosshairPinCapture.class"));
        for (String ref : extractMemberRefs(bytes)) {
            for (String forbidden : List.of(
                    "getCustomName", "hasCustomName", "getDisplayName", "getBlockEntity",
                    "getPersistentData", "saveWithoutId", ".load:", ".pick:", "hasChunk", "getChunk")) {
                assertFalse(ref.contains(forbidden), "CrosshairPinCapture references forbidden member: " + ref);
            }
        }
    }

    // --- 2b. AriaClientKeybinds, immutable send, chip privacy, and pin lifecycle ---

    @Test
    void keybindPinCaptureSendImmutabilityChipPrivacyAndLifecycle() throws Exception {
        Map<String, String> zh = new LinkedHashMap<>(loadLangFileStrict("zh_cn.json"));
        zh.put("entity.minecraft.cow", "牛");
        zh.put("entity.minecraft.sheep", "绵羊");
        Language.inject(mapLanguage(zh));
        Font font = createHeadlessFont();

        PinStubLevel ow = PinStubLevel.create(Level.OVERWORLD);
        PinStubLevel nether = PinStubLevel.create(Level.NETHER);
        StubLocalPlayer player = createPositionedPlayer(OWNER_UUID, ow, new Vec3(0, 64, 0), 1.62F);
        StubMinecraft mc = StubMinecraft.create(player, ow);
        setMinecraftInstance(mc);

        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
        UxClientHooks.bindActionPort(port);
        DialogueViewState shared = UxClientHooks.getViewState();
        shared.onSessionChanged(DEFAULT_SESSION);

        StubEntity cow = StubEntity.create(ow, EntityType.COW, new Vec3(0, 64, 10));
        StubEntity sheep = StubEntity.create(ow, EntityType.SHEEP, new Vec3(0, 64, 8));
        ow.entities = List.of(cow);
        mc.hitResult = new EntityHitResult(cow, new Vec3(0, 65, 10));

        // KEYBOARD captures BEFORE mc.setScreen (even if setScreen swaps raycast target and mc.hitResult to sheep).
        AtomicReference<PinnedCrosshairTarget> seenDuringSetScreen = new AtomicReference<>();
        mc.setScreenHook = s -> {
            seenDuringSetScreen.set(shared.getPinnedTarget().orElse(null));
            ow.entities = List.of(sheep);
            mc.hitResult = new EntityHitResult(sheep, new Vec3(0, 65, 8));
        };
        AriaClientKeybinds.openDialogueScreen();
        assertNotNull(seenDuringSetScreen.get());
        assertEquals("minecraft:cow", seenDuringSetScreen.get().registryId());
        assertEquals("minecraft:overworld", shared.getPinnedDimensionId());
        PinnedCrosshairTarget pinA = shared.getPinnedTarget().orElseThrow();
        AriaDialogueScreen opened = (AriaDialogueScreen) mc.screen;
        initScreen(opened, font, 640, 360);

        // Target A moves and B replaced mc.hitResult -> send still carries immutable A via 3-arg sendMessage.
        cow.pos = new Vec3(999, 64, 999);
        EditBox inputBefore = findSingleEditBox(opened);
        inputBefore.setValue("这是什么生物？");
        findButtonByKey(opened, "screen.aria.dialogue.send").onPress();
        assertEquals(1, port.threeArgSendCalls);
        assertEquals(0, port.twoArgSendCalls);
        assertEquals(pinA, port.sentMessages.get(0).pinnedTarget());
        assertEquals(0.0, port.sentMessages.get(0).pinnedTarget().posX());
        assertEquals(10.0, port.sentMessages.get(0).pinnedTarget().posZ());

        // Retained after companion_separated, auth_failed, and timeout.
        for (String errCode : List.of("companion_separated", "auth_failed", "timeout")) {
            String reqId = shared.getActiveRequestId();
            shared.onError(reqId, errCode, "err:" + errCode);
            assertEquals(pinA, shared.getPinnedTarget().orElse(null), "Pin must survive " + errCode);
            assertEquals("这是什么生物？", shared.getDraftInput());
            findButtonByKey(opened, "screen.aria.dialogue.send").onPress();
        }
        assertEquals(4, port.threeArgSendCalls);
        assertEquals(0, port.twoArgSendCalls);
        // pinClearButton stays active even while pending; clicking × clears pin and preserves EditBox identity.
        assertTrue(shared.isPending());
        assertTrue(opened.getPinClearButton().active);
        opened.getPinClearButton().onPress();
        assertTrue(shared.getPinnedTarget().isEmpty());
        assertSame(inputBefore, findSingleEditBox(opened));
        assertSame(inputBefore, opened.getFocused());
        assertFalse(opened.getPinClearButton().visible);
        assertFalse(opened.getLayout().showPinChip());

        shared.onReplyReceived(makeReply(DEFAULT_SESSION, shared.getActiveRequestId(), "ok", "Aria", "是牛。", null, "java_live"));
        inputBefore.setValue("继续聊聊");
        findButtonByKey(opened, "screen.aria.dialogue.send").onPress();
        assertEquals(4, port.threeArgSendCalls);
        assertEquals(1, port.twoArgSendCalls);
        assertNull(port.sentMessages.get(4).pinnedTarget());
        opened.onClose();
        opened.removed();

        // IN_PERSON never captures (and clears any stale pin), even with a valid raycastable target ahead.
        mc.setScreenHook = null;
        mc.screen = null;
        ow.entities = List.of(sheep);
        mc.hitResult = new EntityHitResult(sheep, new Vec3(0, 65, 8));
        assertEquals("minecraft:sheep", CrosshairPinCapture.capture(mc, 1L).registryId());
        shared.setPinnedTarget(pinA, "minecraft:overworld");
        UxClientHooks.openDialogueScreen();
        assertTrue(shared.getPinnedTarget().isEmpty());

        // Off-thread degraded (both IN_PERSON and KEYBOARD) never captures.
        for (Runnable trigger : List.<Runnable>of(UxClientHooks::openDialogueScreen, AriaClientKeybinds::openDialogueScreen)) {
            mc.screen = null;
            mc.sameThread = false;
            trigger.run();
            assertEquals(1, mc.queuedTasks.size());
            mc.sameThread = true;
            mc.queuedTasks.remove(0).run();
            assertInstanceOf(AriaDialogueScreen.class, mc.screen);
            assertTrue(shared.getPinnedTarget().isEmpty());
        }

        // Cancelled setScreen clears pin.
        mc.screen = null;
        mc.cancelSetScreen = true;
        AriaClientKeybinds.openDialogueScreen();
        assertNull(mc.screen);
        assertTrue(shared.getPinnedTarget().isEmpty());
        mc.cancelSetScreen = false;

        // Chip text & tooltip NEVER contain posX/Y/Z, registryId, or summaryHint; blank displayName -> pin_unknown_target.
        PinnedCrosshairTarget rich = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK, "secretmod:arcane_altar", "神秘祭坛", "secretmod",
                1234.5, 67.5, -8901.5, true, 4.2, 100L, "HINT_PRIVATE_NBT_999");
        DialogueViewState local = new DialogueViewState();
        local.onSessionChanged(DEFAULT_SESSION);
        local.setPinnedTarget(rich, "minecraft:overworld");
        AriaDialogueScreen nullPortScreen = new AriaDialogueScreen(
                local, null, DialogueOpenOrigin.KEYBOARD, () -> null,
                () -> presentSnapshot("aria", "Aria"), s -> {}, null);
        initScreen(nullPortScreen, font, 640, 360);
        assertTrue(nullPortScreen.getPinClearButton().active, "pinClearButton active even when actionPort == null");
        String chipLabel = nullPortScreen.getPinChipLabelText();
        String tip = extractTooltipText(nullPortScreen.getPinClearButton().getTooltip());
        assertEquals("目标：神秘祭坛", chipLabel);
        assertEquals("移除目标：神秘祭坛", tip);
        for (String leak : List.of("1234", "67.5", "8901", "secretmod", "arcane_altar", "HINT_PRIVATE_NBT_999")) {
            assertFalse(chipLabel.contains(leak), "Chip leaked " + leak);
            assertFalse(tip.contains(leak), "Tooltip leaked " + leak);
        }

        for (String blank : new String[] {"", "   ", "§a", "§"}) {
            local.setPinnedTarget(new PinnedCrosshairTarget(
                    PerceivedObjectKind.BLOCK, "secretmod:arcane_altar", blank, "secretmod",
                    1234.5, 67.5, -8901.5, true, 4.2, 100L, "HINT_PRIVATE_NBT_999"));
            assertEquals("目标：未知目标", nullPortScreen.getPinChipLabelText());
            assertEquals("移除目标：未知目标", extractTooltipText(nullPortScreen.getPinClearButton().getTooltip()));
        }
        Language.inject(mapLanguage(loadLangFileStrict("en_us.json")));
        nullPortScreen.tick();
        assertEquals("Target: Unknown target", nullPortScreen.getPinChipLabelText());
        assertEquals("Clear target: Unknown target", extractTooltipText(nullPortScreen.getPinClearButton().getTooltip()));

        // Lifecycle: retained on resize and settings roundtrip; cleared on close, Esc, abandoned settings.
        Language.inject(mapLanguage(zh));
        shared.setPinnedTarget(rich, "minecraft:overworld");
        AriaDialogueScreen s1 = new AriaDialogueScreen(
                shared, port, DialogueOpenOrigin.KEYBOARD, () -> null,
                () -> presentSnapshot("aria", "Aria"), s -> {}, null);
        initScreen(s1, font, 640, 360);
        mc.screen = s1;
        s1.resize(null, 480, 270);
        assertEquals(rich, shared.getPinnedTarget().orElse(null));

        findButtonByKey(s1, "screen.aria.dialogue.settings").onPress();
        s1.removed();
        AriaSettingsScreen settings = new AriaSettingsScreen(s1, null);
        initScreen(settings, font, 640, 360);
        mc.screen = settings;
        UxClientHooks.onClientTick(null);
        assertEquals(rich, shared.getPinnedTarget().orElse(null));
        findButtonByKey(settings, "screen.aria.settings.back").onPress();
        settings.removed();
        initScreen(s1, font, 640, 360);
        mc.screen = s1;
        assertEquals(rich, shared.getPinnedTarget().orElse(null));

        // Abandoned settings (removed() without onClose()) clears pin.
        findButtonByKey(s1, "screen.aria.dialogue.settings").onPress();
        s1.removed();
        AriaSettingsScreen abandoned = new AriaSettingsScreen(s1, null);
        initScreen(abandoned, font, 640, 360);
        abandoned.removed();
        assertTrue(shared.getPinnedTarget().isEmpty());

        // Close and Esc clear pin.
        shared.setPinnedTarget(rich, "minecraft:overworld");
        initScreen(s1, font, 640, 360);
        findCloseButton(s1).onPress();
        assertTrue(shared.getPinnedTarget().isEmpty());

        shared.setPinnedTarget(rich, "minecraft:overworld");
        initScreen(s1, font, 640, 360);
        assertTrue(s1.keyPressed(InputConstants.KEY_ESCAPE, 0, 0));
        assertTrue(shared.getPinnedTarget().isEmpty());

        // Older screen closing does NOT clear newer screen's pin.
        AriaDialogueScreen older = new AriaDialogueScreen(
                shared, port, DialogueOpenOrigin.KEYBOARD, () -> null,
                () -> presentSnapshot("aria", "Aria"), s -> {}, null);
        AriaDialogueScreen newer = new AriaDialogueScreen(
                shared, port, DialogueOpenOrigin.KEYBOARD, () -> null,
                () -> presentSnapshot("aria", "Aria"), s -> {}, null);
        initScreen(older, font, 640, 360);
        shared.setPinnedTarget(rich, "minecraft:overworld");
        initScreen(newer, font, 640, 360);
        older.onClose();
        older.removed();
        assertEquals(rich, shared.getPinnedTarget().orElse(null));

        // Server-side onLevelUnload does NOT clear; client-side DOES clear.
        UxClientHooks.onLevelUnload(new LevelEvent.Unload(levelAccessorProxy(false)));
        assertEquals(rich, shared.getPinnedTarget().orElse(null));
        UxClientHooks.onLevelUnload(new LevelEvent.Unload(levelAccessorProxy(true)));
        assertTrue(shared.getPinnedTarget().isEmpty());

        // onClientPlayerClone: same-dim alive retains; dim change / dead clears.
        shared.setPinnedTarget(rich, "minecraft:overworld");
        UxClientHooks.onClientPlayerClone(new ClientPlayerNetworkEvent.Clone(
                null,
                StubLocalPlayer.create(OWNER_UUID, ow, true, false),
                StubLocalPlayer.create(OWNER_UUID, ow, true, false),
                null));
        assertEquals(rich, shared.getPinnedTarget().orElse(null));
        UxClientHooks.onClientPlayerClone(new ClientPlayerNetworkEvent.Clone(
                null,
                StubLocalPlayer.create(OWNER_UUID, ow, true, false),
                StubLocalPlayer.create(OWNER_UUID, nether, true, false),
                null));
        assertTrue(shared.getPinnedTarget().isEmpty());
        shared.setPinnedTarget(rich, "minecraft:overworld");
        UxClientHooks.onClientPlayerClone(new ClientPlayerNetworkEvent.Clone(
                null,
                StubLocalPlayer.create(OWNER_UUID, ow, false, true),
                StubLocalPlayer.create(OWNER_UUID, ow, true, false),
                null));
        assertTrue(shared.getPinnedTarget().isEmpty());

        // Death on onClientTick clears pin.
        mc.screen = newer;
        UxClientHooks.onClientTick(null);
        shared.setPinnedTarget(rich, "minecraft:overworld");
        player.alive = false;
        UxClientHooks.onClientTick(null);
        assertTrue(shared.getPinnedTarget().isEmpty());
        player.alive = true;

        // Character switch clears pin and switch-back does NOT restore old pin.
        newer.onClose();
        shared.setActiveCompanionId("aria");
        shared.setPinnedTarget(rich, "minecraft:overworld");
        assertTrue(shared.setActiveCompanionId("ember"));
        assertTrue(shared.getPinnedTarget().isEmpty());
        assertTrue(shared.setActiveCompanionId("aria"));
        assertTrue(shared.getPinnedTarget().isEmpty());

        // Session change and disconnect clear pin.
        shared.setPinnedTarget(rich, "minecraft:overworld");
        shared.onSessionChanged(SESSION_TWO);
        assertTrue(shared.getPinnedTarget().isEmpty());
        shared.setPinnedTarget(rich, "minecraft:overworld");
        UxClientHooks.onClientLoggingOut(null);
        assertTrue(shared.getPinnedTarget().isEmpty());
    }

    // --- 2c. Layout matrix ---

    @Test
    void pinChipLayoutMatrixTabOrderRenderBoundsAndDegenerateSizes() throws Exception {
        Font font = createHeadlessFont();
        Map<String, Language> locales = new LinkedHashMap<>();
        locales.put("zh_cn", mapLanguage(loadLangFileStrict("zh_cn.json")));
        locales.put("en_us", mapLanguage(loadLangFileStrict("en_us.json")));
        PinnedCrosshairTarget pin = new PinnedCrosshairTarget(
                PerceivedObjectKind.BLOCK, "minecraft:diamond_ore", "钻石矿石", "minecraft",
                1.5, 2.5, 3.5, true, 2.0, 1L, "");

        List<Executable> checks = new ArrayList<>();
        for (Map.Entry<String, Language> locale : locales.entrySet()) {
            for (int[] size : PIN_LAYOUT_SIZES) {
                int w = size[0];
                int h = size[1];
                for (boolean showOnboarding : new boolean[] {false, true}) {
                    for (boolean showPin : new boolean[] {false, true}) {
                        String ctx = locale.getKey() + " " + w + "x" + h + " onb=" + showOnboarding + " pin=" + showPin;
                        checks.add(() -> {
                            Language.inject(locale.getValue());
                            // 3/5-arg compute parity when showPin == false.
                            if (!showPin) {
                                assertEquals(
                                        DialogueSplitLayout.compute(w, h, showOnboarding),
                                        DialogueSplitLayout.compute(w, h, showOnboarding, false),
                                        ctx + " 3/4-arg parity");
                                assertEquals(
                                        DialogueSplitLayout.compute(w, h, showOnboarding, 40, 20),
                                        DialogueSplitLayout.compute(w, h, showOnboarding, false, 40, 20),
                                        ctx + " 5/6-arg parity");
                            }

                            DialogueViewState state = new DialogueViewState();
                            state.onSessionChanged(DEFAULT_SESSION);
                            if (showPin) {
                                state.setPinnedTarget(pin, "minecraft:overworld");
                            }
                            ConnectionState conn =
                                    showOnboarding ? ConnectionState.DEGRADED : ConnectionState.CONNECTED_LIVE;
                            FakeActionPort port = new FakeActionPort(conn, DEFAULT_SESSION);
                            CloudConfigPort cloud = strictCloudPort(
                                    NativeRuntimeMode.JAVA_LIVE, CloudProviderConfig.defaults(), !showOnboarding, conn);
                            DialogueCameraController camera = new DialogueCameraController();
                            AriaDialogueScreen screen = new AriaDialogueScreen(
                                    state, port, DialogueOpenOrigin.KEYBOARD, () -> cloud,
                                    () -> presentSnapshot("aria", "Aria"), s -> {}, camera);
                            initScreen(screen, font, w, h);

                            DialogueSplitLayout layout = screen.getLayout();
                            assertSupportedLayoutInvariants(layout, w, h, showOnboarding, showPin, ctx);
                            assertScreenWidgetsMatchLayout(screen, ctx);
                            assertUnframedScreenProtectsCenter(screen, camera, w, h, ctx);

                            // All non-panel renderBackground draws must be strictly inside panel.
                            RecordingGuiGraphics bg = RecordingGuiGraphics.create();
                            screen.renderBackground(bg, 0, 0, 0.0F);
                            for (Rect drawn : bg.drawnRects) {
                                if (!drawn.equals(layout.panel())) {
                                    assertStrictlyInside(drawn, layout.panel(), ctx + " bg child");
                                }
                            }
                            if (showPin) {
                                assertTrue(bg.drawnRects.contains(layout.pinChip()), ctx + " pinChip drawn");
                                assertTrue(layout.pinChip().bottom() <= layout.inputBox().y(), ctx + " pin above input");
                                assertTrue(layout.pinText().width() >= 100, ctx + " pinText width " + layout.pinText());
                                assertTrue(layout.pinText().height() >= font.lineHeight, ctx + " pinText height");
                                assertTrue(layout.history().height() >= (showOnboarding ? 47 : 64), ctx + " history h");
                                RecordingGuiGraphics fg = renderWithoutWidgets(screen);
                                assertEquals(0, fg.scissorDepth, ctx + " balanced scissors");
                                assertTrue(
                                        fg.drawnTexts.stream().anyMatch(
                                                t -> t.scissored()
                                                        && t.x() == layout.pinText().x()
                                                        && t.text().contains("钻石矿石")),
                                        ctx + " pinText rendered scissored and readable");
                            }

                            // Button fit (width >= font.width + 4, height >= 14).
                            List<String> fitIssues = new ArrayList<>();
                            for (GuiEventListener child : screen.children()) {
                                if (child instanceof Button btn && btn.visible) {
                                    collectButtonFitIssue(btn, font, fitIssues);
                                }
                            }
                            assertTrue(fitIssues.isEmpty(), ctx + ": " + String.join("; ", fitIssues));

                            // Tab/children order: summon -> equipment -> pinClearButton -> inputBox -> cancel -> send.
                            List<? extends GuiEventListener> children = screen.children();
                            int summonIdx = children.indexOf(findButtonByKey(screen, "screen.aria.dialogue.summon"));
                            int equipmentIdx = children.indexOf(findButtonByKey(screen, "screen.aria.dialogue.equipment"));
                            int pinIdx = children.indexOf(screen.getPinClearButton());
                            int inputIdx = children.indexOf(findSingleEditBox(screen));
                            int cancelIdx = children.indexOf(findButtonByKey(screen, "screen.aria.dialogue.cancel"));
                            int sendIdx = children.indexOf(findButtonByKey(screen, "screen.aria.dialogue.send"));
                            assertEquals(summonIdx + 1, equipmentIdx, ctx + " summon right before equipment");
                            assertEquals(equipmentIdx + 1, pinIdx, ctx + " equipment right before pinClear");
                            assertEquals(inputIdx - 1, pinIdx, ctx + " pinClear right before inputBox");
                            assertEquals(inputIdx + 1, cancelIdx, ctx + " cancel right after inputBox");
                            assertEquals(cancelIdx + 1, sendIdx, ctx + " send right after cancel");
                        });
                    }
                }
            }
        }

        // Degenerate dimensions with showPinChip = true.
        int[][] degenerate = {
            {0, 0}, {-5, -5}, {Integer.MIN_VALUE, Integer.MIN_VALUE}, {0, 240}, {320, 0},
            {1, 1}, {2, 2}, {6, 6}, {10, 10}, {20, 20}, {40, 40}, {60, 100}, {120, 80}, {319, 239},
            {Integer.MAX_VALUE, Integer.MAX_VALUE}
        };
        for (int[] size : degenerate) {
            for (boolean showOnboarding : new boolean[] {false, true}) {
                String ctx = "degen " + size[0] + "x" + size[1] + " onb=" + showOnboarding;
                checks.add(() -> {
                    DialogueSplitLayout l = DialogueSplitLayout.compute(size[0], size[1], showOnboarding, true);
                    assertFalse(l.worldViewport().overlaps(l.panel()), ctx);
                    for (NamedRect nr : allPanelRegions(l)) {
                        assertNonNegativeNoOverflow(nr.rect(), ctx + " " + nr.name());
                        if (!nr.rect().isEmpty()) {
                            if (l.panel().width() > 2 && l.panel().height() > 2) {
                                assertStrictlyInside(nr.rect(), l.panel(), ctx + " " + nr.name());
                            } else {
                                assertInsideOrEqual(nr.rect(), l.panel(), ctx + " " + nr.name());
                            }
                        }
                    }
                    if (!l.pinText().isEmpty()) {
                        assertInsideOrEqual(l.pinText(), l.pinChip(), ctx + " pinText");
                    }
                    if (!l.pinClearButton().isEmpty()) {
                        assertInsideOrEqual(l.pinClearButton(), l.pinChip(), ctx + " pinClear");
                    }
                    assertPairwiseDisjoint(leafRegions(l), ctx);
                });
            }
        }
        assertAll("W3B pin layout matrix", checks);
    }

    // --- 3. Narration & verified local-action receipts ---

    @Test
    void narrationSanitizationRenderingDedupAndSuppression() throws Exception {
        Language.inject(mapLanguage(loadLangFileStrict("zh_cn.json")));
        Font font = createHeadlessFont();
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(DEFAULT_SESSION);

        // ok narration rendered ONCE, speakerless, sanitized/redacted, BEFORE ARIA entry.
        AriaProtocolModels.CompanionReplyResponse r1 =
                makeReply(DEFAULT_SESSION, "req-n1", "ok", "Aria", "前面有矿。", null, "java_live");
        r1.narration = "§7她翻开手册 " + SYNTHETIC_SECRET + " sk-abc§adef999888 §sk-lead777666 "
                + "obs-123 req-456 ev-789 act-local-abc custom_anchor_42 minecraft:diamond_ore 轻轻点头";
        r1.addressedObservationId = "custom_anchor_42";
        state.onReplyReceived(r1);
        state.onReplyReceived(r1); // replay with requestId -> deduped
        assertEquals(2, state.getEntries().size());
        DialogueEntry narr = state.getEntries().get(0);
        assertEquals(EntryRole.NARRATION, narr.role());
        assertEquals("", narr.speaker());
        assertEquals(EntryRole.ARIA, state.getEntries().get(1).role());
        for (String forbidden : List.of(
                "§", SYNTHETIC_SECRET, "def999888", "lead777666",
                "obs-123", "req-456", "ev-789", "act-local-abc",
                "custom_anchor_42", "minecraft:diamond_ore", "：", "[系统]")) {
            assertFalse(narr.text().contains(forbidden), "Narration leaked " + forbidden + ": " + narr.text());
        }
        assertTrue(narr.text().contains("她翻开手册"));
        assertTrue(narr.text().contains("轻轻点头"));

        // Safe tokens preserved and length capped at 160.
        assertEquals(
                "12:30 note: hello https://example.com/wiki",
                DialogueViewState.sanitizeNarration("12:30 note: hello https://example.com/wiki", null));
        assertTrue(DialogueViewState.sanitizeNarration("啊".repeat(220), null).length() <= 160);

        // Dedup on replay WITHOUT requestId; distinct narration at same timestamp is NOT collapsed.
        AriaProtocolModels.CompanionReplyResponse noId1 =
                makeReply(DEFAULT_SESSION, "", "ok", "Aria", "", null, "java_live");
        noId1.narration = "她抬头望向远方。";
        state.onReplyReceived(noId1);
        state.onReplyReceived(noId1);
        assertEquals(3, state.getEntries().size());
        AriaProtocolModels.CompanionReplyResponse noId2 =
                makeReply(DEFAULT_SESSION, "", "ok", "Aria", "", null, "java_live");
        noId2.narration = "她侧耳听着风声。";
        state.onReplyReceived(noId2);
        assertEquals(4, state.getEntries().size());

        // Omitted on error/cancelled/silent/degraded and narrationInjectionDetected == true.
        for (String status : List.of("error", "cancelled", "silent", "degraded")) {
            AriaProtocolModels.CompanionReplyResponse suppressed =
                    makeReply(DEFAULT_SESSION, "req-sup-" + status, status, "Aria", "正文", null, "java_live");
            suppressed.narration = "不应出现的旁白-" + status;
            state.onReplyReceived(suppressed);
        }
        AriaProtocolModels.CompanionReplyResponse injected =
                makeReply(DEFAULT_SESSION, "req-inj", "ok", "Aria", "安全正文", null, "java_live");
        injected.narration = "不应出现的注入旁白";
        injected.narrationInjectionDetected = true;
        state.onReplyReceived(injected);
        assertTrue(state.getEntries().stream().noneMatch(e -> e.text().contains("不应出现的")));

        // Render check: COLOR_TEXT_NARRATION, dropShadow == false, speakerless, rendered once.
        AriaDialogueScreen screen = new AriaDialogueScreen(
                state, new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION),
                DialogueOpenOrigin.KEYBOARD, () -> null, () -> presentSnapshot("aria", "Aria"), s -> {}, null);
        initScreen(screen, font, 1280, 720);
        RecordingGuiGraphics gg = renderWithoutWidgets(screen);
        List<DrawnText> matches = gg.drawnTexts.stream()
                .filter(t -> t.text().contains("她抬头望向远方。"))
                .toList();
        assertEquals(1, matches.size());
        assertEquals(AriaDialogueScreen.COLOR_TEXT_NARRATION, matches.get(0).color());
        assertFalse(matches.get(0).dropShadow());
        assertFalse(matches.get(0).text().contains("："));
        assertFalse(matches.get(0).text().contains("[系统]"));
        assertTrue(gg.drawnTexts.stream().noneMatch(t -> t.text().equals("：") || t.text().contains("[系统]")));
    }

    @Test
    void verifiedActionReceiptsRenderOnlyWhenVerifiedInZhAndEn() throws Exception {
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Map<String, String> en = loadLangFileStrict("en_us.json");
        Font font = createHeadlessFont();

        // ZH & EN formatting helpers.
        Language.inject(mapLanguage(zh));
        assertEquals("Ember 开始跟随", AriaDialogueScreen.formatVerifiedActionReceipt("Ember", AllowedActionType.FOLLOW));
        assertEquals("Ember 留在原地，不再跟随", AriaDialogueScreen.formatVerifiedActionReceipt("Ember", AllowedActionType.STAY));
        assertEquals("Ember 看向了你", AriaDialogueScreen.formatVerifiedActionReceipt("Ember", AllowedActionType.LOOK_AT_PLAYER));
        assertEquals("", AriaDialogueScreen.formatVerifiedActionReceipt("Ember", AllowedActionType.NONE));
        assertEquals("", AriaDialogueScreen.formatVerifiedActionReceipt("Ember", null));
        Language.inject(mapLanguage(en));
        assertEquals("Ember started following", AriaDialogueScreen.formatVerifiedActionReceipt("Ember", AllowedActionType.FOLLOW));
        assertEquals("Ember stays here and stops following", AriaDialogueScreen.formatVerifiedActionReceipt("Ember", AllowedActionType.STAY));
        assertEquals("Ember looked at you", AriaDialogueScreen.formatVerifiedActionReceipt("Ember", AllowedActionType.LOOK_AT_PLAYER));

        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(DEFAULT_SESSION);
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);

        // Non-empty dialogue keeps entries.size() delta at +1 (including legacy degraded local-control reply).
        int before = state.getEntries().size();
        state.onReplyReceived(actionReply("r-f", "ok", "Ember", "好，我跟着你。", "local_command", true, "FOLLOW"));
        assertEquals(before + 1, state.getEntries().size());
        assertEquals(EntryRole.ARIA, state.getEntries().get(before).role());
        assertEquals(AllowedActionType.FOLLOW, state.getEntries().get(before).verifiedAction());

        AriaProtocolModels.CompanionReplyResponse legacyDegraded =
                actionReply("local-s", "degraded", "Ember", "行，我先在这儿等你。", "offline_fallback", true, "STAY");
        legacyDegraded.action.actionId = "act-local-1";
        state.onReplyReceived(legacyDegraded);
        assertEquals(before + 2, state.getEntries().size());
        assertEquals(AllowedActionType.STAY, state.getEntries().get(before + 1).verifiedAction());

        // Empty dialogue creates ACTION_RECEIPT.
        state.onReplyReceived(actionReply("r-l", "ok", "Ember", "", "java_live", true, "LOOK_AT_PLAYER"));
        assertEquals(before + 3, state.getEntries().size());
        assertEquals(EntryRole.ACTION_RECEIPT, state.getEntries().get(before + 2).role());
        assertEquals("Ember 看向了你", state.getEntries().get(before + 2).text());

        // Render in ZH and EN with COLOR_TEXT_NARRATION and dropShadow == false.
        for (var entry : List.of(
                Map.entry(zh, List.of("Ember 开始跟随", "Ember 留在原地，不再跟随", "Ember 看向了你")),
                Map.entry(en, List.of("Ember started following", "Ember stays here and stops following", "Ember looked at you")))) {
            Language.inject(mapLanguage(entry.getKey()));
            AriaDialogueScreen screen = new AriaDialogueScreen(
                    state, port, DialogueOpenOrigin.KEYBOARD, () -> null,
                    () -> presentSnapshot("ember", "Ember"), s -> {}, null);
            initScreen(screen, font, 1280, 720);
            RecordingGuiGraphics gg = renderWithoutWidgets(screen);
            for (String expected : entry.getValue()) {
                List<DrawnText> hits = gg.drawnTexts.stream().filter(t -> t.text().equals(expected)).toList();
                assertEquals(1, hits.size(), "Expected single receipt: " + expected);
                assertEquals(AriaDialogueScreen.COLOR_TEXT_NARRATION, hits.get(0).color());
                assertFalse(hits.get(0).dropShadow());
            }
        }

        // Negative controls: NEVER emit receipt when false, null action, NONE, unknown, error/cancelled/silent, prose, prompt, or queueing.
        DialogueViewState neg = new DialogueViewState();
        neg.onSessionChanged(DEFAULT_SESSION);
        neg.onReplyReceived(actionReply("n1", "ok", "Aria", "我已经开始跟随你了！", "java_live", false, "FOLLOW"));
        AriaProtocolModels.CompanionReplyResponse nullAction =
                makeReply(DEFAULT_SESSION, "n2", "ok", "Aria", "好", null, "java_live");
        nullAction.action = null;
        nullAction.actionAppliedVerified = true;
        neg.onReplyReceived(nullAction);
        neg.onReplyReceived(actionReply("n3", "ok", "Aria", "好", "java_live", true, "NONE"));
        neg.onReplyReceived(actionReply("n4", "ok", "Aria", "好", "java_live", true, "TELEPORT"));
        neg.onReplyReceived(actionReply("n5", "ok", "Aria", "", "java_live", false, "FOLLOW"));
        neg.onReplyReceived(actionReply("n6", "error", "Aria", "失败", "java_live", true, "FOLLOW"));
        neg.onReplyReceived(actionReply("n7", "cancelled", "Aria", "", "java_live", true, "STAY"));
        neg.onReplyReceived(actionReply("n8", "silent", "Aria", "", "java_live", true, "LOOK_AT_PLAYER"));
        // Player prompt & local-control queueing alone do not produce a receipt.
        neg.setDraftInput("跟我来");
        assertEquals(SubmitOutcome.LOCAL_CONTROL_HANDLED, neg.submitDraft(port, false));
        assertTrue(neg.issueLocalControl(port, AllowedActionType.STAY));
        assertTrue(neg.getEntries().stream().noneMatch(
                e -> e.role() == EntryRole.ACTION_RECEIPT || e.verifiedAction() != null));
        // Compact record constructor also rejects NONE.
        DialogueEntry coerced = new DialogueEntry("x", EntryRole.ARIA, "Aria", "hi", 1L, "r", "live", AllowedActionType.NONE);
        assertNull(coerced.verifiedAction());
    }

    // --- 6. Ambient disclosure & mute ---

    @Test
    void ambientInferenceDisclosureAndMuteTooltipAndExternalSync() throws Exception {
        Map<String, String> zh = loadLangFileStrict("zh_cn.json");
        Map<String, String> en = loadLangFileStrict("en_us.json");
        Font font = createHeadlessFont();

        assertEquals(zh.get("screen.aria.settings.ambient_inference_note"), SettingsViewState.AMBIENT_INFERENCE_DISCLOSURE_ZH);
        assertEquals(SettingsViewState.AMBIENT_INFERENCE_DISCLOSURE_ZH, new SettingsViewState(null).getAmbientInferenceDisclosureZh());

        for (boolean configured : new boolean[] {false, true}) {
            MutableCloudConfigPort cloud = new MutableCloudConfigPort();
            if (configured) {
                cloud.saveConfiguration(CloudProviderConfig.defaults(), SYNTHETIC_SECRET, false);
            }
            for (var spec : List.of(
                    Map.entry(zh, "免打扰"),
                    Map.entry(en, "Mute"))) {
                Map<String, String> lang = spec.getKey();
                Language.inject(mapLanguage(lang));
                AriaSettingsScreen settings = new AriaSettingsScreen(null, cloud);
                initScreen(settings, font, 640, 360);
                assertFalse(settings.isPauseScreen());

                List<String> infoLines = settings.getInfoLineTexts();
                String joined = String.join("", infoLines);
                String expectedAmbient = lang.get("screen.aria.settings.ambient_inference_note");
                String expectedExternal = lang.get("screen.aria.settings.external_knowledge_note");
                String compactJoined = joined.replace(" ", "");
                assertTrue(compactJoined.contains(expectedAmbient.replace(" ", "")), "Missing ambient note");
                assertTrue(compactJoined.contains(expectedExternal.replace(" ", "")), "Missing external note");
                for (String token : List.of("100", "25", "18", "0", spec.getValue(), "/aria mute")) {
                    assertTrue(expectedAmbient.contains(token), "Ambient note missing " + token);
                }
                // Separate from and ordered before external_knowledge_note (and externalKnowledgeButton untouched).
                int ambientIdx = compactJoined.indexOf(expectedAmbient.replace(" ", ""));
                int externalIdx = compactJoined.indexOf(expectedExternal.replace(" ", ""));
                assertTrue(ambientIdx >= 0 && ambientIdx < externalIdx, "Ambient note must precede external note");
                assertNotEquals(expectedAmbient, expectedExternal);
                Button extBtn = (Button) readField(settings, "externalKnowledgeButton");
                assertNotNull(extBtn);
                assertFalse(extBtn.getMessage().getString().contains("/aria mute"));

                // Rendered visibly in RecordingGuiGraphics at 640x360 without scrolling.
                RecordingGuiGraphics gg = renderWithoutWidgets(settings);
                String rendered = gg.drawnTexts.stream()
                        .filter(DrawnText::scissored)
                        .map(DrawnText::text)
                        .reduce("", String::concat)
                        .replace(" ", "");
                assertTrue(rendered.contains(expectedAmbient.replace(" ", "")), "Ambient note not rendered at 640x360");

                // At 320x240, opening lines render and info panel scrolls cleanly to reveal the rest.
                initScreen(settings, font, 320, 240);
                RecordingGuiGraphics smallGg = renderWithoutWidgets(settings);
                String smallRendered = smallGg.drawnTexts.stream()
                        .filter(DrawnText::scissored)
                        .map(DrawnText::text)
                        .reduce("", String::concat);
                String prefix = expectedAmbient.substring(0, 6);
                assertTrue(smallRendered.contains(prefix), "Ambient note start should be visible at 320x240");
                int infoMaxScroll = (int) readField(settings, "infoMaxScroll");
                assertTrue(infoMaxScroll > 0, "Expected scrollable info panel at 320x240");
                int innerX = (int) readField(settings, "innerX");
                int infoTop = (int) readField(settings, "infoTop");
                assertTrue(settings.mouseScrolled(innerX + 10, infoTop + 10, 0, -2.0));
                assertTrue((int) readField(settings, "infoScrollOffset") > 0);
            }
        }

        // Settings silentModeButton tooltip in ZH/EN, external actionPort.isSilentMode() sync on tick(), isPauseScreen() == false.
        for (Map<String, String> lang : List.of(zh, en)) {
            Language.inject(mapLanguage(lang));
            DialogueViewState state = new DialogueViewState();
            state.onSessionChanged(DEFAULT_SESSION);
            FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
            AriaDialogueScreen screen = new AriaDialogueScreen(
                    state, port, DialogueOpenOrigin.KEYBOARD, () -> null,
                    () -> presentSnapshot("aria", "Aria"), s -> {}, null);
            initScreen(screen, font, 640, 360);
            assertFalse(screen.isPauseScreen());

            AriaSettingsScreen settings = new AriaSettingsScreen(null, null, port);
            initScreen(settings, font, 640, 360);
            Button mute = findButtonByKey(settings, "screen.aria.settings.silent_mode_off");
            assertEquals(lang.get("screen.aria.settings.silent_mode_tooltip"), extractTooltipText(mute.getTooltip()));

            String expectedSilentBanner = String.format(lang.get("screen.aria.dialogue.silent_active_speaker"), "Aria");
            int entriesBefore = state.getEntries().size();
            port.silentMode = true;
            screen.tick();
            settings.tick();
            assertTrue(state.isSilentMode());
            assertEquals(expectedSilentBanner, screen.getStatusBannerText());
            assertSame(mute, findButtonByKey(settings, "screen.aria.settings.silent_mode_on"));
            assertEquals(entriesBefore, state.getEntries().size(), "syncSilentMode must not append entry");

            port.silentMode = false;
            screen.tick();
            settings.tick();
            assertFalse(state.isSilentMode());
            assertNotEquals(expectedSilentBanner, screen.getStatusBannerText());
            assertSame(mute, findButtonByKey(settings, "screen.aria.settings.silent_mode_off"));
            assertEquals(entriesBefore, state.getEntries().size(), "syncSilentMode must not append entry");
            settings.onClose();
            settings.removed();
        }
    }

    // --- Helpers ---

    static RecordingGuiGraphics renderWithoutWidgets(Screen screen) throws Exception {
        RecordingGuiGraphics gg = RecordingGuiGraphics.create();
        List<Renderable> saved = new ArrayList<>(screen.renderables);
        screen.renderables.clear();
        try {
            screen.render(gg, 0, 0, 0.0F);
        } finally {
            screen.renderables.addAll(saved);
        }
        return gg;
    }

    static StubLocalPlayer createPositionedPlayer(UUID uuid, Level level, Vec3 pos, float eyeHeight) throws Exception {
        StubLocalPlayer p = StubLocalPlayer.create(uuid, level, true, false);
        setEntityField(p, "position", pos);
        setEntityField(p, "xo", pos.x);
        setEntityField(p, "yo", pos.y);
        setEntityField(p, "zo", pos.z);
        setEntityField(p, "eyeHeight", eyeHeight);
        setEntityField(p, "xRot", 0.0F);
        setEntityField(p, "yRot", 0.0F);
        setEntityField(p, "bb", new AABB(pos.x - 0.3, pos.y, pos.z - 0.3, pos.x + 0.3, pos.y + 1.8, pos.z + 0.3));
        return p;
    }

    static void setEntityRemoved(Entity entity, Entity.RemovalReason reason) throws Exception {
        setEntityField(entity, "removalReason", reason);
    }

    static void setEntityField(Entity entity, String name, Object value) throws Exception {
        Field f = Entity.class.getDeclaredField(name);
        f.setAccessible(true);
        f.set(entity, value);
    }

    private static EntityCandidate validCandidate(String registryId) {
        return new EntityCandidate(
                false, true, true, false, false, true, false, false,
                false, false, false, false,
                registryId, "minecraft", "Target", 1.0, 2.0, 3.0, 2.0, 10L);
    }

    static AriaProtocolModels.CompanionReplyResponse actionReply(
            String reqId, String status, String speaker, String dialogue, String mode, boolean verified, String type) {
        AriaProtocolModels.CompanionReplyResponse r =
                makeReply(DEFAULT_SESSION, reqId, status, speaker, dialogue, null, mode);
        r.actionAppliedVerified = verified;
        r.action = new AriaProtocolModels.AllowedAction();
        r.action.type = type;
        return r;
    }

    static final class PinStubLevel extends StubClientLevel {
        boolean inBounds;
        boolean loaded;
        Predicate<BlockPos> loadedPredicate;
        BlockState blockState;
        Map<BlockPos, BlockState> blocks;
        List<BlockPos> blockStateReads;
        int getEntitiesCalls;
        BlockHitResult clipOverride;
        RuntimeException clipFailure;
        RuntimeException isLoadedFailure;

        static PinStubLevel create(ResourceKey<Level> dim) throws Exception {
            PinStubLevel l = allocateWithoutConstructor(PinStubLevel.class);
            l.dim = dim;
            l.entities = List.of();
            l.inBounds = true;
            l.loaded = true;
            l.blockState = Blocks.AIR.defaultBlockState();
            l.blocks = new HashMap<>();
            l.blockStateReads = new ArrayList<>();
            l.getEntitiesCalls = 0;
            return l;
        }

        @Override
        public boolean isInWorldBounds(BlockPos pos) {
            return this.inBounds;
        }

        @Override
        public boolean isLoaded(BlockPos pos) {
            if (this.isLoadedFailure != null) {
                throw this.isLoadedFailure;
            }
            if (!this.loaded) {
                return false;
            }
            return this.loadedPredicate == null || this.loadedPredicate.test(pos);
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            BlockPos key = pos.immutable();
            this.blockStateReads.add(key);
            return this.blocks.getOrDefault(key, this.blockState);
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return Fluids.EMPTY.defaultFluidState();
        }

        @Override
        public BlockHitResult clip(ClipContext context) {
            if (this.clipFailure != null) {
                throw this.clipFailure;
            }
            if (this.clipOverride != null) {
                return this.clipOverride;
            }
            return super.clip(context);
        }

        @Override
        public List<Entity> getEntities(Entity except, AABB area, Predicate<? super Entity> predicate) {
            this.getEntitiesCalls++;
            List<Entity> matches = new ArrayList<>();
            for (Entity entity : this.entities != null ? this.entities : List.<Entity>of()) {
                if (entity == null || entity == except) {
                    continue;
                }
                AABB box = entity.getBoundingBox();
                if (box != null && box.intersects(area) && (predicate == null || predicate.test(entity))) {
                    matches.add(entity);
                }
            }
            return matches;
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            throw new AssertionError("CrosshairPinCapture must never read BlockEntity");
        }
    }

    private static final class StubBlockState extends BlockState {
        Block block;
        boolean air;

        private StubBlockState() {
            super(null, null, null);
        }

        static StubBlockState create(Block block, boolean air) throws Exception {
            StubBlockState s = allocateWithoutConstructor(StubBlockState.class);
            s.block = block;
            s.air = air;
            return s;
        }

        @Override
        public Block getBlock() {
            return this.block;
        }

        @Override
        public boolean isAir() {
            return this.air;
        }

        @Override
        public VoxelShape getShape(BlockGetter level, BlockPos pos) {
            return this.air ? Shapes.empty() : Shapes.block();
        }

        @Override
        public VoxelShape getShape(BlockGetter level, BlockPos pos, CollisionContext context) {
            return this.air ? Shapes.empty() : Shapes.block();
        }
    }

    static final class StubEntity extends Entity {
        Level stubLevel;
        EntityType<?> stubType;
        Vec3 pos;
        boolean alive;
        boolean spectator;
        boolean pickable;
        boolean multipart;
        boolean invisible;
        boolean invisibleToPlayer;
        Entity rootVehicle;
        boolean riderInteract;
        float pickRadius;

        private StubEntity() {
            super(null, null);
        }

        static StubEntity create(Level level, EntityType<?> type, Vec3 pos) throws Exception {
            StubEntity e = allocateWithoutConstructor(StubEntity.class);
            e.stubLevel = level;
            e.stubType = type;
            e.pos = pos;
            e.alive = true;
            e.pickable = true;
            setEntityField(e, "bb", new AABB(pos.x - 0.5, pos.y, pos.z - 0.5, pos.x + 0.5, pos.y + 2.0, pos.z + 0.5));
            return e;
        }

        @Override public Level level() { return this.stubLevel; }
        @Override public EntityType<?> getType() { return this.stubType; }
        @Override public Vec3 position() { return this.pos; }
        @Override public boolean isAlive() { return this.alive; }
        @Override public boolean isSpectator() { return this.spectator; }
        @Override public boolean isPickable() { return this.pickable; }
        @Override public float getPickRadius() { return this.pickRadius; }
        @Override public boolean isMultipartEntity() { return this.multipart; }
        @Override public boolean isInvisible() { return this.invisible; }
        @Override public boolean isInvisibleTo(Player player) { return this.invisibleToPlayer; }
        @Override public Entity getRootVehicle() { return this.rootVehicle != null ? this.rootVehicle : this; }
        @Override public boolean canRiderInteract() { return this.riderInteract; }
        @Override public Component getCustomName() { throw new AssertionError("Must never read getCustomName"); }
        @Override public boolean hasCustomName() { throw new AssertionError("Must never read hasCustomName"); }
        @Override public Component getDisplayName() { throw new AssertionError("Must never read getDisplayName"); }
        @Override public CompoundTag getPersistentData() { throw new AssertionError("Must never read NBT"); }
        @Override public CompoundTag saveWithoutId(CompoundTag tag) { throw new AssertionError("Must never save NBT"); }
        @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {}
        @Override protected void readAdditionalSaveData(CompoundTag tag) {}
        @Override protected void addAdditionalSaveData(CompoundTag tag) {}
    }

    private static final class StubPartEntity extends PartEntity<Entity> {
        Level stubLevel;
        Entity parent;
        boolean pickable;
        boolean invisible;
        boolean invisibleToPlayer;

        private StubPartEntity() {
            super(null);
        }

        static StubPartEntity create(Level level, Entity parent) throws Exception {
            StubPartEntity p = allocateWithoutConstructor(StubPartEntity.class);
            p.stubLevel = level;
            p.parent = parent;
            p.pickable = true;
            return p;
        }

        @Override public Entity getParent() { return this.parent; }
        @Override public Level level() { return this.stubLevel; }
        @Override public boolean isPickable() { return this.pickable; }
        @Override public boolean isInvisible() { return this.invisible; }
        @Override public boolean isInvisibleTo(Player player) { return this.invisibleToPlayer; }
        @Override public Component getCustomName() { throw new AssertionError("Must never read getCustomName"); }
        @Override public CompoundTag getPersistentData() { throw new AssertionError("Must never read NBT"); }
        @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {}
        @Override protected void readAdditionalSaveData(CompoundTag tag) {}
        @Override protected void addAdditionalSaveData(CompoundTag tag) {}
    }
}
