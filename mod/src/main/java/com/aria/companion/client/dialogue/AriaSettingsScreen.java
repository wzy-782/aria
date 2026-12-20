package com.aria.companion.client.dialogue;

import com.aria.companion.protocol.CloudConnectionTestResult.CloudConfigPort;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CredentialStorageMode;
import com.aria.companion.protocol.DialogueActionPort;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * Native vanilla-style Simplified Chinese cloud LLM settings screen (NeoForge 1.21.1).
 *
 * <p>Security invariants:
 * <ul>
 *   <li>NEVER auto-triggers {@code testConnectionAsync} on open or init.</li>
 *   <li>Masks the API key input with bullet characters by default and blocks narrator/clipboard leakage
 *       while masked.</li>
 *   <li>Wipes transient in-memory key buffers and restores default masking on save, clear, close,
 *       or screen removal.</li>
 * </ul>
 */
@OnlyIn(Dist.CLIENT)
public final class AriaSettingsScreen extends Screen {
    private static final int PAD = 10;
    private static final int ROW_HEIGHT = 18;
    private static final int COMPACT_ROW_HEIGHT = 16;
    private static final int ROW_STEP = 22;
    private static final int COMPACT_ROW_STEP = 19;
    private static final int LINE_HEIGHT = 11;
    private static final int SCROLLBAR_WIDTH = 4;

    private static final int COLOR_BACKDROP = 0x55000000;
    private static final int COLOR_PANEL_BG = 0xEA161B22;
    private static final int COLOR_PANEL_BORDER = 0xFF3A4A5E;
    private static final int COLOR_DIVIDER = 0xFF2B3645;
    private static final int COLOR_INFO_BG = 0xCC0F141B;
    private static final int COLOR_TITLE = 0xFFF2F5F8;
    private static final int COLOR_LABEL = 0xFFCBD5E1;
    private static final int COLOR_TEXT_MUTED = 0xFF98A6B8;
    private static final int COLOR_INFO = 0xFF93C5FD;
    private static final int COLOR_SUCCESS = 0xFF6EE7B7;
    private static final int COLOR_WARNING = 0xFFFCD34D;
    private static final int COLOR_ERROR = 0xFFFCA5A5;
    private static final int COLOR_SCROLL_TRACK = 0x44FFFFFF;
    private static final int COLOR_SCROLL_THUMB = 0xAA8BB4D9;

    private final Screen parentScreen;
    private final CloudConfigPort cloudConfigPort;
    private final DialogueActionPort actionPort;
    private final BooleanSupplier canSelectCompanionSupplier;
    private final SettingsViewState viewState;

    private Button companionsButton;
    private Button providerButton;
    private EditBox baseUrlBox;
    private EditBox modelIdBox;
    private EditBox apiKeyBox;
    private Button toggleMaskButton;
    private Button maxOutputTokensButton;
    private Button timeoutButton;
    private Button externalKnowledgeButton;
    private Button silentModeButton;
    private Button testButton;
    private Button saveButton;
    private Button clearButton;
    private Button backButton;

    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int innerX;
    private int innerW;
    private int labelColW;
    private int fieldX;
    private int fieldW;
    private int rowHeight = ROW_HEIGHT;
    private int providerRowY;
    private int baseUrlRowY;
    private int modelIdRowY;
    private int apiKeyRowY;
    private int limitsRowY;
    private int externalKnowledgeRowY;
    private int infoTop;
    private int infoBottom;

    private boolean syncingWidgets = false;
    private boolean returningToParent = false;
    private boolean openingChildScreen = false;
    private Boolean lastObservedSilentMode = null;
    private Boolean lastObservedCanSelect = null;
    private int tickCounter = 0;
    private int infoScrollOffset = 0;
    private int infoMaxScroll = 0;

    @OnlyIn(Dist.CLIENT)
    private record InfoLine(String text, int color, boolean shadow) {}

    public AriaSettingsScreen(Screen parentScreen, CloudConfigPort cloudConfigPort) {
        this(parentScreen, cloudConfigPort, null);
    }

    public AriaSettingsScreen(
            Screen parentScreen, CloudConfigPort cloudConfigPort, DialogueActionPort actionPort) {
        this(parentScreen, cloudConfigPort, actionPort, UxClientHooks::canSelectCompanion);
    }

