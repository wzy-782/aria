package com.aria.companion.client.dialogue;

import static com.aria.companion.client.dialogue.W3UxDialogueLayoutTest.*;
import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.client.dialogue.DialogueCameraController.FramingAngles;
import com.aria.companion.client.dialogue.DialogueCameraController.FramingInput;
import com.aria.companion.client.dialogue.DialogueCameraController.SessionAnchor;
import com.aria.companion.client.render.CompanionClientPoseState;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.SessionContext;
import com.mojang.blaze3d.platform.InputConstants;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.neoforged.bus.api.BusBuilder;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.IModBusEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.event.level.LevelEvent;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Headless JUnit 5 verification of dialogue open-origin separation, companion interaction
 * eligibility, {@link DialogueCameraController} math/gates/restoration, {@link CompanionClientSync}
 * thinking-pose scoping, {@link CompanionClientPoseState} lifecycle cleanup, and {@link IEventBus}
 * listener compatibility (zero OpenGL, zero network).
 */
class W3UxCameraAndLifecycleTest {

    private static final UUID OTHER_UUID = UUID.fromString("99999999-8888-7777-6666-555555555555");
    private static final UUID OTHER_COMPANION_UUID = UUID.fromString("22222222-3333-4444-5555-666666666666");
    private static final String OVERWORLD = "minecraft:overworld";
    private static final String NETHER = "minecraft:the_nether";

    private Language originalLanguage;
    private Minecraft originalMinecraft;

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

