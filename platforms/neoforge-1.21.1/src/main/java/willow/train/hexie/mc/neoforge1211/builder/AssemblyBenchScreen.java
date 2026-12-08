package willow.train.hexie.mc.neoforge1211.builder;

import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import willow.train.hexie.builder.bench.CarriageAssemblyBench;
import willow.train.hexie.builder.blueprint.BlueprintTableService.BlueprintEntry;
import willow.train.hexie.mc.neoforge1211.base.TextInputScreen;

/**
 * MC 1.21.1 client UI for the Carriage Assembly Bench (造车台):
 * edit carriage title, floor height (10..30), capture box widthX/heightY/lengthZ,
 * pack &amp; eject active Harmony Floppy, and clear pre-expand red conflict overlays
 * with live S2C button/banner refresh and full {@link TextInputScreen} keyboard protection.
 */
public final class AssemblyBenchScreen extends TextInputScreen<AssemblyBenchMenu> {
    private EditBox titleBox;
    private Button ejectBtn;
    private Button clearConflictBtn;
    private String draftTitle;
    private int floorHeight;
    private int widthX;
    private int heightY;
    private int lengthZ;
    private CarriageAssemblyBench.SlotState slotState;
    private int conflictCount;
    private Component statusComponent = Component.empty();
    private boolean statusOk = true;
    private long statusExpiresAtMs = 0L;
    private BuilderNetworkHandlers.ClientSink sink;

    public AssemblyBenchScreen(AssemblyBenchMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        this.imageWidth = 264;
        this.imageHeight = 204;
        this.draftTitle = menu.initialTitle();
        this.floorHeight = menu.initialFloorHeight();
        this.widthX = menu.initialWidthX();
        this.heightY = menu.initialHeightY();
        this.lengthZ = menu.initialLengthZ();
        this.slotState = menu.initialSlotState();
        this.conflictCount = menu.initialConflictCount();
    }

