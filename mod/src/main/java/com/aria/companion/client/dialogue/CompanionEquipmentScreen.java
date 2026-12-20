package com.aria.companion.client.dialogue;

import com.aria.companion.game.AriaCompanionEntity;
import com.aria.companion.game.CompanionEquipmentMenu;
import java.util.Locale;
import javax.annotation.Nullable;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * Client-only 6-slot companion equipment screen styled procedurally in Aria's dark-slate and
 * warm-parchment palette (no external PNG texture required).
 */
@OnlyIn(Dist.CLIENT)
public final class CompanionEquipmentScreen extends AbstractContainerScreen<CompanionEquipmentMenu> {
    static final int PREVIEW_X = 31;
    static final int PREVIEW_Y = 26;
    static final int PREVIEW_W = 54;
    static final int PREVIEW_H = 72;
    static final int STATS_X = 112;
    static final int STATS_Y = 26;
    static final int STATS_W = 96;
    static final int STATS_H = 72;
    static final int NOTE_X = 8;
    static final int NOTE_Y = 102;
    static final int NOTE_H = 10;
    private static final int HEADER_DIVIDER_Y = 22;
    private static final int NOTE_DIVIDER_Y = 113;
    private static final int PREVIEW_SCALE = 28;
    private static final float PREVIEW_Y_OFFSET = 0.0625F;

    private static final int COLOR_PANEL_BG = 0xF0161B22;
    private static final int COLOR_PANEL_BORDER = 0xFF3A4A5E;
    private static final int COLOR_DIVIDER = 0xFF2B3645;
    private static final int COLOR_CARD_BG = 0xCC0F141B;
    private static final int COLOR_PREVIEW_BG = 0xFF0C1016;
    private static final int COLOR_SLOT_BG = 0xFF1E2633;
    private static final int COLOR_SLOT_BORDER = 0xFF3A4A5E;
    private static final int COLOR_SLOT_ACCENT = 0xFF4A6B8A;
    private static final int COLOR_TITLE = 0xFFF7EEDB;
    private static final int COLOR_ACCENT_NAME = 0xFF7DD3FC;
    private static final int COLOR_TEXT_MAIN = 0xFFE6EDF3;
    private static final int COLOR_TEXT_MUTED = 0xFF98A6B8;

    private final Runnable openDialogueAction;
    @Nullable
    private Button backButton;
    private boolean noteTruncated = false;

    public CompanionEquipmentScreen(CompanionEquipmentMenu menu, Inventory playerInventory, Component title) {
        this(menu, playerInventory, title, UxClientHooks::openDialogueScreen);
    }

    CompanionEquipmentScreen(
            CompanionEquipmentMenu menu,
            Inventory playerInventory,
            Component title,
            @Nullable Runnable openDialogueAction) {
        super(menu, playerInventory, title);
        this.openDialogueAction = openDialogueAction != null ? openDialogueAction : () -> {};
        this.imageWidth = CompanionEquipmentMenu.IMAGE_WIDTH;
        this.imageHeight = CompanionEquipmentMenu.IMAGE_HEIGHT;
        this.titleLabelX = 8;
        this.titleLabelY = 7;
        this.inventoryLabelX = CompanionEquipmentMenu.PLAYER_INV_X - 1;
        this.inventoryLabelY = 116;
    }

    @Override
    protected void init() {
        super.init();
        Component backLabel = Component.translatableWithFallback(
                "screen.aria.equipment.back_to_dialogue", "返回对话");
        int labelW = this.font != null ? this.font.width(backLabel) : 36;
        int btnW = Math.clamp(labelW + 10, 48, 84);
        int btnX = this.leftPos + this.imageWidth - 8 - btnW;
        int btnY = this.topPos + 4;
        this.backButton = this.addRenderableWidget(
                Button.builder(backLabel, btn -> handleBackToDialogue())
                        .bounds(btnX, btnY, btnW, 14)
                        .build());
    }

    @Override
    public void onClose() {
        if (this.minecraft != null && this.minecraft.player != null) {
            super.onClose();
        } else if (this.minecraft != null) {
            this.minecraft.setScreen(null);
        }
    }

    void handleBackToDialogue() {
        // Close the container first so the server receives the close packet and returns any carried cursor stack.
        this.onClose();
        this.openDialogueAction.run();
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        this.renderTooltip(guiGraphics, mouseX, mouseY);
    }

