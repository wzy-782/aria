package com.aria.companion.client.dialogue;

import com.aria.companion.client.dialogue.DialogueSplitLayout.Rect;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.CloudConnectionTestResult;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.DialogueActionPort;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.PinnedCrosshairTarget;
import com.aria.companion.protocol.SessionContext;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.lwjgl.glfw.GLFW;

/**
 * Private right-docked Chinese dialogue overlay for Aria (NeoForge 1.21.1).
 * Leaves the left world viewport crisp and undimmed, never pauses gameplay, and never sends
 * private conversation to Minecraft's public chat system.
 */
@OnlyIn(Dist.CLIENT)
public final class AriaDialogueScreen extends Screen {
    private static final int LINE_HEIGHT = 11;
    static final int NARRATION_LINE_HEIGHT = 10;
    private static final int DEFAULT_FONT_LINE_HEIGHT = 9;
    private static final int FALLBACK_CHAR_UNIT_PX = 5;
    private static final int ENTRY_GAP = 6;
    private static final int SCROLLBAR_WIDTH = 4;

    private static final int COLOR_PANEL_BG = 0xEA161B22;
    private static final int COLOR_PANEL_BORDER = 0xFF3A4A5E;
    private static final int COLOR_DIVIDER = 0xFF2B3645;
    private static final int COLOR_HISTORY_BG = 0xCC0F141B;
    private static final int COLOR_ONBOARDING_BG = 0xCC262118;
    private static final int COLOR_ONBOARDING_BORDER = 0xFF8A6A2F;
    private static final int COLOR_PIN_BG = 0xCC182230;
    private static final int COLOR_PIN_BORDER = 0xFF4A6B8A;
    private static final int COLOR_PIN_TEXT = 0xFFCBD5E1;
    private static final int COLOR_TITLE = 0xFFF2F5F8;
    private static final int COLOR_TEXT_MAIN = 0xFFE6EDF3;
    private static final int COLOR_TEXT_MUTED = 0xFF98A6B8;
    static final int COLOR_TEXT_NARRATION = 0xFF8E9BAE;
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
    private final DialogueOpenOrigin openOrigin;
    private final Supplier<CloudConnectionTestResult.CloudConfigPort> cloudPortSupplier;
    private final Supplier<CompanionHudSnapshot> snapshotSupplier;
    private final Consumer<Screen> openSettingsAction;
    private final Runnable openEquipmentAction;
    private final DialogueCameraController cameraController;
    private final Runnable stateListener = this::onViewStateChanged;

    private EditBox inputBox;
    private Button settingsButton;
    private Button closeButton;
    private Button onboardingButton;
    private Button modeToggleButton;
    private Button summonButton;
    private Button equipmentButton;
    private Button pinClearButton;
    private Button cancelButton;
    private Button sendButton;

    private DialogueSplitLayout layout;
    private DialogueViewState.OnboardingState onboardingState = DialogueViewState.OnboardingState.NONE;
    private CompanionHudSnapshot companionSnapshot = CompanionHudSnapshot.absentDefault();
    private String lastOnboardingTooltipText = null;
    private String lastModeToggleTooltipText = null;
    private String lastEquipmentTooltipText = null;
    private String lastPinClearTooltipText = null;
    private String lastPlaceholderSpeaker = null;
    private int lastPlaceholderInnerWidth = -1;

    private int scrollOffset = 0;
    private int maxScroll = 0;
    private boolean stickToBottom = true;
    private int tickCounter = 0;
    private boolean enterHeld = false;
    private boolean syncingInputBox = false;
    private boolean refreshingContext = false;
    private boolean historyRebuildPending = false;
    private boolean attached = false;
    private boolean transitioningToSettings = false;
    private boolean inPersonFocusEligible;
    private boolean dialogueFocusHeld = false;
    private SessionContext focusSession = null;
    private long focusSessionGeneration = -1L;
    private String focusCompanionId = null;
    private long focusLifecycleEpoch = -1L;
    private List<RenderedLine> cachedLines = List.of();
    private int lastLayoutTextWidth = -1;

    @OnlyIn(Dist.CLIENT)
    private record RenderedLine(String text, int color, boolean isHeader, boolean compact) {}

    public AriaDialogueScreen(DialogueViewState viewState, DialogueActionPort actionPort) {
        this(viewState, actionPort, DialogueOpenOrigin.KEYBOARD);
    }

    public AriaDialogueScreen(
            DialogueViewState viewState, DialogueActionPort actionPort, DialogueOpenOrigin origin) {
        this(
                viewState,
                actionPort,
                origin,
                UxClientHooks::getCloudConfigPort,
                UxClientHooks::getCurrentCompanionSnapshot,
                UxClientHooks::openSettingsScreen,
                UxClientHooks.getCameraController());
    }

    AriaDialogueScreen(
            DialogueViewState viewState,
            DialogueActionPort actionPort,
            DialogueOpenOrigin origin,
            Supplier<CloudConnectionTestResult.CloudConfigPort> cloudPortSupplier,
            Supplier<CompanionHudSnapshot> snapshotSupplier,
            Consumer<Screen> openSettingsAction,
            DialogueCameraController cameraController) {
        this(
                viewState,
                actionPort,
                origin,
                cloudPortSupplier,
                snapshotSupplier,
                openSettingsAction,
                cameraController,
                UxClientHooks::requestOpenEquipment);
    }

    AriaDialogueScreen(
            DialogueViewState viewState,
            DialogueActionPort actionPort,
            DialogueOpenOrigin origin,
            Supplier<CloudConnectionTestResult.CloudConfigPort> cloudPortSupplier,
            Supplier<CompanionHudSnapshot> snapshotSupplier,
            Consumer<Screen> openSettingsAction,
            DialogueCameraController cameraController,
            Runnable openEquipmentAction) {
        super(Component.translatableWithFallback("screen.aria.dialogue.title", "Aria · 冒险同行"));
        this.viewState = Objects.requireNonNull(viewState, "viewState");
        this.actionPort = actionPort;
        this.openOrigin = origin != null ? origin : DialogueOpenOrigin.KEYBOARD;
        this.cloudPortSupplier = cloudPortSupplier != null ? cloudPortSupplier : () -> null;
        this.snapshotSupplier = snapshotSupplier;
        this.openSettingsAction = openSettingsAction != null ? openSettingsAction : screen -> {};
        this.openEquipmentAction = openEquipmentAction != null ? openEquipmentAction : () -> {};
        this.cameraController = cameraController;
        this.inPersonFocusEligible = (this.openOrigin == DialogueOpenOrigin.IN_PERSON);
        this.layout = DialogueSplitLayout.compute(0, 0, false);
    }

    DialogueOpenOrigin getOpenOrigin() {
        return this.openOrigin;
    }

    DialogueSplitLayout getLayout() {
        return this.layout;
    }

    int getWorldViewportWidth() {
        return this.layout != null ? this.layout.worldViewport().width() : 0;
    }

    DialogueViewState.OnboardingState getOnboardingState() {
        return this.onboardingState;
    }

    CompanionHudSnapshot getCompanionSnapshot() {
        return this.companionSnapshot;
    }

    Button getPinClearButton() {
        return this.pinClearButton;
    }

    String getPinChipLabelText() {
        String safeLabel = resolvePinSafeLabel();
        if (safeLabel.isEmpty()) {
            return "";
        }
        return Component.translatableWithFallback("screen.aria.dialogue.pin_chip", "目标：%s", safeLabel)
                .getString();
    }

    void markFocusInvalidated() {
        this.dialogueFocusHeld = false;
        this.inPersonFocusEligible = false;
    }

    void onSettingsAbandoned() {
        this.transitioningToSettings = false;
        this.inPersonFocusEligible = false;
        if (this.dialogueFocusHeld) {
            releaseInPersonFocus(true);
        }
        if (viewState.isChangeListener(null)) {
            viewState.clearPinnedTarget();
        }
    }

    void ensureInPersonFocus() {
        if (this.openOrigin != DialogueOpenOrigin.IN_PERSON || this.dialogueFocusHeld) {
            return;
        }
        if (!this.attached) {
            syncCompanionSnapshot(false);
            if (this.focusLifecycleEpoch < 0L) {
                captureInitialFocusAnchor();
            }
        }
        updateDialogueFocus();
    }

    int getScrollOffset() {
        return this.scrollOffset;
    }

    int getMaxScroll() {
        return this.maxScroll;
    }

