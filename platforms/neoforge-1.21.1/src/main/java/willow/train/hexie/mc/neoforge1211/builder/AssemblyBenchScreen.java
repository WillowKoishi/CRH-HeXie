package willow.train.hexie.mc.neoforge1211.builder;

import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.builder.blueprint.BlueprintTableService.BlueprintEntry;
import willow.train.hexie.builder.carrier.StorageMediaRef;
import willow.train.hexie.mc.neoforge1211.base.TextInputScreen;

/**
 * Pixel-art iMac G3 (Bondi Blue) &amp; Mac OS X 10.1 Puma (Aqua) container screen for the
 * Carriage Assembly Bench (造车台): player inventory and Aqua controls sit inside the upper CRT
 * screen while the center tray-loading optical drive sits below with open/close tray animations
 * and Sad Mac feedback on unsupported items.
 */
public final class AssemblyBenchScreen extends TextInputScreen<AssemblyBenchMenu> {
    private static final int LEFT_STEP_X = 56;
    private static final int LEFT_VAL_X = 72;
    private static final int LEFT_PLUS_X = 96;

    private static final int RIGHT_STEP_X = 200;
    private static final int RIGHT_VAL_X = 216;
    private static final int RIGHT_PLUS_X = 240;

    private static final int VAL_BOX_W = 22;
    private static final int STEP_H = 14;

    private final IMacG3AquaUi.OpticalTrayAnimator trayAnim = new IMacG3AquaUi.OpticalTrayAnimator();

    private EditBox titleBox;
    private Button ejectBtn;
    private Button clearConflictBtn;
    private Button axisBtn;

    private String draftTitle;
    private int floorHeight;
    private int widthX;
    private int heightY;
    private int lengthZ;
    private boolean xAxis;

    private String syncedTitle;
    private int syncedFloorHeight;
    private int syncedWidthX;
    private int syncedHeightY;
    private int syncedLengthZ;
    private boolean syncedXAxis;

    private CarriageAssemblyBench.SlotState slotState;
    private int conflictCount;
    private Component statusComponent = Component.empty();
    private boolean statusOk = true;
    private long statusExpiresAtMs = 0L;
    private BuilderNetworkHandlers.ClientSink sink;

    public AssemblyBenchScreen(AssemblyBenchMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        this.imageWidth = AssemblyBenchMenu.GUI_WIDTH;
        this.imageHeight = AssemblyBenchMenu.GUI_HEIGHT;
        this.inventoryLabelX = AssemblyBenchMenu.INV_START_X;
        this.inventoryLabelY = IMacG3AquaUi.INV_WIN_Y + 1;
        this.draftTitle = menu.initialTitle();
        this.floorHeight = menu.initialFloorHeight();
        this.widthX = menu.initialWidthX();
        this.heightY = menu.initialHeightY();
        this.lengthZ = menu.initialLengthZ();
        this.xAxis = menu.initialXAxis();
        this.syncedTitle = this.draftTitle;
        this.syncedFloorHeight = this.floorHeight;
        this.syncedWidthX = this.widthX;
        this.syncedHeightY = this.heightY;
        this.syncedLengthZ = this.lengthZ;
        this.syncedXAxis = this.xAxis;
        this.slotState = menu.initialSlotState();
        this.conflictCount = menu.initialConflictCount();
    }