    @Test
    void keybindsAndOpenOriginSeparationAndWiringArePreserved() throws Exception {
        assertEquals("key.categories.aria", AriaClientKeybinds.KEY_CATEGORY);
        assertEquals("key.aria.open_dialogue", AriaClientKeybinds.KEY_OPEN_DIALOGUE_NAME);
        assertEquals("key.aria.summon_or_call", AriaClientKeybinds.KEY_SUMMON_OR_CALL_NAME);

        assertEquals(AriaClientKeybinds.KEY_OPEN_DIALOGUE_NAME, AriaClientKeybinds.OPEN_DIALOGUE_KEY.getName());
        assertEquals(AriaClientKeybinds.KEY_CATEGORY, AriaClientKeybinds.OPEN_DIALOGUE_KEY.getCategory());
        assertEquals(InputConstants.Type.KEYSYM, AriaClientKeybinds.OPEN_DIALOGUE_KEY.getDefaultKey().getType());
        assertEquals(InputConstants.KEY_V, AriaClientKeybinds.OPEN_DIALOGUE_KEY.getDefaultKey().getValue());
        assertEquals(KeyConflictContext.IN_GAME, AriaClientKeybinds.OPEN_DIALOGUE_KEY.getKeyConflictContext());

        assertEquals(AriaClientKeybinds.KEY_SUMMON_OR_CALL_NAME, AriaClientKeybinds.SUMMON_OR_CALL_KEY.getName());
        assertEquals(AriaClientKeybinds.KEY_CATEGORY, AriaClientKeybinds.SUMMON_OR_CALL_KEY.getCategory());
        assertEquals(InputConstants.Type.KEYSYM, AriaClientKeybinds.SUMMON_OR_CALL_KEY.getDefaultKey().getType());
        assertEquals(InputConstants.KEY_G, AriaClientKeybinds.SUMMON_OR_CALL_KEY.getDefaultKey().getValue());
        assertEquals(KeyConflictContext.IN_GAME, AriaClientKeybinds.SUMMON_OR_CALL_KEY.getKeyConflictContext());

        // Full 24-row truth table for shouldComposeShot.
        int trueCount = 0;
        for (DialogueOpenOrigin origin : new DialogueOpenOrigin[] {
            DialogueOpenOrigin.IN_PERSON, DialogueOpenOrigin.KEYBOARD, null
        }) {
            for (boolean sameThread : new boolean[] {false, true}) {
                for (boolean hasTarget : new boolean[] {false, true}) {
                    for (boolean screenOpened : new boolean[] {false, true}) {
                        boolean expected = origin == DialogueOpenOrigin.IN_PERSON
                                && sameThread
                                && hasTarget
                                && screenOpened;
                        boolean actual = AriaClientKeybinds.shouldComposeShot(
                                origin, sameThread, hasTarget, screenOpened);
                        assertEquals(expected, actual);
                        if (actual) {
                            trueCount++;
                        }
                    }
                }
            }
        }
        assertEquals(1, trueCount);

        // Runtime origin routing with a stubbed headless Minecraft instance.
        StubClientLevel level = StubClientLevel.create(Level.OVERWORLD);
        StubLocalPlayer player = StubLocalPlayer.create(OWNER_UUID, level, true, false);
        StubMinecraft mc = StubMinecraft.create(player, level);
        setMinecraftInstance(mc);
        try {
            // 1. UxClientHooks.openDialogueScreen() on client thread -> IN_PERSON (no hitResult -> no camera shot).
            mc.sameThread = true;
            UxClientHooks.openDialogueScreen();
            assertInstanceOf(AriaDialogueScreen.class, mc.screen);
            AriaDialogueScreen first = (AriaDialogueScreen) mc.screen;
            assertEquals(DialogueOpenOrigin.IN_PERSON, first.getOpenOrigin());
            assertFalse(UxClientHooks.getCameraController().isActive());

            // Already-open guard does not replace the existing dialogue screen or clear its camera session.
            UxClientHooks.getCameraController().beginSession(first, anchor(640, 360));
            AriaClientKeybinds.openDialogueScreen();
            assertSame(first, mc.screen);
            assertTrue(UxClientHooks.getCameraController().isActive());

            // 2. AriaClientKeybinds.openDialogueScreen() -> KEYBOARD and clears any stale camera session.
            mc.screen = null;
            AriaClientKeybinds.openDialogueScreen();
            assertInstanceOf(AriaDialogueScreen.class, mc.screen);
            assertEquals(DialogueOpenOrigin.KEYBOARD, ((AriaDialogueScreen) mc.screen).getOpenOrigin());
            assertFalse(UxClientHooks.getCameraController().isActive());

            // 3. UxClientHooks.openDialogueScreen() off client thread degrades to KEYBOARD via mc.execute.
            mc.screen = null;
            mc.sameThread = false;
            UxClientHooks.openDialogueScreen();
            assertNull(mc.screen, "Off-thread call must not open screen synchronously");
            assertEquals(1, mc.queuedTasks.size());
            mc.sameThread = true;
            mc.queuedTasks.remove(0).run();
            assertInstanceOf(AriaDialogueScreen.class, mc.screen);
            assertEquals(DialogueOpenOrigin.KEYBOARD, ((AriaDialogueScreen) mc.screen).getOpenOrigin());
            assertFalse(UxClientHooks.getCameraController().isActive());

            // 4. UxClientHooks.onClientTick skips scanning entitiesForRendering() when idle.
            mc.screen = null;
            level.entityScanCount = 0;
            UxClientHooks.onClientTick(null);
            assertEquals(0, level.entityScanCount, "Idle client tick must not scan entitiesForRendering()");

            mc.screen = first;
            UxClientHooks.onClientTick(null);
            assertEquals(1, level.entityScanCount, "Open dialogue screen should refresh companion snapshot");
        } finally {
            setMinecraftInstance(this.originalMinecraft);
        }

        // Bytecode and source wiring checks.
        List<String> uxRefs = extractMemberRefs(
                Files.readAllBytes(resolveMainClassesRoot().resolve("client/dialogue/UxClientHooks.class")));
        assertTrue(uxRefs.contains(
                "com/aria/companion/client/dialogue/AriaClientKeybinds.openDialogueScreenFromInteraction:()V"));
        assertFalse(uxRefs.contains(
                "com/aria/companion/client/dialogue/AriaClientKeybinds.openDialogueScreen:()V"));

        Path mainRoot = resolveMainJavaRoot();
        String clientModCode = stripJavaComments(
                Files.readString(mainRoot.resolve("AriaClientMod.java"), StandardCharsets.UTF_8));
        assertTrue(clientModCode.contains(
                "McRegistrationHooks.setDialogueOpenHandler(UxClientHooks::openDialogueScreen)"));

        List<String> handlerCallers = new ArrayList<>();
        List<String> interactListeners = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(mainRoot)) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
                String rel = mainRoot.relativize(file).toString().replace('\\', '/');
                String code = stripJavaComments(Files.readString(file, StandardCharsets.UTF_8));
                if (code.contains("setDialogueOpenHandler(") && !rel.equals("game/McRegistrationHooks.java")) {
                    handlerCallers.add(rel);
                }
                if ((rel.startsWith("client/") || rel.equals("AriaClientMod.java"))
                        && (code.contains("PlayerInteractEvent")
                                || code.matches("(?s).*\\bEntityInteract(Specific)?\\b.*"))) {
                    interactListeners.add(rel);
                }
            }
        }
        assertEquals(List.of("AriaClientMod.java"), handlerCallers, "Only AriaClientMod may bind dialogueOpenHandler");
        assertTrue(interactListeners.isEmpty(), "Unexpected second interaction listener: " + interactListeners);
    }

    @Test
    void ownershipAndInteractionTargetEligibilityEnforceEveryGate() {
        assertTrue(CompanionClientSync.isOwnedBy(Optional.of(OWNER_UUID), OWNER_UUID));
        assertFalse(CompanionClientSync.isOwnedBy(null, OWNER_UUID));
        assertFalse(CompanionClientSync.isOwnedBy(Optional.empty(), OWNER_UUID));
        assertFalse(CompanionClientSync.isOwnedBy(Optional.of(OWNER_UUID), null));
        assertFalse(CompanionClientSync.isOwnedBy(Optional.of(OTHER_UUID), OWNER_UUID));

        // Positive cases including exact distance boundaries.
        assertTrue(eligible(true, true, false, true, false, true, Optional.of(OWNER_UUID), OWNER_UUID, 2.5, 3.0));
        assertTrue(eligible(true, true, false, true, false, true, Optional.of(OWNER_UUID), OWNER_UUID, 1.0, 3.0));
        assertTrue(eligible(true, true, false, true, false, true, Optional.of(OWNER_UUID), OWNER_UUID, 4.0, 3.0));
        assertTrue(eligible(true, true, false, true, false, true, Optional.of(OWNER_UUID), OWNER_UUID, 6.0, 10.0));

        // Every negative control.
        assertFalse(eligible(false, true, false, true, false, true, Optional.of(OWNER_UUID), OWNER_UUID, 2.5, 3.0));
        assertFalse(eligible(true, false, false, true, false, true, Optional.of(OWNER_UUID), OWNER_UUID, 2.5, 3.0));
        assertFalse(eligible(true, true, true, true, false, true, Optional.of(OWNER_UUID), OWNER_UUID, 2.5, 3.0));
        assertFalse(eligible(true, true, false, false, false, true, Optional.of(OWNER_UUID), OWNER_UUID, 2.5, 3.0));
        assertFalse(eligible(true, true, false, true, true, true, Optional.of(OWNER_UUID), OWNER_UUID, 2.5, 3.0));
        assertFalse(eligible(true, true, false, true, false, false, Optional.of(OWNER_UUID), OWNER_UUID, 2.5, 3.0));
        assertFalse(eligible(true, true, false, true, false, true, Optional.empty(), OWNER_UUID, 2.5, 3.0));
        assertFalse(eligible(true, true, false, true, false, true, null, OWNER_UUID, 2.5, 3.0));
        assertFalse(eligible(true, true, false, true, false, true, Optional.of(OTHER_UUID), OWNER_UUID, 2.5, 3.0));
        assertFalse(eligible(true, true, false, true, false, true, Optional.of(OWNER_UUID), null, 2.5, 3.0));
        assertFalse(eligible(true, true, false, true, false, true, Optional.of(OWNER_UUID), OWNER_UUID, 0.999, 3.0));
        assertFalse(eligible(true, true, false, true, false, true, Optional.of(OWNER_UUID), OWNER_UUID, -1.0, 3.0));
        assertFalse(eligible(true, true, false, true, false, true, Optional.of(OWNER_UUID), OWNER_UUID, 4.001, 3.0));
        assertFalse(eligible(true, true, false, true, false, true, Optional.of(OWNER_UUID), OWNER_UUID, 6.001, 10.0));
        assertFalse(eligible(true, true, false, true, false, true, Optional.of(OWNER_UUID), OWNER_UUID, 2.5, 0.0));
        assertFalse(eligible(true, true, false, true, false, true, Optional.of(OWNER_UUID), OWNER_UUID, 2.5, -2.0));
        for (double bad : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertFalse(eligible(true, true, false, true, false, true, Optional.of(OWNER_UUID), OWNER_UUID, bad, 3.0));
            assertFalse(eligible(true, true, false, true, false, true, Optional.of(OWNER_UUID), OWNER_UUID, 2.5, bad));
        }

        assertNull(CompanionClientSync.resolveInteractedOwnedCompanion(null));
        assertNull(CompanionClientSync.findOwnedCompanion(null));
    }

    @Test
    void computeFramingMatchesMinecraft1211YawPitchSignsWrapAndClamps() {
        TestCamera probe = new TestCamera();

        // Companion straight ahead at 0°, 90°, -90°, 180°, -180° -> positive deltaYaw placing companion on LEFT.
        float[] headings = {0.0F, 90.0F, -90.0F, 180.0F, -180.0F};
        for (float yaw : headings) {
            double rad = Math.toRadians(yaw);
            double dx = -Math.sin(rad) * 3.0;
            double dz = Math.cos(rad) * 3.0;
            FramingAngles angles = DialogueCameraController.computeFraming(
                    FramingBuilder.valid().withTarget(dx, 0.0, dz).withBase(yaw, 0.0F).build());
            assertTrue(angles.framed(), "Expected framed at yaw=" + yaw);
            assertTrue(angles.deltaYaw() > 0.0F, "Expected positive deltaYaw at yaw=" + yaw);
            assertTrue(angles.deltaYaw() <= DialogueCameraController.MAX_LEFT_BIAS_DEG + 1e-5F);
            assertEquals(0.0F, angles.deltaPitch(), 1e-5F);
            assertEquals(yaw + angles.deltaYaw(), angles.yaw(), 1e-4F);

            probe.applyRotation(angles.yaw(), angles.pitch());
            Vector3f toTarget = new Vector3f((float) dx, 0.0F, (float) dz).normalize();
            assertTrue(toTarget.dot(probe.getLeftVector()) > 0.1F, "Companion must project to LEFT at yaw=" + yaw);
            assertTrue(toTarget.dot(probe.getLookVector()) > 0.8F, "Companion must remain in front at yaw=" + yaw);
        }

        // Exact ±180° wrap boundary using a narrow FOV so leftBias is strictly below MAX_LEFT_BIAS_DEG.
        FramingAngles straightRef = DialogueCameraController.computeFraming(
                FramingBuilder.valid().withFov(50.0).withTarget(0.0, 0.0, 3.0).withBase(0.0F, 0.0F).build());
        float expectedBias = straightRef.deltaYaw();
        assertTrue(expectedBias > 0.0F && expectedBias < DialogueCameraController.MAX_LEFT_BIAS_DEG);

        // baseYaw = +179°, companion at -179° (2° to the right across the ±180° seam).
        double radNeg179 = Math.toRadians(-179.0);
        FramingAngles wrapPos = DialogueCameraController.computeFraming(FramingBuilder.valid()
                .withFov(50.0)
                .withTarget(-Math.sin(radNeg179) * 3.0, 0.0, Math.cos(radNeg179) * 3.0)
                .withBase(179.0F, 0.0F)
                .build());
        assertTrue(wrapPos.framed());
        assertEquals(expectedBias + 2.0F, wrapPos.deltaYaw(), 1e-3F);

        // baseYaw = -179°, companion at +179° (2° to the left across the ±180° seam).
        double radPos179 = Math.toRadians(179.0);
        FramingAngles wrapNeg = DialogueCameraController.computeFraming(FramingBuilder.valid()
                .withFov(50.0)
                .withTarget(-Math.sin(radPos179) * 3.0, 0.0, Math.cos(radPos179) * 3.0)
                .withBase(-179.0F, 0.0F)
                .build());
        assertTrue(wrapNeg.framed());
        assertEquals(expectedBias - 2.0F, wrapNeg.deltaYaw(), 1e-3F);

        // Pitch sign: companion above -> negative deltaPitch (look up); below -> positive deltaPitch (look down).
        FramingAngles above = DialogueCameraController.computeFraming(
                FramingBuilder.valid().withTarget(0.0, 0.3, 3.0).withBase(0.0F, 0.0F).build());
        assertTrue(above.framed());
        assertTrue(above.deltaPitch() < 0.0F, "Companion above must yield negative deltaPitch");
        probe.applyRotation(above.yaw(), above.pitch());
        assertTrue(probe.getLookVector().y() > 0.0F);

        FramingAngles below = DialogueCameraController.computeFraming(
                FramingBuilder.valid().withTarget(0.0, -0.3, 3.0).withBase(0.0F, 0.0F).build());
        assertTrue(below.framed());
        assertTrue(below.deltaPitch() > 0.0F, "Companion below must yield positive deltaPitch");
        probe.applyRotation(below.yaw(), below.pitch());
        assertTrue(probe.getLookVector().y() < 0.0F);

        // Clamping: MAX_LEFT_BIAS_DEG, ±MAX_YAW_DELTA_DEG, ±MAX_PITCH_DELTA_DEG.
        FramingAngles biasClamped = DialogueCameraController.computeFraming(
                FramingBuilder.valid().withScreen(1280, 720, 512).withFov(110.0).build());
        assertTrue(biasClamped.framed());
        assertEquals(DialogueCameraController.MAX_LEFT_BIAS_DEG, biasClamped.deltaYaw(), 1e-5F);

        double radRight40 = Math.toRadians(40.0);
        FramingAngles yawPosClamped = DialogueCameraController.computeFraming(FramingBuilder.valid()
                .withTarget(-Math.sin(radRight40) * 3.0, 0.0, Math.cos(radRight40) * 3.0)
                .build());
        assertTrue(yawPosClamped.framed());
        assertEquals(DialogueCameraController.MAX_YAW_DELTA_DEG, yawPosClamped.deltaYaw(), 1e-5F);

        double radLeft60 = Math.toRadians(-60.0);
        FramingAngles yawNegClamped = DialogueCameraController.computeFraming(FramingBuilder.valid()
                .withTarget(-Math.sin(radLeft60) * 3.0, 0.0, Math.cos(radLeft60) * 3.0)
                .build());
        assertTrue(yawNegClamped.framed());
        assertEquals(-DialogueCameraController.MAX_YAW_DELTA_DEG, yawNegClamped.deltaYaw(), 1e-5F);

        FramingAngles pitchUpClamped = DialogueCameraController.computeFraming(
                FramingBuilder.valid().withTarget(0.0, 1.5, 3.0).build());
        assertTrue(pitchUpClamped.framed());
        assertEquals(-DialogueCameraController.MAX_PITCH_DELTA_DEG, pitchUpClamped.deltaPitch(), 1e-5F);

        FramingAngles pitchDownClamped = DialogueCameraController.computeFraming(
                FramingBuilder.valid().withTarget(0.0, -1.5, 3.0).build());
        assertTrue(pitchDownClamped.framed());
        assertEquals(DialogueCameraController.MAX_PITCH_DELTA_DEG, pitchDownClamped.deltaPitch(), 1e-5F);

        // FOV clamping at [30, 110] while still accepting (0, 179).
        FramingAngles fov10 = DialogueCameraController.computeFraming(FramingBuilder.valid().withFov(10.0).build());
        FramingAngles fov30 = DialogueCameraController.computeFraming(FramingBuilder.valid().withFov(30.0).build());
        assertEquals(fov30.deltaYaw(), fov10.deltaYaw(), 1e-5F);
        FramingAngles fov110 = DialogueCameraController.computeFraming(
                FramingBuilder.valid().withScreen(1280, 720, 1100).withFov(110.0).build());
        FramingAngles fov150 = DialogueCameraController.computeFraming(
                FramingBuilder.valid().withScreen(1280, 720, 1100).withFov(150.0).build());
        assertEquals(fov110.deltaYaw(), fov150.deltaYaw(), 1e-5F);

        // Real DialogueSplitLayout viewport widths at 320x240, 480x270, 640x360, 1280x720.
        for (int[] size : new int[][] {{320, 240}, {480, 270}, {640, 360}, {1280, 720}}) {
            DialogueSplitLayout layout = DialogueSplitLayout.compute(size[0], size[1], true);
            FramingAngles res = DialogueCameraController.computeFraming(FramingBuilder.valid()
                    .withScreen(size[0], size[1], layout.worldViewport().width())
                    .build());
            assertTrue(res.framed(), "Expected framing at " + size[0] + "x" + size[1]);
            assertTrue(res.deltaYaw() > 0.0F && res.deltaYaw() <= DialogueCameraController.MAX_LEFT_BIAS_DEG);
        }

        // Exact boundary acceptances: |basePitch| == 70, |yawOffset| == 65, dist == 1.0, dist == 6.0.
        double dy70 = Math.tan(Math.toRadians(60.0)) * 1.5;
        assertTrue(DialogueCameraController.computeFraming(
                        FramingBuilder.valid().withTarget(0.0, dy70, 1.5).withBase(0.0F, -70.0F).build())
                .framed());
        assertTrue(DialogueCameraController.computeFraming(
                        FramingBuilder.valid().withTarget(0.0, 0.0, 1.0).build())
                .framed());
        assertTrue(DialogueCameraController.computeFraming(
                        FramingBuilder.valid().withTarget(0.0, 0.0, 6.0).build())
                .framed());
    }

    @Test
    void computeFramingRejectsEveryNegativeControlGate() {
        assertEquals(FramingAngles.unchanged(0.0F, 0.0F), DialogueCameraController.computeFraming(null));

        List<NamedMutation> gates = List.of(
                new NamedMutation("inactive", b -> b.sessionActive = false),
                new NamedMutation("keyboard origin", b -> b.origin = DialogueOpenOrigin.KEYBOARD),
                new NamedMutation("null origin", b -> b.origin = null),
                new NamedMutation("screen mismatch", b -> b.screenMatches = false),
                new NamedMutation("third-person", b -> b.firstPerson = false),
                new NamedMutation("camera != player", b -> b.cameraIsPlayer = false),
                new NamedMutation("dead player", b -> b.playerAlive = false),
                new NamedMutation("spectator", b -> b.playerSpectator = true),
                new NamedMutation("passenger", b -> b.playerPassenger = true),
                new NamedMutation("sleeping", b -> b.playerSleeping = true),
                new NamedMutation("absent companion", b -> b.companionPresent = false),
                new NamedMutation("dead companion", b -> b.companionAlive = false),
                new NamedMutation("busy companion", b -> b.companionBusyInCombat = true),
                new NamedMutation("diff level", b -> b.sameLevel = false),
                new NamedMutation("diff dimension", b -> b.sameDimension = false),
                new NamedMutation("non-owner", b -> b.ownerMatches = false),
                new NamedMutation("diff UUID", b -> b.sameCompanionUuid = false),
                new NamedMutation("diff characterId", b -> b.sameCharacterId = false),
                new NamedMutation("occluded", b -> b.hasLineOfSight = false),
                new NamedMutation("too close", b -> b.withTarget(0.0, 0.0, 0.99)),
                new NamedMutation("too far", b -> b.withTarget(0.0, 0.0, 6.01)),
                // dist = hypot(0.5, 1.0) = 1.118 >= 1.0, pitchToTarget = -63.4° (within 45° of -60°), horizDist = 0.5 < 0.75.
                new NamedMutation("low horizDist", b -> b.withTarget(0.0, 1.0, 0.5).withBase(0.0F, -60.0F)),
                new NamedMutation("basePitch > 70", b -> b.withTarget(0.0, -2.0, 1.0).withBase(0.0F, 70.1F)),
                new NamedMutation("basePitch < -70", b -> b.withTarget(0.0, 2.0, 1.0).withBase(0.0F, -70.1F)),
                new NamedMutation("off-angle yaw +", b -> b.withBase(65.5F, 0.0F)),
                new NamedMutation("off-angle yaw -", b -> b.withBase(-65.5F, 0.0F)),
                new NamedMutation("off-angle pitch +", b -> b.withBase(0.0F, 45.5F)),
                new NamedMutation("off-angle pitch -", b -> b.withBase(0.0F, -45.5F)),
                new NamedMutation("fov 0", b -> b.fovDegrees = 0.0),
                new NamedMutation("fov negative", b -> b.fovDegrees = -15.0),
                new NamedMutation("fov 179", b -> b.fovDegrees = 179.0),
                new NamedMutation("fov 220", b -> b.fovDegrees = 220.0),
                new NamedMutation("screenWidth 0", b -> b.screenWidth = 0),
                new NamedMutation("screenHeight 0", b -> b.screenHeight = 0),
                new NamedMutation("viewport < 80", b -> b.worldViewportWidth = 79),
                new NamedMutation("viewport == width", b -> b.worldViewportWidth = b.screenWidth),
                new NamedMutation("viewport > width", b -> b.worldViewportWidth = b.screenWidth + 1),
                new NamedMutation("dx overflow", b -> {
                    b.eyeX = -Double.MAX_VALUE;
                    b.targetX = Double.MAX_VALUE;
                }));

        for (NamedMutation gate : gates) {
            FramingBuilder builder = FramingBuilder.valid();
            gate.mutate().accept(builder);
            FramingInput input = builder.build();
            FramingAngles out = DialogueCameraController.computeFraming(input);
            assertFalse(out.framed(), "Gate should reject: " + gate.name());
            assertEquals(input.baseYaw(), out.yaw(), gate.name());
            assertEquals(input.basePitch(), out.pitch(), gate.name());
            assertEquals(0.0F, out.deltaYaw(), gate.name());
            assertEquals(0.0F, out.deltaPitch(), gate.name());
        }

        for (double bad : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            List<Consumer<FramingBuilder>> doubleFields = List.of(
                    b -> b.eyeX = bad,
                    b -> b.eyeY = bad,
                    b -> b.eyeZ = bad,
                    b -> b.targetX = bad,
                    b -> b.targetY = bad,
                    b -> b.targetZ = bad,
                    b -> b.fovDegrees = bad);
            for (Consumer<FramingBuilder> setter : doubleFields) {
                FramingBuilder b = FramingBuilder.valid();
                setter.accept(b);
                assertFalse(DialogueCameraController.computeFraming(b.build()).framed());
            }
            float badF = (float) bad;
            assertFalse(DialogueCameraController.computeFraming(
                            FramingBuilder.valid().withBase(badF, 0.0F).build())
                    .framed());
            assertFalse(DialogueCameraController.computeFraming(
                            FramingBuilder.valid().withBase(0.0F, badF).build())
                    .framed());
        }
    }

    @Test
    void cameraSessionRestoresAcrossAllTenTriggersAndNeverMutatesPlayerOrOptions() throws Exception {
        Font font = createHeadlessFont();
        DialogueCameraController camera = new DialogueCameraController();
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(DEFAULT_SESSION);
        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);
        AtomicInteger settingsOpened = new AtomicInteger();

        AriaDialogueScreen screen = new AriaDialogueScreen(
                state,
                port,
                DialogueOpenOrigin.IN_PERSON,
                () -> null,
                () -> presentSnapshot("aria", "Aria"),
                s -> settingsOpened.incrementAndGet(),
                camera);
        initScreen(screen, font, 640, 360);

        // Unrelated screen token is ignored by onScreenClosed, onScreenResized, onSettingsOpened.
        Object unrelated = new Object();
        camera.beginSession(screen, anchor(640, 360));
        camera.onScreenClosed(unrelated);
        camera.onScreenResized(unrelated, 320, 240);
        camera.onSettingsOpened(unrelated);
        assertTrue(camera.isActive(), "Unrelated screen token must not clear active session");

        // 1. Esc.
        assertTrue(screen.keyPressed(InputConstants.KEY_ESCAPE, 0, 0));
        assertFalse(camera.isActive(), "Esc must clear camera session");

        // 2. Close (button + removed).
        initScreen(screen, font, 640, 360);
        camera.beginSession(screen, anchor(640, 360));
        findCloseButton(screen).onPress();
        assertFalse(camera.isActive(), "Close button must clear camera session");

        // 3. Cancel.
        initScreen(screen, font, 640, 360);
        findSingleEditBox(screen).setValue("取消测试");
        assertTrue(screen.keyPressed(InputConstants.KEY_RETURN, 0, 0));
        camera.beginSession(screen, anchor(640, 360));
        findButtonByKey(screen, "screen.aria.dialogue.cancel").onPress();
        assertFalse(camera.isActive(), "Cancel must clear camera session");

        // 4. Settings open and roundtrip (stays cleared on return).
        camera.beginSession(screen, anchor(640, 360));
        findButtonByKey(screen, "screen.aria.dialogue.settings").onPress();
        assertEquals(1, settingsOpened.get());
        assertFalse(camera.isActive(), "Opening settings must clear camera session");
        screen.removed();
        initScreen(screen, font, 640, 360);
        assertFalse(camera.isActive(), "Returning from settings must leave camera cleared");

        // Also verify UxClientHooks.openSettingsScreen clears the shared camera controller.
        UxClientHooks.getCameraController().beginSession(screen, anchor(640, 360));
        UxClientHooks.openSettingsScreen(screen);
        assertFalse(UxClientHooks.getCameraController().isActive());

        // 5. Resize (unchanged stays active; width or height change clears).
        camera.beginSession(screen, anchor(640, 360));
        camera.onScreenResized(screen, 640, 360);
        assertTrue(camera.isActive(), "Unchanged resize must preserve camera session");
        camera.onScreenResized(screen, 641, 360);
        assertFalse(camera.isActive(), "Width change must clear camera session");
        camera.beginSession(screen, anchor(640, 360));
        camera.onScreenResized(screen, 640, 361);
        assertFalse(camera.isActive(), "Height change must clear camera session");

        // 6. Character switch (with case-normalized anchor positive check) and UUID change.
        camera.beginSession(screen, new SessionAnchor(OWNER_UUID, COMPANION_UUID, " ARIA ", OVERWORLD, 640, 360));
        assertEquals("aria", camera.getActiveAnchor().characterId());
        camera.validateState(screen, true, OWNER_UUID, OVERWORLD, presentSnapshot("aria", "Aria"));
        assertTrue(camera.isActive());
        camera.validateState(screen, true, OWNER_UUID, OVERWORLD, presentSnapshot("ember", "Ember"));
        assertFalse(camera.isActive(), "Character switch must clear camera session");

        camera.beginSession(screen, anchor(640, 360));
        CompanionHudSnapshot diffUuid = new CompanionHudSnapshot(
                true, OTHER_COMPANION_UUID, "aria", "Aria", 40.0F, 40.0F, "follow", "calm", false);
        camera.validateState(screen, true, OWNER_UUID, OVERWORLD, diffUuid);
        assertFalse(camera.isActive(), "Companion UUID change must clear camera session");

        // 7. World unload (client-side).
        UxClientHooks.getCameraController().beginSession(screen, anchor(640, 360));
        UxClientHooks.onLevelUnload(new LevelEvent.Unload(levelAccessorProxy(true)));
        assertFalse(UxClientHooks.getCameraController().isActive(), "Client world unload must clear camera session");

        // 8. Dimension change.
        camera.beginSession(screen, anchor(640, 360));
        camera.validateState(screen, true, OWNER_UUID, NETHER, presentSnapshot("aria", "Aria"));
        assertFalse(camera.isActive(), "Dimension change must clear camera session");

        // 9. Death (player and companion).
        camera.beginSession(screen, anchor(640, 360));
        camera.validateState(screen, false, OWNER_UUID, OVERWORLD, presentSnapshot("aria", "Aria"));
        assertFalse(camera.isActive(), "Player death must clear camera session");

        camera.beginSession(screen, anchor(640, 360));
        camera.validateState(screen, true, OWNER_UUID, OVERWORLD, CompanionHudSnapshot.absent("aria", "Aria"));
        assertFalse(camera.isActive(), "Companion death/absence must clear camera session");

        // 10. Disconnect / logout.
        UxClientHooks.getCameraController().beginSession(screen, anchor(640, 360));
        UxClientHooks.onClientLoggingOut(null);
        assertFalse(UxClientHooks.getCameraController().isActive(), "Logout must clear camera session");

        // Invalid beginSession / beginInPersonIfEligible clears existing session and stays inactive.
        camera.beginSession(screen, anchor(640, 360));
        camera.beginSession(screen, new SessionAnchor(OWNER_UUID, COMPANION_UUID, "  ", OVERWORLD, 640, 360));
        assertFalse(camera.isActive());
        camera.beginSession(screen, anchor(640, 360));
        camera.beginInPersonIfEligible(null, screen, null);
        assertFalse(camera.isActive());

        // onComputeCameraAngles leaves yaw/pitch/roll untouched when inactive or mc == null.
        assertNull(Minecraft.getInstance());
        ViewportEvent.ComputeCameraAngles event = allocateWithoutConstructor(ViewportEvent.ComputeCameraAngles.class);
        event.setYaw(12.5F);
        event.setPitch(-7.25F);
        event.setRoll(3.0F);
        camera.onComputeCameraAngles(null);
        camera.onComputeCameraAngles(event);
        assertEquals(12.5F, event.getYaw());
        assertEquals(-7.25F, event.getPitch());
        assertEquals(3.0F, event.getRoll());

        camera.beginSession(screen, anchor(640, 360));
        camera.onComputeCameraAngles(event);
        assertEquals(12.5F, event.getYaw());
        assertEquals(-7.25F, event.getPitch());
        assertEquals(3.0F, event.getRoll());

        // Source and bytecode safety audit on DialogueCameraController.
        String src = stripJavaComments(Files.readString(
                resolveMainJavaRoot().resolve("client/dialogue/DialogueCameraController.java"),
                StandardCharsets.UTF_8));
        for (String forbidden : List.of(
                "setYRot", "setXRot", "setYHeadRot", "setYBodyRot", "setRoll", "setRot(",
                "setCameraType", "camera.getPosition", "mainCamera.getPosition", "fovOption.set", "options.save")) {
            assertFalse(src.contains(forbidden), "DialogueCameraController source must not contain " + forbidden);
        }

        List<String> refs = extractMemberRefs(Files.readAllBytes(
                resolveMainClassesRoot().resolve("client/dialogue/DialogueCameraController.class")));
        for (String forbiddenRef : List.of(
                ".setYRot:",
                ".setXRot:",
                ".setYHeadRot:",
                ".setYBodyRot:",
                ".setRoll:",
                ".setRot:",
                ".turn:",
                "net/minecraft/client/Camera.getPosition:",
                "net/minecraft/client/OptionInstance.set:",
                "net/minecraft/client/Options.setCameraType:",
                "net/minecraft/client/Options.save:",
                "ComputeFov")) {
            assertFalse(
                    refs.stream().anyMatch(r -> r.contains(forbiddenRef)),
                    "DialogueCameraController bytecode must not reference " + forbiddenRef);
        }
        for (String ref : refs) {
            if (ref.startsWith("net/minecraft/client/Options.")) {
                assertTrue(
                        ref.equals("net/minecraft/client/Options.getCameraType:()Lnet/minecraft/client/CameraType;")
                                || ref.equals("net/minecraft/client/Options.fov:()Lnet/minecraft/client/OptionInstance;"),
                        "Unexpected Options member access: " + ref);
            }
            if (ref.startsWith("net/minecraft/client/OptionInstance.")) {
                assertEquals(
                        "net/minecraft/client/OptionInstance.get:()Ljava/lang/Object;",
                        ref,
                        "Unexpected OptionInstance member access: " + ref);
            }
        }
        assertTrue(
                refs.contains("net/minecraft/client/player/LocalPlayer.getEyePosition:(F)Lnet/minecraft/world/phys/Vec3;"),
                "Must sample player.getEyePosition(partialTick)");
    }

    @Test
    void thinkingPoseActivatesOnlyForExplicitQuestionsAndClearsOnEveryTerminalPath() throws Exception {
        DialogueViewState state = new DialogueViewState();
        state.onSessionChanged(DEFAULT_SESSION);
        state.onConnectionStateChanged(ConnectionState.CONNECTED_LIVE, "");
        CompanionClientSync sync = new CompanionClientSync();
        AtomicReference<CompanionHudSnapshot> snapRef = new AtomicReference<>(presentSnapshot("aria", "Aria"));
        state.setPendingStateListener(() -> sync.updateThinking(
                state.isExplicitQuestionPending(), state.getActiveRequestId(), true, snapRef.get()));

        FakeActionPort port = new FakeActionPort(ConnectionState.CONNECTED_LIVE, DEFAULT_SESSION);

        // Negative: unsolicited ambient pending.
        state.onPendingChanged(true, "ambient-1");
        assertTrue(state.isPending());
        assertFalse(state.isExplicitQuestionPending());
        assertFalse(sync.isThinkingActive());
        assertFalse(CompanionClientPoseState.isClientThinking());
        state.onPendingChanged(false, "ambient-1");

        // Negative: local controls (FOLLOW, STAY, direct command, mute).
        assertTrue(state.issueLocalControl(port, AllowedActionType.FOLLOW));
        assertTrue(state.issueLocalControl(port, AllowedActionType.STAY));
        state.setDraftInput("跟我来");
        assertEquals(DialogueViewState.SubmitOutcome.LOCAL_CONTROL_HANDLED, state.submitDraft(port, false));
        state.toggleSilentMode(port);
        assertFalse(state.isExplicitQuestionPending());
        assertFalse(sync.isThinkingActive());
        assertFalse(CompanionClientPoseState.isClientThinking());

        // Negative: offline and failed sends.
        state.onConnectionStateChanged(ConnectionState.OFFLINE, "");
        state.setDraftInput("离线提问");
        assertEquals(DialogueViewState.SubmitOutcome.OFFLINE_DRAFT_PRESERVED, state.submitDraft(port, false));
        assertFalse(sync.isThinkingActive());

        state.onConnectionStateChanged(ConnectionState.CONNECTED_LIVE, "");
        port.sendHandler = (text, detail) -> "";
        assertEquals(DialogueViewState.SubmitOutcome.SEND_FAILED_DRAFT_PRESERVED, state.submitDraft(port, false));
        assertFalse(sync.isThinkingActive());
        port.sendHandler = (text, detail) -> {
            throw new RuntimeException("boom");
        };
        assertEquals(DialogueViewState.SubmitOutcome.SEND_FAILED_DRAFT_PRESERVED, state.submitDraft(port, false));
        assertFalse(sync.isThinkingActive());
        // Negative: synchronous terminal failure (matches AriaBridgeService RejectedExecutionException returning reqId).
        port.sendHandler = (text, detail) -> {
            state.onPendingChanged(true, "req-sync-fail");
            state.onPendingChanged(false, null);
            state.onError("req-sync-fail", "bridge_stopped", "Aria 服务桥已停止。");
            return "  req-sync-fail  ";
        };
        state.setDraftInput("同步失败提问");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, state.submitDraft(port, false));
        assertFalse(state.isPending(), "Synchronously terminated sendMessage must not leave pending stuck");
        assertFalse(state.isExplicitQuestionPending());
        assertFalse(sync.isThinkingActive());
        assertFalse(CompanionClientPoseState.isClientThinking());
        assertEquals("同步失败提问", state.getDraftInput());
        assertEquals("Aria 服务桥已停止。", state.getStatusNotice());
        port.sendHandler = null;

        // Negative: absent / dead / null-UUID companion.
        snapRef.set(CompanionHudSnapshot.absent("aria", "Aria"));
        state.setDraftInput("不在场提问");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, state.submitDraft(port, false));
        assertTrue(state.isExplicitQuestionPending());
        assertFalse(sync.isThinkingActive());
        assertFalse(CompanionClientPoseState.isClientThinking());
        sync.updateThinking(
                true,
                state.getActiveRequestId(),
                true,
                new CompanionHudSnapshot(true, null, "aria", "Aria", 20.0F, 40.0F, "idle", "calm", false));
        assertFalse(sync.isThinkingActive());
        state.cancelActiveRequest(port);

        // Positive: synchronous onPendingChanged(true, reqId) inside sendMessage (matches AriaBridgeService).
        snapRef.set(presentSnapshot("aria", "Aria"));
        port.sendHandler = (text, detail) -> {
            String id = "req-sync-1";
            state.onPendingChanged(true, id);
            return id;
        };
        state.setDraftInput("同步回调测试");
        assertEquals(DialogueViewState.SubmitOutcome.SENT, state.submitDraft(port, false));
        assertTrue(state.isExplicitQuestionPending());
        assertTrue(sync.isThinkingActive());
        assertEquals(COMPANION_UUID, sync.getThinkingCompanionUuid());
        assertTrue(CompanionClientPoseState.isClientThinking());
        port.sendHandler = null;

        // Unsolicited pending for a different ID clears explicit thinking.
        state.onPendingChanged(true, "ambient-2");
        assertFalse(state.isExplicitQuestionPending());
        assertFalse(sync.isThinkingActive());
        state.onPendingChanged(false, "ambient-2");

        // Terminal paths: reply ok, error, cancelled, silent.
        for (String status : List.of("ok", "error", "cancelled", "silent")) {
            String reqId = submitAndAssertThinking(state, port, sync, "问题-" + status);
            state.onReplyReceived(makeReply(DEFAULT_SESSION, reqId, status, "Aria", "回复", null, "live"));
            assertFalse(state.isPending(), status);
            assertFalse(state.isExplicitQuestionPending(), status);
            assertFalse(sync.isThinkingActive(), status);
            assertFalse(CompanionClientPoseState.isClientThinking(), status);
        }

        // Terminal path: onError (with companion_absent and stale reqId negative controls).
        String errReq = submitAndAssertThinking(state, port, sync, "错误测试");
        state.onError("", "companion_absent", "同伴不在附近");
        assertTrue(state.isPending(), "companion_absent must not clear active question");
        assertTrue(sync.isThinkingActive(), "companion_absent must not clear thinking");
        state.onError("stale-req", "timeout", "旧请求超时");
        assertTrue(state.isPending(), "stale reqId must not clear active question");
        assertTrue(sync.isThinkingActive(), "stale reqId must not clear thinking");
        state.onError(errReq, "timeout", "当前请求超时");
        assertFalse(state.isPending());
        assertFalse(sync.isThinkingActive());
        assertFalse(CompanionClientPoseState.isClientThinking());

        // Terminal path: onPendingChanged(false, ...) (stale ignored, matching & null clear).
        String pendReq = submitAndAssertThinking(state, port, sync, "挂起测试");
        state.onPendingChanged(false, "other-req");
        assertTrue(sync.isThinkingActive());
        state.onPendingChanged(false, pendReq);
        assertFalse(sync.isThinkingActive());

        submitAndAssertThinking(state, port, sync, "挂起空ID测试");
        state.onPendingChanged(false, null);
        assertFalse(sync.isThinkingActive());

        // Terminal path: cancelActiveRequest.
        submitAndAssertThinking(state, port, sync, "取消测试");
        assertTrue(state.cancelActiveRequest(port));
        assertFalse(sync.isThinkingActive());
        assertFalse(CompanionClientPoseState.isClientThinking());

        // Terminal path: chat closed mid-reply (pendingStateListener survives onClose, removed, setChangeListener(null)).
        Font font = createHeadlessFont();
        AriaDialogueScreen screen = new AriaDialogueScreen(
                state, port, DialogueOpenOrigin.KEYBOARD, () -> null, snapRef::get, s -> {}, null);
        initScreen(screen, font, 480, 270);
        String midReq = submitAndAssertThinking(state, port, sync, "中途关闭");
        screen.onClose();
        screen.removed();
        state.setChangeListener(null);
        assertTrue(sync.isThinkingActive(), "Thinking remains active while request is still in flight");
        state.onReplyReceived(makeReply(DEFAULT_SESSION, midReq, "ok", "Aria", "关闭后抵达的回复", null, "live"));
        assertFalse(sync.isThinkingActive(), "Reply after close must clear thinking via pendingStateListener");
        assertFalse(CompanionClientPoseState.isClientThinking());

        // Terminal path: onSessionChanged(newSession), onSessionChanged(null), and negative control after sessionEnded.
        submitAndAssertThinking(state, port, sync, "切换会话");
        state.onSessionChanged(new SessionContext("sess-w3-2", "save-w3-1", OWNER_UUID.toString()));
        assertFalse(sync.isThinkingActive());
        assertFalse(CompanionClientPoseState.isClientThinking());

        submitAndAssertThinking(state, port, sync, "会话结束");
        state.onSessionChanged(null);
        assertFalse(sync.isThinkingActive());
        assertFalse(CompanionClientPoseState.isClientThinking());
        state.onPendingChanged(true, "req-after-end");
        assertFalse(state.isPending(), "onPendingChanged(true) must be ignored after sessionEnded");
        assertFalse(state.isExplicitQuestionPending());
        assertFalse(sync.isThinkingActive());
        state.setDraftInput("结束后提问");
        assertEquals(DialogueViewState.SubmitOutcome.OFFLINE_DRAFT_PRESERVED, state.submitDraft(port, false));
        assertFalse(state.isPending());
        assertFalse(state.isExplicitQuestionPending());
        assertFalse(sync.isThinkingActive());

        // Per-request suppression: player death, companion absence/death, UUID change, character switch.
        CompanionHudSnapshot aliveAria = presentSnapshot("aria", "Aria");
        List<Consumer<String>> invalidations = List.of(
                req -> sync.updateThinking(true, req, false, aliveAria),
                req -> sync.updateThinking(true, req, true, CompanionHudSnapshot.absent("aria", "Aria")),
                req -> sync.updateThinking(
                        true,
                        req,
                        true,
                        new CompanionHudSnapshot(
                                true, OTHER_COMPANION_UUID, "aria", "Aria", 40.0F, 40.0F, "follow", "calm", false)),
                req -> sync.updateThinking(true, req, true, presentSnapshot("ember", "Ember")));
        int idx = 0;
        for (Consumer<String> invalidate : invalidations) {
            String req = "sup-req-" + idx++;
            sync.updateThinking(true, req, true, aliveAria);
            assertTrue(sync.isThinkingActive());
            invalidate.accept(req);
            assertFalse(sync.isThinkingActive());
            assertNull(sync.getThinkingCompanionUuid());
            assertFalse(CompanionClientPoseState.isClientThinking());
            // Same reqId must NOT flicker back.
            sync.updateThinking(true, req, true, aliveAria);
            assertFalse(sync.isThinkingActive(), "Suppressed request must not flicker back: " + req);
            // A fresh reqId works immediately.
            String fresh = req + "-fresh";
            sync.updateThinking(true, fresh, true, aliveAria);
            assertTrue(sync.isThinkingActive(), "Fresh request must activate thinking: " + fresh);
        }
    }

    @Test
    void renderScopingAndWorldLifecycleClearPoseStateAndIgnoreServerUnloads() throws Exception {
        List<Boolean> sinkWrites = new ArrayList<>();
        AtomicInteger clearCalls = new AtomicInteger();
        CompanionClientSync scoped = new CompanionClientSync(sinkWrites::add, clearCalls::incrementAndGet);

        // Inactive: owned target renders with false.
        scoped.beforeRenderCompanion(COMPANION_UUID, Optional.of(OWNER_UUID), OWNER_UUID, false);
        assertEquals(List.of(false), sinkWrites);
        sinkWrites.clear();

        // Active: scoped strictly to owned matching UUID.
        scoped.updateThinking(true, "req-1", true, presentSnapshot("aria", "Aria"));
        sinkWrites.clear();

        scoped.beforeRenderCompanion(COMPANION_UUID, Optional.of(OWNER_UUID), OWNER_UUID, false);
        scoped.afterRenderCompanion();
        assertEquals(List.of(true, true), sinkWrites);
        sinkWrites.clear();

        // Other-owner, unowned, null owner, different UUID -> false, then restored to true.
        scoped.beforeRenderCompanion(COMPANION_UUID, Optional.of(OTHER_UUID), OWNER_UUID, false);
        scoped.afterRenderCompanion();
        scoped.beforeRenderCompanion(COMPANION_UUID, Optional.empty(), OWNER_UUID, false);
        scoped.afterRenderCompanion();
        scoped.beforeRenderCompanion(COMPANION_UUID, null, OWNER_UUID, false);
        scoped.afterRenderCompanion();
        scoped.beforeRenderCompanion(OTHER_COMPANION_UUID, Optional.of(OWNER_UUID), OWNER_UUID, false);
        scoped.afterRenderCompanion();
        assertEquals(List.of(false, true, false, true, false, true, false, true), sinkWrites);
        sinkWrites.clear();

        // Canceled -> sink untouched.
        scoped.beforeRenderCompanion(COMPANION_UUID, Optional.of(OTHER_UUID), OWNER_UUID, true);
        assertTrue(sinkWrites.isEmpty(), "Canceled render must not touch thinking sink");

        // onRenderLivingPre / Post ignore null events, null entity, and non-companion LivingEntity.
        StubLocalPlayer nonCompanion = StubLocalPlayer.create(OWNER_UUID, null, true, false);
        scoped.onRenderLivingPre(null);
        scoped.onRenderLivingPost(null);
        scoped.onRenderLivingPre(new RenderLivingEvent.Pre<>(null, null, 0.0F, null, null, 0));
        scoped.onRenderLivingPost(new RenderLivingEvent.Post<>(null, null, 0.0F, null, null, 0));
        scoped.onRenderLivingPre(new RenderLivingEvent.Pre<>(nonCompanion, null, 0.0F, null, null, 0));
        scoped.onRenderLivingPost(new RenderLivingEvent.Post<>(nonCompanion, null, 0.0F, null, null, 0));
        assertTrue(sinkWrites.isEmpty(), "Non-companion RenderLivingEvent must be ignored");

        // Negative control: server-side LevelEvent.Unload MUST NOT clear camera or CompanionClientPoseState.
        Object token = new Object();
        seedSharedPoseAndCamera(token);
        UxClientHooks.onLevelUnload(new LevelEvent.Unload(levelAccessorProxy(false)));
        UxClientHooks.onLevelUnload(new LevelEvent.Unload(null));
        UxClientHooks.onLevelUnload(null);
        assertTrue(UxClientHooks.getCameraController().isActive(), "Server unload must not clear camera");
        assertTrue(UxClientHooks.getCompanionSync().isThinkingActive(), "Server unload must not clear thinking");
        assertTrue(CompanionClientPoseState.isClientThinking());
        assertNotNull(CompanionClientPoseState.getIfPresent(COMPANION_UUID));

        // Client-side LevelEvent.Unload clears camera, thinking, and pose memory, and suppresses active reqId.
        UxClientHooks.onLevelUnload(new LevelEvent.Unload(levelAccessorProxy(true)));
        assertFalse(UxClientHooks.getCameraController().isActive());
        assertPoseStateCleared();
        UxClientHooks.getCompanionSync().updateThinking(true, "req-shared", true, presentSnapshot("aria", "Aria"));
        assertFalse(UxClientHooks.getCompanionSync().isThinkingActive(), "World unload must suppress active reqId");

        // UxClientHooks.onClientLoggingOut clears pose state and resets suppression.
        UxClientHooks.getCameraController().beginSession(token, anchor(640, 360));
        seedPose(UxClientHooks.getCompanionSync(), "req-logout");
        UxClientHooks.onClientLoggingOut(null);
        assertFalse(UxClientHooks.getCameraController().isActive());
        assertPoseStateCleared();
        UxClientHooks.getCompanionSync().updateThinking(true, "req-logout", true, presentSnapshot("aria", "Aria"));
        assertTrue(UxClientHooks.getCompanionSync().isThinkingActive(), "Logout must not suppress active reqId");
        // Also verify logout clears a previously suppressed reqId from world unload.
        UxClientHooks.onLevelUnload(new LevelEvent.Unload(levelAccessorProxy(true)));
        UxClientHooks.getCompanionSync().updateThinking(true, "req-logout", true, presentSnapshot("aria", "Aria"));
        assertFalse(UxClientHooks.getCompanionSync().isThinkingActive());
        UxClientHooks.onClientLoggingOut(null);
        UxClientHooks.getCompanionSync().updateThinking(true, "req-logout", true, presentSnapshot("aria", "Aria"));
        assertTrue(UxClientHooks.getCompanionSync().isThinkingActive(), "Logout must clear suppressedRequestId");

        // observeWorld: initial & identical no-op; level swap, dimension swap, and null unload clear pose state.
        CompanionClientSync realSync = new CompanionClientSync();
        Object levelA = new Object();
        Object levelB = new Object();
        assertFalse(realSync.observeWorld(null, null));
        seedPose(realSync, "obs-1");
        assertFalse(realSync.observeWorld(levelA, OVERWORLD));
        assertFalse(realSync.observeWorld(levelA, OVERWORLD));
        assertNotNull(CompanionClientPoseState.getIfPresent(COMPANION_UUID));

        assertTrue(realSync.observeWorld(levelB, OVERWORLD), "Level swap must trigger unload");
        assertPoseStateCleared();

        seedPose(realSync, "obs-2");
        assertTrue(realSync.observeWorld(levelB, NETHER), "Dimension swap must trigger unload");
        assertPoseStateCleared();

        seedPose(realSync, "obs-3");
        assertTrue(realSync.observeWorld(null, null), "Transition to null level must trigger unload");
        assertPoseStateCleared();
        assertFalse(realSync.observeWorld(null, null));

        // onPlayerClone: same-dim alive is a no-op; dimension change and death clear pose state.
        seedPose(realSync, "clone-1");
        realSync.onPlayerClone(OVERWORLD, OVERWORLD, false);
        assertTrue(CompanionClientPoseState.isClientThinking(), "Same-dim alive clone must be a no-op");
        assertNotNull(CompanionClientPoseState.getIfPresent(COMPANION_UUID));

        realSync.onPlayerClone(OVERWORLD, NETHER, false);
        assertPoseStateCleared();

        seedPose(realSync, "clone-2");
        realSync.onPlayerClone(OVERWORLD, OVERWORLD, true);
        assertPoseStateCleared();

        // UxClientHooks.onClientPlayerClone with stubbed LocalPlayers.
        StubClientLevel ow = StubClientLevel.create(Level.OVERWORLD);
        StubClientLevel nether = StubClientLevel.create(Level.NETHER);
        seedSharedPoseAndCamera(token);
        UxClientHooks.onClientPlayerClone(new ClientPlayerNetworkEvent.Clone(
                null,
                StubLocalPlayer.create(OWNER_UUID, ow, true, false),
                StubLocalPlayer.create(OWNER_UUID, ow, true, false),
                null));
        assertNotNull(CompanionClientPoseState.getIfPresent(COMPANION_UUID), "Same-dim alive clone keeps pose memory");

        UxClientHooks.onClientPlayerClone(new ClientPlayerNetworkEvent.Clone(
                null,
                StubLocalPlayer.create(OWNER_UUID, ow, true, false),
                StubLocalPlayer.create(OWNER_UUID, nether, true, false),
                null));
        assertPoseStateCleared();
        assertFalse(UxClientHooks.getCameraController().isActive());
    }

    @Test
    @SuppressWarnings({"rawtypes", "unchecked"})
    void eventBusRegistrationAndRenderLivingListenersAreCompatible() {
        IEventBus modBus = BusBuilder.builder().markerType(IModBusEvent.class).build();
        IEventBus gameBus = BusBuilder.builder().classChecker(eventType -> {
            if (IModBusEvent.class.isAssignableFrom(eventType)) {
                throw new IllegalArgumentException("IModBusEvent not allowed on game bus: " + eventType);
            }
        }).build();

        CompanionClientSync sync = new CompanionClientSync();
        DialogueCameraController camera = new DialogueCameraController();
        AtomicInteger preCount = new AtomicInteger();
        AtomicInteger postCount = new AtomicInteger();

        assertDoesNotThrow(() -> {
            modBus.addListener(AriaClientKeybinds::onRegisterKeyMappings);
            gameBus.addListener(AriaClientKeybinds::onClientTick);
            gameBus.addListener(UxClientHooks::onClientTick);
            gameBus.addListener(UxClientHooks::onClientLoggingOut);
            gameBus.addListener(UxClientHooks::onClientPlayerClone);
            gameBus.addListener(UxClientHooks::onLevelUnload);
            gameBus.addListener(camera::onComputeCameraAngles);
            gameBus.addListener(
                    EventPriority.LOWEST,
                    false,
                    (Class<RenderLivingEvent.Pre>) (Class<?>) RenderLivingEvent.Pre.class,
                    event -> {
                        preCount.incrementAndGet();
                        sync.onRenderLivingPre(event);
                    });
            gameBus.addListener(
                    EventPriority.NORMAL,
                    false,
                    (Class<RenderLivingEvent.Post>) (Class<?>) RenderLivingEvent.Post.class,
                    event -> {
                        postCount.incrementAndGet();
                        sync.onRenderLivingPost(event);
                    });
        });

        gameBus.post(new RenderLivingEvent.Pre<>(null, null, 0.0F, null, null, 0));
        gameBus.post(new RenderLivingEvent.Post<>(null, null, 0.0F, null, null, 0));
        assertEquals(1, preCount.get());
        assertEquals(1, postCount.get());

        // Canceled Pre must not invoke our receiveCanceled=false listener.
        RenderLivingEvent.Pre<?, ?> canceled = new RenderLivingEvent.Pre<>(null, null, 0.0F, null, null, 0);
        canceled.setCanceled(true);
        gameBus.post(canceled);
        assertEquals(1, preCount.get());

        // Also verify UxClientHooks.registerClient itself (and idempotency on repeat call).
        IEventBus uxModBus = BusBuilder.builder().markerType(IModBusEvent.class).build();
        assertDoesNotThrow(() -> UxClientHooks.registerClient(uxModBus));
        assertDoesNotThrow(() -> UxClientHooks.registerClient(uxModBus));
    }

    // --- Helpers ---

    private static boolean eligible(
            boolean sameThread,
            boolean playerAlive,
            boolean playerSpectator,
            boolean targetAlive,
            boolean targetBusy,
            boolean sameLevel,
            Optional<UUID> owner,
            UUID localPlayer,
            double distance,
            double range) {
        return CompanionClientSync.isEligibleInteractionTarget(
                sameThread, playerAlive, playerSpectator, targetAlive, targetBusy, sameLevel,
                owner, localPlayer, distance, range);
    }

    private static SessionAnchor anchor(int w, int h) {
        return new SessionAnchor(OWNER_UUID, COMPANION_UUID, "aria", OVERWORLD, w, h);
    }

    private static String submitAndAssertThinking(
            DialogueViewState state, FakeActionPort port, CompanionClientSync sync, String text) {
        state.setDraftInput(text);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, state.submitDraft(port, false));
        String reqId = state.getActiveRequestId();
        assertNotNull(reqId);
        assertTrue(state.isExplicitQuestionPending());
        assertTrue(sync.isThinkingActive());
        assertTrue(CompanionClientPoseState.isClientThinking());
        return reqId;
    }

    private static void seedSharedPoseAndCamera(Object token) {
        UxClientHooks.getCameraController().beginSession(token, anchor(640, 360));
        seedPose(UxClientHooks.getCompanionSync(), "req-shared");
    }

    private static void seedPose(CompanionClientSync sync, String reqId) {
        CompanionClientPoseState.getOrCreate(COMPANION_UUID);
        sync.updateThinking(true, reqId, true, presentSnapshot("aria", "Aria"));
        assertTrue(CompanionClientPoseState.isClientThinking());
        assertNotNull(CompanionClientPoseState.getIfPresent(COMPANION_UUID));
    }

    private static void assertPoseStateCleared() {
        assertFalse(CompanionClientPoseState.isClientThinking(), "Expected isClientThinking() == false");
        assertNull(CompanionClientPoseState.getIfPresent(COMPANION_UUID), "Expected pose memory cleared");
        assertEquals(0, CompanionClientPoseState.trackedCount());
    }

    static LevelAccessor levelAccessorProxy(boolean clientSide) {
        return (LevelAccessor) Proxy.newProxyInstance(
                LevelAccessor.class.getClassLoader(),
                new Class<?>[] {LevelAccessor.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "isClientSide" -> clientSide;
                    case "toString" -> "LevelAccessorProxy(client=" + clientSide + ")";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                });
    }

    static void setMinecraftInstance(Minecraft mc) throws Exception {
        Field f = Minecraft.class.getDeclaredField("instance");
        f.setAccessible(true);
        f.set(null, mc);
    }

    private record NamedMutation(String name, Consumer<FramingBuilder> mutate) {}

    private static final class FramingBuilder {
        boolean sessionActive = true;
        DialogueOpenOrigin origin = DialogueOpenOrigin.IN_PERSON;
        boolean screenMatches = true;
        boolean firstPerson = true;
        boolean cameraIsPlayer = true;
        boolean playerAlive = true;
        boolean playerSpectator = false;
        boolean playerPassenger = false;
        boolean playerSleeping = false;
        boolean companionPresent = true;
        boolean companionAlive = true;
        boolean companionBusyInCombat = false;
        boolean sameLevel = true;
        boolean sameDimension = true;
        boolean ownerMatches = true;
        boolean sameCompanionUuid = true;
        boolean sameCharacterId = true;
        boolean hasLineOfSight = true;
        double eyeX = 0.0;
        double eyeY = 0.0;
        double eyeZ = 0.0;
        double targetX = 0.0;
        double targetY = 0.0;
        double targetZ = 3.0;
        float baseYaw = 0.0F;
        float basePitch = 0.0F;
        double fovDegrees = 70.0;
        int screenWidth = 640;
        int screenHeight = 360;
        int worldViewportWidth = 340;

        static FramingBuilder valid() {
            return new FramingBuilder();
        }

        FramingBuilder withTarget(double x, double y, double z) {
            this.targetX = x;
            this.targetY = y;
            this.targetZ = z;
            return this;
        }

        FramingBuilder withBase(float yaw, float pitch) {
            this.baseYaw = yaw;
            this.basePitch = pitch;
            return this;
        }

        FramingBuilder withFov(double fov) {
            this.fovDegrees = fov;
            return this;
        }

        FramingBuilder withScreen(int w, int h, int viewportW) {
            this.screenWidth = w;
            this.screenHeight = h;
            this.worldViewportWidth = viewportW;
            return this;
        }

        FramingInput build() {
            return new FramingInput(
                    sessionActive, origin, screenMatches, firstPerson, cameraIsPlayer,
                    playerAlive, playerSpectator, playerPassenger, playerSleeping,
                    companionPresent, companionAlive, companionBusyInCombat,
                    sameLevel, sameDimension, ownerMatches, sameCompanionUuid, sameCharacterId,
                    hasLineOfSight,
                    eyeX, eyeY, eyeZ, targetX, targetY, targetZ,
                    baseYaw, basePitch, fovDegrees,
                    screenWidth, screenHeight, worldViewportWidth);
        }
    }

    private static final class TestCamera extends Camera {
        void applyRotation(float yaw, float pitch) {
            this.setRotation(yaw, pitch, 0.0F);
        }
    }

    static final class StubMinecraft extends Minecraft {
        boolean sameThread;
        boolean cancelSetScreen;
        Consumer<Screen> setScreenHook;
        List<Runnable> queuedTasks;

        private StubMinecraft() {
            super(null);
        }

        static StubMinecraft create(LocalPlayer player, ClientLevel level) throws Exception {
            StubMinecraft mc = allocateWithoutConstructor(StubMinecraft.class);
            mc.sameThread = true;
            mc.cancelSetScreen = false;
            mc.queuedTasks = new ArrayList<>();
            mc.player = player;
            mc.level = level;
            return mc;
        }

        @Override
        public boolean isSameThread() {
            return this.sameThread;
        }

        @Override
        public void execute(Runnable task) {
            this.queuedTasks.add(task);
        }

        @Override
        public void setScreen(Screen guiScreen) {
            if (this.setScreenHook != null) {
                this.setScreenHook.accept(guiScreen);
            }
            if (!this.cancelSetScreen) {
                this.screen = guiScreen;
            }
        }
    }

    static class StubClientLevel extends ClientLevel {
        ResourceKey<Level> dim;
        int entityScanCount;
        List<Entity> entities;

        StubClientLevel() {
            super(null, null, null, null, 0, 0, null, null, false, 0L);
        }

        static StubClientLevel create(ResourceKey<Level> dim) throws Exception {
            StubClientLevel level = allocateWithoutConstructor(StubClientLevel.class);
            level.dim = dim;
            level.entityScanCount = 0;
            level.entities = List.of();
            return level;
        }

        @Override
        public ResourceKey<Level> dimension() {
            return this.dim;
        }

        @Override
        public Iterable<Entity> entitiesForRendering() {
            this.entityScanCount++;
            return this.entities != null ? this.entities : List.of();
        }
    }

    static final class StubLocalPlayer extends LocalPlayer {
        record DisplayedMessage(Component message, boolean actionBar) {}

        UUID stubUuid;
        Level stubLevel;
        boolean alive;
        boolean deadOrDying;
        boolean spectator;
        boolean descending;
        Entity rootVehicle;
        List<DisplayedMessage> displayedMessages;

        private StubLocalPlayer() {
            super(null, null, null, null, null, false, false);
        }

        static StubLocalPlayer create(UUID uuid, Level level, boolean alive, boolean deadOrDying) throws Exception {
            StubLocalPlayer p = allocateWithoutConstructor(StubLocalPlayer.class);
            p.stubUuid = uuid;
            p.stubLevel = level;
            p.alive = alive;
            p.deadOrDying = deadOrDying;
            p.displayedMessages = new ArrayList<>();
            return p;
        }

        @Override
        public UUID getUUID() {
            return this.stubUuid;
        }

        @Override
        public Level level() {
            return this.stubLevel;
        }

        @Override
        public boolean isAlive() {
            return this.alive;
        }

        @Override
        public boolean isDeadOrDying() {
            return this.deadOrDying;
        }

        @Override
        public boolean isSpectator() {
            return this.spectator;
        }

        @Override
        public boolean isDescending() {
            return this.descending;
        }

        @Override
        public ItemStack getMainHandItem() {
            return ItemStack.EMPTY;
        }

        @Override
        public Entity getRootVehicle() {
            return this.rootVehicle != null ? this.rootVehicle : this;
        }

        @Override
        public void displayClientMessage(Component message, boolean actionBar) {
            this.displayedMessages.add(new DisplayedMessage(message, actionBar));
        }
    }
}
