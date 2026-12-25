package willow.train.hexie.mc.neoforge1211.builder;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.IntConsumer;
import javax.annotation.Nullable;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.builder.blueprint.BlueprintTableService.BlueprintEntry;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.consist.model.TrainName;
import willow.train.hexie.mc.neoforge1211.base.TextInputScreen;
import willow.train.hexie.mc.neoforge1211.builder.BuilderMessages.Offset;
import willow.train.hexie.mc.neoforge1211.builder.BuilderMessages.Settings;

/** Classic Mac construction panel with a mechanical floppy drive. */
public final class AssemblyBenchScreen extends TextInputScreen<AssemblyBenchMenu> {
    private static final int ROW1_Y = 43;
    private static final int ROW2_Y = 60;
    private static final int ROW3_Y = 77;
    private static final int ROW4_Y = 94;
    private static final int ROW5_Y = 113;

    private static final int LEFT_STEP_X = 56;
    private static final int LEFT_VAL_X = 72;
    private static final int LEFT_PLUS_X = 96;

    private static final int RIGHT_STEP_X = 200;
    private static final int RIGHT_VAL_X = 216;

    private static final int OFF_X_STEP = 71;
    private static final int OFF_Y_STEP = 137;
    private static final int OFF_Z_STEP = 203;
    private static final int OFF_BTN_W = 12;
    private static final int OFF_VAL_W = 24;
    private static final int OFF_VAL_DX = OFF_BTN_W + 1;
    private static final int OFF_PLUS_DX = OFF_VAL_DX + OFF_VAL_W + 1;

    private static final int VAL_BOX_W = 22;
    private static final int STEP_H = 14;
    private static final int CONFIRM_DIALOG_W = 248;
    private static final int CONFIRM_YES_BTN_W = 88;
    private static final int CONFIRM_NO_BTN_W = 64;
    private static final int CONFIRM_BTN_H = 16;
    private static final int CONFIRM_BTN_GAP = 16;

    private record StepperHitbox(int x, int y, int w, int h, IntConsumer onStep) {}

    private boolean overwriteConfirmOpen;
    private int overwriteConfirmRequestId;
    private int overwriteConfirmClicks;
    private int overwriteConfirmKind;

    private StorageMediaRef mediaSummary;
    private boolean prefab;
    private final DriveMediaAnimation driveAnim = new DriveMediaAnimation(DriveMediaAnimation.Style.CLASSIC);
    private final CreateToFloppyMorphAnimator createMorphAnim = new CreateToFloppyMorphAnimator();
    private final List<StepperHitbox> stepperHitboxes = new ArrayList<>();

    private MediaEditBox titleBox;
    private MediaEditBox trainNameBox;
    private Button ejectBtn;
    private Button clearConflictBtn;
    private Button axisBtn;
    private Button resetOffsetBtn;

    private final BenchDraft draft;
    private final BuilderNetworkHandlers.ClientSink sink = new BenchEvents();

    private CarriageAssemblyBench.SlotState slotState;
    private int conflictCount;
    private Component statusComponent = Component.empty();
    private boolean statusOk = true;
    private long statusExpiresAtMs = 0L;

    public AssemblyBenchScreen(AssemblyBenchMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        draft = new BenchDraft(menu);
        menu.observeMedia(slot -> {
            var stack = slot.getItem(0);
            var summary = stack.getItem() instanceof HarmonyMediaItem media ? media.readRef(stack) : null;
            boolean nextPrefab = HarmonyMediaItem.hasPrefabSchematic(stack);
            if (driveAnim.present() && !stack.isEmpty()
                    && (nextPrefab != prefab || !Objects.equals(mediaSummary, summary))) draft.replacedMedia();
            driveAnim.observe(stack);
            prefab = nextPrefab;
            mediaSummary = summary;
        });
        this.imageWidth = AssemblyBenchMenu.GUI_WIDTH;
        this.imageHeight = AssemblyBenchMenu.GUI_HEIGHT;
        this.inventoryLabelX = AssemblyBenchMenu.INV_START_X;
        this.inventoryLabelY = MacClassicUi.INV_WIN_Y + 1;
        this.slotState = menu.initialSlotState();
        this.conflictCount = menu.initialConflictCount();
    }

    @Override
    protected void init() {
        super.init();
        stepperHitboxes.clear();
        addNamesAndAxis(leftPos, topPos);
        addDimensions(leftPos, topPos);
        addOffsets(leftPos, topPos);
        addActions(leftPos, topPos);
        refreshActionButtons();
        BuilderNetworkHandlers.setClientSink(sink);
    }

