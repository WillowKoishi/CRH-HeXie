package willow.train.hexie.ui.screens.itrains;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.itrains.iTrainsAction;
import willow.train.hexie.core.itrains.iTrainsCategory;
import willow.train.hexie.core.itrains.iTrainsConsistAction;
import willow.train.hexie.core.itrains.iTrainsData;
import willow.train.hexie.core.itrains.iTrainsPresets;
import willow.train.hexie.core.itrains.iTrainsSummary;
import willow.train.hexie.ui.menu.iTrainsMenu;
import willow.train.hexie.ui.screens.base.TextInputScreen;
import willow.train.hexie.ui.screens.itrains.aqua.AquaButton;
import willow.train.hexie.ui.screens.itrains.aqua.AquaCheckbox;
import willow.train.hexie.ui.screens.itrains.aqua.AquaColorPicker;
import willow.train.hexie.ui.screens.itrains.aqua.AquaEditBox;
import willow.train.hexie.ui.screens.itrains.aqua.AquaSidebarRow;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;
import willow.train.hexie.ui.screens.itrains.aqua.iTrainsGenieEffect;
import willow.train.hexie.ui.screens.itrains.consist.iTrainsConsistBar;
import willow.train.hexie.ui.screens.itrains.pane.AppearancePane;
import willow.train.hexie.ui.screens.itrains.pane.BogeyPane;
import willow.train.hexie.ui.screens.itrains.pane.CarriageNoPane;
import willow.train.hexie.ui.screens.itrains.pane.CarriageTypePane;
import willow.train.hexie.ui.screens.itrains.pane.ColorSwatchSpot;
import willow.train.hexie.ui.screens.itrains.pane.ElectronicNumberPane;
import willow.train.hexie.ui.screens.itrains.pane.EndFace25gPane;
import willow.train.hexie.ui.screens.itrains.pane.HeadNumberPane;
import willow.train.hexie.ui.screens.itrains.pane.LacqueredBoardPane;
import willow.train.hexie.ui.screens.itrains.pane.ModernMarkingPane;
import willow.train.hexie.ui.screens.itrains.pane.OverviewPane;
import willow.train.hexie.ui.screens.itrains.pane.PanelTextPane;
import willow.train.hexie.ui.screens.itrains.pane.TrainSpeedPane;
import willow.train.hexie.ui.screens.itrains.pane.iTrainsCategoryPane;
import willow.train.hexie.ui.screens.itrains.pane.iTrainsPaneContext;

/**
 * Unified iTrains management screen styled after classic 2001–2010 Mac OS X Aqua & iTunes.
 * Coordinates window chrome, sidebar navigation (including the always-present Overview pane),
 * consist toolbar, floating HSV color picker, and modular per-category editing panes.
 */
