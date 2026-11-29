package willow.train.hexie.ui.screens.board;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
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
import willow.train.hexie.core.board.CarriageBoardAction;
import willow.train.hexie.core.board.CarriageBoardCarriage;
import willow.train.hexie.core.board.CarriageBoardCategory;
import willow.train.hexie.core.board.CarriageBoardData;
import willow.train.hexie.core.board.CarriageBoardData.AppearanceData;
import willow.train.hexie.core.board.CarriageBoardData.BogeyData;
import willow.train.hexie.core.board.CarriageBoardData.BogeyEntryData;
import willow.train.hexie.core.board.CarriageBoardData.CarriageNoData;
import willow.train.hexie.core.board.CarriageBoardData.CarriageTypeData;
import willow.train.hexie.core.board.CarriageBoardData.ElectronicNumberData;
import willow.train.hexie.core.board.CarriageBoardData.EndFace25gData;
import willow.train.hexie.core.board.CarriageBoardData.HeadNumberData;
import willow.train.hexie.core.board.CarriageBoardData.LacqueredBoardData;
import willow.train.hexie.core.board.CarriageBoardData.ModernMarkingData;
import willow.train.hexie.core.board.CarriageBoardData.PanelTextData;
import willow.train.hexie.core.board.CarriageBoardData.TrainSpeedData;
import willow.train.hexie.core.board.CarriageBoardPresets;
import willow.train.hexie.core.board.CarriageBoardSummary;
import willow.train.hexie.ui.menu.CarriageBoardMenu;
import willow.train.hexie.ui.screens.base.TextInputScreen;

/**
 * Unified single-carriage editor screen for the handheld Carriage Management Board (车厢管理板).
 * Left sidebar lists all 9 categories with live hit counts and per-category apply checkboxes;
 * right panel presents the full form for the active category (text, colors, random serial,
 * layout flags, and brush-toggleable appearance variants).
 */
public final class CarriageBoardScreen extends TextInputScreen<CarriageBoardMenu> {
    private static final int SIDEBAR_W = 124;
    private static final int HEADER_H = 26;
    private static final int TRAIN_BAR_H = 22;
    private static final int TRAIN_PILL_W = 40;
    private static final int TRAIN_PILL_H = 16;
    private static final int TRAIN_PILL_GAP = 3;
    private static final int TRAIN_ARROW_W = 14;
    private static final int FOOTER_H = 28;
    private static final int ROW_H = 20;
    private static final int BOGEY_LIST_OFFSET_Y = 52;
    private static final int BOGEY_CARD_H = 54;
    private static final int BOGEY_CARD_GAP = 4;
    private static final int BG_MAIN = 0xEB181D26;
    private static final int BG_HEADER = 0xF0222A38;
    private static final int BG_TRAIN_BAR = 0xE81A2230;
    private static final int BG_SIDEBAR = 0xD8141820;
    private static final int BORDER_OUTER = 0xFF5A687D;
    private static final int BORDER_INNER = 0xFF333D4D;
    private static final ResourceLocation EMBLEM_25G_TEXTURE =
            HexieConstants.asResource("textures/block/carriage25/25g/endface/railway_emblem.png");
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
        final CarriageBoardCarriage.Role role;
        final CarriageBoardSummary summary;
        final List<CarriageBoardCategory> visibleCategories;
        final int visibleCategoryMask;
        int applyMask;
        @Nullable CarriageBoardCategory activeCategory;
        int sidebarScroll;
        int bogeyScroll;
        CarriageBoardData data;
        CarriageBoardData appliedSnapshot;

        CarriageDraftState(CarriageBoardCarriage carriage) {
            this.role = carriage.role();
            this.summary = carriage.summary();
            this.visibleCategories = computeVisibleCategories(this.summary);
            int mask = 0;
            for (CarriageBoardCategory cat : this.visibleCategories) {
                mask |= cat.bit();
            }
            this.visibleCategoryMask = mask;
            this.applyMask = this.summary.defaultApplyMask() & this.visibleCategoryMask;
            this.activeCategory = this.visibleCategories.isEmpty() ? null : this.visibleCategories.getFirst();
            this.data = carriage.initialData().sanitized();
            this.appliedSnapshot = this.data;
        }