    AriaSettingsScreen(
            Screen parentScreen,
            CloudConfigPort cloudConfigPort,
            DialogueActionPort actionPort,
            BooleanSupplier canSelectCompanionSupplier) {
        super(Component.translatable("screen.aria.settings.title"));
        this.parentScreen = parentScreen;
        this.cloudConfigPort = cloudConfigPort;
        this.actionPort = actionPort;
        this.canSelectCompanionSupplier =
                canSelectCompanionSupplier != null ? canSelectCompanionSupplier : () -> false;
        // Loads non-secret configuration only; NEVER triggers any network connection test.
        this.viewState = new SettingsViewState(cloudConfigPort);
    }

    @Override
    protected void init() {
        super.init();
        this.returningToParent = false;
        this.openingChildScreen = false;
        this.lastObservedCanSelect = null;
        if (this.viewState.isDisposed()) {
            this.viewState.reopen();
        }
        computeLayout();

        Component companionsLabel = Component.translatableWithFallback(
                "screen.aria.settings.companions", "旅伴");
        int companionsLabelW = this.font != null
                ? this.font.width(companionsLabel)
                : DialogueViewState.cjkVisualWidth(companionsLabel.getString()) * 5;
        int companionsBtnW = Math.clamp(companionsLabelW + 10, 32, 76);
        this.companionsButton = this.addRenderableWidget(
                Button.builder(companionsLabel, btn -> handleOpenCompanionSelect())
                        .bounds(innerX + innerW - companionsBtnW, panelY + 6, companionsBtnW, 14)
                        .build());

        int buttonRowY = panelY + panelH - 26;
        boolean compact = this.panelH < 256;
        this.rowHeight = compact ? COMPACT_ROW_HEIGHT : ROW_HEIGHT;
        int rowStep = compact ? COMPACT_ROW_STEP : ROW_STEP;
        this.providerRowY = panelY + (compact ? 30 : 32);
        this.baseUrlRowY = this.providerRowY + rowStep;
        this.modelIdRowY = this.baseUrlRowY + rowStep;
        this.apiKeyRowY = this.modelIdRowY + rowStep;
        this.limitsRowY = this.apiKeyRowY + rowStep;
        this.externalKnowledgeRowY = this.limitsRowY + rowStep;
        this.infoTop = this.externalKnowledgeRowY + this.rowHeight + (compact ? 5 : 6);
        this.infoBottom = Math.max(this.infoTop + 24, buttonRowY - 6);
        if (this.infoBottom > buttonRowY - 4) {
            this.infoBottom = Math.max(this.infoTop, buttonRowY - 4);
        }

        this.providerButton = this.addRenderableWidget(
                Button.builder(getProviderButtonLabel(), btn -> handleCyclePreset())
                        .bounds(fieldX, providerRowY, fieldW, this.rowHeight)
                        .build());

        this.baseUrlBox = new EditBox(
                this.font,
                fieldX,
                baseUrlRowY,
                fieldW,
                this.rowHeight,
                Component.translatable("screen.aria.settings.base_url"));
        this.baseUrlBox.setMaxLength(CloudProviderConfig.MAX_URL_LENGTH);
        this.baseUrlBox.setHint(Component.literal("https://api.openai.com/v1"));
        this.baseUrlBox.setResponder(this::onBaseUrlEdited);
        this.addRenderableWidget(this.baseUrlBox);

        this.modelIdBox = new EditBox(
                this.font,
                fieldX,
                modelIdRowY,
                fieldW,
                this.rowHeight,
                Component.translatable("screen.aria.settings.model_id"));
        this.modelIdBox.setMaxLength(CloudProviderConfig.MAX_MODEL_ID_LENGTH);
        this.modelIdBox.setHint(Component.literal(viewState.getModelIdHint()));
        this.modelIdBox.setResponder(this::onModelIdEdited);
        this.addRenderableWidget(this.modelIdBox);

        int toggleGap = 4;
        int toggleW = Math.max(38, Math.min(48, fieldW / 4));
        int keyBoxW = Math.max(60, fieldW - toggleW - toggleGap);

        this.apiKeyBox = new EditBox(
                this.font,
                fieldX,
                apiKeyRowY,
                keyBoxW,
                this.rowHeight,
                Component.translatable("screen.aria.settings.api_key")) {
            @Override
            protected MutableComponent createNarrationMessage() {
                // Never pass raw API key plaintext to Minecraft's accessibility narrator.
                return Component.translatable(
                        "gui.narrate.editBox",
                        this.getMessage(),
                        SettingsViewState.formatMaskedKey(this.getValue()));
            }

            @Override
            public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
                if (viewState.isMaskApiKey() && (Screen.isCopy(keyCode) || Screen.isCut(keyCode))) {
                    return true;
                }
                return super.keyPressed(keyCode, scanCode, modifiers);
            }
        };
        this.apiKeyBox.setMaxLength(SettingsViewState.MAX_API_KEY_LENGTH);
        this.apiKeyBox.setHint(Component.translatable("screen.aria.settings.api_key_placeholder"));
        this.apiKeyBox.setFormatter((text, firstCharIndex) -> FormattedCharSequence.forward(
                viewState.isMaskApiKey() ? SettingsViewState.formatMaskedKey(text) : text,
                Style.EMPTY));
        this.apiKeyBox.setResponder(this::onApiKeyEdited);
        this.addRenderableWidget(this.apiKeyBox);

