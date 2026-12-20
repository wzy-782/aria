package com.aria.companion.client.dialogue;

import com.aria.companion.protocol.PlanningCompanionId;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import javax.annotation.Nullable;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * Layer-1A companion selection screen styled procedurally in Aria's dark-slate and warm-parchment
 * palette (no external PNGs, no 2D head-UV blits, no nested classes, and no enum switch-map class).
 */
@OnlyIn(Dist.CLIENT)
public final class CompanionSelectScreen extends Screen {
    private static final int CARD_COUNT = 3;
    private static final int ACCENT_BAR_HEIGHT = 3;
    private static final int BADGE_HEIGHT = 13;
    private static final int BACK_BUTTON_HEIGHT = 20;
    private static final int DEFAULT_FONT_HEIGHT = 9;

    // Parallel arrays avoid javac emitting an unannotated synthetic enum switch-map class.
    private static final PlanningCompanionId[] COMPANIONS = {
        PlanningCompanionId.ARIA,
        PlanningCompanionId.EMBER,
        PlanningCompanionId.LYRA
    };
    // Subtle per-character accents aligned with narrative/art/Aria-Trio.png (v2 3D models):
    // Aria slate-navy cloak, Ember copper-red hair, Lyra deep-purple/lavender cloak & hair.
    private static final int[] ACCENT_COLORS = {
        0xFF3D6085,
        0xFFB34B26,
        0xFF7B569E
    };
    private static final String[] DESC_KEYS = {
        "screen.aria.select.aria.desc",
        "screen.aria.select.ember.desc",
        "screen.aria.select.lyra.desc"
    };
    private static final String[] DESC_FALLBACKS_ZH = {
        "随和，有旅行经验，善于利用手边的东西。",
        "务实，喜欢动手，碰上陌生机器总想弄懂它。",
        "随性，对新奇的魔法和当地的甜点都感兴趣。"
    };

    private static final int COLOR_BACKDROP = 0x55000000;
    private static final int COLOR_PANEL_BG = 0xEA161B22;
    private static final int COLOR_PANEL_BORDER = 0xFF3A4A5E;
    private static final int COLOR_DIVIDER = 0xFF2B3645;
    private static final int COLOR_CARD_BG = 0xCC0F141B;
    private static final int COLOR_CARD_ACTIVE_BG = 0xE0141C26;
    private static final int COLOR_TITLE = 0xFFF7EEDB;
    private static final int COLOR_NAME = 0xFFF2F5F8;
    private static final int COLOR_TEXT_MAIN = 0xFFE6EDF3;
    private static final int COLOR_TEXT_MUTED = 0xFF98A6B8;
    private static final int COLOR_BADGE_BG = 0xFF153B2E;
    private static final int COLOR_BADGE_FG = 0xFF6EE7B7;
    private static final int COLOR_ERROR = 0xFFFCA5A5;

    @Nullable
    private final Screen parentScreen;
    private final Supplier<PlanningCompanionId> activeCompanionSupplier;
    private final Predicate<PlanningCompanionId> selectAction;
    private final BooleanSupplier canSelectSupplier;

    private final Button[] selectButtons = new Button[CARD_COUNT];
    private final int[] cardX = new int[CARD_COUNT];
    private final int[] cardW = new int[CARD_COUNT];

    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int innerX;
    private int innerW;
    private int titleY;
    private int headerDividerY;
    private int sharedNoteY;
    private int cardY;
    private int cardH;
    private int cardPad;
    private int cardBadgeY;
    private int cardDividerY;
    private int cardDescTop;
    private int cardDescBottom;
    private int cardButtonY;
    private int cardButtonH;
    private int isolationNoteY;
    private int footerY;
    private int backX;
    private int backW;
    private int lineStep;
    private boolean compact;

    private List<String> sharedNoteLines = List.of();
    private List<String> isolationNoteLines = List.of();

    @Nullable
    private PlanningCompanionId activeCompanion;
    private boolean sendFailed = false;
    private boolean returningToParent = false;

    public CompanionSelectScreen(@Nullable Screen parentScreen) {
        this(
                parentScreen,
                UxClientHooks::resolveActiveCompanionForSelect,
                UxClientHooks::requestSelectCompanion,
                UxClientHooks::canSelectCompanion);
    }

    CompanionSelectScreen(
            @Nullable Screen parentScreen,
            @Nullable Supplier<PlanningCompanionId> activeCompanionSupplier,
            @Nullable Predicate<PlanningCompanionId> selectAction,
            @Nullable BooleanSupplier canSelectSupplier) {
        super(Component.translatableWithFallback("screen.aria.select.title", "选择同行旅伴"));
        this.parentScreen = parentScreen;
        this.activeCompanionSupplier = activeCompanionSupplier != null ? activeCompanionSupplier : () -> null;
        this.selectAction = selectAction != null ? selectAction : id -> false;
        this.canSelectSupplier = canSelectSupplier != null ? canSelectSupplier : () -> false;
    }