    @Override
    protected void init() {
        super.init();
        int x = leftPos;
        int y = topPos;

        trayAnim.observe(menu.floppyStack());

        // Row 1 inside CRT Aqua Window: Carriage Title + X/Z Axis toggle
        titleBox = new EditBox(font, x + 74, y + 44, 134, 14,
                Component.translatable("gui.hexie.assembly_bench.carriage_title"));
        titleBox.setMaxLength(64);
        titleBox.setValue(draftTitle == null ? "" : draftTitle);
        titleBox.setResponder(val -> draftTitle = val);
        addRenderableWidget(titleBox);

        axisBtn = addRenderableWidget(new IMacG3AquaUi.AquaButton(
                x + 240, y + 44, 40, 14,
                axisButtonLabel(),
                b -> {
                    xAxis = !xAxis;
                    b.setMessage(axisButtonLabel());
                    sendBenchConfigNow();
                },
                false));

        // Row 2: Floor Height (10..30) + Default 24 | Capture Width X (3..9)
        addStepper(x + LEFT_STEP_X, y + 62,
                () -> floorHeight = Math.max(CarriageAssemblyBench.MIN_FLOOR_HEIGHT, floorHeight - 1),
                () -> floorHeight = Math.min(CarriageAssemblyBench.MAX_FLOOR_HEIGHT, floorHeight + 1));
        addRenderableWidget(new IMacG3AquaUi.AquaButton(
                x + 114, y + 62, 38, STEP_H,
                Component.translatable("gui.hexie.assembly_bench.default_24"),
                b -> floorHeight = CarriageAssemblyBench.DEFAULT_FLOOR_HEIGHT,
                false));

        addStepper(x + RIGHT_STEP_X, y + 62,
                () -> widthX = Math.max(CarriageAssemblyBench.MIN_WIDTH_X, widthX - 1),
                () -> widthX = Math.min(CarriageAssemblyBench.MAX_WIDTH_X, widthX + 1));

        // Row 3: Capture Height Y (3..12) | Capture Length Z (4..48)
        addStepper(x + LEFT_STEP_X, y + 80,
                () -> heightY = Math.max(CarriageAssemblyBench.MIN_HEIGHT_Y, heightY - 1),
                () -> heightY = Math.min(CarriageAssemblyBench.MAX_HEIGHT_Y, heightY + 1));

        addStepper(x + RIGHT_STEP_X, y + 80,
                () -> lengthZ = Math.max(CarriageAssemblyBench.MIN_LENGTH_Z, lengthZ - 2),
                () -> lengthZ = Math.min(CarriageAssemblyBench.MAX_LENGTH_Z, lengthZ + 2));

        // Row 4: Aqua Action buttons (Clear Conflicts, Pack & Eject, pulsing Aqua Blue Save)
        clearConflictBtn = addRenderableWidget(new IMacG3AquaUi.AquaButton(
                x + 158, y + 100, 42, 15,
                Component.translatable("gui.hexie.assembly_bench.clear_conflicts"),
                b -> BuilderNetworkHandlers.sendBenchClearConflicts(menu.containerId, menu.benchPos()),
                false));

        ejectBtn = addRenderableWidget(new IMacG3AquaUi.AquaButton(
                x + 204, y + 100, 62, 15,
                Component.translatable("gui.hexie.assembly_bench.pack_eject"),
                b -> {
                    flushBenchConfigIfDirty();
                    BuilderNetworkHandlers.sendBenchEject(menu.containerId, menu.benchPos());
                },
                false));

        addRenderableWidget(new IMacG3AquaUi.AquaButton(
                x + 272, y + 100, 48, 15,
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
                    trayAnim.triggerErrorSadMac(statusComponent, "0F0001");
                }
            }

            @Override
            public void onBenchState(CarriageAssemblyBench.SlotState nextState, int nextConflicts,
                                     String nextTitle, int nextFloorH, int nextW, int nextH, int nextL,
                                     boolean nextXAxis) {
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
                xAxis = nextXAxis;
                syncedFloorHeight = floorHeight;
                syncedWidthX = widthX;
                syncedHeightY = heightY;
                syncedLengthZ = lengthZ;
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
                refreshActionButtons();
            }
        };
        BuilderNetworkHandlers.setClientSink(sink);
    }

    private Component axisButtonLabel() {
        return Component.translatable(xAxis
                ? "gui.hexie.assembly_bench.axis_x"
                : "gui.hexie.assembly_bench.axis_z");
    }

    private void sendBenchConfigNow() {
        String currentTitle = titleBox != null ? titleBox.getValue() : (draftTitle == null ? "" : draftTitle);
        draftTitle = currentTitle;
        syncedTitle = currentTitle;
        syncedFloorHeight = floorHeight;
        syncedWidthX = widthX;
        syncedHeightY = heightY;
        syncedLengthZ = lengthZ;
        syncedXAxis = xAxis;
        BuilderNetworkHandlers.sendBenchConfig(
                menu.containerId, menu.benchPos(), currentTitle, floorHeight, widthX, heightY, lengthZ, xAxis);
    }

    private void flushBenchConfigIfDirty() {
        String currentTitle = titleBox != null ? titleBox.getValue() : (draftTitle == null ? "" : draftTitle);
        boolean dirty = !currentTitle.equals(syncedTitle)
                || floorHeight != syncedFloorHeight
                || widthX != syncedWidthX
                || heightY != syncedHeightY
                || lengthZ != syncedLengthZ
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
    }

    private void addStepper(int x, int y, Runnable onDec, Runnable onInc) {
        addRenderableWidget(new IMacG3AquaUi.AquaButton(x, y, 14, STEP_H, Component.literal("-"), b -> onDec.run(), false));
        addRenderableWidget(new IMacG3AquaUi.AquaButton(x + (LEFT_PLUS_X - LEFT_STEP_X), y, 14, STEP_H, Component.literal("+"), b -> onInc.run(), false));
    }

    private void rejectUnsupportedItem() {
        Component msg = Component.translatable("gui.hexie.mac.unsupported_floppy_only");
        trayAnim.triggerUnsupportedReject(msg, "0F0003");
        statusOk = false;
        statusComponent = msg;
        statusExpiresAtMs = System.currentTimeMillis() + 5000L;
    }

    private boolean isOverOpticalTrayOrSled(double relX, double relY) {
        if (IMacG3AquaUi.isInTrayBay(relX, relY)) return true;
        if (trayAnim.isOpenOrOpening()) {
            return relX >= IMacG3AquaUi.TRAY_BAY_X + 12 && relX < IMacG3AquaUi.TRAY_BAY_X + 128
                    && relY >= IMacG3AquaUi.TRAY_BAY_Y + 4 && relY < IMacG3AquaUi.TRAY_BAY_Y + 48;
        }
        return false;
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        trayAnim.observe(menu.floppyStack());
        if (minecraft != null && minecraft.level != null
                && minecraft.level.getBlockEntity(menu.benchPos()) instanceof CarriageAssemblyBenchBlockEntity be) {
            var b = be.bench();
            boolean liveXAxis = AssemblyBenchMenu.isXAxis(b.benchFacing());
            if (b.slotState() != slotState || b.lastConflicts().size() != conflictCount || liveXAxis != syncedXAxis) {
                slotState = b.slotState();
                conflictCount = b.lastConflicts().size();
                if (liveXAxis != syncedXAxis) {
                    xAxis = liveXAxis;
                    syncedXAxis = liveXAxis;
                    if (axisBtn != null) axisBtn.setMessage(axisButtonLabel());
                }
                refreshActionButtons();
            }
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        double relX = mouseX - leftPos;
        double relY = mouseY - topPos;

        // Physical Open/Close Tray Eject button ("⏏") on the optical drive bezel
        if (button == 0 && IMacG3AquaUi.isInTrayOpenButton(relX, relY)) {
            if (slotState == CarriageAssemblyBench.SlotState.LOADED_EDITING) {
                flushBenchConfigIfDirty();
                BuilderNetworkHandlers.sendBenchEject(menu.containerId, menu.benchPos());
            } else {
                trayAnim.toggleManualTray(!menu.floppyStack().isEmpty());
            }
            return true;
        }

        boolean overTraySlot = hoveredSlot != null && hoveredSlot.index == 0;
        boolean overTrayArea = isOverOpticalTrayOrSled(relX, relY);

        if ((overTraySlot || overTrayArea) && (button == 0 || button == 1)) {
            ItemStack carried = menu.getCarried();
            if (!carried.isEmpty() && !AssemblyBenchMenu.isHarmonyFloppy(carried)) {
                rejectUnsupportedItem();
                return true;
            }
            if (slotState == CarriageAssemblyBench.SlotState.LOADED_EDITING) {
                flushBenchConfigIfDirty();
            } else if (carried.isEmpty() && !overTraySlot) {
                // Clicking empty closed/open tray bezel without an item toggles the optical tray open/closed
                trayAnim.toggleManualTray(false);
                return true;
            }
            if (!overTraySlot && overTrayArea && !menu.slots.isEmpty()) {
                slotClicked(menu.slots.get(0), 0, button, hasShiftDown() ? ClickType.QUICK_MOVE : ClickType.PICKUP);
                return true;
            }
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if ((titleBox == null || !titleBox.isFocused())
                && hoveredSlot != null && hoveredSlot.index == 0) {
            if (minecraft != null && minecraft.player != null) {
                if (minecraft.options.keySwapOffhand.matches(keyCode, scanCode)) {
                    ItemStack offhand = minecraft.player.getOffhandItem();
                    if (!offhand.isEmpty() && !AssemblyBenchMenu.isHarmonyFloppy(offhand)) {
                        rejectUnsupportedItem();
                        return true;
                    }
                }
                for (int i = 0; i < 9; i++) {
                    if (minecraft.options.keyHotbarSlots[i].matches(keyCode, scanCode)) {
                        ItemStack hot = minecraft.player.getInventory().getItem(i);
                        if (!hot.isEmpty() && !AssemblyBenchMenu.isHarmonyFloppy(hot)) {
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
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int dir = scrollY > 0 ? 1 : (scrollY < 0 ? -1 : 0);
        if (dir != 0) {
            double rx = mouseX - leftPos;
            double ry = mouseY - topPos;
            if (rx >= LEFT_STEP_X && rx <= LEFT_PLUS_X + 14) {
                if (ry >= 62 && ry <= 62 + STEP_H) {
                    floorHeight = Math.max(CarriageAssemblyBench.MIN_FLOOR_HEIGHT,
                            Math.min(CarriageAssemblyBench.MAX_FLOOR_HEIGHT, floorHeight + dir));
                    return true;
                }
                if (ry >= 80 && ry <= 80 + STEP_H) {
                    heightY = Math.max(CarriageAssemblyBench.MIN_HEIGHT_Y,
                            Math.min(CarriageAssemblyBench.MAX_HEIGHT_Y, heightY + dir));
                    return true;
                }
            }
            if (rx >= RIGHT_STEP_X && rx <= RIGHT_PLUS_X + 14) {
                if (ry >= 62 && ry <= 62 + STEP_H) {
                    widthX = Math.max(CarriageAssemblyBench.MIN_WIDTH_X,
                            Math.min(CarriageAssemblyBench.MAX_WIDTH_X, widthX + dir));
                    return true;
                }
                if (ry >= 80 && ry <= 80 + STEP_H) {
                    lengthZ = Math.max(CarriageAssemblyBench.MIN_LENGTH_Z,
                            Math.min(CarriageAssemblyBench.MAX_LENGTH_Z, lengthZ + dir * 2));
                    return true;
                }
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void removed() {
        super.removed();
        BuilderNetworkHandlers.clearClientSink(sink);
    }

    @Override
    protected void renderSlot(GuiGraphics gui, Slot slot) {
        if (slot.index == 0 && (trayAnim.isClosing() || trayAnim.isOpening())) {
            return;
        }
        super.renderSlot(gui, slot);
    }

    @Override
    protected void renderBg(GuiGraphics gui, float partialTick, int mouseX, int mouseY) {
        int x = leftPos;
        int y = topPos;
        ItemStack floppy = menu.floppyStack();
        trayAnim.observe(floppy);

        boolean hasMedia = !floppy.isEmpty() || slotState == CarriageAssemblyBench.SlotState.LOADED_EDITING;
        boolean conflictBlocked = slotState == CarriageAssemblyBench.SlotState.CONFLICT_BLOCKED;
        boolean sadActive = trayAnim.isSadActive() || conflictBlocked;
        double relX = mouseX - x;
        double relY = mouseY - y;
        boolean trayHovered = isOverOpticalTrayOrSled(relX, relY);
        boolean ejectBtnHovered = IMacG3AquaUi.isInTrayOpenButton(relX, relY);

        String menuRight = trayAnim.isSadActive() ? ("ERR " + trayAnim.sadHexCode())
                : (conflictBlocked ? "CONFLICT"
                : (trayAnim.isClosing() ? "CLOSING..."
                : (trayAnim.isOpening() ? "OPENING..."
                : (hasMedia ? "DISC IN" : (trayAnim.isOpenOrOpening() ? "TRAY OPEN" : "TRAY SHUT")))));

        IMacG3AquaUi.renderChassisAndDesktop(
                gui, font, x, y,
                title, menuRight,
                Component.translatable("gui.hexie.assembly_bench.window_title"),
                playerInventoryTitle,
                sadActive, trayAnim, hasMedia, trayHovered, ejectBtnHovered);

        // Aqua value boxes inside upper CRT window
        IMacG3AquaUi.drawAquaValueBox(gui, x + LEFT_VAL_X, y + 62, VAL_BOX_W, STEP_H);
        IMacG3AquaUi.drawAquaValueBox(gui, x + LEFT_VAL_X, y + 80, VAL_BOX_W, STEP_H);
        IMacG3AquaUi.drawAquaValueBox(gui, x + RIGHT_VAL_X, y + 62, VAL_BOX_W, STEP_H);
        IMacG3AquaUi.drawAquaValueBox(gui, x + RIGHT_VAL_X, y + 80, VAL_BOX_W, STEP_H);

        // Subtle Aqua hairline above action bar
        gui.fill(x + 24, y + 97, x + 324, y + 98, 0xFFC5D2E0);

        // Left CRT companion: pixel-art mini iMac G3 Happy / Idle / Sad face
        IMacG3AquaUi.FaceMood mood = sadActive ? IMacG3AquaUi.FaceMood.SAD
                : (hasMedia ? IMacG3AquaUi.FaceMood.HAPPY : IMacG3AquaUi.FaceMood.IDLE);
        String faceCaption = trayAnim.isSadActive()
                ? Component.translatable("gui.hexie.mac.sad_label").getString()
                : (conflictBlocked ? Component.translatable("gui.hexie.assembly_bench.badge_conflict", conflictCount).getString()
                : (trayAnim.isClosing() ? Component.translatable("gui.hexie.imac.tray_closing").getString()
                : (trayAnim.isOpening() ? Component.translatable("gui.hexie.imac.tray_opening").getString()
                : (hasMedia ? Component.translatable("gui.hexie.assembly_bench.badge_editing").getString()
                : Component.translatable("gui.hexie.imac.tray_ready").getString()))));
        String sadCode = trayAnim.isSadActive() ? trayAnim.sadHexCode() : "0F00C0";
        IMacG3AquaUi.renderIMacStatusFace(gui, font, x, y, mood, faceCaption, sadCode, trayAnim.sadStartMs());
    }

    @Override
    protected void renderLabels(GuiGraphics gui, int mouseX, int mouseY) {
        gui.drawString(font, Component.translatable("gui.hexie.assembly_bench.label_title"),
                25, 47, IMacG3AquaUi.COL_AQUA_INK, false);
        gui.drawString(font, Component.translatable("gui.hexie.assembly_bench.label_axis"),
                215, 47, IMacG3AquaUi.COL_AQUA_INK, false);
        gui.drawString(font, Component.translatable(xAxis
                        ? "gui.hexie.assembly_bench.axis_ew"
                        : "gui.hexie.assembly_bench.axis_ns"),
                284, 47, IMacG3AquaUi.COL_AQUA_MUTED, false);

        gui.drawString(font, Component.translatable("gui.hexie.assembly_bench.short_floor"),
                25, 65, IMacG3AquaUi.COL_AQUA_INK, false);
        gui.drawString(font, Component.translatable("gui.hexie.assembly_bench.short_height"),
                25, 83, IMacG3AquaUi.COL_AQUA_INK, false);
        gui.drawString(font, Component.translatable("gui.hexie.assembly_bench.short_width"),
                166, 65, IMacG3AquaUi.COL_AQUA_INK, false);
        gui.drawString(font, Component.translatable("gui.hexie.assembly_bench.short_length"),
                166, 83, IMacG3AquaUi.COL_AQUA_INK, false);

        drawCenteredInk(gui, Integer.toString(floorHeight), LEFT_VAL_X + VAL_BOX_W / 2, 65);
        drawCenteredInk(gui, Integer.toString(heightY), LEFT_VAL_X + VAL_BOX_W / 2, 83);
        drawCenteredInk(gui, Integer.toString(widthX), RIGHT_VAL_X + VAL_BOX_W / 2, 65);
        drawCenteredInk(gui, Integer.toString(lengthZ), RIGHT_VAL_X + VAL_BOX_W / 2, 83);

        // Action bar inline status readout
        String stStr = statusComponent.getString();
        if (!stStr.isEmpty() && System.currentTimeMillis() < statusExpiresAtMs) {
            int col = statusOk ? IMacG3AquaUi.COL_AQUA_OK : IMacG3AquaUi.COL_AQUA_ALERT;
            gui.drawString(font, font.plainSubstrByWidth(stStr, 130), 25, 104, col, false);
        } else {
            Component stateComp = switch (slotState) {
                case EMPTY -> Component.translatable("gui.hexie.assembly_bench.state_empty");
                case LOADED_EDITING -> Component.translatable("gui.hexie.assembly_bench.state_editing");
                case CONFLICT_BLOCKED -> Component.translatable("gui.hexie.assembly_bench.state_conflict", conflictCount);
            };
            int col = slotState == CarriageAssemblyBench.SlotState.CONFLICT_BLOCKED ? IMacG3AquaUi.COL_AQUA_ALERT
                    : (slotState == CarriageAssemblyBench.SlotState.LOADED_EDITING ? IMacG3AquaUi.COL_AQUA_OK : IMacG3AquaUi.COL_AQUA_MUTED);
            gui.drawString(font, font.plainSubstrByWidth(stateComp.getString(), 130), 25, 104, col, false);
        }

        // Right CRT companion card: optical drive media summary
        int infoX = IMacG3AquaUi.INFO_BOX_X + 4;
        int infoW = IMacG3AquaUi.INFO_BOX_W - 8;
        ItemStack floppy = menu.floppyStack();
        if (floppy.getItem() instanceof HarmonyMediaItem media) {
            StorageMediaRef ref = media.readRef(floppy);
            gui.drawString(font, font.plainSubstrByWidth(
                            Component.translatable("gui.hexie.assembly_bench.slot_title").getString(), infoW),
                    infoX, IMacG3AquaUi.INFO_BOX_Y + 6, IMacG3AquaUi.COL_AQUA_INK, false);
            gui.fill(infoX, IMacG3AquaUi.INFO_BOX_Y + 17, infoX + infoW, IMacG3AquaUi.INFO_BOX_Y + 18, 0xFFC5D2E0);
            if (ref.isLoaded()) {
                String lbl = ref.title().isBlank() ? ref.archiveHash().hex().substring(0, 8) : ref.title();
                gui.drawString(font, font.plainSubstrByWidth(lbl, infoW),
                        infoX, IMacG3AquaUi.INFO_BOX_Y + 23, IMacG3AquaUi.COL_AQUA_INK, false);
                gui.drawString(font, font.plainSubstrByWidth(
                                Component.translatable("gui.hexie.blueprint_table.media_summary",
                                        ref.carriageCount(), ref.blockCount()).getString(), infoW),
                        infoX, IMacG3AquaUi.INFO_BOX_Y + 37, IMacG3AquaUi.COL_AQUA_OK, false);
            } else {
                gui.drawString(font, font.plainSubstrByWidth(
                                Component.translatable("gui.hexie.assembly_bench.slot_new_carriage").getString(), infoW),
                        infoX, IMacG3AquaUi.INFO_BOX_Y + 25, IMacG3AquaUi.COL_AQUA_OK, false);
            }
            gui.drawString(font, "CD-ROM 24x", infoX, IMacG3AquaUi.INFO_BOX_Y + 56, IMacG3AquaUi.COL_AQUA_MUTED, false);
        } else {
            gui.drawString(font, font.plainSubstrByWidth(
                            Component.translatable("gui.hexie.imac.drive_title").getString(), infoW),
                    infoX, IMacG3AquaUi.INFO_BOX_Y + 10, IMacG3AquaUi.COL_AQUA_INK, false);
            gui.drawString(font, font.plainSubstrByWidth(
                            Component.translatable("gui.hexie.assembly_bench.slot_empty_hint").getString(), infoW),
                    infoX, IMacG3AquaUi.INFO_BOX_Y + 25, IMacG3AquaUi.COL_AQUA_MUTED, false);
            gui.drawString(font, "↓ CD Tray", infoX, IMacG3AquaUi.INFO_BOX_Y + 52, 0xFF1D7482, false);
        }
    }

    private void drawCenteredInk(GuiGraphics gui, String text, int cx, int y) {
        gui.drawString(font, text, cx - font.width(text) / 2, y, IMacG3AquaUi.COL_AQUA_INK, false);
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        super.render(gui, mouseX, mouseY, partialTick);
        // Pixel-art tray-loading optical drive open/close animation sliding out of the Bondi Blue chin
        boolean hasMedia = !menu.floppyStack().isEmpty() || slotState == CarriageAssemblyBench.SlotState.LOADED_EDITING;
        IMacG3AquaUi.renderOpticalTrayOverlay(gui, leftPos, topPos, trayAnim, hasMedia);
        // Aqua Sad Mac alert banner when unsupported item is rejected
        if (trayAnim.isSadActive() && !trayAnim.sadMessage().getString().isEmpty()) {
            IMacG3AquaUi.renderSadMacBanner(gui, font, leftPos, topPos,
                    trayAnim.sadMessage(), trayAnim.sadHexCode());
        }
        renderTooltip(gui, mouseX, mouseY);
    }
}