    List<String> getCachedLineTexts() {
        List<String> out = new ArrayList<>(this.cachedLines.size());
        for (RenderedLine line : this.cachedLines) {
            out.add(line.text());
        }
        return List.copyOf(out);
    }

    @Override
    public Component getTitle() {
        return Component.translatableWithFallback(
                "screen.aria.dialogue.title_speaker", "%s · 同行", resolveSpeakerName());
    }

    String getHeaderTitleText() {
        return getTitle().getString();
    }

    String getOnboardingText() {
        return switch (this.onboardingState) {
            case NONE -> "";
            case UNCONFIGURED_SESSION_KEY -> Component.translatableWithFallback(
                            "screen.aria.dialogue.onboarding_unconfigured",
                            "未配置云端 API（密钥仅存本次会话）；外部文档在设置中单独开关。")
                    .getString();
            case CONFIGURED_DEGRADED -> Component.translatableWithFallback(
                            "screen.aria.dialogue.onboarding_degraded",
                            "云端暂不可用（密钥仅存本次会话），请在设置中检查。")
                    .getString();
            case LEGACY_OFFLINE -> Component.translatableWithFallback(
                            "screen.aria.dialogue.onboarding_legacy_offline",
                            "当前未连接推理服务，可在设置中查看。")
                    .getString();
        };
    }

    String getStatusBannerText() {
        if (viewState.isPending()) {
            int dots = (tickCounter / 8) % 3 + 1;
            String pendingStatus = viewState.getPendingStatusText();
            String base = !pendingStatus.isBlank()
                    ? Component.translatableWithFallback(
                                    "screen.aria.dialogue.pending_status_speaker",
                                    "%s %s",
                                    resolveSpeakerName(),
                                    pendingStatus)
                            .getString()
                    : Component.translatableWithFallback(
                                    "screen.aria.dialogue.pending_speaker", "%s 正在思考…", resolveSpeakerName())
                            .getString();
            return base + " " + "·".repeat(dots);
        }
        if (viewState.isOffline()) {
            return Component.translatableWithFallback(
                            "screen.aria.dialogue.offline", "尚未就绪：跟随/停留等本地控制仍可正常使用。")
                    .getString();
        }
        if (!viewState.getStatusNotice().isBlank()) {
            if (viewState.isLocalControlUnavailableNotice()) {
                return Component.translatableWithFallback(
                                "screen.aria.dialogue.local_control_unavailable",
                                viewState.getStatusNotice().replace("%", "%%"),
                                AriaClientKeybinds.getSummonKeyLabel())
                        .getString();
            }
            return viewState.getStatusNotice();
        }
        if (viewState.isSilentMode()) {
            return Component.translatableWithFallback(
                            "screen.aria.dialogue.silent_active_speaker",
                            "免打扰已开启：%s 仅回复你的主动提问。",
                            resolveSpeakerName())
                    .getString();
        }
        return Component.translatableWithFallback(
                        "screen.aria.dialogue.footer_tip", "Esc 关闭面板（不暂停游戏）· Enter 发送")
                .getString();
    }

    static String formatCompanionStatusText(CompanionHudSnapshot snapshot) {
        return formatCompanionStatusText(snapshot, null);
    }

    static String formatCompanionStatusText(CompanionHudSnapshot snapshot, CompanionMood fallbackMood) {
        if (snapshot == null || !snapshot.present()) {
            return Component.translatableWithFallback(
                            "screen.aria.dialogue.status_absent", "未在附近 · 可点「呼唤」")
                    .getString();
        }
        List<String> parts = new ArrayList<>(3);
        if (snapshot.hasHealth()
                && snapshot.health() != null
                && snapshot.maxHealth() != null
                && Float.isFinite(snapshot.health())
                && Float.isFinite(snapshot.maxHealth())
                && snapshot.maxHealth() > 0.0F) {
            int maxHp = Math.max(1, (int) Math.ceil(snapshot.maxHealth()));
            int hp = Math.max(0, Math.min(maxHp, (int) Math.ceil(snapshot.health())));
            parts.add(Component.translatableWithFallback(
                            "screen.aria.dialogue.status_hp",
                            "HP %s/%s",
                            Integer.toString(hp),
                            Integer.toString(maxHp))
                    .getString());
        }
        String modeLabel = formatModeLabel(snapshot.modeId());
        if (modeLabel != null && !modeLabel.isEmpty()) {
            parts.add(modeLabel);
        }
        String moodLabel = formatMoodLabel(snapshot.moodId());
        if ((moodLabel == null || moodLabel.isEmpty()) && fallbackMood != null) {
            moodLabel = formatMoodLabel(fallbackMood.id());
        }
        if (moodLabel != null && !moodLabel.isEmpty()) {
            parts.add(moodLabel);
        }
        return String.join(" · ", parts);
    }

    static String formatVerifiedActionReceipt(String speaker, AllowedActionType action) {
        if (action == null) {
            return "";
        }
        String sanitized = OverheadBubbleState.sanitizeSingleLine(speaker);
        String safeSpeaker = sanitized.isEmpty() ? "Aria" : sanitized;
        return switch (action) {
            case FOLLOW -> Component.translatableWithFallback(
                            "screen.aria.dialogue.receipt_follow", "%s 开始跟随", safeSpeaker)
                    .getString();
            case STAY -> Component.translatableWithFallback(
                            "screen.aria.dialogue.receipt_stay", "%s 留在原地，不再跟随", safeSpeaker)
                    .getString();
            case LOOK_AT_PLAYER -> Component.translatableWithFallback(
                            "screen.aria.dialogue.receipt_look_at_player", "%s 看向了你", safeSpeaker)
                    .getString();
            default -> "";
        };
    }

    @Override
    protected void init() {
        super.init();
        this.transitioningToSettings = false;
        this.enterHeld = false;
        this.attached = false;
        this.historyRebuildPending = false;
        this.lastOnboardingTooltipText = null;
        this.lastModeToggleTooltipText = null;
        this.lastEquipmentTooltipText = null;
        this.lastPinClearTooltipText = null;
        this.lastPlaceholderSpeaker = null;
        this.lastPlaceholderInnerWidth = -1;
        viewState.clearChangeListener(this.stateListener);

        viewState.syncFromActionPort(actionPort);
        CloudConnectionTestResult.CloudConfigPort cloudPort = this.cloudPortSupplier.get();
        if (cloudPort != null
                && cloudPort.runtimeMode() == NativeRuntimeMode.JAVA_LIVE
                && viewState.getCurrentSession().isPresent()) {
            // Avoid reading port status details so opening/onboarding never touches status text or secrets.
            viewState.syncFromCloudPort(cloudPort.currentConnectionState());
        }

        syncCompanionSnapshot(true);
        if (this.openOrigin == DialogueOpenOrigin.IN_PERSON && this.focusLifecycleEpoch < 0L) {
            captureInitialFocusAnchor();
        }
        this.onboardingState = DialogueViewState.resolveOnboardingState(cloudPort, viewState.getConnectionState());
        boolean showOnboarding = this.onboardingState != DialogueViewState.OnboardingState.NONE;
        boolean showPinChip = hasValidPinnedTarget();
        this.layout = computeCurrentLayout(showOnboarding, showPinChip);

        Rect settingsRect = this.layout.settingsButton();
        this.settingsButton = this.addRenderableWidget(
                Button.builder(settingsTextComponent(), btn -> handleOpenSettings())
                        .bounds(settingsRect.x(), settingsRect.y(), settingsRect.width(), settingsRect.height())
                        .build());

        Rect closeRect = this.layout.closeButton();
        this.closeButton = this.addRenderableWidget(
                Button.builder(getCloseButtonLabel(this.layout.compact()), btn -> this.onClose())
                        .bounds(closeRect.x(), closeRect.y(), closeRect.width(), closeRect.height())
                        .tooltip(this.layout.compact() ? Tooltip.create(closeTextComponent()) : null)
                        .build());

        Rect onbRect = this.layout.onboardingButton();
        this.onboardingButton = this.addRenderableWidget(
                Button.builder(
                                Component.translatableWithFallback("screen.aria.dialogue.setup_api", "配置 API"),
                                btn -> handleOpenSettings())
                        .bounds(onbRect.x(), onbRect.y(), onbRect.width(), onbRect.height())
                        .build());

        Rect modeToggleRect = this.layout.modeToggleButton();
        this.modeToggleButton = this.addRenderableWidget(
                Button.builder(
                                getModeToggleLabel(resolveEffectiveCompanionMode()),
                                btn -> handleToggleMode())
                        .bounds(modeToggleRect.x(), modeToggleRect.y(), modeToggleRect.width(), modeToggleRect.height())
                        .build());

        Rect summonRect = this.layout.summonButton();
        this.summonButton = this.addRenderableWidget(
                Button.builder(
                                Component.translatableWithFallback("screen.aria.dialogue.summon", "呼唤"),
                                btn -> handleSummon())
                        .bounds(summonRect.x(), summonRect.y(), summonRect.width(), summonRect.height())
                        .build());

        Rect equipmentRect = this.layout.equipmentButton();
        this.equipmentButton = this.addRenderableWidget(
                Button.builder(
                                Component.translatableWithFallback("screen.aria.dialogue.equipment", "装备"),
                                btn -> handleOpenEquipment())
                        .bounds(equipmentRect.x(), equipmentRect.y(), equipmentRect.width(), equipmentRect.height())
                        .build());

        Rect pinClearRect = this.layout.pinClearButton();
        this.pinClearButton = this.addRenderableWidget(
                Button.builder(Component.literal("×"), btn -> handleClearPin())
                        .bounds(pinClearRect.x(), pinClearRect.y(), pinClearRect.width(), pinClearRect.height())
                        .build());

        Rect inputRect = this.layout.inputBox();
        Component placeholder = placeholderComponent(resolveSpeakerName());
        this.inputBox = new EditBox(
                this.font,
                inputRect.x(),
                inputRect.y(),
                inputRect.width(),
                inputRect.height(),
                placeholder);
        this.inputBox.setMaxLength(DialogueViewState.MAX_DRAFT_LENGTH);
        updateInputPlaceholder();
        this.syncingInputBox = true;
        try {
            this.inputBox.setValue(viewState.getDraftInput());
            this.inputBox.moveCursorToEnd(false);
        } finally {
            this.syncingInputBox = false;
        }
        this.inputBox.setResponder(this::onDraftEdited);
        this.addRenderableWidget(this.inputBox);

        Rect cancelRect = this.layout.cancelButton();
        this.cancelButton = this.addRenderableWidget(
                Button.builder(
                                Component.translatableWithFallback("screen.aria.dialogue.cancel", "取消"),
                                btn -> handleCancel())
                        .bounds(cancelRect.x(), cancelRect.y(), cancelRect.width(), cancelRect.height())
                        .build());

        Rect sendRect = this.layout.sendButton();
        this.sendButton = this.addRenderableWidget(
                Button.builder(
                                Component.translatableWithFallback("screen.aria.dialogue.send", "发送"),
                                btn -> handleSend())
                        .bounds(sendRect.x(), sendRect.y(), sendRect.width(), sendRect.height())
                        .build());

        this.attached = true;
        viewState.setChangeListener(this.stateListener);

        rebuildWrappedHistory(true);
        refreshControlStates();
        this.setFocused(this.inputBox);
        updateDialogueFocus();
    }