    @Override
    protected void init() {
        super.init();
        this.returningToParent = false;
        computeLayout();

        for (int i = 0; i < CARD_COUNT; i++) {
            final PlanningCompanionId target = COMPANIONS[i];
            int btnX = this.cardX[i] + this.cardPad;
            int btnW = Math.max(20, this.cardW[i] - this.cardPad * 2);
            this.selectButtons[i] = this.addRenderableWidget(
                    Button.builder(chooseLabel(), btn -> handleSelect(target))
                            .bounds(btnX, this.cardButtonY, btnW, this.cardButtonH)
                            .build());
        }

        this.addRenderableWidget(
                Button.builder(backLabel(), btn -> this.onClose())
                        .bounds(this.backX, this.footerY, this.backW, BACK_BUTTON_HEIGHT)
                        .build());

        refreshSelectionState();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return true;
    }

    @Override
    public void tick() {
        super.tick();
        refreshSelectionState();
    }

    @Override
    public void onClose() {
        this.returningToParent = true;
        if (this.minecraft != null) {
            try {
                this.minecraft.setScreen(this.parentScreen);
            } finally {
                if (this.parentScreen != null) {
                    if (this.minecraft.screen == this) {
                        this.returningToParent = false;
                    } else if (this.minecraft.screen != this.parentScreen
                            && this.parentScreen instanceof AriaSettingsScreen settings) {
                        settings.onChildScreenAbandoned();
                    }
                }
            }
        }
    }

    @Override
    public void removed() {
        if (!this.returningToParent && this.parentScreen instanceof AriaSettingsScreen settings) {
            settings.onChildScreenAbandoned();
        }
        super.removed();
    }

    @Override
    public void renderBackground(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        guiGraphics.fill(0, 0, this.width, this.height, COLOR_BACKDROP);
        guiGraphics.fill(this.panelX, this.panelY, this.panelX + this.panelW, this.panelY + this.panelH, COLOR_PANEL_BG);
        guiGraphics.renderOutline(this.panelX, this.panelY, this.panelW, this.panelH, COLOR_PANEL_BORDER);
        guiGraphics.fill(this.innerX, this.headerDividerY, this.innerX + this.innerW, this.headerDividerY + 1, COLOR_DIVIDER);

        for (int i = 0; i < CARD_COUNT; i++) {
            int cx = this.cardX[i];
            int cw = this.cardW[i];
            boolean isActive = COMPANIONS[i] == this.activeCompanion;
            int bg = isActive ? COLOR_CARD_ACTIVE_BG : COLOR_CARD_BG;
            int border = isActive ? ACCENT_COLORS[i] : COLOR_DIVIDER;
            guiGraphics.fill(cx, this.cardY, cx + cw, this.cardY + this.cardH, bg);
            guiGraphics.renderOutline(cx, this.cardY, cw, this.cardH, border);
            if (cw > 2) {
                guiGraphics.fill(
                        cx + 1,
                        this.cardY + 1,
                        cx + cw - 1,
                        this.cardY + 1 + ACCENT_BAR_HEIGHT,
                        ACCENT_COLORS[i]);
            }
            if (cw > this.cardPad * 2) {
                guiGraphics.fill(
                        cx + this.cardPad,
                        this.cardDividerY,
                        cx + cw - this.cardPad,
                        this.cardDividerY + 1,
                        COLOR_DIVIDER);
            }
        }
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        if (this.font == null) {
            return;
        }
        int fontH = this.font.lineHeight;

        String titleText = fitSingleLine(
                Component.translatableWithFallback("screen.aria.select.title", "选择同行旅伴").getString(),
                this.innerW);
        if (!titleText.isEmpty()) {
            guiGraphics.drawString(this.font, titleText, this.innerX, this.titleY, COLOR_TITLE, true);
        }

        drawWrappedLines(guiGraphics, this.sharedNoteLines, this.innerX, this.sharedNoteY, this.cardY, COLOR_TEXT_MUTED);

        String badgeText = activeBadgeLabel().getString();
        int badgePadX = this.compact ? 3 : 5;
        int rawBadgeW = this.font.width(badgeText) + badgePadX * 2;
        int nameY = this.cardBadgeY + Math.max(0, (BADGE_HEIGHT - fontH) / 2);

        for (int i = 0; i < CARD_COUNT; i++) {
            int textX = this.cardX[i] + this.cardPad;
            int textW = Math.max(1, this.cardW[i] - this.cardPad * 2);
            boolean isActive = COMPANIONS[i] == this.activeCompanion;

            int maxNameW = textW;
            if (isActive) {
                int badgeW = Math.min(textW, rawBadgeW);
                int badgeX = textX + textW - badgeW;
                guiGraphics.fill(badgeX, this.cardBadgeY, badgeX + badgeW, this.cardBadgeY + BADGE_HEIGHT, COLOR_BADGE_BG);
                guiGraphics.renderOutline(badgeX, this.cardBadgeY, badgeW, BADGE_HEIGHT, COLOR_BADGE_FG);
                String fittedBadge = fitSingleLine(badgeText, Math.max(0, badgeW - badgePadX * 2));
                if (!fittedBadge.isEmpty()) {
                    guiGraphics.drawString(
                            this.font, fittedBadge, badgeX + badgePadX, nameY, COLOR_BADGE_FG, false);
                }
                maxNameW = Math.max(0, badgeX - textX - 3);
            }

            String fittedName = fitSingleLine(COMPANIONS[i].displayName(), maxNameW);
            if (!fittedName.isEmpty()) {
                guiGraphics.drawString(this.font, fittedName, textX, nameY, COLOR_NAME, true);
            }

            if (this.cardDescBottom > this.cardDescTop) {
                String desc = Component.translatableWithFallback(DESC_KEYS[i], DESC_FALLBACKS_ZH[i]).getString();
                List<String> descLines = wrap(desc, textW);
                guiGraphics.enableScissor(textX, this.cardDescTop, textX + textW, this.cardDescBottom);
                drawWrappedLines(guiGraphics, descLines, textX, this.cardDescTop, this.cardDescBottom, COLOR_TEXT_MAIN);
                guiGraphics.disableScissor();
            }
        }

        drawWrappedLines(
                guiGraphics, this.isolationNoteLines, this.innerX, this.isolationNoteY, this.footerY, COLOR_TEXT_MUTED);

        if (this.sendFailed) {
            int noticeW = Math.max(0, this.backX - this.innerX - 6);
            if (noticeW > 0) {
                String failedText = Component.translatableWithFallback(
                        "screen.aria.select.send_failed",
                        "当前无法切换旅伴，请确认已进入存档。").getString();
                List<String> failedLines = wrap(failedText, noticeW);
                int blockH = wrappedBlockHeight(failedLines.size(), fontH, this.lineStep);
                int clipTop = this.footerY;
                int clipBottom = this.footerY + BACK_BUTTON_HEIGHT;
                int startY = clipTop + Math.max(0, (BACK_BUTTON_HEIGHT - blockH) / 2);
                guiGraphics.enableScissor(this.innerX, clipTop, this.innerX + noticeW, clipBottom);
                drawWrappedLines(guiGraphics, failedLines, this.innerX, startY, clipBottom, COLOR_ERROR);
                guiGraphics.disableScissor();
            }
        }
    }