        this.toggleMaskButton = this.addRenderableWidget(
                Button.builder(getMaskToggleLabel(), btn -> handleToggleMask())
                        .bounds(fieldX + keyBoxW + toggleGap, apiKeyRowY, toggleW, this.rowHeight)
                        .build());

        int halfGap = 4;
        int leftHalfW = Math.max(40, (innerW - halfGap) / 2);
        int rightHalfW = Math.max(40, innerW - leftHalfW - halfGap);
        int rightHalfX = innerX + leftHalfW + halfGap;

        this.maxOutputTokensButton = this.addRenderableWidget(
                Button.builder(getMaxOutputTokensButtonLabel(), btn -> handleCycleMaxOutputTokens())
                        .bounds(innerX, limitsRowY, leftHalfW, this.rowHeight)
                        .tooltip(Tooltip.create(Component.translatableWithFallback(
                                "screen.aria.settings.max_output_tokens_tooltip",
                                "点击切换单次回复的最大输出 Token 上限；点击「保存」后生效。")))
                        .build());

        this.timeoutButton = this.addRenderableWidget(
                Button.builder(getTimeoutButtonLabel(), btn -> handleCycleTimeout())
                        .bounds(rightHalfX, limitsRowY, rightHalfW, this.rowHeight)
                        .tooltip(Tooltip.create(Component.translatableWithFallback(
                                "screen.aria.settings.timeout_tooltip",
                                "点击切换单次云端请求的超时时间；点击「保存」后生效。")))
                        .build());

        this.externalKnowledgeButton = this.addRenderableWidget(
                Button.builder(getExternalKnowledgeButtonLabel(), btn -> handleToggleExternalKnowledge())
                        .bounds(innerX, externalKnowledgeRowY, leftHalfW, this.rowHeight)
                        .tooltip(Tooltip.create(Component.translatableWithFallback(
                                "screen.aria.settings.external_knowledge",
                                "联网查阅官方文档")))
                        .build());

        Boolean initialSilent = readSilentMode();
        this.silentModeButton = this.addRenderableWidget(
                Button.builder(getSilentModeButtonLabel(initialSilent), btn -> handleToggleSilentMode())
                        .bounds(rightHalfX, externalKnowledgeRowY, rightHalfW, this.rowHeight)
                        .tooltip(Tooltip.create(Component.translatableWithFallback(
                                "screen.aria.settings.silent_mode_tooltip",
                                "开启后暂停环境观察及对应云端调用，仅回复主动提问；立即生效，无需点保存（等同 /aria mute）。")))
                        .build());

        int btnGap = 6;
        int btnW = Math.max(54, (innerW - btnGap * 3) / 4);
        int lastBtnW = Math.max(54, innerW - btnW * 3 - btnGap * 3);
        int x0 = innerX;
        int x1 = x0 + btnW + btnGap;
        int x2 = x1 + btnW + btnGap;
        int x3 = x2 + btnW + btnGap;

        this.testButton = this.addRenderableWidget(
                Button.builder(getTestButtonLabel(), btn -> handleTestConnection())
                        .bounds(x0, buttonRowY, btnW, 20)
                        .build());

        this.saveButton = this.addRenderableWidget(
                Button.builder(Component.translatable("screen.aria.settings.save"), btn -> handleSave())
                        .bounds(x1, buttonRowY, btnW, 20)
                        .build());

        this.clearButton = this.addRenderableWidget(
                Button.builder(Component.translatable("screen.aria.settings.clear"), btn -> handleClear())
                        .bounds(x2, buttonRowY, btnW, 20)
                        .build());

