package com.aria.companion.client.dialogue;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;

/**
 * Client-only keybind registration and tick handling for Aria's private dialogue UI
 * and local companion summon/call control.
 */
public final class AriaClientKeybinds {
    public static final String KEY_CATEGORY = "key.categories.aria";
    public static final String KEY_OPEN_DIALOGUE_NAME = "key.aria.open_dialogue";
    public static final String KEY_SUMMON_OR_CALL_NAME = "key.aria.summon_or_call";

    public static final KeyMapping OPEN_DIALOGUE_KEY = new KeyMapping(
            KEY_OPEN_DIALOGUE_NAME,
            KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM,
            InputConstants.KEY_K,
            KEY_CATEGORY);

    public static final KeyMapping SUMMON_OR_CALL_KEY = new KeyMapping(
            KEY_SUMMON_OR_CALL_NAME,
            KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM,
            InputConstants.KEY_J,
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
            openDialogueScreenOnClientThread(mc);
        }
        while (SUMMON_OR_CALL_KEY.consumeClick()) {
            UxClientHooks.summonOrCallCompanion();
        }
    }

    /**
     * Opens Aria's private dialogue overlay safely on the Minecraft client thread.
     * Callable by MC's right-click NPC interaction hook as well as the configurable keybind.
     */
    public static void openDialogueScreen() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        if (mc.isSameThread()) {
            openDialogueScreenOnClientThread(mc);
        } else {
            mc.execute(() -> openDialogueScreenOnClientThread(mc));
        }
    }

    private static void openDialogueScreenOnClientThread(Minecraft mc) {
        if (mc.player == null || mc.level == null) {
            return;
        }
        if (mc.screen instanceof AriaDialogueScreen) {
            return;
        }
        DialogueViewState viewState = UxClientHooks.getViewState();
        viewState.syncFromActionPort(UxClientHooks.getActionPort());
        mc.setScreen(new AriaDialogueScreen(viewState, UxClientHooks.getActionPort()));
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