    private void addNamesAndAxis(int x, int y) {
        int titleX = Math.min(74, 30 + font.width(Component.translatable("gui.hexie.assembly_bench.label_title")));
        titleBox = new MediaEditBox(font, x + titleX, y + ROW1_Y, 143 - titleX, 14,
                Component.translatable("gui.hexie.assembly_bench.carriage_title"));
        titleBox.limitText(AssemblyBenchMenu.MAX_TITLE_LENGTH, AssemblyBenchMenu.MAX_TITLE_LENGTH);
        titleBox.setValue(draft.title);
        titleBox.setResponder(val -> draft.title = val);
        addRenderableWidget(titleBox);

        Component trainLabel = Component.translatable("gui.hexie.media.train_name");
        int trainX = Math.min(206, 154 + font.width(trainLabel));
        trainNameBox = new MediaEditBox(font, x + trainX, y + ROW1_Y, 270 - trainX, 14, trainLabel);
        trainNameBox.limitText(TrainName.MAX_UTF8_BYTES, TrainName.MAX_LENGTH);
        trainNameBox.setHint(Component.translatable("gui.hexie.media.untitled"));
        trainNameBox.setValue(draft.trainName);
        trainNameBox.setResponder(val -> draft.trainName = val);
        addRenderableWidget(trainNameBox);

        axisBtn = addRenderableWidget(new MacClassicUi.MacButton(
                x + 275, y + ROW1_Y, 45, 14,
                axisButtonLabel(),
                b -> {
                    draft.xAxis = !draft.xAxis;
                    b.setMessage(axisButtonLabel());
                    sendBenchConfig(false);
                },
                false));
    }

    private void addDimensions(int x, int y) {
        addStepper(LEFT_STEP_X, ROW2_Y, dir -> draft.floor = Math.clamp(draft.floor + dir,
                CarriageAssemblyBench.MIN_FLOOR_HEIGHT, CarriageAssemblyBench.MAX_FLOOR_HEIGHT));
        addRenderableWidget(new MacClassicUi.MacButton(
                x + 114, y + ROW2_Y, 38, STEP_H,
                Component.translatable("gui.hexie.assembly_bench.default_24"),
                b -> draft.floor = CarriageAssemblyBench.DEFAULT_FLOOR_HEIGHT,
                false));
        addStepper(RIGHT_STEP_X, ROW2_Y, dir -> draft.width = Math.clamp(draft.width + dir,
                CarriageAssemblyBench.MIN_WIDTH_X, CarriageAssemblyBench.MAX_WIDTH_X));
        addStepper(LEFT_STEP_X, ROW3_Y, dir -> draft.height = Math.clamp(draft.height + dir,
                CarriageAssemblyBench.MIN_HEIGHT_Y, CarriageAssemblyBench.MAX_HEIGHT_Y));
        addStepper(RIGHT_STEP_X, ROW3_Y, dir -> draft.length = Math.clamp(draft.length + dir * 2,
                CarriageAssemblyBench.MIN_LENGTH_Z, CarriageAssemblyBench.MAX_LENGTH_Z));
    }

    private void addOffsets(int x, int y) {
        addOffsetStepper(OFF_X_STEP, ROW4_Y, dir -> nudgeOffset(dir, 0, 0));
        addOffsetStepper(OFF_Y_STEP, ROW4_Y, dir -> nudgeOffset(0, dir, 0));
        addOffsetStepper(OFF_Z_STEP, ROW4_Y, dir -> nudgeOffset(0, 0, dir));

        resetOffsetBtn = addRenderableWidget(new MacClassicUi.MacButton(
                x + 275, y + ROW4_Y, 45, STEP_H,
                Component.translatable("gui.hexie.assembly_bench.reset_offset"),
                b -> setOffset(Offset.ZERO),
                false));
    }

    private void addActions(int x, int y) {
        clearConflictBtn = addRenderableWidget(new MacClassicUi.MacButton(
                x + 158, y + ROW5_Y, 42, 15,
                Component.translatable("gui.hexie.assembly_bench.clear_conflicts"),
                b -> BuilderNetworkHandlers.sendBenchClearConflicts(menu.containerId, menu.benchPos()),
                false));

        ejectBtn = addRenderableWidget(new MacClassicUi.MacButton(
                x + 204, y + ROW5_Y, 62, 15,
                Component.translatable("gui.hexie.assembly_bench.pack_eject"),
                b -> {
                    flushBenchConfigIfDirty();
                    BuilderNetworkHandlers.sendBenchEject(menu.containerId, menu.benchPos());
                },
                false));

        addRenderableWidget(new MacClassicUi.MacButton(
                x + 272, y + ROW5_Y, 48, 15,
                Component.translatable("gui.hexie.assembly_bench.save"),
                b -> sendBenchConfig(false),
                true));
    }

    private final class BenchEvents implements BuilderNetworkHandlers.ClientSink {
        @Override public void onBlueprintList(List<BlueprintEntry> entries) {}

        @Override
        public void onStatusMessage(boolean success, Component message) {
            statusOk = success;
            statusComponent = message == null ? Component.empty() : message;
            statusExpiresAtMs = System.currentTimeMillis() + 6000L;
            if (!success) {
                driveAnim.triggerErrorSadMac(statusComponent, "0F0001");
            }
        }

