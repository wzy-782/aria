package com.aria.companion.client.dialogue;

import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueActionPort;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Private Chinese dialogue overlay for Aria (NeoForge 1.21.1).
 * Never sends private conversation to Minecraft's public chat system and never pauses gameplay.
 */
public final class AriaDialogueScreen extends Screen {
    private static final int PAD = 10;
    private static final int LINE_HEIGHT = 11;
    private static final int ENTRY_GAP = 6;
    private static final int SCROLLBAR_WIDTH = 4;

    private static final int COLOR_BACKDROP = 0x55000000;
    private static final int COLOR_PANEL_BG = 0xEA161B22;
    private static final int COLOR_PANEL_BORDER = 0xFF3A4A5E;
    private static final int COLOR_DIVIDER = 0xFF2B3645;
    private static final int COLOR_HISTORY_BG = 0xCC0F141B;
    private static final int COLOR_TITLE = 0xFFF2F5F8;
    private static final int COLOR_TEXT_MAIN = 0xFFE6EDF3;
    private static final int COLOR_TEXT_MUTED = 0xFF98A6B8;
    private static final int COLOR_SPEAKER_ARIA = 0xFF7DD3FC;
    private static final int COLOR_SPEAKER_PLAYER = 0xFFA7F3D0;
    private static final int COLOR_SPEAKER_SYSTEM = 0xFFFCD34D;
    private static final int COLOR_SPEAKER_ERROR = 0xFFFCA5A5;
    private static final int COLOR_BANNER_OFFLINE = 0xFFF59E0B;
    private static final int COLOR_BANNER_PENDING = 0xFF93C5FD;
    private static final int COLOR_SCROLL_TRACK = 0x44FFFFFF;
    private static final int COLOR_SCROLL_THUMB = 0xAA8BB4D9;

    private final DialogueViewState viewState;
    private final DialogueActionPort actionPort;

    private EditBox inputBox;
    private Button settingsButton;
    private Button sendButton;
    private Button cancelButton;
    private Button closeButton;
    private Button followButton;
    private Button stayButton;
    private Button muteButton;

    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int innerX;
    private int innerW;
    private int historyTop;
    private int historyBottom;
    private int bannerY;

    private int scrollOffset = 0;
    private int maxScroll = 0;
    private boolean stickToBottom = true;
    private int tickCounter = 0;
    private List<RenderedLine> cachedLines = List.of();
    private int lastLayoutTextWidth = -1;

    private record RenderedLine(String text, int color, boolean isHeader) {}

    public AriaDialogueScreen(DialogueViewState viewState, DialogueActionPort actionPort) {
        super(Component.translatable("screen.aria.dialogue.title"));
        this.viewState = Objects.requireNonNull(viewState, "viewState");
        this.actionPort = actionPort;
    }

