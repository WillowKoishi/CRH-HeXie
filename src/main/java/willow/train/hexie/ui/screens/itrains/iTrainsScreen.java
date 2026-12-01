package willow.train.hexie.ui.screens.itrains;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.core.api.display.PassengerCarriageNumber;
import willow.train.hexie.core.itrains.iTrainsAction;
import willow.train.hexie.core.itrains.iTrainsCarriage;
import willow.train.hexie.core.itrains.iTrainsCategory;
import willow.train.hexie.core.itrains.iTrainsConsistAction;
import willow.train.hexie.core.itrains.iTrainsConsistResult;
import willow.train.hexie.core.itrains.iTrainsCouplerEnd;
import willow.train.hexie.core.itrains.iTrainsData;
import willow.train.hexie.core.itrains.iTrainsData.AppearanceData;
import willow.train.hexie.core.itrains.iTrainsData.BogeyData;
import willow.train.hexie.core.itrains.iTrainsData.BogeyEntryData;
import willow.train.hexie.core.itrains.iTrainsData.CarriageNoData;
import willow.train.hexie.core.itrains.iTrainsData.CarriageTypeData;
import willow.train.hexie.core.itrains.iTrainsData.ElectronicNumberData;
import willow.train.hexie.core.itrains.iTrainsData.EndFace25gData;
import willow.train.hexie.core.itrains.iTrainsData.HeadNumberData;
import willow.train.hexie.core.itrains.iTrainsData.LacqueredBoardData;
import willow.train.hexie.core.itrains.iTrainsData.ModernMarkingData;
import willow.train.hexie.core.itrains.iTrainsData.PanelTextData;
import willow.train.hexie.core.itrains.iTrainsData.TrainSpeedData;
import willow.train.hexie.core.itrains.iTrainsPresets;
import willow.train.hexie.core.itrains.iTrainsSummary;
import willow.train.hexie.ui.menu.iTrainsMenu;
import willow.train.hexie.ui.screens.base.TextInputScreen;
import willow.train.hexie.ui.screens.itrains.iTrainsAquaTheme.AquaButton;
import willow.train.hexie.ui.screens.itrains.iTrainsAquaTheme.AquaCheckbox;
import willow.train.hexie.ui.screens.itrains.iTrainsAquaTheme.AquaColorPicker;
import willow.train.hexie.ui.screens.itrains.iTrainsAquaTheme.AquaEditBox;
import willow.train.hexie.ui.screens.itrains.iTrainsAquaTheme.AquaIntSlider;
import willow.train.hexie.ui.screens.itrains.iTrainsAquaTheme.AquaSidebarRow;
import willow.train.hexie.ui.screens.itrains.iTrainsAquaTheme.ButtonStyle;

/**
 * Unified iTrains management screen styled after classic 2001–2010 Mac OS X Aqua & iTunes.
 * Supports single static carriages as well as multi-carriage assembled trains, including live
 * drag-and-drop consist reordering and 180-degree carriage flipping with coupler legality checks.
 */
public final class iTrainsScreen extends TextInputScreen<iTrainsMenu> {
    private static final int SIDEBAR_W = 128;
    private static final int SIDEBAR_HEADER_H = 15;
    private static final int CONTENT_TOP_OFFSET = 19;
    private static final int HEADER_H = 26;
    private static final int TRAIN_BAR_H = 22;
    private static final int TRAIN_PILL_W = 44;
    private static final int TRAIN_PILL_H = 16;
    private static final int TRAIN_PILL_GAP = 4;
    private static final int TRAIN_ARROW_W = 14;
    private static final int FOOTER_H = 24;
    private static final int ROW_H = 20;
    private static final int BOGEY_LIST_OFFSET_Y = 52;
    private static final int BOGEY_CARD_H = 54;
    private static final int BOGEY_CARD_GAP = 4;
    private static final int DRAG_THRESHOLD_PX = 4;
    private static final long DRAG_AUTOSCROLL_INTERVAL_MS = 180L;
    private static final int WINDOW_SAFE_MARGIN = 6;

    private static final int ACCENT_BLUE = iTrainsAquaTheme.AQUA_BLUE;
    private static final int ACCENT_CYAN = iTrainsAquaTheme.AQUA_CYAN;
    private static final int ACCENT_GREEN = iTrainsAquaTheme.AQUA_GREEN;
    private static final int ACCENT_RED = iTrainsAquaTheme.AQUA_RED;
    private static final ResourceLocation EMBLEM_25G_TEXTURE =
            HexieConstants.asResource("textures/block/carriage25/25g/endface/railway_emblem.png");
    private static final ResourceLocation LACQUERED_LOGO_TEXTURE =
            HexieConstants.asResource("textures/laquered_board/laquered_board_logo.png");
    private static final int[] ENDFACE_25G_COLOR_PRESETS = {
            EndFace25gData.DEFAULT_RED,
            0xE83008,
            0xFFFF01,
            0xF5F5F5,
            0x0056CC,
            0x181818
    };
    private static final String[] ENDFACE_25G_REPAIR_ROWS = { "A1", "A2", "A3", "A4", "A5" };

    private static final class CarriageDraftState {
        final iTrainsCarriage.Role role;
        final iTrainsSummary summary;
        final List<iTrainsCategory> visibleCategories;
        final int visibleCategoryMask;
        int applyMask;
        @Nullable iTrainsCategory activeCategory;
        int sidebarScroll;
        int bogeyScroll;
        iTrainsData data;
        iTrainsData appliedSnapshot;
        iTrainsCouplerEnd leftEnd;
        iTrainsCouplerEnd rightEnd;
        boolean flippedLocally;

        CarriageDraftState(iTrainsCarriage carriage) {
            this.role = carriage.role();
            this.summary = carriage.summary();
            this.visibleCategories = computeVisibleCategories(this.summary);
            int mask = 0;
            for (iTrainsCategory cat : this.visibleCategories) {
                mask |= cat.bit();
            }
            this.visibleCategoryMask = mask;
            this.applyMask = this.summary.defaultApplyMask() & this.visibleCategoryMask;
            this.activeCategory = this.visibleCategories.isEmpty() ? null : this.visibleCategories.getFirst();
            this.data = carriage.initialData().sanitized();
            this.appliedSnapshot = this.data;
            this.leftEnd = carriage.leftEnd();
            this.rightEnd = carriage.rightEnd();
        }

        boolean isDirty() {
            return !data.equals(appliedSnapshot);
        }
    }

    private final Random random = new Random();
    private final CarriageDraftState[] carriageStates;
    private int activeCarriageIndex;
    private int clickedCarriageIndex;
    private int trainBarScroll = 0;
    private iTrainsSummary currentSummary;
    private List<iTrainsCategory> visibleCategories;
    private int visibleCategoryMask;
    private @Nullable iTrainsCategory activeCategory;
    private int sidebarScroll = 0;
    private int bogeyScroll = 0;
    private int applyMask;
    private @Nullable iTrainsData cachedTemplate;
    private @Nullable Component statusFeedback;
    private int statusFeedbackColor = iTrainsAquaTheme.AQUA_GREEN;
    private long statusFeedbackUntilMs = 0L;
    private int headerActionsLeftX = 0;

    // Free window dragging state (enabled whenever the viewport has spare room beyond WINDOW_SAFE_MARGIN).
    private boolean hasCustomWindowPos = false;
    private int customLeftPos = 0;
    private int customTopPos = 0;
    private boolean windowDragging = false;
    private double windowDragOffsetX = 0.0;
    private double windowDragOffsetY = 0.0;

    // Drag-and-drop consist reorder state (Snapshot dynamic train mode).
    private int dragSourceIndex = -1;
    private int dragTargetIndex = -1;
    private boolean dragActive = false;
    private double dragStartX = 0.0;
    private double dragStartY = 0.0;
    private double dragMouseX = 0.0;
    private double dragMouseY = 0.0;
    private long lastDragAutoScrollMs = 0L;
    private @Nullable Component dragPreviewError = null;
    private boolean consistOpInFlight = false;

    // Mutable draft state across all categories (preserved across tab switches, carriage switches, and resizes).
    private CarriageTypeData carriageType;
    private LacqueredBoardData lacqueredBoard;
    private CarriageNoData carriageNo;
    private TrainSpeedData trainSpeed;
    private ModernMarkingData modernMarking;
    private PanelTextData panelText;
    private ElectronicNumberData electronicNumber;
    private HeadNumberData headNumber;
    private EndFace25gData endFace25g;
    private AppearanceData appearance;
    private BogeyData bogey;

    private int endFaceSubTab = 0;
    private int randomCodeIndex = 0;
    private String randomMinStr = "300000";
    private String randomMaxStr = "399999";

