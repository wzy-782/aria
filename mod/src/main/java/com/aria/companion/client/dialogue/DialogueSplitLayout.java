package com.aria.companion.client.dialogue;

/**
 * Pure Java, Minecraft-independent geometry solver for Aria's right-docked split dialogue panel.
 *
 * <p>Keeps the left {@link #worldViewport()} unobstructed (at least 40% of {@code screenWidth} for
 * all supported {@code >= 320x240} screens) and guarantees that every non-empty region and widget
 * sits strictly inside {@link #panel()} without pairwise overlap.
 */
public record DialogueSplitLayout(
        int screenWidth,
        int screenHeight,
        boolean compact,
        boolean showOnboarding,
        Rect worldViewport,
        Rect panel,
        Rect headerTitle,
        Rect settingsButton,
        Rect closeButton,
        Rect statusRow,
        Rect statusBadge,
        Rect onboardingStrip,
        Rect onboardingText,
        Rect onboardingButton,
        Rect history,
        Rect banner,
        Rect followButton,
        Rect stayButton,
        Rect summonButton,
        Rect muteButton,
        Rect inputBox,
        Rect detailButton,
        Rect cancelButton,
        Rect sendButton) {

    private static final int COMPACT_PANEL_WIDTH_THRESHOLD = 230;
    private static final int TIGHT_PANEL_HEIGHT_THRESHOLD = 252;
    private static final int MIN_SUPPORTED_PANEL_WIDTH = 180;
    private static final int MAX_PANEL_WIDTH = 384;
    private static final int MAX_LABEL_WIDTH_INPUT = 10_000;
    private static final int ONBOARDING_STRIP_HEIGHT = 32;

    /**
     * Axis-aligned rectangle using half-open bounds {@code [x, x + width) x [y, y + height)}.
     */
    public record Rect(int x, int y, int width, int height) {
        public static final Rect EMPTY = new Rect(0, 0, 0, 0);

        public Rect {
            width = Math.max(0, width);
            height = Math.max(0, height);
        }

        public int right() {
            return x + width;
        }

        public int bottom() {
            return y + height;
        }

        public boolean isEmpty() {
            return width <= 0 || height <= 0;
        }

        public boolean contains(double px, double py) {
            if (isEmpty() || Double.isNaN(px) || Double.isNaN(py)) {
                return false;
            }
            return px >= x && px < (double) x + width && py >= y && py < (double) y + height;
        }

        public boolean overlaps(Rect other) {
            if (other == null || this.isEmpty() || other.isEmpty()) {
                return false;
            }
            long thisRight = (long) this.x + this.width;
            long otherRight = (long) other.x + other.width;
            long thisBottom = (long) this.y + this.height;
            long otherBottom = (long) other.y + other.height;
            return this.x < otherRight
                    && other.x < thisRight
                    && this.y < otherBottom
                    && other.y < thisBottom;
        }
    }

    private record PanelMetrics(int x, int y, int width, int height) {}

    static boolean isCompact(int screenWidth, int screenHeight) {
        PanelMetrics metrics = computePanelMetrics(Math.max(0, screenWidth), Math.max(0, screenHeight));
        return metrics.width() < COMPACT_PANEL_WIDTH_THRESHOLD;
    }

    public static DialogueSplitLayout compute(int screenWidth, int screenHeight, boolean showOnboarding) {
        boolean compact = isCompact(screenWidth, screenHeight);
        int defaultSettingsLabelWidth = compact ? 24 : 32;
        int defaultCloseLabelWidth = compact ? 6 : 28;
        return compute(screenWidth, screenHeight, showOnboarding, defaultSettingsLabelWidth, defaultCloseLabelWidth);
    }

    public static DialogueSplitLayout compute(
            int screenWidth,
            int screenHeight,
            boolean showOnboarding,
            int settingsLabelWidth,
            int closeLabelWidth) {
        int safeW = Math.max(0, screenWidth);
        int safeH = Math.max(0, screenHeight);
        PanelMetrics pm = computePanelMetrics(safeW, safeH);
        boolean compact = pm.width() < COMPACT_PANEL_WIDTH_THRESHOLD;
        boolean tightHeight = compact || pm.height() < TIGHT_PANEL_HEIGHT_THRESHOLD;

        Rect panel = safeRect(pm.x(), pm.y(), pm.width(), pm.height());
        if (panel.isEmpty()) {
            Rect viewport = safeRect(0, 0, safeW, safeH);
            return new DialogueSplitLayout(
                    safeW, safeH, compact, showOnboarding,
                    viewport, Rect.EMPTY,
                    Rect.EMPTY, Rect.EMPTY, Rect.EMPTY,
                    Rect.EMPTY, Rect.EMPTY,
                    Rect.EMPTY, Rect.EMPTY, Rect.EMPTY,
                    Rect.EMPTY, Rect.EMPTY,
                    Rect.EMPTY, Rect.EMPTY, Rect.EMPTY, Rect.EMPTY,
                    Rect.EMPTY, Rect.EMPTY, Rect.EMPTY, Rect.EMPTY);
        }

        Rect worldViewport = safeRect(0, 0, panel.x(), safeH);

        int padX = compact ? 6 : (panel.width() < 320 ? 8 : 10);
        int padY = tightHeight ? 5 : 8;
        if (panel.width() <= padX * 2) {
            padX = panel.width() > 2 ? 1 : 0;
        }
        if (panel.height() <= padY * 2) {
            padY = panel.height() > 2 ? 1 : 0;
        }

        int innerX = panel.x() + padX;
        int innerY = panel.y() + padY;
        int innerW = Math.max(0, panel.width() - padX * 2);
        int innerH = Math.max(0, panel.height() - padY * 2);
        int innerRight = innerX + innerW;
        int innerBottom = innerY + innerH;

        int headerH = tightHeight ? 16 : 18;
        int gapAfterHeader = tightHeight ? 2 : 3;
        int statusRowH = compact ? 11 : 13;
        int gapStatusStack = compact ? 2 : 0;
        int statusBadgeStackH = compact ? 12 : 0;
        int gapDivider = tightHeight ? 3 : 5;
        int onboardingH = showOnboarding ? ONBOARDING_STRIP_HEIGHT : 0;
        int gapAfterOnboarding = showOnboarding ? (tightHeight ? 3 : 4) : 0;
        int gapBeforeBanner = tightHeight ? 2 : 3;
        int bannerH = tightHeight ? 11 : 12;
        int gapAfterBanner = tightHeight ? 2 : 3;
        int quickH = tightHeight ? 16 : 18;
        int gapAfterQuick = tightHeight ? 3 : 4;
        int inputH = tightHeight ? 18 : 20;
        int gapAfterInput = tightHeight ? 3 : 4;
        int actionH = tightHeight ? 16 : 18;

        int fixedH = headerH + gapAfterHeader + statusRowH + gapStatusStack + statusBadgeStackH
                + gapDivider + onboardingH + gapAfterOnboarding
                + gapBeforeBanner + bannerH + gapAfterBanner
                + quickH + gapAfterQuick + inputH + gapAfterInput + actionH;

        if (innerH < fixedH) {
            // Degenerate tiny screen: scale vertical bands proportionally so no rect overflows or turns negative.
            headerH = scaleDown(headerH, innerH, fixedH);
            gapAfterHeader = scaleDown(gapAfterHeader, innerH, fixedH);
            statusRowH = scaleDown(statusRowH, innerH, fixedH);
            gapStatusStack = scaleDown(gapStatusStack, innerH, fixedH);
            statusBadgeStackH = scaleDown(statusBadgeStackH, innerH, fixedH);
            gapDivider = scaleDown(gapDivider, innerH, fixedH);
            onboardingH = scaleDown(onboardingH, innerH, fixedH);
            gapAfterOnboarding = scaleDown(gapAfterOnboarding, innerH, fixedH);
            gapBeforeBanner = scaleDown(gapBeforeBanner, innerH, fixedH);
            bannerH = scaleDown(bannerH, innerH, fixedH);
            gapAfterBanner = scaleDown(gapAfterBanner, innerH, fixedH);
            quickH = scaleDown(quickH, innerH, fixedH);
            gapAfterQuick = scaleDown(gapAfterQuick, innerH, fixedH);
            inputH = scaleDown(inputH, innerH, fixedH);
            gapAfterInput = scaleDown(gapAfterInput, innerH, fixedH);
            actionH = scaleDown(actionH, innerH, fixedH);
        }

        // Top-down: header row (title + settings + close).
        int y = innerY;
        int headerGap = innerW < 24 ? 0 : (compact ? 3 : 4);
        int btnPad = compact ? 8 : 10;
        int safeSettingsLabelW = clamp(settingsLabelWidth, 0, MAX_LABEL_WIDTH_INPUT);
        int safeCloseLabelW = clamp(closeLabelWidth, 0, MAX_LABEL_WIDTH_INPUT);
        int closeW = clamp(safeCloseLabelW + btnPad, compact ? 16 : 32, compact ? 42 : 60);
        int settingsW = clamp(safeSettingsLabelW + btnPad, compact ? 32 : 40, compact ? 64 : 84);
        int minTitleW = innerW > 0 ? Math.min(48, Math.max(1, innerW / 3)) : 0;
        int maxButtonsW = Math.max(0, innerW - minTitleW - headerGap * 2);
        if (settingsW + closeW > maxButtonsW) {
            int total = settingsW + closeW;
            settingsW = (int) ((long) settingsW * maxButtonsW / Math.max(1, total));
            closeW = maxButtonsW - settingsW;
        }
        int titleW = Math.max(0, innerW - settingsW - closeW - headerGap * 2);
        int closeX = Math.max(innerX, innerRight - closeW);
        int settingsX = Math.max(innerX, closeX - headerGap - settingsW);
        Rect headerTitle = clipRect(innerX, y, titleW, headerH, innerRight, innerBottom);
        Rect settingsButton = clipRect(settingsX, y, settingsW, headerH, innerRight, innerBottom);
        Rect closeButton = clipRect(closeX, y, closeW, headerH, innerRight, innerBottom);
        y += headerH + gapAfterHeader;

        // Status row and connection-mode badge (stacked on compact panels, side-by-side when wide).
        Rect statusRow;
        Rect statusBadge;
        if (compact) {
            statusRow = clipRect(innerX, y, innerW, statusRowH, innerRight, innerBottom);
            y += statusRowH + gapStatusStack;
            statusBadge = clipRect(innerX, y, innerW, statusBadgeStackH, innerRight, innerBottom);
            y += statusBadgeStackH + gapDivider;
        } else {
            int statusGap = 4;
            int badgeW = Math.min(88, Math.max(1, innerW / 2));
            int rowW = Math.max(0, innerW - badgeW - statusGap);
            statusRow = clipRect(innerX, y, rowW, statusRowH, innerRight, innerBottom);
            statusBadge = clipRect(innerRight - badgeW, y, badgeW, statusRowH, innerRight, innerBottom);
            y += statusRowH + gapDivider;
        }

        // Optional onboarding strip.
        Rect onboardingStrip = Rect.EMPTY;
        Rect onboardingText = Rect.EMPTY;
        Rect onboardingButton = Rect.EMPTY;
        if (showOnboarding && onboardingH > 0 && innerW > 0) {
            onboardingStrip = clipRect(innerX, y, innerW, onboardingH, innerRight, innerBottom);
            if (!onboardingStrip.isEmpty()) {
                int stripPadX = onboardingStrip.width() > 20 ? 4 : 0;
                int stripPadY = onboardingStrip.height() > 8 ? 2 : 0;
                int stripInnerW = Math.max(0, onboardingStrip.width() - stripPadX * 2);
                int stripInnerH = Math.max(0, onboardingStrip.height() - stripPadY * 2);
                int onbGap = stripInnerW > 12 ? (compact ? 3 : 4) : 0;
                int onbBtnW = compact ? 54 : 60;
                if (onbBtnW + onbGap + 20 > stripInnerW) {
                    onbBtnW = Math.max(0, (stripInnerW - onbGap) / 2);
                }
                int onbTextW = Math.max(0, stripInnerW - onbBtnW - onbGap);
                int onbBtnH = Math.min(stripInnerH, tightHeight ? 16 : 18);
                int onbBtnY = onboardingStrip.y() + stripPadY + (stripInnerH - onbBtnH) / 2;
                onboardingText = clipRect(
                        onboardingStrip.x() + stripPadX,
                        onboardingStrip.y() + stripPadY,
                        onbTextW,
                        stripInnerH,
                        onboardingStrip.right(),
                        onboardingStrip.bottom());
                onboardingButton = clipRect(
                        onboardingStrip.x() + stripPadX + onbTextW + onbGap,
                        onbBtnY,
                        onbBtnW,
                        onbBtnH,
                        onboardingStrip.right(),
                        onboardingStrip.bottom());
            }
            y += onboardingH + gapAfterOnboarding;
        }

        int historyTop = y;

        // Bottom-up: action row (detail toggle, cancel, send).
        int actionY = innerBottom - actionH;
        int actionGap = innerW < 18 ? 0 : (compact ? 3 : 4);
        int actionAvail = Math.max(0, innerW - actionGap * 2);
        Rect detailButton;
        Rect cancelButton;
        Rect sendButton;
        if (compact || actionAvail <= 220) {
            int detailW = Math.min(88, (actionAvail * 42) / 100);
            int cancelW = (actionAvail - detailW) / 2;
            int sendW = actionAvail - detailW - cancelW;
            detailButton = clipRect(innerX, actionY, detailW, actionH, innerRight, innerBottom);
            cancelButton = clipRect(innerX + detailW + actionGap, actionY, cancelW, actionH, innerRight, innerBottom);
            sendButton = clipRect(
                    innerX + detailW + actionGap + cancelW + actionGap,
                    actionY,
                    sendW,
                    actionH,
                    innerRight,
                    innerBottom);
        } else {
            int detailW = 88;
            int cancelW = 64;
            int sendW = 68;
            detailButton = clipRect(innerX, actionY, detailW, actionH, innerRight, innerBottom);
            sendButton = clipRect(innerRight - sendW, actionY, sendW, actionH, innerRight, innerBottom);
            cancelButton = clipRect(
                    innerRight - sendW - actionGap - cancelW, actionY, cancelW, actionH, innerRight, innerBottom);
        }

        // Full-width input box row for comfortable Chinese/IME typing.
        int inputY = actionY - gapAfterInput - inputH;
        Rect inputBox = clipRect(innerX, inputY, innerW, inputH, innerRight, innerBottom);

        // Quick local controls row (follow, stay, summon, mute).
        int quickY = inputY - gapAfterQuick - quickH;
        int quickGap = innerW < 20 ? 0 : (compact ? 2 : 4);
        int quickAvail = Math.max(0, innerW - quickGap * 3);
        int followW = (quickAvail * 25) / 100;
        int stayW = (quickAvail * 22) / 100;
        int summonW = (quickAvail * 22) / 100;
        int muteW = quickAvail - followW - stayW - summonW;
        int stayX = innerX + followW + quickGap;
        int summonX = stayX + stayW + quickGap;
        int muteX = summonX + summonW + quickGap;
        Rect followButton = clipRect(innerX, quickY, followW, quickH, innerRight, innerBottom);
        Rect stayButton = clipRect(stayX, quickY, stayW, quickH, innerRight, innerBottom);
        Rect summonButton = clipRect(summonX, quickY, summonW, quickH, innerRight, innerBottom);
        Rect muteButton = clipRect(muteX, quickY, muteW, quickH, innerRight, innerBottom);

        // Status banner and remaining scrollable history viewport.
        int bannerY = quickY - gapAfterBanner - bannerH;
        Rect banner = clipRect(innerX, bannerY, innerW, bannerH, innerRight, innerBottom);

        int historyBottom = Math.max(historyTop, bannerY - gapBeforeBanner);
        Rect history = clipRect(innerX, historyTop, innerW, historyBottom - historyTop, innerRight, innerBottom);

        return new DialogueSplitLayout(
                safeW,
                safeH,
                compact,
                showOnboarding,
                worldViewport,
                panel,
                headerTitle,
                settingsButton,
                closeButton,
                statusRow,
                statusBadge,
                onboardingStrip,
                onboardingText,
                onboardingButton,
                history,
                banner,
                followButton,
                stayButton,
                summonButton,
                muteButton,
                inputBox,
                detailButton,
                cancelButton,
                sendButton);
    }

    private static PanelMetrics computePanelMetrics(int safeW, int safeH) {
        int margin;
        if (safeW < 40 || safeH < 40) {
            margin = 0;
        } else if (safeW < 400 || safeH < 260) {
            margin = 4;
        } else if (safeW < 600) {
            margin = 6;
        } else if (safeW < 1000) {
            margin = 8;
        } else {
            margin = 10;
        }

        // Exact ceil(0.40 * safeW) in long arithmetic to avoid overflow and floating-point drift.
        int minViewportW = (int) ((safeW * 2L + 4L) / 5L);
        int maxPanelW = Math.max(0, safeW - margin - minViewportW);
        int panelW;
        if (safeW >= 320) {
            long desired = MIN_SUPPORTED_PANEL_WIDTH + ((safeW - 320L) * 7L) / 20L;
            int clampedDesired = (int) Math.max(MIN_SUPPORTED_PANEL_WIDTH, Math.min(MAX_PANEL_WIDTH, desired));
            panelW = Math.min(clampedDesired, maxPanelW);
        } else {
            panelW = maxPanelW;
        }
        int panelH = Math.max(0, safeH - margin * 2);
        int panelX = Math.max(0, safeW - margin - panelW);
        int panelY = panelH > 0 ? margin : 0;
        return new PanelMetrics(panelX, panelY, panelW, panelH);
    }

    private static int scaleDown(int value, int available, int total) {
        if (value <= 0 || available <= 0 || total <= 0) {
            return 0;
        }
        return (int) ((long) value * available / total);
    }

    private static int clamp(int value, int min, int max) {
        if (max < min) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }

    private static Rect safeRect(int x, int y, int width, int height) {
        if (width <= 0 || height <= 0) {
            return Rect.EMPTY;
        }
        return new Rect(Math.max(0, x), Math.max(0, y), width, height);
    }

    private static Rect clipRect(int x, int y, int width, int height, int maxX, int maxY) {
        if (width <= 0 || height <= 0 || x >= maxX || y >= maxY) {
            return Rect.EMPTY;
        }
        int clampedW = Math.min(width, maxX - x);
        int clampedH = Math.min(height, maxY - y);
        if (clampedW <= 0 || clampedH <= 0) {
            return Rect.EMPTY;
        }
        return new Rect(Math.max(0, x), Math.max(0, y), clampedW, clampedH);
    }
}