        @Override
        public void onBenchState(CarriageAssemblyBench.SlotState nextState, int nextConflicts,
                                 String nextTitle, int nextFloorH, int nextW, int nextH, int nextL,
                                 boolean nextXAxis, String nextTrainName,
                                 int nextOffX, int nextOffY, int nextOffZ) {
            slotState = nextState != null ? nextState : CarriageAssemblyBench.SlotState.EMPTY;
            conflictCount = Math.max(0, nextConflicts);
            String title = nextTitle == null ? draft.title : AssemblyBenchMenu.clampTitle(nextTitle);
            draft.receive(slotState, Settings.edit(title,
                    nextFloorH, nextW, nextH, nextL, nextXAxis, nextTrainName,
                    new Offset(nextOffX, nextOffY, nextOffZ)));
            if (!titleBox.getValue().equals(draft.title)) titleBox.setValue(draft.title);
            if (!trainNameBox.getValue().equals(draft.trainName)) trainNameBox.setValue(draft.trainName);
            axisBtn.setMessage(axisButtonLabel());
            refreshActionButtons();
        }

        @Override
        public void onBenchOverwriteConfirm(int containerId, BlockPos benchPos, int requestId, int occupiedCount,
                                            int confirmKind) {
            if (containerId != menu.containerId || !menu.benchPos().equals(benchPos)) {
                return;
            }
            overwriteConfirmOpen = true;
            overwriteConfirmRequestId = requestId;
            overwriteConfirmClicks = 0;
            overwriteConfirmKind = confirmKind;
            if (titleBox != null) titleBox.setFocused(false);
            if (trainNameBox != null) trainNameBox.setFocused(false);
            setFocused(null);
        }

        @Override
        public void onBenchCreateMorph(int containerId, BlockPos benchPos) {
            if (containerId != menu.containerId || !menu.benchPos().equals(benchPos)) {
                return;
            }
            ItemStack floppyIcon = menu.floppyStack().isEmpty()
                    ? new ItemStack(NeoForgeBuilderRegistries.HARMONY_FLOPPY.get())
                    : menu.floppyStack().copyWithCount(1);
            createMorphAnim.startRandom(CreateSchematicBridge.createDisplaySchematicIcon(), floppyIcon);
        }
    }

    private Component axisButtonLabel() {
        return Component.literal(draft.xAxis ? "X " : "Z ").append(Component.translatable(draft.xAxis
                ? "gui.hexie.assembly_bench.axis_ew" : "gui.hexie.assembly_bench.axis_ns"));
    }

    private static String formatSignedOffset(int value) {
        return value > 0 ? ("+" + value) : Integer.toString(value);
    }

    private void nudgeOffset(int dx, int dy, int dz) {
        int step = hasShiftDown() ? 4 : 1;
        var offset = draft.offset;
        setOffset(new Offset(offset.x() + dx * step, offset.y() + dy * step, offset.z() + dz * step));
    }

    private void setOffset(Offset next) {
        if (next.equals(draft.offset)) return;
        draft.offset = next;
        refreshActionButtons();
        sendBenchConfig(true);
    }

    private void sendBenchConfig(boolean quiet) {
        BuilderNetworkHandlers.sendBenchConfig(menu.containerId, menu.benchPos(), draft.submit(), quiet);
    }

    private void flushBenchConfigIfDirty() {
        if (draft.dirty()) sendBenchConfig(false);
    }

    private void refreshActionButtons() {
        ejectBtn.active = slotState == CarriageAssemblyBench.SlotState.LOADED_EDITING;
        clearConflictBtn.active = conflictCount > 0 || slotState == CarriageAssemblyBench.SlotState.CONFLICT_BLOCKED;
        resetOffsetBtn.active = !draft.offset.equals(Offset.ZERO);
    }

    private void addStepper(int x, int y, IntConsumer step) {
        addStepper(x, y, 14, LEFT_PLUS_X - LEFT_STEP_X, step);
    }

    private void addOffsetStepper(int x, int y, IntConsumer step) {
        addStepper(x, y, OFF_BTN_W, OFF_PLUS_DX, step);
    }

    private void addStepper(int x, int y, int width, int spacing, IntConsumer step) {
        addRenderableWidget(new MacClassicUi.MacButton(leftPos + x, topPos + y, width, STEP_H,
                Component.literal("-"), b -> step.accept(-1), false));
        addRenderableWidget(new MacClassicUi.MacButton(leftPos + x + spacing, topPos + y, width, STEP_H,
                Component.literal("+"), b -> step.accept(1), false));
        stepperHitboxes.add(new StepperHitbox(x, y, spacing + width, STEP_H, step));
    }