    @Override
    protected void init() {
        super.init();
        computeLayout();

        int inputRowY = panelY + panelH - 26;
        int quickRowY = inputRowY - 22;
        this.bannerY = quickRowY - 16;
        this.historyTop = panelY + 32;
        this.historyBottom = Math.max(this.historyTop + 36, this.bannerY - 4);

        int settingsW = Math.max(
                36, this.font.width(Component.translatable("screen.aria.dialogue.settings")) + 12);
        int settingsX = innerX + innerW - settingsW;
        this.settingsButton = this.addRenderableWidget(
                Button.builder(Component.translatable("screen.aria.dialogue.settings"), btn -> handleOpenSettings())
                        .bounds(settingsX, panelY + 7, settingsW, 16)
                        .build());

        int closeW = 40;
        int cancelW = 40;
        int sendW = 42;
        int gap = 4;
        int rightButtonsTotal = sendW + cancelW + closeW + gap * 3;
        int editW = Math.max(80, innerW - rightButtonsTotal);

        this.inputBox = new EditBox(
                this.font,
                innerX,
                inputRowY,
                editW,
                20,
                Component.translatable("screen.aria.dialogue.placeholder"));
        this.inputBox.setMaxLength(DialogueViewState.MAX_DRAFT_LENGTH);
        this.inputBox.setHint(Component.translatable("screen.aria.dialogue.placeholder"));
        this.inputBox.setValue(viewState.getDraftInput());
        this.inputBox.moveCursorToEnd(false);
        this.inputBox.setResponder(this::onDraftEdited);
        this.addRenderableWidget(this.inputBox);

        int sendX = innerX + editW + gap;
        int cancelX = sendX + sendW + gap;
        int closeX = cancelX + cancelW + gap;

        this.sendButton = this.addRenderableWidget(
                Button.builder(Component.translatable("screen.aria.dialogue.send"), btn -> handleSend())
                        .bounds(sendX, inputRowY, sendW, 20)
                        .build());

        this.cancelButton = this.addRenderableWidget(
                Button.builder(Component.translatable("screen.aria.dialogue.cancel"), btn -> handleCancel())
                        .bounds(cancelX, inputRowY, cancelW, 20)
                        .build());

        this.closeButton = this.addRenderableWidget(
                Button.builder(Component.translatable("screen.aria.dialogue.close"), btn -> this.onClose())
                        .bounds(closeX, inputRowY, closeW, 20)
                        .build());

        int quickGap = 6;
        int quickW = Math.max(60, (innerW - quickGap * 2) / 3);
        int thirdW = Math.max(60, innerW - quickW * 2 - quickGap * 2);

        this.followButton = this.addRenderableWidget(
                Button.builder(Component.translatable("screen.aria.dialogue.follow"), btn -> handleFollow())
                        .bounds(innerX, quickRowY, quickW, 18)
                        .build());

        this.stayButton = this.addRenderableWidget(
                Button.builder(Component.translatable("screen.aria.dialogue.stay"), btn -> handleStay())
                        .bounds(innerX + quickW + quickGap, quickRowY, quickW, 18)
                        .build());

        this.muteButton = this.addRenderableWidget(
                Button.builder(getMuteButtonLabel(), btn -> handleToggleMute())
                        .bounds(innerX + (quickW + quickGap) * 2, quickRowY, thirdW, 18)
                        .build());

        viewState.syncFromActionPort(actionPort);
        CloudConnectionTestResult.CloudConfigPort cloudPort = UxClientHooks.getCloudConfigPort();
        if (cloudPort != null
                && cloudPort.runtimeMode() == NativeRuntimeMode.JAVA_LIVE
                && viewState.getCurrentSession().isPresent()) {
            ConnectionState cloudState = cloudPort.currentConnectionState();
            if (cloudState != null) {
                viewState.onConnectionStateChanged(cloudState, cloudPort.currentStatusDetail());
            }
        }
        viewState.setChangeListener(this::onViewStateChanged);

        rebuildWrappedHistory(true);
        refreshControlStates();
        this.setFocused(this.inputBox);
    }

    @Override
    protected void setInitialFocus() {
        if (this.inputBox != null) {
            this.setInitialFocus(this.inputBox);
        }
    }

    @Override
    public boolean isPauseScreen() {
        // Keep the world alive while chatting so Aria can move and closing never freezes gameplay.
        return false;
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return true;
    }

    @Override
    public void tick() {
        super.tick();
        this.tickCounter++;
    }

    @Override
    public void onClose() {
        persistDraftFromInputBox();
        viewState.setChangeListener(null);
        super.onClose();
    }

