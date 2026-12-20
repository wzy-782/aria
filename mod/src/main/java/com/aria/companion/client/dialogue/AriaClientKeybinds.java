package com.aria.companion.client.dialogue;

import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.Locale;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;

/**
 * Client-only keybind registration and tick handling for Aria's private dialogue UI
 * and local companion summon/call control.
 */
@OnlyIn(Dist.CLIENT)
public final class AriaClientKeybinds {
    public static final String KEY_CATEGORY = "key.categories.aria";
    public static final String KEY_OPEN_DIALOGUE_NAME = "key.aria.open_dialogue";
    public static final String KEY_SUMMON_OR_CALL_NAME = "key.aria.summon_or_call";

    private static final String DEFAULT_OPEN_DIALOGUE_LABEL = "V";
    private static final String DEFAULT_SUMMON_LABEL = "G";
    private static final String KEY_KEYBOARD_PREFIX = "key.keyboard.";
    private static final String KEY_UNKNOWN_SUFFIX = "unknown";

    public static final KeyMapping OPEN_DIALOGUE_KEY = new KeyMapping(
            KEY_OPEN_DIALOGUE_NAME,
            KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM,
            InputConstants.KEY_V,
            KEY_CATEGORY);

    public static final KeyMapping SUMMON_OR_CALL_KEY = new KeyMapping(
            KEY_SUMMON_OR_CALL_NAME,
            KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM,
            InputConstants.KEY_G,
            KEY_CATEGORY);

    private AriaClientKeybinds() {}

    public static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        event.register(OPEN_DIALOGUE_KEY);
        event.register(SUMMON_OR_CALL_KEY);
    }

    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) {
            drainStaleClicks();
            return;
        }
        if (mc.screen != null) {
            return;
        }
        while (OPEN_DIALOGUE_KEY.consumeClick()) {
            openDialogueScreenOnClientThread(mc, DialogueOpenOrigin.KEYBOARD);
        }
        while (SUMMON_OR_CALL_KEY.consumeClick()) {
            UxClientHooks.summonOrCallCompanion();
        }
    }

    /**
     * Opens Aria's private dialogue overlay safely on the Minecraft client thread with
     * {@link DialogueOpenOrigin#KEYBOARD} (never composes a camera shot).
     */
    public static void openDialogueScreen() {
        openDialogueScreen(DialogueOpenOrigin.KEYBOARD);
    }

    static String getOpenDialogueKeyLabel() {
        return resolveKeyLabel(OPEN_DIALOGUE_KEY, DEFAULT_OPEN_DIALOGUE_LABEL);
    }

    static String getSummonKeyLabel() {
        return resolveKeyLabel(SUMMON_OR_CALL_KEY, DEFAULT_SUMMON_LABEL);
    }

    private static String resolveKeyLabel(KeyMapping mapping, String fallback) {
        if (mapping == null) {
            return fallback;
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getWindow() != null) {
                Component translated = mapping.getTranslatedKeyMessage();
                if (translated != null) {
                    String text = translated.getString();
                    if (text != null) {
                        String stripped = text.strip();
                        if (!stripped.isEmpty() && !stripped.startsWith(KEY_KEYBOARD_PREFIX)) {
                            return stripped;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            // Fall back to the static key identifier without invoking GLFW.
        }
        try {
            InputConstants.Key key = mapping.getKey();
            if (key != null && key != InputConstants.UNKNOWN) {
                String name = key.getName();
                if (name != null && name.startsWith(KEY_KEYBOARD_PREFIX)) {
                    String suffix = name.substring(KEY_KEYBOARD_PREFIX.length()).strip();
                    if (!suffix.isEmpty() && !KEY_UNKNOWN_SUFFIX.equalsIgnoreCase(suffix)) {
                        return suffix.toUpperCase(Locale.ROOT);
                    }
                }
            }
        } catch (Throwable ignored) {
            // Fall back to the default key label.
        }
        return fallback;
    }

    static void openDialogueScreen(DialogueOpenOrigin origin) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        DialogueOpenOrigin safeOrigin = origin != null ? origin : DialogueOpenOrigin.KEYBOARD;
        if (mc.isSameThread()) {
            openDialogueScreenOnClientThread(mc, safeOrigin, safeOrigin == DialogueOpenOrigin.KEYBOARD);
        } else {
            mc.execute(() -> openDialogueScreenOnClientThread(mc, DialogueOpenOrigin.KEYBOARD, false));
        }
    }

    /**
     * Opens Aria's private dialogue overlay from the client-side companion interaction hook.
     * Off-thread callers degrade to {@link DialogueOpenOrigin#KEYBOARD} so a stale hit result is
     * never used to frame the camera.
     */
    static void openDialogueScreenFromInteraction() {
        openDialogueScreen(DialogueOpenOrigin.IN_PERSON);
    }

    static boolean shouldComposeShot(
            DialogueOpenOrigin origin,
            boolean sameThread,
            boolean hasEligibleTarget,
            boolean screenOpened) {
        return origin == DialogueOpenOrigin.IN_PERSON && sameThread && hasEligibleTarget && screenOpened;
    }

    static void openDialogueScreenOnClientThread(Minecraft mc, DialogueOpenOrigin origin) {
        openDialogueScreenOnClientThread(mc, origin, origin == DialogueOpenOrigin.KEYBOARD);
    }

    static void openDialogueScreenOnClientThread(
            Minecraft mc, DialogueOpenOrigin origin, boolean capturePin) {
        if (mc == null || mc.player == null || mc.level == null) {
            return;
        }
        if (mc.screen instanceof AriaDialogueScreen) {
            return;
        }
        DialogueOpenOrigin effectiveOrigin = origin != null ? origin : DialogueOpenOrigin.KEYBOARD;
        boolean sameThread = mc.isSameThread();
        PinnedCrosshairTarget capturedPin =
                (effectiveOrigin == DialogueOpenOrigin.KEYBOARD && capturePin && sameThread)
                        ? CrosshairPinCapture.capture(mc)
                        : null;
        DialogueCameraController cameraController = UxClientHooks.getCameraController();
        cameraController.clear();
        AriaCompanionEntity interacted = (effectiveOrigin == DialogueOpenOrigin.IN_PERSON && sameThread)
                ? CompanionClientSync.resolveInteractedOwnedCompanion(mc)
                : null;
        DialogueViewState viewState = UxClientHooks.getViewState();
        viewState.syncFromActionPort(UxClientHooks.getActionPort());
        UxClientHooks.refreshCompanionSnapshot();
        if (capturedPin != null) {
            viewState.setPinnedTarget(capturedPin, UxClientHooks.dimensionIdOf(mc.level));
        } else {
            viewState.clearPinnedTarget();
        }
        AriaDialogueScreen screen = new AriaDialogueScreen(viewState, UxClientHooks.getActionPort(), effectiveOrigin);
        mc.setScreen(screen);
        if (mc.screen != screen) {
            viewState.clearPinnedTarget();
            return;
        }
        if (shouldComposeShot(effectiveOrigin, sameThread, interacted != null, true)) {
            cameraController.beginInPersonIfEligible(mc, screen, interacted);
        }
        if (effectiveOrigin == DialogueOpenOrigin.IN_PERSON && sameThread && interacted != null) {
            screen.ensureInPersonFocus();
        }
    }

    private static void drainStaleClicks() {
        while (OPEN_DIALOGUE_KEY.consumeClick()) {
            // Discard buffered key presses outside a world.
        }
        while (SUMMON_OR_CALL_KEY.consumeClick()) {
            // Discard buffered key presses outside a world.
        }
    }
}