    private void rejectUnsupportedItem() {
        Component msg = Component.translatable("gui.hexie.mac.unsupported_floppy_only");
        driveAnim.triggerUnsupportedReject(msg);
        statusOk = false;
        statusComponent = msg;
        statusExpiresAtMs = System.currentTimeMillis() + 5000L;
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        if (minecraft != null && minecraft.level != null
                && minecraft.level.getBlockEntity(menu.benchPos()) instanceof CarriageAssemblyBenchBlockEntity be) {
            var b = be.bench();
            boolean previousAxis = draft.xAxis;
            draft.observeGeometry(b);
            if (previousAxis != draft.xAxis) axisBtn.setMessage(axisButtonLabel());
            slotState = b.slotState();
            conflictCount = b.lastConflicts().size();
            refreshActionButtons();
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (overwriteConfirmOpen) {
            if (button == 0) {
                ConfirmDialogLayout layout = computeConfirmDialogLayout();
                if (isInRect(mouseX, mouseY, layout.yesX(), layout.btnY(), layout.yesW(), CONFIRM_BTN_H)) {
                    playUiClickSound();
                    int requiredClicks = overwriteConfirmKind == BuilderNetworkHandlers.CONFIRM_KIND_OVERWRITE_TWO_CLICK ? 2 : 1;
                    if (++overwriteConfirmClicks >= requiredClicks) {
                        resolveOverwriteConfirm(true);
                    }
                } else if (isInRect(mouseX, mouseY, layout.noX(), layout.btnY(), CONFIRM_NO_BTN_W, CONFIRM_BTN_H)) {
                    playUiClickSound();
                    resolveOverwriteConfirm(false);
                }
            }
            return true;
        }

        double relX = mouseX - leftPos;
        double relY = mouseY - topPos;

        // The physical eject pin must use the same server transaction as Pack & Eject.
        if (button == 0 && MacClassicUi.isInEjectPinhole(relX, relY)) {
            if (slotState == CarriageAssemblyBench.SlotState.LOADED_EDITING) {
                flushBenchConfigIfDirty();
                BuilderNetworkHandlers.sendBenchEject(menu.containerId, menu.benchPos());
            }
            return true;
        }

        boolean overDriveSlot = hoveredSlot != null && hoveredSlot.index == 0;
        boolean overDriveArea = MacClassicUi.isInDriveBay(relX, relY);

        if ((overDriveSlot || overDriveArea) && (button == 0 || button == 1)) {
            ItemStack carried = menu.getCarried();
            if (!carried.isEmpty() && !AssemblyBenchMenu.isAcceptedDriveItem(carried)
                    && !CreateSchematicBridge.isEmptyCreateSchematic(carried)) {
                rejectUnsupportedItem();
                return true;
            }
            if (slotState == CarriageAssemblyBench.SlotState.LOADED_EDITING) {
                flushBenchConfigIfDirty();
            }
            if (!overDriveSlot && overDriveArea && !menu.slots.isEmpty()) {
                slotClicked(menu.slots.get(0), 0, button, hasShiftDown() ? ClickType.QUICK_MOVE : ClickType.PICKUP);
                return true;
            }
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (overwriteConfirmOpen) {
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (overwriteConfirmOpen) {
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (overwriteConfirmOpen) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE
                    || keyCode == GLFW.GLFW_KEY_ENTER
                    || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                playUiClickSound();
                resolveOverwriteConfirm(false);
            }
            return true;
        }

        if ((titleBox == null || !titleBox.isFocused())
                && (trainNameBox == null || !trainNameBox.isFocused())
                && hoveredSlot != null && hoveredSlot.index == 0) {
            if (minecraft != null && minecraft.player != null) {
                if (minecraft.options.keySwapOffhand.matches(keyCode, scanCode)) {
                    ItemStack offhand = minecraft.player.getOffhandItem();
                    if (!offhand.isEmpty() && !AssemblyBenchMenu.isAcceptedDriveItem(offhand)
                            && !CreateSchematicBridge.isEmptyCreateSchematic(offhand)) {
                        rejectUnsupportedItem();
                        return true;
                    }
                }
                for (int i = 0; i < 9; i++) {
                    if (minecraft.options.keyHotbarSlots[i].matches(keyCode, scanCode)) {
                        ItemStack hot = minecraft.player.getInventory().getItem(i);
                        if (!hot.isEmpty() && !AssemblyBenchMenu.isAcceptedDriveItem(hot)
                                && !CreateSchematicBridge.isEmptyCreateSchematic(hot)) {
                            rejectUnsupportedItem();
                            return true;
                        }
                    }
                }
            }
            if (slotState == CarriageAssemblyBench.SlotState.LOADED_EDITING) {
                flushBenchConfigIfDirty();
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (overwriteConfirmOpen) {
            return true;
        }
        return super.charTyped(codePoint, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (overwriteConfirmOpen) {
            return true;
        }
        int dir = scrollY > 0 ? 1 : (scrollY < 0 ? -1 : 0);
        if (dir != 0) {
            double rx = mouseX - leftPos;
            double ry = mouseY - topPos;
            for (StepperHitbox hb : stepperHitboxes) {
                if (rx >= hb.x() && rx <= hb.x() + hb.w() && ry >= hb.y() && ry <= hb.y() + hb.h()) {
                    hb.onStep().accept(dir);
                    return true;
                }
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void removed() {
        overwriteConfirmOpen = false;
        overwriteConfirmRequestId = 0;
        overwriteConfirmClicks = 0;
        overwriteConfirmKind = 0;
        createMorphAnim.stop();
        super.removed();
        BuilderNetworkHandlers.clearClientSink(sink);
    }

    private void resolveOverwriteConfirm(boolean confirmed) {
        if (!overwriteConfirmOpen) return;
        int reqId = overwriteConfirmRequestId;
        overwriteConfirmOpen = false;
        overwriteConfirmRequestId = 0;
        overwriteConfirmClicks = 0;
        overwriteConfirmKind = 0;
        BuilderNetworkHandlers.sendBenchOverwriteResponse(menu.containerId, menu.benchPos(), reqId, confirmed);
    }

    private void playUiClickSound() {
        if (minecraft != null) {
            minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0f));
        }
    }

    private static boolean isInRect(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private record ConfirmDialogLayout(
            int dx, int dy, int dw, int dh,
            @Nullable Component title, int titleY,
            List<FormattedCharSequence> lines,
            int textStartY, int yesX, int yesW, int noX, int btnY) {}

    private ConfirmDialogLayout computeConfirmDialogLayout() {
        boolean missingBlocks = overwriteConfirmKind == BuilderNetworkHandlers.CONFIRM_KIND_MISSING_BLOCKS;
        Component dialogTitle = missingBlocks
                ? Component.translatable("gui.hexie.assembly_bench.missing_blocks_confirm_title")
                : null;
        Component msg = Component.translatable(switch (overwriteConfirmKind) {
            case BuilderNetworkHandlers.CONFIRM_KIND_CREATE_CONVERT ->
                    "gui.hexie.assembly_bench.create_confirm_message";
            case BuilderNetworkHandlers.CONFIRM_KIND_MISSING_BLOCKS ->
                    "gui.hexie.assembly_bench.missing_blocks_confirm_message";
            default -> "gui.hexie.assembly_bench.overwrite_confirm_message";
        });
        List<FormattedCharSequence> lines = font.split(msg, CONFIRM_DIALOG_W - 24);
        int textHeight = Math.max(1, lines.size()) * 11;
        int topPadding = dialogTitle != null ? 28 : 16;
        int minHeight = dialogTitle != null ? 82 : 76;
        int dh = Math.max(minHeight, topPadding + textHeight + 12 + CONFIRM_BTN_H + 12);
        int dx = leftPos + MacClassicUi.SCREEN_X + (MacClassicUi.SCREEN_W - CONFIRM_DIALOG_W) / 2;
        int dy = topPos + MacClassicUi.SCREEN_Y + (MacClassicUi.SCREEN_H - dh) / 2;
        int titleY = dy + 13;
        int textStartY = dy + topPadding;
        int btnY = dy + dh - CONFIRM_BTN_H - 11;
        int yesW = missingBlocks ? CONFIRM_NO_BTN_W : CONFIRM_YES_BTN_W;
        int totalBtnW = yesW + CONFIRM_BTN_GAP + CONFIRM_NO_BTN_W;
        int yesX = dx + (CONFIRM_DIALOG_W - totalBtnW) / 2;
        int noX = yesX + yesW + CONFIRM_BTN_GAP;
        return new ConfirmDialogLayout(
                dx, dy, CONFIRM_DIALOG_W, dh, dialogTitle, titleY, lines, textStartY, yesX, yesW, noX, btnY);
    }

    private void renderOverwriteConfirmDialog(GuiGraphics gui, int mouseX, int mouseY) {
        ConfirmDialogLayout layout = computeConfirmDialogLayout();
        gui.pose().pushPose();
        gui.pose().translate(0.0f, 0.0f, 400.0f);
        try {
            gui.fill(0, 0, width, height, 0x88000000);

            int dx = layout.dx();
            int dy = layout.dy();
            int dw = layout.dw();
            int dh = layout.dh();

            gui.fill(dx + 3, dy + 3, dx + dw + 3, dy + dh + 3, 0xA0000000);
            gui.fill(dx, dy, dx + dw, dy + dh, MacClassicUi.COL_WINDOW_BG);
            gui.renderOutline(dx, dy, dw, dh, MacClassicUi.COL_INK);
            gui.renderOutline(dx + 2, dy + 2, dw - 4, dh - 4, MacClassicUi.COL_INK);

            if (layout.title() != null) {
                int tw = font.width(layout.title());
                gui.drawString(font, layout.title(), dx + (dw - tw) / 2, layout.titleY(), MacClassicUi.COL_ALERT_RED, false);
            }

            int ty = layout.textStartY();
            for (FormattedCharSequence line : layout.lines()) {
                int lw = font.width(line);
                gui.drawString(font, line, dx + (dw - lw) / 2, ty, MacClassicUi.COL_INK, false);
                ty += 11;
            }

            boolean yesHovered = isInRect(mouseX, mouseY, layout.yesX(), layout.btnY(), layout.yesW(), CONFIRM_BTN_H);
            boolean noHovered = isInRect(mouseX, mouseY, layout.noX(), layout.btnY(), CONFIRM_NO_BTN_W, CONFIRM_BTN_H);
            Component yesLabel = overwriteConfirmKind == BuilderNetworkHandlers.CONFIRM_KIND_OVERWRITE_TWO_CLICK
                    ? Component.translatable(overwriteConfirmClicks == 0
                            ? "gui.hexie.assembly_bench.overwrite_confirm_yes_2"
                            : "gui.hexie.assembly_bench.overwrite_confirm_yes_1")
                    : Component.translatable("gui.hexie.assembly_bench.overwrite_confirm_yes");
            Component noLabel = overwriteConfirmKind == BuilderNetworkHandlers.CONFIRM_KIND_MISSING_BLOCKS
                    ? Component.translatable("gui.hexie.assembly_bench.missing_blocks_confirm_no")
                    : Component.translatable("gui.hexie.assembly_bench.overwrite_confirm_no");

            MacClassicUi.drawMacButton(gui, font,
                    layout.yesX(), layout.btnY(), layout.yesW(), CONFIRM_BTN_H,
                    yesLabel,
                    true, yesHovered, false);
            MacClassicUi.drawMacButton(gui, font,
                    layout.noX(), layout.btnY(), CONFIRM_NO_BTN_W, CONFIRM_BTN_H,
                    noLabel,
                    true, noHovered, true);
        } finally {
            gui.pose().popPose();
        }
    }

    private static boolean isCompactInvSlotCoord(int slotX, int slotY) {
        return slotX >= MacClassicUi.INV_START_X
                && slotX < MacClassicUi.INV_START_X + 9 * MacClassicUi.INV_SLOT_STEP
                && slotY >= MacClassicUi.INV_START_Y
                && slotY < MacClassicUi.INV_START_Y + MacClassicUi.HOTBAR_OFFSET_Y + MacClassicUi.INV_SLOT_STEP;
    }

    @Override
    protected boolean isHovering(int x, int y, int width, int height, double mouseX, double mouseY) {
        if (width == 16 && height == 16 && isCompactInvSlotCoord(x, y)) {
            double rx = mouseX - leftPos;
            double ry = mouseY - topPos;
            return rx >= x - 1 && rx < x + MacClassicUi.INV_SLOT_INNER + 1
                    && ry >= y - 1 && ry < y + MacClassicUi.INV_SLOT_INNER + 1;
        }
        return super.isHovering(x, y, width, height, mouseX, mouseY);
    }

    @Override
    protected void renderSlotHighlight(GuiGraphics gui, Slot slot, int mouseX, int mouseY, float partialTick) {
        if (slot.index >= 1) {
            if (slot.isHighlightable()) {
                int col = getSlotColor(slot.index);
                gui.fillGradient(RenderType.guiOverlay(),
                        slot.x, slot.y,
                        slot.x + MacClassicUi.INV_SLOT_INNER, slot.y + MacClassicUi.INV_SLOT_INNER,
                        col, col, 0);
            }
            return;
        }
        super.renderSlotHighlight(gui, slot, mouseX, mouseY, partialTick);
    }

    @Override
    protected void renderSlot(GuiGraphics gui, Slot slot) {
        if (slot.index == 0) {
            if (driveAnim.isInserting() || driveAnim.isEjecting()) return;
            if (slot.hasItem() && !prefab && driveAnim.present()) {
                driveAnim.draw(gui, slot.x, slot.y, 16);
                return;
            }
        } else if (slot.index >= 1) {
            float scale = MacClassicUi.INV_SLOT_INNER / 16.0f;
            gui.pose().pushPose();
            gui.pose().translate(slot.x, slot.y, 0.0f);
            gui.pose().scale(scale, scale, scale);
            gui.pose().translate(-slot.x, -slot.y, 0.0f);
            try {
                super.renderSlot(gui, slot);
            } finally {
                gui.pose().popPose();
            }
            return;
        }
        super.renderSlot(gui, slot);
    }

    @Override
    protected void renderBg(GuiGraphics gui, float partialTick, int mouseX, int mouseY) {
        int x = leftPos;
        int y = topPos;
        ItemStack floppy = menu.floppyStack();

        boolean hasMedia = !floppy.isEmpty() || slotState == CarriageAssemblyBench.SlotState.LOADED_EDITING;
        boolean conflictBlocked = slotState == CarriageAssemblyBench.SlotState.CONFLICT_BLOCKED;
        boolean sadActive = driveAnim.isSadActive() || conflictBlocked;
        double relX = mouseX - x;
        double relY = mouseY - y;
        boolean driveHovered = MacClassicUi.isInDriveBay(relX, relY);
        boolean ejectBtnHovered = MacClassicUi.isInEjectPinhole(relX, relY);

        String menuRight = driveAnim.isSadActive() ? ("ERR " + driveAnim.sadHexCode())
                : (conflictBlocked ? "CONFLICT"
                : (driveAnim.isInserting() ? "LOADING..."
                : (driveAnim.isEjecting() ? "EJECTING..."
                : (hasMedia ? "DISK READY" : "NO DISK"))));

        MacClassicUi.renderChassisAndDesktop(
                gui, font, x, y,
                title, menuRight,
                Component.translatable("gui.hexie.assembly_bench.window_title"),
                playerInventoryTitle,
                sadActive, driveAnim, hasMedia, driveHovered, ejectBtnHovered);

        // Classic value boxes inside upper CRT window (Rows 2, 3, 4)
        MacClassicUi.drawValueBox(gui, x + LEFT_VAL_X, y + ROW2_Y, VAL_BOX_W, STEP_H);
        MacClassicUi.drawValueBox(gui, x + LEFT_VAL_X, y + ROW3_Y, VAL_BOX_W, STEP_H);
        MacClassicUi.drawValueBox(gui, x + RIGHT_VAL_X, y + ROW2_Y, VAL_BOX_W, STEP_H);
        MacClassicUi.drawValueBox(gui, x + RIGHT_VAL_X, y + ROW3_Y, VAL_BOX_W, STEP_H);
        MacClassicUi.drawValueBox(gui, x + OFF_X_STEP + OFF_VAL_DX, y + ROW4_Y, OFF_VAL_W, STEP_H);
        MacClassicUi.drawValueBox(gui, x + OFF_Y_STEP + OFF_VAL_DX, y + ROW4_Y, OFF_VAL_W, STEP_H);
        MacClassicUi.drawValueBox(gui, x + OFF_Z_STEP + OFF_VAL_DX, y + ROW4_Y, OFF_VAL_W, STEP_H);

        // Left CRT companion: inserted media, morph animation, or the idle/error face
        MacClassicUi.FaceMood mood = sadActive ? MacClassicUi.FaceMood.SAD
                : (hasMedia ? MacClassicUi.FaceMood.HAPPY : MacClassicUi.FaceMood.IDLE);
        String faceCaption = driveAnim.isSadActive()
                ? Component.translatable("gui.hexie.mac.sad_label").getString()
                : (conflictBlocked ? Component.translatable("gui.hexie.assembly_bench.badge_conflict", conflictCount).getString()
                : (driveAnim.isInserting() ? Component.translatable("gui.hexie.mac.inserting").getString()
                : (driveAnim.isEjecting() ? Component.translatable("gui.hexie.mac.ejecting").getString()
                : (hasMedia ? Component.translatable("gui.hexie.assembly_bench.badge_editing").getString()
                : Component.translatable("gui.hexie.mac.insert_disk").getString()))));
        String sadCode = driveAnim.isSadActive() ? driveAnim.sadHexCode() : "0F00C0";
        MacClassicUi.renderMacStatusFace(
                gui, font, x, y, mood, faceCaption, sadCode, driveAnim, createMorphAnim);
    }

    @Override
    protected void renderLabels(GuiGraphics gui, int mouseX, int mouseY) {
        gui.drawString(font, Component.translatable("gui.hexie.assembly_bench.label_title"),
                25, ROW1_Y + 3, MacClassicUi.COL_INK, false);
        gui.drawString(font, Component.translatable("gui.hexie.media.train_name"),
                149, ROW1_Y + 3, MacClassicUi.COL_INK, false);

        gui.drawString(font, Component.translatable("gui.hexie.assembly_bench.short_floor"),
                25, ROW2_Y + 3, MacClassicUi.COL_INK, false);
        gui.drawString(font, Component.translatable("gui.hexie.assembly_bench.short_height"),
                25, ROW3_Y + 3, MacClassicUi.COL_INK, false);
        gui.drawString(font, Component.translatable("gui.hexie.assembly_bench.short_width"),
                166, ROW2_Y + 3, MacClassicUi.COL_INK, false);
        gui.drawString(font, Component.translatable("gui.hexie.assembly_bench.short_length"),
                166, ROW3_Y + 3, MacClassicUi.COL_INK, false);

        gui.drawString(font, Component.translatable("gui.hexie.assembly_bench.short_offset"),
                25, ROW4_Y + 3, MacClassicUi.COL_INK, false);
        gui.drawString(font, "X", OFF_X_STEP - 8, ROW4_Y + 3, MacClassicUi.COL_INK, false);
        gui.drawString(font, "Y", OFF_Y_STEP - 8, ROW4_Y + 3, MacClassicUi.COL_INK, false);
        gui.drawString(font, "Z", OFF_Z_STEP - 8, ROW4_Y + 3, MacClassicUi.COL_INK, false);

        drawCenteredInk(gui, Integer.toString(draft.floor), LEFT_VAL_X + VAL_BOX_W / 2, ROW2_Y + 3);
        drawCenteredInk(gui, Integer.toString(draft.height), LEFT_VAL_X + VAL_BOX_W / 2, ROW3_Y + 3);
        drawCenteredInk(gui, Integer.toString(draft.width), RIGHT_VAL_X + VAL_BOX_W / 2, ROW2_Y + 3);
        drawCenteredInk(gui, Integer.toString(draft.length), RIGHT_VAL_X + VAL_BOX_W / 2, ROW3_Y + 3);

        drawCenteredInk(gui, formatSignedOffset(draft.offset.x()), OFF_X_STEP + OFF_VAL_DX + OFF_VAL_W / 2, ROW4_Y + 3);
        drawCenteredInk(gui, formatSignedOffset(draft.offset.y()), OFF_Y_STEP + OFF_VAL_DX + OFF_VAL_W / 2, ROW4_Y + 3);
        drawCenteredInk(gui, formatSignedOffset(draft.offset.z()), OFF_Z_STEP + OFF_VAL_DX + OFF_VAL_W / 2, ROW4_Y + 3);

        // Action bar inline status readout
        String stStr = statusComponent.getString();
        if (!stStr.isEmpty() && System.currentTimeMillis() < statusExpiresAtMs) {
            int col = statusOk ? MacClassicUi.COL_OK_GREEN : MacClassicUi.COL_ALERT_RED;
            gui.drawString(font, font.plainSubstrByWidth(stStr, 130), 25, ROW5_Y + 4, col, false);
        } else {
            Component stateComp = switch (slotState) {
                case EMPTY -> Component.translatable("gui.hexie.assembly_bench.state_empty");
                case LOADED_EDITING -> Component.translatable("gui.hexie.assembly_bench.state_editing");
                case CONFLICT_BLOCKED -> Component.translatable("gui.hexie.assembly_bench.state_conflict", conflictCount);
            };
            int col = slotState == CarriageAssemblyBench.SlotState.CONFLICT_BLOCKED ? MacClassicUi.COL_ALERT_RED
                    : (slotState == CarriageAssemblyBench.SlotState.LOADED_EDITING ? MacClassicUi.COL_OK_GREEN : MacClassicUi.COL_MUTED_INK);
            gui.drawString(font, font.plainSubstrByWidth(stateComp.getString(), 130), 25, ROW5_Y + 4, col, false);
        }

        // Right CRT companion card: floppy drive media summary (fits 78x60 INFO_BOX)
        int infoX = MacClassicUi.INFO_BOX_X + 4;
        int infoW = MacClassicUi.INFO_BOX_W - 8;
        if (mediaSummary != null) {
            StorageMediaRef ref = mediaSummary;
            gui.drawString(font, font.plainSubstrByWidth(
                            Component.translatable("gui.hexie.assembly_bench.slot_title").getString(), infoW),
                    infoX, MacClassicUi.INFO_BOX_Y + 4, MacClassicUi.COL_INK, false);
            gui.fill(infoX, MacClassicUi.INFO_BOX_Y + 14, infoX + infoW, MacClassicUi.INFO_BOX_Y + 15, 0xFFC5D2E0);
            if (!ref.author().isBlank()) {
                gui.drawString(font, font.plainSubstrByWidth(ref.author(), infoW),
                        infoX, MacClassicUi.INFO_BOX_Y + 39, MacClassicUi.COL_INK, false);
            }
            if (ref.isLoaded()) {
                String lbl = ref.title().isBlank() ? ref.archiveHash().hex().substring(0, 8) : ref.title();
                gui.drawString(font, font.plainSubstrByWidth(lbl, infoW),
                        infoX, MacClassicUi.INFO_BOX_Y + 18, MacClassicUi.COL_INK, false);
                gui.drawString(font, font.plainSubstrByWidth(
                                Component.translatable("gui.hexie.blueprint_table.media_summary",
                                        ref.carriageCount(), ref.blockCount()).getString(), infoW),
                        infoX, MacClassicUi.INFO_BOX_Y + 29, MacClassicUi.COL_OK_GREEN, false);
            } else {
                gui.drawString(font, font.plainSubstrByWidth(
                                Component.translatable("gui.hexie.assembly_bench.slot_new_carriage").getString(), infoW),
                        infoX, MacClassicUi.INFO_BOX_Y + 21, MacClassicUi.COL_OK_GREEN, false);
            }
            gui.drawString(font, "3.5\" 1.44M", infoX, MacClassicUi.INFO_BOX_Y + 49, MacClassicUi.COL_MUTED_INK, false);
        } else {
            gui.drawString(font, font.plainSubstrByWidth(
                            Component.translatable("gui.hexie.assembly_bench.slot_title").getString(), infoW),
                    infoX, MacClassicUi.INFO_BOX_Y + 6, MacClassicUi.COL_INK, false);
            gui.drawString(font, font.plainSubstrByWidth(
                            Component.translatable("gui.hexie.assembly_bench.slot_empty_hint").getString(), infoW),
                    infoX, MacClassicUi.INFO_BOX_Y + 20, MacClassicUi.COL_MUTED_INK, false);
            gui.drawString(font, "↓ Bay", infoX, MacClassicUi.INFO_BOX_Y + 46, 0xFF1D7482, false);
        }
    }

    private void drawCenteredInk(GuiGraphics gui, String text, int cx, int y) {
        gui.drawString(font, text, cx - font.width(text) / 2, y, MacClassicUi.COL_INK, false);
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        driveAnim.sample();
        int bgMouseX = overwriteConfirmOpen ? -1 : mouseX;
        int bgMouseY = overwriteConfirmOpen ? -1 : mouseY;
        super.render(gui, bgMouseX, bgMouseY, partialTick);
        MacClassicUi.renderFloppyAnimation(gui, leftPos, topPos, driveAnim);
        if (driveAnim.isSadActive() && !driveAnim.sadMessage().getString().isEmpty()) {
            MacClassicUi.renderSadMacBanner(gui, font, leftPos, topPos,
                    driveAnim.sadMessage(), driveAnim.sadHexCode());
        }
        if (overwriteConfirmOpen) {
            renderOverwriteConfirmDialog(gui, mouseX, mouseY);
        } else {
            renderTooltip(gui, mouseX, mouseY);
        }
    }
}