    @Override
    protected void setInitialFocus() {
        if (this.inputBox != null) {
            this.setInitialFocus(this.inputBox);
        }
    }

    @Override
    public boolean isPauseScreen() {
        // Keep the world alive while chatting so the companion can move and closing never freezes gameplay.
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
        boolean layoutChanged = refreshDynamicContext();
        boolean switched = this.historyRebuildPending;
        this.historyRebuildPending = false;
        if (layoutChanged) {
            applyLayoutToWidgets();
        }
        if (switched) {
            this.stickToBottom = true;
            rebuildWrappedHistory(true);
        } else if (layoutChanged) {
            rebuildWrappedHistory(this.stickToBottom);
        }
        updateInputPlaceholder();
        refreshControlStates();
        updateDialogueFocus();
    }

    @Override
    public void resize(Minecraft minecraft, int width, int height) {
        if (this.attached) {
            persistDraftFromInputBox();
        }
        if (this.cameraController != null) {
            this.cameraController.onScreenResized(this, width, height);
        }
        super.resize(minecraft, width, height);
    }

    @Override
    public void onClose() {
        boolean wasAttached = this.attached;
        this.transitioningToSettings = false;
        this.enterHeld = false;
        this.attached = false;
        if (wasAttached) {
            persistDraftFromInputBox();
        }
        boolean wasCurrent = viewState.isChangeListener(this.stateListener);
        viewState.clearChangeListener(this.stateListener);
        if (wasCurrent) {
            viewState.clearPinnedTarget();
        }
        releaseInPersonFocus(true);
        if (this.cameraController != null) {
            this.cameraController.onScreenClosed(this);
        }
        if (this.minecraft != null) {
            super.onClose();
        }
    }