        this.backButton = this.addRenderableWidget(
                Button.builder(Component.translatable("screen.aria.settings.back"), btn -> this.onClose())
                        .bounds(x3, buttonRowY, lastBtnW, 20)
                        .build());

        this.viewState.setChangeListener(this::onViewStateChanged);
        syncWidgetsFromViewState();
        refreshControlStates();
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
        this.tickCounter++;
        if (this.actionPort != null && this.silentModeButton != null) {
            Boolean current = readSilentMode();
            if (!Objects.equals(current, this.lastObservedSilentMode)) {
                applySilentModeButtonState(current);
            }
        }
        if (this.companionsButton != null) {
            boolean canSelect = readCanSelectCompanion();
            if (!Objects.equals(canSelect, this.lastObservedCanSelect)) {
                applyCompanionsButtonState(canSelect);
            }
        }
    }

    @Override
    public void onClose() {
        this.returningToParent = true;
        disposeAndClearInput();
        if (this.minecraft != null) {
            this.minecraft.setScreen(this.parentScreen);
        }
    }

    @Override
    public void removed() {
        disposeAndClearInput();
        if (!this.returningToParent
                && !this.openingChildScreen
                && this.parentScreen instanceof AriaDialogueScreen parent) {
            parent.onSettingsAbandoned();
        }
        super.removed();
    }

    void onChildScreenAbandoned() {
        this.openingChildScreen = false;
        if (this.parentScreen instanceof AriaDialogueScreen parent) {
            parent.onSettingsAbandoned();
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == InputConstants.KEY_ESCAPE) {
            this.onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseX >= innerX && mouseX <= innerX + innerW
                && mouseY >= infoTop && mouseY <= infoBottom
                && infoMaxScroll > 0) {
            int deltaPx = (int) Math.round(-scrollY * (LINE_HEIGHT * 2.0));
            this.infoScrollOffset = Math.max(0, Math.min(this.infoMaxScroll, this.infoScrollOffset + deltaPx));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void renderBackground(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        guiGraphics.fill(0, 0, this.width, this.height, COLOR_BACKDROP);
        guiGraphics.fill(panelX, panelY, panelX + panelW, panelY + panelH, COLOR_PANEL_BG);
        guiGraphics.renderOutline(panelX, panelY, panelW, panelH, COLOR_PANEL_BORDER);
        guiGraphics.fill(innerX, panelY + 26, innerX + innerW, panelY + 27, COLOR_DIVIDER);
        guiGraphics.fill(innerX, infoTop, innerX + innerW, infoBottom, COLOR_INFO_BG);
        guiGraphics.renderOutline(innerX, infoTop, innerW, infoBottom - infoTop, COLOR_DIVIDER);
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        renderHeader(guiGraphics);
        renderFieldLabels(guiGraphics);
        renderInfoPanel(guiGraphics);
    }

    private void computeLayout() {
        this.panelW = Math.min(456, Math.max(300, this.width - 24));
        if (this.panelW > this.width - 8) {
            this.panelW = Math.max(220, this.width - 8);
        }
        this.panelH = Math.min(340, Math.max(228, this.height - 16));
        if (this.panelH > this.height - 8) {
            this.panelH = Math.max(212, this.height - 8);
        }
        this.panelX = (this.width - this.panelW) / 2;
        this.panelY = (this.height - this.panelH) / 2;
        this.innerX = this.panelX + PAD;
        this.innerW = this.panelW - PAD * 2;
        this.labelColW = Math.min(144, Math.max(84, (int) (this.innerW * 0.34)));
        this.fieldX = this.innerX + this.labelColW + 6;
        this.fieldW = Math.max(100, this.innerW - this.labelColW - 6);
    }

    private void renderHeader(GuiGraphics guiGraphics) {
        String badgeText = getHeaderStatusBadgeText();
        int badgePadX = 6;
        int badgeW = this.font.width(badgeText) + badgePadX * 2;
        int badgeH = 14;
        int headerRight = (this.companionsButton != null && this.companionsButton.visible)
                ? this.companionsButton.getX() - 4
                : innerX + innerW;
        int badgeX = headerRight - badgeW;
        int badgeY = panelY + 6;

        int badgeBg = viewState.hasStoredCredentialForCurrentEndpoint()
                ? 0xFF153B2E
                : (viewState.isEndpointChangedWarning() ? 0xFF423015 : 0xFF28303D);
        int badgeFg = viewState.hasStoredCredentialForCurrentEndpoint()
                ? COLOR_SUCCESS
                : (viewState.isEndpointChangedWarning() ? COLOR_WARNING : COLOR_LABEL);
        guiGraphics.fill(badgeX, badgeY, badgeX + badgeW, badgeY + badgeH, badgeBg);
        guiGraphics.renderOutline(badgeX, badgeY, badgeW, badgeH, badgeFg);
        guiGraphics.drawString(this.font, badgeText, badgeX + badgePadX, badgeY + 3, badgeFg, false);

        int maxTitleW = Math.max(0, badgeX - innerX - 8);
        String fittedTitle = maxTitleW > 0
                ? fitSingleLine(Component.translatable("screen.aria.settings.title").getString(), maxTitleW)
                : "";
        if (!fittedTitle.isEmpty()) {
            guiGraphics.drawString(this.font, fittedTitle, innerX, panelY + 9, COLOR_TITLE, true);
        }
    }

    private String getHeaderStatusBadgeText() {
        if (viewState.getRuntimeMode() == NativeRuntimeMode.JAVA_OFFLINE_TEST) {
            return "离线测试模式";
        }
        if (viewState.hasStoredCredentialForCurrentEndpoint()) {
            return "已绑定会话密钥";
        }
        if (viewState.isEndpointChangedWarning()) {
            return "需重填密钥";
        }
        return "未配置密钥";
    }

    private void renderFieldLabels(GuiGraphics guiGraphics) {
        int maxW = Math.max(40, labelColW - 2);
        drawFieldLabel(guiGraphics, "screen.aria.settings.provider", providerRowY, maxW);
        drawFieldLabel(guiGraphics, "screen.aria.settings.base_url", baseUrlRowY, maxW);
        drawFieldLabel(guiGraphics, "screen.aria.settings.model_id", modelIdRowY, maxW);
        drawFieldLabel(guiGraphics, "screen.aria.settings.api_key", apiKeyRowY, maxW);
    }

    private void drawFieldLabel(GuiGraphics guiGraphics, String key, int rowY, int maxWidth) {
        String text = fitSingleLine(Component.translatable(key).getString(), maxWidth);
        guiGraphics.drawString(this.font, text, innerX, rowY + (this.rowHeight - 8) / 2, COLOR_LABEL, false);
    }

    private void renderInfoPanel(GuiGraphics guiGraphics) {
        int viewportH = Math.max(18, infoBottom - infoTop);
        int textX = innerX + 6;
        int textW = Math.max(60, innerW - 14 - SCROLLBAR_WIDTH);

        List<InfoLine> lines = buildInfoLines(textW);
        int totalH = 10 + lines.size() * LINE_HEIGHT;
        this.infoMaxScroll = Math.max(0, totalH - viewportH);
        this.infoScrollOffset = Math.max(0, Math.min(this.infoScrollOffset, this.infoMaxScroll));

        guiGraphics.enableScissor(innerX + 1, infoTop + 1, innerX + innerW - 1, infoBottom - 1);
        int y = infoTop + 5 - this.infoScrollOffset;
        for (InfoLine line : lines) {
            if (y + LINE_HEIGHT >= infoTop && y <= infoBottom) {
                if (!line.text().isEmpty()) {
                    guiGraphics.drawString(this.font, line.text(), textX, y, line.color(), line.shadow());
                }
            }
            y += LINE_HEIGHT;
        }
        guiGraphics.disableScissor();

        if (this.infoMaxScroll > 0 && viewportH > 12) {
            int trackX = innerX + innerW - SCROLLBAR_WIDTH - 2;
            int trackTop = infoTop + 3;
            int trackH = viewportH - 6;
            guiGraphics.fill(trackX, trackTop, trackX + SCROLLBAR_WIDTH, trackTop + trackH, COLOR_SCROLL_TRACK);

            int totalContentH = viewportH + this.infoMaxScroll;
            int thumbH = Math.min(
                    trackH, Math.max(14, (int) ((long) trackH * viewportH / Math.max(1, totalContentH))));
            int thumbRange = Math.max(1, trackH - thumbH);
            int thumbY = trackTop + (int) ((long) this.infoScrollOffset * thumbRange / Math.max(1, this.infoMaxScroll));
            guiGraphics.fill(trackX, thumbY, trackX + SCROLLBAR_WIDTH, thumbY + thumbH, COLOR_SCROLL_THUMB);
        }
    }

    List<String> getInfoLineTexts() {
        List<InfoLine> lines = buildInfoLines(Math.max(60, this.innerW - 14 - SCROLLBAR_WIDTH));
        List<String> out = new ArrayList<>(lines.size());
        for (InfoLine line : lines) {
            out.add(line.text());
        }
        return List.copyOf(out);
    }

    private List<InfoLine> buildInfoLines(int maxWidth) {
        List<InfoLine> out = new ArrayList<>();

        if (viewState.isEndpointChangedWarning()) {
            String warnText = Component.translatableWithFallback(
                    "screen.aria.settings.endpoint_changed_warn",
                    viewState.getEndpointWarningMessage()).getString();
            appendWrappedInfo(out, "⚠ " + warnText, maxWidth, COLOR_WARNING, false);
        }

        if (viewState.isTesting()) {
            int dots = (tickCounter / 8) % 3 + 1;
            String testingText = Component.translatable("screen.aria.settings.testing").getString()
                    + " " + "·".repeat(dots);
            appendWrappedInfo(out, testingText, maxWidth, COLOR_INFO, false);
        } else if (!viewState.getStatusMessage().isBlank()) {
            int statusColor = switch (viewState.getStatusTone()) {
                case SUCCESS -> COLOR_SUCCESS;
                case WARNING -> COLOR_WARNING;
                case ERROR -> COLOR_ERROR;
                case INFO -> COLOR_INFO;
            };
            appendWrappedInfo(out, viewState.getStatusMessage(), maxWidth, statusColor, false);
        }

        int credColor = viewState.hasStoredCredentialForCurrentEndpoint()
                ? COLOR_SUCCESS
                : (viewState.isEndpointChangedWarning() ? COLOR_WARNING : COLOR_TEXT_MUTED);
        appendWrappedInfo(out, viewState.getCredentialStatusSummaryZh(), maxWidth, credColor, false);

        String ambientInferenceNote = Component.translatableWithFallback(
                "screen.aria.settings.ambient_inference_note",
                viewState.getAmbientInferenceDisclosureZh()).getString();
        appendWrappedInfo(out, ambientInferenceNote, maxWidth, COLOR_LABEL, false);

        String storagePolicy = (viewState.getCredentialStorageMode() == CredentialStorageMode.SESSION_ONLY)
                ? Component.translatableWithFallback(
                        "screen.aria.settings.storage_session_only",
                        viewState.getStoragePolicyDescriptionZh()).getString()
                : viewState.getStoragePolicyDescriptionZh();
        appendWrappedInfo(out, storagePolicy, maxWidth, COLOR_TEXT_MUTED, false);

        String externalKnowledgeNote = Component.translatableWithFallback(
                "screen.aria.settings.external_knowledge_note",
                viewState.getExternalKnowledgeDisclosureZh()).getString();
        appendWrappedInfo(out, externalKnowledgeNote, maxWidth, COLOR_TEXT_MUTED, false);

        return out;
    }

    private void appendWrappedInfo(
            List<InfoLine> out, String text, int maxWidth, int color, boolean shadow) {
        List<String> wrappedLines = this.font != null
                ? DialogueViewState.wrapText(text, maxWidth, this.font::width)
                : DialogueViewState.wrapText(text, maxWidth, s -> DialogueViewState.cjkVisualWidth(s) * 5);
        for (String wrapped : wrappedLines) {
            out.add(new InfoLine(wrapped, color, shadow));
        }
    }

    private void onBaseUrlEdited(String value) {
        if (syncingWidgets) {
            return;
        }
        viewState.setBaseUrl(value);
        syncApiKeyWidgetFromViewState();
        refreshControlStates();
    }

    private void onModelIdEdited(String value) {
        if (syncingWidgets) {
            return;
        }
        viewState.setModelId(value);
        refreshControlStates();
    }

    private void onApiKeyEdited(String value) {
        if (syncingWidgets) {
            return;
        }
        viewState.setApiKeyInput(value);
        refreshControlStates();
    }

    private void handleOpenCompanionSelect() {
        if (this.minecraft == null || !readCanSelectCompanion()) {
            return;
        }
        CompanionSelectScreen child = new CompanionSelectScreen(this);
        this.openingChildScreen = true;
        try {
            this.minecraft.setScreen(child);
        } finally {
            if (this.minecraft.screen == this) {
                this.openingChildScreen = false;
            } else if (this.minecraft.screen != child) {
                onChildScreenAbandoned();
            }
        }
    }

    private void handleCyclePreset() {
        viewState.cyclePreset();
        syncWidgetsFromViewState();
        refreshControlStates();
    }

    private void handleToggleMask() {
        viewState.toggleMaskApiKey();
        refreshControlStates();
    }

    private void handleCycleMaxOutputTokens() {
        if (viewState.isTesting()) {
            return;
        }
        viewState.cycleMaxOutputTokens();
        refreshControlStates();
    }

    private void handleCycleTimeout() {
        if (viewState.isTesting()) {
            return;
        }
        viewState.cycleTimeoutMs();
        refreshControlStates();
    }

    private void handleToggleExternalKnowledge() {
        viewState.toggleExternalKnowledgeEnabled();
        refreshControlStates();
    }

    private void handleToggleSilentMode() {
        if (this.actionPort == null) {
            return;
        }
        try {
            boolean next = !this.actionPort.isSilentMode();
            this.actionPort.setSilentMode(next);
            boolean effective = this.actionPort.isSilentMode();
            UxClientHooks.syncSilentModeFromActionPort(this.actionPort, effective);
        } catch (RuntimeException ignored) {
            // Keep the settings UI responsive if the action port throws.
        }
        refreshControlStates();
    }

    private void handleTestConnection() {
        Executor uiExecutor = task -> {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.isSameThread()) {
                task.run();
            } else {
                mc.execute(task);
            }
        };
        viewState.testConnection(this.cloudConfigPort, uiExecutor);
        this.infoScrollOffset = 0;
        refreshControlStates();
    }

    private void handleSave() {
        boolean saved = viewState.save(this.cloudConfigPort);
        syncWidgetsFromViewState();
        this.infoScrollOffset = 0;
        refreshControlStates();
        if (saved) {
            UxClientHooks.syncDialogueConnectionFromCloudPort();
        }
    }

    private void handleClear() {
        viewState.clear(this.cloudConfigPort);
        syncWidgetsFromViewState();
        this.infoScrollOffset = 0;
        refreshControlStates();
        UxClientHooks.syncDialogueConnectionFromCloudPort();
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
        if (viewState.isDisposed()) {
            return;
        }
        syncApiKeyWidgetFromViewState();
        refreshControlStates();
    }

    private void syncWidgetsFromViewState() {
        this.syncingWidgets = true;
        try {
            if (this.baseUrlBox != null && !this.baseUrlBox.getValue().equals(viewState.getBaseUrl())) {
                this.baseUrlBox.setValue(viewState.getBaseUrl());
                this.baseUrlBox.moveCursorToEnd(false);
            }
            if (this.modelIdBox != null && !this.modelIdBox.getValue().equals(viewState.getModelId())) {
                this.modelIdBox.setValue(viewState.getModelId());
                this.modelIdBox.moveCursorToEnd(false);
            }
            if (this.apiKeyBox != null && !this.apiKeyBox.getValue().equals(viewState.getApiKeyInput())) {
                this.apiKeyBox.setValue(viewState.getApiKeyInput());
                this.apiKeyBox.moveCursorToEnd(false);
            }
        } finally {
            this.syncingWidgets = false;
        }
    }

    private void syncApiKeyWidgetFromViewState() {
        this.syncingWidgets = true;
        try {
            if (this.apiKeyBox != null && !this.apiKeyBox.getValue().equals(viewState.getApiKeyInput())) {
                this.apiKeyBox.setValue(viewState.getApiKeyInput());
                this.apiKeyBox.moveCursorToEnd(false);
            }
        } finally {
            this.syncingWidgets = false;
        }
    }

    private void refreshControlStates() {
        boolean testing = viewState.isTesting();
        if (this.providerButton != null) {
            this.providerButton.setMessage(getProviderButtonLabel());
            this.providerButton.active = !testing;
        }
        if (this.baseUrlBox != null) {
            this.baseUrlBox.setEditable(!testing);
        }
        if (this.modelIdBox != null) {
            this.modelIdBox.setHint(Component.literal(viewState.getModelIdHint()));
            this.modelIdBox.setEditable(!testing);
        }
        if (this.apiKeyBox != null) {
            this.apiKeyBox.setEditable(!testing);
        }
        if (this.toggleMaskButton != null) {
            this.toggleMaskButton.setMessage(getMaskToggleLabel());
        }
        if (this.maxOutputTokensButton != null) {
            this.maxOutputTokensButton.setMessage(getMaxOutputTokensButtonLabel());
            this.maxOutputTokensButton.active = !testing;
        }
        if (this.timeoutButton != null) {
            this.timeoutButton.setMessage(getTimeoutButtonLabel());
            this.timeoutButton.active = !testing;
        }
        if (this.externalKnowledgeButton != null) {
            this.externalKnowledgeButton.setMessage(getExternalKnowledgeButtonLabel());
            this.externalKnowledgeButton.active = !testing && !viewState.isExternalKnowledgeOverridden();
        }
        applySilentModeButtonState(readSilentMode());
        applyCompanionsButtonState(readCanSelectCompanion());
        if (this.testButton != null) {
            this.testButton.setMessage(getTestButtonLabel());
            this.testButton.active = !testing;
        }
        if (this.saveButton != null) {
            this.saveButton.active = !testing;
        }
        if (this.clearButton != null) {
            this.clearButton.active = !testing;
        }
        if (this.backButton != null) {
            this.backButton.active = true;
        }
    }

    private void disposeAndClearInput() {
        this.syncingWidgets = true;
        try {
            if (this.apiKeyBox != null) {
                this.apiKeyBox.setValue("");
            }
        } finally {
            this.syncingWidgets = false;
        }
        this.viewState.dispose();
    }

    private Component getProviderButtonLabel() {
        return Component.literal(viewState.getProviderPreset().displayNameZh() + " ⇄");
    }

    private Component getMaskToggleLabel() {
        return viewState.isMaskApiKey()
                ? Component.translatable("screen.aria.settings.toggle_mask_show")
                : Component.translatable("screen.aria.settings.toggle_mask_hide");
    }

    private boolean readCanSelectCompanion() {
        try {
            return this.canSelectCompanionSupplier.getAsBoolean();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private void applyCompanionsButtonState(boolean canSelect) {
        this.lastObservedCanSelect = canSelect;
        if (this.companionsButton != null) {
            this.companionsButton.active = canSelect;
            this.companionsButton.setTooltip(Tooltip.create(canSelect
                    ? Component.translatableWithFallback(
                            "screen.aria.settings.companions_tooltip", "查看并切换当前同行旅伴")
                    : Component.translatableWithFallback(
                            "screen.aria.settings.companions_tooltip_unavailable", "进入存档后可切换同行旅伴")));
        }
    }

    private Boolean readSilentMode() {
        if (this.actionPort == null) {
            return null;
        }
        try {
            return this.actionPort.isSilentMode();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private void applySilentModeButtonState(Boolean silent) {
        this.lastObservedSilentMode = silent;
        if (this.silentModeButton != null) {
            this.silentModeButton.setMessage(getSilentModeButtonLabel(silent));
            // Keep mute usable even while a connection test is running.
            this.silentModeButton.active = silent != null;
        }
    }

    private Component getMaxOutputTokensButtonLabel() {
        return Component.translatableWithFallback(
                "screen.aria.settings.max_output_tokens",
                "输出上限：%s",
                Integer.toString(viewState.getMaxOutputTokens()));
    }

    private Component getTimeoutButtonLabel() {
        return Component.translatableWithFallback(
                "screen.aria.settings.timeout",
                "超时：%s 秒",
                SettingsViewState.formatTimeoutSeconds(viewState.getTimeoutMs()));
    }

    private Component getExternalKnowledgeButtonLabel() {
        return Component.translatableWithFallback(
                viewState.getExternalKnowledgeToggleLabelKey(),
                "联网文档：" + viewState.getExternalKnowledgeToggleLabelZh());
    }

    private Component getSilentModeButtonLabel(Boolean silent) {
        if (silent == null) {
            return Component.translatableWithFallback(
                    "screen.aria.settings.silent_mode_unavailable", "免打扰：不可用");
        }
        return silent
                ? Component.translatableWithFallback("screen.aria.settings.silent_mode_on", "免打扰：已开启")
                : Component.translatableWithFallback("screen.aria.settings.silent_mode_off", "免打扰：已关闭");
    }

    private Component getTestButtonLabel() {
        return viewState.isTesting()
                ? Component.translatable("screen.aria.settings.testing")
                : Component.translatable("screen.aria.settings.test");
    }

    private String fitSingleLine(String text, int maxWidth) {
        if (text == null || text.isEmpty() || this.font.width(text) <= maxWidth) {
            return text == null ? "" : text;
        }
        int ellipsisW = this.font.width("…");
        if (maxWidth <= ellipsisW) {
            return "";
        }
        int targetW = maxWidth - ellipsisW;
        return this.font.plainSubstrByWidth(text, targetW) + "…";
    }
}