    @Override
    public void removed() {
        persistDraftFromInputBox();
        viewState.setChangeListener(null);
        super.removed();
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == InputConstants.KEY_ESCAPE) {
            this.onClose();
            return true;
        }
        if ((keyCode == InputConstants.KEY_RETURN || keyCode == InputConstants.KEY_NUMPADENTER)
                && this.inputBox != null
                && this.inputBox.isFocused()
                && !hasShiftDown()) {
            handleSend();
            return true;
        }
        if (keyCode == InputConstants.KEY_PAGEUP) {
            scrollBy(-(Math.max(24, (historyBottom - historyTop) - 24)));
            return true;
        }
        if (keyCode == InputConstants.KEY_PAGEDOWN) {
            scrollBy(Math.max(24, (historyBottom - historyTop) - 24));
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseX >= innerX && mouseX <= innerX + innerW
                && mouseY >= historyTop && mouseY <= historyBottom
                && maxScroll > 0) {
            int deltaPx = (int) Math.round(-scrollY * (LINE_HEIGHT * 2.0));
            scrollBy(deltaPx);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void renderBackground(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        // Subtle scrim + crisp slate dialogue card (avoids Screen's blur pass so world stays visible).
        guiGraphics.fill(0, 0, this.width, this.height, COLOR_BACKDROP);
        guiGraphics.fill(panelX, panelY, panelX + panelW, panelY + panelH, COLOR_PANEL_BG);
        guiGraphics.renderOutline(panelX, panelY, panelW, panelH, COLOR_PANEL_BORDER);
        guiGraphics.fill(innerX, panelY + 28, innerX + innerW, panelY + 29, COLOR_DIVIDER);
        guiGraphics.fill(innerX, historyTop, innerX + innerW, historyBottom, COLOR_HISTORY_BG);
        guiGraphics.renderOutline(innerX, historyTop, innerW, historyBottom - historyTop, COLOR_DIVIDER);
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        renderHeader(guiGraphics);
        renderHistory(guiGraphics);
        renderStatusBanner(guiGraphics);
    }

    private void computeLayout() {
        this.panelW = Math.min(460, Math.max(280, this.width - 28));
        if (this.panelW > this.width - 8) {
            this.panelW = Math.max(200, this.width - 8);
        }
        this.panelH = Math.min(312, Math.max(196, this.height - 24));
        if (this.panelH > this.height - 8) {
            this.panelH = Math.max(160, this.height - 8);
        }
        this.panelX = (this.width - this.panelW) / 2;
        this.panelY = (this.height - this.panelH) / 2;
        this.innerX = this.panelX + PAD;
        this.innerW = this.panelW - PAD * 2;
    }

    private void renderHeader(GuiGraphics guiGraphics) {
        Component badgeComponent = Component.translatableWithFallback(
                viewState.getModeBadgeTranslationKey(), viewState.getModeBadgeLabel());
        String badgeText = badgeComponent.getString();
        int badgeTextW = this.font.width(badgeText);
        int badgePadX = 6;
        int badgeW = badgeTextW + badgePadX * 2;
        int badgeH = 14;
        int rightEdge = this.settingsButton != null ? (this.settingsButton.getX() - 6) : (innerX + innerW);
        int badgeX = rightEdge - badgeW;
        int badgeY = panelY + 8;

        int maxTitleW = Math.max(36, badgeX - innerX - 8);
        String fittedTitle = fitSingleLine(
                Component.translatable("screen.aria.dialogue.title").getString(), maxTitleW);
        guiGraphics.drawString(this.font, fittedTitle, innerX, panelY + 11, COLOR_TITLE, true);

        int badgeBg = getBadgeBackgroundColor(viewState.getConnectionState());
        int badgeFg = getBadgeTextColor(viewState.getConnectionState());
        guiGraphics.fill(badgeX, badgeY, badgeX + badgeW, badgeY + badgeH, badgeBg);
        guiGraphics.renderOutline(badgeX, badgeY, badgeW, badgeH, badgeFg);
        guiGraphics.drawString(this.font, badgeText, badgeX + badgePadX, badgeY + 3, badgeFg, false);
    }

    private void renderHistory(GuiGraphics guiGraphics) {
        int viewportH = historyBottom - historyTop;
        int textAreaX = innerX + 6;
        int textAreaW = Math.max(60, innerW - 14 - SCROLLBAR_WIDTH);
        if (textAreaW != lastLayoutTextWidth) {
            rebuildWrappedHistory(false);
        }

        guiGraphics.enableScissor(innerX + 1, historyTop + 1, innerX + innerW - 1, historyBottom - 1);
        if (cachedLines.isEmpty()) {
            renderEmptyHistoryHint(guiGraphics, textAreaX, historyTop + 8, textAreaW);
        } else {
            int y = historyTop + 6 - scrollOffset;
            for (RenderedLine line : cachedLines) {
                if (y + LINE_HEIGHT >= historyTop && y <= historyBottom) {
                    if (!line.text().isEmpty()) {
                        guiGraphics.drawString(this.font, line.text(), textAreaX, y, line.color(), line.isHeader());
                    }
                }
                y += line.text().isEmpty() ? ENTRY_GAP : LINE_HEIGHT;
            }
        }
        guiGraphics.disableScissor();

        if (maxScroll > 0 && viewportH > 12) {
            int trackX = innerX + innerW - SCROLLBAR_WIDTH - 2;
            int trackTop = historyTop + 3;
            int trackH = viewportH - 6;
            guiGraphics.fill(trackX, trackTop, trackX + SCROLLBAR_WIDTH, trackTop + trackH, COLOR_SCROLL_TRACK);

            int totalH = viewportH + maxScroll;
            int thumbH = Math.max(16, (int) ((long) trackH * viewportH / Math.max(1, totalH)));
            int thumbRange = Math.max(1, trackH - thumbH);
            int thumbY = trackTop + (int) ((long) scrollOffset * thumbRange / Math.max(1, maxScroll));
            guiGraphics.fill(trackX, thumbY, trackX + SCROLLBAR_WIDTH, thumbY + thumbH, COLOR_SCROLL_THUMB);
        }
    }

    private void renderEmptyHistoryHint(GuiGraphics guiGraphics, int x, int y, int maxWidth) {
        Component line1 = Component.translatableWithFallback(
                "screen.aria.dialogue.empty_hint_primary",
                "私密对话面板：这里的内容不会发送到公共聊天。");
        Component line2 = Component.translatableWithFallback(
                "screen.aria.dialogue.empty_hint_secondary",
                "试试问 Aria「我们接下来干嘛？」，或直接用下方本地按钮。");
        int curY = y;
        for (String wrapped : DialogueViewState.wrapText(line1.getString(), maxWidth, this.font::width)) {
            guiGraphics.drawString(this.font, wrapped, x, curY, COLOR_TEXT_MUTED, false);
            curY += LINE_HEIGHT;
        }
        curY += 4;
        for (String wrapped : DialogueViewState.wrapText(line2.getString(), maxWidth, this.font::width)) {
            guiGraphics.drawString(this.font, wrapped, x, curY, COLOR_TEXT_MUTED, false);
            curY += LINE_HEIGHT;
        }
    }

    private void renderStatusBanner(GuiGraphics guiGraphics) {
        String bannerText;
        int bannerColor;

        if (viewState.isPending()) {
            int dots = (tickCounter / 8) % 3 + 1;
            String base = Component.translatable("screen.aria.dialogue.pending").getString();
            bannerText = base + " " + "·".repeat(dots);
            bannerColor = COLOR_BANNER_PENDING;
        } else if (viewState.isOffline()) {
            bannerText = Component.translatable("screen.aria.dialogue.offline").getString();
            bannerColor = COLOR_BANNER_OFFLINE;
        } else if (!viewState.getStatusNotice().isBlank()) {
            bannerText = viewState.getStatusNotice();
            bannerColor = COLOR_SPEAKER_SYSTEM;
        } else if (viewState.isSilentMode()) {
            bannerText = Component.translatableWithFallback(
                    "screen.aria.dialogue.silent_active",
                    "免打扰模式已开启：Aria 仅回复你的主动提问。").getString();
            bannerColor = COLOR_TEXT_MUTED;
        } else {
            bannerText = Component.translatableWithFallback(
                    "screen.aria.dialogue.footer_tip",
                    "Esc 关闭面板（不暂停游戏）· Enter 发送").getString();
            bannerColor = COLOR_TEXT_MUTED;
        }

        String fitted = fitSingleLine(bannerText, innerW);
        guiGraphics.drawString(this.font, fitted, innerX, bannerY + 3, bannerColor, false);
    }

    private String fitSingleLine(String text, int maxWidth) {
        if (text == null || text.isEmpty() || this.font.width(text) <= maxWidth) {
            return text == null ? "" : text;
        }
        int ellipsisW = this.font.width("…");
        int targetW = Math.max(8, maxWidth - ellipsisW);
        return this.font.plainSubstrByWidth(text, targetW) + "…";
    }

    private void onDraftEdited(String value) {
        viewState.setDraftInput(value);
        refreshControlStates();
    }

    private void persistDraftFromInputBox() {
        if (this.inputBox != null) {
            viewState.setDraftInput(this.inputBox.getValue());
        }
    }

    private void handleOpenSettings() {
        persistDraftFromInputBox();
        UxClientHooks.openSettingsScreen(this);
    }

    private void handleSend() {
        persistDraftFromInputBox();
        DialogueViewState.SubmitOutcome outcome = viewState.submitDraft(actionPort, false);
        if (this.inputBox != null && !this.inputBox.getValue().equals(viewState.getDraftInput())) {
            this.inputBox.setValue(viewState.getDraftInput());
            this.inputBox.moveCursorToEnd(false);
        }
        if (outcome == DialogueViewState.SubmitOutcome.SENT
                || outcome == DialogueViewState.SubmitOutcome.LOCAL_CONTROL_HANDLED) {
            this.stickToBottom = true;
        }
        rebuildWrappedHistory(true);
        refreshControlStates();
        if (this.inputBox != null) {
            this.setFocused(this.inputBox);
        }
    }

    private void handleCancel() {
        viewState.cancelActiveRequest(actionPort);
        refreshControlStates();
        if (this.inputBox != null) {
            this.setFocused(this.inputBox);
        }
    }

    private void handleFollow() {
        viewState.issueLocalControl(actionPort, AllowedActionType.FOLLOW);
        this.stickToBottom = true;
        rebuildWrappedHistory(true);
        refreshControlStates();
        if (this.inputBox != null) {
            this.setFocused(this.inputBox);
        }
    }

    private void handleStay() {
        viewState.issueLocalControl(actionPort, AllowedActionType.STAY);
        this.stickToBottom = true;
        rebuildWrappedHistory(true);
        refreshControlStates();
        if (this.inputBox != null) {
            this.setFocused(this.inputBox);
        }
    }

    private void handleToggleMute() {
        viewState.toggleSilentMode(actionPort);
        this.stickToBottom = true;
        rebuildWrappedHistory(true);
        refreshControlStates();
        if (this.inputBox != null) {
            this.setFocused(this.inputBox);
        }
    }

    private void onViewStateChanged() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && !mc.isSameThread()) {
            mc.execute(this::applyStateUpdateOnClientThread);
            return;
        }
        applyStateUpdateOnClientThread();
    }

    private void applyStateUpdateOnClientThread() {
        if (this.inputBox != null && !this.inputBox.getValue().equals(viewState.getDraftInput())) {
            this.inputBox.setValue(viewState.getDraftInput());
            this.inputBox.moveCursorToEnd(false);
        }
        rebuildWrappedHistory(this.stickToBottom);
        refreshControlStates();
    }

    private void rebuildWrappedHistory(boolean snapToBottomIfSticky) {
        int textAreaW = Math.max(60, innerW - 14 - SCROLLBAR_WIDTH);
        this.lastLayoutTextWidth = textAreaW;

        List<RenderedLine> lines = new ArrayList<>();
        List<DialogueViewState.DialogueEntry> entries = viewState.getEntries();
        for (int i = 0; i < entries.size(); i++) {
            DialogueViewState.DialogueEntry entry = entries.get(i);
            int speakerColor = switch (entry.role()) {
                case ARIA -> COLOR_SPEAKER_ARIA;
                case PLAYER -> COLOR_SPEAKER_PLAYER;
                case SYSTEM -> COLOR_SPEAKER_SYSTEM;
                case ERROR -> COLOR_SPEAKER_ERROR;
            };
            int bodyColor = entry.role() == DialogueViewState.EntryRole.ERROR
                    ? COLOR_SPEAKER_ERROR
                    : (entry.role() == DialogueViewState.EntryRole.SYSTEM ? COLOR_TEXT_MUTED : COLOR_TEXT_MAIN);

            String header = entry.speaker() + "：";
            lines.add(new RenderedLine(header, speakerColor, true));

            List<String> wrapped = DialogueViewState.wrapText(entry.text(), textAreaW, this.font::width);
            for (String w : wrapped) {
                lines.add(new RenderedLine(w, bodyColor, false));
            }
            if (i + 1 < entries.size()) {
                lines.add(new RenderedLine("", COLOR_TEXT_MAIN, false));
            }
        }
        this.cachedLines = lines;

        int totalHeight = 12;
        for (RenderedLine line : lines) {
            totalHeight += line.text().isEmpty() ? ENTRY_GAP : LINE_HEIGHT;
        }
        int viewportH = Math.max(20, historyBottom - historyTop);
        this.maxScroll = Math.max(0, totalHeight - viewportH);
        if (snapToBottomIfSticky && this.stickToBottom) {
            this.scrollOffset = this.maxScroll;
        } else {
            this.scrollOffset = Math.max(0, Math.min(this.scrollOffset, this.maxScroll));
        }
    }

    private void scrollBy(int deltaPx) {
        if (maxScroll <= 0) {
            this.scrollOffset = 0;
            this.stickToBottom = true;
            return;
        }
        this.scrollOffset = Math.max(0, Math.min(this.maxScroll, this.scrollOffset + deltaPx));
        this.stickToBottom = (this.scrollOffset >= this.maxScroll - 4);
    }

    private void refreshControlStates() {
        if (this.sendButton != null) {
            boolean hasText = this.inputBox != null && !this.inputBox.getValue().trim().isEmpty();
            this.sendButton.active = hasText && !viewState.isPending();
        }
        if (this.cancelButton != null) {
            this.cancelButton.active = viewState.isPending();
        }
        if (this.muteButton != null) {
            this.muteButton.setMessage(getMuteButtonLabel());
        }
        // Quick local controls (follow/stay/mute) remain active even while backend is offline.
        if (this.followButton != null) {
            this.followButton.active = true;
        }
        if (this.stayButton != null) {
            this.stayButton.active = true;
        }
    }

    private Component getMuteButtonLabel() {
        return viewState.isSilentMode()
                ? Component.translatable("screen.aria.dialogue.unmute")
                : Component.translatable("screen.aria.dialogue.mute");
    }

    private static int getBadgeBackgroundColor(ConnectionState state) {
        if (state == null) {
            return 0xFF3A1E22;
        }
        return switch (state) {
            case CONNECTED_LIVE -> 0xFF153B2E;
            case CONNECTED_FAKE -> 0xFF1A2F4A;
            case DEGRADED -> 0xFF423015;
            case CONNECTING -> 0xFF28303D;
            case OFFLINE, DISCONNECTED -> 0xFF3A1E22;
        };
    }

    private static int getBadgeTextColor(ConnectionState state) {
        if (state == null) {
            return 0xFFFCA5A5;
        }
        return switch (state) {
            case CONNECTED_LIVE -> 0xFF6EE7B7;
            case CONNECTED_FAKE -> 0xFF93C5FD;
            case DEGRADED -> 0xFFFCD34D;
            case CONNECTING -> 0xFFCBD5E1;
            case OFFLINE, DISCONNECTED -> 0xFFFCA5A5;
        };
    }
}