    @Override
    public void removed() {
        boolean wasAttached = this.attached;
        this.enterHeld = false;
        this.attached = false;
        if (wasAttached) {
            persistDraftFromInputBox();
        }
        boolean wasCurrent = viewState.isChangeListener(this.stateListener);
        viewState.clearChangeListener(this.stateListener);
        if (wasCurrent && !this.transitioningToSettings) {
            viewState.clearPinnedTarget();
        }
        releaseInPersonFocus(!this.transitioningToSettings);
        if (this.cameraController != null) {
            this.cameraController.onScreenClosed(this);
        }
        super.removed();
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == InputConstants.KEY_C
                && isControlHeld(modifiers)
                && isShiftHeld(modifiers)
                && !isAltHeld(modifiers)) {
            return handleCopyTranscript();
        }
        // Screen.keyPressed handles ESC before delegating to the focused child; give an EditBox IME hook first shot.
        if (keyCode == InputConstants.KEY_ESCAPE
                && this.inputBox != null
                && this.inputBox.isFocused()
                && this.inputBox.keyPressed(keyCode, scanCode, modifiers)) {
            return true;
        }
        if (super.keyPressed(keyCode, scanCode, modifiers)) {
            return true;
        }
        if (isEnterKey(keyCode)
                && this.inputBox != null
                && this.inputBox.isFocused()
                && !isShiftHeld(modifiers)) {
            if (!this.enterHeld) {
                this.enterHeld = true;
                handleSend();
            }
            return true;
        }
        if (keyCode == InputConstants.KEY_PAGEUP) {
            int viewportH = this.layout != null ? this.layout.history().height() : 0;
            scrollBy(-Math.max(24, viewportH - 24));
            return true;
        }
        if (keyCode == InputConstants.KEY_PAGEDOWN) {
            int viewportH = this.layout != null ? this.layout.history().height() : 0;
            scrollBy(Math.max(24, viewportH - 24));
            return true;
        }
        return false;
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        if (isEnterKey(keyCode)) {
            this.enterHeld = false;
        }
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (this.layout != null && this.layout.history().contains(mouseX, mouseY) && maxScroll > 0) {
            int deltaPx = (int) Math.round(-scrollY * (LINE_HEIGHT * 2.0));
            scrollBy(deltaPx);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void renderBackground(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        // Intentionally draw ONLY inside layout.panel() with no full-screen scrim or blur
        // so the left world viewport stays completely crisp and undimmed.
        if (this.layout == null || this.layout.panel().isEmpty()) {
            return;
        }
        Rect panel = this.layout.panel();
        guiGraphics.fill(panel.x(), panel.y(), panel.right(), panel.bottom(), COLOR_PANEL_BG);
        guiGraphics.renderOutline(panel.x(), panel.y(), panel.width(), panel.height(), COLOR_PANEL_BORDER);

        Rect statusRow = this.layout.statusRow();
        Rect statusBadge = this.layout.statusBadge();
        Rect onboardingStrip = this.layout.onboardingStrip();
        Rect history = this.layout.history();

        int statusBottom = Math.max(
                statusRow.isEmpty() ? 0 : statusRow.bottom(),
                statusBadge.isEmpty() ? 0 : statusBadge.bottom());
        int nextTop = !onboardingStrip.isEmpty()
                ? onboardingStrip.y()
                : (!history.isEmpty() ? history.y() : 0);
        if (!statusRow.isEmpty() && nextTop > statusBottom + 1) {
            int dividerY = statusBottom + (nextTop - statusBottom) / 2;
            int dividerLeft = statusRow.x();
            int dividerRight = Math.max(statusRow.right(), statusBadge.isEmpty() ? 0 : statusBadge.right());
            if (dividerRight > dividerLeft) {
                guiGraphics.fill(dividerLeft, dividerY, dividerRight, dividerY + 1, COLOR_DIVIDER);
            }
        }

        if (this.layout.showOnboarding() && !onboardingStrip.isEmpty()) {
            guiGraphics.fill(
                    onboardingStrip.x(),
                    onboardingStrip.y(),
                    onboardingStrip.right(),
                    onboardingStrip.bottom(),
                    COLOR_ONBOARDING_BG);
            guiGraphics.renderOutline(
                    onboardingStrip.x(),
                    onboardingStrip.y(),
                    onboardingStrip.width(),
                    onboardingStrip.height(),
                    COLOR_ONBOARDING_BORDER);
        }

        if (!history.isEmpty()) {
            guiGraphics.fill(history.x(), history.y(), history.right(), history.bottom(), COLOR_HISTORY_BG);
            guiGraphics.renderOutline(history.x(), history.y(), history.width(), history.height(), COLOR_DIVIDER);
        }

        Rect pinChip = this.layout.pinChip();
        if (this.layout.showPinChip() && !pinChip.isEmpty()) {
            guiGraphics.fill(pinChip.x(), pinChip.y(), pinChip.right(), pinChip.bottom(), COLOR_PIN_BG);
            guiGraphics.renderOutline(pinChip.x(), pinChip.y(), pinChip.width(), pinChip.height(), COLOR_PIN_BORDER);
        }
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        if (this.layout == null || this.layout.panel().isEmpty() || this.font == null) {
            return;
        }
        renderHeader(guiGraphics);
        renderStatusRowAndBadge(guiGraphics);
        renderOnboardingText(guiGraphics);
        renderHistory(guiGraphics);
        renderStatusBanner(guiGraphics);
        renderPinChipText(guiGraphics);
    }

    private void renderHeader(GuiGraphics guiGraphics) {
        Rect titleRect = this.layout.headerTitle();
        if (titleRect.isEmpty()) {
            return;
        }
        String fittedTitle = fitSingleLine(getHeaderTitleText(), titleRect.width());
        if (fittedTitle.isEmpty()) {
            return;
        }
        int textY = titleRect.y() + Math.max(0, (titleRect.height() - fontLineHeight()) / 2);
        guiGraphics.enableScissor(titleRect.x(), titleRect.y(), titleRect.right(), titleRect.bottom());
        guiGraphics.drawString(this.font, fittedTitle, titleRect.x(), textY, COLOR_TITLE, true);
        guiGraphics.disableScissor();
    }

    private void renderStatusRowAndBadge(GuiGraphics guiGraphics) {
        int lineH = fontLineHeight();
        Rect rowRect = this.layout.statusRow();
        if (!rowRect.isEmpty()) {
            String statusText = formatCompanionStatusText(
                    this.companionSnapshot, viewState.getCallbackMood().orElse(null));
            String fittedStatus = fitSingleLine(statusText, rowRect.width());
            if (!fittedStatus.isEmpty()) {
                int color = (this.companionSnapshot != null && this.companionSnapshot.present())
                        ? COLOR_TEXT_MUTED
                        : COLOR_BANNER_OFFLINE;
                int textY = rowRect.y() + Math.max(0, (rowRect.height() - lineH) / 2);
                guiGraphics.enableScissor(rowRect.x(), rowRect.y(), rowRect.right(), rowRect.bottom());
                guiGraphics.drawString(this.font, fittedStatus, rowRect.x(), textY, color, false);
                guiGraphics.disableScissor();
            }
        }

        Rect badgeSlot = this.layout.statusBadge();
        if (badgeSlot.isEmpty()) {
            return;
        }
        Component badgeComponent = this.onboardingState == DialogueViewState.OnboardingState.CONFIGURED_DEGRADED
                ? Component.translatableWithFallback("screen.aria.dialogue.mode_degraded", "云端降级")
                : Component.translatableWithFallback(
                        viewState.getModeBadgeTranslationKey(), viewState.getModeBadgeLabel());
        int badgePadX = this.layout.compact() ? 4 : 5;
        int maxTextW = Math.max(0, badgeSlot.width() - badgePadX * 2);
        String badgeText = fitSingleLine(badgeComponent.getString(), maxTextW);
        int badgeW = Math.min(badgeSlot.width(), measureTextWidth(badgeText) + badgePadX * 2);
        int badgeH = badgeSlot.height();
        int badgeX = this.layout.compact() ? badgeSlot.x() : (badgeSlot.right() - badgeW);
        int badgeY = badgeSlot.y();

        int badgeBg = getBadgeBackgroundColor(viewState.getConnectionState());
        int badgeFg = getBadgeTextColor(viewState.getConnectionState());
        guiGraphics.fill(badgeX, badgeY, badgeX + badgeW, badgeY + badgeH, badgeBg);
        guiGraphics.renderOutline(badgeX, badgeY, badgeW, badgeH, badgeFg);
        if (maxTextW > 0 && !badgeText.isEmpty() && badgeW > 2 && badgeH > 2) {
            int textY = badgeY + Math.max(0, (badgeH - lineH + 1) / 2);
            guiGraphics.enableScissor(badgeX + 1, badgeY + 1, badgeX + badgeW - 1, badgeY + badgeH - 1);
            guiGraphics.drawString(this.font, badgeText, badgeX + badgePadX, textY, badgeFg, false);
            guiGraphics.disableScissor();
        }
    }

    private void renderOnboardingText(GuiGraphics guiGraphics) {
        if (!this.layout.showOnboarding()) {
            return;
        }
        Rect textRect = this.layout.onboardingText();
        if (textRect.isEmpty()) {
            return;
        }
        String text = getOnboardingText();
        if (text.isEmpty()) {
            return;
        }
        int lineStep = Math.max(1, fontLineHeight());
        int maxLines = Math.max(1, textRect.height() / lineStep);
        List<String> wrapped = DialogueViewState.wrapText(text, textRect.width(), this::measureTextWidth);
        int visibleCount = Math.min(wrapped.size(), maxLines);
        int totalTextH = visibleCount * lineStep;
        int startY = textRect.y() + Math.max(0, (textRect.height() - totalTextH) / 2);

        guiGraphics.enableScissor(textRect.x(), textRect.y(), textRect.right(), textRect.bottom());
        for (int i = 0; i < visibleCount; i++) {
            String line = wrapped.get(i);
            if (i == visibleCount - 1 && wrapped.size() > visibleCount) {
                String candidate = fitSingleLine(line + " " + wrapped.get(i + 1), textRect.width());
                line = candidate.endsWith("…") ? candidate : fitSingleLine(line + "…", textRect.width());
            }
            if (!line.isEmpty()) {
                guiGraphics.drawString(
                        this.font, line, textRect.x(), startY + i * lineStep, COLOR_SPEAKER_SYSTEM, false);
            }
        }
        guiGraphics.disableScissor();
    }

    private void renderHistory(GuiGraphics guiGraphics) {
        Rect history = this.layout.history();
        if (history.width() <= 2 || history.height() <= 2) {
            return;
        }
        int viewportH = history.height();
        int textPadX = this.layout.compact() ? 4 : 6;
        int textAreaX = history.x() + textPadX;
        int textAreaW = computeHistoryTextWidth(history);
        if (textAreaW != this.lastLayoutTextWidth) {
            rebuildWrappedHistory(false);
        }

        guiGraphics.enableScissor(history.x() + 1, history.y() + 1, history.right() - 1, history.bottom() - 1);
        if (this.cachedLines.isEmpty()) {
            renderEmptyHistoryHint(guiGraphics, textAreaX, history.y() + 6, textAreaW);
        } else {
            int y = history.y() + 6 - this.scrollOffset;
            for (RenderedLine line : this.cachedLines) {
                int step = lineHeightOf(line);
                if (y + step >= history.y() && y <= history.bottom() && !line.text().isEmpty()) {
                    guiGraphics.drawString(this.font, line.text(), textAreaX, y, line.color(), line.isHeader());
                }
                y += step;
            }
        }
        guiGraphics.disableScissor();

        if (this.maxScroll > 0 && viewportH > 12 && history.width() > SCROLLBAR_WIDTH + 4) {
            int trackX = history.right() - SCROLLBAR_WIDTH - 2;
            int trackTop = history.y() + 3;
            int trackH = viewportH - 6;
            guiGraphics.fill(trackX, trackTop, trackX + SCROLLBAR_WIDTH, trackTop + trackH, COLOR_SCROLL_TRACK);

            int totalH = viewportH + this.maxScroll;
            int minThumbH = Math.min(16, trackH);
            int thumbH = Math.min(trackH, Math.max(minThumbH, (int) ((long) trackH * viewportH / Math.max(1, totalH))));
            int thumbRange = Math.max(0, trackH - thumbH);
            int thumbY = trackTop + (int) ((long) this.scrollOffset * thumbRange / Math.max(1, this.maxScroll));
            guiGraphics.fill(trackX, thumbY, trackX + SCROLLBAR_WIDTH, thumbY + thumbH, COLOR_SCROLL_THUMB);
        }
    }

    private void renderEmptyHistoryHint(GuiGraphics guiGraphics, int x, int y, int maxWidth) {
        Component line1 = Component.translatableWithFallback(
                "screen.aria.dialogue.empty_hint_primary",
                "私密对话面板：这里的内容不会发送到公共聊天。");
        Component line2 = Component.translatableWithFallback(
                "screen.aria.dialogue.empty_hint_secondary_speaker",
                "试试问 %s「我们接下来干嘛？」，或使用下方本地控制。",
                resolveSpeakerName());
        int curY = y;
        for (String wrapped : DialogueViewState.wrapText(line1.getString(), maxWidth, this::measureTextWidth)) {
            guiGraphics.drawString(this.font, wrapped, x, curY, COLOR_TEXT_MUTED, false);
            curY += LINE_HEIGHT;
        }
        curY += 4;
        for (String wrapped : DialogueViewState.wrapText(line2.getString(), maxWidth, this::measureTextWidth)) {
            guiGraphics.drawString(this.font, wrapped, x, curY, COLOR_TEXT_MUTED, false);
            curY += LINE_HEIGHT;
        }
    }

    private void renderStatusBanner(GuiGraphics guiGraphics) {
        Rect bannerRect = this.layout.banner();
        if (bannerRect.isEmpty()) {
            return;
        }
        int bannerColor;
        if (viewState.isPending()) {
            bannerColor = COLOR_BANNER_PENDING;
        } else if (viewState.isOffline()) {
            bannerColor = COLOR_BANNER_OFFLINE;
        } else if (!viewState.getStatusNotice().isBlank()) {
            bannerColor = COLOR_SPEAKER_SYSTEM;
        } else {
            bannerColor = COLOR_TEXT_MUTED;
        }
        String fitted = fitSingleLine(getStatusBannerText(), bannerRect.width());
        if (fitted.isEmpty()) {
            return;
        }
        int textY = bannerRect.y() + Math.max(0, (bannerRect.height() - fontLineHeight()) / 2);
        guiGraphics.enableScissor(bannerRect.x(), bannerRect.y(), bannerRect.right(), bannerRect.bottom());
        guiGraphics.drawString(this.font, fitted, bannerRect.x(), textY, bannerColor, false);
        guiGraphics.disableScissor();
    }

    private void renderPinChipText(GuiGraphics guiGraphics) {
        if (!this.layout.showPinChip()) {
            return;
        }
        Rect textRect = this.layout.pinText();
        if (textRect.isEmpty()) {
            return;
        }
        String label = getPinChipLabelText();
        if (label.isEmpty()) {
            return;
        }
        String fitted = fitSingleLine(label, textRect.width());
        if (fitted.isEmpty()) {
            return;
        }
        int textY = textRect.y() + Math.max(0, (textRect.height() - fontLineHeight()) / 2);
        guiGraphics.enableScissor(textRect.x(), textRect.y(), textRect.right(), textRect.bottom());
        guiGraphics.drawString(this.font, fitted, textRect.x(), textY, COLOR_PIN_TEXT, false);
        guiGraphics.disableScissor();
    }

    private DialogueSplitLayout computeCurrentLayout(boolean showOnboarding, boolean showPinChip) {
        boolean compact = DialogueSplitLayout.isCompact(this.width, this.height);
        int settingsLabelW = measureComponentWidth(settingsTextComponent());
        int closeLabelW = measureComponentWidth(getCloseButtonLabel(compact));
        return DialogueSplitLayout.compute(
                this.width, this.height, showOnboarding, showPinChip, settingsLabelW, closeLabelW);
    }

    private boolean refreshDynamicContext() {
        if (syncCompanionSnapshot(false)) {
            this.historyRebuildPending = true;
        }
        if (this.actionPort != null) {
            boolean prev = this.refreshingContext;
            this.refreshingContext = true;
            try {
                viewState.syncSilentMode(this.actionPort.isSilentMode());
            } catch (RuntimeException ignored) {
                // Keep last known silentMode if port query fails.
            } finally {
                this.refreshingContext = prev;
            }
        }
        DialogueViewState.OnboardingState nextOnboarding = DialogueViewState.resolveOnboardingState(
                this.cloudPortSupplier.get(), viewState.getConnectionState());
        this.onboardingState = nextOnboarding;
        boolean showOnboarding = nextOnboarding != DialogueViewState.OnboardingState.NONE;
        boolean showPinChip = hasValidPinnedTarget();
        int safeW = Math.max(0, this.width);
        int safeH = Math.max(0, this.height);
        if (this.layout == null
                || this.layout.showOnboarding() != showOnboarding
                || this.layout.showPinChip() != showPinChip
                || this.layout.screenWidth() != safeW
                || this.layout.screenHeight() != safeH) {
            this.layout = computeCurrentLayout(showOnboarding, showPinChip);
            return true;
        }
        return false;
    }

    private boolean syncCompanionSnapshot(boolean forceSpeakerSync) {
        if (this.snapshotSupplier == null) {
            String activeId = viewState.getActiveCompanionId();
            this.companionSnapshot = CompanionHudSnapshot.absent(
                    activeId != null ? activeId : "aria", viewState.getActiveSpeakerName());
            return false;
        }
        CompanionHudSnapshot supplied = this.snapshotSupplier.get();
        if (supplied == null) {
            String activeId = viewState.getActiveCompanionId();
            CompanionHudSnapshot next = activeId != null
                    ? CompanionHudSnapshot.absent(activeId, viewState.getActiveSpeakerName())
                    : CompanionHudSnapshot.absentDefault();
            boolean snapshotChanged = !Objects.equals(this.companionSnapshot, next);
            this.companionSnapshot = next;
            if ((forceSpeakerSync || snapshotChanged)
                    && !Objects.equals(viewState.getActiveSpeakerName(), next.displayName())) {
                boolean prev = this.refreshingContext;
                this.refreshingContext = true;
                try {
                    viewState.setActiveSpeakerName(next.displayName());
                } finally {
                    this.refreshingContext = prev;
                }
            }
            return false;
        }

        CompanionHudSnapshot next = supplied;
        boolean switched = false;
        boolean preserveActiveSpeaker = false;
        boolean prev = this.refreshingContext;
        this.refreshingContext = true;
        try {
            if (next.present() || !"aria".equals(next.characterId())) {
                switched = viewState.setActiveCompanionId(next.characterId());
            } else {
                // Transient absentDefault() must not wipe a non-aria companion's scope or speaker name.
                String activeId = viewState.getActiveCompanionId();
                if (activeId != null && !"aria".equals(activeId)) {
                    preserveActiveSpeaker = true;
                }
            }
            boolean snapshotChanged = !Objects.equals(this.companionSnapshot, next);
            this.companionSnapshot = next;
            if (!preserveActiveSpeaker
                    && (forceSpeakerSync || snapshotChanged || switched)
                    && !Objects.equals(viewState.getActiveSpeakerName(), next.displayName())) {
                viewState.setActiveSpeakerName(next.displayName());
            }
        } finally {
            this.refreshingContext = prev;
        }
        if (switched && this.focusLifecycleEpoch >= 0L) {
            releaseInPersonFocus(true);
        }
        return switched;
    }

    private boolean hasValidPinnedTarget() {
        return viewState.getPinnedTarget().filter(PinnedCrosshairTarget::isValid).isPresent();
    }

    private String resolvePinSafeLabel() {
        Optional<PinnedCrosshairTarget> pinned = viewState.getPinnedTarget();
        if (pinned.isEmpty() || !pinned.get().isValid()) {
            return "";
        }
        // Only surface the sanitized display name; never coordinates, registry ID, summary hint, or NBT.
        String safeLabel = DialogueViewState.redactSingleLine(pinned.get().displayName());
        if (safeLabel.isBlank()) {
            return Component.translatableWithFallback("screen.aria.dialogue.pin_unknown_target", "未知目标")
                    .getString();
        }
        return safeLabel;
    }

    private void captureInitialFocusAnchor() {
        this.focusSession = viewState.getCurrentSession().orElse(null);
        this.focusSessionGeneration = viewState.getSessionGeneration();
        this.focusCompanionId = viewState.getActiveCompanionId();
        this.focusLifecycleEpoch = UxClientHooks.getFocusInvalidationEpoch();
    }

    private boolean canHoldInPersonFocus() {
        if (this.openOrigin != DialogueOpenOrigin.IN_PERSON
                || !this.inPersonFocusEligible
                || this.transitioningToSettings
                || this.actionPort == null
                || viewState.isSessionEnded()
                || this.companionSnapshot == null
                || !this.companionSnapshot.present()
                || this.companionSnapshot.busyInCombat()) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            return mc.player != null && mc.level != null && mc.player.isAlive() && !mc.player.isRemoved();
        }
        return true;
    }