    // Active tab live widgets (flushed into draft state before switching tabs / submitting).
    private EditBox ctChs, ctPinyin, ctAbbr, ctSub, ctNum, ctColor, ctRandMin, ctRandMax;
    private EditBox lbLeftChs, lbRightChs, lbLeftPy, lbRightPy, lbType, lbNo, lbBeltCol, lbTextCol, lbPyCol, lbXOff;
    private EditBox cnMsg, cnColor;
    private EditBox tsContent, tsColor, tsXOff, tsYOff;
    private EditBox mmChs, mmPinyin, mmAbbr, mmSub, mmNum, mmLegNum, mmLegChs, mmLegEng, mmColor;
    private EditBox ptText, ptSize, ptSpacing;
    private EditBox enNumber;
    private EditBox hdCrh2, hdSs7dDigits, hdSs7dBureau, hdSs7dDepot;
    private EditBox efDepot, efCapacity, efTare, efLoad, efTotalLen, efConvLen, efColor;
    private final List<EditBox> efEndNumbers = new ArrayList<>();
    private final EditBox[] efRepairDates = new EditBox[EndFace25gData.REPAIR_ROWS];
    private final EditBox[] efRepairUnits = new EditBox[EndFace25gData.REPAIR_ROWS];
    private record ColorSwatchSpot(
            int x, int y, int w, int h,
            boolean drawWell,
            java.util.function.IntSupplier colorGetter,
            java.util.function.IntConsumer onLiveChange) {
        boolean contains(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private final List<ColorSwatchSpot> colorSwatchSpots = new ArrayList<>();
    private @Nullable AquaColorPicker colorPicker;
    private @Nullable AquaCheckbox bogeyCheckBtn;
    private @Nullable AquaButton applyBtn;

    public iTrainsScreen(iTrainsMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = 424;
        this.imageHeight = menu.isAssembledTrain() ? 250 + TRAIN_BAR_H : 250;
        this.carriageStates = new CarriageDraftState[menu.carriages.size()];
        for (int i = 0; i < menu.carriages.size(); i++) {
            this.carriageStates[i] = new CarriageDraftState(menu.carriages.get(i));
        }
        this.activeCarriageIndex = Math.max(0, Math.min(this.carriageStates.length - 1, menu.initialCarriageIndex));
        this.clickedCarriageIndex = this.activeCarriageIndex;
        this.cachedTemplate = menu.templateData;
        loadCarriageState(this.activeCarriageIndex);
        menu.setConsistResultListener(this::onConsistResult);
    }

    @Override
    public void removed() {
        menu.setConsistResultListener(null);
        colorPicker = null;
        windowDragging = false;
        cancelDrag();
        super.removed();
    }

    private void showStatusFeedback(Component message, int color, long durationMs) {
        this.statusFeedback = message;
        this.statusFeedbackColor = color;
        this.statusFeedbackUntilMs = System.currentTimeMillis() + durationMs;
    }

    private void cancelDrag() {
        this.dragSourceIndex = -1;
        this.dragTargetIndex = -1;
        this.dragActive = false;
        this.dragPreviewError = null;
    }

    private void onConsistResult(iTrainsConsistResult result) {
        this.consistOpInFlight = false;
        cancelDrag();
        if (result.success()) {
            if (result.action() == iTrainsConsistAction.REORDER
                    && result.fromIndex() >= 0 && result.fromIndex() < carriageStates.length
                    && result.toIndex() >= 0 && result.toIndex() < carriageStates.length
                    && result.fromIndex() != result.toIndex()) {
                saveCurrentCarriageState();
                int from = result.fromIndex();
                int to = result.toIndex();
                CarriageDraftState moved = carriageStates[from];
                if (from < to) {
                    System.arraycopy(carriageStates, from + 1, carriageStates, from, to - from);
                } else {
                    System.arraycopy(carriageStates, to, carriageStates, to + 1, from - to);
                }
                carriageStates[to] = moved;
                if (clickedCarriageIndex == from) {
                    clickedCarriageIndex = to;
                } else if (from < to && clickedCarriageIndex > from && clickedCarriageIndex <= to) {
                    clickedCarriageIndex--;
                } else if (from > to && clickedCarriageIndex >= to && clickedCarriageIndex < from) {
                    clickedCarriageIndex++;
                }
                activeCarriageIndex = Mth.clamp(result.activeIndex(), 0, carriageStates.length - 1);
                loadCarriageState(activeCarriageIndex);
                ensureActiveCarriageVisible();
            } else if (result.action() == iTrainsConsistAction.FLIP_180
                    && result.fromIndex() >= 0 && result.fromIndex() < carriageStates.length) {
                carriageStates[result.fromIndex()].flippedLocally = !carriageStates[result.fromIndex()].flippedLocally;
            }
            applyUpdatedCouplerEnds(result);
            showStatusFeedback(result.message(), ACCENT_GREEN, 2500L);
        } else {
            applyUpdatedCouplerEnds(result);
            showStatusFeedback(result.message(), ACCENT_RED, 3500L);
        }
        rebuildAllWidgets();
    }

    private void applyUpdatedCouplerEnds(iTrainsConsistResult result) {
        var pairs = result.updatedEnds();
        if (pairs.size() == carriageStates.length) {
            for (int i = 0; i < carriageStates.length; i++) {
                carriageStates[i].leftEnd = pairs.get(i).leftEnd();
                carriageStates[i].rightEnd = pairs.get(i).rightEnd();
            }
        }
    }

    private boolean hasTrainBar() {
        return menu.isAssembledTrain();
    }

    private int topAreaH() {
        return HEADER_H + (hasTrainBar() ? TRAIN_BAR_H : 0);
    }

    private int contentPaneHeight() {
        return imageHeight - topAreaH() - CONTENT_TOP_OFFSET - FOOTER_H;
    }

    private boolean isCompactContent() {
        return contentPaneHeight() < 156;
    }

    private void loadCarriageState(int index) {
        CarriageDraftState state = carriageStates[index];
        this.currentSummary = state.summary;
        this.visibleCategories = state.visibleCategories;
        this.visibleCategoryMask = state.visibleCategoryMask;
        this.applyMask = state.applyMask;
        this.activeCategory = state.activeCategory;
        this.sidebarScroll = state.sidebarScroll;
        this.bogeyScroll = state.bogeyScroll;
        loadFromData(state.data, false);
    }

    private void saveCurrentCarriageState() {
        CarriageDraftState state = carriageStates[activeCarriageIndex];
        state.data = buildData();
        state.applyMask = this.applyMask;
        state.activeCategory = this.activeCategory;
        state.sidebarScroll = this.sidebarScroll;
        state.bogeyScroll = this.bogeyScroll;
    }

    private void switchCarriage(int nextIndex) {
        if (nextIndex < 0 || nextIndex >= carriageStates.length || nextIndex == activeCarriageIndex) return;
        saveCurrentCarriageState();
        activeCarriageIndex = nextIndex;
        loadCarriageState(activeCarriageIndex);
        ensureActiveCarriageVisible();
        rebuildAllWidgets();
    }

    private static List<iTrainsCategory> computeVisibleCategories(iTrainsSummary summary) {
        List<iTrainsCategory> list = new ArrayList<>();
        for (iTrainsCategory cat : iTrainsCategory.values()) {
            if (summary.countFor(cat) > 0) {
                list.add(cat);
            }
        }
        return List.copyOf(list);
    }

    private void loadFromData(iTrainsData data, boolean preserveCurrentBogeySlots) {
        iTrainsData clean = data == null ? iTrainsData.DEFAULT : data.sanitized();
        this.carriageType = clean.carriageType();
        this.lacqueredBoard = clean.lacqueredBoard();
        this.carriageNo = clean.carriageNo();
        this.trainSpeed = clean.trainSpeed();
        this.modernMarking = clean.modernMarking();
        this.panelText = clean.panelText();
        this.electronicNumber = clean.electronicNumber();
        this.headNumber = clean.headNumber();
        if (preserveCurrentBogeySlots && this.endFace25g != null) {
            this.endFace25g = this.endFace25g.mergeTemplateOntoCurrent(clean.endFace25g());
        } else {
            this.endFace25g = clean.endFace25g();
        }
        this.appearance = clean.appearance();
        if (preserveCurrentBogeySlots && this.bogey != null) {
            this.bogey = this.bogey.mergeTemplateOntoCurrent(clean.bogey());
        } else {
            this.bogey = clean.bogey();
        }
    }

    private iTrainsData buildData() {
        flushActiveTab();
        return new iTrainsData(
                carriageType, lacqueredBoard, carriageNo, trainSpeed,
                modernMarking, panelText, electronicNumber, headNumber, endFace25g, appearance, bogey).sanitized();
    }

    @Override
    protected void init() {
        int preferredH = hasTrainBar() ? 250 + TRAIN_BAR_H : 250;
        this.imageWidth = Math.min(424, Math.max(320, this.width - 8));
        this.imageHeight = Math.min(preferredH, Math.max(204, this.height - 6));
        super.init();
        if (hasCustomWindowPos) {
            this.leftPos = clampWindowX(customLeftPos);
            this.topPos = clampWindowY(customTopPos);
            this.customLeftPos = this.leftPos;
            this.customTopPos = this.topPos;
        }
        ensureActiveCarriageVisible();
        rebuildAllWidgets();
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
            ColorSwatchSpot s = colorSwatchSpots.get(i);
            colorSwatchSpots.set(i, new ColorSwatchSpot(
                    s.x() + dx, s.y() + dy, s.w(), s.h(),
                    s.drawWell(), s.colorGetter(), s.onLiveChange()));
        }
    }

    private void rebuildAllWidgets() {
        clearWidgets();
        clearActiveWidgetRefs();

        // Header toolbar actions (top-right): [翻转车厢] [保存模板] [加载模板]
        int btnY = topPos + 4;
        int btnW = imageWidth >= 390 ? 54 : 44;
        int btnGap = 4;
        int loadX = leftPos + imageWidth - btnW - 6;
        int saveX = loadX - btnW - btnGap;
        this.headerActionsLeftX = saveX;

        AquaButton loadBtn = aquaToolbarBtn(loadX, btnY, btnW, 18,
                Component.translatable("gui.hexie.itrains.load_template"), b -> {
                    if (cachedTemplate != null) {
                        loadFromData(cachedTemplate, true);
                        carriageStates[activeCarriageIndex].data = buildData();
                        rebuildAllWidgets();
                    }
                });
        loadBtn.active = cachedTemplate != null;
        addRenderableWidget(loadBtn);

        addRenderableWidget(aquaToolbarBtn(saveX, btnY, btnW, 18,
                Component.translatable("gui.hexie.itrains.save_template"), b -> {
                    iTrainsData snapshot = buildData();
                    carriageStates[activeCarriageIndex].data = snapshot;
                    this.cachedTemplate = snapshot;
                    HexieBridges.sync().sendiTrainsUpdate(
                            menu.containerId, activeCarriageIndex, iTrainsAction.SAVE_TEMPLATE, snapshot, applyMask);
                    rebuildAllWidgets();
                }));

        if (menu.supportsConsistEdit) {
            int flipX = saveX - btnW - btnGap;
            this.headerActionsLeftX = flipX;
            Component flipError = validateFlip180(activeCarriageIndex);
            Component flipTip = flipError != null
                    ? Component.translatable("gui.hexie.itrains.flip_tooltip_blocked", flipError)
                    : Component.translatable("gui.hexie.itrains.flip_tooltip", activeCarriageIndex + 1);
            AquaButton flipBtn = aquaToolbarBtn(flipX, btnY, btnW, 18,
                    Component.translatable("gui.hexie.itrains.flip_carriage"), b -> {
                        if (consistOpInFlight) return;
                        Component err = validateFlip180(activeCarriageIndex);
                        if (err != null) {
                            showStatusFeedback(err, ACCENT_RED, 3000L);
                            return;
                        }
                        consistOpInFlight = true;
                        HexieBridges.sync().sendiTrainsConsistOp(
                                menu.containerId, iTrainsConsistAction.FLIP_180, activeCarriageIndex, activeCarriageIndex);
                        rebuildAllWidgets();
                    }).withTooltip(Tooltip.create(flipTip));
            flipBtn.active = !consistOpInFlight && flipError == null;
            addRenderableWidget(flipBtn);
        }

        // Train consist selector top bar (assembled trains only)
        if (hasTrainBar()) {
            buildTrainConsistBar();
        }

        // Left Finder / iTunes Source-List sidebar: Aqua checkboxes + blue-gradient source rows
        int topH = topAreaH();
        int sideX = leftPos + 4;
        int sideY = topPos + topH + SIDEBAR_HEADER_H + 4;
        int maxRows = sidebarVisibleRows();
        int maxScroll = Math.max(0, visibleCategories.size() - maxRows);
        sidebarScroll = Mth.clamp(sidebarScroll, 0, maxScroll);
        boolean hasScrollbar = maxScroll > 0;
        int tabWidth = SIDEBAR_W - 22 - (hasScrollbar ? 7 : 0);
        int visibleEnd = Math.min(visibleCategories.size(), sidebarScroll + maxRows);
        for (int idx = sidebarScroll; idx < visibleEnd; idx++) {
            iTrainsCategory cat = visibleCategories.get(idx);
            int rowY = sideY + (idx - sidebarScroll) * (ROW_H + 1);
            boolean checked = cat.inMask(applyMask);
            int hits = currentSummary.countFor(cat);
            AquaCheckbox checkBtn = new AquaCheckbox(sideX, rowY, 16, ROW_H - 1, checked, b -> {
                flushActiveTab();
                applyMask ^= cat.bit();
                rebuildAllWidgets();
            });
            if (cat == iTrainsCategory.BOGEY) {
                bogeyCheckBtn = checkBtn;
            }
            addRenderableWidget(checkBtn);

            AquaSidebarRow tabBtn = new AquaSidebarRow(
                    sideX + 17, rowY, tabWidth, ROW_H - 1,
                    Component.translatable(categoryKey(cat)), hits, cat == activeCategory, b -> {
                        if (activeCategory != cat) {
                            flushActiveTab();
                            activeCategory = cat;
                            ensureActiveCategoryVisible();
                            rebuildAllWidgets();
                        }
                    });
            addRenderableWidget(tabBtn);
        }

        // Right content pane
        if (activeCategory != null) {
            int cx = leftPos + SIDEBAR_W + 8;
            int cy = topPos + topH + CONTENT_TOP_OFFSET;
            int cw = imageWidth - SIDEBAR_W - 14;
            buildCategoryWidgets(cx, cy, cw);
        }

        // Footer buttons (Silver Aqua pills + iconic Blue Aqua Gel primary apply button)
        int footY = topPos + imageHeight - FOOTER_H + 3;
        AquaButton selectHitsBtn = aquaBtn(leftPos + 6, footY, 64, 18,
                Component.translatable("gui.hexie.itrains.select_hits"), b -> {
                    flushActiveTab();
                    applyMask = currentSummary.defaultApplyMask() & visibleCategoryMask;
                    rebuildAllWidgets();
                });
        selectHitsBtn.active = !visibleCategories.isEmpty();
        addRenderableWidget(selectHitsBtn);

        AquaButton selectNoneBtn = aquaBtn(leftPos + 74, footY, 48, 18,
                Component.translatable("gui.hexie.itrains.select_none"), b -> {
                    flushActiveTab();
                    applyMask = 0;
                    rebuildAllWidgets();
                });
        selectNoneBtn.active = !visibleCategories.isEmpty();
        addRenderableWidget(selectNoneBtn);

        boolean multiCarTrain = carriageStates.length > 1;
        int cancelW = 54;
        int applyW = 92;
        addRenderableWidget(aquaBtn(leftPos + imageWidth - cancelW - 6, footY, cancelW, 18,
                Component.translatable(multiCarTrain
                        ? "gui.hexie.itrains.close"
                        : "container.hexie.carriage_type_sign_edit_menu.cancel"),
                b -> onClose()));

        AquaButton applyButton = aquaPrimaryBtn(leftPos + imageWidth - cancelW - applyW - 10, footY, applyW, 18,
                Component.translatable("gui.hexie.itrains.apply"), b -> {
                    iTrainsData payload = buildData();
                    CarriageDraftState active = carriageStates[activeCarriageIndex];
                    active.data = payload;
                    active.appliedSnapshot = payload;
                    active.applyMask = applyMask;
                    HexieBridges.sync().sendiTrainsUpdate(
                            menu.containerId, activeCarriageIndex, iTrainsAction.APPLY,
                            payload, applyMask & visibleCategoryMask);
                    if (multiCarTrain) {
                        showStatusFeedback(
                                Component.translatable("gui.hexie.itrains.applied_toast", activeCarriageIndex + 1),
                                ACCENT_GREEN, 2500L);
                        rebuildAllWidgets();
                    } else {
                        onClose();
                    }
                });
        applyButton.active = !visibleCategories.isEmpty() && (applyMask & visibleCategoryMask) != 0;
        this.applyBtn = applyButton;
        addRenderableWidget(applyButton);
    }

    private int trainBarStripLeft() {
        return leftPos + 36;
    }

    private int trainBarStripWidth() {
        return Math.max(TRAIN_PILL_W, imageWidth - 42);
    }

    private boolean trainBarNeedsScroll() {
        int count = carriageStates.length;
        int totalNeeded = count * TRAIN_PILL_W + Math.max(0, count - 1) * TRAIN_PILL_GAP;
        return totalNeeded > trainBarStripWidth();
    }

    private int trainBarVisiblePills() {
        int available = trainBarStripWidth();
        if (trainBarNeedsScroll()) {
            available = Math.max(TRAIN_PILL_W, available - (TRAIN_ARROW_W + 2) * 2);
        }
        return Math.max(1, (available + TRAIN_PILL_GAP) / (TRAIN_PILL_W + TRAIN_PILL_GAP));
    }

    private void ensureActiveCarriageVisible() {
        if (!hasTrainBar()) return;
        int visible = trainBarVisiblePills();
        int maxScroll = Math.max(0, carriageStates.length - visible);
        if (activeCarriageIndex < trainBarScroll) {
            trainBarScroll = activeCarriageIndex;
        } else if (activeCarriageIndex >= trainBarScroll + visible) {
            trainBarScroll = activeCarriageIndex - visible + 1;
        }
        trainBarScroll = Mth.clamp(trainBarScroll, 0, maxScroll);
    }

    private int trainBarPillsStartX() {
        return trainBarStripLeft() + (trainBarNeedsScroll() ? TRAIN_ARROW_W + 2 : 0);
    }

    private int trainBarPillY() {
        return topPos + HEADER_H + 3;
    }

    private void buildTrainConsistBar() {
        int barY = trainBarPillY();
        int stripLeft = trainBarStripLeft();
        int stripW = trainBarStripWidth();
        int count = carriageStates.length;
        boolean needsScroll = trainBarNeedsScroll();
        int visible = trainBarVisiblePills();
        int maxScroll = Math.max(0, count - visible);
        trainBarScroll = Mth.clamp(trainBarScroll, 0, maxScroll);

        if (needsScroll) {
            AquaButton prevBtn = aquaToolbarBtn(stripLeft, barY, TRAIN_ARROW_W, TRAIN_PILL_H,
                    Component.literal("<"), b -> {
                        if (trainBarScroll > 0) {
                            saveCurrentCarriageState();
                            trainBarScroll--;
                            rebuildAllWidgets();
                        }
                    });
            prevBtn.active = trainBarScroll > 0;
            addRenderableWidget(prevBtn);

            AquaButton nextBtn = aquaToolbarBtn(stripLeft + stripW - TRAIN_ARROW_W, barY, TRAIN_ARROW_W, TRAIN_PILL_H,
                    Component.literal(">"), b -> {
                        if (trainBarScroll < maxScroll) {
                            saveCurrentCarriageState();
                            trainBarScroll++;
                            rebuildAllWidgets();
                        }
                    });
            nextBtn.active = trainBarScroll < maxScroll;
            addRenderableWidget(nextBtn);
        }
        // Consist pills themselves are custom-rendered and handle click + drag-reorder directly.
    }

    private int hitTestTrainPill(double mouseX, double mouseY) {
        if (!hasTrainBar()) return -1;
        int barY = trainBarPillY();
        if (mouseY < barY || mouseY >= barY + TRAIN_PILL_H) return -1;
        int pillsStartX = trainBarPillsStartX();
        int visible = trainBarVisiblePills();
        int visibleEnd = Math.min(carriageStates.length, trainBarScroll + visible);
        for (int idx = trainBarScroll; idx < visibleEnd; idx++) {
            int pillX = pillsStartX + (idx - trainBarScroll) * (TRAIN_PILL_W + TRAIN_PILL_GAP);
            if (mouseX >= pillX && mouseX < pillX + TRAIN_PILL_W) {
                return idx;
            }
        }
        return -1;
    }

    private int computeDragTargetIndex(double mouseX) {
        int count = carriageStates.length;
        if (count <= 1) return 0;
        int pillsStartX = trainBarPillsStartX();
        int stride = TRAIN_PILL_W + TRAIN_PILL_GAP;
        double rel = (mouseX - pillsStartX) / (double) stride;
        int raw = trainBarScroll + (int) Math.floor(rel + 0.5);
        return Mth.clamp(raw, 0, count - 1);
    }

    private @Nullable Component validateFlip180(int carIdx) {
        if (!menu.supportsConsistEdit || carIdx < 0 || carIdx >= carriageStates.length) {
            return Component.translatable("gui.hexie.itrains.consist_unsupported");
        }
        if (!menu.trainStopped) {
            return Component.translatable("gui.hexie.itrains.consist_err_moving");
        }
        CarriageDraftState target = carriageStates[carIdx];
        iTrainsCouplerEnd flippedLeft = target.rightEnd;
        iTrainsCouplerEnd flippedRight = target.leftEnd;
        if (carIdx > 0) {
            CarriageDraftState prev = carriageStates[carIdx - 1];
            Component err = formatMateFailure(
                    iTrainsCouplerEnd.checkMate(prev.rightEnd, flippedLeft),
                    carIdx, carIdx + 1, prev.rightEnd, flippedLeft);
            if (err != null) return err;
        } else if (menu.hasBoundaryBeforeFirst) {
            Component err = formatMateFailure(
                    iTrainsCouplerEnd.checkMate(menu.boundaryBeforeFirst, flippedLeft),
                    0, 1, menu.boundaryBeforeFirst, flippedLeft);
            if (err != null) return err;
        }
        if (carIdx + 1 < carriageStates.length) {
            CarriageDraftState next = carriageStates[carIdx + 1];
            Component err = formatMateFailure(
                    iTrainsCouplerEnd.checkMate(flippedRight, next.leftEnd),
                    carIdx + 1, carIdx + 2, flippedRight, next.leftEnd);
            if (err != null) return err;
        } else if (menu.hasBoundaryAfterLast) {
            Component err = formatMateFailure(
                    iTrainsCouplerEnd.checkMate(flippedRight, menu.boundaryAfterLast),
                    carriageStates.length, carriageStates.length + 1, flippedRight, menu.boundaryAfterLast);
            if (err != null) return err;
        }
        return null;
    }

    private @Nullable Component validateReorder(int fromIdx, int toIdx) {
        if (!menu.supportsConsistEdit || carriageStates.length < 2) {
            return Component.translatable("gui.hexie.itrains.consist_unsupported");
        }
        if (!menu.trainStopped) {
            return Component.translatable("gui.hexie.itrains.consist_err_moving");
        }
        if (fromIdx < 0 || fromIdx >= carriageStates.length
                || toIdx < 0 || toIdx >= carriageStates.length || fromIdx == toIdx) {
            return null;
        }
        List<CarriageDraftState> simulated = new ArrayList<>(carriageStates.length);
        for (CarriageDraftState s : carriageStates) simulated.add(s);
        CarriageDraftState moved = simulated.remove(fromIdx);
        simulated.add(toIdx, moved);

        if (menu.hasBoundaryBeforeFirst) {
            CarriageDraftState first = simulated.getFirst();
            Component err = formatMateFailure(
                    iTrainsCouplerEnd.checkMate(menu.boundaryBeforeFirst, first.leftEnd),
                    0, 1, menu.boundaryBeforeFirst, first.leftEnd);
            if (err != null) return err;
        }
        for (int i = 0; i < simulated.size() - 1; i++) {
            CarriageDraftState left = simulated.get(i);
            CarriageDraftState right = simulated.get(i + 1);
            Component err = formatMateFailure(
                    iTrainsCouplerEnd.checkMate(left.rightEnd, right.leftEnd),
                    i + 1, i + 2, left.rightEnd, right.leftEnd);
            if (err != null) return err;
        }
        if (menu.hasBoundaryAfterLast) {
            CarriageDraftState last = simulated.getLast();
            Component err = formatMateFailure(
                    iTrainsCouplerEnd.checkMate(last.rightEnd, menu.boundaryAfterLast),
                    simulated.size(), simulated.size() + 1, last.rightEnd, menu.boundaryAfterLast);
            if (err != null) return err;
        }
        return null;
    }

    private static @Nullable Component formatMateFailure(
            @Nullable iTrainsCouplerEnd.MateFailure failure,
            int leftCarNo, int rightCarNo,
            iTrainsCouplerEnd leftEnd, iTrainsCouplerEnd rightEnd) {
        if (failure == null) return null;
        return switch (failure) {
            case MISSING_LEFT, MISSING_RIGHT ->
                    Component.translatable("gui.hexie.itrains.consist_err_missing_coupler", leftCarNo, rightCarNo);
            case NON_RIGID ->
                    Component.translatable("gui.hexie.itrains.consist_err_non_rigid", leftCarNo, rightCarNo);
            case NOT_READY ->
                    Component.translatable("gui.hexie.itrains.consist_err_not_ready", leftCarNo, rightCarNo);
            case DIRECT_ONLY_ADAPTER ->
                    Component.translatable("gui.hexie.itrains.consist_err_direct_only", leftCarNo, rightCarNo);
            case MODEL_MISMATCH ->
                    Component.translatable("gui.hexie.itrains.consist_err_mismatch",
                            leftCarNo, rightCarNo, leftEnd.effectiveModel(), rightEnd.effectiveModel());
        };
    }

    private Component buildCarriageTooltip(int carIdx) {
        CarriageDraftState state = carriageStates[carIdx];
        var tip = Component.translatable("gui.hexie.itrains.car_tooltip_title", carIdx + 1);
        if (state.role == iTrainsCarriage.Role.LOCOMOTIVE) {
            tip = tip.append(Component.literal(" · "))
                    .append(Component.translatable("gui.hexie.itrains.role.locomotive"));
        } else if (state.role == iTrainsCarriage.Role.HEAD) {
            tip = tip.append(Component.literal(" · "))
                    .append(Component.translatable("gui.hexie.itrains.role.head"));
        }
        if (carIdx == clickedCarriageIndex) {
            tip = tip.append(Component.literal(" "))
                    .append(Component.translatable("gui.hexie.itrains.car_tooltip_clicked"));
        }
        String extraId = summarizeCarriageIdentity(state);
        if (!extraId.isEmpty()) {
            tip = tip.append(Component.literal("\n" + extraId));
        }
        tip = tip.append(Component.literal("\n"))
                .append(Component.translatable("gui.hexie.itrains.car_tooltip_stats",
                        state.summary.scannedBlocks(), state.summary.totalEditableTargets()));
        if (state.isDirty()) {
            tip = tip.append(Component.literal("\n"))
                    .append(Component.translatable("gui.hexie.itrains.car_tooltip_dirty"));
        }
        if (menu.supportsConsistEdit && carriageStates.length > 1) {
            tip = tip.append(Component.literal("\n"))
                    .append(Component.translatable(menu.trainStopped
                            ? "gui.hexie.itrains.drag_hint"
                            : "gui.hexie.itrains.drag_hint_moving"));
        }
        return tip;
    }

    private static String summarizeCarriageIdentity(CarriageDraftState state) {
        iTrainsData d = state.data;
        if (state.summary.crh2HeadCount() > 0 && !d.headNumber().crh2Number().isBlank()) {
            return d.headNumber().crh2Number();
        }
        if (state.summary.ss7dHeadCount() > 0 && !d.headNumber().ss7dDigits().isBlank()) {
            return "SS7D-" + d.headNumber().ss7dDigits();
        }
        if (state.summary.electronicNumberCount() > 0 && !d.electronicNumber().carriageNumber().isBlank()) {
            return "#" + d.electronicNumber().carriageNumber();
        }
        if (state.summary.carriageNoCount() > 0 && !d.carriageNo().message().isBlank()) {
            return "#" + d.carriageNo().message();
        }
        return "";
    }

    private void markBogeyModified() {
        applyMask |= iTrainsCategory.BOGEY.bit();
        if (bogeyCheckBtn != null) {
            bogeyCheckBtn.setChecked(true);
        }
        if (applyBtn != null) {
            applyBtn.active = !visibleCategories.isEmpty() && (applyMask & visibleCategoryMask) != 0;
        }
    }

    private int bogeyVisibleCards() {
        int listTop = topPos + topAreaH() + CONTENT_TOP_OFFSET + BOGEY_LIST_OFFSET_Y;
        int listBottom = topPos + imageHeight - FOOTER_H - 4;
        int available = Math.max(BOGEY_CARD_H, listBottom - listTop);
        return Math.max(1, (available + BOGEY_CARD_GAP) / (BOGEY_CARD_H + BOGEY_CARD_GAP));
    }

    private int sidebarVisibleRows() {
        int available = imageHeight - topAreaH() - SIDEBAR_HEADER_H - FOOTER_H - 7;
        return Math.max(1, available / (ROW_H + 1));
    }

    private void ensureActiveCategoryVisible() {
        if (activeCategory == null) return;
        int idx = visibleCategories.indexOf(activeCategory);
        if (idx < 0) return;
        int maxRows = sidebarVisibleRows();
        if (idx < sidebarScroll) {
            sidebarScroll = idx;
        } else if (idx >= sidebarScroll + maxRows) {
            sidebarScroll = idx - maxRows + 1;
        }
        sidebarScroll = Mth.clamp(sidebarScroll, 0, Math.max(0, visibleCategories.size() - maxRows));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (colorPicker != null) {
            return true;
        }
        if (hasTrainBar() && scrollY != 0.0
                && mouseX >= leftPos && mouseX < leftPos + imageWidth
                && mouseY >= topPos + HEADER_H && mouseY < topPos + HEADER_H + TRAIN_BAR_H) {
            int maxTrainScroll = Math.max(0, carriageStates.length - trainBarVisiblePills());
            if (maxTrainScroll > 0) {
                int next = Mth.clamp(trainBarScroll + (scrollY > 0.0 ? -1 : 1), 0, maxTrainScroll);
                if (next != trainBarScroll) {
                    saveCurrentCarriageState();
                    trainBarScroll = next;
                    rebuildAllWidgets();
                }
                return true;
            }
        }
        int topH = topAreaH();
        int maxRows = sidebarVisibleRows();
        int maxScroll = Math.max(0, visibleCategories.size() - maxRows);
        if (maxScroll > 0 && scrollY != 0.0
                && mouseX >= leftPos && mouseX < leftPos + SIDEBAR_W
                && mouseY >= topPos + topH && mouseY < topPos + imageHeight - FOOTER_H) {
            int next = Mth.clamp(sidebarScroll + (scrollY > 0.0 ? -1 : 1), 0, maxScroll);
            if (next != sidebarScroll) {
                flushActiveTab();
                sidebarScroll = next;
                rebuildAllWidgets();
            }
            return true;
        }
        if (activeCategory == iTrainsCategory.BOGEY && scrollY != 0.0
                && mouseX >= leftPos + SIDEBAR_W && mouseX < leftPos + imageWidth
                && mouseY >= topPos + topH && mouseY < topPos + imageHeight - FOOTER_H) {
            int maxBogeyScroll = Math.max(0, bogey.entries().size() - bogeyVisibleCards());
            if (maxBogeyScroll > 0) {
                int next = Mth.clamp(bogeyScroll + (scrollY > 0.0 ? -1 : 1), 0, maxBogeyScroll);
                if (next != bogeyScroll) {
                    bogeyScroll = next;
                    rebuildAllWidgets();
                }
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (colorPicker != null) {
            if (keyCode == 256) { // ESC cancels color picker and restores original color
                colorPicker.cancelAndClose();
                return true;
            }
            if (keyCode == 257 || keyCode == 335) { // ENTER commits color picker
                colorPicker = null;
                return true;
            }
            return true;
        }
        if (keyCode == 256 && dragActive) { // GLFW_KEY_ESCAPE cancels active consist drag
            cancelDrag();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private boolean isOverCloseTrafficLight(double mouseX, double mouseY) {
        int tx = leftPos + 8;
        int ty = topPos + 9;
        return mouseX >= tx - 1 && mouseX < tx + 9 && mouseY >= ty - 1 && mouseY < ty + 9;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (colorPicker != null) {
            return colorPicker.mouseClicked(mouseX, mouseY, button);
        }
        if (button == 1 && dragActive) {
            cancelDrag();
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
        if (button == 0 && hasTrainBar()) {
            int hit = hitTestTrainPill(mouseX, mouseY);
            if (hit >= 0) {
                dragSourceIndex = hit;
                dragTargetIndex = hit;
                dragActive = false;
                dragStartX = mouseX;
                dragStartY = mouseY;
                dragMouseX = mouseX;
                dragMouseY = mouseY;
                dragPreviewError = null;
                setDragging(true);
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (colorPicker != null) {
            return colorPicker.mouseDragged(mouseX, mouseY);
        }
        if (button == 0 && windowDragging) {
            moveMainWindowTo(
                    (int) Math.round(mouseX - windowDragOffsetX),
                    (int) Math.round(mouseY - windowDragOffsetY));
            return true;
        }
        if (button == 0 && dragSourceIndex >= 0) {
            dragMouseX = mouseX;
            dragMouseY = mouseY;
            if (!dragActive && menu.supportsConsistEdit && carriageStates.length > 1 && !consistOpInFlight) {
                double dx = mouseX - dragStartX;
                double dy = mouseY - dragStartY;
                if (dx * dx + dy * dy >= DRAG_THRESHOLD_PX * DRAG_THRESHOLD_PX) {
                    dragActive = true;
                }
            }
            if (dragActive) {
                maybeAutoScrollDuringDrag(mouseX);
                int nextTarget = computeDragTargetIndex(mouseX);
                if (nextTarget != dragTargetIndex || dragPreviewError == null) {
                    dragTargetIndex = nextTarget;
                    dragPreviewError = dragTargetIndex == dragSourceIndex
                            ? null
                            : validateReorder(dragSourceIndex, dragTargetIndex);
                }
            }
            return true;
        }
        // AbstractContainerScreen.mouseDragged handles slot dragging and skips ContainerEventHandler.mouseDragged,
        // so forward left-button drags to the focused widget (e.g. bogey sliders) explicitly.
        if (button == 0 && isDragging() && getFocused() != null
                && getFocused().mouseDragged(mouseX, mouseY, button, dragX, dragY)) {
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    private void maybeAutoScrollDuringDrag(double mouseX) {
        if (!trainBarNeedsScroll()) return;
        long now = System.currentTimeMillis();
        if (now - lastDragAutoScrollMs < DRAG_AUTOSCROLL_INTERVAL_MS) return;
        int stripLeft = trainBarStripLeft();
        int stripRight = stripLeft + trainBarStripWidth();
        int maxScroll = Math.max(0, carriageStates.length - trainBarVisiblePills());
        if (mouseX < stripLeft + TRAIN_ARROW_W + 10 && trainBarScroll > 0) {
            trainBarScroll--;
            lastDragAutoScrollMs = now;
        } else if (mouseX > stripRight - TRAIN_ARROW_W - 10 && trainBarScroll < maxScroll) {
            trainBarScroll++;
            lastDragAutoScrollMs = now;
        }
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (colorPicker != null) {
            return colorPicker.mouseReleased();
        }
        if (button == 0 && windowDragging) {
            windowDragging = false;
            setDragging(false);
            return true;
        }
        if (button == 0 && dragSourceIndex >= 0) {
            int source = dragSourceIndex;
            int target = dragTargetIndex;
            boolean wasDrag = dragActive;
            cancelDrag();
            setDragging(false);
            if (!wasDrag) {
                switchCarriage(source);
            } else if (target >= 0 && target < carriageStates.length && target != source) {
                Component err = validateReorder(source, target);
                if (err != null) {
                    showStatusFeedback(err, ACCENT_RED, 3000L);
                } else if (!consistOpInFlight) {
                    consistOpInFlight = true;
                    HexieBridges.sync().sendiTrainsConsistOp(
                            menu.containerId, iTrainsConsistAction.REORDER, source, target);
                    rebuildAllWidgets();
                }
            }
            return true;
        }
        boolean wasDragging = isDragging();
        setDragging(false);
        if (wasDragging && getFocused() != null && getFocused().mouseReleased(mouseX, mouseY, button)) {
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private void buildCategoryWidgets(int x, int y, int w) {
        int half = (w - 6) / 2;
        switch (activeCategory) {
            case CARRIAGE_TYPE -> buildCarriageType(x, y, w, half);
            case LACQUERED_BOARD -> buildLacqueredBoard(x, y, w, half);
            case CARRIAGE_NO -> buildCarriageNo(x, y, w);
            case TRAIN_SPEED -> buildTrainSpeed(x, y, w, half);
            case MODERN_MARKING -> buildModernMarking(x, y, w, half);
            case PANEL_TEXT -> buildPanelText(x, y, w);
            case ELECTRONIC_NUMBER -> buildElectronicNumber(x, y, w);
            case HEAD_NUMBER -> buildHeadNumber(x, y, w, half);
            case ENDFACE_25G -> buildEndFace25g(x, y, w, half);
            case APPEARANCE -> buildAppearance(x, y, w);
            case BOGEY -> buildBogey(x, y, w);
        }
    }

    private int carriageTypePreviewH() {
        return isCompactContent() ? 24 : 30;
    }

    private int lacqueredBoardPreviewH() {
        return isCompactContent() ? 22 : 34;
    }

    private void buildCarriageType(int x, int y, int w, int half) {
        boolean compact = isCompactContent();
        int y0 = y + carriageTypePreviewH() + 4;
        int boxH = compact ? 14 : 15;
        int row1 = y0 + 9;
        int row2 = y0 + (compact ? 34 : 36);
        int row3 = y0 + (compact ? 51 : 55);
        int row4 = y0 + (compact ? 77 : 82);
        int row5 = y0 + (compact ? 94 : 101);

        ctChs = addBox(x, row1, half, boxH, carriageType.typeChs(), 64);
        ctPinyin = addBox(x + half + 6, row1, half, boxH, carriageType.typePinyin(), 64);
        ctAbbr = addBox(x, row2, half / 2, boxH, carriageType.typeAbbr(), 32);
        ctSub = addBox(x + half / 2 + 4, row2, half / 2 - 4, boxH, carriageType.subType(), 32);
        ctNum = addBox(x + half + 6, row2, half - 46, boxH, carriageType.number(), 32);
        addRenderableWidget(aquaBtn(x + w - 40, row2, 40, boxH, Component.translatable("gui.hexie.itrains.random_btn"), b -> {
            flushActiveTab();
            String code = ctAbbr.getValue().isBlank() ? iTrainsPresets.RANDOM_TYPE_CODES[randomCodeIndex] : ctAbbr.getValue();
            int min = parseIntSafe(randomMinStr, 300000);
            int max = parseIntSafe(randomMaxStr, 399999);
            String gen = iTrainsPresets.generateRandomNumber(code, min, max, random);
            ctNum.setValue(gen);
            carriageType = new CarriageTypeData(carriageType.typeChs(), carriageType.typePinyin(),
                    carriageType.typeAbbr(), carriageType.subType(), gen, carriageType.color(),
                    carriageType.applyMirror(), carriageType.mirror());
        }));

        // Random type quick cycle + custom min/max range
        addRenderableWidget(aquaToolbarBtn(x, row3, 34, boxH, Component.literal(iTrainsPresets.RANDOM_TYPE_CODES[randomCodeIndex]), b -> {
            flushActiveTab();
            randomCodeIndex = (randomCodeIndex + 1) % iTrainsPresets.RANDOM_TYPE_CODES.length;
            rebuildAllWidgets();
        }));
        addRenderableWidget(aquaBtn(x + 36, row3, 44, boxH, Component.translatable("gui.hexie.itrains.random_by_code"), b -> {
            flushActiveTab();
            String code = iTrainsPresets.RANDOM_TYPE_CODES[randomCodeIndex];
            String gen = iTrainsPresets.generateRandomNumber(code, 300000, 399999, random);
            ctNum.setValue(gen);
            carriageType = new CarriageTypeData(carriageType.typeChs(), carriageType.typePinyin(),
                    carriageType.typeAbbr(), carriageType.subType(), gen, carriageType.color(),
                    carriageType.applyMirror(), carriageType.mirror());
        }));
        ctRandMin = addBox(x + 84, row3, 56, boxH, randomMinStr, 12);
        ctRandMax = addBox(x + 144, row3, 56, boxH, randomMaxStr, 12);
        addRenderableWidget(aquaBtn(x + 204, row3, Math.max(44, w - 204), boxH, Component.translatable("gui.hexie.itrains.random_range"), b -> {
            flushActiveTab();
            int min = parseIntSafe(ctRandMin.getValue(), 300000);
            int max = parseIntSafe(ctRandMax.getValue(), 399999);
            String gen = iTrainsPresets.generateRandomNumber("", min, max, random);
            ctNum.setValue(gen);
        }));

        // Color input + clickable Aqua color wheel swatch + 7 presets
        ctColor = addBox(x, row4, 96, boxH, iTrainsPresets.formatHexColor(carriageType.color()), 16);
        int swH = Math.min(14, boxH);
        colorSwatchSpots.add(new ColorSwatchSpot(
                x + 100, row4 + Math.max(0, (boxH - swH) / 2), 14, swH, true,
                () -> ctColor != null ? iTrainsPresets.parseColor(ctColor.getValue(), carriageType.color()) : carriageType.color(),
                rgb -> {
                    if (ctColor != null) ctColor.setValue(iTrainsPresets.formatHexColor(rgb));
                    carriageType = new CarriageTypeData(carriageType.typeChs(), carriageType.typePinyin(),
                            carriageType.typeAbbr(), carriageType.subType(), carriageType.number(),
                            rgb, carriageType.applyMirror(), carriageType.mirror());
                }));
        addRenderableWidget(aquaToggleBtn(x + 118, row4, 86, boxH,
                Component.translatable(carriageType.applyMirror() ? "gui.hexie.itrains.sync_mirror_on" : "gui.hexie.itrains.sync_mirror_off"),
                carriageType.applyMirror(),
                b -> {
                    flushActiveTab();
                    carriageType = new CarriageTypeData(carriageType.typeChs(), carriageType.typePinyin(),
                            carriageType.typeAbbr(), carriageType.subType(), carriageType.number(),
                            carriageType.color(), !carriageType.applyMirror(), carriageType.mirror());
                    rebuildAllWidgets();
                }));
        AquaButton mirrorBtn = aquaBtn(x + 208, row4, Math.max(56, w - 208), boxH,
                Component.translatable(carriageType.mirror() ? "gui.hexie.itrains.mirror_right" : "gui.hexie.itrains.mirror_left"),
                b -> {
                    flushActiveTab();
                    carriageType = new CarriageTypeData(carriageType.typeChs(), carriageType.typePinyin(),
                            carriageType.typeAbbr(), carriageType.subType(), carriageType.number(),
                            carriageType.color(), carriageType.applyMirror(), !carriageType.mirror());
                    rebuildAllWidgets();
                });
        mirrorBtn.active = carriageType.applyMirror();
        addRenderableWidget(mirrorBtn);

        addColorPresetRow(x, row5, w, color -> {
            ctColor.setValue(iTrainsPresets.formatHexColor(color));
            carriageType = new CarriageTypeData(carriageType.typeChs(), carriageType.typePinyin(),
                    carriageType.typeAbbr(), carriageType.subType(), carriageType.number(),
                    color, carriageType.applyMirror(), carriageType.mirror());
        });
    }

    private void buildLacqueredBoard(int x, int y, int w, int half) {
        boolean compact = isCompactContent();
        int y0 = y + lacqueredBoardPreviewH() + (compact ? 2 : 3);
        int rowStride = compact ? 22 : 25;
        int boxH = compact ? 13 : 14;
        int y1 = y0 + (compact ? 8 : 9);
        int y2 = y1 + rowStride;
        int y3 = y2 + rowStride;
        int colY = y3 + rowStride;
        int presetY = colY + boxH + (compact ? 2 : 4);
        int offY = presetY + (compact ? 16 : 19);

        lbLeftChs = addBox(x, y1, half, boxH, lacqueredBoard.leftChs(), 64);
        lbRightChs = addBox(x + half + 6, y1, half, boxH, lacqueredBoard.rightChs(), 64);
        lbLeftPy = addBox(x, y2, half, boxH, lacqueredBoard.leftPinyin(), 64);
        lbRightPy = addBox(x + half + 6, y2, half, boxH, lacqueredBoard.rightPinyin(), 64);
        lbType = addBox(x, y3, half, boxH, lacqueredBoard.trainType(), 64);
        lbNo = addBox(x + half + 6, y3, half, boxH, lacqueredBoard.trainNo(), 64);

        int third = (w - 12) / 3;
        lbBeltCol = addBox(x, colY, third - 18, boxH, iTrainsPresets.formatHexColor(lacqueredBoard.beltColor()), 16);
        lbTextCol = addBox(x + third + 6, colY, third - 18, boxH, iTrainsPresets.formatHexColor(lacqueredBoard.textColor()), 16);
        lbPyCol = addBox(x + (third + 6) * 2, colY, third - 18, boxH, iTrainsPresets.formatHexColor(lacqueredBoard.pinyinColor()), 16);

        int swH = Math.min(14, boxH);
        int swY = colY + Math.max(0, (boxH - swH) / 2);
        colorSwatchSpots.add(new ColorSwatchSpot(
                x + third - 15, swY, 14, swH, true,
                () -> lbBeltCol != null ? iTrainsPresets.parseColor(lbBeltCol.getValue(), lacqueredBoard.beltColor()) : lacqueredBoard.beltColor(),
                rgb -> {
                    if (lbBeltCol != null) lbBeltCol.setValue(iTrainsPresets.formatHexColor(rgb));
                    lacqueredBoard = new LacqueredBoardData(lacqueredBoard.leftChs(), lacqueredBoard.rightChs(),
                            lacqueredBoard.leftPinyin(), lacqueredBoard.rightPinyin(),
                            lacqueredBoard.trainType(), lacqueredBoard.trainNo(),
                            rgb, lacqueredBoard.textColor(), lacqueredBoard.pinyinColor(),
                            lacqueredBoard.applyXOffset(), lacqueredBoard.xOffset());
                }));
        colorSwatchSpots.add(new ColorSwatchSpot(
                x + third + 6 + third - 15, swY, 14, swH, true,
                () -> lbTextCol != null ? iTrainsPresets.parseColor(lbTextCol.getValue(), lacqueredBoard.textColor()) : lacqueredBoard.textColor(),
                rgb -> {
                    if (lbTextCol != null) lbTextCol.setValue(iTrainsPresets.formatHexColor(rgb));
                    lacqueredBoard = new LacqueredBoardData(lacqueredBoard.leftChs(), lacqueredBoard.rightChs(),
                            lacqueredBoard.leftPinyin(), lacqueredBoard.rightPinyin(),
                            lacqueredBoard.trainType(), lacqueredBoard.trainNo(),
                            lacqueredBoard.beltColor(), rgb, lacqueredBoard.pinyinColor(),
                            lacqueredBoard.applyXOffset(), lacqueredBoard.xOffset());
                }));
        colorSwatchSpots.add(new ColorSwatchSpot(
                x + (third + 6) * 2 + third - 15, swY, 14, swH, true,
                () -> lbPyCol != null ? iTrainsPresets.parseColor(lbPyCol.getValue(), lacqueredBoard.pinyinColor()) : lacqueredBoard.pinyinColor(),
                rgb -> {
                    if (lbPyCol != null) lbPyCol.setValue(iTrainsPresets.formatHexColor(rgb));
                    lacqueredBoard = new LacqueredBoardData(lacqueredBoard.leftChs(), lacqueredBoard.rightChs(),
                            lacqueredBoard.leftPinyin(), lacqueredBoard.rightPinyin(),
                            lacqueredBoard.trainType(), lacqueredBoard.trainNo(),
                            lacqueredBoard.beltColor(), lacqueredBoard.textColor(), rgb,
                            lacqueredBoard.applyXOffset(), lacqueredBoard.xOffset());
                }));

        // Belt color presets
        addColorPresetRow(x, presetY, w, color -> {
            lbBeltCol.setValue(iTrainsPresets.formatHexColor(color));
            lacqueredBoard = new LacqueredBoardData(lacqueredBoard.leftChs(), lacqueredBoard.rightChs(),
                    lacqueredBoard.leftPinyin(), lacqueredBoard.rightPinyin(),
                    lacqueredBoard.trainType(), lacqueredBoard.trainNo(),
                    color, lacqueredBoard.textColor(), lacqueredBoard.pinyinColor(),
                    lacqueredBoard.applyXOffset(), lacqueredBoard.xOffset());
        });

        boolean allowOffset = !currentSummary.contraption();
        boolean offsetActive = allowOffset && lacqueredBoard.applyXOffset();
        int offH = compact ? 14 : 15;
        AquaButton syncOffBtn = aquaToggleBtn(x, offY, 110, offH,
                Component.translatable(offsetActive ? "gui.hexie.itrains.sync_offset_on" : "gui.hexie.itrains.sync_offset_off"),
                offsetActive,
                b -> {
                    flushActiveTab();
                    lacqueredBoard = new LacqueredBoardData(lacqueredBoard.leftChs(), lacqueredBoard.rightChs(),
                            lacqueredBoard.leftPinyin(), lacqueredBoard.rightPinyin(),
                            lacqueredBoard.trainType(), lacqueredBoard.trainNo(),
                            lacqueredBoard.beltColor(), lacqueredBoard.textColor(), lacqueredBoard.pinyinColor(),
                            !lacqueredBoard.applyXOffset(), lacqueredBoard.xOffset());
                    rebuildAllWidgets();
                });
        syncOffBtn.active = allowOffset;
        addRenderableWidget(syncOffBtn);
        lbXOff = addBox(x + 116, offY, 74, offH, Double.toString(lacqueredBoard.xOffset()), 16);
        lbXOff.setEditable(offsetActive);
        lbXOff.active = offsetActive;
    }

    private void buildCarriageNo(int x, int y, int w) {
        cnMsg = addBox(x, y + 12, w, 18, carriageNo.message(), 64);
        cnColor = addBox(x, y + 46, 108, 16, iTrainsPresets.formatHexColor(carriageNo.color()), 16);
        colorSwatchSpots.add(new ColorSwatchSpot(
                x + 112, y + 47, 14, 14, true,
                () -> cnColor != null ? iTrainsPresets.parseColor(cnColor.getValue(), carriageNo.color()) : carriageNo.color(),
                rgb -> {
                    if (cnColor != null) cnColor.setValue(iTrainsPresets.formatHexColor(rgb));
                    carriageNo = new CarriageNoData(carriageNo.message(), rgb, carriageNo.applySide(), carriageNo.leftSide());
                }));

        addColorPresetRow(x, y + 70, w, color -> {
            cnColor.setValue(iTrainsPresets.formatHexColor(color));
            carriageNo = new CarriageNoData(carriageNo.message(), color, carriageNo.applySide(), carriageNo.leftSide());
        });

        boolean allowSide = !currentSummary.contraption();
        boolean sideActive = allowSide && carriageNo.applySide();
        AquaButton syncSideBtn = aquaToggleBtn(x, y + 100, 118, 18,
                Component.translatable(sideActive ? "gui.hexie.itrains.sync_side_on" : "gui.hexie.itrains.sync_side_off"),
                sideActive,
                b -> {
                    flushActiveTab();
                    carriageNo = new CarriageNoData(carriageNo.message(), carriageNo.color(),
                            !carriageNo.applySide(), carriageNo.leftSide());
                    rebuildAllWidgets();
                });
        syncSideBtn.active = allowSide;
        addRenderableWidget(syncSideBtn);
        AquaButton sideBtn = aquaBtn(x + 124, y + 100, 88, 18,
                Component.translatable(carriageNo.leftSide() ? "gui.hexie.itrains.side_left" : "gui.hexie.itrains.side_right"),
                b -> {
                    flushActiveTab();
                    carriageNo = new CarriageNoData(carriageNo.message(), carriageNo.color(),
                            carriageNo.applySide(), !carriageNo.leftSide());
                    rebuildAllWidgets();
                });
        sideBtn.active = sideActive;
        addRenderableWidget(sideBtn);
    }

    private void buildTrainSpeed(int x, int y, int w, int half) {
        boolean compact = isCompactContent();
        int boxH = compact ? 15 : 16;
        int contentY = y + (compact ? 9 : 10);
        int speedRowY = y + (compact ? 27 : 30);
        int colorY = y + (compact ? 54 : 60);
        int presetY = y + (compact ? 73 : 82);
        int syncY = y + (compact ? 94 : 112);
        int xyRowY = y + (compact ? 121 : 138);

        tsContent = addBox(x, contentY, w, boxH, trainSpeed.content(), 64);
        String[] quickSpeeds = { "120 km/h", "140 km/h", "160 km/h", "200 km/h" };
        int bw = (w - 12) / quickSpeeds.length;
        for (int i = 0; i < quickSpeeds.length; i++) {
            String preset = quickSpeeds[i];
            addRenderableWidget(aquaBtn(x + i * (bw + 4), speedRowY, bw, boxH,
                    Component.literal(preset), b -> tsContent.setValue(preset)));
        }

        tsColor = addBox(x, colorY, 108, boxH, iTrainsPresets.formatHexColor(trainSpeed.color()), 16);
        colorSwatchSpots.add(new ColorSwatchSpot(
                x + 112, colorY + Math.max(0, (boxH - 14) / 2), 14, Math.min(14, boxH), true,
                () -> tsColor != null ? iTrainsPresets.parseColor(tsColor.getValue(), trainSpeed.color()) : trainSpeed.color(),
                rgb -> {
                    if (tsColor != null) tsColor.setValue(iTrainsPresets.formatHexColor(rgb));
                    trainSpeed = new TrainSpeedData(trainSpeed.content(), rgb, trainSpeed.applyLayout(),
                            trainSpeed.xOffset(), trainSpeed.yOffset(), trainSpeed.xRevert(), trainSpeed.yRevert());
                }));
        addColorPresetRow(x, presetY, w, color -> {
            tsColor.setValue(iTrainsPresets.formatHexColor(color));
            trainSpeed = new TrainSpeedData(trainSpeed.content(), color, trainSpeed.applyLayout(),
                    trainSpeed.xOffset(), trainSpeed.yOffset(), trainSpeed.xRevert(), trainSpeed.yRevert());
        });

        boolean allowLayout = !currentSummary.contraption();
        boolean layoutActive = allowLayout && trainSpeed.applyLayout();
        AquaButton syncLayoutBtn = aquaToggleBtn(x, syncY, 128, boxH,
                Component.translatable(layoutActive ? "gui.hexie.itrains.sync_layout_on" : "gui.hexie.itrains.sync_layout_off"),
                layoutActive,
                b -> {
                    flushActiveTab();
                    trainSpeed = new TrainSpeedData(trainSpeed.content(), trainSpeed.color(),
                            !trainSpeed.applyLayout(), trainSpeed.xOffset(), trainSpeed.yOffset(),
                            trainSpeed.xRevert(), trainSpeed.yRevert());
                    rebuildAllWidgets();
                });
        syncLayoutBtn.active = allowLayout;
        addRenderableWidget(syncLayoutBtn);

        tsXOff = addBox(x, xyRowY, 60, boxH, Float.toString(trainSpeed.xOffset()), 12);
        tsYOff = addBox(x + 66, xyRowY, 60, boxH, Float.toString(trainSpeed.yOffset()), 12);
        tsXOff.setEditable(layoutActive);
        tsXOff.active = layoutActive;
        tsYOff.setEditable(layoutActive);
        tsYOff.active = layoutActive;

        AquaButton xrBtn = aquaToggleBtn(x + 132, xyRowY, 68, boxH,
                Component.translatable(trainSpeed.xRevert() ? "gui.hexie.itrains.x_revert_on" : "gui.hexie.itrains.x_revert_off"),
                trainSpeed.xRevert(),
                b -> {
                    flushActiveTab();
                    trainSpeed = new TrainSpeedData(trainSpeed.content(), trainSpeed.color(),
                            trainSpeed.applyLayout(), trainSpeed.xOffset(), trainSpeed.yOffset(),
                            !trainSpeed.xRevert(), trainSpeed.yRevert());
                    rebuildAllWidgets();
                });
        xrBtn.active = layoutActive;
        addRenderableWidget(xrBtn);

        AquaButton yrBtn = aquaToggleBtn(x + 204, xyRowY, Math.max(64, w - 204), boxH,
                Component.translatable(trainSpeed.yRevert() ? "gui.hexie.itrains.y_revert_on" : "gui.hexie.itrains.y_revert_off"),
                trainSpeed.yRevert(),
                b -> {
                    flushActiveTab();
                    trainSpeed = new TrainSpeedData(trainSpeed.content(), trainSpeed.color(),
                            trainSpeed.applyLayout(), trainSpeed.xOffset(), trainSpeed.yOffset(),
                            trainSpeed.xRevert(), !trainSpeed.yRevert());
                    rebuildAllWidgets();
                });
        yrBtn.active = layoutActive;
        addRenderableWidget(yrBtn);
    }

    private void buildModernMarking(int x, int y, int w, int half) {
        addRenderableWidget(aquaBtn(x, y, 148, 16,
                Component.translatable(modernMarking.type25zMode()
                        ? "gui.hexie.itrains.mode_25z" : "gui.hexie.itrains.mode_emu"),
                b -> {
                    flushActiveTab();
                    modernMarking = new ModernMarkingData(
                            !modernMarking.type25zMode(),
                            modernMarking.typeChs(), modernMarking.typePinyin(), modernMarking.typeAbbr(),
                            modernMarking.subType(), modernMarking.number(),
                            modernMarking.legacyNumber(), modernMarking.legacyChinese(), modernMarking.legacyEnglish(),
                            modernMarking.color(), modernMarking.descriptionLeft());
                    rebuildAllWidgets();
                }));

        addRenderableWidget(aquaBtn(x + 154, y, Math.max(90, w - 154), 16,
                Component.translatable(modernMarking.descriptionLeft()
                        ? "gui.hexie.itrains.desc_left" : "gui.hexie.itrains.desc_right"),
                b -> {
                    flushActiveTab();
                    modernMarking = new ModernMarkingData(
                            modernMarking.type25zMode(),
                            modernMarking.typeChs(), modernMarking.typePinyin(), modernMarking.typeAbbr(),
                            modernMarking.subType(), modernMarking.number(),
                            modernMarking.legacyNumber(), modernMarking.legacyChinese(), modernMarking.legacyEnglish(),
                            modernMarking.color(), !modernMarking.descriptionLeft());
                    rebuildAllWidgets();
                }));

        if (modernMarking.type25zMode()) {
            mmChs = addBox(x, y + 30, half, 16, modernMarking.typeChs(), 64);
            mmPinyin = addBox(x + half + 6, y + 30, half, 16, modernMarking.typePinyin(), 64);
            mmAbbr = addBox(x, y + 58, half / 2, 16, modernMarking.typeAbbr(), 32);
            mmSub = addBox(x + half / 2 + 4, y + 58, half / 2 - 4, 16, modernMarking.subType(), 32);
            mmNum = addBox(x + half + 6, y + 58, half - 46, 16, modernMarking.number(), 32);
            addRenderableWidget(aquaBtn(x + w - 40, y + 58, 40, 16, Component.translatable("gui.hexie.itrains.random_btn"), b -> {
                flushActiveTab();
                String code = mmAbbr.getValue().isBlank() ? "YZ" : mmAbbr.getValue();
                String gen = iTrainsPresets.generateRandomNumber(code, 300000, 399999, random);
                mmNum.setValue(gen);
            }));

            mmColor = addBox(x, y + 88, 108, 16, iTrainsPresets.formatHexColor(modernMarking.color()), 16);
            colorSwatchSpots.add(new ColorSwatchSpot(
                    x + 112, y + 89, 14, 14, true,
                    () -> mmColor != null ? iTrainsPresets.parseColor(mmColor.getValue(), modernMarking.color()) : modernMarking.color(),
                    rgb -> {
                        if (mmColor != null) mmColor.setValue(iTrainsPresets.formatHexColor(rgb));
                        modernMarking = new ModernMarkingData(
                                modernMarking.type25zMode(),
                                modernMarking.typeChs(), modernMarking.typePinyin(), modernMarking.typeAbbr(),
                                modernMarking.subType(), modernMarking.number(),
                                modernMarking.legacyNumber(), modernMarking.legacyChinese(), modernMarking.legacyEnglish(),
                                rgb, modernMarking.descriptionLeft());
                    }));
            addColorPresetRow(x, y + 112, w, color -> {
                mmColor.setValue(iTrainsPresets.formatHexColor(color));
                modernMarking = new ModernMarkingData(
                        modernMarking.type25zMode(),
                        modernMarking.typeChs(), modernMarking.typePinyin(), modernMarking.typeAbbr(),
                        modernMarking.subType(), modernMarking.number(),
                        modernMarking.legacyNumber(), modernMarking.legacyChinese(), modernMarking.legacyEnglish(),
                        color, modernMarking.descriptionLeft());
            });
        } else {
            mmLegNum = addBox(x, y + 28, w, 16, modernMarking.legacyNumber(), 64);
            mmLegChs = addBox(x, y + 56, half, 16, modernMarking.legacyChinese(), 64);
            mmLegEng = addBox(x + half + 6, y + 56, half, 16, modernMarking.legacyEnglish(), 64);
            mmColor = addBox(x, y + 88, 108, 16, iTrainsPresets.formatHexColor(modernMarking.color()), 16);
            colorSwatchSpots.add(new ColorSwatchSpot(
                    x + 112, y + 89, 14, 14, true,
                    () -> mmColor != null ? iTrainsPresets.parseColor(mmColor.getValue(), modernMarking.color()) : modernMarking.color(),
                    rgb -> {
                        if (mmColor != null) mmColor.setValue(iTrainsPresets.formatHexColor(rgb));
                        modernMarking = new ModernMarkingData(
                                modernMarking.type25zMode(),
                                modernMarking.typeChs(), modernMarking.typePinyin(), modernMarking.typeAbbr(),
                                modernMarking.subType(), modernMarking.number(),
                                modernMarking.legacyNumber(), modernMarking.legacyChinese(), modernMarking.legacyEnglish(),
                                rgb, modernMarking.descriptionLeft());
                    }));
            addColorPresetRow(x, y + 112, w, color -> {
                mmColor.setValue(iTrainsPresets.formatHexColor(color));
                modernMarking = new ModernMarkingData(
                        modernMarking.type25zMode(),
                        modernMarking.typeChs(), modernMarking.typePinyin(), modernMarking.typeAbbr(),
                        modernMarking.subType(), modernMarking.number(),
                        modernMarking.legacyNumber(), modernMarking.legacyChinese(), modernMarking.legacyEnglish(),
                        color, modernMarking.descriptionLeft());
            });
        }
    }

    private void buildPanelText(int x, int y, int w) {
        ptText = addBox(x, y + 12, w, 18, panelText.text(), 64);

        addRenderableWidget(aquaToolbarBtn(x, y + 46, 20, 16, Component.literal("-"), b -> stepPanelTextSize(-0.25f)));
        ptSize = addBox(x + 24, y + 46, 62, 16, Float.toString(panelText.fontSize()), 12);
        addRenderableWidget(aquaToolbarBtn(x + 90, y + 46, 20, 16, Component.literal("+"), b -> stepPanelTextSize(0.25f)));

        addRenderableWidget(aquaToolbarBtn(x + 128, y + 46, 20, 16, Component.literal("-"), b -> stepPanelTextSpacing(-1)));
        ptSpacing = addBox(x + 152, y + 46, 62, 16, Integer.toString(panelText.spacing()), 12);
        addRenderableWidget(aquaToolbarBtn(x + 218, y + 46, 20, 16, Component.literal("+"), b -> stepPanelTextSpacing(1)));

        int fontIdx = Math.max(0, iTrainsPresets.PANEL_TEXT_FONTS.indexOf(panelText.font()));
        String fontKey = iTrainsPresets.PANEL_TEXT_FONTS.get(fontIdx).split(":")[1];
        addRenderableWidget(aquaBtn(x, y + 80, w, 18,
                Component.translatable("gui.hexie.panel_text.font." + fontKey), b -> {
                    flushActiveTab();
                    int nextIdx = (Math.max(0, iTrainsPresets.PANEL_TEXT_FONTS.indexOf(panelText.font())) + 1)
                            % iTrainsPresets.PANEL_TEXT_FONTS.size();
                    panelText = new PanelTextData(panelText.text(), panelText.fontSize(),
                            iTrainsPresets.PANEL_TEXT_FONTS.get(nextIdx), panelText.spacing());
                    rebuildAllWidgets();
                }));
    }

    private void stepPanelTextSize(float delta) {
        flushActiveTab();
        float next = Math.max(0.25f, Math.min(64.0f, panelText.fontSize() + delta));
        panelText = new PanelTextData(panelText.text(), next, panelText.font(), panelText.spacing());
        if (ptSize != null) ptSize.setValue(Float.toString(next));
    }

    private void stepPanelTextSpacing(int delta) {
        flushActiveTab();
        int next = Math.max(-50, Math.min(200, panelText.spacing() + delta));
        panelText = new PanelTextData(panelText.text(), panelText.fontSize(), panelText.font(), next);
        if (ptSpacing != null) ptSpacing.setValue(Integer.toString(next));
    }

    private void buildElectronicNumber(int x, int y, int w) {
        enNumber = addBox(x, y + 14, 110, 18, electronicNumber.carriageNumber(), PassengerCarriageNumber.MAX_DIGITS);
        enNumber.setFilter(s -> s.length() <= PassengerCarriageNumber.MAX_DIGITS
                && s.chars().allMatch(c -> c >= '0' && c <= '9'));
        addRenderableWidget(aquaToolbarBtn(x + 116, y + 14, 34, 18, Component.literal("-1"), b -> stepElectronicNumber(-1)));
        addRenderableWidget(aquaToolbarBtn(x + 154, y + 14, 34, 18, Component.literal("+1"), b -> stepElectronicNumber(1)));
        addRenderableWidget(aquaBtn(x + 194, y + 14, 52, 18, Component.translatable("gui.hexie.itrains.clear"), b -> {
            enNumber.setValue("");
            electronicNumber = new ElectronicNumberData("");
        }));
    }

    private void stepElectronicNumber(int delta) {
        int maxVal = 1;
        for (int i = 0; i < PassengerCarriageNumber.MAX_DIGITS; i++) {
            maxVal *= 10;
        }
        maxVal -= 1;
        int val = parseIntSafe(enNumber.getValue(), 0);
        int next = Math.max(0, Math.min(maxVal, val + delta));
        String formatted = String.format(java.util.Locale.ROOT, "%0" + PassengerCarriageNumber.MAX_DIGITS + "d", next);
        enNumber.setValue(formatted);
        electronicNumber = new ElectronicNumberData(formatted);
    }

    private void buildHeadNumber(int x, int y, int w, int half) {
        int curY = y;
        if (currentSummary.crh2HeadCount() > 0) {
            addRenderableWidget(aquaToggleBtn(x, curY, 108, 16,
                    Component.literal((headNumber.applyCrh2() ? "✓ " : "") + "CRH2A (" + currentSummary.crh2HeadCount() + ")"),
                    headNumber.applyCrh2(),
                    b -> {
                        flushActiveTab();
                        headNumber = new HeadNumberData(!headNumber.applyCrh2(), headNumber.crh2Number(),
                                headNumber.applySs7d(), headNumber.ss7dDigits(), headNumber.ss7dBureau(),
                                headNumber.ss7dDepot(), headNumber.ss7dDepotVisible(), headNumber.ss7dSecondEnd());
                        rebuildAllWidgets();
                    }));
            hdCrh2 = addBox(x + 114, curY, w - 114, 16, headNumber.crh2Number(), iTrainsPresets.MAX_HEAD_NUMBER);
            hdCrh2.setEditable(headNumber.applyCrh2());
            hdCrh2.active = headNumber.applyCrh2();
            curY += 30;
        }

        if (currentSummary.ss7dHeadCount() > 0) {
            addRenderableWidget(aquaToggleBtn(x, curY, 108, 16,
                    Component.literal((headNumber.applySs7d() ? "✓ " : "") + "SS7D (" + currentSummary.ss7dHeadCount() + ")"),
                    headNumber.applySs7d(),
                    b -> {
                        flushActiveTab();
                        headNumber = new HeadNumberData(headNumber.applyCrh2(), headNumber.crh2Number(),
                                !headNumber.applySs7d(), headNumber.ss7dDigits(), headNumber.ss7dBureau(),
                                headNumber.ss7dDepot(), headNumber.ss7dDepotVisible(), headNumber.ss7dSecondEnd());
                        rebuildAllWidgets();
                    }));
            hdSs7dDigits = addBox(x + 114, curY, w - 114, 16, headNumber.ss7dDigits(), 4);
            hdSs7dDigits.setFilter(s -> s.length() <= 4 && s.chars().allMatch(c -> c >= '0' && c <= '9'));
            hdSs7dDigits.setEditable(headNumber.applySs7d());
            hdSs7dDigits.active = headNumber.applySs7d();

            hdSs7dBureau = addBox(x, curY + 32, half, 16, headNumber.ss7dBureau(), iTrainsPresets.MAX_SS7D_UNIT);
            hdSs7dBureau.setEditable(headNumber.applySs7d());
            hdSs7dBureau.active = headNumber.applySs7d();
            hdSs7dDepot = addBox(x + half + 6, curY + 32, half, 16, headNumber.ss7dDepot(), iTrainsPresets.MAX_SS7D_UNIT);
            hdSs7dDepot.setEditable(headNumber.applySs7d());
            hdSs7dDepot.active = headNumber.applySs7d();

            AquaButton depotVis = aquaBtn(x, curY + 58, half, 18,
                    Component.translatable(headNumber.ss7dDepotVisible()
                            ? "gui.hexie.itrains.ss7d_depot_show" : "gui.hexie.itrains.ss7d_depot_hide"),
                    b -> {
                        flushActiveTab();
                        headNumber = new HeadNumberData(headNumber.applyCrh2(), headNumber.crh2Number(),
                                headNumber.applySs7d(), headNumber.ss7dDigits(), headNumber.ss7dBureau(),
                                headNumber.ss7dDepot(), !headNumber.ss7dDepotVisible(), headNumber.ss7dSecondEnd());
                        rebuildAllWidgets();
                    });
            depotVis.active = headNumber.applySs7d();
            addRenderableWidget(depotVis);

            AquaButton endBtn = aquaBtn(x + half + 6, curY + 58, half, 18,
                    Component.translatable(headNumber.ss7dSecondEnd()
                            ? "gui.hexie.itrains.ss7d_end_2" : "gui.hexie.itrains.ss7d_end_1"),
                    b -> {
                        flushActiveTab();
                        headNumber = new HeadNumberData(headNumber.applyCrh2(), headNumber.crh2Number(),
                                headNumber.applySs7d(), headNumber.ss7dDigits(), headNumber.ss7dBureau(),
                                headNumber.ss7dDepot(), headNumber.ss7dDepotVisible(), !headNumber.ss7dSecondEnd());
                        rebuildAllWidgets();
                    });
            endBtn.active = headNumber.applySs7d();
            addRenderableWidget(endBtn);
        }
    }

    private void buildEndFace25g(int x, int y, int w, int half) {
        boolean compact = isCompactContent();
        int tabH = compact ? 15 : 16;
        AquaButton paramsTab = aquaToggleBtn(x, y, half, tabH,
                Component.translatable("gui.hexie.carriage25g_endface.section.params"),
                endFaceSubTab == 0,
                b -> {
                    if (endFaceSubTab != 0) {
                        flushActiveTab();
                        endFaceSubTab = 0;
                        rebuildAllWidgets();
                    }
                });
        addRenderableWidget(paramsTab);

        AquaButton repairsTab = aquaToggleBtn(x + half + 6, y, half, tabH,
                Component.translatable("gui.hexie.carriage25g_endface.section.repairs"),
                endFaceSubTab == 1,
                b -> {
                    if (endFaceSubTab != 1) {
                        flushActiveTab();
                        endFaceSubTab = 1;
                        rebuildAllWidgets();
                    }
                });
        addRenderableWidget(repairsTab);

        if (endFaceSubTab == 0) {
            int row1 = y + (compact ? 26 : 30);
            int stride = compact ? 24 : 27;
            int boxH = compact ? 14 : 15;
            int colRowY = row1 + stride * 4 + (compact ? 1 : 2);
            int swatchH = compact ? 15 : 16;

            efDepot = addHintBox(x, row1, half, boxH, endFace25g.depot(), EndFace25gData.MAX_FIELD_LEN, "xxx");
            efCapacity = addHintBox(x + half + 6, row1, half, boxH, endFace25g.capacity(), EndFace25gData.MAX_FIELD_LEN, "xxx");
            efTare = addHintBox(x, row1 + stride, half, boxH, endFace25g.tareWeight(), EndFace25gData.MAX_FIELD_LEN, "xxx");
            efLoad = addHintBox(x + half + 6, row1 + stride, half, boxH, endFace25g.loadWeight(), EndFace25gData.MAX_FIELD_LEN, "xxx");
            efTotalLen = addHintBox(x, row1 + stride * 2, half, boxH, endFace25g.totalLength(), EndFace25gData.MAX_FIELD_LEN, "xxx");
            efConvLen = addHintBox(x + half + 6, row1 + stride * 2, half, boxH, endFace25g.conversionLength(), EndFace25gData.MAX_FIELD_LEN, "xxx");

            int endCount = visibleEndFace25gCount();
            int gap = 6;
            int endBoxW = endCount == 1 ? half : Math.max(36, (w - gap * (endCount - 1)) / endCount);
            for (int i = 0; i < endCount; i++) {
                efEndNumbers.add(addHintBox(x + i * (endBoxW + gap), row1 + stride * 3, endBoxW, boxH,
                        endFace25g.endNumberFor(i), EndFace25gData.MAX_FIELD_LEN, "xxx"));
            }

            efColor = addBox(x, colRowY, 54, swatchH, iTrainsPresets.formatHexColor(endFace25g.emblemColor()), 12);
            java.util.function.IntSupplier efColorGetter = () -> efColor != null
                    ? iTrainsPresets.parseColor(efColor.getValue(), endFace25g.emblemColor())
                    : endFace25g.emblemColor();
            java.util.function.IntConsumer efColorSetter = rgb -> {
                if (efColor != null) efColor.setValue(iTrainsPresets.formatHexColor(rgb));
                endFace25g = new EndFace25gData(
                        endFace25g.depot(), endFace25g.capacity(), endFace25g.tareWeight(),
                        endFace25g.loadWeight(), endFace25g.totalLength(), endFace25g.conversionLength(),
                        endFace25g.repairDates(), endFace25g.repairUnits(), rgb, endFace25g.endNumbers());
            };
            colorSwatchSpots.add(new ColorSwatchSpot(
                    x + 57, colRowY + Math.max(0, (swatchH - 14) / 2), 14, Math.min(14, swatchH), true,
                    efColorGetter, efColorSetter));
            int ex = x + w - 24;
            int ey = compact ? colRowY - 9 : colRowY - 6;
            colorSwatchSpots.add(new ColorSwatchSpot(
                    ex - 2, ey - 2, 24, 27, false, efColorGetter, efColorSetter));

            int presetStart = x + 75;
            for (int i = 0; i < ENDFACE_25G_COLOR_PRESETS.length; i++) {
                final int preset = ENDFACE_25G_COLOR_PRESETS[i];
                addRenderableWidget(aquaToolbarBtn(presetStart + i * 18, colRowY, 16, swatchH, Component.empty(), b -> {
                    if (efColor != null) {
                        efColor.setValue(iTrainsPresets.formatHexColor(preset));
                    }
                    flushActiveTab();
                    endFace25g = new EndFace25gData(
                            endFace25g.depot(), endFace25g.capacity(), endFace25g.tareWeight(),
                            endFace25g.loadWeight(), endFace25g.totalLength(), endFace25g.conversionLength(),
                            endFace25g.repairDates(), endFace25g.repairUnits(), preset, endFace25g.endNumbers());
                }));
            }
        } else {
            int dateW = Math.max(70, (w - 28) * 3 / 5);
            int unitW = Math.max(50, w - 28 - dateW);
            int startY = y + (compact ? 27 : 34);
            int stride = compact ? 19 : 21;
            int boxH = compact ? 15 : 16;
            for (int i = 0; i < EndFace25gData.REPAIR_ROWS; i++) {
                int rowY = startY + i * stride;
                efRepairDates[i] = addBox(x + 22, rowY, dateW, boxH,
                        endFace25g.repairDates().get(i), EndFace25gData.MAX_FIELD_LEN);
                efRepairUnits[i] = addBox(x + 28 + dateW, rowY, unitW, boxH,
                        endFace25g.repairUnits().get(i), EndFace25gData.MAX_FIELD_LEN);
            }
        }
    }

    private int visibleEndFace25gCount() {
        return Math.max(1, Math.min(4, Math.max(currentSummary.endFace25gCount(), endFace25g.endNumbers().size())));
    }

    private void buildAppearance(int x, int y, int w) {
        int rowY = y;
        // 25Z Mid Panel (type 0..2)
        if (currentSummary.mid25zCount() > 0) {
            addRenderableWidget(new AquaCheckbox(x, rowY + 12, 18, 18, appearance.applyMid25z(), b -> {
                boolean nextApply = !appearance.applyMid25z();
                appearance = new AppearanceData(nextApply, appearance.mid25zType(),
                        appearance.applyWindow25z(), appearance.window25zType(),
                        appearance.applySs7dCarport(), appearance.ss7dCarportAlternate());
                if (nextApply) applyMask |= iTrainsCategory.APPEARANCE.bit();
                rebuildAllWidgets();
            }));
            addRenderableWidget(aquaBtn(x + 22, rowY + 12, w - 22, 18,
                    Component.translatable("gui.hexie.itrains.appearance_25z_mid_val",
                            appearance.mid25zType(), currentSummary.mid25zCount()),
                    b -> {
                        appearance = new AppearanceData(true, (appearance.mid25zType() + 1) % 3,
                                appearance.applyWindow25z(), appearance.window25zType(),
                                appearance.applySs7dCarport(), appearance.ss7dCarportAlternate());
                        applyMask |= iTrainsCategory.APPEARANCE.bit();
                        rebuildAllWidgets();
                    }));
            rowY += 36;
        }

        // 25Z Level Window (type 0..1)
        if (currentSummary.window25zCount() > 0) {
            addRenderableWidget(new AquaCheckbox(x, rowY + 12, 18, 18, appearance.applyWindow25z(), b -> {
                boolean nextApply = !appearance.applyWindow25z();
                appearance = new AppearanceData(appearance.applyMid25z(), appearance.mid25zType(),
                        nextApply, appearance.window25zType(),
                        appearance.applySs7dCarport(), appearance.ss7dCarportAlternate());
                if (nextApply) applyMask |= iTrainsCategory.APPEARANCE.bit();
                rebuildAllWidgets();
            }));
            addRenderableWidget(aquaBtn(x + 22, rowY + 12, w - 22, 18,
                    Component.translatable("gui.hexie.itrains.appearance_25z_win_val",
                            appearance.window25zType(), currentSummary.window25zCount()),
                    b -> {
                        appearance = new AppearanceData(appearance.applyMid25z(), appearance.mid25zType(),
                                true, (appearance.window25zType() + 1) % 2,
                                appearance.applySs7dCarport(), appearance.ss7dCarportAlternate());
                        applyMask |= iTrainsCategory.APPEARANCE.bit();
                        rebuildAllWidgets();
                    }));
            rowY += 36;
        }

        // SS7D Side Carport (OPEN false/true)
        if (currentSummary.ss7dCarportCount() > 0) {
            addRenderableWidget(new AquaCheckbox(x, rowY + 12, 18, 18, appearance.applySs7dCarport(), b -> {
                boolean nextApply = !appearance.applySs7dCarport();
                appearance = new AppearanceData(appearance.applyMid25z(), appearance.mid25zType(),
                        appearance.applyWindow25z(), appearance.window25zType(),
                        nextApply, appearance.ss7dCarportAlternate());
                if (nextApply) applyMask |= iTrainsCategory.APPEARANCE.bit();
                rebuildAllWidgets();
            }));
            addRenderableWidget(aquaBtn(x + 22, rowY + 12, w - 22, 18,
                    Component.translatable(appearance.ss7dCarportAlternate()
                                    ? "gui.hexie.itrains.appearance_ss7d_alt"
                                    : "gui.hexie.itrains.appearance_ss7d_def",
                            currentSummary.ss7dCarportCount()),
                    b -> {
                        appearance = new AppearanceData(appearance.applyMid25z(), appearance.mid25zType(),
                                appearance.applyWindow25z(), appearance.window25zType(),
                                true, !appearance.ss7dCarportAlternate());
                        applyMask |= iTrainsCategory.APPEARANCE.bit();
                        rebuildAllWidgets();
                    }));
        }
    }

    private void buildBogey(int x, int y, int w) {
        // 1. Unified floor height across the entire carriage (10..30, 24 = original height)
        int stepW = 18;
        int defBtnW = 32;
        int origBtnW = 38;
        int sliderW = Math.max(54, w - stepW * 2 - defBtnW - origBtnW - 12);
        int heightRowY = y + 12;

        AquaIntSlider heightSlider = new AquaIntSlider(
                x + stepW + 2, heightRowY, sliderW, 18,
                BogeyData.MIN_HEIGHT, BogeyData.MAX_HEIGHT, bogey.floorHeight(),
                iTrainsScreen::formatFloorHeight,
                val -> {
                    bogey = bogey.withFloorHeight(val);
                    markBogeyModified();
                });

        addRenderableWidget(aquaToolbarBtn(x, heightRowY, stepW, 18, Component.literal("-"), b -> {
            int next = Mth.clamp(bogey.floorHeight() - 1, BogeyData.MIN_HEIGHT, BogeyData.MAX_HEIGHT);
            bogey = bogey.withFloorHeight(next);
            heightSlider.setIntValue(next);
            markBogeyModified();
        }));

        addRenderableWidget(heightSlider);

        int plusX = x + stepW + 2 + sliderW + 2;
        addRenderableWidget(aquaToolbarBtn(plusX, heightRowY, stepW, 18, Component.literal("+"), b -> {
            int next = Mth.clamp(bogey.floorHeight() + 1, BogeyData.MIN_HEIGHT, BogeyData.MAX_HEIGHT);
            bogey = bogey.withFloorHeight(next);
            heightSlider.setIntValue(next);
            markBogeyModified();
        }));

        int defX = plusX + stepW + 4;
        addRenderableWidget(aquaBtn(defX, heightRowY, defBtnW, 18,
                Component.translatable("gui.hexie.itrains.bogey_height_default_btn"), b -> {
                    bogey = bogey.withFloorHeight(BogeyData.DEFAULT_HEIGHT);
                    heightSlider.setIntValue(BogeyData.DEFAULT_HEIGHT);
                    markBogeyModified();
                }));

        int origX = defX + defBtnW + 2;
        addRenderableWidget(aquaBtn(origX, heightRowY, Math.max(origBtnW, x + w - origX), 18,
                Component.translatable("gui.hexie.itrains.bogey_height_orig_btn"), b -> {
                    bogey = bogey.withFloorHeight(BogeyData.ORIGINAL_HEIGHT);
                    heightSlider.setIntValue(BogeyData.ORIGINAL_HEIGHT);
                    markBogeyModified();
                }));

        // 2. Per-bogey independent cards (longitudinal offset -8..8 + reverse direction)
        List<BogeyEntryData> entries = bogey.entries();
        int maxCards = bogeyVisibleCards();
        int maxScroll = Math.max(0, entries.size() - maxCards);
        bogeyScroll = Mth.clamp(bogeyScroll, 0, maxScroll);
        boolean hasScrollbar = maxScroll > 0;
        int cardW = w - (hasScrollbar ? 8 : 0);
        int visibleEnd = Math.min(entries.size(), bogeyScroll + maxCards);

        for (int idx = bogeyScroll; idx < visibleEnd; idx++) {
            final int bogeyIdx = idx;
            BogeyEntryData entry = entries.get(bogeyIdx);
            int cardY = y + BOGEY_LIST_OFFSET_Y + (bogeyIdx - bogeyScroll) * (BOGEY_CARD_H + BOGEY_CARD_GAP);

            // Reverse direction toggle button on card header right
            int revW = 74;
            addRenderableWidget(aquaToggleBtn(x + cardW - revW - 4, cardY + 3, revW, 16,
                    Component.translatable(entry.reversed()
                            ? "gui.hexie.itrains.bogey_dir_reversed"
                            : "gui.hexie.itrains.bogey_dir_normal"),
                    entry.reversed(),
                    b -> {
                        BogeyEntryData current = bogey.entries().get(bogeyIdx);
                        bogey = bogey.withEntry(bogeyIdx, current.withReversed(!current.reversed()));
                        markBogeyModified();
                        rebuildAllWidgets();
                    }));

            // Longitudinal offset row inside card
            int ctrlX = x + 6;
            int ctrlY = cardY + 32;
            int innerW = cardW - 12;
            int resetW = 34;
            int offSliderW = Math.max(48, innerW - stepW * 2 - resetW - 8);

            AquaIntSlider offsetSlider = new AquaIntSlider(
                    ctrlX + stepW + 2, ctrlY, offSliderW, 18,
                    BogeyEntryData.MIN_LONGITUDINAL, BogeyEntryData.MAX_LONGITUDINAL, entry.longitudinal(),
                    iTrainsScreen::formatLongitudinal,
                    val -> {
                        BogeyEntryData current = bogey.entries().get(bogeyIdx);
                        bogey = bogey.withEntry(bogeyIdx, current.withLongitudinal(val));
                        markBogeyModified();
                    });

            addRenderableWidget(aquaToolbarBtn(ctrlX, ctrlY, stepW, 18, Component.literal("-"), b -> {
                BogeyEntryData current = bogey.entries().get(bogeyIdx);
                int next = Mth.clamp(current.longitudinal() - 1,
                        BogeyEntryData.MIN_LONGITUDINAL, BogeyEntryData.MAX_LONGITUDINAL);
                bogey = bogey.withEntry(bogeyIdx, current.withLongitudinal(next));
                offsetSlider.setIntValue(next);
                markBogeyModified();
            }));

            addRenderableWidget(offsetSlider);

            int offPlusX = ctrlX + stepW + 2 + offSliderW + 2;
            addRenderableWidget(aquaToolbarBtn(offPlusX, ctrlY, stepW, 18, Component.literal("+"), b -> {
                BogeyEntryData current = bogey.entries().get(bogeyIdx);
                int next = Mth.clamp(current.longitudinal() + 1,
                        BogeyEntryData.MIN_LONGITUDINAL, BogeyEntryData.MAX_LONGITUDINAL);
                bogey = bogey.withEntry(bogeyIdx, current.withLongitudinal(next));
                offsetSlider.setIntValue(next);
                markBogeyModified();
            }));

            int resetX = offPlusX + stepW + 4;
            addRenderableWidget(aquaBtn(resetX, ctrlY, Math.max(resetW, ctrlX + innerW - resetX), 18,
                    Component.translatable("gui.hexie.itrains.bogey_reset"), b -> {
                        BogeyEntryData current = bogey.entries().get(bogeyIdx);
                        bogey = bogey.withEntry(bogeyIdx, current.withLongitudinal(0));
                        offsetSlider.setIntValue(0);
                        markBogeyModified();
                    }));
        }
    }

    private static AquaButton aquaBtn(int x, int y, int w, int h, Component label, Button.OnPress onPress) {
        return new AquaButton(x, y, w, h, label, onPress, ButtonStyle.SILVER_PILL);
    }

    private static AquaButton aquaPrimaryBtn(int x, int y, int w, int h, Component label, Button.OnPress onPress) {
        return new AquaButton(x, y, w, h, label, onPress, ButtonStyle.BLUE_PRIMARY);
    }

    private static AquaButton aquaToolbarBtn(int x, int y, int w, int h, Component label, Button.OnPress onPress) {
        return new AquaButton(x, y, w, h, label, onPress, ButtonStyle.TOOLBAR);
    }

    private static AquaButton aquaToggleBtn(int x, int y, int w, int h, Component label, boolean activeState, Button.OnPress onPress) {
        return new AquaButton(x, y, w, h, label, onPress, activeState ? ButtonStyle.BLUE_PRIMARY : ButtonStyle.SILVER_PILL)
                .selected(activeState);
    }

    private static Component formatFloorHeight(int height) {
        if (height == BogeyData.ORIGINAL_HEIGHT) {
            return Component.translatable("gui.hexie.itrains.bogey_height_original");
        }
        return Component.literal((height / 10) + "." + (height % 10));
    }

    private static Component formatLongitudinal(int offset) {
        String sign = offset > 0 ? "+" : "";
        return Component.literal(sign + offset + " / 16");
    }

    private static Component bogeyCardTitle(int index, int total, BogeyEntryData entry) {
        if (total <= 1) {
            return Component.translatable("gui.hexie.itrains.bogey_single");
        }
        var label = Component.translatable("gui.hexie.itrains.bogey_item", index + 1);
        if (!entry.sideKey().isEmpty()) {
            label = label.append(Component.literal(" · "))
                    .append(Component.translatable("gui.hexie.itrains.bogey_side." + entry.sideKey()));
        }
        if (entry.nearest()) {
            label = label.append(Component.literal(" · "))
                    .append(Component.translatable("gui.hexie.itrains.bogey_nearest"));
        }
        return label;
    }

    private void addColorPresetRow(int x, int y, int w, java.util.function.IntConsumer onPick) {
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
        int btnH = isCompactContent() ? 14 : 15;
        for (int i = 0; i < count; i++) {
            int colorVal = iTrainsPresets.COLOR_VALUES[i];
            addRenderableWidget(aquaToolbarBtn(x + i * (bw + gap), y, bw, btnH,
                    Component.translatable(shortKeys[i]), b -> onPick.accept(colorVal)));
        }
    }

    private EditBox addBox(int x, int y, int w, int h, String value, int maxLen) {
        AquaEditBox box = new AquaEditBox(font, x, y, Math.max(24, w), h, Component.empty());
        box.setMaxLength(maxLen);
        box.setValue(value == null ? "" : value);
        addRenderableWidget(box);
        return box;
    }

    private EditBox addHintBox(int x, int y, int w, int h, String value, int maxLen, String hint) {
        EditBox box = addBox(x, y, w, h, value, maxLen);
        if (hint != null && !hint.isEmpty()) {
            box.setHint(Component.literal(hint));
        }
        return box;
    }

    private void clearActiveWidgetRefs() {
        colorSwatchSpots.clear();
        colorPicker = null;
        ctChs = ctPinyin = ctAbbr = ctSub = ctNum = ctColor = ctRandMin = ctRandMax = null;
        lbLeftChs = lbRightChs = lbLeftPy = lbRightPy = lbType = lbNo = lbBeltCol = lbTextCol = lbPyCol = lbXOff = null;
        cnMsg = cnColor = null;
        tsContent = tsColor = tsXOff = tsYOff = null;
        mmChs = mmPinyin = mmAbbr = mmSub = mmNum = mmLegNum = mmLegChs = mmLegEng = mmColor = null;
        ptText = ptSize = ptSpacing = null;
        enNumber = null;
        hdCrh2 = hdSs7dDigits = hdSs7dBureau = hdSs7dDepot = null;
        efDepot = efCapacity = efTare = efLoad = efTotalLen = efConvLen = efColor = null;
        efEndNumbers.clear();
        java.util.Arrays.fill(efRepairDates, null);
        java.util.Arrays.fill(efRepairUnits, null);
        bogeyCheckBtn = null;
        applyBtn = null;
    }

    private void flushActiveTab() {
        if (activeCategory == null) return;
        switch (activeCategory) {
            case CARRIAGE_TYPE -> {
                if (ctChs != null) {
                    randomMinStr = ctRandMin != null ? ctRandMin.getValue() : randomMinStr;
                    randomMaxStr = ctRandMax != null ? ctRandMax.getValue() : randomMaxStr;
                    carriageType = new CarriageTypeData(
                            ctChs.getValue(), ctPinyin.getValue(), ctAbbr.getValue(), ctSub.getValue(),
                            ctNum.getValue(), iTrainsPresets.parseColor(ctColor.getValue(), carriageType.color()),
                            carriageType.applyMirror(), carriageType.mirror());
                }
            }
            case LACQUERED_BOARD -> {
                if (lbLeftChs != null) {
                    lacqueredBoard = new LacqueredBoardData(
                            lbLeftChs.getValue(), lbRightChs.getValue(),
                            lbLeftPy.getValue(), lbRightPy.getValue(),
                            lbType.getValue(), lbNo.getValue(),
                            iTrainsPresets.parseColor(lbBeltCol.getValue(), lacqueredBoard.beltColor()),
                            iTrainsPresets.parseColor(lbTextCol.getValue(), lacqueredBoard.textColor()),
                            iTrainsPresets.parseColor(lbPyCol.getValue(), lacqueredBoard.pinyinColor()),
                            lacqueredBoard.applyXOffset(),
                            parseDoubleSafe(lbXOff.getValue(), lacqueredBoard.xOffset()));
                }
            }
            case CARRIAGE_NO -> {
                if (cnMsg != null) {
                    carriageNo = new CarriageNoData(
                            cnMsg.getValue(),
                            iTrainsPresets.parseColor(cnColor.getValue(), carriageNo.color()),
                            carriageNo.applySide(), carriageNo.leftSide());
                }
            }
            case TRAIN_SPEED -> {
                if (tsContent != null) {
                    trainSpeed = new TrainSpeedData(
                            tsContent.getValue(),
                            iTrainsPresets.parseColor(tsColor.getValue(), trainSpeed.color()),
                            trainSpeed.applyLayout(),
                            parseFloatSafe(tsXOff.getValue(), trainSpeed.xOffset()),
                            parseFloatSafe(tsYOff.getValue(), trainSpeed.yOffset()),
                            trainSpeed.xRevert(), trainSpeed.yRevert());
                }
            }
            case MODERN_MARKING -> {
                if (modernMarking.type25zMode() && mmChs != null) {
                    modernMarking = new ModernMarkingData(
                            true, mmChs.getValue(), mmPinyin.getValue(), mmAbbr.getValue(),
                            mmSub.getValue(), mmNum.getValue(),
                            modernMarking.legacyNumber(), modernMarking.legacyChinese(), modernMarking.legacyEnglish(),
                            iTrainsPresets.parseColor(mmColor.getValue(), modernMarking.color()),
                            modernMarking.descriptionLeft());
                } else if (!modernMarking.type25zMode() && mmLegNum != null) {
                    modernMarking = new ModernMarkingData(
                            false, modernMarking.typeChs(), modernMarking.typePinyin(), modernMarking.typeAbbr(),
                            modernMarking.subType(), modernMarking.number(),
                            mmLegNum.getValue(), mmLegChs.getValue(), mmLegEng.getValue(),
                            iTrainsPresets.parseColor(mmColor.getValue(), modernMarking.color()),
                            modernMarking.descriptionLeft());
                }
            }
            case PANEL_TEXT -> {
                if (ptText != null) {
                    panelText = new PanelTextData(
                            ptText.getValue(),
                            parseFloatSafe(ptSize.getValue(), panelText.fontSize()),
                            panelText.font(),
                            parseIntSafe(ptSpacing.getValue(), panelText.spacing()));
                }
            }
            case ELECTRONIC_NUMBER -> {
                if (enNumber != null) {
                    electronicNumber = new ElectronicNumberData(enNumber.getValue());
                }
            }
            case HEAD_NUMBER -> {
                String crh2Num = hdCrh2 != null ? hdCrh2.getValue() : headNumber.crh2Number();
                String ss7dDig = hdSs7dDigits != null ? hdSs7dDigits.getValue() : headNumber.ss7dDigits();
                String ss7dBur = hdSs7dBureau != null ? hdSs7dBureau.getValue() : headNumber.ss7dBureau();
                String ss7dDep = hdSs7dDepot != null ? hdSs7dDepot.getValue() : headNumber.ss7dDepot();
                headNumber = new HeadNumberData(
                        headNumber.applyCrh2(), crh2Num,
                        headNumber.applySs7d(), ss7dDig, ss7dBur, ss7dDep,
                        headNumber.ss7dDepotVisible(), headNumber.ss7dSecondEnd());
            }
            case ENDFACE_25G -> {
                if (endFaceSubTab == 0 && efDepot != null) {
                    int totalSlots = Math.max(efEndNumbers.size(), endFace25g.endNumbers().size());
                    List<String> updatedEnds = new ArrayList<>(totalSlots);
                    for (int i = 0; i < totalSlots; i++) {
                        updatedEnds.add(i < efEndNumbers.size()
                                ? efEndNumbers.get(i).getValue()
                                : endFace25g.endNumberFor(i));
                    }
                    int col = efColor != null
                            ? iTrainsPresets.parseColor(efColor.getValue(), endFace25g.emblemColor())
                            : endFace25g.emblemColor();
                    endFace25g = new EndFace25gData(
                            efDepot.getValue(),
                            efCapacity.getValue(),
                            efTare.getValue(),
                            efLoad.getValue(),
                            efTotalLen.getValue(),
                            efConvLen.getValue(),
                            endFace25g.repairDates(),
                            endFace25g.repairUnits(),
                            col,
                            updatedEnds);
                } else if (endFaceSubTab == 1 && efRepairDates[0] != null) {
                    List<String> dates = new ArrayList<>(EndFace25gData.REPAIR_ROWS);
                    List<String> units = new ArrayList<>(EndFace25gData.REPAIR_ROWS);
                    for (int i = 0; i < EndFace25gData.REPAIR_ROWS; i++) {
                        dates.add(efRepairDates[i] != null ? efRepairDates[i].getValue() : endFace25g.repairDates().get(i));
                        units.add(efRepairUnits[i] != null ? efRepairUnits[i].getValue() : endFace25g.repairUnits().get(i));
                    }
                    endFace25g = new EndFace25gData(
                            endFace25g.depot(), endFace25g.capacity(), endFace25g.tareWeight(),
                            endFace25g.loadWeight(), endFace25g.totalLength(), endFace25g.conversionLength(),
                            dates, units, endFace25g.emblemColor(), endFace25g.endNumbers());
                }
            }
            case APPEARANCE, BOGEY -> {
                // Updated immediately on slider/button interactions.
            }
        }
    }

    @Override
    protected void renderBg(GuiGraphics gui, float partialTick, int mouseX, int mouseY) {
        int x0 = leftPos;
        int y0 = topPos;
        int topH = topAreaH();

        iTrainsAquaTheme.drawWindowFrame(
                gui, x0, y0, imageWidth, imageHeight,
                HEADER_H, topH, SIDEBAR_W, FOOTER_H, hasTrainBar());

        // Single delicate 8x8 Mac OS X Red Close orb on top-left of titlebar
        boolean closeHover = colorPicker == null && isOverCloseTrafficLight(mouseX, mouseY);
        iTrainsAquaTheme.drawCloseOrb(gui, x0 + 8, y0 + 9, closeHover);

        // Classic iTunes 7–9 recessed celadon LCD capsule between red orb and toolbar actions
        int lcdX = x0 + 22;
        int lcdRight = Math.max(lcdX + 80, (headerActionsLeftX > 0 ? headerActionsLeftX : x0 + imageWidth - 120) - 6);
        int lcdW = lcdRight - lcdX;
        iTrainsAquaTheme.drawItunesLcd(gui, lcdX, y0 + 3, lcdW, 20);

        if (hasTrainBar()) {
            renderTrainBarScrollbarBg(gui);
            renderTrainConsistPills(gui, colorPicker == null ? mouseX : -1, colorPicker == null ? mouseY : -1);
        }

        // Subtle Aqua section header bar at the top of the left sidebar ("可修改项") & right pane divider
        int headerLineY = y0 + topH + SIDEBAR_HEADER_H;
        gui.fillGradient(x0 + 1, y0 + topH + 1, x0 + SIDEBAR_W, headerLineY, 0xFFD2DAE6, 0xFFC5CFE0);
        gui.hLine(x0 + 1, x0 + SIDEBAR_W - 1, headerLineY, 0xFFA4B0C2);
        gui.hLine(x0 + 1, x0 + SIDEBAR_W - 1, headerLineY + 1, 0x88FFFFFF);
        gui.hLine(x0 + SIDEBAR_W + 7, x0 + imageWidth - 7, headerLineY + 1, 0xFFD0D6E0);
        gui.hLine(x0 + SIDEBAR_W + 7, x0 + imageWidth - 7, headerLineY + 2, 0xBBFFFFFF);

        // Aqua vertical scrollbar inside left sidebar when categories exceed visible rows
        int maxRows = sidebarVisibleRows();
        int maxScroll = Math.max(0, visibleCategories.size() - maxRows);
        if (maxScroll > 0) {
            int trackX = x0 + SIDEBAR_W - 7;
            int trackTop = y0 + topH + SIDEBAR_HEADER_H + 4;
            int trackHeight = Math.max(20, maxRows * (ROW_H + 1) - 2);
            iTrainsAquaTheme.drawVerticalScrollbar(
                    gui, trackX, trackTop, trackHeight,
                    sidebarScroll, maxScroll, maxRows, visibleCategories.size());
        }

        // Live preview banners for Carriage Type and Lacquered Board right below the category header
        if (activeCategory == iTrainsCategory.CARRIAGE_TYPE) {
            renderCarriageTypePreview(gui, x0 + SIDEBAR_W + 8, y0 + topH + CONTENT_TOP_OFFSET,
                    imageWidth - SIDEBAR_W - 14, carriageTypePreviewH());
        } else if (activeCategory == iTrainsCategory.LACQUERED_BOARD) {
            renderLacqueredBoardPreview(gui, x0 + SIDEBAR_W + 8, y0 + topH + CONTENT_TOP_OFFSET,
                    imageWidth - SIDEBAR_W - 14, lacqueredBoardPreviewH());
        }

        // Live clickable Aqua color swatches (clicking any opens Aqua HSV color wheel popup)
        renderColorSwatches(gui, colorPicker == null ? mouseX : -1, colorPicker == null ? mouseY : -1);

        // Bogey section divider, per-bogey Aqua group cards, and optional scrollbar
        if (activeCategory == iTrainsCategory.BOGEY) {
            renderBogeyCardsBg(gui);
        }
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        int bgMouseX = colorPicker == null ? mouseX : -1000;
        int bgMouseY = colorPicker == null ? mouseY : -1000;
        super.render(gui, bgMouseX, bgMouseY, partialTick);
        if (activeCategory == iTrainsCategory.ENDFACE_25G) {
            int cx = leftPos + SIDEBAR_W + 8;
            int cy = topPos + topAreaH() + CONTENT_TOP_OFFSET;
            int cw = imageWidth - SIDEBAR_W - 14;

            if (endFaceSubTab == 0) {
                boolean compact = isCompactContent();
                int row1 = cy + (compact ? 26 : 30);
                int stride = compact ? 24 : 27;
                int colRowY = row1 + stride * 4 + (compact ? 1 : 2);
                int swatchH = compact ? 15 : 16;

                int currentCol = efColor != null
                        ? iTrainsPresets.parseColor(efColor.getValue(), endFace25g.emblemColor())
                        : endFace25g.emblemColor();
                int presetStart = cx + 75;
                for (int i = 0; i < ENDFACE_25G_COLOR_PRESETS.length; i++) {
                    int sx = presetStart + i * 18;
                    int sy = colRowY;
                    gui.fill(sx + 2, sy + 2, sx + 14, sy + swatchH - 2, 0xFF000000 | ENDFACE_25G_COLOR_PRESETS[i]);
                    gui.renderOutline(sx + 2, sy + 2, 12, swatchH - 4, 0x44000000);
                    if (currentCol == ENDFACE_25G_COLOR_PRESETS[i]) {
                        gui.renderOutline(sx - 1, sy - 1, 18, swatchH + 2, ACCENT_BLUE);
                        gui.renderOutline(sx, sy, 16, swatchH, 0xFFFFFFFF);
                    }
                }
                // Live tinted railway emblem preview inside a dark recessed Aqua showcase bezel
                int ex = cx + cw - 24;
                int ey = compact ? colRowY - 9 : colRowY - 6;
                boolean hoverEmblem = colorPicker == null
                        && mouseX >= ex - 2 && mouseX < ex + 22 && mouseY >= ey - 2 && mouseY < ey + 25;
                gui.fill(ex - 2, ey - 2, ex + 22, ey + 25, 0xFF28313E);
                gui.renderOutline(ex - 2, ey - 2, 24, 27, hoverEmblem ? ACCENT_BLUE : 0xFF8B95A3);
                gui.hLine(ex - 1, ex + 20, ey + 25, 0xCCFFFFFF);
                float r = ((currentCol >> 16) & 0xFF) / 255f;
                float g = ((currentCol >> 8) & 0xFF) / 255f;
                float b = (currentCol & 0xFF) / 255f;
                RenderSystem.enableBlend();
                RenderSystem.setShaderColor(r, g, b, 1f);
                gui.blit(EMBLEM_25G_TEXTURE, ex, ey, 0f, 0f, 20, 23, 20, 23);
                RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
                RenderSystem.disableBlend();
            }
        }
        if (colorPicker != null) {
            colorPicker.render(gui, font, mouseX, mouseY);
            return;
        }
        for (ColorSwatchSpot spot : colorSwatchSpots) {
            if (spot.contains(mouseX, mouseY)) {
                gui.renderTooltip(font, Component.translatable("gui.hexie.itrains.color_swatch_hint"), mouseX, mouseY);
                return;
            }
        }
        if (hasTrainBar()) {
            if (dragActive && dragSourceIndex >= 0 && dragSourceIndex < carriageStates.length) {
                renderDragOverlay(gui, mouseX, mouseY);
            } else {
                int hovered = hitTestTrainPill(mouseX, mouseY);
                if (hovered >= 0 && hovered < carriageStates.length) {
                    gui.renderTooltip(font, font.split(buildCarriageTooltip(hovered), 220), mouseX, mouseY);
                }
            }
        }
    }

    private void renderTrainConsistPills(GuiGraphics gui, int mouseX, int mouseY) {
        int pillsStartX = trainBarPillsStartX();
        int barY = trainBarPillY();
        int visible = trainBarVisiblePills();
        int visibleEnd = Math.min(carriageStates.length, trainBarScroll + visible);
        int hovered = dragActive ? -1 : hitTestTrainPill(mouseX, mouseY);
        boolean draggable = menu.supportsConsistEdit && carriageStates.length > 1;

        for (int idx = trainBarScroll; idx < visibleEnd; idx++) {
            int pillX = pillsStartX + (idx - trainBarScroll) * (TRAIN_PILL_W + TRAIN_PILL_GAP);
            // Metallic coupler link bar connecting adjacent consist capsules
            if (idx + 1 < visibleEnd) {
                int linkX = pillX + TRAIN_PILL_W;
                int linkY = barY + TRAIN_PILL_H / 2 - 1;
                gui.fill(linkX, linkY, linkX + TRAIN_PILL_GAP, linkY + 2, 0xFF7B8797);
                gui.fill(linkX, linkY, linkX + TRAIN_PILL_GAP, linkY + 1, 0xAAFFFFFF);
            }
            boolean isDraggedOrigin = dragActive && idx == dragSourceIndex;
            boolean isActive = idx == activeCarriageIndex;
            boolean isHovered = idx == hovered;
            drawConsistPill(gui, idx, carriageStates[idx], pillX, barY, isActive, isHovered, isDraggedOrigin, draggable);
        }

        // Insertion indicator during drag
        if (dragActive && dragSourceIndex >= 0 && dragTargetIndex >= 0 && dragTargetIndex != dragSourceIndex) {
            int insertSlot = dragTargetIndex > dragSourceIndex ? dragTargetIndex + 1 : dragTargetIndex;
            int relSlot = insertSlot - trainBarScroll;
            if (relSlot >= 0 && relSlot <= visible) {
                int lineX = pillsStartX + relSlot * (TRAIN_PILL_W + TRAIN_PILL_GAP) - (TRAIN_PILL_GAP / 2) - 1;
                int indicatorCol = dragPreviewError == null ? 0xFF1EA84F : 0xFFE03131;
                gui.fill(lineX, barY - 2, lineX + 2, barY + TRAIN_PILL_H + 2, indicatorCol);
                gui.fill(lineX - 2, barY - 2, lineX + 4, barY - 1, indicatorCol);
                gui.fill(lineX - 2, barY + TRAIN_PILL_H + 1, lineX + 4, barY + TRAIN_PILL_H + 2, indicatorCol);
            }
        }
    }

    private void drawConsistPill(
            GuiGraphics gui, int idx, CarriageDraftState state,
            int pillX, int barY,
            boolean isActive, boolean isHovered, boolean isDraggedOrigin, boolean draggable) {
        if (isDraggedOrigin) {
            gui.fill(pillX + 1, barY + 1, pillX + TRAIN_PILL_W - 1, barY + TRAIN_PILL_H - 1, 0x558AA4C8);
            gui.renderOutline(pillX, barY, TRAIN_PILL_W, TRAIN_PILL_H, 0xAA5A79A4);
            return;
        }
        int pillState = isActive ? 2 : (isHovered ? 1 : 0);
        iTrainsAquaTheme.drawCompactPill(gui, pillX, barY, TRAIN_PILL_W, TRAIN_PILL_H, pillState);

        boolean faceRight = idx == carriageStates.length - 1 && idx > 0;
        if (state.flippedLocally) {
            faceRight = !faceRight;
        }
        if (state.role == iTrainsCarriage.Role.LOCOMOTIVE) {
            drawLocomotiveBadge(gui, faceRight ? pillX + TRAIN_PILL_W - 8 : pillX + 4, barY + 5);
        } else if (state.role == iTrainsCarriage.Role.HEAD) {
            drawHeadBadge(gui, faceRight ? pillX + TRAIN_PILL_W - 8 : pillX + 4, barY + 5, faceRight, isActive);
        } else if (draggable) {
            // Subtle metallic drag grip dots for regular coaches
            int gx = pillX + 4;
            int dotCol = isActive ? 0xBBFFFFFF : 0x8864748B;
            gui.fill(gx, barY + 4, gx + 1, barY + 5, dotCol);
            gui.fill(gx, barY + 7, gx + 1, barY + 8, dotCol);
            gui.fill(gx, barY + 10, gx + 1, barY + 11, dotCol);
        }

        Component label = Component.translatable("gui.hexie.itrains.car_tab", idx + 1);
        int textW = iTrainsAquaTheme.textWidth(font, label);
        int textX = pillX + (TRAIN_PILL_W - textW) / 2 + (state.role != iTrainsCarriage.Role.COACH && !faceRight ? 2 : 0);
        if (isActive) {
            iTrainsAquaTheme.drawText(gui, font, label, textX, barY + 2.5f, 0x550B2A5A);
            iTrainsAquaTheme.drawText(gui, font, label, textX, barY + 3.5f, 0xFFFFFFFF);
        } else {
            iTrainsAquaTheme.drawText(gui, font, label, textX, barY + 4.5f, 0x88FFFFFF);
            iTrainsAquaTheme.drawText(gui, font, label, textX, barY + 3.5f, iTrainsAquaTheme.TEXT_PRIMARY);
        }

        if (idx == clickedCarriageIndex) {
            gui.fill(pillX + TRAIN_PILL_W - 7, barY + 2, pillX + TRAIN_PILL_W - 4, barY + 5, 0xFF22B854);
        }
        if (state.isDirty()) {
            gui.fill(pillX + 3, barY + 2, pillX + 6, barY + 5, 0xFFE6991A);
        }
    }

    private void renderDragOverlay(GuiGraphics gui, int mouseX, int mouseY) {
        int ghostW = TRAIN_PILL_W;
        int ghostH = TRAIN_PILL_H;
        int gx = Mth.clamp(mouseX - ghostW / 2, leftPos + 4, leftPos + imageWidth - ghostW - 4);
        int gy = Mth.clamp(mouseY - ghostH / 2, topPos + HEADER_H - 2, topPos + HEADER_H + TRAIN_BAR_H + 6);
        boolean legal = dragPreviewError == null;
        int ring = dragTargetIndex == dragSourceIndex ? ACCENT_BLUE : (legal ? 0xFF1EA84F : 0xFFE03131);
        gui.pose().pushPose();
        gui.pose().translate(0, 0, 250);
        gui.fill(gx + 2, gy + 2, gx + ghostW + 2, gy + ghostH + 2, 0x44000000);
        iTrainsAquaTheme.drawCompactPill(gui, gx, gy, ghostW, ghostH, 2);
        gui.renderOutline(gx - 1, gy - 1, ghostW + 2, ghostH + 2, ring);
        Component label = Component.translatable("gui.hexie.itrains.car_tab", dragSourceIndex + 1);
        iTrainsAquaTheme.drawText(gui, font, label, gx + (ghostW - iTrainsAquaTheme.textWidth(font, label)) / 2f, gy + 3.5f, 0xFFFFFFFF);
        if (dragPreviewError != null) {
            var lines = font.split(dragPreviewError, 240);
            int maxLineW = 0;
            for (var line : lines) {
                maxLineW = Math.max(maxLineW, font.width(line));
            }
            int msgW = Math.min(250, maxLineW + 12);
            int msgH = lines.size() * 10 + 6;
            int mx = Mth.clamp(mouseX - msgW / 2, leftPos + 4, leftPos + imageWidth - msgW - 4);
            int my = gy + ghostH + 5;
            gui.fill(mx + 1, my + 1, mx + msgW + 2, my + msgH + 2, 0x33000000);
            gui.fill(mx, my, mx + msgW, my + msgH, 0xF8FFF5F5);
            gui.renderOutline(mx, my, msgW, msgH, ACCENT_RED);
            for (int i = 0; i < lines.size(); i++) {
                gui.drawString(font, lines.get(i), mx + 6, my + 3 + i * 10, 0xFF9E1C22, false);
            }
        }
        gui.pose().popPose();
    }

    private void renderTrainBarScrollbarBg(GuiGraphics gui) {
        int visible = trainBarVisiblePills();
        int maxScroll = Math.max(0, carriageStates.length - visible);
        if (maxScroll <= 0) return;
        int trackLeft = trainBarStripLeft() + TRAIN_ARROW_W + 2;
        int trackWidth = Math.max(24, trainBarStripWidth() - (TRAIN_ARROW_W + 2) * 2);
        int trackY = topPos + HEADER_H + TRAIN_BAR_H - 3;
        iTrainsAquaTheme.drawHorizontalScrollbar(
                gui, trackLeft, trackY, trackWidth,
                trainBarScroll, maxScroll, visible, carriageStates.length);
    }

    private void renderBogeyCardsBg(GuiGraphics gui) {
        int cx = leftPos + SIDEBAR_W + 8;
        int cy = topPos + topAreaH() + CONTENT_TOP_OFFSET;
        int cw = imageWidth - SIDEBAR_W - 14;

        gui.hLine(cx, cx + cw - 1, cy + 35, 0xFFC5CDD8);
        gui.hLine(cx, cx + cw - 1, cy + 36, 0xCCFFFFFF);

        List<BogeyEntryData> entries = bogey.entries();
        int maxCards = bogeyVisibleCards();
        int maxScroll = Math.max(0, entries.size() - maxCards);
        boolean hasScrollbar = maxScroll > 0;
        int cardW = cw - (hasScrollbar ? 8 : 0);
        int visibleEnd = Math.min(entries.size(), bogeyScroll + maxCards);

        for (int idx = bogeyScroll; idx < visibleEnd; idx++) {
            BogeyEntryData entry = entries.get(idx);
            int cardY = cy + BOGEY_LIST_OFFSET_Y + (idx - bogeyScroll) * (BOGEY_CARD_H + BOGEY_CARD_GAP);
            // Crisp Mac OS X Aqua light group card
            gui.fill(cx + 1, cardY + 1, cx + cardW + 1, cardY + BOGEY_CARD_H + 1, 0x22000000);
            gui.fill(cx, cardY, cx + cardW, cardY + BOGEY_CARD_H, 0xFFF9FBFE);
            gui.renderOutline(cx, cardY, cardW, BOGEY_CARD_H, 0xFFBAC3D0);
            int accent = entry.nearest() ? ACCENT_BLUE : 0xFF93A3B8;
            gui.fill(cx + 1, cardY + 1, cx + 3, cardY + BOGEY_CARD_H - 1, accent);
        }

        if (hasScrollbar) {
            int trackX = cx + cw - 6;
            int trackTop = cy + BOGEY_LIST_OFFSET_Y;
            int trackHeight = Math.max(24, maxCards * (BOGEY_CARD_H + BOGEY_CARD_GAP) - BOGEY_CARD_GAP);
            iTrainsAquaTheme.drawVerticalScrollbar(
                    gui, trackX, trackTop, trackHeight,
                    bogeyScroll, maxScroll, maxCards, entries.size());
        }
    }

    /** Live Chinese Railway carriage-type sign preview (matching CarriageMarkingLayout normal & mirrored). */
    private void renderCarriageTypePreview(GuiGraphics gui, int x, int y, int w, int h) {
        String chs = ctChs != null ? ctChs.getValue().trim() : carriageType.typeChs().trim();
        String py = ctPinyin != null ? ctPinyin.getValue().trim() : carriageType.typePinyin().trim();
        String abbr = ctAbbr != null ? ctAbbr.getValue().trim() : carriageType.typeAbbr().trim();
        String sub = ctSub != null ? ctSub.getValue().trim() : carriageType.subType().trim();
        String num = ctNum != null ? ctNum.getValue().trim() : carriageType.number().trim();
        int rgb = ctColor != null ? iTrainsPresets.parseColor(ctColor.getValue(), carriageType.color()) : carriageType.color();
        boolean mirrored = carriageType.applyMirror() && carriageType.mirror();

        boolean allEmpty = chs.isEmpty() && py.isEmpty() && abbr.isEmpty() && sub.isEmpty() && num.isEmpty();
        if (allEmpty) {
            chs = "硬座";
            py = "YING ZUO";
            abbr = "YZ";
            sub = "25G";
            num = "345678";
        }

        // Smart contrast backdrop: CR coach olive-slate for light/yellow ink, clean light coach panel for very dark ink
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        int luma = (r * 299 + g * 587 + b * 114) / 1000;
        boolean darkInk = !allEmpty && luma < 72;
        int bgTop = darkInk ? 0xFFF3F6FA : 0xFF21362D;
        int bgBot = darkInk ? 0xFFE3E8F0 : 0xFF172720;
        gui.fillGradient(x, y, x + w, y + h, bgTop, bgBot);
        gui.fill(x + 1, y + 1, x + w - 1, y + Math.max(2, h / 3), darkInk ? 0x44FFFFFF : 0x16FFFFFF);
        gui.renderOutline(x, y, w, h, 0xFF8C96A4);
        gui.hLine(x + 1, x + w - 2, y + h, 0xAAFFFFFF);

        int ink = allEmpty ? 0x88B8C8BE : (0xFF000000 | (rgb & 0xFFFFFF));

        // Base scales matching CarriageMarkingLayout proportions
        float chsScale = h >= 28 ? 1.00f : 0.88f;
        float pyScale = h >= 28 ? 0.56f : 0.48f;
        float codeScale = h >= 28 ? 1.50f : 1.28f;
        float subScale = h >= 28 ? 0.78f : 0.68f;

        float wChs = chs.isEmpty() ? 0f : iTrainsAquaTheme.textWidth(font, chs) * chsScale;
        float wPy = py.isEmpty() ? 0f : iTrainsAquaTheme.textWidth(font, py) * pyScale;
        float wName = Math.max(wChs, wPy);
        float wAbbr = abbr.isEmpty() ? 0f : iTrainsAquaTheme.textWidth(font, abbr) * codeScale;
        float wSub = sub.isEmpty() ? 0f : iTrainsAquaTheme.textWidth(font, sub) * subScale;
        float wNum = num.isEmpty() ? 0f : iTrainsAquaTheme.textWidth(font, num) * codeScale;

        float seriesGap = (wAbbr > 0 && wSub > 0) ? 1.5f : 0f;
        float typeW = wAbbr + seriesGap + wSub;
        float numGap = (typeW > 0 && wNum > 0) ? 7.0f : 0f;
        float codeW = typeW + numGap + wNum;
        float nameGap = (wName > 0 && codeW > 0) ? 8.0f : 0f;
        float totalW = wName + nameGap + codeW;

        float fit = totalW > (w - 14) ? (w - 14) / totalW : 1.0f;
        float drawW = totalW * fit;
        float baseX = x + (w - drawW) / 2f;
        float codeH = 8.0f * codeScale * fit;
        float baseY = y + (h - codeH) / 2f;

        float nameX = mirrored ? baseX + (codeW + nameGap) * fit : baseX;
        float codeX = mirrored ? baseX : baseX + (wName + nameGap) * fit;

        gui.enableScissor(x + 2, y + 1, x + w - 2, y + h - 1);
        // Name stack (Chinese + Pinyin centered together)
        if (wName > 0) {
            float chsH = chs.isEmpty() ? 0f : 8.0f * chsScale * fit;
            float pyH = py.isEmpty() ? 0f : 8.0f * pyScale * fit;
            float stackGap = (!chs.isEmpty() && !py.isEmpty()) ? 1.5f * fit : 0f;
            float stackH = chsH + stackGap + pyH;
            float ny = y + (h - stackH) / 2f;
            if (!chs.isEmpty()) {
                drawScaledText(gui, chs, nameX + (wName - wChs) * fit / 2f, ny, chsScale * fit, ink);
            }
            if (!py.isEmpty()) {
                drawScaledText(gui, py, nameX + (wName - wPy) * fit / 2f, ny + chsH + stackGap, pyScale * fit, ink);
            }
        }
        // Main code row (YZ + subscript 25G + number)
        if (!abbr.isEmpty()) {
            drawScaledText(gui, abbr, codeX, baseY, codeScale * fit, ink);
        }
        if (!sub.isEmpty()) {
            float subH = 8.0f * subScale * fit;
            drawScaledText(gui, sub, codeX + (wAbbr + seriesGap) * fit, baseY + codeH - subH, subScale * fit, ink);
        }
        if (!num.isEmpty()) {
            drawScaledText(gui, num, codeX + (typeW + numGap) * fit, baseY, codeScale * fit, ink);
        }
        gui.disableScissor();
    }

    /** Live Chinese Railway Lacquered Board (水牌) preview matching LacqueredBoardEntityRenderer. */
    private void renderLacqueredBoardPreview(GuiGraphics gui, int x, int y, int w, int h) {
        String leftChs = lbLeftChs != null ? lbLeftChs.getValue().trim() : lacqueredBoard.leftChs().trim();
        String rightChs = lbRightChs != null ? lbRightChs.getValue().trim() : lacqueredBoard.rightChs().trim();
        String leftPy = lbLeftPy != null ? lbLeftPy.getValue().trim() : lacqueredBoard.leftPinyin().trim();
        String rightPy = lbRightPy != null ? lbRightPy.getValue().trim() : lacqueredBoard.rightPinyin().trim();
        String typeStr = lbType != null ? lbType.getValue().trim() : lacqueredBoard.trainType().trim();
        String noStr = lbNo != null ? lbNo.getValue().trim() : lacqueredBoard.trainNo().trim();

        int beltRgb = lbBeltCol != null ? iTrainsPresets.parseColor(lbBeltCol.getValue(), lacqueredBoard.beltColor()) : lacqueredBoard.beltColor();
        int inkRgb = lbTextCol != null ? iTrainsPresets.parseColor(lbTextCol.getValue(), lacqueredBoard.textColor()) : lacqueredBoard.textColor();
        int pyRgb = lbPyCol != null ? iTrainsPresets.parseColor(lbPyCol.getValue(), lacqueredBoard.pinyinColor()) : lacqueredBoard.pinyinColor();

        boolean allEmpty = leftChs.isEmpty() && rightChs.isEmpty() && leftPy.isEmpty()
                && rightPy.isEmpty() && typeStr.isEmpty() && noStr.isEmpty();
        if (allEmpty) {
            leftChs = "北京";
            rightChs = "上海";
            leftPy = "BEIJING";
            rightPy = "SHANGHAI";
            typeStr = "特快";
            noStr = "T109/110";
        }

        // Outer Aqua recessed showcase matte
        gui.fillGradient(x, y, x + w, y + h, 0xFFD0D8E3, 0xFFC2CCD9);
        gui.renderOutline(x, y, w, h, 0xFF8C96A4);
        gui.hLine(x + 1, x + w - 2, y + h, 0xAAFFFFFF);

        // Authentic white enamel direction board (exact 1.0 : 0.17955 = 5.57 aspect ratio from LacqueredBoardEntityRenderer)
        int bh = Math.max(18, h - 4);
        int bw = Math.min(w - 8, Math.max(120, Math.round(bh * (1.0f / 0.17955f))));
        int bx = x + (w - bw) / 2;
        int by = y + (h - bh) / 2;

        gui.fill(bx + 1, by + 1, bx + bw + 1, by + bh + 1, 0x33000000);
        gui.fill(bx, by, bx + bw, by + bh, 0xFFFFFFFF);
        gui.renderOutline(bx, by, bw, bh, 0xFF7B8594);

        int beltCol = 0xFF000000 | (beltRgb & 0xFFFFFF);
        int inkCol = allEmpty ? 0x99687588 : (0xFF000000 | (inkRgb & 0xFFFFFF));
        int pyCol = allEmpty ? 0xCCFFFFFF : (0xFF000000 | (pyRgb & 0xFFFFFF));

        // Exact proportions from LacqueredBoardEntityRenderer:
        // Columns centered at 0.2075 & 0.7925, belt width 0.385, belt Y 0.66..0.90
        int beltY = by + Math.round(bh * 0.66f);
        int beltH = Math.max(4, Math.round(bh * 0.24f));
        int colW = Math.round(bw * 0.385f);
        int leftColX = bx + Math.round(bw * (0.2075f - 0.1925f));
        int rightColX = bx + Math.round(bw * (0.7925f - 0.1925f));
        float leftCenter = bx + bw * 0.2075f;
        float rightCenter = bx + bw * 0.7925f;
        float midCenter = bx + bw * 0.50f;

        gui.enableScissor(bx + 1, by + 1, bx + bw - 1, by + bh - 1);

        // Left & right colored bottom belts
        gui.fill(leftColX, beltY, leftColX + colW, beltY + beltH, beltCol);
        gui.fill(rightColX, beltY, rightColX + colW, beltY + beltH, beltCol);

        // Left & right Chinese station names (y = 0.13, height = 0.44, spread across 0.34 * bw)
        float stationY = by + bh * 0.13f;
        float stationTargetH = Math.max(6.0f, bh * 0.44f);
        drawBoardStation(gui, leftChs, leftCenter, stationY, bw * 0.34f, stationTargetH, inkCol);
        drawBoardStation(gui, rightChs, rightCenter, stationY, bw * 0.34f, stationTargetH, inkCol);

        // Left & right Pinyin inside colored belt (y = 0.705, height = 0.15)
        float pyScale = Math.min(0.68f, (bh * 0.19f) / 8.0f);
        float pyY = beltY + (beltH - 8f * pyScale) / 2f;
        drawFittedCenteredText(gui, leftPy, leftCenter, pyY, bw * 0.355f, pyScale, pyCol);
        drawFittedCenteredText(gui, rightPy, rightCenter, pyY, bw * 0.355f, pyScale, pyCol);

        // Center circular blue-gold-red CR wheat-wreath emblem (exact LacqueredBoardLogo texture, 0.1125 / 0.17955 = 62.7% height, y = 0.08)
        int logoSize = Math.max(10, Math.round(bh * 0.63f));
        int logoX = Math.round(midCenter - logoSize / 2f);
        int logoY = by + Math.max(1, Math.round(bh * 0.08f));
        RenderSystem.enableBlend();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        gui.blit(LACQUERED_LOGO_TEXTURE, logoX, logoY, 0f, 0f, logoSize, logoSize, logoSize, logoSize);
        RenderSystem.disableBlend();

        // Service type flanking top corners of the emblem (x = 0.415 / 0.585, y = 0.035, height = 0.16, width = 0.055)
        if (!typeStr.isEmpty()) {
            int[] cps = typeStr.codePoints().filter(c -> !Character.isWhitespace(c)).toArray();
            float svcScale = Math.min(0.68f, Math.max(0.45f, (bh * 0.21f) / 8.0f));
            float svcY = by + Math.max(1.0f, bh * 0.05f);
            float sideW = Math.max(7f, bw * 0.07f);
            if (cps.length == 1) {
                drawFittedCenteredText(gui, typeStr, bx + bw * 0.415f, svcY, sideW, svcScale, inkCol);
            } else if (cps.length > 1) {
                int split = (cps.length + 1) / 2;
                String sL = new String(cps, 0, split);
                String sR = new String(cps, split, cps.length - split);
                drawFittedCenteredText(gui, sL, bx + bw * 0.415f, svcY, sideW, svcScale, inkCol);
                drawFittedCenteredText(gui, sR, bx + bw * 0.585f, svcY, sideW, svcScale, inkCol);
            }
        }

        // Bottom-center Train Number (x = 0.50, y = 0.85, height = 0.10, width = 0.185)
        if (!noStr.isEmpty()) {
            float noScale = Math.min(0.64f, Math.max(0.42f, (bh * 0.18f) / 8.0f));
            float noY = by + bh - 8f * noScale - Math.max(0.5f, bh * 0.04f);
            drawFittedCenteredText(gui, noStr, midCenter, noY, bw * 0.19f, noScale, inkCol);
        }

        gui.disableScissor();
    }

    private void drawBoardStation(GuiGraphics gui, String name, float centerX, float y, float maxW, float targetH, int color) {
        if (name == null || name.isEmpty()) return;
        float baseScale = Math.min(1.18f, targetH / 8.0f);
        int[] cps = name.codePoints().toArray();
        boolean allHan = cps.length >= 2 && cps.length <= 4;
        if (allHan) {
            for (int cp : cps) {
                if (Character.UnicodeScript.of(cp) != Character.UnicodeScript.HAN) {
                    allHan = false;
                    break;
                }
            }
        }
        if (allHan) {
            float cell = maxW / cps.length;
            for (int i = 0; i < cps.length; i++) {
                String ch = new String(cps, i, 1);
                float cx = centerX - maxW / 2f + cell * (i + 0.5f);
                drawFittedCenteredText(gui, ch, cx, y, cell * 0.92f, baseScale, color);
            }
        } else {
            drawFittedCenteredText(gui, name, centerX, y, maxW, baseScale, color);
        }
    }

    private void drawFittedCenteredText(GuiGraphics gui, String text, float centerX, float y, float maxW, float scale, int color) {
        if (text == null || text.isEmpty() || maxW <= 2f) return;
        float naturalW = iTrainsAquaTheme.textWidth(font, text) * scale;
        float s = naturalW > maxW ? scale * (maxW / naturalW) : scale;
        float drawW = iTrainsAquaTheme.textWidth(font, text) * s;
        float yAdj = y + (8f * scale - 8f * s) / 2f;
        drawScaledText(gui, text, centerX - drawW / 2f, yAdj, s, color);
    }

    private void drawScaledText(GuiGraphics gui, String text, float x, float y, float scale, int color) {
        if (text == null || text.isEmpty()) return;
        gui.pose().pushPose();
        gui.pose().translate(x, y, 0.0f);
        gui.pose().scale(scale, scale, 1.0f);
        iTrainsAquaTheme.drawText(gui, font, text, 0, 0, color);
        gui.pose().popPose();
    }

    private void renderColorSwatches(GuiGraphics gui, int mouseX, int mouseY) {
        for (ColorSwatchSpot spot : colorSwatchSpots) {
            if (!spot.drawWell()) continue;
            boolean hovered = spot.contains(mouseX, mouseY);
            iTrainsAquaTheme.drawClickableSwatch(
                    gui, spot.x(), spot.y(), spot.w(), spot.h(),
                    spot.colorGetter().getAsInt(), hovered);
        }
    }

    /** Crisp 4x5 pixel flat-front locomotive glyph (amber-gold body + twin headlights). */
    private static void drawLocomotiveBadge(GuiGraphics gui, int x, int y) {
        gui.fill(x, y, x + 4, y + 5, 0xFFE39E25);
        gui.fill(x + 1, y + 1, x + 3, y + 2, 0xFF1C2C42);
        gui.fill(x, y + 3, x + 1, y + 4, 0xFFFFF5C2);
        gui.fill(x + 3, y + 3, x + 4, y + 4, 0xFFFFF5C2);
    }

    /** Crisp 4x5 pixel streamlined EMU/cab nose glyph pointing outward. */
    private static void drawHeadBadge(GuiGraphics gui, int x, int y, boolean faceRight, boolean onBlueBg) {
        int col = onBlueBg ? 0xFFEAF7FF : 0xFF1F74DB;
        int tip = onBlueBg ? 0xFFFFFFFF : 0xFF6BBFFF;
        if (faceRight) {
            gui.fill(x, y, x + 2, y + 5, col);
            gui.fill(x + 2, y + 1, x + 3, y + 4, col);
            gui.fill(x + 3, y + 2, x + 4, y + 3, tip);
        } else {
            gui.fill(x + 2, y, x + 4, y + 5, col);
            gui.fill(x + 1, y + 1, x + 2, y + 4, col);
            gui.fill(x, y + 2, x + 1, y + 3, tip);
        }
    }

    private void drawLbl(GuiGraphics gui, Component text, float x, float y, int color) {
        iTrainsAquaTheme.drawText(gui, font, text, x, y, color);
    }

    private void drawLbl(GuiGraphics gui, String text, float x, float y, int color) {
        iTrainsAquaTheme.drawText(gui, font, text, x, y, color);
    }

    @Override
    protected void renderLabels(GuiGraphics gui, int mouseX, int mouseY) {
        // Inside classic iTunes recessed LCD capsule: glossy Aqua icon + iTrains title + scan stats
        int lcdX = 22;
        int lcdRight = Math.max(lcdX + 80, (headerActionsLeftX > 0 ? headerActionsLeftX - leftPos : imageWidth - 120) - 6);
        int lcdTextMaxW = Math.max(36, lcdRight - lcdX - 27);
        iTrainsAquaTheme.drawAppIcon(gui, lcdX + 4, 5);
        drawLbl(gui, title, lcdX + 23, 4.5f, iTrainsAquaTheme.TEXT_LCD_TITLE);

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
        String clippedBadge = iTrainsAquaTheme.trimText(font, modeBadge.getString(), lcdTextMaxW);
        drawLbl(gui, clippedBadge, lcdX + 23, 13.5f, iTrainsAquaTheme.TEXT_LCD_SUB);

        // Train consist bar label
        if (hasTrainBar()) {
            Component consistLbl = Component.translatable("gui.hexie.itrains.consist_label");
            drawLbl(gui, consistLbl, 8, HEADER_H + 8, 0x99FFFFFF);
            drawLbl(gui, consistLbl, 8, HEADER_H + 7, iTrainsAquaTheme.TEXT_PRIMARY);
        }

        // Left sidebar top header: "可修改项" (classic Mac OS X Finder / iTunes Source List header)
        int topH = topAreaH();
        Component sidebarHeader = Component.translatable("gui.hexie.itrains.sidebar_header");
        drawLbl(gui, sidebarHeader, 8, topH + 5, 0xCCFFFFFF);
        drawLbl(gui, sidebarHeader, 8, topH + 4, 0xFF425066);

        // Active category title bar inside content pane
        int cx = SIDEBAR_W + 8;
        int cy = topH + 4;
        int cw = imageWidth - SIDEBAR_W - 14;
        int half = (cw - 6) / 2;
        if (activeCategory == null) {
            gui.drawWordWrap(font, Component.translatable("gui.hexie.itrains.no_targets"), cx, cy + 12, cw, 0x9A6318);
            renderFooterStatus(gui);
            return;
        }
        int hits = currentSummary.countFor(activeCategory);
        Component catHeader = Component.translatable(categoryKey(activeCategory))
                .append(Component.literal(" · "))
                .append(Component.translatable("gui.hexie.itrains.hits", hits));
        drawLbl(gui, catHeader, cx, cy, hits > 0 ? iTrainsAquaTheme.TEXT_HEADER_NAVY : 0x9A6318);

        int fy = topH + CONTENT_TOP_OFFSET;
        int labelCol = iTrainsAquaTheme.TEXT_PRIMARY;
        int hintCol = iTrainsAquaTheme.TEXT_SECONDARY;
        boolean compact = isCompactContent();
        switch (activeCategory) {
            case CARRIAGE_TYPE -> {
                int y0 = fy + carriageTypePreviewH() + 4;
                int row2Lbl = y0 + (compact ? 25 : 27);
                int row4Lbl = y0 + (compact ? 68 : 73);
                drawLbl(gui, Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_chs"), cx, y0, labelCol);
                drawLbl(gui, Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_chs_py"), cx + half + 6, y0, labelCol);
                drawLbl(gui, Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_abbr"), cx, row2Lbl, labelCol);
                drawLbl(gui, Component.translatable("container.hexie.carriage_type_sign_edit_menu.sub_type"), cx + half / 2 + 4, row2Lbl, labelCol);
                drawLbl(gui, Component.translatable("container.hexie.carriage_type_sign_edit_menu.no"), cx + half + 6, row2Lbl, labelCol);
                drawLbl(gui, Component.translatable("gui.hexie.itrains.color_label"), cx, row4Lbl, labelCol);
            }
            case LACQUERED_BOARD -> {
                int y0 = fy + lacqueredBoardPreviewH() + (compact ? 2 : 3);
                int rowStride = compact ? 22 : 25;
                int y1 = y0;
                int y2 = y1 + rowStride;
                int y3 = y2 + rowStride;
                int colLblY = y3 + rowStride;
                drawLbl(gui, Component.translatable("container.hexie.laquered_board_edit_menu.terminal_chs_l"), cx, y1, labelCol);
                drawLbl(gui, Component.translatable("container.hexie.laquered_board_edit_menu.terminal_chs_r"), cx + half + 6, y1, labelCol);
                drawLbl(gui, Component.translatable("container.hexie.laquered_board_edit_menu.terminal_pinyin_l"), cx, y2, labelCol);
                drawLbl(gui, Component.translatable("container.hexie.laquered_board_edit_menu.terminal_pinyin_r"), cx + half + 6, y2, labelCol);
                drawLbl(gui, Component.translatable("container.hexie.laquered_board_edit_menu.train_type"), cx, y3, labelCol);
                drawLbl(gui, Component.translatable("container.hexie.laquered_board_edit_menu.no"), cx + half + 6, y3, labelCol);
                int third = (cw - 12) / 3;
                drawLbl(gui, Component.translatable("gui.hexie.itrains.belt_color"), cx, colLblY, labelCol);
                drawLbl(gui, Component.translatable("gui.hexie.itrains.text_color"), cx + third + 6, colLblY, labelCol);
                drawLbl(gui, Component.translatable("gui.hexie.itrains.pinyin_color"), cx + (third + 6) * 2, colLblY, labelCol);
            }
            case CARRIAGE_NO -> {
                drawLbl(gui, Component.translatable("gui.hexie.itrains.carriage_no_label"), cx, fy + 2, labelCol);
                drawLbl(gui, Component.translatable("gui.hexie.itrains.color_label"), cx, fy + 36, labelCol);
            }
            case TRAIN_SPEED -> {
                drawLbl(gui, Component.translatable("gui.hexie.itrains.speed_label"), cx, fy, labelCol);
                drawLbl(gui, Component.translatable("gui.hexie.itrains.color_label"), cx, fy + (compact ? 45 : 50), labelCol);
                drawLbl(gui, "X / Y", cx, fy + (compact ? 112 : 129), hintCol);
            }
            case MODERN_MARKING -> {
                if (modernMarking.type25zMode()) {
                    drawLbl(gui, Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_chs"), cx, fy + 20, labelCol);
                    drawLbl(gui, Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_chs_py"), cx + half + 6, fy + 20, labelCol);
                    drawLbl(gui, Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_abbr"), cx, fy + 48, labelCol);
                    drawLbl(gui, Component.translatable("container.hexie.carriage_type_sign_edit_menu.sub_type"), cx + half / 2 + 4, fy + 48, labelCol);
                    drawLbl(gui, Component.translatable("container.hexie.carriage_type_sign_edit_menu.no"), cx + half + 6, fy + 48, labelCol);
                    drawLbl(gui, Component.translatable("gui.hexie.itrains.color_label"), cx, fy + 78, labelCol);
                } else {
                    drawLbl(gui, Component.translatable("gui.hexie.carriage_marking.number"), cx, fy + 18, labelCol);
                    drawLbl(gui, Component.translatable("gui.hexie.carriage_marking.chinese"), cx, fy + 46, labelCol);
                    drawLbl(gui, Component.translatable("gui.hexie.carriage_marking.english"), cx + half + 6, fy + 46, labelCol);
                    drawLbl(gui, Component.translatable("gui.hexie.itrains.color_label"), cx, fy + 78, labelCol);
                }
            }
            case PANEL_TEXT -> {
                drawLbl(gui, Component.translatable("item.hexie.panel_text"), cx, fy + 2, labelCol);
                drawLbl(gui, Component.translatable("gui.hexie.panel_text.size"), cx, fy + 36, labelCol);
                drawLbl(gui, Component.translatable("gui.hexie.panel_text.spacing"), cx + 128, fy + 36, labelCol);
                drawLbl(gui, Component.translatable("gui.hexie.panel_text.font"), cx, fy + 70, labelCol);
                drawLbl(gui, Component.translatable("gui.hexie.itrains.panel_text_hint"), cx, fy + 106, hintCol);
            }
            case ELECTRONIC_NUMBER -> {
                drawLbl(gui, Component.translatable("gui.hexie.carriage_number.title"), cx, fy + 2, labelCol);
                drawLbl(gui, Component.translatable("gui.hexie.itrains.electronic_hint"), cx, fy + 40, hintCol);
            }
            case HEAD_NUMBER -> {
                if (currentSummary.ss7dHeadCount() > 0) {
                    int ss7dY = currentSummary.crh2HeadCount() > 0 ? fy + 30 : fy;
                    drawLbl(gui, Component.translatable("gui.hexie.ss7d_bureau"), cx, ss7dY + 22, labelCol);
                    drawLbl(gui, Component.translatable("gui.hexie.ss7d_depot"), cx + half + 6, ss7dY + 22, labelCol);
                }
            }
            case ENDFACE_25G -> {
                if (endFaceSubTab == 0) {
                    int lbl1 = fy + (compact ? 17 : 20);
                    int stride = compact ? 24 : 27;
                    drawLbl(gui, Component.translatable("gui.hexie.carriage25g_endface.depot"), cx, lbl1, labelCol);
                    drawLbl(gui, Component.translatable("gui.hexie.carriage25g_endface.capacity"), cx + half + 6, lbl1, labelCol);
                    drawLbl(gui, Component.translatable("gui.hexie.carriage25g_endface.tare"), cx, lbl1 + stride, labelCol);
                    drawLbl(gui, Component.translatable("gui.hexie.carriage25g_endface.load"), cx + half + 6, lbl1 + stride, labelCol);
                    drawLbl(gui, Component.translatable("gui.hexie.carriage25g_endface.total_length"), cx, lbl1 + stride * 2, labelCol);
                    drawLbl(gui, Component.translatable("gui.hexie.carriage25g_endface.conv_length"), cx + half + 6, lbl1 + stride * 2, labelCol);

                    int endCount = visibleEndFace25gCount();
                    int gap = 6;
                    int endBoxW = endCount == 1 ? half : Math.max(36, (cw - gap * (endCount - 1)) / endCount);
                    for (int i = 0; i < endCount; i++) {
                        Component endLabel = endCount == 1
                                ? Component.translatable("gui.hexie.carriage25g_endface.end_number")
                                : Component.translatable("gui.hexie.itrains.endface_25g_end_n", i + 1);
                        drawLbl(gui, endLabel, cx + i * (endBoxW + gap), lbl1 + stride * 3, labelCol);
                    }
                    drawLbl(gui, Component.translatable("gui.hexie.carriage25g_endface.emblem_color"),
                            cx, lbl1 + stride * 4 + (compact ? 1 : 2), labelCol);
                } else {
                    int dateW = Math.max(70, (cw - 28) * 3 / 5);
                    int hdrY = fy + (compact ? 18 : 23);
                    int startY = fy + (compact ? 30 : 38);
                    int stride = compact ? 19 : 21;
                    drawLbl(gui, Component.translatable("gui.hexie.carriage25g_endface.repair_date"), cx + 22, hdrY, hintCol);
                    drawLbl(gui, Component.translatable("gui.hexie.carriage25g_endface.repair_unit"), cx + 28 + dateW, hdrY, hintCol);
                    for (int i = 0; i < EndFace25gData.REPAIR_ROWS; i++) {
                        drawLbl(gui, ENDFACE_25G_REPAIR_ROWS[i], cx + 2, startY + i * stride, 0xFFB82925);
                    }
                    drawLbl(gui, Component.translatable("gui.hexie.carriage25g_endface.empty_hint"),
                            cx, fy + (compact ? 124 : 144), hintCol);
                }
            }
            case APPEARANCE -> {
                int rowY = fy;
                if (currentSummary.mid25zCount() > 0) {
                    drawLbl(gui, Component.translatable("gui.hexie.itrains.appearance_25z_mid"), cx, rowY + 2, labelCol);
                    rowY += 36;
                }
                if (currentSummary.window25zCount() > 0) {
                    drawLbl(gui, Component.translatable("gui.hexie.itrains.appearance_25z_win"), cx, rowY + 2, labelCol);
                    rowY += 36;
                }
                if (currentSummary.ss7dCarportCount() > 0) {
                    drawLbl(gui, Component.translatable("gui.hexie.itrains.appearance_ss7d"), cx, rowY + 2, labelCol);
                }
            }
            case BOGEY -> {
                drawLbl(gui, Component.translatable("gui.hexie.itrains.bogey_height_label"), cx, fy + 1, labelCol);

                List<BogeyEntryData> entries = bogey.entries();
                int count = entries.size();
                int maxCards = bogeyVisibleCards();
                int maxScroll = Math.max(0, count - maxCards);
                Component listHeader = count <= 1
                        ? Component.translatable("gui.hexie.itrains.bogey_list_single")
                        : Component.translatable(maxScroll > 0
                                ? "gui.hexie.itrains.bogey_list_multi_scroll"
                                : "gui.hexie.itrains.bogey_list_multi", count);
                drawLbl(gui, listHeader, cx, fy + 40, iTrainsAquaTheme.TEXT_HEADER_NAVY);

                int visibleEnd = Math.min(count, bogeyScroll + maxCards);
                for (int idx = bogeyScroll; idx < visibleEnd; idx++) {
                    BogeyEntryData entry = entries.get(idx);
                    int cardY = fy + BOGEY_LIST_OFFSET_Y + (idx - bogeyScroll) * (BOGEY_CARD_H + BOGEY_CARD_GAP);
                    drawLbl(gui, bogeyCardTitle(idx, count, entry), cx + 6, cardY + 6,
                            entry.nearest() ? iTrainsAquaTheme.TEXT_HEADER_NAVY : labelCol);
                    drawLbl(gui, Component.translatable("gui.hexie.itrains.bogey_offset_label"),
                            cx + 6, cardY + 21, hintCol);
                }
            }
        }

        // Footer selected count or transient apply feedback
        renderFooterStatus(gui);
    }

    private void renderFooterStatus(GuiGraphics gui) {
        int maxTextW = Math.max(40, imageWidth - 54 - 92 - 16 - 128);
        int footTextY = imageHeight - FOOTER_H + 8;
        if (dragActive && dragPreviewError != null) {
            String clipped = iTrainsAquaTheme.trimText(font, dragPreviewError.getString(), maxTextW);
            drawLbl(gui, clipped, 128, footTextY, ACCENT_RED);
            return;
        }
        if (statusFeedback != null && System.currentTimeMillis() < statusFeedbackUntilMs) {
            String clipped = iTrainsAquaTheme.trimText(font, statusFeedback.getString(), maxTextW);
            drawLbl(gui, clipped, 128, footTextY, statusFeedbackColor);
            return;
        }
        int selectedCount = Integer.bitCount(applyMask & visibleCategoryMask);
        Component sel = Component.translatable("gui.hexie.itrains.selected_count", selectedCount);
        drawLbl(gui, sel, 128, footTextY + 1, 0x88FFFFFF);
        drawLbl(gui, sel, 128, footTextY, iTrainsAquaTheme.TEXT_PRIMARY);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static String categoryKey(iTrainsCategory category) {
        return switch (category) {
            case CARRIAGE_TYPE -> "gui.hexie.itrains.cat.carriage_type";
            case LACQUERED_BOARD -> "gui.hexie.itrains.cat.lacquered_board";
            case CARRIAGE_NO -> "gui.hexie.itrains.cat.carriage_no";
            case TRAIN_SPEED -> "gui.hexie.itrains.cat.train_speed";
            case MODERN_MARKING -> "gui.hexie.itrains.cat.modern_marking";
            case PANEL_TEXT -> "gui.hexie.itrains.cat.panel_text";
            case ELECTRONIC_NUMBER -> "gui.hexie.itrains.cat.electronic_number";
            case HEAD_NUMBER -> "gui.hexie.itrains.cat.head_number";
            case ENDFACE_25G -> "gui.hexie.itrains.cat.endface_25g";
            case APPEARANCE -> "gui.hexie.itrains.cat.appearance";
            case BOGEY -> "gui.hexie.itrains.cat.bogey";
        };
    }

    private static int parseIntSafe(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static float parseFloatSafe(String raw, float fallback) {
        try {
            float v = Float.parseFloat(raw.trim());
            return Float.isFinite(v) ? v : fallback;
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static double parseDoubleSafe(String raw, double fallback) {
        try {
            double v = Double.parseDouble(raw.trim());
            return Double.isFinite(v) ? v : fallback;
        } catch (Exception ignored) {
            return fallback;
        }
    }
}