    @Override
    protected void renderBg(GuiGraphics guiGraphics, float partialTick, int mouseX, int mouseY) {
        int x = this.leftPos;
        int y = this.topPos;

        guiGraphics.fill(x, y, x + this.imageWidth, y + this.imageHeight, COLOR_PANEL_BG);
        guiGraphics.renderOutline(x, y, this.imageWidth, this.imageHeight, COLOR_PANEL_BORDER);

        guiGraphics.fill(x + 8, y + HEADER_DIVIDER_Y, x + this.imageWidth - 8, y + HEADER_DIVIDER_Y + 1, COLOR_DIVIDER);
        guiGraphics.fill(x + 8, y + NOTE_DIVIDER_Y, x + this.imageWidth - 8, y + NOTE_DIVIDER_Y + 1, COLOR_DIVIDER);

        // Live companion preview frame.
        int px = x + PREVIEW_X;
        int py = y + PREVIEW_Y;
        guiGraphics.fill(px, py, px + PREVIEW_W, py + PREVIEW_H, COLOR_PREVIEW_BG);
        guiGraphics.renderOutline(px, py, PREVIEW_W, PREVIEW_H, COLOR_SLOT_BORDER);

        // Stats readout card.
        int sx = x + STATS_X;
        int sy = y + STATS_Y;
        guiGraphics.fill(sx, sy, sx + STATS_W, sy + STATS_H, COLOR_CARD_BG);
        guiGraphics.renderOutline(sx, sy, STATS_W, STATS_H, COLOR_DIVIDER);
        guiGraphics.fill(sx + 5, sy + 19, sx + STATS_W - 5, sy + 20, COLOR_DIVIDER);

        // Slot frames for all 6 companion slots and 36 player inventory slots.
        for (Slot slot : this.menu.slots) {
            int fx = x + slot.x - 1;
            int fy = y + slot.y - 1;
            int border = slot.index < CompanionEquipmentMenu.EQUIPMENT_SLOT_COUNT
                    ? COLOR_SLOT_ACCENT
                    : COLOR_SLOT_BORDER;
            guiGraphics.fill(fx, fy, fx + 18, fy + 18, COLOR_SLOT_BG);
            guiGraphics.renderOutline(fx, fy, 18, 18, border);
        }

        AriaCompanionEntity companion = resolveCompanion();
        if (companion != null && this.minecraft != null && this.minecraft.getEntityRenderDispatcher() != null) {
            InventoryScreen.renderEntityInInventoryFollowsMouse(
                    guiGraphics,
                    px + 1,
                    py + 1,
                    px + PREVIEW_W - 1,
                    py + PREVIEW_H - 1,
                    PREVIEW_SCALE,
                    PREVIEW_Y_OFFSET,
                    mouseX,
                    mouseY,
                    companion);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        if (this.font == null) {
            return;
        }
        int titleRight = this.backButton != null
                ? (this.backButton.getX() - this.leftPos - 6)
                : (this.imageWidth - 8);
        int titleMaxW = Math.max(0, titleRight - this.titleLabelX);
        String fittedTitle = fitSingleLine(this.title.getString(), titleMaxW);
        if (!fittedTitle.isEmpty()) {
            guiGraphics.drawString(this.font, fittedTitle, this.titleLabelX, this.titleLabelY, COLOR_TITLE, true);
        }

        AriaCompanionEntity companion = resolveCompanion();
        int statTextX = STATS_X + 6;
        int statMaxW = STATS_W - 12;

        String nameText = resolveCompanionName(companion);
        guiGraphics.drawString(
                this.font, fitSingleLine(nameText, statMaxW), statTextX, STATS_Y + 6, COLOR_ACCENT_NAME, false);
        guiGraphics.drawString(
                this.font,
                fitSingleLine(formatHpText(companion), statMaxW),
                statTextX,
                STATS_Y + 25,
                COLOR_TEXT_MAIN,
                false);
        guiGraphics.drawString(
                this.font,
                fitSingleLine(formatArmorText(companion, this.menu.getSyncedArmor()), statMaxW),
                statTextX,
                STATS_Y + 39,
                COLOR_TEXT_MAIN,
                false);
        guiGraphics.drawString(
                this.font,
                fitSingleLine(formatAttackText(companion, this.menu.getSyncedAttackDamage()), statMaxW),
                statTextX,
                STATS_Y + 53,
                COLOR_TEXT_MAIN,
                false);

        int noteMaxW = this.imageWidth - NOTE_X * 2;
        String rawNote = armorHiddenNoteComponent().getString();
        String fittedNote = fitSingleLine(rawNote, noteMaxW);
        this.noteTruncated = !fittedNote.equals(rawNote);
        if (!fittedNote.isEmpty()) {
            guiGraphics.drawString(this.font, fittedNote, NOTE_X, NOTE_Y, COLOR_TEXT_MUTED, false);
        }

        guiGraphics.drawString(
                this.font,
                fitSingleLine(this.playerInventoryTitle.getString(), 9 * CompanionEquipmentMenu.SLOT_STEP),
                this.inventoryLabelX,
                this.inventoryLabelY,
                COLOR_TEXT_MUTED,
                false);
    }

    @Override
    protected void renderTooltip(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        if (this.menu.getCarried().isEmpty()
                && this.hoveredSlot != null
                && !this.hoveredSlot.hasItem()
                && this.hoveredSlot.index >= 0
                && this.hoveredSlot.index < CompanionEquipmentMenu.EQUIPMENT_SLOT_COUNT) {
            Component label = emptySlotTooltip(this.hoveredSlot.index);
            if (label != null) {
                guiGraphics.renderTooltip(this.font, label, mouseX, mouseY);
                return;
            }
        }
        if (this.menu.getCarried().isEmpty()
                && this.hoveredSlot == null
                && this.noteTruncated
                && this.isHovering(NOTE_X, NOTE_Y, this.imageWidth - NOTE_X * 2, NOTE_H, mouseX, mouseY)) {
            guiGraphics.renderTooltip(this.font, armorHiddenNoteComponent(), mouseX, mouseY);
            return;
        }
        super.renderTooltip(guiGraphics, mouseX, mouseY);
    }

    @Nullable
    private AriaCompanionEntity resolveCompanion() {
        Level level = this.minecraft != null ? this.minecraft.level : null;
        return this.menu.getCompanion(level);
    }

    static String resolveCompanionName(@Nullable AriaCompanionEntity companion) {
        if (companion == null) {
            return "--";
        }
        Component customName = companion.getCustomName();
        if (customName != null) {
            String sanitized = OverheadBubbleState.sanitizeSingleLine(customName.getString());
            if (!sanitized.isBlank()) {
                return sanitized;
            }
        }
        return companion.getActiveCharacter().displayName();
    }

    static String formatHpText(@Nullable AriaCompanionEntity companion) {
        if (companion == null) {
            return Component.translatableWithFallback("screen.aria.equipment.stats.hp", "生命 %s/%s", "--", "--")
                    .getString();
        }
        float max = companion.getMaxHealth();
        float cur = companion.getHealth();
        if (!Float.isFinite(max) || !Float.isFinite(cur) || max <= 0.0F) {
            return Component.translatableWithFallback("screen.aria.equipment.stats.hp", "生命 %s/%s", "--", "--")
                    .getString();
        }
        int maxHp = Math.max(1, (int) Math.ceil(max));
        int curHp = Math.clamp((int) Math.ceil(cur), 0, maxHp);
        return Component.translatableWithFallback(
                        "screen.aria.equipment.stats.hp",
                        "生命 %s/%s",
                        Integer.toString(curHp),
                        Integer.toString(maxHp))
                .getString();
    }

    static String formatArmorText(@Nullable AriaCompanionEntity companion, int syncedArmor) {
        String value;
        if (syncedArmor >= 0) {
            value = Integer.toString(syncedArmor);
        } else if (companion != null) {
            value = Integer.toString(Math.max(0, companion.getArmorValue()));
        } else {
            value = "--";
        }
        return Component.translatableWithFallback("screen.aria.equipment.stats.armor", "护甲 %s", value).getString();
    }

    static String formatAttackText(@Nullable AriaCompanionEntity companion, double syncedAttack) {
        double resolved = Double.NaN;
        if (Double.isFinite(syncedAttack) && syncedAttack >= 0.0D) {
            resolved = syncedAttack;
        } else if (companion != null) {
            AttributeInstance attr = companion.getAttribute(Attributes.ATTACK_DAMAGE);
            if (attr != null && Double.isFinite(attr.getValue())) {
                resolved = Math.max(0.0D, attr.getValue());
            }
        }
        String value = Double.isFinite(resolved) ? formatAttackNumber(resolved) : "--";
        return Component.translatableWithFallback("screen.aria.equipment.stats.attack", "攻击 %s", value).getString();
    }

    static String formatAttackNumber(double value) {
        double rounded = Math.rint(value);
        if (Math.abs(value - rounded) < 0.05D) {
            return Long.toString((long) rounded);
        }
        return String.format(Locale.ROOT, "%.1f", value);
    }

    @Nullable
    static Component emptySlotTooltip(int slotIndex) {
        return switch (slotIndex) {
            case CompanionEquipmentMenu.SLOT_HEAD ->
                    Component.translatableWithFallback("screen.aria.equipment.slot.head", "头盔");
            case CompanionEquipmentMenu.SLOT_CHEST ->
                    Component.translatableWithFallback("screen.aria.equipment.slot.chest", "胸甲");
            case CompanionEquipmentMenu.SLOT_LEGS ->
                    Component.translatableWithFallback("screen.aria.equipment.slot.legs", "护腿");
            case CompanionEquipmentMenu.SLOT_FEET ->
                    Component.translatableWithFallback("screen.aria.equipment.slot.feet", "靴子");
            case CompanionEquipmentMenu.SLOT_MAINHAND ->
                    Component.translatableWithFallback("screen.aria.equipment.slot.mainhand", "主手");
            case CompanionEquipmentMenu.SLOT_OFFHAND ->
                    Component.translatableWithFallback("screen.aria.equipment.slot.offhand", "副手");
            default -> null;
        };
    }

    private static Component armorHiddenNoteComponent() {
        return Component.translatableWithFallback(
                "screen.aria.equipment.armor_hidden_note", "护甲属性生效并保留原装，手持物可见。");
    }

    private String fitSingleLine(String text, int maxWidth) {
        if (text == null || text.isEmpty() || maxWidth <= 0 || this.font == null) {
            return "";
        }
        if (this.font.width(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "…";
        int ellipsisW = this.font.width(ellipsis);
        if (maxWidth <= ellipsisW) {
            return this.font.plainSubstrByWidth(ellipsis, maxWidth);
        }
        return this.font.plainSubstrByWidth(text, maxWidth - ellipsisW) + ellipsis;
    }
}