    private void updateDialogueFocus() {
        if (this.openOrigin != DialogueOpenOrigin.IN_PERSON) {
            return;
        }
        SessionContext currentSession = viewState.getCurrentSession().orElse(null);
        String currentCompanionId = viewState.getActiveCompanionId();
        if (this.focusLifecycleEpoch < 0L
                || this.focusLifecycleEpoch != UxClientHooks.getFocusInvalidationEpoch()
                || this.focusSessionGeneration != viewState.getSessionGeneration()
                || !Objects.equals(this.focusSession, currentSession)
                || (this.focusCompanionId != null && !Objects.equals(this.focusCompanionId, currentCompanionId))
                || viewState.isSessionEnded()) {
            this.inPersonFocusEligible = false;
        } else if (this.focusCompanionId == null && currentCompanionId != null) {
            this.focusCompanionId = currentCompanionId;
        }
        if (this.dialogueFocusHeld && !UxClientHooks.isDialogueFocused()) {
            this.dialogueFocusHeld = false;
        }
        boolean wantFocus = canHoldInPersonFocus();
        if (this.dialogueFocusHeld != wantFocus) {
            this.dialogueFocusHeld = wantFocus;
            UxClientHooks.setDialogueFocus(this, this.actionPort, wantFocus);
        }
    }