    @Override
    protected void init() {
        super.init();
        int x = leftPos;
        int y = topPos;

        titleBox = new EditBox(font, x + 76, y + 28, 176, 16,
                Component.translatable("gui.hexie.assembly_bench.carriage_title"));
        titleBox.setMaxLength(64);
        titleBox.setValue(draftTitle == null ? "" : draftTitle);
        titleBox.setResponder(val -> draftTitle = val);
        addRenderableWidget(titleBox);

        // Floor height 10..30 (default 24)
        addStepper(x + 120, y + 52, () -> floorHeight = Math.max(CarriageAssemblyBench.MIN_FLOOR_HEIGHT, floorHeight - 1),
                () -> floorHeight = Math.min(CarriageAssemblyBench.MAX_FLOOR_HEIGHT, floorHeight + 1));
        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.assembly_bench.default_24"),
                        b -> floorHeight = CarriageAssemblyBench.DEFAULT_FLOOR_HEIGHT)
                .bounds(x + 206, y + 52, 46, 16).build());

        // Capture box widthX (3..9), heightY (3..12), lengthZ (4..48)
        addStepper(x + 120, y + 74, () -> widthX = Math.max(CarriageAssemblyBench.MIN_WIDTH_X, widthX - 1),
                () -> widthX = Math.min(CarriageAssemblyBench.MAX_WIDTH_X, widthX + 1));
        addStepper(x + 120, y + 96, () -> heightY = Math.max(CarriageAssemblyBench.MIN_HEIGHT_Y, heightY - 1),
                () -> heightY = Math.min(CarriageAssemblyBench.MAX_HEIGHT_Y, heightY + 1));
        addStepper(x + 120, y + 118, () -> lengthZ = Math.max(CarriageAssemblyBench.MIN_LENGTH_Z, lengthZ - 2),
                () -> lengthZ = Math.min(CarriageAssemblyBench.MAX_LENGTH_Z, lengthZ + 2));

        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.assembly_bench.save"), b ->
                BuilderNetworkHandlers.sendBenchConfig(
                        menu.containerId, menu.benchPos(), titleBox.getValue(), floorHeight, widthX, heightY, lengthZ))
                .bounds(x + 12, y + 158, 74, 18).build());

        ejectBtn = addRenderableWidget(Button.builder(Component.translatable("gui.hexie.assembly_bench.pack_eject"), b -> {
            BuilderNetworkHandlers.sendBenchConfig(
                    menu.containerId, menu.benchPos(), titleBox.getValue(), floorHeight, widthX, heightY, lengthZ);
            BuilderNetworkHandlers.sendBenchEject(menu.containerId, menu.benchPos());
        }).bounds(x + 92, y + 158, 96, 18).build());

        clearConflictBtn = addRenderableWidget(Button.builder(Component.translatable("gui.hexie.assembly_bench.clear_conflicts"), b ->
                BuilderNetworkHandlers.sendBenchClearConflicts(menu.containerId, menu.benchPos()))
                .bounds(x + 194, y + 158, 58, 18).build());

        refreshActionButtons();

        sink = new BuilderNetworkHandlers.ClientSink() {
            @Override public void onBlueprintList(List<BlueprintEntry> entries) {}

            @Override
            public void onStatusMessage(boolean success, Component message) {
                statusOk = success;
                statusComponent = message == null ? Component.empty() : message;
                statusExpiresAtMs = System.currentTimeMillis() + 6000L;
            }

            @Override
            public void onBenchState(CarriageAssemblyBench.SlotState nextState, int nextConflicts,
                                     String nextTitle, int nextFloorH, int nextW, int nextH, int nextL) {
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
                if (titleBox != null && !titleBox.isFocused() && nextTitle != null) {
                    draftTitle = nextTitle;
                    titleBox.setValue(nextTitle);
                }
                refreshActionButtons();
            }
        };
        BuilderNetworkHandlers.setClientSink(sink);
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
        addRenderableWidget(Button.builder(Component.literal("-"), b -> onDec.run()).bounds(x, y, 20, 16).build());
        addRenderableWidget(Button.builder(Component.literal("+"), b -> onInc.run()).bounds(x + 62, y, 20, 16).build());
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        // Also poll client BE live state in case a neighbor/other player inserted or ejected a floppy while open
        if (minecraft != null && minecraft.level != null
                && minecraft.level.getBlockEntity(menu.benchPos()) instanceof CarriageAssemblyBenchBlockEntity be) {
            var b = be.bench();
            if (b.slotState() != slotState || b.lastConflicts().size() != conflictCount) {
                slotState = b.slotState();
                conflictCount = b.lastConflicts().size();
                refreshActionButtons();
            }
        }
    }

    @Override
    public void removed() {
        super.removed();
        BuilderNetworkHandlers.clearClientSink(sink);
    }

    @Override
    protected void renderBg(GuiGraphics gui, float partialTick, int mouseX, int mouseY) {
        int x = leftPos;
        int y = topPos;
        gui.fill(x, y, x + imageWidth, y + imageHeight, 0xF01C222B);
        gui.renderOutline(x, y, imageWidth, imageHeight, 0xFF4F627A);
        gui.fill(x + 1, y + 1, x + imageWidth - 1, y + 20, 0xFF253040);

        for (int row = 0; row < 4; row++) {
            int ry = y + 52 + row * 22;
            gui.fill(x + 142, ry, x + 180, ry + 16, 0xFF10151C);
            gui.renderOutline(x + 142, ry, 38, 16, 0xFF39495E);
        }

        gui.fill(x + 12, y + 138, x + imageWidth - 12, y + 152, 0xFF131922);
    }

    @Override
    protected void renderLabels(GuiGraphics gui, int mouseX, int mouseY) {
        gui.drawString(font, title, 10, 6, 0xFFE8F1FA, false);
        gui.drawString(font, Component.translatable("gui.hexie.assembly_bench.label_title"), 12, 32, 0xFFC5D2E0, false);
        gui.drawString(font, Component.translatable("gui.hexie.assembly_bench.label_floor"), 12, 56, 0xFFC5D2E0, false);
        gui.drawString(font, Component.translatable("gui.hexie.assembly_bench.label_width"), 12, 78, 0xFFC5D2E0, false);
        gui.drawString(font, Component.translatable("gui.hexie.assembly_bench.label_height"), 12, 100, 0xFFC5D2E0, false);
        gui.drawString(font, Component.translatable("gui.hexie.assembly_bench.label_length"), 12, 122, 0xFFC5D2E0, false);

        gui.drawCenteredString(font, Integer.toString(floorHeight), 161, 56, 0xFF8CE6FF);
        gui.drawCenteredString(font, Integer.toString(widthX), 161, 78, 0xFFE8F1FA);
        gui.drawCenteredString(font, Integer.toString(heightY), 161, 100, 0xFFE8F1FA);
        gui.drawCenteredString(font, Integer.toString(lengthZ), 161, 122, 0xFFE8F1FA);

        Component stateComp = switch (slotState) {
            case EMPTY -> Component.translatable("gui.hexie.assembly_bench.state_empty");
            case LOADED_EDITING -> Component.translatable("gui.hexie.assembly_bench.state_editing");
            case CONFLICT_BLOCKED -> Component.translatable("gui.hexie.assembly_bench.state_conflict", conflictCount);
        };
        int stCol = slotState == CarriageAssemblyBench.SlotState.CONFLICT_BLOCKED ? 0xFFFF7B72
                : (slotState == CarriageAssemblyBench.SlotState.LOADED_EDITING ? 0xFF7EE787 : 0xFF9AC0E8);
        gui.drawString(font, font.plainSubstrByWidth(stateComp.getString(), imageWidth - 32), 16, 141, stCol, false);

        String stStr = statusComponent.getString();
        if (!stStr.isEmpty() && System.currentTimeMillis() < statusExpiresAtMs) {
            int col = statusOk ? 0xFF7EE787 : 0xFFFF7B72;
            gui.drawString(font, font.plainSubstrByWidth(stStr, imageWidth - 24), 12, 184, col, false);
        }
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        super.render(gui, mouseX, mouseY, partialTick);
        renderTooltip(gui, mouseX, mouseY);
    }
}