public final class iTrainsScreen extends TextInputScreen<iTrainsMenu>
        implements iTrainsPaneContext, iTrainsConsistBar.Host {
    private static final int SIDEBAR_W = 128;
    private static final int SIDEBAR_HEADER_H = 15;
    private static final int CONTENT_TOP_OFFSET = 19;
    private static final int HEADER_H = 26;
    private static final int FOOTER_H = 24;
    private static final int ROW_H = 20;
    private static final int WINDOW_SAFE_MARGIN = 6;

    private final Random random = new Random();
    private final iTrainsDraftState[] carriageStates;
    private int activeCarriageIndex;
    private int clickedCarriageIndex;
    private @Nullable iTrainsData cachedTemplate;

    private @Nullable Component statusFeedback;
    private int statusFeedbackColor = AquaTheme.AQUA_GREEN;
    private long statusFeedbackUntilMs = 0L;
    private int headerActionsLeftX = 0;

    // Free window dragging state
    private boolean hasCustomWindowPos = false;
    private int customLeftPos = 0;
    private int customTopPos = 0;
    private boolean windowDragging = false;
    private double windowDragOffsetX = 0.0;
    private double windowDragOffsetY = 0.0;

    // Delegated UI components
    private final iTrainsConsistBar consistBar;
    private final OverviewPane overviewPane = new OverviewPane();
    private final Map<iTrainsCategory, iTrainsCategoryPane> categoryPanes = new EnumMap<>(iTrainsCategory.class);
    private final Map<iTrainsCategory, AquaCheckbox> sidebarCheckboxes = new EnumMap<>(iTrainsCategory.class);
    private final List<ColorSwatchSpot> colorSwatchSpots = new ArrayList<>();
    private @Nullable AquaColorPicker colorPicker;
    private @Nullable AquaButton applyBtn;

    // macOS Dock Genie open/close animation
    private final iTrainsGenieEffect genieEffect = new iTrainsGenieEffect();
    private boolean genieOpenTriggered = false;
    private boolean capturingGenieFrame = false;
    private boolean closingConfirmed = false;

    public iTrainsScreen(iTrainsMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = menu.isAssembledTrain() ? 468 : 424;
        this.imageHeight = menu.isAssembledTrain() ? 316 + iTrainsConsistBar.BAR_H : 250;
        this.carriageStates = new iTrainsDraftState[menu.carriages.size()];
        for (int i = 0; i < menu.carriages.size(); i++) {
            this.carriageStates[i] = new iTrainsDraftState(menu.carriages.get(i));
        }
        this.activeCarriageIndex = Math.max(0, Math.min(this.carriageStates.length - 1, menu.initialCarriageIndex));
        this.clickedCarriageIndex = this.activeCarriageIndex;
        this.cachedTemplate = menu.templateData;
        this.consistBar = new iTrainsConsistBar(this);
        registerCategoryPanes();
        menu.setConsistResultListener(this.consistBar::onConsistResult);
    }

    private void registerCategoryPanes() {
        categoryPanes.put(iTrainsCategory.CARRIAGE_TYPE, new CarriageTypePane());
        categoryPanes.put(iTrainsCategory.LACQUERED_BOARD, new LacqueredBoardPane());
        categoryPanes.put(iTrainsCategory.CARRIAGE_NO, new CarriageNoPane());
        categoryPanes.put(iTrainsCategory.TRAIN_SPEED, new TrainSpeedPane());
        categoryPanes.put(iTrainsCategory.MODERN_MARKING, new ModernMarkingPane());
        categoryPanes.put(iTrainsCategory.PANEL_TEXT, new PanelTextPane());
        categoryPanes.put(iTrainsCategory.ELECTRONIC_NUMBER, new ElectronicNumberPane());
        categoryPanes.put(iTrainsCategory.HEAD_NUMBER, new HeadNumberPane());
        categoryPanes.put(iTrainsCategory.ENDFACE_25G, new EndFace25gPane());
        categoryPanes.put(iTrainsCategory.APPEARANCE, new AppearancePane());
        categoryPanes.put(iTrainsCategory.BOGEY, new BogeyPane());
    }

    private iTrainsCategoryPane activePane() {
        iTrainsCategory cat = draft().activeCategory;
        return cat == null ? overviewPane : categoryPanes.getOrDefault(cat, overviewPane);
    }

    @Override
    public void onClose() {
        if (closingConfirmed) {
            super.onClose();
            return;
        }
        if (genieEffect.isClosing()) {
            finishClosingNow();
            return;
        }
        colorPicker = null;
        windowDragging = false;
        consistBar.cancelDrag();
        clearFocus();
        genieEffect.startClose();
    }

    private void finishClosingNow() {
        closingConfirmed = true;
        genieEffect.finishImmediately();
        super.onClose();
    }

    @Override
    public void removed() {
        genieEffect.close();
        menu.setConsistResultListener(null);
        colorPicker = null;
        windowDragging = false;
        consistBar.cancelDrag();
        overviewPane.onClose();
        for (iTrainsCategoryPane pane : categoryPanes.values()) {
            pane.onClose();
        }
        super.removed();
    }

    @Override
    protected void init() {
        int preferredW = hasTrainBar() ? 468 : 424;
        int preferredH = hasTrainBar() ? 316 + iTrainsConsistBar.BAR_H : 250;
        this.imageWidth = Math.min(preferredW, Math.max(320, this.width - 8));
        this.imageHeight = Math.min(preferredH, Math.max(204, this.height - 6));
        super.init();
        if (hasCustomWindowPos) {
            this.leftPos = clampWindowX(customLeftPos);
            this.topPos = clampWindowY(customTopPos);
            this.customLeftPos = this.leftPos;
            this.customTopPos = this.topPos;
        }
        if (hasTrainBar()) {
            consistBar.ensureActiveCarriageVisible();
        }
        rebuildAllWidgets();
        if (!genieOpenTriggered) {
            genieOpenTriggered = true;
            genieEffect.startOpen();
        } else if (genieEffect.isClosing()) {
            finishClosingNow();
        } else if (genieEffect.isOpening()) {
            genieEffect.finishImmediately();
        }
    }

    private boolean hasTrainBar() {
        return menu.isAssembledTrain();
    }

    private int topAreaH() {
        return HEADER_H + (hasTrainBar() ? iTrainsConsistBar.BAR_H : 0);
    }

    private int clampWindowX(int candidate) {
        int maxX = this.width - this.imageWidth - WINDOW_SAFE_MARGIN;
        return maxX <= WINDOW_SAFE_MARGIN
                ? (this.width - this.imageWidth) / 2
                : Mth.clamp(candidate, WINDOW_SAFE_MARGIN, maxX);
    }

    private int clampWindowY(int candidate) {
        int maxY = this.height - this.imageHeight - WINDOW_SAFE_MARGIN;
        return maxY <= WINDOW_SAFE_MARGIN
                ? (this.height - this.imageHeight) / 2
                : Mth.clamp(candidate, WINDOW_SAFE_MARGIN, maxY);
    }

    private boolean canDragMainWindow() {
        return this.width > this.imageWidth + WINDOW_SAFE_MARGIN * 2
                || this.height > this.imageHeight + WINDOW_SAFE_MARGIN * 2;
    }

    private boolean isOverCloseTrafficLight(double mouseX, double mouseY) {
        int tx = leftPos + 8;
        int ty = topPos + 9;
        return mouseX >= tx - 1 && mouseX < tx + 9 && mouseY >= ty - 1 && mouseY < ty + 9;
    }

    private boolean isOverDraggableTitlebar(double mouseX, double mouseY) {
        int rightLimit = headerActionsLeftX > leftPos ? headerActionsLeftX - 2 : leftPos + imageWidth - 4;
        return mouseX >= leftPos && mouseX < rightLimit
                && mouseY >= topPos && mouseY < topPos + HEADER_H
                && !isOverCloseTrafficLight(mouseX, mouseY);
    }

    private void moveMainWindowTo(int nextLeft, int nextTop) {
        int clampedLeft = clampWindowX(nextLeft);
        int clampedTop = clampWindowY(nextTop);
        int dx = clampedLeft - this.leftPos;
        int dy = clampedTop - this.topPos;
        if (dx == 0 && dy == 0) return;
        this.leftPos = clampedLeft;
        this.topPos = clampedTop;
        this.customLeftPos = clampedLeft;
        this.customTopPos = clampedTop;
        this.hasCustomWindowPos = true;
        this.headerActionsLeftX += dx;
        for (var child : children()) {
            if (child instanceof AbstractWidget widget) {
                widget.setPosition(widget.getX() + dx, widget.getY() + dy);
            }
        }
        for (int i = 0; i < colorSwatchSpots.size(); i++) {
            colorSwatchSpots.set(i, colorSwatchSpots.get(i).translated(dx, dy));
        }
        activePane().onWindowMoved(dx, dy);
    }

    private int sidebarTotalRows() {
        return 1 + draft().visibleCategories.size();
    }

    private int sidebarVisibleRows() {
        int available = imageHeight - topAreaH() - SIDEBAR_HEADER_H - FOOTER_H - 7;
        return Math.max(1, available / (ROW_H + 1));
    }

    private void ensureActiveSidebarRowVisible() {
        iTrainsDraftState state = draft();
        int targetIdx = state.activeCategory == null
                ? 0
                : 1 + state.visibleCategories.indexOf(state.activeCategory);
        if (targetIdx < 0) targetIdx = 0;
        int maxRows = sidebarVisibleRows();
        if (targetIdx < state.sidebarScroll) {
            state.sidebarScroll = targetIdx;
        } else if (targetIdx >= state.sidebarScroll + maxRows) {
            state.sidebarScroll = targetIdx - maxRows + 1;
        }
        state.sidebarScroll = Mth.clamp(state.sidebarScroll, 0, Math.max(0, sidebarTotalRows() - maxRows));
    }

    private void rebuildAllWidgets() {
        clearWidgets();
        colorSwatchSpots.clear();
        colorPicker = null;
        sidebarCheckboxes.clear();
        applyBtn = null;
        overviewPane.clearRefs();
        for (iTrainsCategoryPane pane : categoryPanes.values()) {
            pane.clearRefs();
        }

        iTrainsDraftState state = draft();

        // Header toolbar actions (top-right): [翻转车厢] [保存模板] [加载模板]
        int btnY = topPos + 4;
        int btnW = imageWidth >= 390 ? 54 : 44;
        int btnGap = 4;
        int loadX = leftPos + imageWidth - btnW - 6;
        int saveX = loadX - btnW - btnGap;
        this.headerActionsLeftX = saveX;

        AquaButton loadBtn = AquaButton.toolbar(loadX, btnY, btnW, 18,
                Component.translatable("gui.hexie.itrains.load_template"), b -> {
                    if (cachedTemplate != null) {
                        state.loadFromData(cachedTemplate, true);
                        rebuildAllWidgets();
                    }
                });
        loadBtn.active = cachedTemplate != null;
        addRenderableWidget(loadBtn);

        addRenderableWidget(AquaButton.toolbar(saveX, btnY, btnW, 18,
                Component.translatable("gui.hexie.itrains.save_template"), b -> {
                    flushActive();
                    iTrainsData snapshot = state.toData();
                    this.cachedTemplate = snapshot;
                    HexieBridges.sync().sendiTrainsUpdate(
                            menu.containerId, activeCarriageIndex, iTrainsAction.SAVE_TEMPLATE, snapshot, state.applyMask);
                    rebuildAllWidgets();
                }));

        if (menu.supportsConsistEdit) {
            int flipX = saveX - btnW - btnGap;
            this.headerActionsLeftX = flipX;
            Component flipError = consistBar.validateFlip180(activeCarriageIndex);
            Component flipTip = flipError != null
                    ? Component.translatable("gui.hexie.itrains.flip_tooltip_blocked", flipError)
                    : Component.translatable("gui.hexie.itrains.flip_tooltip", activeCarriageIndex + 1);
            AquaButton flipBtn = AquaButton.toolbar(flipX, btnY, btnW, 18,
                    Component.translatable("gui.hexie.itrains.flip_carriage"), b -> {
                        if (consistBar.isOpInFlight()) return;
                        Component err = consistBar.validateFlip180(activeCarriageIndex);
                        if (err != null) {
                            showStatusFeedback(err, AquaTheme.AQUA_RED, 3000L);
                            return;
                        }
                        consistBar.setOpInFlight(true);
                        HexieBridges.sync().sendiTrainsConsistOp(
                                menu.containerId, iTrainsConsistAction.FLIP_180, activeCarriageIndex, activeCarriageIndex);
                        rebuildAllWidgets();
                    }).withTooltip(Tooltip.create(flipTip));
            flipBtn.active = !consistBar.isOpInFlight() && flipError == null;
            addRenderableWidget(flipBtn);
        }

        if (hasTrainBar()) {
            consistBar.buildWidgets(this::addRenderableWidget);
        }

        // Left Finder / iTunes Source-List sidebar: row 0 = always-present Overview, rows 1..N = hit categories
        int topH = topAreaH();
        int sideX = leftPos + 4;
        int sideY = topPos + topH + SIDEBAR_HEADER_H + 4;
        int totalRows = sidebarTotalRows();
        int maxRows = sidebarVisibleRows();
        int maxScroll = Math.max(0, totalRows - maxRows);
        state.sidebarScroll = Mth.clamp(state.sidebarScroll, 0, maxScroll);
        boolean hasScrollbar = maxScroll > 0;
        int scrollbarPad = hasScrollbar ? 7 : 0;
        int fullRowW = SIDEBAR_W - 5 - scrollbarPad;
        int catTabW = SIDEBAR_W - 22 - scrollbarPad;
        int visibleEnd = Math.min(totalRows, state.sidebarScroll + maxRows);

        for (int vIdx = state.sidebarScroll; vIdx < visibleEnd; vIdx++) {
            int rowY = sideY + (vIdx - state.sidebarScroll) * (ROW_H + 1);
            if (vIdx == 0) {
                AquaSidebarRow overviewRow = new AquaSidebarRow(
                        sideX, rowY, fullRowW, ROW_H - 1,
                        Component.translatable("gui.hexie.itrains.cat.overview"),
                        -1, state.activeCategory == null, b -> {
                            if (state.activeCategory != null) {
                                flushActive();
                                state.activeCategory = null;
                                ensureActiveSidebarRowVisible();
                                rebuildAllWidgets();
                            }
                        });
                addRenderableWidget(overviewRow);
            } else {
                iTrainsCategory cat = state.visibleCategories.get(vIdx - 1);
                boolean checked = cat.inMask(state.applyMask);
                int hits = state.summary.countFor(cat);
                AquaCheckbox checkBtn = new AquaCheckbox(sideX, rowY, 16, ROW_H - 1, checked, b -> {
                    flushActive();
                    state.applyMask ^= cat.bit();
                    rebuildAllWidgets();
                });
                sidebarCheckboxes.put(cat, checkBtn);
                addRenderableWidget(checkBtn);

                AquaSidebarRow tabBtn = new AquaSidebarRow(
                        sideX + 17, rowY, catTabW, ROW_H - 1,
                        Component.translatable(OverviewPane.categoryKey(cat)), hits, cat == state.activeCategory, b -> {
                            if (state.activeCategory != cat) {
                                flushActive();
                                state.activeCategory = cat;
                                ensureActiveSidebarRowVisible();
                                rebuildAllWidgets();
                            }
                        });
                addRenderableWidget(tabBtn);
            }
        }

        // Right content pane (Overview or selected editing category)
        activePane().build(this, contentX(), contentY(), contentW());

        // Footer buttons
        int footY = topPos + imageHeight - FOOTER_H + 3;
        AquaButton selectHitsBtn = AquaButton.silver(leftPos + 6, footY, 64, 18,
                Component.translatable("gui.hexie.itrains.select_hits"), b -> {
                    flushActive();
                    state.applyMask = state.summary.defaultApplyMask() & state.visibleCategoryMask;
                    rebuildAllWidgets();
                });
        selectHitsBtn.active = !state.visibleCategories.isEmpty();
        addRenderableWidget(selectHitsBtn);

        AquaButton selectNoneBtn = AquaButton.silver(leftPos + 74, footY, 48, 18,
                Component.translatable("gui.hexie.itrains.select_none"), b -> {
                    flushActive();
                    state.applyMask = 0;
                    rebuildAllWidgets();
                });
        selectNoneBtn.active = !state.visibleCategories.isEmpty();
        addRenderableWidget(selectNoneBtn);

        boolean multiCarTrain = carriageStates.length > 1;
        int cancelW = 54;
        int applyW = 92;
        addRenderableWidget(AquaButton.silver(leftPos + imageWidth - cancelW - 6, footY, cancelW, 18,
                Component.translatable(multiCarTrain
                        ? "gui.hexie.itrains.close"
                        : "container.hexie.carriage_type_sign_edit_menu.cancel"),
                b -> onClose()));

        AquaButton applyButton = AquaButton.primary(leftPos + imageWidth - cancelW - applyW - 10, footY, applyW, 18,
                Component.translatable("gui.hexie.itrains.apply"), b -> {
                    flushActive();
                    iTrainsData payload = state.toData();
                    state.markApplied(payload);
                    HexieBridges.sync().sendiTrainsUpdate(
                            menu.containerId, activeCarriageIndex, iTrainsAction.APPLY,
                            payload, state.applyMask & state.visibleCategoryMask);
                    overviewPane.onApplied();
                    if (multiCarTrain) {
                        showStatusFeedback(
                                Component.translatable("gui.hexie.itrains.applied_toast", activeCarriageIndex + 1),
                                AquaTheme.AQUA_GREEN, 2500L);
                        rebuildAllWidgets();
                    } else {
                        onClose();
                    }
                });
        applyButton.active = !state.visibleCategories.isEmpty() && (state.applyMask & state.visibleCategoryMask) != 0;
        this.applyBtn = applyButton;
        addRenderableWidget(applyButton);
    }

    // ---- Input routing ----

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (genieEffect.isAnimating()) return true;
        if (colorPicker != null || activePane().hasActiveOverlay()) return true;
        if (hasTrainBar() && consistBar.mouseScrolled(mouseX, mouseY, scrollY)) return true;

        int topH = topAreaH();
        iTrainsDraftState state = draft();
        int maxRows = sidebarVisibleRows();
        int maxScroll = Math.max(0, sidebarTotalRows() - maxRows);
        if (maxScroll > 0 && scrollY != 0.0
                && mouseX >= leftPos && mouseX < leftPos + SIDEBAR_W
                && mouseY >= topPos + topH && mouseY < topPos + imageHeight - FOOTER_H) {
            int next = Mth.clamp(state.sidebarScroll + (scrollY > 0.0 ? -1 : 1), 0, maxScroll);
            if (next != state.sidebarScroll) {
                flushActive();
                state.sidebarScroll = next;
                rebuildAllWidgets();
            }
            return true;
        }
        if (scrollY != 0.0
                && mouseX >= leftPos + SIDEBAR_W && mouseX < leftPos + imageWidth
                && mouseY >= topPos + topH && mouseY < topPos + imageHeight - FOOTER_H
                && activePane().mouseScrolled(this, mouseX, mouseY, scrollY)) {
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (genieEffect.isAnimating()) {
            if (keyCode == 256) {
                onClose();
            }
            return true;
        }
        if (colorPicker != null) {
            if (keyCode == 256) {
                colorPicker.cancelAndClose();
                return true;
            }
            if (keyCode == 257 || keyCode == 335) {
                colorPicker = null;
                return true;
            }
            return true;
        }
        if (keyCode == 256 && consistBar.isDragActive()) {
            consistBar.cancelDrag();
            return true;
        }
        if (activePane().keyPressed(this, keyCode, scanCode, modifiers)) {
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (genieEffect.isAnimating()) return true;
        return super.charTyped(codePoint, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (genieEffect.isAnimating()) return true;
        if (colorPicker != null) {
            return colorPicker.mouseClicked(mouseX, mouseY, button);
        }
        if (activePane().hasActiveOverlay() && activePane().mouseClicked(this, mouseX, mouseY, button)) {
            return true;
        }
        if (button == 1 && consistBar.isDragActive()) {
            consistBar.cancelDrag();
            return true;
        }
        if (button == 0 && isOverCloseTrafficLight(mouseX, mouseY)) {
            onClose();
            return true;
        }
        if (button == 0 && canDragMainWindow() && isOverDraggableTitlebar(mouseX, mouseY)) {
            windowDragging = true;
            windowDragOffsetX = mouseX - leftPos;
            windowDragOffsetY = mouseY - topPos;
            setDragging(true);
            return true;
        }
        if (button == 0) {
            for (ColorSwatchSpot spot : colorSwatchSpots) {
                if (spot.contains(mouseX, mouseY)) {
                    clearFocus();
                    int initRgb = spot.colorGetter().getAsInt();
                    this.colorPicker = new AquaColorPicker(
                            spot.x() + spot.w() / 2, spot.y(),
                            this.width, this.height, initRgb,
                            spot.onLiveChange(), () -> this.colorPicker = null);
                    return true;
                }
            }
        }
        if (hasTrainBar() && consistBar.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (activePane().mouseClicked(this, mouseX, mouseY, button)) {
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (genieEffect.isAnimating()) return true;
        if (colorPicker != null) {
            return colorPicker.mouseDragged(mouseX, mouseY);
        }
        if (button == 0 && windowDragging) {
            moveMainWindowTo(
                    (int) Math.round(mouseX - windowDragOffsetX),
                    (int) Math.round(mouseY - windowDragOffsetY));
            return true;
        }
        if (hasTrainBar() && consistBar.mouseDragged(mouseX, mouseY, button)) {
            return true;
        }
        if (activePane().mouseDragged(this, mouseX, mouseY, button, dragX, dragY)) {
            return true;
        }
        if (button == 0 && isDragging() && getFocused() != null
                && getFocused().mouseDragged(mouseX, mouseY, button, dragX, dragY)) {
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (genieEffect.isAnimating()) return true;
        if (colorPicker != null) {
            return colorPicker.mouseReleased();
        }
        if (button == 0 && windowDragging) {
            windowDragging = false;
            setDragging(false);
            return true;
        }
        if (hasTrainBar() && consistBar.mouseReleased(button)) {
            return true;
        }
        if (activePane().mouseReleased(this, mouseX, mouseY, button)) {
            return true;
        }
        boolean wasDragging = isDragging();
        setDragging(false);
        if (wasDragging && getFocused() != null && getFocused().mouseReleased(mouseX, mouseY, button)) {
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    // ---- Rendering ----

    @Override
    protected void renderBg(GuiGraphics gui, float partialTick, int mouseX, int mouseY) {
        int x0 = leftPos;
        int y0 = topPos;
        int topH = topAreaH();
        int effMouseX = colorPicker == null ? mouseX : -1;
        int effMouseY = colorPicker == null ? mouseY : -1;

        AquaTheme.drawWindowFrame(
                gui, x0, y0, imageWidth, imageHeight,
                HEADER_H, topH, SIDEBAR_W, FOOTER_H, hasTrainBar());

        boolean closeHover = colorPicker == null && isOverCloseTrafficLight(mouseX, mouseY);
        AquaTheme.drawCloseOrb(gui, x0 + 8, y0 + 9, closeHover);

        int lcdX = x0 + 22;
        int lcdRight = Math.max(lcdX + 80, (headerActionsLeftX > 0 ? headerActionsLeftX : x0 + imageWidth - 120) - 6);
        AquaTheme.drawItunesLcd(gui, lcdX, y0 + 3, lcdRight - lcdX, 20);

        if (hasTrainBar()) {
            consistBar.renderBg(gui, effMouseX, effMouseY);
        }

        // Sidebar section header & right content divider
        int headerLineY = y0 + topH + SIDEBAR_HEADER_H;
        gui.fillGradient(x0 + 1, y0 + topH + 1, x0 + SIDEBAR_W, headerLineY, 0xFFD2DAE6, 0xFFC5CFE0);
        gui.hLine(x0 + 1, x0 + SIDEBAR_W - 1, headerLineY, 0xFFA4B0C2);
        gui.hLine(x0 + 1, x0 + SIDEBAR_W - 1, headerLineY + 1, 0x88FFFFFF);
        gui.hLine(x0 + SIDEBAR_W + 7, x0 + imageWidth - 7, headerLineY + 1, 0xFFD0D6E0);
        gui.hLine(x0 + SIDEBAR_W + 7, x0 + imageWidth - 7, headerLineY + 2, 0xBBFFFFFF);

        int totalRows = sidebarTotalRows();
        int maxRows = sidebarVisibleRows();
        int maxScroll = Math.max(0, totalRows - maxRows);
        if (maxScroll > 0) {
            int trackX = x0 + SIDEBAR_W - 7;
            int trackTop = y0 + topH + SIDEBAR_HEADER_H + 4;
            int trackHeight = Math.max(20, maxRows * (ROW_H + 1) - 2);
            AquaTheme.drawVerticalScrollbar(
                    gui, trackX, trackTop, trackHeight,
                    draft().sidebarScroll, maxScroll, maxRows, totalRows);
        }

        activePane().renderBg(gui, this, effMouseX, effMouseY);

        for (ColorSwatchSpot spot : colorSwatchSpots) {
            if (!spot.drawWell()) continue;
            AquaTheme.drawClickableSwatch(
                    gui, spot.x(), spot.y(), spot.w(), spot.h(),
                    spot.colorGetter().getAsInt(), spot.contains(effMouseX, effMouseY));
        }
    }

    @Override
    public void renderBackground(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        if (capturingGenieFrame) {
            this.renderBg(gui, partialTick, mouseX, mouseY);
            return;
        }
        super.renderBackground(gui, mouseX, mouseY, partialTick);
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        if (genieEffect.isAnimating()) {
            boolean wasClosing = genieEffect.isClosing();
            boolean stillAnimating = genieEffect.renderFrame(
                    gui, this.width, this.height,
                    this.leftPos, this.topPos, this.imageWidth, this.imageHeight,
                    menu.hand,
                    () -> renderWindowForGenieCapture(gui, partialTick));
            if (stillAnimating) {
                return;
            }
            if (wasClosing) {
                finishClosingNow();
                return;
            }
        }

        boolean modalOverlay = colorPicker != null || activePane().hasActiveOverlay();
        int bgMouseX = modalOverlay ? -1000 : mouseX;
        int bgMouseY = modalOverlay ? -1000 : mouseY;
        super.render(gui, bgMouseX, bgMouseY, partialTick);

        activePane().renderOverlay(gui, this, mouseX, mouseY);

        if (colorPicker != null) {
            colorPicker.render(gui, font, mouseX, mouseY);
            return;
        }
        if (activePane().hasActiveOverlay()) {
            return;
        }
        for (ColorSwatchSpot spot : colorSwatchSpots) {
            if (spot.contains(mouseX, mouseY)) {
                gui.renderTooltip(font, Component.translatable("gui.hexie.itrains.color_swatch_hint"), mouseX, mouseY);
                return;
            }
        }
        if (hasTrainBar()) {
            consistBar.renderOverlay(gui, mouseX, mouseY);
        }
    }

    private void renderWindowForGenieCapture(GuiGraphics gui, float partialTick) {
        capturingGenieFrame = true;
        try {
            super.render(gui, -1000, -1000, partialTick);
        } finally {
            capturingGenieFrame = false;
        }
    }

    @Override
    protected void renderLabels(GuiGraphics gui, int mouseX, int mouseY) {
        iTrainsDraftState state = draft();
        iTrainsSummary currentSummary = state.summary;

        // iTunes LCD header
        int lcdX = 22;
        int lcdRight = Math.max(lcdX + 80, (headerActionsLeftX > 0 ? headerActionsLeftX - leftPos : imageWidth - 120) - 6);
        int lcdTextMaxW = Math.max(36, lcdRight - lcdX - 27);
        AquaTheme.drawAppIcon(gui, lcdX + 4, 5);
        AquaTheme.drawText(gui, font, title, lcdX + 23, 4.5f, AquaTheme.TEXT_LCD_TITLE);

        Component modeBadge;
        if (currentSummary.contraption()) {
            modeBadge = carriageStates.length > 1
                    ? Component.translatable("gui.hexie.itrains.mode_contraption_consist",
                            activeCarriageIndex + 1, carriageStates.length,
                            currentSummary.scannedBlocks(), currentSummary.totalEditableTargets())
                    : Component.translatable("gui.hexie.itrains.mode_contraption",
                            currentSummary.scannedBlocks(), currentSummary.totalEditableTargets());
        } else {
            modeBadge = Component.translatable(currentSummary.usedSuperGlue()
                            ? "gui.hexie.itrains.mode_static_glue"
                            : "gui.hexie.itrains.mode_static_bfs",
                    currentSummary.scannedBlocks(), currentSummary.totalEditableTargets());
        }
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, modeBadge.getString(), lcdTextMaxW),
                lcdX + 23, 13.5f, AquaTheme.TEXT_LCD_SUB);

        if (hasTrainBar()) {
            Component consistLbl = Component.translatable("gui.hexie.itrains.consist_label");
            AquaTheme.drawText(gui, font, consistLbl, 8, HEADER_H + 8, 0x99FFFFFF);
            AquaTheme.drawText(gui, font, consistLbl, 8, HEADER_H + 7, AquaTheme.TEXT_PRIMARY);
        }

        int topH = topAreaH();
        Component sidebarHeader = Component.translatable("gui.hexie.itrains.sidebar_header");
        AquaTheme.drawText(gui, font, sidebarHeader, 8, topH + 5, 0xCCFFFFFF);
        AquaTheme.drawText(gui, font, sidebarHeader, 8, topH + 4, 0xFF425066);

        // Right pane title header
        int cx = SIDEBAR_W + 8;
        int cy = topH + 4;
        int cw = imageWidth - SIDEBAR_W - 14;
        if (state.activeCategory == null) {
            Component overviewHeader = Component.translatable("gui.hexie.itrains.overview.header");
            AquaTheme.drawText(gui, font, overviewHeader, cx, cy, AquaTheme.TEXT_HEADER_NAVY);
        } else {
            int hits = currentSummary.countFor(state.activeCategory);
            Component catHeader = Component.translatable(OverviewPane.categoryKey(state.activeCategory))
                    .append(Component.literal(" · "))
                    .append(Component.translatable("gui.hexie.itrains.hits", hits));
            AquaTheme.drawText(gui, font, catHeader, cx, cy, hits > 0 ? AquaTheme.TEXT_HEADER_NAVY : 0x9A6318);
        }

        activePane().renderLabels(gui, this, cx, topH + CONTENT_TOP_OFFSET, cw, mouseX, mouseY);
        renderFooterStatus(gui);
    }

    private void renderFooterStatus(GuiGraphics gui) {
        int maxTextW = Math.max(40, imageWidth - 54 - 92 - 16 - 128);
        int footTextY = imageHeight - FOOTER_H + 8;
        if (consistBar.isDragActive() && consistBar.dragPreviewError() != null) {
            String clipped = AquaTheme.trimText(font, consistBar.dragPreviewError().getString(), maxTextW);
            AquaTheme.drawText(gui, font, clipped, 128, footTextY, AquaTheme.AQUA_RED);
            return;
        }
        if (statusFeedback != null && System.currentTimeMillis() < statusFeedbackUntilMs) {
            String clipped = AquaTheme.trimText(font, statusFeedback.getString(), maxTextW);
            AquaTheme.drawText(gui, font, clipped, 128, footTextY, statusFeedbackColor);
            return;
        }
        iTrainsDraftState state = draft();
        int selectedCount = Integer.bitCount(state.applyMask & state.visibleCategoryMask);
        Component sel = Component.translatable("gui.hexie.itrains.selected_count", selectedCount);
        AquaTheme.drawText(gui, font, sel, 128, footTextY + 1, 0x88FFFFFF);
        AquaTheme.drawText(gui, font, sel, 128, footTextY, AquaTheme.TEXT_PRIMARY);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ---- iTrainsPaneContext & iTrainsConsistBar.Host implementations ----

    @Override
    public iTrainsMenu menu() {
        return this.menu;
    }

    @Override
    public iTrainsDraftState draft() {
        return carriageStates[activeCarriageIndex];
    }

    @Override
    public iTrainsDraftState[] allDrafts() {
        return carriageStates;
    }

    @Override
    public iTrainsDraftState[] carriageStates() {
        return carriageStates;
    }

    @Override
    public int activeCarriageIndex() {
        return activeCarriageIndex;
    }

    @Override
    public int menuContainerId() {
        return menu.containerId;
    }

    @Override
    public int clickedCarriageIndex() {
        return clickedCarriageIndex;
    }

    @Override
    public void setActiveCarriageIndex(int index) {
        this.activeCarriageIndex = Mth.clamp(index, 0, carriageStates.length - 1);
    }

    @Override
    public void setClickedCarriageIndex(int index) {
        this.clickedCarriageIndex = Mth.clamp(index, 0, carriageStates.length - 1);
    }

    @Override
    public String trainName() {
        return menu.trainName;
    }

    @Override
    public boolean isAssembledTrain() {
        return menu.isAssembledTrain();
    }

    @Override
    public boolean isCompact() {
        return contentH() < 156;
    }

    @Override
    public int leftPos() {
        return leftPos;
    }

    @Override
    public int topPos() {
        return topPos;
    }

    @Override
    public int imageWidth() {
        return imageWidth;
    }

    @Override
    public int headerH() {
        return HEADER_H;
    }

    @Override
    public int contentX() {
        return leftPos + SIDEBAR_W + 8;
    }

    @Override
    public int contentY() {
        return topPos + topAreaH() + CONTENT_TOP_OFFSET;
    }

    @Override
    public int contentW() {
        return imageWidth - SIDEBAR_W - 14;
    }

    @Override
    public int contentH() {
        return imageHeight - topAreaH() - CONTENT_TOP_OFFSET - FOOTER_H;
    }

    @Override
    public Font font() {
        return font;
    }

    @Override
    public Random random() {
        return random;
    }

    @Override
    public boolean isColorPickerOpen() {
        return colorPicker != null;
    }

    @Override
    public <T extends AbstractWidget> T addWidget(T widget) {
        return addRenderableWidget(widget);
    }

    @Override
    public EditBox addBox(int x, int y, int w, int h, String value, int maxLen) {
        AquaEditBox box = new AquaEditBox(font, x, y, Math.max(24, w), h, Component.empty());
        box.setMaxLength(maxLen);
        box.setValue(value == null ? "" : value);
        addRenderableWidget(box);
        return box;
    }

    @Override
    public EditBox addHintBox(int x, int y, int w, int h, String value, int maxLen, String hint) {
        EditBox box = addBox(x, y, w, h, value, maxLen);
        if (hint != null && !hint.isEmpty()) {
            box.setHint(Component.literal(hint));
        }
        return box;
    }

    @Override
    public void addColorPresetRow(int x, int y, int w, IntConsumer onPick) {
        int count = iTrainsPresets.COLOR_VALUES.length;
        int gap = 2;
        int bw = (w - gap * (count - 1)) / count;
        String[] shortKeys = {
            "gui.hexie.itrains.color.yellow",
            "gui.hexie.itrains.color.yellow_2",
            "gui.hexie.itrains.color.red",
            "gui.hexie.itrains.color.blue",
            "gui.hexie.itrains.color.blue_2",
            "gui.hexie.itrains.color.blue_3",
            "gui.hexie.itrains.color.black"
        };
        int btnH = isCompact() ? 14 : 15;
        for (int i = 0; i < count; i++) {
            int colorVal = iTrainsPresets.COLOR_VALUES[i];
            addRenderableWidget(AquaButton.toolbar(x + i * (bw + gap), y, bw, btnH,
                    Component.translatable(shortKeys[i]), b -> onPick.accept(colorVal)));
        }
    }

    @Override
    public void addColorSwatch(ColorSwatchSpot spot) {
        colorSwatchSpots.add(spot);
    }

    @Override
    public void flushActive() {
        activePane().flush(draft());
    }

    @Override
    public void flushActiveTab() {
        flushActive();
    }

    @Override
    public void requestRebuild() {
        rebuildAllWidgets();
    }

    @Override
    public void markCategorySelected(iTrainsCategory category) {
        iTrainsDraftState state = draft();
        state.applyMask |= category.bit();
        AquaCheckbox cb = sidebarCheckboxes.get(category);
        if (cb != null) {
            cb.setChecked(true);
        }
        if (applyBtn != null) {
            applyBtn.active = !state.visibleCategories.isEmpty() && (state.applyMask & state.visibleCategoryMask) != 0;
        }
    }

    @Override
    public void jumpToCategory(iTrainsCategory category) {
        jumpToCarriageCategory(activeCarriageIndex, category);
    }

    @Override
    public void jumpToCarriageCategory(int carriageIndex, iTrainsCategory category) {
        if (carriageIndex < 0 || carriageIndex >= carriageStates.length || category == null) return;
        flushActive();
        if (carriageIndex != activeCarriageIndex) {
            activeCarriageIndex = carriageIndex;
            if (hasTrainBar()) {
                consistBar.ensureActiveCarriageVisible();
            }
        }
        iTrainsDraftState target = draft();
        if (target.visibleCategories.contains(category)) {
            target.activeCategory = category;
            ensureActiveSidebarRowVisible();
        }
        rebuildAllWidgets();
    }

    @Override
    public void switchCarriage(int nextIndex) {
        if (nextIndex < 0 || nextIndex >= carriageStates.length || nextIndex == activeCarriageIndex) return;
        flushActive();
        activeCarriageIndex = nextIndex;
        if (hasTrainBar()) {
            consistBar.ensureActiveCarriageVisible();
        }
        rebuildAllWidgets();
    }

    @Override
    public void showStatusFeedback(Component message, int color, long durationMs) {
        this.statusFeedback = message;
        this.statusFeedbackColor = color;
        this.statusFeedbackUntilMs = System.currentTimeMillis() + durationMs;
    }

    @Override
    public void setScreenDragging(boolean dragging) {
        setDragging(dragging);
    }
}