    private void releaseInPersonFocus(boolean invalidate) {
        if (this.openOrigin != DialogueOpenOrigin.IN_PERSON) {
            return;
        }
        if (invalidate) {
            this.inPersonFocusEligible = false;
        }
        if (this.dialogueFocusHeld) {
            this.dialogueFocusHeld = false;
            UxClientHooks.setDialogueFocus(this, this.actionPort, false);
        }
    }

    private void applyLayoutToWidgets() {
        if (this.layout == null) {
            return;
        }
        applyBounds(this.settingsButton, this.layout.settingsButton());
        applyBounds(this.closeButton, this.layout.closeButton());
        if (this.closeButton != null) {
            this.closeButton.setMessage(getCloseButtonLabel(this.layout.compact()));
            this.closeButton.setTooltip(this.layout.compact() ? Tooltip.create(closeTextComponent()) : null);
        }
        applyBounds(this.onboardingButton, this.layout.onboardingButton());
        applyBounds(this.modeToggleButton, this.layout.modeToggleButton());
        applyBounds(this.summonButton, this.layout.summonButton());
        applyBounds(this.equipmentButton, this.layout.equipmentButton());
        applyBounds(this.pinClearButton, this.layout.pinClearButton());
        // Update EditBox bounds in-place instead of recreating it so IME state and cursor stay intact.
        applyBounds(this.inputBox, this.layout.inputBox());
        applyBounds(this.cancelButton, this.layout.cancelButton());
        applyBounds(this.sendButton, this.layout.sendButton());
    }

    private static void applyBounds(AbstractWidget widget, Rect rect) {
        if (widget == null || rect == null) {
            return;
        }
        widget.setX(rect.x());
        widget.setY(rect.y());
        widget.setWidth(rect.width());
        widget.setHeight(rect.height());
    }

    private void updateInputPlaceholder() {
        if (this.inputBox == null) {
            return;
        }
        String speaker = resolveSpeakerName();
        int innerWidth = Math.max(0, this.inputBox.getWidth() - 8);
        if (Objects.equals(speaker, this.lastPlaceholderSpeaker) && innerWidth == this.lastPlaceholderInnerWidth) {
            return;
        }
        this.lastPlaceholderSpeaker = speaker;
        this.lastPlaceholderInnerWidth = innerWidth;
        Component placeholder = placeholderComponent(speaker);
        this.inputBox.setMessage(placeholder);
        String raw = placeholder.getString();
        if (measureTextWidth(raw) <= innerWidth) {
            this.inputBox.setHint(placeholder);
        } else {
            this.inputBox.setHint(Component.literal(fitSingleLine(raw, innerWidth)));
        }
    }

    private String resolveSpeakerName() {
        return viewState.getActiveSpeakerName();
    }

    private int computeHistoryTextWidth(Rect history) {
        if (history == null || history.isEmpty()) {
            return 1;
        }
        int textPadX = (this.layout != null && this.layout.compact()) ? 4 : 6;
        return Math.max(1, history.width() - (textPadX * 2 + 2 + SCROLLBAR_WIDTH));
    }

    private int fontLineHeight() {
        return this.font != null ? this.font.lineHeight : DEFAULT_FONT_LINE_HEIGHT;
    }

    private int measureComponentWidth(Component component) {
        if (component == null) {
            return 0;
        }
        if (this.font != null) {
            return this.font.width(component);
        }
        return DialogueViewState.cjkVisualWidth(component.getString()) * FALLBACK_CHAR_UNIT_PX;
    }

    private int measureTextWidth(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        if (this.font != null) {
            return this.font.width(text);
        }
        return DialogueViewState.cjkVisualWidth(text) * FALLBACK_CHAR_UNIT_PX;
    }

    private String substrByWidth(String text, int maxWidth) {
        if (text == null || text.isEmpty() || maxWidth <= 0) {
            return "";
        }
        if (this.font != null) {
            return this.font.plainSubstrByWidth(text, maxWidth);
        }
        int idx = 0;
        while (idx < text.length()) {
            int next = idx + Character.charCount(text.codePointAt(idx));
            if (measureTextWidth(text.substring(0, next)) > maxWidth) {
                break;
            }
            idx = next;
        }
        return text.substring(0, idx);
    }

    private String fitSingleLine(String text, int maxWidth) {
        if (text == null || text.isEmpty() || maxWidth <= 0) {
            return "";
        }
        if (measureTextWidth(text) <= maxWidth) {
            return text;
        }
        String ellipsis = "…";
        int ellipsisW = measureTextWidth(ellipsis);
        if (maxWidth <= ellipsisW) {
            return substrByWidth(ellipsis, maxWidth);
        }
        return substrByWidth(text, maxWidth - ellipsisW) + ellipsis;
    }

    private void onDraftEdited(String value) {
        if (this.syncingInputBox) {
            return;
        }
        String previous = viewState.getDraftInput();
        viewState.setDraftInput(value);
        String updated = viewState.getDraftInput();
        if (!updated.isEmpty() && !updated.equals(previous)) {
            this.enterHeld = false;
        }
        refreshControlStates();
    }

    private void persistDraftFromInputBox() {
        if (this.inputBox != null) {
            viewState.setDraftInput(this.inputBox.getValue());
        }
    }

    private void syncInputBoxFromViewState() {
        if (this.inputBox == null) {
            return;
        }
        String draft = viewState.getDraftInput();
        if (!this.inputBox.getValue().equals(draft)) {
            this.syncingInputBox = true;
            try {
                this.inputBox.setValue(draft);
                this.inputBox.moveCursorToEnd(false);
            } finally {
                this.syncingInputBox = false;
            }
        }
    }

    private boolean handleCopyTranscript() {
        if (this.minecraft == null || this.minecraft.keyboardHandler == null) {
            return false;
        }
        DialogueViewState.TranscriptCopy copy = viewState.formatTranscriptCopy();
        if (copy.text().isEmpty() || copy.entryCount() <= 0) {
            return false;
        }
        this.minecraft.keyboardHandler.setClipboard(copy.text());
        String notice = Component.translatableWithFallback(
                        "screen.aria.dialogue.transcript_copied",
                        "已复制当前对话记录（%s 条）",
                        Integer.toString(copy.entryCount()))
                .getString();
        viewState.setStatusNotice(notice);
        return true;
    }

    private void handleOpenSettings() {
        this.enterHeld = false;
        persistDraftFromInputBox();
        this.transitioningToSettings = true;
        releaseInPersonFocus(false);
        if (this.cameraController != null) {
            this.cameraController.onSettingsOpened(this);
        }
        this.openSettingsAction.accept(this);
    }