    @Nullable
    PlanningCompanionId getActiveCompanion() {
        return this.activeCompanion;
    }

    boolean isSendFailed() {
        return this.sendFailed;
    }

    @Nullable
    Button getSelectButton(PlanningCompanionId id) {
        for (int i = 0; i < CARD_COUNT; i++) {
            if (COMPANIONS[i] == id) {
                return this.selectButtons[i];
            }
        }
        return null;
    }

    private void computeLayout() {
        this.panelW = Math.min(480, Math.max(312, this.width - 24));
        if (this.panelW > this.width - 8) {
            this.panelW = Math.max(220, this.width - 8);
        }
        this.panelH = Math.min(280, Math.max(232, this.height - 16));
        if (this.panelH > this.height - 8) {
            this.panelH = Math.max(200, this.height - 8);
        }
        this.panelX = (this.width - this.panelW) / 2;
        this.panelY = (this.height - this.panelH) / 2;

        this.compact = this.panelW < 360 || this.panelH < 256;
        int pad = this.compact ? 8 : 12;
        int fontH = this.font != null ? this.font.lineHeight : DEFAULT_FONT_HEIGHT;
        this.lineStep = this.compact ? 10 : 11;
        this.innerX = this.panelX + pad;
        this.innerW = this.panelW - pad * 2;

        this.titleY = this.panelY + (this.compact ? 6 : 8);
        this.headerDividerY = this.panelY + (this.compact ? 20 : 25);

        this.sharedNoteY = this.headerDividerY + (this.compact ? 4 : 6);
        String sharedNote = Component.translatableWithFallback(
                "screen.aria.select.shared_note",
                "三人都能帮助你了解整合包、规划冒险。同一时刻只有一位旅伴同行。").getString();
        this.sharedNoteLines = wrap(sharedNote, this.innerW);
        int sharedNoteH = wrappedBlockHeight(this.sharedNoteLines.size(), fontH, this.lineStep);

        this.cardY = this.sharedNoteY + sharedNoteH + (this.compact ? 5 : 8);

        int backLabelW = measureWidth(backLabel().getString());
        this.backW = Math.clamp(backLabelW + 16, this.compact ? 48 : 64, 88);
        this.backX = this.innerX + this.innerW - this.backW;
        this.footerY = this.panelY + this.panelH - (this.compact ? 6 : 10) - BACK_BUTTON_HEIGHT;

        String isolationNote = Component.translatableWithFallback(
                "screen.aria.select.isolation_note",
                "每位旅伴在本存档中各自保留独立的记忆与装备。").getString();
        this.isolationNoteLines = wrap(isolationNote, this.innerW);
        int isolationH = wrappedBlockHeight(this.isolationNoteLines.size(), fontH, this.lineStep);
        this.isolationNoteY = this.footerY - (this.compact ? 4 : 6) - isolationH;

        int cardBottom = this.isolationNoteY - (this.compact ? 5 : 8);
        this.cardH = Math.max(60, cardBottom - this.cardY);

        int cardGap = this.compact ? 4 : 8;
        int baseCardW = Math.max(40, (this.innerW - cardGap * (CARD_COUNT - 1)) / CARD_COUNT);
        for (int i = 0; i < CARD_COUNT; i++) {
            this.cardX[i] = this.innerX + i * (baseCardW + cardGap);
            this.cardW[i] = (i == CARD_COUNT - 1)
                    ? Math.max(40, this.innerX + this.innerW - this.cardX[i])
                    : baseCardW;
        }

        this.cardPad = this.compact ? 5 : 8;
        this.cardBadgeY = this.cardY + (this.compact ? 7 : 9);
        this.cardDividerY = this.cardBadgeY + BADGE_HEIGHT + (this.compact ? 3 : 4);
        this.cardDescTop = this.cardDividerY + (this.compact ? 4 : 6);
        this.cardButtonH = this.compact ? 16 : 18;
        this.cardButtonY = this.cardY + this.cardH - this.cardPad - this.cardButtonH;
        this.cardDescBottom = Math.max(this.cardDescTop, this.cardButtonY - (this.compact ? 4 : 6));
    }

