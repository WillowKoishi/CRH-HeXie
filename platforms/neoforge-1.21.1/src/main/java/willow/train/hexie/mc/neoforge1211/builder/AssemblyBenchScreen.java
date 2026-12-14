package willow.train.hexie.mc.neoforge1211.builder;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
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
    private static final int RIGHT_PLUS_X = 240;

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
    private final MacClassicUi.FloppyDriveAnimator driveAnim = new MacClassicUi.FloppyDriveAnimator();
    private final CreateToFloppyMorphAnimator createMorphAnim = new CreateToFloppyMorphAnimator();
    private final List<StepperHitbox> stepperHitboxes = new ArrayList<>();

    private EditBox titleBox;
    private EditBox trainNameBox;
    private Button ejectBtn;
    private Button clearConflictBtn;
    private Button axisBtn;
    private Button resetOffsetBtn;

    private String draftTitle;
    private String draftTrainName;
    private int floorHeight;
    private int widthX;
    private int heightY;
    private int lengthZ;
    private int offsetX;
    private int offsetY;
    private int offsetZ;
    private boolean xAxis;

    private String syncedTitle;
    private String syncedTrainName;
    private int syncedFloorHeight;
    private int syncedWidthX;
    private int syncedHeightY;
    private int syncedLengthZ;
    private int syncedOffsetX;
    private int syncedOffsetY;
    private int syncedOffsetZ;
    private int lastBeOffsetX;
    private int lastBeOffsetY;
    private int lastBeOffsetZ;
    private boolean syncedXAxis;

    private CarriageAssemblyBench.SlotState slotState;
    private int conflictCount;
    private Component statusComponent = Component.empty();
    private boolean statusOk = true;
    private long statusExpiresAtMs = 0L;
    private BuilderNetworkHandlers.ClientSink sink;

    public AssemblyBenchScreen(AssemblyBenchMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        menu.observeMedia(slot -> {
            ItemStack stack = slot.getItem(0);
            driveAnim.observe(stack);
            prefab = HarmonyMediaItem.hasPrefabSchematic(stack);
            mediaSummary = stack.getItem() instanceof HarmonyMediaItem media ? media.readRef(stack) : null;
        });
        this.imageWidth = AssemblyBenchMenu.GUI_WIDTH;
        this.imageHeight = AssemblyBenchMenu.GUI_HEIGHT;
        this.inventoryLabelX = AssemblyBenchMenu.INV_START_X;
        this.inventoryLabelY = MacClassicUi.INV_WIN_Y + 1;
        this.draftTitle = menu.initialTitle();
        this.draftTrainName = menu.initialTrainName();
        this.floorHeight = menu.initialFloorHeight();
        this.widthX = menu.initialWidthX();
        this.heightY = menu.initialHeightY();
        this.lengthZ = menu.initialLengthZ();
        this.offsetX = menu.initialOffsetX();
        this.offsetY = menu.initialOffsetY();
        this.offsetZ = menu.initialOffsetZ();
        this.xAxis = menu.initialXAxis();
        this.syncedTitle = this.draftTitle;
        this.syncedTrainName = this.draftTrainName;
        this.syncedFloorHeight = this.floorHeight;
        this.syncedWidthX = this.widthX;
        this.syncedHeightY = this.heightY;
        this.syncedLengthZ = this.lengthZ;
        this.syncedOffsetX = this.offsetX;
        this.syncedOffsetY = this.offsetY;
        this.syncedOffsetZ = this.offsetZ;
        this.lastBeOffsetX = this.offsetX;
        this.lastBeOffsetY = this.offsetY;
        this.lastBeOffsetZ = this.offsetZ;
        this.syncedXAxis = this.xAxis;
        this.slotState = menu.initialSlotState();
        this.conflictCount = menu.initialConflictCount();
    }

    @Override
    protected void init() {
        super.init();
        stepperHitboxes.clear();
        int x = leftPos;
        int y = topPos;

        // Row 1: Carriage Title | Train Name | Axis
        int titleX = Math.min(74, 30 + font.width(Component.translatable("gui.hexie.assembly_bench.label_title")));
        titleBox = new EditBox(font, x + titleX, y + ROW1_Y, 143 - titleX, 14,
                Component.translatable("gui.hexie.assembly_bench.carriage_title"));
        titleBox.setMaxLength(AssemblyBenchMenu.MAX_TITLE_LENGTH);
        titleBox.setFilter(value -> value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= AssemblyBenchMenu.MAX_TITLE_LENGTH);
        titleBox.setValue(draftTitle == null ? "" : draftTitle);
        titleBox.setResponder(val -> draftTitle = val);
        addRenderableWidget(titleBox);

        Component trainLabel = Component.translatable("gui.hexie.media.train_name");
        int trainX = Math.min(206, 154 + font.width(trainLabel));
        trainNameBox = new EditBox(font, x + trainX, y + ROW1_Y, 270 - trainX, 14, trainLabel);
        trainNameBox.setMaxLength(TrainName.MAX_LENGTH);
        trainNameBox.setHint(Component.translatable("gui.hexie.media.untitled"));
        trainNameBox.setValue(draftTrainName);
        trainNameBox.setResponder(val -> draftTrainName = val);
        addRenderableWidget(trainNameBox);

        axisBtn = addRenderableWidget(new MacClassicUi.MacButton(
                x + 275, y + ROW1_Y, 45, 14,
                axisButtonLabel(),
                b -> {
                    xAxis = !xAxis;
                    b.setMessage(axisButtonLabel());
                    sendBenchConfigNow();
                },
                false));

        // Row 2: Floor Height (10..30) + Default 24 | Capture Width X (3..9)
        addStepper(LEFT_STEP_X, ROW2_Y,
                () -> floorHeight = Math.max(CarriageAssemblyBench.MIN_FLOOR_HEIGHT, floorHeight - 1),
                () -> floorHeight = Math.min(CarriageAssemblyBench.MAX_FLOOR_HEIGHT, floorHeight + 1),
                dir -> floorHeight = Math.max(CarriageAssemblyBench.MIN_FLOOR_HEIGHT,
                        Math.min(CarriageAssemblyBench.MAX_FLOOR_HEIGHT, floorHeight + dir)));
        addRenderableWidget(new MacClassicUi.MacButton(
                x + 114, y + ROW2_Y, 38, STEP_H,
                Component.translatable("gui.hexie.assembly_bench.default_24"),
                b -> floorHeight = CarriageAssemblyBench.DEFAULT_FLOOR_HEIGHT,
                false));

        addStepper(RIGHT_STEP_X, ROW2_Y,
                () -> widthX = Math.max(CarriageAssemblyBench.MIN_WIDTH_X, widthX - 1),
                () -> widthX = Math.min(CarriageAssemblyBench.MAX_WIDTH_X, widthX + 1),
                dir -> widthX = Math.max(CarriageAssemblyBench.MIN_WIDTH_X,
                        Math.min(CarriageAssemblyBench.MAX_WIDTH_X, widthX + dir)));

        // Row 3: Capture Height Y (3..12) | Capture Length Z (4..48)
        addStepper(LEFT_STEP_X, ROW3_Y,
                () -> heightY = Math.max(CarriageAssemblyBench.MIN_HEIGHT_Y, heightY - 1),
                () -> heightY = Math.min(CarriageAssemblyBench.MAX_HEIGHT_Y, heightY + 1),
                dir -> heightY = Math.max(CarriageAssemblyBench.MIN_HEIGHT_Y,
                        Math.min(CarriageAssemblyBench.MAX_HEIGHT_Y, heightY + dir)));

        addStepper(RIGHT_STEP_X, ROW3_Y,
                () -> lengthZ = Math.max(CarriageAssemblyBench.MIN_LENGTH_Z, lengthZ - 2),
                () -> lengthZ = Math.min(CarriageAssemblyBench.MAX_LENGTH_Z, lengthZ + 2),
                dir -> lengthZ = Math.max(CarriageAssemblyBench.MIN_LENGTH_Z,
                        Math.min(CarriageAssemblyBench.MAX_LENGTH_Z, lengthZ + dir * 2)));

        // Row 4: Bench-local Capture Offsets X / Y / Z (-16..+16, live immediate updates) + Reset
        addOffsetStepper(OFF_X_STEP, ROW4_Y, dir -> nudgeOffset(dir, 0, 0));
        addOffsetStepper(OFF_Y_STEP, ROW4_Y, dir -> nudgeOffset(0, dir, 0));
        addOffsetStepper(OFF_Z_STEP, ROW4_Y, dir -> nudgeOffset(0, 0, dir));

        resetOffsetBtn = addRenderableWidget(new MacClassicUi.MacButton(
                x + 275, y + ROW4_Y, 45, STEP_H,
                Component.translatable("gui.hexie.assembly_bench.reset_offset"),
                b -> resetOffsetNow(),
                false));

        // Row 5: Classic Action buttons (Clear Conflicts, Pack & Eject, pulsing Classic Blue Save)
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
                b -> sendBenchConfigNow(),
                true));

        refreshActionButtons();

        sink = new BuilderNetworkHandlers.ClientSink() {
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
                floorHeight = Math.max(CarriageAssemblyBench.MIN_FLOOR_HEIGHT,
                        Math.min(CarriageAssemblyBench.MAX_FLOOR_HEIGHT, nextFloorH));
                widthX = Math.max(CarriageAssemblyBench.MIN_WIDTH_X,
                        Math.min(CarriageAssemblyBench.MAX_WIDTH_X, nextW));
                heightY = Math.max(CarriageAssemblyBench.MIN_HEIGHT_Y,
                        Math.min(CarriageAssemblyBench.MAX_HEIGHT_Y, nextH));
                lengthZ = Math.max(CarriageAssemblyBench.MIN_LENGTH_Z,
                        Math.min(CarriageAssemblyBench.MAX_LENGTH_Z, nextL));
                offsetX = clampOffset(nextOffX);
                offsetY = clampOffset(nextOffY);
                offsetZ = clampOffset(nextOffZ);
                xAxis = nextXAxis;
                syncedFloorHeight = floorHeight;
                syncedWidthX = widthX;
                syncedHeightY = heightY;
                syncedLengthZ = lengthZ;
                syncedOffsetX = offsetX;
                syncedOffsetY = offsetY;
                syncedOffsetZ = offsetZ;
                lastBeOffsetX = offsetX;
                lastBeOffsetY = offsetY;
                lastBeOffsetZ = offsetZ;
                syncedXAxis = xAxis;
                if (axisBtn != null) {
                    axisBtn.setMessage(axisButtonLabel());
                }
                if (nextTitle != null) {
                    syncedTitle = nextTitle;
                    if (titleBox != null && !titleBox.isFocused()) {
                        draftTitle = nextTitle;
                        titleBox.setValue(nextTitle);
                    }
                }
                syncedTrainName = nextTrainName;
                if (trainNameBox != null && !trainNameBox.isFocused()) {
                    draftTrainName = nextTrainName;
                    trainNameBox.setValue(nextTrainName);
                }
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
        };
        BuilderNetworkHandlers.setClientSink(sink);
    }

    private Component axisButtonLabel() {
        return Component.literal(xAxis ? "X " : "Z ").append(Component.translatable(xAxis
                ? "gui.hexie.assembly_bench.axis_ew" : "gui.hexie.assembly_bench.axis_ns"));
    }

    private static int clampOffset(int value) {
        return Math.max(CarriageAssemblyBench.MIN_OFFSET, Math.min(CarriageAssemblyBench.MAX_OFFSET, value));
    }

    private static String formatSignedOffset(int value) {
        return value > 0 ? ("+" + value) : Integer.toString(value);
    }

    private void nudgeOffset(int dx, int dy, int dz) {
        int step = hasShiftDown() ? 4 : 1;
        int nextX = clampOffset(offsetX + dx * step);
        int nextY = clampOffset(offsetY + dy * step);
        int nextZ = clampOffset(offsetZ + dz * step);
        if (nextX == offsetX && nextY == offsetY && nextZ == offsetZ) {
            return;
        }
        offsetX = nextX;
        offsetY = nextY;
        offsetZ = nextZ;
        refreshActionButtons();
        sendBenchConfigImmediateOffset();
    }

    private void resetOffsetNow() {
        if (offsetX == 0 && offsetY == 0 && offsetZ == 0) {
            return;
        }
        offsetX = 0;
        offsetY = 0;
        offsetZ = 0;
        refreshActionButtons();
        sendBenchConfigImmediateOffset();
    }

    private void sendBenchConfigNow() {
        sendBenchConfig(false);
    }

    private void sendBenchConfigImmediateOffset() {
        sendBenchConfig(true);
    }

    private void sendBenchConfig(boolean immediateOffsetOnly) {
        String currentTitle = titleBox != null ? titleBox.getValue() : (draftTitle == null ? "" : draftTitle);
        draftTitle = currentTitle;
        syncedTitle = currentTitle;
        syncedTrainName = draftTrainName;
        syncedFloorHeight = floorHeight;
        syncedWidthX = widthX;
        syncedHeightY = heightY;
        syncedLengthZ = lengthZ;
        syncedOffsetX = offsetX;
        syncedOffsetY = offsetY;
        syncedOffsetZ = offsetZ;
        syncedXAxis = xAxis;
        BuilderNetworkHandlers.sendBenchConfig(
                menu.containerId, menu.benchPos(), currentTitle, floorHeight, widthX, heightY, lengthZ, xAxis,
                draftTrainName, offsetX, offsetY, offsetZ, immediateOffsetOnly);
    }

    private void flushBenchConfigIfDirty() {
        String currentTitle = titleBox != null ? titleBox.getValue() : (draftTitle == null ? "" : draftTitle);
        boolean dirty = !currentTitle.equals(syncedTitle)
                || !draftTrainName.equals(syncedTrainName)
                || floorHeight != syncedFloorHeight
                || widthX != syncedWidthX
                || heightY != syncedHeightY
                || lengthZ != syncedLengthZ
                || offsetX != syncedOffsetX
                || offsetY != syncedOffsetY
                || offsetZ != syncedOffsetZ
                || xAxis != syncedXAxis;
        if (dirty) {
            sendBenchConfigNow();
        }
    }

    private void refreshActionButtons() {
        if (ejectBtn != null) {
            ejectBtn.active = slotState == CarriageAssemblyBench.SlotState.LOADED_EDITING;
        }
        if (clearConflictBtn != null) {
            clearConflictBtn.active = conflictCount > 0
                    || slotState == CarriageAssemblyBench.SlotState.CONFLICT_BLOCKED;
        }
        if (resetOffsetBtn != null) {
            resetOffsetBtn.active = offsetX != 0 || offsetY != 0 || offsetZ != 0;
        }
    }

    private void addStepper(int relX, int relY, Runnable onDec, Runnable onInc, IntConsumer onScrollStep) {
        addRenderableWidget(new MacClassicUi.MacButton(leftPos + relX, topPos + relY, 14, STEP_H, Component.literal("-"), b -> onDec.run(), false));
        addRenderableWidget(new MacClassicUi.MacButton(leftPos + relX + (LEFT_PLUS_X - LEFT_STEP_X), topPos + relY, 14, STEP_H, Component.literal("+"), b -> onInc.run(), false));
        stepperHitboxes.add(new StepperHitbox(relX, relY, (LEFT_PLUS_X - LEFT_STEP_X) + 14, STEP_H, onScrollStep));
    }

    private void addOffsetStepper(int relX, int relY, IntConsumer onStep) {
        addRenderableWidget(new MacClassicUi.MacButton(leftPos + relX, topPos + relY, OFF_BTN_W, STEP_H, Component.literal("-"), b -> onStep.accept(-1), false));
        addRenderableWidget(new MacClassicUi.MacButton(leftPos + relX + OFF_PLUS_DX, topPos + relY, OFF_BTN_W, STEP_H, Component.literal("+"), b -> onStep.accept(1), false));
        stepperHitboxes.add(new StepperHitbox(relX, relY, OFF_PLUS_DX + OFF_BTN_W, STEP_H, onStep));
    }

    private void rejectUnsupportedItem(ItemStack attempted) {
        Component msg = Component.translatable("gui.hexie.mac.unsupported_floppy_only");
        driveAnim.triggerUnsupportedReject(attempted, msg, "0F0003");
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
            boolean liveXAxis = AssemblyBenchMenu.isXAxis(b.benchFacing());
            int beOffX = clampOffset(b.offsetX());
            int beOffY = clampOffset(b.offsetY());
            int beOffZ = clampOffset(b.offsetZ());
            boolean offsetChanged = beOffX != lastBeOffsetX
                    || beOffY != lastBeOffsetY
                    || beOffZ != lastBeOffsetZ;
            if (b.slotState() != slotState || b.lastConflicts().size() != conflictCount
                    || liveXAxis != syncedXAxis || offsetChanged) {
                slotState = b.slotState();
                conflictCount = b.lastConflicts().size();
                if (liveXAxis != syncedXAxis) {
                    xAxis = liveXAxis;
                    syncedXAxis = liveXAxis;
                    if (axisBtn != null) axisBtn.setMessage(axisButtonLabel());
                }
                if (offsetChanged) {
                    lastBeOffsetX = beOffX;
                    lastBeOffsetY = beOffY;
                    lastBeOffsetZ = beOffZ;
                    offsetX = beOffX;
                    offsetY = beOffY;
                    offsetZ = beOffZ;
                    syncedOffsetX = offsetX;
                    syncedOffsetY = offsetY;
                    syncedOffsetZ = offsetZ;
                }
                refreshActionButtons();
            }
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (overwriteConfirmOpen) {
            if (button == 0) {
                ConfirmDialogLayout layout = computeConfirmDialogLayout();
                if (isInRect(mouseX, mouseY, layout.yesX(), layout.btnY(), CONFIRM_YES_BTN_W, CONFIRM_BTN_H)) {
                    playUiClickSound();
                    int requiredClicks = overwriteConfirmKind == BuilderNetworkHandlers.CONFIRM_KIND_CREATE_CONVERT ? 1 : 2;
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
                rejectUnsupportedItem(carried);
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
                        rejectUnsupportedItem(offhand);
                        return true;
                    }
                }
                for (int i = 0; i < 9; i++) {
                    if (minecraft.options.keyHotbarSlots[i].matches(keyCode, scanCode)) {
                        ItemStack hot = minecraft.player.getInventory().getItem(i);
                        if (!hot.isEmpty() && !AssemblyBenchMenu.isAcceptedDriveItem(hot)
                                && !CreateSchematicBridge.isEmptyCreateSchematic(hot)) {
                            rejectUnsupportedItem(hot);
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
            List<FormattedCharSequence> lines,
            int textStartY, int yesX, int noX, int btnY) {}

    private ConfirmDialogLayout computeConfirmDialogLayout() {
        Component msg = Component.translatable(
                overwriteConfirmKind == BuilderNetworkHandlers.CONFIRM_KIND_CREATE_CONVERT
                        ? "gui.hexie.assembly_bench.create_confirm_message"
                        : "gui.hexie.assembly_bench.overwrite_confirm_message");
        List<FormattedCharSequence> lines = font.split(msg, CONFIRM_DIALOG_W - 24);
        int textHeight = Math.max(1, lines.size()) * 11;
        int dh = Math.max(76, 16 + textHeight + 12 + CONFIRM_BTN_H + 12);
        int dx = leftPos + MacClassicUi.SCREEN_X + (MacClassicUi.SCREEN_W - CONFIRM_DIALOG_W) / 2;
        int dy = topPos + MacClassicUi.SCREEN_Y + (MacClassicUi.SCREEN_H - dh) / 2;
        int textStartY = dy + 16;
        int btnY = dy + dh - CONFIRM_BTN_H - 11;
        int totalBtnW = CONFIRM_YES_BTN_W + CONFIRM_BTN_GAP + CONFIRM_NO_BTN_W;
        int yesX = dx + (CONFIRM_DIALOG_W - totalBtnW) / 2;
        int noX = yesX + CONFIRM_YES_BTN_W + CONFIRM_BTN_GAP;
        return new ConfirmDialogLayout(dx, dy, CONFIRM_DIALOG_W, dh, lines, textStartY, yesX, noX, btnY);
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

            int ty = layout.textStartY();
            for (FormattedCharSequence line : layout.lines()) {
                int lw = font.width(line);
                gui.drawString(font, line, dx + (dw - lw) / 2, ty, MacClassicUi.COL_INK, false);
                ty += 11;
            }

            boolean yesHovered = isInRect(mouseX, mouseY, layout.yesX(), layout.btnY(), CONFIRM_YES_BTN_W, CONFIRM_BTN_H);
            boolean noHovered = isInRect(mouseX, mouseY, layout.noX(), layout.btnY(), CONFIRM_NO_BTN_W, CONFIRM_BTN_H);
            Component yesLabel = overwriteConfirmKind == BuilderNetworkHandlers.CONFIRM_KIND_CREATE_CONVERT
                    ? Component.translatable("gui.hexie.assembly_bench.overwrite_confirm_yes")
                    : Component.translatable(overwriteConfirmClicks == 0
                            ? "gui.hexie.assembly_bench.overwrite_confirm_yes_2"
                            : "gui.hexie.assembly_bench.overwrite_confirm_yes_1");

            MacClassicUi.drawMacButton(gui, font,
                    layout.yesX(), layout.btnY(), CONFIRM_YES_BTN_W, CONFIRM_BTN_H,
                    yesLabel,
                    true, yesHovered, false);
            MacClassicUi.drawMacButton(gui, font,
                    layout.noX(), layout.btnY(), CONFIRM_NO_BTN_W, CONFIRM_BTN_H,
                    Component.translatable("gui.hexie.assembly_bench.overwrite_confirm_no"),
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
            if (slot.hasItem() && !prefab && driveAnim.medium.present()) {
                driveAnim.medium.draw(gui, slot.x, slot.y, 16);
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
                gui, font, x, y, mood, faceCaption, sadCode, driveAnim.sadStartMs(), driveAnim, createMorphAnim);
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

        drawCenteredInk(gui, Integer.toString(floorHeight), LEFT_VAL_X + VAL_BOX_W / 2, ROW2_Y + 3);
        drawCenteredInk(gui, Integer.toString(heightY), LEFT_VAL_X + VAL_BOX_W / 2, ROW3_Y + 3);
        drawCenteredInk(gui, Integer.toString(widthX), RIGHT_VAL_X + VAL_BOX_W / 2, ROW2_Y + 3);
        drawCenteredInk(gui, Integer.toString(lengthZ), RIGHT_VAL_X + VAL_BOX_W / 2, ROW3_Y + 3);

        drawCenteredInk(gui, formatSignedOffset(offsetX), OFF_X_STEP + OFF_VAL_DX + OFF_VAL_W / 2, ROW4_Y + 3);
        drawCenteredInk(gui, formatSignedOffset(offsetY), OFF_Y_STEP + OFF_VAL_DX + OFF_VAL_W / 2, ROW4_Y + 3);
        drawCenteredInk(gui, formatSignedOffset(offsetZ), OFF_Z_STEP + OFF_VAL_DX + OFF_VAL_W / 2, ROW4_Y + 3);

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
        if (driveAnim.hasPreview()) driveAnim.medium.sample();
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