    private void handleClearPin() {
        viewState.clearPinnedTarget();
        boolean layoutChanged = refreshDynamicContext();
        boolean switched = this.historyRebuildPending;
        this.historyRebuildPending = false;
        if (layoutChanged) {
            applyLayoutToWidgets();
        }
        if (switched) {
            this.stickToBottom = true;
            rebuildWrappedHistory(true);
        } else if (layoutChanged) {
            rebuildWrappedHistory(this.stickToBottom);
        }
        updateInputPlaceholder();
        refreshControlStates();
        focusInputBoxIfNeeded();
    }

    private void handleSend() {
        persistDraftFromInputBox();
        DialogueViewState.SubmitOutcome outcome = viewState.submitDraft(actionPort, false);
        syncInputBoxFromViewState();
        if (outcome == DialogueViewState.SubmitOutcome.SENT
                || outcome == DialogueViewState.SubmitOutcome.LOCAL_CONTROL_HANDLED) {
            this.stickToBottom = true;
        }
        rebuildWrappedHistory(true);
        refreshControlStates();
        focusInputBoxIfNeeded();
    }

    private void handleCancel() {
        viewState.cancelActiveRequest(actionPort);
        if (this.cameraController != null) {
            this.cameraController.onRequestCancelled();
        }
        refreshControlStates();
        focusInputBoxIfNeeded();
    }

    private void handleToggleMode() {
        AllowedActionType target = "follow".equals(resolveEffectiveCompanionMode())
                ? AllowedActionType.STAY
                : AllowedActionType.FOLLOW;
        viewState.issueLocalControl(actionPort, target);
        this.stickToBottom = true;
        rebuildWrappedHistory(true);
        refreshControlStates();
        focusInputBoxIfNeeded();
    }

    private void handleSummon() {
        UxClientHooks.summonOrCallCompanion(this.actionPort, this.viewState);
        this.stickToBottom = true;
        rebuildWrappedHistory(true);
        refreshControlStates();
        focusInputBoxIfNeeded();
    }

    private void handleOpenEquipment() {
        if (!canOpenEquipment()) {
            return;
        }
        this.enterHeld = false;
        persistDraftFromInputBox();
        this.openEquipmentAction.run();
    }

    private boolean canOpenEquipment() {
        return this.companionSnapshot != null
                && this.companionSnapshot.present()
                && !this.companionSnapshot.busyInCombat();
    }

    private void focusInputBoxIfNeeded() {
        if (this.inputBox != null && this.getFocused() != this.inputBox) {
            this.setFocused(this.inputBox);
        }
    }