        boolean isDirty() {
            return !data.equals(appliedSnapshot);
        }
    }

    private final Random random = new Random();
    private final CarriageDraftState[] carriageStates;
    private int activeCarriageIndex;
    private int trainBarScroll = 0;
    private CarriageBoardSummary currentSummary;
    private List<CarriageBoardCategory> visibleCategories;
    private int visibleCategoryMask;
    private @Nullable CarriageBoardCategory activeCategory;
    private int sidebarScroll = 0;
    private int bogeyScroll = 0;
    private int applyMask;
    private @Nullable CarriageBoardData cachedTemplate;
    private @Nullable Component statusFeedback;
    private long statusFeedbackUntilMs = 0L;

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
    private @Nullable Button bogeyCheckBtn;
    private @Nullable Button applyBtn;

    public CarriageBoardScreen(CarriageBoardMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = 424;
        this.imageHeight = menu.isAssembledTrain() ? 250 + TRAIN_BAR_H : 250;
        this.carriageStates = new CarriageDraftState[menu.carriages.size()];
        for (int i = 0; i < menu.carriages.size(); i++) {
            this.carriageStates[i] = new CarriageDraftState(menu.carriages.get(i));
        }
        this.activeCarriageIndex = Math.max(0, Math.min(this.carriageStates.length - 1, menu.initialCarriageIndex));
        this.cachedTemplate = menu.templateData;
        loadCarriageState(this.activeCarriageIndex);
    }

    private boolean hasTrainBar() {
        return menu.isAssembledTrain();
    }

    private int topAreaH() {
        return HEADER_H + (hasTrainBar() ? TRAIN_BAR_H : 0);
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

    private static List<CarriageBoardCategory> computeVisibleCategories(CarriageBoardSummary summary) {
        List<CarriageBoardCategory> list = new ArrayList<>();
        for (CarriageBoardCategory cat : CarriageBoardCategory.values()) {
            if (summary.countFor(cat) > 0) {
                list.add(cat);
            }
        }
        return List.copyOf(list);
    }

    private void loadFromData(CarriageBoardData data, boolean preserveCurrentBogeySlots) {
        CarriageBoardData clean = data == null ? CarriageBoardData.DEFAULT : data.sanitized();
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

    private CarriageBoardData buildData() {
        flushActiveTab();
        return new CarriageBoardData(
                carriageType, lacqueredBoard, carriageNo, trainSpeed,
                modernMarking, panelText, electronicNumber, headNumber, endFace25g, appearance, bogey).sanitized();
    }

    @Override
    protected void init() {
        int preferredH = hasTrainBar() ? 250 + TRAIN_BAR_H : 250;
        this.imageWidth = Math.min(424, Math.max(320, this.width - 12));
        this.imageHeight = Math.min(preferredH, Math.max(220, this.height - 12));
        super.init();
        ensureActiveCarriageVisible();
        rebuildAllWidgets();
    }

    private void rebuildAllWidgets() {
        clearWidgets();
        clearActiveWidgetRefs();

        // Header template actions (top-right)
        int btnY = topPos + 4;
        int loadW = 58;
        int saveW = 58;
        Button loadBtn = Button.builder(Component.translatable("gui.hexie.carriage_board.load_template"), b -> {
            if (cachedTemplate != null) {
                loadFromData(cachedTemplate, true);
                carriageStates[activeCarriageIndex].data = buildData();
                rebuildAllWidgets();
            }
        }).bounds(leftPos + imageWidth - loadW - 6, btnY, loadW, 18).build();
        loadBtn.active = cachedTemplate != null;
        addRenderableWidget(loadBtn);

        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.carriage_board.save_template"), b -> {
            CarriageBoardData snapshot = buildData();
            carriageStates[activeCarriageIndex].data = snapshot;
            this.cachedTemplate = snapshot;
            HexieBridges.sync().sendCarriageBoardUpdate(
                    menu.containerId, activeCarriageIndex, CarriageBoardAction.SAVE_TEMPLATE, snapshot, applyMask);
            rebuildAllWidgets();
        }).bounds(leftPos + imageWidth - loadW - saveW - 10, btnY, saveW, 18).build());

        // Train consist selector top bar (assembled trains only)
        if (hasTrainBar()) {
            buildTrainConsistBar();
        }

        // Left sidebar: only display categories with hit count > 0, with scroll window + scrollbar indicator
        int topH = topAreaH();
        int sideX = leftPos + 5;
        int sideY = topPos + topH + 5;
        int maxRows = sidebarVisibleRows();
        int maxScroll = Math.max(0, visibleCategories.size() - maxRows);
        sidebarScroll = Mth.clamp(sidebarScroll, 0, maxScroll);
        boolean hasScrollbar = maxScroll > 0;
        int tabWidth = SIDEBAR_W - 22 - (hasScrollbar ? 5 : 0);
        int visibleEnd = Math.min(visibleCategories.size(), sidebarScroll + maxRows);
        for (int idx = sidebarScroll; idx < visibleEnd; idx++) {
            CarriageBoardCategory cat = visibleCategories.get(idx);
            int rowY = sideY + (idx - sidebarScroll) * (ROW_H + 1);
            boolean checked = cat.inMask(applyMask);
            int hits = currentSummary.countFor(cat);
            Button checkBtn = Button.builder(Component.literal(checked ? "✓" : " "), b -> {
                flushActiveTab();
                applyMask ^= cat.bit();
                rebuildAllWidgets();
            }).bounds(sideX, rowY, 16, ROW_H - 1).build();
            if (cat == CarriageBoardCategory.BOGEY) {
                bogeyCheckBtn = checkBtn;
            }
            addRenderableWidget(checkBtn);

            Component tabLabel = Component.translatable(categoryKey(cat))
                    .append(Component.literal(" (" + hits + ")"));
            Button tabBtn = Button.builder(tabLabel, b -> {
                if (activeCategory != cat) {
                    flushActiveTab();
                    activeCategory = cat;
                    ensureActiveCategoryVisible();
                    rebuildAllWidgets();
                }
            }).bounds(sideX + 18, rowY, tabWidth, ROW_H - 1).build();
            addRenderableWidget(tabBtn);
        }

        // Right content pane
        if (activeCategory != null) {
            int cx = leftPos + SIDEBAR_W + 8;
            int cy = topPos + topH + 22;
            int cw = imageWidth - SIDEBAR_W - 14;
            buildCategoryWidgets(cx, cy, cw);
        }

        // Footer buttons
        int footY = topPos + imageHeight - FOOTER_H + 5;
        Button selectHitsBtn = Button.builder(Component.translatable("gui.hexie.carriage_board.select_hits"), b -> {
            flushActiveTab();
            applyMask = currentSummary.defaultApplyMask() & visibleCategoryMask;
            rebuildAllWidgets();
        }).bounds(leftPos + 6, footY, 64, 18).build();
        selectHitsBtn.active = !visibleCategories.isEmpty();
        addRenderableWidget(selectHitsBtn);

        Button selectNoneBtn = Button.builder(Component.translatable("gui.hexie.carriage_board.select_none"), b -> {
            flushActiveTab();
            applyMask = 0;
            rebuildAllWidgets();
        }).bounds(leftPos + 74, footY, 48, 18).build();
        selectNoneBtn.active = !visibleCategories.isEmpty();
        addRenderableWidget(selectNoneBtn);

        boolean multiCarTrain = carriageStates.length > 1;
        int cancelW = 54;
        int applyW = 92;
        addRenderableWidget(Button.builder(
                Component.translatable(multiCarTrain
                        ? "gui.hexie.carriage_board.close"
                        : "container.hexie.carriage_type_sign_edit_menu.cancel"),
                b -> onClose()).bounds(leftPos + imageWidth - cancelW - 6, footY, cancelW, 18).build());

        Button applyButton = Button.builder(Component.translatable("gui.hexie.carriage_board.apply"), b -> {
            CarriageBoardData payload = buildData();
            CarriageDraftState active = carriageStates[activeCarriageIndex];
            active.data = payload;
            active.appliedSnapshot = payload;
            active.applyMask = applyMask;
            HexieBridges.sync().sendCarriageBoardUpdate(
                    menu.containerId, activeCarriageIndex, CarriageBoardAction.APPLY,
                    payload, applyMask & visibleCategoryMask);
            if (multiCarTrain) {
                statusFeedback = Component.translatable("gui.hexie.carriage_board.applied_toast", activeCarriageIndex + 1);
                statusFeedbackUntilMs = System.currentTimeMillis() + 2500L;
                rebuildAllWidgets();
            } else {
                onClose();
            }
        }).bounds(leftPos + imageWidth - cancelW - applyW - 10, footY, applyW, 18).build();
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

    private void buildTrainConsistBar() {
        int barY = topPos + HEADER_H + 3;
        int stripLeft = trainBarStripLeft();
        int stripW = trainBarStripWidth();
        int count = carriageStates.length;
        boolean needsScroll = trainBarNeedsScroll();
        int visible = trainBarVisiblePills();
        int maxScroll = Math.max(0, count - visible);
        trainBarScroll = Mth.clamp(trainBarScroll, 0, maxScroll);

        int pillsStartX = stripLeft;
        if (needsScroll) {
            Button prevBtn = Button.builder(Component.literal("<"), b -> {
                if (trainBarScroll > 0) {
                    saveCurrentCarriageState();
                    trainBarScroll--;
                    rebuildAllWidgets();
                }
            }).bounds(stripLeft, barY, TRAIN_ARROW_W, TRAIN_PILL_H).build();
            prevBtn.active = trainBarScroll > 0;
            addRenderableWidget(prevBtn);

            Button nextBtn = Button.builder(Component.literal(">"), b -> {
                if (trainBarScroll < maxScroll) {
                    saveCurrentCarriageState();
                    trainBarScroll++;
                    rebuildAllWidgets();
                }
            }).bounds(stripLeft + stripW - TRAIN_ARROW_W, barY, TRAIN_ARROW_W, TRAIN_PILL_H).build();
            nextBtn.active = trainBarScroll < maxScroll;
            addRenderableWidget(nextBtn);

            pillsStartX = stripLeft + TRAIN_ARROW_W + 2;
        }

        int visibleEnd = Math.min(count, trainBarScroll + visible);
        for (int idx = trainBarScroll; idx < visibleEnd; idx++) {
            final int carIdx = idx;
            int pillX = pillsStartX + (carIdx - trainBarScroll) * (TRAIN_PILL_W + TRAIN_PILL_GAP);
            Component label = Component.translatable("gui.hexie.carriage_board.car_tab", carIdx + 1);
            Button pill = Button.builder(label, b -> switchCarriage(carIdx))
                    .bounds(pillX, barY, TRAIN_PILL_W, TRAIN_PILL_H)
                    .tooltip(Tooltip.create(buildCarriageTooltip(carIdx)))
                    .build();
            addRenderableWidget(pill);
        }
    }

    private Component buildCarriageTooltip(int carIdx) {
        CarriageDraftState state = carriageStates[carIdx];
        var tip = Component.translatable("gui.hexie.carriage_board.car_tooltip_title", carIdx + 1);
        if (state.role == CarriageBoardCarriage.Role.LOCOMOTIVE) {
            tip = tip.append(Component.literal(" · "))
                    .append(Component.translatable("gui.hexie.carriage_board.role.locomotive"));
        } else if (state.role == CarriageBoardCarriage.Role.HEAD) {
            tip = tip.append(Component.literal(" · "))
                    .append(Component.translatable("gui.hexie.carriage_board.role.head"));
        }
        if (carIdx == menu.initialCarriageIndex) {
            tip = tip.append(Component.literal(" "))
                    .append(Component.translatable("gui.hexie.carriage_board.car_tooltip_clicked"));
        }
        String extraId = summarizeCarriageIdentity(state);
        if (!extraId.isEmpty()) {
            tip = tip.append(Component.literal("\n" + extraId));
        }
        tip = tip.append(Component.literal("\n"))
                .append(Component.translatable("gui.hexie.carriage_board.car_tooltip_stats",
                        state.summary.scannedBlocks(), state.summary.totalEditableTargets()));
        if (state.isDirty()) {
            tip = tip.append(Component.literal("\n"))
                    .append(Component.translatable("gui.hexie.carriage_board.car_tooltip_dirty"));
        }
        return tip;
    }

    private static String summarizeCarriageIdentity(CarriageDraftState state) {
        CarriageBoardData d = state.data;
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
        applyMask |= CarriageBoardCategory.BOGEY.bit();
        if (bogeyCheckBtn != null) {
            bogeyCheckBtn.setMessage(Component.literal("✓"));
        }
        if (applyBtn != null) {
            applyBtn.active = !visibleCategories.isEmpty() && (applyMask & visibleCategoryMask) != 0;
        }
    }

    private int bogeyVisibleCards() {
        int listTop = topPos + topAreaH() + 22 + BOGEY_LIST_OFFSET_Y;
        int listBottom = topPos + imageHeight - FOOTER_H - 4;
        int available = Math.max(BOGEY_CARD_H, listBottom - listTop);
        return Math.max(1, (available + BOGEY_CARD_GAP) / (BOGEY_CARD_H + BOGEY_CARD_GAP));
    }

    private int sidebarVisibleRows() {
        int available = imageHeight - topAreaH() - FOOTER_H - 8;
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
        if (activeCategory == CarriageBoardCategory.BOGEY && scrollY != 0.0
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
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        // AbstractContainerScreen.mouseDragged handles slot dragging and skips ContainerEventHandler.mouseDragged,
        // so forward left-button drags to the focused widget (e.g. bogey sliders) explicitly.
        if (button == 0 && isDragging() && getFocused() != null
                && getFocused().mouseDragged(mouseX, mouseY, button, dragX, dragY)) {
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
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

    private void buildCarriageType(int x, int y, int w, int half) {
        ctChs = addBox(x, y + 10, half, 16, carriageType.typeChs(), 64);
        ctPinyin = addBox(x + half + 6, y + 10, half, 16, carriageType.typePinyin(), 64);
        ctAbbr = addBox(x, y + 38, half / 2, 16, carriageType.typeAbbr(), 32);
        ctSub = addBox(x + half / 2 + 4, y + 38, half / 2 - 4, 16, carriageType.subType(), 32);
        ctNum = addBox(x + half + 6, y + 38, half - 46, 16, carriageType.number(), 32);
        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.carriage_board.random_btn"), b -> {
            flushActiveTab();
            String code = ctAbbr.getValue().isBlank() ? CarriageBoardPresets.RANDOM_TYPE_CODES[randomCodeIndex] : ctAbbr.getValue();
            int min = parseIntSafe(randomMinStr, 300000);
            int max = parseIntSafe(randomMaxStr, 399999);
            String gen = CarriageBoardPresets.generateRandomNumber(code, min, max, random);
            ctNum.setValue(gen);
            carriageType = new CarriageTypeData(carriageType.typeChs(), carriageType.typePinyin(),
                    carriageType.typeAbbr(), carriageType.subType(), gen, carriageType.color(),
                    carriageType.applyMirror(), carriageType.mirror());
        }).bounds(x + w - 40, y + 38, 40, 16).build());

        // Random type quick cycle + custom min/max range
        addRenderableWidget(Button.builder(Component.literal(CarriageBoardPresets.RANDOM_TYPE_CODES[randomCodeIndex]), b -> {
            flushActiveTab();
            randomCodeIndex = (randomCodeIndex + 1) % CarriageBoardPresets.RANDOM_TYPE_CODES.length;
            rebuildAllWidgets();
        }).bounds(x, y + 60, 34, 16).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.carriage_board.random_by_code"), b -> {
            flushActiveTab();
            String code = CarriageBoardPresets.RANDOM_TYPE_CODES[randomCodeIndex];
            String gen = CarriageBoardPresets.generateRandomNumber(code, 300000, 399999, random);
            ctNum.setValue(gen);
            carriageType = new CarriageTypeData(carriageType.typeChs(), carriageType.typePinyin(),
                    carriageType.typeAbbr(), carriageType.subType(), gen, carriageType.color(),
                    carriageType.applyMirror(), carriageType.mirror());
        }).bounds(x + 36, y + 60, 44, 16).build());
        ctRandMin = addBox(x + 84, y + 60, 56, 16, randomMinStr, 12);
        ctRandMax = addBox(x + 144, y + 60, 56, 16, randomMaxStr, 12);
        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.carriage_board.random_range"), b -> {
            flushActiveTab();
            int min = parseIntSafe(ctRandMin.getValue(), 300000);
            int max = parseIntSafe(ctRandMax.getValue(), 399999);
            String gen = CarriageBoardPresets.generateRandomNumber("", min, max, random);
            ctNum.setValue(gen);
        }).bounds(x + 204, y + 60, Math.max(44, w - 204), 16).build());

        // Color input + 7 presets
        ctColor = addBox(x, y + 90, 96, 16, CarriageBoardPresets.formatHexColor(carriageType.color()), 16);
        addRenderableWidget(Button.builder(
                Component.translatable(carriageType.applyMirror() ? "gui.hexie.carriage_board.sync_mirror_on" : "gui.hexie.carriage_board.sync_mirror_off"),
                b -> {
                    flushActiveTab();
                    carriageType = new CarriageTypeData(carriageType.typeChs(), carriageType.typePinyin(),
                            carriageType.typeAbbr(), carriageType.subType(), carriageType.number(),
                            carriageType.color(), !carriageType.applyMirror(), carriageType.mirror());
                    rebuildAllWidgets();
                }).bounds(x + 118, y + 90, 86, 16).build());
        Button mirrorBtn = Button.builder(
                Component.translatable(carriageType.mirror() ? "gui.hexie.carriage_board.mirror_right" : "gui.hexie.carriage_board.mirror_left"),
                b -> {
                    flushActiveTab();
                    carriageType = new CarriageTypeData(carriageType.typeChs(), carriageType.typePinyin(),
                            carriageType.typeAbbr(), carriageType.subType(), carriageType.number(),
                            carriageType.color(), carriageType.applyMirror(), !carriageType.mirror());
                    rebuildAllWidgets();
                }).bounds(x + 208, y + 90, Math.max(56, w - 208), 16).build();
        mirrorBtn.active = carriageType.applyMirror();
        addRenderableWidget(mirrorBtn);

        addColorPresetRow(x, y + 114, w, color -> {
            ctColor.setValue(CarriageBoardPresets.formatHexColor(color));
            carriageType = new CarriageTypeData(carriageType.typeChs(), carriageType.typePinyin(),
                    carriageType.typeAbbr(), carriageType.subType(), carriageType.number(),
                    color, carriageType.applyMirror(), carriageType.mirror());
        });
    }

    private void buildLacqueredBoard(int x, int y, int w, int half) {
        lbLeftChs = addBox(x, y + 10, half, 16, lacqueredBoard.leftChs(), 64);
        lbRightChs = addBox(x + half + 6, y + 10, half, 16, lacqueredBoard.rightChs(), 64);
        lbLeftPy = addBox(x, y + 38, half, 16, lacqueredBoard.leftPinyin(), 64);
        lbRightPy = addBox(x + half + 6, y + 38, half, 16, lacqueredBoard.rightPinyin(), 64);
        lbType = addBox(x, y + 66, half, 16, lacqueredBoard.trainType(), 64);
        lbNo = addBox(x + half + 6, y + 66, half, 16, lacqueredBoard.trainNo(), 64);

        int third = (w - 12) / 3;
        lbBeltCol = addBox(x, y + 96, third - 18, 16, CarriageBoardPresets.formatHexColor(lacqueredBoard.beltColor()), 16);
        lbTextCol = addBox(x + third + 6, y + 96, third - 18, 16, CarriageBoardPresets.formatHexColor(lacqueredBoard.textColor()), 16);
        lbPyCol = addBox(x + (third + 6) * 2, y + 96, third - 18, 16, CarriageBoardPresets.formatHexColor(lacqueredBoard.pinyinColor()), 16);

        // Belt color presets
        addColorPresetRow(x, y + 118, w, color -> {
            lbBeltCol.setValue(CarriageBoardPresets.formatHexColor(color));
            lacqueredBoard = new LacqueredBoardData(lacqueredBoard.leftChs(), lacqueredBoard.rightChs(),
                    lacqueredBoard.leftPinyin(), lacqueredBoard.rightPinyin(),
                    lacqueredBoard.trainType(), lacqueredBoard.trainNo(),
                    color, lacqueredBoard.textColor(), lacqueredBoard.pinyinColor(),
                    lacqueredBoard.applyXOffset(), lacqueredBoard.xOffset());
        });

        boolean allowOffset = !currentSummary.contraption();
        boolean offsetActive = allowOffset && lacqueredBoard.applyXOffset();
        Button syncOffBtn = Button.builder(
                Component.translatable(offsetActive ? "gui.hexie.carriage_board.sync_offset_on" : "gui.hexie.carriage_board.sync_offset_off"),
                b -> {
                    flushActiveTab();
                    lacqueredBoard = new LacqueredBoardData(lacqueredBoard.leftChs(), lacqueredBoard.rightChs(),
                            lacqueredBoard.leftPinyin(), lacqueredBoard.rightPinyin(),
                            lacqueredBoard.trainType(), lacqueredBoard.trainNo(),
                            lacqueredBoard.beltColor(), lacqueredBoard.textColor(), lacqueredBoard.pinyinColor(),
                            !lacqueredBoard.applyXOffset(), lacqueredBoard.xOffset());
                    rebuildAllWidgets();
                }).bounds(x, y + 142, 110, 16).build();
        syncOffBtn.active = allowOffset;
        addRenderableWidget(syncOffBtn);
        lbXOff = addBox(x + 116, y + 142, 74, 16, Double.toString(lacqueredBoard.xOffset()), 16);
        lbXOff.setEditable(offsetActive);
        lbXOff.active = offsetActive;
    }

    private void buildCarriageNo(int x, int y, int w) {
        cnMsg = addBox(x, y + 12, w, 18, carriageNo.message(), 64);
        cnColor = addBox(x, y + 46, 108, 16, CarriageBoardPresets.formatHexColor(carriageNo.color()), 16);

        addColorPresetRow(x, y + 70, w, color -> {
            cnColor.setValue(CarriageBoardPresets.formatHexColor(color));
            carriageNo = new CarriageNoData(carriageNo.message(), color, carriageNo.applySide(), carriageNo.leftSide());
        });

        boolean allowSide = !currentSummary.contraption();
        boolean sideActive = allowSide && carriageNo.applySide();
        Button syncSideBtn = Button.builder(
                Component.translatable(sideActive ? "gui.hexie.carriage_board.sync_side_on" : "gui.hexie.carriage_board.sync_side_off"),
                b -> {
                    flushActiveTab();
                    carriageNo = new CarriageNoData(carriageNo.message(), carriageNo.color(),
                            !carriageNo.applySide(), carriageNo.leftSide());
                    rebuildAllWidgets();
                }).bounds(x, y + 100, 118, 18).build();
        syncSideBtn.active = allowSide;
        addRenderableWidget(syncSideBtn);
        Button sideBtn = Button.builder(
                Component.translatable(carriageNo.leftSide() ? "gui.hexie.carriage_board.side_left" : "gui.hexie.carriage_board.side_right"),
                b -> {
                    flushActiveTab();
                    carriageNo = new CarriageNoData(carriageNo.message(), carriageNo.color(),
                            carriageNo.applySide(), !carriageNo.leftSide());
                    rebuildAllWidgets();
                }).bounds(x + 124, y + 100, 88, 18).build();
        sideBtn.active = sideActive;
        addRenderableWidget(sideBtn);
    }

    private void buildTrainSpeed(int x, int y, int w, int half) {
        tsContent = addBox(x, y + 10, w, 16, trainSpeed.content(), 64);
        String[] quickSpeeds = { "120 km/h", "140 km/h", "160 km/h", "200 km/h" };
        int bw = (w - 12) / quickSpeeds.length;
        for (int i = 0; i < quickSpeeds.length; i++) {
            String preset = quickSpeeds[i];
            addRenderableWidget(Button.builder(Component.literal(preset), b -> tsContent.setValue(preset))
                    .bounds(x + i * (bw + 4), y + 30, bw, 16).build());
        }

        tsColor = addBox(x, y + 60, 108, 16, CarriageBoardPresets.formatHexColor(trainSpeed.color()), 16);
        addColorPresetRow(x, y + 82, w, color -> {
            tsColor.setValue(CarriageBoardPresets.formatHexColor(color));
            trainSpeed = new TrainSpeedData(trainSpeed.content(), color, trainSpeed.applyLayout(),
                    trainSpeed.xOffset(), trainSpeed.yOffset(), trainSpeed.xRevert(), trainSpeed.yRevert());
        });

        boolean allowLayout = !currentSummary.contraption();
        boolean layoutActive = allowLayout && trainSpeed.applyLayout();
        Button syncLayoutBtn = Button.builder(
                Component.translatable(layoutActive ? "gui.hexie.carriage_board.sync_layout_on" : "gui.hexie.carriage_board.sync_layout_off"),
                b -> {
                    flushActiveTab();
                    trainSpeed = new TrainSpeedData(trainSpeed.content(), trainSpeed.color(),
                            !trainSpeed.applyLayout(), trainSpeed.xOffset(), trainSpeed.yOffset(),
                            trainSpeed.xRevert(), trainSpeed.yRevert());
                    rebuildAllWidgets();
                }).bounds(x, y + 112, 128, 16).build();
        syncLayoutBtn.active = allowLayout;
        addRenderableWidget(syncLayoutBtn);

        tsXOff = addBox(x, y + 138, 60, 16, Float.toString(trainSpeed.xOffset()), 12);
        tsYOff = addBox(x + 66, y + 138, 60, 16, Float.toString(trainSpeed.yOffset()), 12);
        tsXOff.setEditable(layoutActive);
        tsXOff.active = layoutActive;
        tsYOff.setEditable(layoutActive);
        tsYOff.active = layoutActive;

        Button xrBtn = Button.builder(
                Component.translatable(trainSpeed.xRevert() ? "gui.hexie.carriage_board.x_revert_on" : "gui.hexie.carriage_board.x_revert_off"),
                b -> {
                    flushActiveTab();
                    trainSpeed = new TrainSpeedData(trainSpeed.content(), trainSpeed.color(),
                            trainSpeed.applyLayout(), trainSpeed.xOffset(), trainSpeed.yOffset(),
                            !trainSpeed.xRevert(), trainSpeed.yRevert());
                    rebuildAllWidgets();
                }).bounds(x + 132, y + 138, 68, 16).build();
        xrBtn.active = layoutActive;
        addRenderableWidget(xrBtn);

        Button yrBtn = Button.builder(
                Component.translatable(trainSpeed.yRevert() ? "gui.hexie.carriage_board.y_revert_on" : "gui.hexie.carriage_board.y_revert_off"),
                b -> {
                    flushActiveTab();
                    trainSpeed = new TrainSpeedData(trainSpeed.content(), trainSpeed.color(),
                            trainSpeed.applyLayout(), trainSpeed.xOffset(), trainSpeed.yOffset(),
                            trainSpeed.xRevert(), !trainSpeed.yRevert());
                    rebuildAllWidgets();
                }).bounds(x + 204, y + 138, Math.max(64, w - 204), 16).build();
        yrBtn.active = layoutActive;
        addRenderableWidget(yrBtn);
    }

    private void buildModernMarking(int x, int y, int w, int half) {
        addRenderableWidget(Button.builder(
                Component.translatable(modernMarking.type25zMode()
                        ? "gui.hexie.carriage_board.mode_25z" : "gui.hexie.carriage_board.mode_emu"),
                b -> {
                    flushActiveTab();
                    modernMarking = new ModernMarkingData(
                            !modernMarking.type25zMode(),
                            modernMarking.typeChs(), modernMarking.typePinyin(), modernMarking.typeAbbr(),
                            modernMarking.subType(), modernMarking.number(),
                            modernMarking.legacyNumber(), modernMarking.legacyChinese(), modernMarking.legacyEnglish(),
                            modernMarking.color(), modernMarking.descriptionLeft());
                    rebuildAllWidgets();
                }).bounds(x, y, 148, 16).build());

        addRenderableWidget(Button.builder(
                Component.translatable(modernMarking.descriptionLeft()
                        ? "gui.hexie.carriage_board.desc_left" : "gui.hexie.carriage_board.desc_right"),
                b -> {
                    flushActiveTab();
                    modernMarking = new ModernMarkingData(
                            modernMarking.type25zMode(),
                            modernMarking.typeChs(), modernMarking.typePinyin(), modernMarking.typeAbbr(),
                            modernMarking.subType(), modernMarking.number(),
                            modernMarking.legacyNumber(), modernMarking.legacyChinese(), modernMarking.legacyEnglish(),
                            modernMarking.color(), !modernMarking.descriptionLeft());
                    rebuildAllWidgets();
                }).bounds(x + 154, y, Math.max(90, w - 154), 16).build());

        if (modernMarking.type25zMode()) {
            mmChs = addBox(x, y + 30, half, 16, modernMarking.typeChs(), 64);
            mmPinyin = addBox(x + half + 6, y + 30, half, 16, modernMarking.typePinyin(), 64);
            mmAbbr = addBox(x, y + 58, half / 2, 16, modernMarking.typeAbbr(), 32);
            mmSub = addBox(x + half / 2 + 4, y + 58, half / 2 - 4, 16, modernMarking.subType(), 32);
            mmNum = addBox(x + half + 6, y + 58, half - 46, 16, modernMarking.number(), 32);
            addRenderableWidget(Button.builder(Component.translatable("gui.hexie.carriage_board.random_btn"), b -> {
                flushActiveTab();
                String code = mmAbbr.getValue().isBlank() ? "YZ" : mmAbbr.getValue();
                String gen = CarriageBoardPresets.generateRandomNumber(code, 300000, 399999, random);
                mmNum.setValue(gen);
            }).bounds(x + w - 40, y + 58, 40, 16).build());

            mmColor = addBox(x, y + 88, 108, 16, CarriageBoardPresets.formatHexColor(modernMarking.color()), 16);
            addColorPresetRow(x, y + 112, w, color -> {
                mmColor.setValue(CarriageBoardPresets.formatHexColor(color));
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
            mmColor = addBox(x, y + 88, 108, 16, CarriageBoardPresets.formatHexColor(modernMarking.color()), 16);
            addColorPresetRow(x, y + 112, w, color -> {
                mmColor.setValue(CarriageBoardPresets.formatHexColor(color));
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

        addRenderableWidget(Button.builder(Component.literal("-"), b -> stepPanelTextSize(-0.25f))
                .bounds(x, y + 46, 20, 16).build());
        ptSize = addBox(x + 24, y + 46, 62, 16, Float.toString(panelText.fontSize()), 12);
        addRenderableWidget(Button.builder(Component.literal("+"), b -> stepPanelTextSize(0.25f))
                .bounds(x + 90, y + 46, 20, 16).build());

        addRenderableWidget(Button.builder(Component.literal("-"), b -> stepPanelTextSpacing(-1))
                .bounds(x + 128, y + 46, 20, 16).build());
        ptSpacing = addBox(x + 152, y + 46, 62, 16, Integer.toString(panelText.spacing()), 12);
        addRenderableWidget(Button.builder(Component.literal("+"), b -> stepPanelTextSpacing(1))
                .bounds(x + 218, y + 46, 20, 16).build());

        int fontIdx = Math.max(0, CarriageBoardPresets.PANEL_TEXT_FONTS.indexOf(panelText.font()));
        String fontKey = CarriageBoardPresets.PANEL_TEXT_FONTS.get(fontIdx).split(":")[1];
        addRenderableWidget(Button.builder(
                Component.translatable("gui.hexie.panel_text.font." + fontKey), b -> {
                    flushActiveTab();
                    int nextIdx = (Math.max(0, CarriageBoardPresets.PANEL_TEXT_FONTS.indexOf(panelText.font())) + 1)
                            % CarriageBoardPresets.PANEL_TEXT_FONTS.size();
                    panelText = new PanelTextData(panelText.text(), panelText.fontSize(),
                            CarriageBoardPresets.PANEL_TEXT_FONTS.get(nextIdx), panelText.spacing());
                    rebuildAllWidgets();
                }).bounds(x, y + 80, w, 18).build());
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
        addRenderableWidget(Button.builder(Component.literal("-1"), b -> stepElectronicNumber(-1))
                .bounds(x + 116, y + 14, 34, 18).build());
        addRenderableWidget(Button.builder(Component.literal("+1"), b -> stepElectronicNumber(1))
                .bounds(x + 154, y + 14, 34, 18).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.carriage_board.clear"), b -> {
            enNumber.setValue("");
            electronicNumber = new ElectronicNumberData("");
        }).bounds(x + 194, y + 14, 52, 18).build());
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
            addRenderableWidget(Button.builder(
                    Component.literal((headNumber.applyCrh2() ? "[✓] " : "[ ] ") + "CRH2A (" + currentSummary.crh2HeadCount() + ")"),
                    b -> {
                        flushActiveTab();
                        headNumber = new HeadNumberData(!headNumber.applyCrh2(), headNumber.crh2Number(),
                                headNumber.applySs7d(), headNumber.ss7dDigits(), headNumber.ss7dBureau(),
                                headNumber.ss7dDepot(), headNumber.ss7dDepotVisible(), headNumber.ss7dSecondEnd());
                        rebuildAllWidgets();
                    }).bounds(x, curY, 108, 16).build());
            hdCrh2 = addBox(x + 114, curY, w - 114, 16, headNumber.crh2Number(), CarriageBoardPresets.MAX_HEAD_NUMBER);
            hdCrh2.setEditable(headNumber.applyCrh2());
            hdCrh2.active = headNumber.applyCrh2();
            curY += 30;
        }

        if (currentSummary.ss7dHeadCount() > 0) {
            addRenderableWidget(Button.builder(
                    Component.literal((headNumber.applySs7d() ? "[✓] " : "[ ] ") + "SS7D (" + currentSummary.ss7dHeadCount() + ")"),
                    b -> {
                        flushActiveTab();
                        headNumber = new HeadNumberData(headNumber.applyCrh2(), headNumber.crh2Number(),
                                !headNumber.applySs7d(), headNumber.ss7dDigits(), headNumber.ss7dBureau(),
                                headNumber.ss7dDepot(), headNumber.ss7dDepotVisible(), headNumber.ss7dSecondEnd());
                        rebuildAllWidgets();
                    }).bounds(x, curY, 108, 16).build());
            hdSs7dDigits = addBox(x + 114, curY, w - 114, 16, headNumber.ss7dDigits(), 4);
            hdSs7dDigits.setFilter(s -> s.length() <= 4 && s.chars().allMatch(c -> c >= '0' && c <= '9'));
            hdSs7dDigits.setEditable(headNumber.applySs7d());
            hdSs7dDigits.active = headNumber.applySs7d();

            hdSs7dBureau = addBox(x, curY + 32, half, 16, headNumber.ss7dBureau(), CarriageBoardPresets.MAX_SS7D_UNIT);
            hdSs7dBureau.setEditable(headNumber.applySs7d());
            hdSs7dBureau.active = headNumber.applySs7d();
            hdSs7dDepot = addBox(x + half + 6, curY + 32, half, 16, headNumber.ss7dDepot(), CarriageBoardPresets.MAX_SS7D_UNIT);
            hdSs7dDepot.setEditable(headNumber.applySs7d());
            hdSs7dDepot.active = headNumber.applySs7d();

            Button depotVis = Button.builder(
                    Component.translatable(headNumber.ss7dDepotVisible()
                            ? "gui.hexie.carriage_board.ss7d_depot_show" : "gui.hexie.carriage_board.ss7d_depot_hide"),
                    b -> {
                        flushActiveTab();
                        headNumber = new HeadNumberData(headNumber.applyCrh2(), headNumber.crh2Number(),
                                headNumber.applySs7d(), headNumber.ss7dDigits(), headNumber.ss7dBureau(),
                                headNumber.ss7dDepot(), !headNumber.ss7dDepotVisible(), headNumber.ss7dSecondEnd());
                        rebuildAllWidgets();
                    }).bounds(x, curY + 58, half, 18).build();
            depotVis.active = headNumber.applySs7d();
            addRenderableWidget(depotVis);

            Button endBtn = Button.builder(
                    Component.translatable(headNumber.ss7dSecondEnd()
                            ? "gui.hexie.carriage_board.ss7d_end_2" : "gui.hexie.carriage_board.ss7d_end_1"),
                    b -> {
                        flushActiveTab();
                        headNumber = new HeadNumberData(headNumber.applyCrh2(), headNumber.crh2Number(),
                                headNumber.applySs7d(), headNumber.ss7dDigits(), headNumber.ss7dBureau(),
                                headNumber.ss7dDepot(), headNumber.ss7dDepotVisible(), !headNumber.ss7dSecondEnd());
                        rebuildAllWidgets();
                    }).bounds(x + half + 6, curY + 58, half, 18).build();
            endBtn.active = headNumber.applySs7d();
            addRenderableWidget(endBtn);
        }
    }

    private void buildEndFace25g(int x, int y, int w, int half) {
        Button paramsTab = Button.builder(
                Component.translatable("gui.hexie.carriage25g_endface.section.params"),
                b -> {
                    if (endFaceSubTab != 0) {
                        flushActiveTab();
                        endFaceSubTab = 0;
                        rebuildAllWidgets();
                    }
                }).bounds(x, y, half, 16).build();
        paramsTab.active = endFaceSubTab != 0;
        addRenderableWidget(paramsTab);

        Button repairsTab = Button.builder(
                Component.translatable("gui.hexie.carriage25g_endface.section.repairs"),
                b -> {
                    if (endFaceSubTab != 1) {
                        flushActiveTab();
                        endFaceSubTab = 1;
                        rebuildAllWidgets();
                    }
                }).bounds(x + half + 6, y, half, 16).build();
        repairsTab.active = endFaceSubTab != 1;
        addRenderableWidget(repairsTab);

        if (endFaceSubTab == 0) {
            efDepot = addHintBox(x, y + 30, half, 15, endFace25g.depot(), EndFace25gData.MAX_FIELD_LEN, "xxx");
            efCapacity = addHintBox(x + half + 6, y + 30, half, 15, endFace25g.capacity(), EndFace25gData.MAX_FIELD_LEN, "xxx");
            efTare = addHintBox(x, y + 57, half, 15, endFace25g.tareWeight(), EndFace25gData.MAX_FIELD_LEN, "xxx");
            efLoad = addHintBox(x + half + 6, y + 57, half, 15, endFace25g.loadWeight(), EndFace25gData.MAX_FIELD_LEN, "xxx");
            efTotalLen = addHintBox(x, y + 84, half, 15, endFace25g.totalLength(), EndFace25gData.MAX_FIELD_LEN, "xxx");
            efConvLen = addHintBox(x + half + 6, y + 84, half, 15, endFace25g.conversionLength(), EndFace25gData.MAX_FIELD_LEN, "xxx");

            int endCount = visibleEndFace25gCount();
            int gap = 6;
            int endBoxW = endCount == 1 ? half : Math.max(36, (w - gap * (endCount - 1)) / endCount);
            for (int i = 0; i < endCount; i++) {
                efEndNumbers.add(addHintBox(x + i * (endBoxW + gap), y + 111, endBoxW, 15,
                        endFace25g.endNumberFor(i), EndFace25gData.MAX_FIELD_LEN, "xxx"));
            }

            efColor = addBox(x, y + 140, 68, 16, CarriageBoardPresets.formatHexColor(endFace25g.emblemColor()), 12);
            int presetStart = x + 74;
            for (int i = 0; i < ENDFACE_25G_COLOR_PRESETS.length; i++) {
                final int preset = ENDFACE_25G_COLOR_PRESETS[i];
                addRenderableWidget(Button.builder(Component.empty(), b -> {
                    if (efColor != null) {
                        efColor.setValue(CarriageBoardPresets.formatHexColor(preset));
                    }
                    flushActiveTab();
                    endFace25g = new EndFace25gData(
                            endFace25g.depot(), endFace25g.capacity(), endFace25g.tareWeight(),
                            endFace25g.loadWeight(), endFace25g.totalLength(), endFace25g.conversionLength(),
                            endFace25g.repairDates(), endFace25g.repairUnits(), preset, endFace25g.endNumbers());
                }).bounds(presetStart + i * 19, y + 140, 16, 16).build());
            }
        } else {
            int dateW = Math.max(70, (w - 28) * 3 / 5);
            int unitW = Math.max(50, w - 28 - dateW);
            for (int i = 0; i < EndFace25gData.REPAIR_ROWS; i++) {
                int rowY = y + 34 + i * 21;
                efRepairDates[i] = addBox(x + 22, rowY, dateW, 16,
                        endFace25g.repairDates().get(i), EndFace25gData.MAX_FIELD_LEN);
                efRepairUnits[i] = addBox(x + 28 + dateW, rowY, unitW, 16,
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
            addRenderableWidget(Button.builder(
                    Component.literal(appearance.applyMid25z() ? "✓" : " "),
                    b -> {
                        boolean nextApply = !appearance.applyMid25z();
                        appearance = new AppearanceData(nextApply, appearance.mid25zType(),
                                appearance.applyWindow25z(), appearance.window25zType(),
                                appearance.applySs7dCarport(), appearance.ss7dCarportAlternate());
                        if (nextApply) applyMask |= CarriageBoardCategory.APPEARANCE.bit();
                        rebuildAllWidgets();
                    }).bounds(x, rowY + 12, 18, 18).build());
            Button midBtn = Button.builder(
                    Component.translatable("gui.hexie.carriage_board.appearance_25z_mid_val",
                            appearance.mid25zType(), currentSummary.mid25zCount()),
                    b -> {
                        appearance = new AppearanceData(true, (appearance.mid25zType() + 1) % 3,
                                appearance.applyWindow25z(), appearance.window25zType(),
                                appearance.applySs7dCarport(), appearance.ss7dCarportAlternate());
                        applyMask |= CarriageBoardCategory.APPEARANCE.bit();
                        rebuildAllWidgets();
                    }).bounds(x + 22, rowY + 12, w - 22, 18).build();
            addRenderableWidget(midBtn);
            rowY += 36;
        }

        // 25Z Level Window (type 0..1)
        if (currentSummary.window25zCount() > 0) {
            addRenderableWidget(Button.builder(
                    Component.literal(appearance.applyWindow25z() ? "✓" : " "),
                    b -> {
                        boolean nextApply = !appearance.applyWindow25z();
                        appearance = new AppearanceData(appearance.applyMid25z(), appearance.mid25zType(),
                                nextApply, appearance.window25zType(),
                                appearance.applySs7dCarport(), appearance.ss7dCarportAlternate());
                        if (nextApply) applyMask |= CarriageBoardCategory.APPEARANCE.bit();
                        rebuildAllWidgets();
                    }).bounds(x, rowY + 12, 18, 18).build());
            Button winBtn = Button.builder(
                    Component.translatable("gui.hexie.carriage_board.appearance_25z_win_val",
                            appearance.window25zType(), currentSummary.window25zCount()),
                    b -> {
                        appearance = new AppearanceData(appearance.applyMid25z(), appearance.mid25zType(),
                                true, (appearance.window25zType() + 1) % 2,
                                appearance.applySs7dCarport(), appearance.ss7dCarportAlternate());
                        applyMask |= CarriageBoardCategory.APPEARANCE.bit();
                        rebuildAllWidgets();
                    }).bounds(x + 22, rowY + 12, w - 22, 18).build();
            addRenderableWidget(winBtn);
            rowY += 36;
        }

        // SS7D Side Carport (OPEN false/true)
        if (currentSummary.ss7dCarportCount() > 0) {
            addRenderableWidget(Button.builder(
                    Component.literal(appearance.applySs7dCarport() ? "✓" : " "),
                    b -> {
                        boolean nextApply = !appearance.applySs7dCarport();
                        appearance = new AppearanceData(appearance.applyMid25z(), appearance.mid25zType(),
                                appearance.applyWindow25z(), appearance.window25zType(),
                                nextApply, appearance.ss7dCarportAlternate());
                        if (nextApply) applyMask |= CarriageBoardCategory.APPEARANCE.bit();
                        rebuildAllWidgets();
                    }).bounds(x, rowY + 12, 18, 18).build());
            Button cpBtn = Button.builder(
                    Component.translatable(appearance.ss7dCarportAlternate()
                                    ? "gui.hexie.carriage_board.appearance_ss7d_alt"
                                    : "gui.hexie.carriage_board.appearance_ss7d_def",
                            currentSummary.ss7dCarportCount()),
                    b -> {
                        appearance = new AppearanceData(appearance.applyMid25z(), appearance.mid25zType(),
                                appearance.applyWindow25z(), appearance.window25zType(),
                                true, !appearance.ss7dCarportAlternate());
                        applyMask |= CarriageBoardCategory.APPEARANCE.bit();
                        rebuildAllWidgets();
                    }).bounds(x + 22, rowY + 12, w - 22, 18).build();
            addRenderableWidget(cpBtn);
        }
    }

    private void buildBogey(int x, int y, int w) {
        // 1. Unified floor height across the entire carriage (10..30, 24 = original height)
        int stepW = 18;
        int defBtnW = 32;
        int origBtnW = 38;
        int sliderW = Math.max(54, w - stepW * 2 - defBtnW - origBtnW - 12);
        int heightRowY = y + 12;

        IntSlider heightSlider = new IntSlider(
                x + stepW + 2, heightRowY, sliderW, 18,
                BogeyData.MIN_HEIGHT, BogeyData.MAX_HEIGHT, bogey.floorHeight(),
                CarriageBoardScreen::formatFloorHeight,
                val -> {
                    bogey = bogey.withFloorHeight(val);
                    markBogeyModified();
                });

        addRenderableWidget(Button.builder(Component.literal("-"), b -> {
            int next = Mth.clamp(bogey.floorHeight() - 1, BogeyData.MIN_HEIGHT, BogeyData.MAX_HEIGHT);
            bogey = bogey.withFloorHeight(next);
            heightSlider.setIntValue(next);
            markBogeyModified();
        }).bounds(x, heightRowY, stepW, 18).build());

        addRenderableWidget(heightSlider);

        int plusX = x + stepW + 2 + sliderW + 2;
        addRenderableWidget(Button.builder(Component.literal("+"), b -> {
            int next = Mth.clamp(bogey.floorHeight() + 1, BogeyData.MIN_HEIGHT, BogeyData.MAX_HEIGHT);
            bogey = bogey.withFloorHeight(next);
            heightSlider.setIntValue(next);
            markBogeyModified();
        }).bounds(plusX, heightRowY, stepW, 18).build());

        int defX = plusX + stepW + 4;
        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.carriage_board.bogey_height_default_btn"), b -> {
            bogey = bogey.withFloorHeight(BogeyData.DEFAULT_HEIGHT);
            heightSlider.setIntValue(BogeyData.DEFAULT_HEIGHT);
            markBogeyModified();
        }).bounds(defX, heightRowY, defBtnW, 18).build());

        int origX = defX + defBtnW + 2;
        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.carriage_board.bogey_height_orig_btn"), b -> {
            bogey = bogey.withFloorHeight(BogeyData.ORIGINAL_HEIGHT);
            heightSlider.setIntValue(BogeyData.ORIGINAL_HEIGHT);
            markBogeyModified();
        }).bounds(origX, heightRowY, Math.max(origBtnW, x + w - origX), 18).build());

        // 2. Per-bogey independent cards (longitudinal offset -8..8 + reverse direction)
        List<BogeyEntryData> entries = bogey.entries();
        int maxCards = bogeyVisibleCards();
        int maxScroll = Math.max(0, entries.size() - maxCards);
        bogeyScroll = Mth.clamp(bogeyScroll, 0, maxScroll);
        boolean hasScrollbar = maxScroll > 0;
        int cardW = w - (hasScrollbar ? 6 : 0);
        int visibleEnd = Math.min(entries.size(), bogeyScroll + maxCards);

        for (int idx = bogeyScroll; idx < visibleEnd; idx++) {
            final int bogeyIdx = idx;
            BogeyEntryData entry = entries.get(bogeyIdx);
            int cardY = y + BOGEY_LIST_OFFSET_Y + (bogeyIdx - bogeyScroll) * (BOGEY_CARD_H + BOGEY_CARD_GAP);

            // Reverse direction toggle button on card header right
            int revW = 74;
            addRenderableWidget(Button.builder(
                    Component.translatable(entry.reversed()
                            ? "gui.hexie.carriage_board.bogey_dir_reversed"
                            : "gui.hexie.carriage_board.bogey_dir_normal"),
                    b -> {
                        BogeyEntryData current = bogey.entries().get(bogeyIdx);
                        bogey = bogey.withEntry(bogeyIdx, current.withReversed(!current.reversed()));
                        markBogeyModified();
                        rebuildAllWidgets();
                    }).bounds(x + cardW - revW - 4, cardY + 3, revW, 16).build());

            // Longitudinal offset row inside card
            int ctrlX = x + 6;
            int ctrlY = cardY + 32;
            int innerW = cardW - 12;
            int resetW = 34;
            int offSliderW = Math.max(48, innerW - stepW * 2 - resetW - 8);

            IntSlider offsetSlider = new IntSlider(
                    ctrlX + stepW + 2, ctrlY, offSliderW, 18,
                    BogeyEntryData.MIN_LONGITUDINAL, BogeyEntryData.MAX_LONGITUDINAL, entry.longitudinal(),
                    CarriageBoardScreen::formatLongitudinal,
                    val -> {
                        BogeyEntryData current = bogey.entries().get(bogeyIdx);
                        bogey = bogey.withEntry(bogeyIdx, current.withLongitudinal(val));
                        markBogeyModified();
                    });

            addRenderableWidget(Button.builder(Component.literal("-"), b -> {
                BogeyEntryData current = bogey.entries().get(bogeyIdx);
                int next = Mth.clamp(current.longitudinal() - 1,
                        BogeyEntryData.MIN_LONGITUDINAL, BogeyEntryData.MAX_LONGITUDINAL);
                bogey = bogey.withEntry(bogeyIdx, current.withLongitudinal(next));
                offsetSlider.setIntValue(next);
                markBogeyModified();
            }).bounds(ctrlX, ctrlY, stepW, 18).build());

            addRenderableWidget(offsetSlider);

            int offPlusX = ctrlX + stepW + 2 + offSliderW + 2;
            addRenderableWidget(Button.builder(Component.literal("+"), b -> {
                BogeyEntryData current = bogey.entries().get(bogeyIdx);
                int next = Mth.clamp(current.longitudinal() + 1,
                        BogeyEntryData.MIN_LONGITUDINAL, BogeyEntryData.MAX_LONGITUDINAL);
                bogey = bogey.withEntry(bogeyIdx, current.withLongitudinal(next));
                offsetSlider.setIntValue(next);
                markBogeyModified();
            }).bounds(offPlusX, ctrlY, stepW, 18).build());

            int resetX = offPlusX + stepW + 4;
            addRenderableWidget(Button.builder(Component.translatable("gui.hexie.carriage_board.bogey_reset"), b -> {
                BogeyEntryData current = bogey.entries().get(bogeyIdx);
                bogey = bogey.withEntry(bogeyIdx, current.withLongitudinal(0));
                offsetSlider.setIntValue(0);
                markBogeyModified();
            }).bounds(resetX, ctrlY, Math.max(resetW, ctrlX + innerW - resetX), 18).build());
        }
    }

    private static Component formatFloorHeight(int height) {
        if (height == BogeyData.ORIGINAL_HEIGHT) {
            return Component.translatable("gui.hexie.carriage_board.bogey_height_original");
        }
        return Component.literal((height / 10) + "." + (height % 10));
    }

    private static Component formatLongitudinal(int offset) {
        String sign = offset > 0 ? "+" : "";
        return Component.literal(sign + offset + " / 16");
    }

    private static Component bogeyCardTitle(int index, int total, BogeyEntryData entry) {
        if (total <= 1) {
            return Component.translatable("gui.hexie.carriage_board.bogey_single");
        }
        var label = Component.translatable("gui.hexie.carriage_board.bogey_item", index + 1);
        if (!entry.sideKey().isEmpty()) {
            label = label.append(Component.literal(" · "))
                    .append(Component.translatable("gui.hexie.carriage_board.bogey_side." + entry.sideKey()));
        }
        if (entry.nearest()) {
            label = label.append(Component.literal(" · "))
                    .append(Component.translatable("gui.hexie.carriage_board.bogey_nearest"));
        }
        return label;
    }

    private void addColorPresetRow(int x, int y, int w, java.util.function.IntConsumer onPick) {
        int count = CarriageBoardPresets.COLOR_VALUES.length;
        int gap = 2;
        int bw = (w - gap * (count - 1)) / count;
        String[] shortKeys = {
            "gui.hexie.carriage_board.color.yellow",
            "gui.hexie.carriage_board.color.yellow_2",
            "gui.hexie.carriage_board.color.red",
            "gui.hexie.carriage_board.color.blue",
            "gui.hexie.carriage_board.color.blue_2",
            "gui.hexie.carriage_board.color.blue_3",
            "gui.hexie.carriage_board.color.black"
        };
        for (int i = 0; i < count; i++) {
            int colorVal = CarriageBoardPresets.COLOR_VALUES[i];
            addRenderableWidget(Button.builder(Component.translatable(shortKeys[i]), b -> onPick.accept(colorVal))
                    .bounds(x + i * (bw + gap), y, bw, 16).build());
        }
    }

    private EditBox addBox(int x, int y, int w, int h, String value, int maxLen) {
        EditBox box = new EditBox(font, x, y, Math.max(24, w), h, Component.empty());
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
                            ctNum.getValue(), CarriageBoardPresets.parseColor(ctColor.getValue(), carriageType.color()),
                            carriageType.applyMirror(), carriageType.mirror());
                }
            }
            case LACQUERED_BOARD -> {
                if (lbLeftChs != null) {
                    lacqueredBoard = new LacqueredBoardData(
                            lbLeftChs.getValue(), lbRightChs.getValue(),
                            lbLeftPy.getValue(), lbRightPy.getValue(),
                            lbType.getValue(), lbNo.getValue(),
                            CarriageBoardPresets.parseColor(lbBeltCol.getValue(), lacqueredBoard.beltColor()),
                            CarriageBoardPresets.parseColor(lbTextCol.getValue(), lacqueredBoard.textColor()),
                            CarriageBoardPresets.parseColor(lbPyCol.getValue(), lacqueredBoard.pinyinColor()),
                            lacqueredBoard.applyXOffset(),
                            parseDoubleSafe(lbXOff.getValue(), lacqueredBoard.xOffset()));
                }
            }
            case CARRIAGE_NO -> {
                if (cnMsg != null) {
                    carriageNo = new CarriageNoData(
                            cnMsg.getValue(),
                            CarriageBoardPresets.parseColor(cnColor.getValue(), carriageNo.color()),
                            carriageNo.applySide(), carriageNo.leftSide());
                }
            }
            case TRAIN_SPEED -> {
                if (tsContent != null) {
                    trainSpeed = new TrainSpeedData(
                            tsContent.getValue(),
                            CarriageBoardPresets.parseColor(tsColor.getValue(), trainSpeed.color()),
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
                            CarriageBoardPresets.parseColor(mmColor.getValue(), modernMarking.color()),
                            modernMarking.descriptionLeft());
                } else if (!modernMarking.type25zMode() && mmLegNum != null) {
                    modernMarking = new ModernMarkingData(
                            false, modernMarking.typeChs(), modernMarking.typePinyin(), modernMarking.typeAbbr(),
                            modernMarking.subType(), modernMarking.number(),
                            mmLegNum.getValue(), mmLegChs.getValue(), mmLegEng.getValue(),
                            CarriageBoardPresets.parseColor(mmColor.getValue(), modernMarking.color()),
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
                            ? CarriageBoardPresets.parseColor(efColor.getValue(), endFace25g.emblemColor())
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
        int x1 = x0 + imageWidth;
        int y1 = y0 + imageHeight;
        int topH = topAreaH();

        gui.fill(x0, y0, x1, y1, BG_MAIN);
        gui.fill(x0, y0, x1, y0 + HEADER_H, BG_HEADER);
        if (hasTrainBar()) {
            gui.fill(x0, y0 + HEADER_H, x1, y0 + topH, BG_TRAIN_BAR);
        }
        gui.fill(x0, y0 + topH, x0 + SIDEBAR_W, y1 - FOOTER_H, BG_SIDEBAR);
        gui.fill(x0, y1 - FOOTER_H, x1, y1, BG_HEADER);

        gui.renderOutline(x0, y0, imageWidth, imageHeight, BORDER_OUTER);
        gui.hLine(x0 + 1, x1 - 2, y0 + HEADER_H, BORDER_INNER);
        if (hasTrainBar()) {
            gui.hLine(x0 + 1, x1 - 2, y0 + topH, BORDER_INNER);
            renderTrainBarScrollbarBg(gui);
        }
        gui.hLine(x0 + 1, x1 - 2, y1 - FOOTER_H, BORDER_INNER);
        gui.vLine(x0 + SIDEBAR_W, y0 + topH, y1 - FOOTER_H, BORDER_INNER);

        // Highlight active category row in sidebar (respecting sidebar scroll window)
        int maxRows = sidebarVisibleRows();
        int activeIdx = activeCategory == null ? -1 : visibleCategories.indexOf(activeCategory);
        int visibleIdx = activeIdx - sidebarScroll;
        if (activeIdx >= 0 && visibleIdx >= 0 && visibleIdx < maxRows) {
            int activeY = y0 + topH + 5 + visibleIdx * (ROW_H + 1);
            gui.fill(x0 + 2, activeY - 1, x0 + 4, activeY + ROW_H - 1, 0xFF4CA6FF);
        }

        // Slim scrollbar indicator inside left sidebar when categories exceed visible rows
        int maxScroll = Math.max(0, visibleCategories.size() - maxRows);
        if (maxScroll > 0) {
            int trackX = x0 + SIDEBAR_W - 4;
            int trackTop = y0 + topH + 5;
            int trackHeight = Math.max(20, maxRows * (ROW_H + 1) - 2);
            gui.fill(trackX, trackTop, trackX + 2, trackTop + trackHeight, 0x991E242E);
            int thumbHeight = Math.max(16, (trackHeight * maxRows) / visibleCategories.size());
            int thumbOffset = (trackHeight - thumbHeight) * sidebarScroll / maxScroll;
            gui.fill(trackX, trackTop + thumbOffset, trackX + 2, trackTop + thumbOffset + thumbHeight, 0xFF5EB8FF);
        }

        // Live color swatch previews
        renderColorSwatches(gui);

        // Bogey section divider, per-bogey cards, and optional scrollbar
        if (activeCategory == CarriageBoardCategory.BOGEY) {
            renderBogeyCardsBg(gui);
        }
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        super.render(gui, mouseX, mouseY, partialTick);
        if (activeCategory == CarriageBoardCategory.ENDFACE_25G) {
            int cx = leftPos + SIDEBAR_W + 8;
            int cy = topPos + topAreaH() + 22;
            int cw = imageWidth - SIDEBAR_W - 14;
            int half = (cw - 6) / 2;
            int activeTabX = endFaceSubTab == 0 ? cx : cx + half + 6;
            gui.fill(activeTabX + 1, cy + 15, activeTabX + half - 1, cy + 17, 0xFF4CA6FF);

            if (endFaceSubTab == 0) {
                int currentCol = efColor != null
                        ? CarriageBoardPresets.parseColor(efColor.getValue(), endFace25g.emblemColor())
                        : endFace25g.emblemColor();
                int presetStart = cx + 74;
                for (int i = 0; i < ENDFACE_25G_COLOR_PRESETS.length; i++) {
                    int sx = presetStart + i * 19;
                    int sy = cy + 140;
                    gui.fill(sx + 2, sy + 2, sx + 14, sy + 14, 0xFF000000 | ENDFACE_25G_COLOR_PRESETS[i]);
                    if (currentCol == ENDFACE_25G_COLOR_PRESETS[i]) {
                        gui.renderOutline(sx - 1, sy - 1, 18, 18, 0xFFFFFFFF);
                    }
                }
                // Live tinted railway emblem preview
                int ex = cx + cw - 24;
                int ey = cy + 134;
                gui.fill(ex - 2, ey - 2, ex + 22, ey + 25, 0xFF282E3A);
                gui.renderOutline(ex - 2, ey - 2, 24, 27, 0xFF6B707B);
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
    }

    private void renderTrainBarScrollbarBg(GuiGraphics gui) {
        int visible = trainBarVisiblePills();
        int maxScroll = Math.max(0, carriageStates.length - visible);
        if (maxScroll <= 0) return;
        int trackLeft = trainBarStripLeft() + TRAIN_ARROW_W + 2;
        int trackWidth = Math.max(24, trainBarStripWidth() - (TRAIN_ARROW_W + 2) * 2);
        int trackY = topPos + HEADER_H + TRAIN_BAR_H - 2;
        gui.fill(trackLeft, trackY, trackLeft + trackWidth, trackY + 1, 0x991E242E);
        int thumbWidth = Math.max(16, (trackWidth * visible) / carriageStates.length);
        int thumbOffset = (trackWidth - thumbWidth) * trainBarScroll / maxScroll;
        gui.fill(trackLeft + thumbOffset, trackY, trackLeft + thumbOffset + thumbWidth, trackY + 1, 0xFF5EB8FF);
    }

    private void renderBogeyCardsBg(GuiGraphics gui) {
        int cx = leftPos + SIDEBAR_W + 8;
        int cy = topPos + topAreaH() + 22;
        int cw = imageWidth - SIDEBAR_W - 14;

        gui.hLine(cx, cx + cw - 1, cy + 35, BORDER_INNER);

        List<BogeyEntryData> entries = bogey.entries();
        int maxCards = bogeyVisibleCards();
        int maxScroll = Math.max(0, entries.size() - maxCards);
        boolean hasScrollbar = maxScroll > 0;
        int cardW = cw - (hasScrollbar ? 6 : 0);
        int visibleEnd = Math.min(entries.size(), bogeyScroll + maxCards);

        for (int idx = bogeyScroll; idx < visibleEnd; idx++) {
            BogeyEntryData entry = entries.get(idx);
            int cardY = cy + BOGEY_LIST_OFFSET_Y + (idx - bogeyScroll) * (BOGEY_CARD_H + BOGEY_CARD_GAP);
            gui.fill(cx, cardY, cx + cardW, cardY + BOGEY_CARD_H, 0x881F2633);
            gui.renderOutline(cx, cardY, cardW, BOGEY_CARD_H, BORDER_INNER);
            int accent = entry.nearest() ? 0xFF4CA6FF : 0xFF5A6B84;
            gui.fill(cx + 1, cardY + 1, cx + 3, cardY + BOGEY_CARD_H - 1, accent);
        }

        if (hasScrollbar) {
            int trackX = cx + cw - 3;
            int trackTop = cy + BOGEY_LIST_OFFSET_Y;
            int trackHeight = Math.max(24, maxCards * (BOGEY_CARD_H + BOGEY_CARD_GAP) - BOGEY_CARD_GAP);
            gui.fill(trackX, trackTop, trackX + 2, trackTop + trackHeight, 0x991E242E);
            int thumbHeight = Math.max(16, (trackHeight * maxCards) / entries.size());
            int thumbOffset = (trackHeight - thumbHeight) * bogeyScroll / maxScroll;
            gui.fill(trackX, trackTop + thumbOffset, trackX + 2, trackTop + thumbOffset + thumbHeight, 0xFF5EB8FF);
        }
    }

    private void renderColorSwatches(GuiGraphics gui) {
        if (activeCategory == null) return;
        int cx = leftPos + SIDEBAR_W + 8;
        int cy = topPos + topAreaH() + 22;
        int cw = imageWidth - SIDEBAR_W - 14;
        switch (activeCategory) {
            case CARRIAGE_TYPE -> {
                if (ctColor != null) {
                    int col = CarriageBoardPresets.parseColor(ctColor.getValue(), carriageType.color());
                    drawSwatch(gui, cx + 100, cy + 91, 14, 14, col);
                }
            }
            case LACQUERED_BOARD -> {
                if (lbBeltCol != null) {
                    int third = (cw - 12) / 3;
                    drawSwatch(gui, cx + third - 15, cy + 97, 14, 14,
                            CarriageBoardPresets.parseColor(lbBeltCol.getValue(), lacqueredBoard.beltColor()));
                    drawSwatch(gui, cx + third + 6 + third - 15, cy + 97, 14, 14,
                            CarriageBoardPresets.parseColor(lbTextCol.getValue(), lacqueredBoard.textColor()));
                    drawSwatch(gui, cx + (third + 6) * 2 + third - 15, cy + 97, 14, 14,
                            CarriageBoardPresets.parseColor(lbPyCol.getValue(), lacqueredBoard.pinyinColor()));
                }
            }
            case CARRIAGE_NO -> {
                if (cnColor != null) {
                    drawSwatch(gui, cx + 112, cy + 47, 14, 14,
                            CarriageBoardPresets.parseColor(cnColor.getValue(), carriageNo.color()));
                }
            }
            case TRAIN_SPEED -> {
                if (tsColor != null) {
                    drawSwatch(gui, cx + 112, cy + 61, 14, 14,
                            CarriageBoardPresets.parseColor(tsColor.getValue(), trainSpeed.color()));
                }
            }
            case MODERN_MARKING -> {
                if (mmColor != null) {
                    drawSwatch(gui, cx + 112, cy + 89, 14, 14,
                            CarriageBoardPresets.parseColor(mmColor.getValue(), modernMarking.color()));
                }
            }
            default -> {}
        }
    }

    private static void drawSwatch(GuiGraphics gui, int x, int y, int w, int h, int rgb) {
        gui.fill(x, y, x + w, y + h, 0xFF000000 | (rgb & 0xFFFFFF));
        gui.renderOutline(x, y, w, h, 0xFFD0D8E4);
    }

    /** Crisp 4x5 pixel flat-front locomotive glyph (gold body + twin headlights). */
    private static void drawLocomotiveBadge(GuiGraphics gui, int x, int y) {
        gui.fill(x, y, x + 4, y + 5, 0xFFF2B94B);
        gui.fill(x + 1, y + 1, x + 3, y + 2, 0xFF1A2230); // windshield
        gui.fill(x, y + 3, x + 1, y + 4, 0xFFFFF5C2);     // left headlight
        gui.fill(x + 3, y + 3, x + 4, y + 4, 0xFFFFF5C2); // right headlight
    }

    /** Crisp 4x5 pixel streamlined EMU/cab nose glyph pointing outward. */
    private static void drawHeadBadge(GuiGraphics gui, int x, int y, boolean faceRight) {
        int col = 0xFF7CE4FF;
        if (faceRight) {
            gui.fill(x, y, x + 2, y + 5, col);
            gui.fill(x + 2, y + 1, x + 3, y + 4, col);
            gui.fill(x + 3, y + 2, x + 4, y + 3, 0xFFE6FAFF);
        } else {
            gui.fill(x + 2, y, x + 4, y + 5, col);
            gui.fill(x + 1, y + 1, x + 2, y + 4, col);
            gui.fill(x, y + 2, x + 1, y + 3, 0xFFE6FAFF);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics gui, int mouseX, int mouseY) {
        // Header title + scan mode summary
        gui.drawString(font, title, 8, 5, 0xFFFFFF, false);
        Component modeBadge;
        if (currentSummary.contraption()) {
            modeBadge = carriageStates.length > 1
                    ? Component.translatable("gui.hexie.carriage_board.mode_contraption_consist",
                            activeCarriageIndex + 1, carriageStates.length,
                            currentSummary.scannedBlocks(), currentSummary.totalEditableTargets())
                    : Component.translatable("gui.hexie.carriage_board.mode_contraption",
                            currentSummary.scannedBlocks(), currentSummary.totalEditableTargets());
        } else {
            modeBadge = Component.translatable(currentSummary.usedSuperGlue()
                            ? "gui.hexie.carriage_board.mode_static_glue"
                            : "gui.hexie.carriage_board.mode_static_bfs",
                    currentSummary.scannedBlocks(), currentSummary.totalEditableTargets());
        }
        gui.drawString(font, modeBadge, 8, 15, 0x90B4D8, false);

        // Train consist bar label + active/clicked indicators drawn crisp over buttons
        if (hasTrainBar()) {
            gui.drawString(font, Component.translatable("gui.hexie.carriage_board.consist_label"),
                    8, HEADER_H + 7, 0x90B4D8, false);
            int pillsStartX = 36 + (trainBarNeedsScroll() ? TRAIN_ARROW_W + 2 : 0);
            int visible = trainBarVisiblePills();
            int visibleEnd = Math.min(carriageStates.length, trainBarScroll + visible);
            int barY = HEADER_H + 3;
            for (int idx = trainBarScroll; idx < visibleEnd; idx++) {
                int pillX = pillsStartX + (idx - trainBarScroll) * (TRAIN_PILL_W + TRAIN_PILL_GAP);
                CarriageDraftState state = carriageStates[idx];
                boolean faceRight = idx == carriageStates.length - 1 && idx > 0;
                if (state.role == CarriageBoardCarriage.Role.LOCOMOTIVE) {
                    drawLocomotiveBadge(gui, faceRight ? pillX + TRAIN_PILL_W - 7 : pillX + 3, barY + 5);
                    gui.fill(pillX + 1, barY, pillX + TRAIN_PILL_W - 1, barY + 1, 0xCCF2B94B);
                } else if (state.role == CarriageBoardCarriage.Role.HEAD) {
                    drawHeadBadge(gui, faceRight ? pillX + TRAIN_PILL_W - 7 : pillX + 3, barY + 5, faceRight);
                    gui.fill(pillX + 1, barY, pillX + TRAIN_PILL_W - 1, barY + 1, 0xCC7CE4FF);
                }
                if (idx == activeCarriageIndex) {
                    gui.fill(pillX + 1, barY + TRAIN_PILL_H - 1, pillX + TRAIN_PILL_W - 1, barY + TRAIN_PILL_H + 1, 0xFF4CA6FF);
                }
                if (idx == menu.initialCarriageIndex) {
                    gui.fill(pillX + TRAIN_PILL_W - 4, barY + 2, pillX + TRAIN_PILL_W - 2, barY + 4, 0xFF5CE08A);
                }
                if (state.isDirty()) {
                    gui.fill(pillX + 2, barY + 2, pillX + 4, barY + 4, 0xFFFFC857);
                }
            }
        }

        // Active category title bar inside content pane
        int topH = topAreaH();
        int cx = SIDEBAR_W + 8;
        int cy = topH + 8;
        int cw = imageWidth - SIDEBAR_W - 14;
        int half = (cw - 6) / 2;
        if (activeCategory == null) {
            gui.drawWordWrap(font, Component.translatable("gui.hexie.carriage_board.no_targets"), cx, cy + 8, cw, 0xD8B480);
            renderFooterStatus(gui);
            return;
        }
        int hits = currentSummary.countFor(activeCategory);
        Component catHeader = Component.translatable(categoryKey(activeCategory))
                .append(Component.literal(" · "))
                .append(Component.translatable("gui.hexie.carriage_board.hits", hits));
        gui.drawString(font, catHeader, cx, cy, hits > 0 ? 0xA8E0B4 : 0xD8B480, false);

        int fy = topH + 22;
        int labelCol = 0xCFD8E3;
        switch (activeCategory) {
            case CARRIAGE_TYPE -> {
                gui.drawString(font, Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_chs"), cx, fy, labelCol, false);
                gui.drawString(font, Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_chs_py"), cx + half + 6, fy, labelCol, false);
                gui.drawString(font, Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_abbr"), cx, fy + 28, labelCol, false);
                gui.drawString(font, Component.translatable("container.hexie.carriage_type_sign_edit_menu.sub_type"), cx + half / 2 + 4, fy + 28, labelCol, false);
                gui.drawString(font, Component.translatable("container.hexie.carriage_type_sign_edit_menu.no"), cx + half + 6, fy + 28, labelCol, false);
                gui.drawString(font, Component.translatable("gui.hexie.carriage_board.color_label"), cx, fy + 80, labelCol, false);
            }
            case LACQUERED_BOARD -> {
                gui.drawString(font, Component.translatable("container.hexie.laquered_board_edit_menu.terminal_chs_l"), cx, fy, labelCol, false);
                gui.drawString(font, Component.translatable("container.hexie.laquered_board_edit_menu.terminal_chs_r"), cx + half + 6, fy, labelCol, false);
                gui.drawString(font, Component.translatable("container.hexie.laquered_board_edit_menu.terminal_pinyin_l"), cx, fy + 28, labelCol, false);
                gui.drawString(font, Component.translatable("container.hexie.laquered_board_edit_menu.terminal_pinyin_r"), cx + half + 6, fy + 28, labelCol, false);
                gui.drawString(font, Component.translatable("container.hexie.laquered_board_edit_menu.train_type"), cx, fy + 56, labelCol, false);
                gui.drawString(font, Component.translatable("container.hexie.laquered_board_edit_menu.no"), cx + half + 6, fy + 56, labelCol, false);
                int third = (cw - 12) / 3;
                gui.drawString(font, Component.translatable("gui.hexie.carriage_board.belt_color"), cx, fy + 86, labelCol, false);
                gui.drawString(font, Component.translatable("gui.hexie.carriage_board.text_color"), cx + third + 6, fy + 86, labelCol, false);
                gui.drawString(font, Component.translatable("gui.hexie.carriage_board.pinyin_color"), cx + (third + 6) * 2, fy + 86, labelCol, false);
            }
            case CARRIAGE_NO -> {
                gui.drawString(font, Component.translatable("gui.hexie.carriage_board.carriage_no_label"), cx, fy + 2, labelCol, false);
                gui.drawString(font, Component.translatable("gui.hexie.carriage_board.color_label"), cx, fy + 36, labelCol, false);
            }
            case TRAIN_SPEED -> {
                gui.drawString(font, Component.translatable("gui.hexie.carriage_board.speed_label"), cx, fy, labelCol, false);
                gui.drawString(font, Component.translatable("gui.hexie.carriage_board.color_label"), cx, fy + 50, labelCol, false);
                gui.drawString(font, Component.literal("X / Y"), cx, fy + 129, 0x90A0B4, false);
            }
            case MODERN_MARKING -> {
                if (modernMarking.type25zMode()) {
                    gui.drawString(font, Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_chs"), cx, fy + 20, labelCol, false);
                    gui.drawString(font, Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_chs_py"), cx + half + 6, fy + 20, labelCol, false);
                    gui.drawString(font, Component.translatable("container.hexie.carriage_type_sign_edit_menu.type_abbr"), cx, fy + 48, labelCol, false);
                    gui.drawString(font, Component.translatable("container.hexie.carriage_type_sign_edit_menu.sub_type"), cx + half / 2 + 4, fy + 48, labelCol, false);
                    gui.drawString(font, Component.translatable("container.hexie.carriage_type_sign_edit_menu.no"), cx + half + 6, fy + 48, labelCol, false);
                    gui.drawString(font, Component.translatable("gui.hexie.carriage_board.color_label"), cx, fy + 78, labelCol, false);
                } else {
                    gui.drawString(font, Component.translatable("gui.hexie.carriage_marking.number"), cx, fy + 18, labelCol, false);
                    gui.drawString(font, Component.translatable("gui.hexie.carriage_marking.chinese"), cx, fy + 46, labelCol, false);
                    gui.drawString(font, Component.translatable("gui.hexie.carriage_marking.english"), cx + half + 6, fy + 46, labelCol, false);
                    gui.drawString(font, Component.translatable("gui.hexie.carriage_board.color_label"), cx, fy + 78, labelCol, false);
                }
            }
            case PANEL_TEXT -> {
                gui.drawString(font, Component.translatable("item.hexie.panel_text"), cx, fy + 2, labelCol, false);
                gui.drawString(font, Component.translatable("gui.hexie.panel_text.size"), cx, fy + 36, labelCol, false);
                gui.drawString(font, Component.translatable("gui.hexie.panel_text.spacing"), cx + 128, fy + 36, labelCol, false);
                gui.drawString(font, Component.translatable("gui.hexie.panel_text.font"), cx, fy + 70, labelCol, false);
                gui.drawString(font, Component.translatable("gui.hexie.carriage_board.panel_text_hint"), cx, fy + 106, 0x90A0B4, false);
            }
            case ELECTRONIC_NUMBER -> {
                gui.drawString(font, Component.translatable("gui.hexie.carriage_number.title"), cx, fy + 2, labelCol, false);
                gui.drawString(font, Component.translatable("gui.hexie.carriage_board.electronic_hint"), cx, fy + 40, 0x90A0B4, false);
            }
            case HEAD_NUMBER -> {
                if (currentSummary.ss7dHeadCount() > 0) {
                    int ss7dY = currentSummary.crh2HeadCount() > 0 ? fy + 30 : fy;
                    gui.drawString(font, Component.translatable("gui.hexie.ss7d_bureau"), cx, ss7dY + 22, labelCol, false);
                    gui.drawString(font, Component.translatable("gui.hexie.ss7d_depot"), cx + half + 6, ss7dY + 22, labelCol, false);
                }
            }
            case ENDFACE_25G -> {
                if (endFaceSubTab == 0) {
                    gui.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.depot"), cx, fy + 20, labelCol, false);
                    gui.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.capacity"), cx + half + 6, fy + 20, labelCol, false);
                    gui.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.tare"), cx, fy + 47, labelCol, false);
                    gui.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.load"), cx + half + 6, fy + 47, labelCol, false);
                    gui.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.total_length"), cx, fy + 74, labelCol, false);
                    gui.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.conv_length"), cx + half + 6, fy + 74, labelCol, false);

                    int endCount = visibleEndFace25gCount();
                    int gap = 6;
                    int endBoxW = endCount == 1 ? half : Math.max(36, (cw - gap * (endCount - 1)) / endCount);
                    for (int i = 0; i < endCount; i++) {
                        Component endLabel = endCount == 1
                                ? Component.translatable("gui.hexie.carriage25g_endface.end_number")
                                : Component.translatable("gui.hexie.carriage_board.endface_25g_end_n", i + 1);
                        gui.drawString(font, endLabel, cx + i * (endBoxW + gap), fy + 101, labelCol, false);
                    }
                    gui.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.emblem_color"), cx, fy + 130, labelCol, false);
                } else {
                    int dateW = Math.max(70, (cw - 28) * 3 / 5);
                    gui.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.repair_date"), cx + 22, fy + 23, 0xFFAEB4C0, false);
                    gui.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.repair_unit"), cx + 28 + dateW, fy + 23, 0xFFAEB4C0, false);
                    for (int i = 0; i < EndFace25gData.REPAIR_ROWS; i++) {
                        gui.drawString(font, ENDFACE_25G_REPAIR_ROWS[i], cx + 2, fy + 38 + i * 21, 0xFFE86A60, false);
                    }
                    gui.drawString(font, Component.translatable("gui.hexie.carriage25g_endface.empty_hint"), cx, fy + 144, 0x90A0B4, false);
                }
            }
            case APPEARANCE -> {
                int rowY = fy;
                if (currentSummary.mid25zCount() > 0) {
                    gui.drawString(font, Component.translatable("gui.hexie.carriage_board.appearance_25z_mid"), cx, rowY + 2, labelCol, false);
                    rowY += 36;
                }
                if (currentSummary.window25zCount() > 0) {
                    gui.drawString(font, Component.translatable("gui.hexie.carriage_board.appearance_25z_win"), cx, rowY + 2, labelCol, false);
                    rowY += 36;
                }
                if (currentSummary.ss7dCarportCount() > 0) {
                    gui.drawString(font, Component.translatable("gui.hexie.carriage_board.appearance_ss7d"), cx, rowY + 2, labelCol, false);
                }
            }
            case BOGEY -> {
                gui.drawString(font, Component.translatable("gui.hexie.carriage_board.bogey_height_label"), cx, fy + 1, labelCol, false);

                List<BogeyEntryData> entries = bogey.entries();
                int count = entries.size();
                int maxCards = bogeyVisibleCards();
                int maxScroll = Math.max(0, count - maxCards);
                Component listHeader = count <= 1
                        ? Component.translatable("gui.hexie.carriage_board.bogey_list_single")
                        : Component.translatable(maxScroll > 0
                                ? "gui.hexie.carriage_board.bogey_list_multi_scroll"
                                : "gui.hexie.carriage_board.bogey_list_multi", count);
                gui.drawString(font, listHeader, cx, fy + 40, 0x90B4D8, false);

                int visibleEnd = Math.min(count, bogeyScroll + maxCards);
                for (int idx = bogeyScroll; idx < visibleEnd; idx++) {
                    BogeyEntryData entry = entries.get(idx);
                    int cardY = fy + BOGEY_LIST_OFFSET_Y + (idx - bogeyScroll) * (BOGEY_CARD_H + BOGEY_CARD_GAP);
                    gui.drawString(font, bogeyCardTitle(idx, count, entry), cx + 6, cardY + 6,
                            entry.nearest() ? 0x8ED0FF : 0xE6EEF8, false);
                    gui.drawString(font, Component.translatable("gui.hexie.carriage_board.bogey_offset_label"),
                            cx + 6, cardY + 21, 0xA8B6C8, false);
                }
            }
        }

        // Footer selected count or transient apply feedback
        renderFooterStatus(gui);
    }

    private void renderFooterStatus(GuiGraphics gui) {
        if (statusFeedback != null && System.currentTimeMillis() < statusFeedbackUntilMs) {
            gui.drawString(font, statusFeedback, 128, imageHeight - FOOTER_H + 10, 0x7CE89B, false);
            return;
        }
        int selectedCount = Integer.bitCount(applyMask & visibleCategoryMask);
        gui.drawString(font, Component.translatable("gui.hexie.carriage_board.selected_count", selectedCount),
                128, imageHeight - FOOTER_H + 10, 0xB8C6D8, false);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static String categoryKey(CarriageBoardCategory category) {
        return switch (category) {
            case CARRIAGE_TYPE -> "gui.hexie.carriage_board.cat.carriage_type";
            case LACQUERED_BOARD -> "gui.hexie.carriage_board.cat.lacquered_board";
            case CARRIAGE_NO -> "gui.hexie.carriage_board.cat.carriage_no";
            case TRAIN_SPEED -> "gui.hexie.carriage_board.cat.train_speed";
            case MODERN_MARKING -> "gui.hexie.carriage_board.cat.modern_marking";
            case PANEL_TEXT -> "gui.hexie.carriage_board.cat.panel_text";
            case ELECTRONIC_NUMBER -> "gui.hexie.carriage_board.cat.electronic_number";
            case HEAD_NUMBER -> "gui.hexie.carriage_board.cat.head_number";
            case ENDFACE_25G -> "gui.hexie.carriage_board.cat.endface_25g";
            case APPEARANCE -> "gui.hexie.carriage_board.cat.appearance";
            case BOGEY -> "gui.hexie.carriage_board.cat.bogey";
        };
    }

    private static final class IntSlider extends AbstractSliderButton {
        private final int min;
        private final int max;
        private final java.util.function.IntFunction<Component> labelFormatter;
        private final java.util.function.IntConsumer onChange;
        private int currentValue;

        IntSlider(int x, int y, int width, int height, int min, int max, int initial,
                java.util.function.IntFunction<Component> labelFormatter,
                java.util.function.IntConsumer onChange) {
            super(x, y, width, height, Component.empty(),
                    max > min ? (double) (Mth.clamp(initial, min, max) - min) / (double) (max - min) : 0.0);
            this.min = min;
            this.max = max;
            this.labelFormatter = labelFormatter;
            this.onChange = onChange;
            this.currentValue = Mth.clamp(initial, min, max);
            updateMessage();
        }

        void setIntValue(int val) {
            int clamped = Mth.clamp(val, min, max);
            this.currentValue = clamped;
            this.value = max > min ? (double) (clamped - min) / (double) (max - min) : 0.0;
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(labelFormatter.apply(currentValue));
        }

        @Override
        protected void applyValue() {
            int next = min + (int) Math.round(this.value * (max - min));
            next = Mth.clamp(next, min, max);
            if (next != currentValue) {
                currentValue = next;
                updateMessage();
                onChange.accept(currentValue);
            } else {
                updateMessage();
            }
        }

        @Override
        public void onRelease(double mouseX, double mouseY) {
            super.onRelease(mouseX, mouseY);
            if (max > min) {
                this.value = (double) (currentValue - min) / (double) (max - min);
            }
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            if (keyCode == 263 || keyCode == 262) { // GLFW_KEY_LEFT / GLFW_KEY_RIGHT
                int delta = keyCode == 263 ? -1 : 1;
                int next = Mth.clamp(currentValue + delta, min, max);
                if (next != currentValue) {
                    setIntValue(next);
                    onChange.accept(currentValue);
                }
                return true;
            }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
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