    private void handleSelect(PlanningCompanionId target) {
        if (target == null || target == this.activeCompanion) {
            return;
        }
        if (!this.canSelectSupplier.getAsBoolean()) {
            this.sendFailed = true;
            refreshSelectionState();
            return;
        }
        // Do not flip activeCompanion optimistically; tick() reflects the server-applied state.
        this.sendFailed = !this.selectAction.test(target);
    }

    private void refreshSelectionState() {
        PlanningCompanionId previous = this.activeCompanion;
        PlanningCompanionId current = this.activeCompanionSupplier.get();
        this.activeCompanion = current;
        if (previous != null && current != null && previous != current) {
            this.sendFailed = false;
        }
        boolean canSelect = this.canSelectSupplier.getAsBoolean();
        for (int i = 0; i < CARD_COUNT; i++) {
            Button btn = this.selectButtons[i];
            if (btn == null) {
                continue;
            }
            boolean isActive = COMPANIONS[i] == current;
            btn.active = !isActive && canSelect;
            btn.setMessage(isActive ? activeBadgeLabel() : chooseLabel());
        }
    }

    private void drawWrappedLines(
            GuiGraphics guiGraphics, List<String> lines, int x, int startY, int maxBottomY, int color) {
        int fontH = this.font.lineHeight;
        int y = startY;
        for (String line : lines) {
            if (y + fontH > maxBottomY) {
                break;
            }
            if (!line.isEmpty()) {
                guiGraphics.drawString(this.font, line, x, y, color, false);
            }
            y += this.lineStep;
        }
    }

    private List<String> wrap(String text, int maxWidth) {
        return DialogueViewState.wrapText(text, Math.max(1, maxWidth), this::measureWidth);
    }

    private int measureWidth(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        return this.font != null ? this.font.width(text) : DialogueViewState.cjkVisualWidth(text) * 5;
    }

    private String fitSingleLine(String text, int maxWidth) {
        if (text == null || text.isEmpty() || maxWidth <= 0) {
            return "";
        }
        if (this.font.width(text) <= maxWidth) {
            return text;
        }
        int ellipsisW = this.font.width("…");
        if (maxWidth <= ellipsisW) {
            return "";
        }
        return this.font.plainSubstrByWidth(text, maxWidth - ellipsisW) + "…";
    }

    private static int wrappedBlockHeight(int lineCount, int fontHeight, int step) {
        if (lineCount <= 0) {
            return 0;
        }
        return (lineCount - 1) * step + fontHeight;
    }

    private static Component activeBadgeLabel() {
        return Component.translatableWithFallback("screen.aria.select.active_badge", "当前同行");
    }

    private static Component chooseLabel() {
        return Component.translatableWithFallback("screen.aria.select.choose", "选择同行");
    }

    private static Component backLabel() {
        return Component.translatableWithFallback("screen.aria.select.back", "返回");
    }
}