    private void onViewStateChanged() {
        if (this.refreshingContext) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && !mc.isSameThread()) {
            mc.execute(this::applyStateUpdateOnClientThread);
            return;
        }
        applyStateUpdateOnClientThread();
    }

    private void applyStateUpdateOnClientThread() {
        if (!this.attached || this.refreshingContext) {
            return;
        }
        syncInputBoxFromViewState();
        boolean layoutChanged = refreshDynamicContext();
        boolean switched = this.historyRebuildPending;
        this.historyRebuildPending = false;
        if (layoutChanged) {
            applyLayoutToWidgets();
        }
        if (switched) {
            this.stickToBottom = true;
        }
        updateInputPlaceholder();
        rebuildWrappedHistory(switched || this.stickToBottom);
        refreshControlStates();
        updateDialogueFocus();
    }

    private static int lineHeightOf(RenderedLine line) {
        return line.text().isEmpty() ? ENTRY_GAP : (line.compact() ? NARRATION_LINE_HEIGHT : LINE_HEIGHT);
    }

    private void rebuildWrappedHistory(boolean snapToBottomIfSticky) {
        Rect history = this.layout != null ? this.layout.history() : Rect.EMPTY;
        int textAreaW = computeHistoryTextWidth(history);
        this.lastLayoutTextWidth = textAreaW;

        List<RenderedLine> lines = new ArrayList<>();
        List<DialogueViewState.DialogueEntry> entries = viewState.getEntries();
        for (int i = 0; i < entries.size(); i++) {
            DialogueViewState.DialogueEntry entry = entries.get(i);
            if (entry.role() == DialogueViewState.EntryRole.NARRATION) {
                for (String w : DialogueViewState.wrapText(entry.text(), textAreaW, this::measureTextWidth)) {
                    lines.add(new RenderedLine(w, COLOR_TEXT_NARRATION, false, true));
                }
            } else if (entry.role() == DialogueViewState.EntryRole.ACTION_RECEIPT) {
                String receipt = formatVerifiedActionReceipt(entry.speaker(), entry.verifiedAction());
                if (!receipt.isEmpty()) {
                    for (String w : DialogueViewState.wrapText(receipt, textAreaW, this::measureTextWidth)) {
                        lines.add(new RenderedLine(w, COLOR_TEXT_NARRATION, false, true));
                    }
                }
            } else {
                int speakerColor = switch (entry.role()) {
                    case ARIA -> COLOR_SPEAKER_ARIA;
                    case PLAYER -> COLOR_SPEAKER_PLAYER;
                    case SYSTEM -> COLOR_SPEAKER_SYSTEM;
                    case ERROR -> COLOR_SPEAKER_ERROR;
                    case NARRATION, ACTION_RECEIPT -> COLOR_TEXT_NARRATION;
                };
                int bodyColor = entry.role() == DialogueViewState.EntryRole.ERROR
                        ? COLOR_SPEAKER_ERROR
                        : (entry.role() == DialogueViewState.EntryRole.SYSTEM ? COLOR_TEXT_MUTED : COLOR_TEXT_MAIN);

                String header = entry.speaker() + "：";
                for (String headerLine : DialogueViewState.wrapText(header, textAreaW, this::measureTextWidth)) {
                    lines.add(new RenderedLine(headerLine, speakerColor, true, false));
                }

                List<String> wrapped = DialogueViewState.wrapText(entry.text(), textAreaW, this::measureTextWidth);
                for (String w : wrapped) {
                    lines.add(new RenderedLine(w, bodyColor, false, false));
                }
                if (entry.role() == DialogueViewState.EntryRole.ARIA && entry.verifiedAction() != null) {
                    String receipt = formatVerifiedActionReceipt(entry.speaker(), entry.verifiedAction());
                    if (!receipt.isEmpty()) {
                        for (String w : DialogueViewState.wrapText(receipt, textAreaW, this::measureTextWidth)) {
                            lines.add(new RenderedLine(w, COLOR_TEXT_NARRATION, false, true));
                        }
                    }
                }
            }
            if (i + 1 < entries.size()) {
                lines.add(new RenderedLine("", COLOR_TEXT_MAIN, false, false));
            }
        }
        this.cachedLines = lines;

        int totalHeight = lines.isEmpty() ? 0 : 12;
        for (RenderedLine line : lines) {
            totalHeight += lineHeightOf(line);
        }
        int viewportH = Math.max(1, history.height());
        this.maxScroll = Math.max(0, totalHeight - viewportH);
        if (snapToBottomIfSticky && this.stickToBottom) {
            this.scrollOffset = this.maxScroll;
        } else {
            this.scrollOffset = Math.max(0, Math.min(this.scrollOffset, this.maxScroll));
        }
    }

    private void scrollBy(int deltaPx) {
        if (this.maxScroll <= 0) {
            this.scrollOffset = 0;
            this.stickToBottom = true;
            return;
        }
        this.scrollOffset = Math.max(0, Math.min(this.maxScroll, this.scrollOffset + deltaPx));
        this.stickToBottom = (this.scrollOffset >= this.maxScroll - 4);
    }

    private void refreshControlStates() {
        if (this.settingsButton != null) {
            this.settingsButton.active = true;
        }
        if (this.closeButton != null) {
            this.closeButton.active = true;
        }
        if (this.onboardingButton != null) {
            boolean show = this.layout != null
                    && this.layout.showOnboarding()
                    && !this.layout.onboardingButton().isEmpty();
            this.onboardingButton.visible = show;
            this.onboardingButton.active = show;
            String tooltipText = show ? getOnboardingText() : null;
            if (tooltipText != null && tooltipText.isEmpty()) {
                tooltipText = null;
            }
            if (!Objects.equals(tooltipText, this.lastOnboardingTooltipText)) {
                this.lastOnboardingTooltipText = tooltipText;
                this.onboardingButton.setTooltip(
                        tooltipText != null ? Tooltip.create(Component.literal(tooltipText)) : null);
            }
            if (!show && this.getFocused() == this.onboardingButton) {
                focusInputBoxIfNeeded();
            }
        }
        if (this.pinClearButton != null) {
            boolean showPin = this.layout != null
                    && this.layout.showPinChip()
                    && !this.layout.pinClearButton().isEmpty()
                    && hasValidPinnedTarget();
            this.pinClearButton.visible = showPin;
            this.pinClearButton.active = showPin;
            Component tooltipComponent = null;
            String tooltipText = null;
            if (showPin) {
                tooltipComponent = Component.translatableWithFallback(
                        "screen.aria.dialogue.pin_clear", "移除目标：%s", resolvePinSafeLabel());
                tooltipText = tooltipComponent.getString();
                if (tooltipText.isEmpty()) {
                    tooltipText = null;
                    tooltipComponent = null;
                }
            }
            if (!Objects.equals(tooltipText, this.lastPinClearTooltipText)) {
                this.lastPinClearTooltipText = tooltipText;
                this.pinClearButton.setTooltip(
                        tooltipComponent != null ? Tooltip.create(tooltipComponent) : null);
            }
            if (!showPin && this.getFocused() == this.pinClearButton) {
                focusInputBoxIfNeeded();
            }
        }
        boolean hasPort = this.actionPort != null;
        if (this.sendButton != null) {
            boolean hasText = this.inputBox != null && !this.inputBox.getValue().trim().isEmpty();
            this.sendButton.active = hasPort && hasText && !viewState.isPending();
        }
        if (this.cancelButton != null) {
            this.cancelButton.active = viewState.isPending();
        }
        // Quick local controls remain usable while inference is offline or companion is absent whenever a port is bound.
        if (this.modeToggleButton != null) {
            String mode = resolveEffectiveCompanionMode();
            this.modeToggleButton.setMessage(getModeToggleLabel(mode));
            Component tooltipComponent = getModeToggleTooltip(mode);
            String tooltipText = tooltipComponent.getString();
            if (!Objects.equals(tooltipText, this.lastModeToggleTooltipText)) {
                this.lastModeToggleTooltipText = tooltipText;
                this.modeToggleButton.setTooltip(Tooltip.create(tooltipComponent));
            }
            this.modeToggleButton.active = hasPort;
        }
        if (this.summonButton != null) {
            this.summonButton.active = hasPort;
        }
        if (this.equipmentButton != null) {
            boolean enabled = canOpenEquipment();
            this.equipmentButton.active = enabled;
            Component tooltipComponent = getEquipmentTooltip(this.companionSnapshot);
            String tooltipText = tooltipComponent.getString();
            if (!Objects.equals(tooltipText, this.lastEquipmentTooltipText)) {
                this.lastEquipmentTooltipText = tooltipText;
                this.equipmentButton.setTooltip(Tooltip.create(tooltipComponent));
            }
        }
    }

    private String resolveEffectiveCompanionMode() {
        if (this.companionSnapshot != null && this.companionSnapshot.present()) {
            String rawMode = this.companionSnapshot.modeId();
            if (rawMode != null && !rawMode.isBlank()) {
                String normalized = rawMode.trim().toLowerCase(Locale.ROOT);
                return switch (normalized) {
                    case "follow", "stay", "idle" -> normalized;
                    default -> "";
                };
            }
        }
        AllowedActionType fallback = viewState.getLastVerifiedModeAction().orElse(null);
        if (fallback == AllowedActionType.FOLLOW) {
            return "follow";
        }
        if (fallback == AllowedActionType.STAY) {
            return "stay";
        }
        return "";
    }

    private static Component getModeToggleLabel(String mode) {
        return switch (mode) {
            case "follow" -> Component.translatableWithFallback(
                    "screen.aria.dialogue.mode_toggle_following", "跟随中");
            case "stay" -> Component.translatableWithFallback(
                    "screen.aria.dialogue.mode_toggle_staying", "停留中");
            case "idle" -> Component.translatableWithFallback(
                    "screen.aria.dialogue.mode_toggle_idle", "待命中");
            default -> Component.translatableWithFallback("screen.aria.dialogue.follow_short", "跟随");
        };
    }

    private static Component getModeToggleTooltip(String mode) {
        return "follow".equals(mode)
                ? Component.translatableWithFallback(
                        "screen.aria.dialogue.mode_toggle_to_stay_tooltip", "点击切换为原地停留")
                : Component.translatableWithFallback(
                        "screen.aria.dialogue.mode_toggle_to_follow_tooltip", "点击切换为跟随");
    }

    private static Component getEquipmentTooltip(CompanionHudSnapshot snapshot) {
        if (snapshot == null || !snapshot.present()) {
            return Component.translatableWithFallback(
                    "screen.aria.dialogue.equipment.tooltip_absent", "同伴不在附近，请先呼唤");
        }
        if (snapshot.busyInCombat()) {
            return Component.translatableWithFallback(
                    "screen.aria.dialogue.equipment.tooltip_busy", "同伴正在战斗，暂时无法更换装备");
        }
        return Component.translatableWithFallback(
                "screen.aria.dialogue.equipment.tooltip", "查看或更换同伴装备（需在 8 格内）");
    }

    private static Component settingsTextComponent() {
        return Component.translatableWithFallback("screen.aria.dialogue.settings", "设置");
    }

    private static Component closeTextComponent() {
        return Component.translatableWithFallback("screen.aria.dialogue.close", "关闭");
    }

    private static Component getCloseButtonLabel(boolean compact) {
        return compact ? Component.literal("×") : closeTextComponent();
    }

    private static Component placeholderComponent(String speaker) {
        return Component.translatableWithFallback(
                "screen.aria.dialogue.placeholder_speaker", "对 %s 说点什么…", speaker);
    }

    private static String formatModeLabel(String modeId) {
        if (modeId == null || modeId.isBlank()) {
            return null;
        }
        return switch (modeId.trim().toLowerCase(Locale.ROOT)) {
            case "idle" -> Component.translatableWithFallback("screen.aria.dialogue.status_mode_idle", "待命")
                    .getString();
            case "follow" -> Component.translatableWithFallback("screen.aria.dialogue.status_mode_follow", "跟随")
                    .getString();
            case "stay" -> Component.translatableWithFallback("screen.aria.dialogue.status_mode_stay", "等待")
                    .getString();
            default -> null;
        };
    }

    private static String formatMoodLabel(String moodId) {
        if (moodId == null || moodId.isBlank()) {
            return null;
        }
        return switch (moodId.trim().toLowerCase(Locale.ROOT)) {
            case "calm" -> Component.translatableWithFallback("screen.aria.dialogue.mood_calm", "平静").getString();
            case "curious" -> Component.translatableWithFallback("screen.aria.dialogue.mood_curious", "好奇").getString();
            case "happy" -> Component.translatableWithFallback("screen.aria.dialogue.mood_happy", "开心").getString();
            case "worried" -> Component.translatableWithFallback("screen.aria.dialogue.mood_worried", "担忧").getString();
            case "alert" -> Component.translatableWithFallback("screen.aria.dialogue.mood_alert", "警戒").getString();
            case "surprised" -> Component.translatableWithFallback("screen.aria.dialogue.mood_surprised", "惊讶")
                    .getString();
            case "focused" -> Component.translatableWithFallback("screen.aria.dialogue.mood_focused", "专注").getString();
            default -> null;
        };
    }

    private static boolean isEnterKey(int keyCode) {
        return keyCode == InputConstants.KEY_RETURN || keyCode == InputConstants.KEY_NUMPADENTER;
    }

    private static boolean isShiftHeld(int modifiers) {
        if ((modifiers & GLFW.GLFW_MOD_SHIFT) != 0) {
            return true;
        }
        Minecraft mc = Minecraft.getInstance();
        return mc != null && mc.getWindow() != null && hasShiftDown();
    }

    private static boolean isControlHeld(int modifiers) {
        return isControlHeld(modifiers, Minecraft.ON_OSX);
    }

    static boolean isControlHeld(int modifiers, boolean onOsx) {
        int primaryMod = onOsx ? GLFW.GLFW_MOD_SUPER : GLFW.GLFW_MOD_CONTROL;
        if ((modifiers & primaryMod) != 0) {
            return true;
        }
        Minecraft mc = Minecraft.getInstance();
        return mc != null && mc.getWindow() != null && hasControlDown();
    }

    private static boolean isAltHeld(int modifiers) {
        if ((modifiers & GLFW.GLFW_MOD_ALT) != 0) {
            return true;
        }
        Minecraft mc = Minecraft.getInstance();
        return mc != null && mc.getWindow() != null && hasAltDown();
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
