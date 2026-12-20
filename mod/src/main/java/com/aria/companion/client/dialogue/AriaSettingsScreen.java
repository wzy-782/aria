package com.aria.companion.client.dialogue;

import com.aria.companion.protocol.CloudConnectionTestResult.CloudConfigPort;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CredentialStorageMode;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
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
    private static final int ROW_STEP = 24;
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
    private final SettingsViewState viewState;

    private Button providerButton;
    private EditBox baseUrlBox;
    private EditBox modelIdBox;
    private EditBox apiKeyBox;
    private Button toggleMaskButton;
    private Button externalKnowledgeButton;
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
    private int providerRowY;
    private int baseUrlRowY;
    private int modelIdRowY;
    private int apiKeyRowY;
    private int externalKnowledgeRowY;
    private int infoTop;
    private int infoBottom;

    private boolean syncingWidgets = false;
    private boolean returningToParent = false;
    private int tickCounter = 0;
    private int infoScrollOffset = 0;
    private int infoMaxScroll = 0;

    @OnlyIn(Dist.CLIENT)
    private record InfoLine(String text, int color, boolean shadow) {}

    public AriaSettingsScreen(Screen parentScreen, CloudConfigPort cloudConfigPort) {
        super(Component.translatable("screen.aria.settings.title"));
        this.parentScreen = parentScreen;
        this.cloudConfigPort = cloudConfigPort;
        // Loads non-secret configuration only; NEVER triggers any network connection test.
        this.viewState = new SettingsViewState(cloudConfigPort);
    }

    @Override
    protected void init() {
        super.init();
        this.returningToParent = false;
        computeLayout();

        int buttonRowY = panelY + panelH - 26;
        boolean compact = this.panelH < 256;
        int rowStep = compact ? 21 : ROW_STEP;
        this.providerRowY = panelY + (compact ? 31 : 33);
        this.baseUrlRowY = this.providerRowY + rowStep;
        this.modelIdRowY = this.baseUrlRowY + rowStep;
        this.apiKeyRowY = this.modelIdRowY + rowStep;
        this.externalKnowledgeRowY = this.apiKeyRowY + rowStep;
        this.infoTop = this.externalKnowledgeRowY + ROW_HEIGHT + (compact ? 6 : 8);
        this.infoBottom = Math.max(this.infoTop + 24, buttonRowY - 6);
        if (this.infoBottom > buttonRowY - 4) {
            this.infoBottom = Math.max(this.infoTop, buttonRowY - 4);
        }

        this.providerButton = this.addRenderableWidget(
                Button.builder(getProviderButtonLabel(), btn -> handleCyclePreset())
                        .bounds(fieldX, providerRowY, fieldW, ROW_HEIGHT)
                        .build());

        this.baseUrlBox = new EditBox(
                this.font,
                fieldX,
                baseUrlRowY,
                fieldW,
                ROW_HEIGHT,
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
                ROW_HEIGHT,
                Component.translatable("screen.aria.settings.model_id"));
        this.modelIdBox.setMaxLength(CloudProviderConfig.MAX_MODEL_ID_LENGTH);
        this.modelIdBox.setHint(Component.literal("gpt-4.1-mini"));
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
                ROW_HEIGHT,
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
                        .bounds(fieldX + keyBoxW + toggleGap, apiKeyRowY, toggleW, ROW_HEIGHT)
                        .build());

        this.externalKnowledgeButton = this.addRenderableWidget(
                Button.builder(getExternalKnowledgeButtonLabel(), btn -> handleToggleExternalKnowledge())
                        .bounds(fieldX, externalKnowledgeRowY, fieldW, ROW_HEIGHT)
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
        if (!this.returningToParent && this.parentScreen instanceof AriaDialogueScreen parent) {
            parent.onSettingsAbandoned();
        }
        super.removed();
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
        int badgeX = innerX + innerW - badgeW;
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

        int maxTitleW = Math.max(36, badgeX - innerX - 8);
        String fittedTitle = fitSingleLine(
                Component.translatable("screen.aria.settings.title").getString(), maxTitleW);
        guiGraphics.drawString(this.font, fittedTitle, innerX, panelY + 9, COLOR_TITLE, true);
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
        drawFieldLabel(guiGraphics, "screen.aria.settings.external_knowledge", externalKnowledgeRowY, maxW);
    }

    private void drawFieldLabel(GuiGraphics guiGraphics, String key, int rowY, int maxWidth) {
        String text = fitSingleLine(Component.translatable(key).getString(), maxWidth);
        guiGraphics.drawString(this.font, text, innerX, rowY + 5, COLOR_LABEL, false);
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
            int thumbH = Math.max(14, (int) ((long) trackH * viewportH / Math.max(1, totalContentH)));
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

    private void handleCyclePreset() {
        viewState.cyclePreset();
        syncWidgetsFromViewState();
        refreshControlStates();
    }

    private void handleToggleMask() {
        viewState.toggleMaskApiKey();
        refreshControlStates();
    }

    private void handleToggleExternalKnowledge() {
        viewState.toggleExternalKnowledgeEnabled();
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
            this.modelIdBox.setEditable(!testing);
        }
        if (this.apiKeyBox != null) {
            this.apiKeyBox.setEditable(!testing);
        }
        if (this.toggleMaskButton != null) {
            this.toggleMaskButton.setMessage(getMaskToggleLabel());
        }
        if (this.externalKnowledgeButton != null) {
            this.externalKnowledgeButton.setMessage(getExternalKnowledgeButtonLabel());
            this.externalKnowledgeButton.active = !testing && !viewState.isExternalKnowledgeOverridden();
        }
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

    private Component getExternalKnowledgeButtonLabel() {
        return Component.translatableWithFallback(
                viewState.getExternalKnowledgeToggleLabelKey(),
                viewState.getExternalKnowledgeToggleLabelZh());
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
        int targetW = Math.max(8, maxWidth - ellipsisW);
        return this.font.plainSubstrByWidth(text, targetW) + "…";
    }
}
