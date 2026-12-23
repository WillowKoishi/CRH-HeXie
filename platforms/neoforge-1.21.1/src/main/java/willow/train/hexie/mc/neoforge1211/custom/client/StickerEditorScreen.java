package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.Optional;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.HexieCore;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerEditorController;
import willow.train.hexie.custom.sticker.StickerEditorController.WindowField;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Thin NeoForge 1.21.1 Free-Camera Window Editor shell, delegating 100% of free-camera WASD/look,
 * ray-to-window-plane intersection, 4-arrow gizmo picking/dragging, draggable panel geometry,
 * 9-field window parameter parsing/stepping, and API-6 Channel E gizmo submissions to
 * {@code :core} {@link StickerEditorController}.
 */
public final class StickerEditorScreen extends Screen {
    private static final int PANEL_W = StickerEditorController.EDITOR_PANEL_W;
    private static final int PANEL_H = StickerEditorController.EDITOR_PANEL_H;
    private static final int TITLE_H = StickerEditorController.EDITOR_TITLE_H;

    private double lastMouseX, lastMouseY;
    private boolean syncingBoxes;
    private boolean cleanedUp;

    private EditBox frameColorBox, glassColorBox, glassAlphaBox, thicknessBox, radiusBox, widthBox, heightBox, offUBox, offVBox;

    public StickerEditorScreen() {
        super(Component.translatable(StickerEditorController.KEY_EDITOR_TITLE));
        StickerClientController.controller().setPanelPosition(
                StickerEditorController.DEFAULT_EDITOR_PANEL_X,
                StickerEditorController.DEFAULT_EDITOR_PANEL_Y);
    }

    public StickerEditorScreen(StickerEntry existing) {
        this();
        StickerEditorController ctrl = StickerClientController.controller();
        if (existing != null && existing.mode() == StickerMode.WINDOW && !ctrl.state().isFreeCamActive()) {
            ctrl.startFreeCam(existing);
        }
    }

    public StickerEditorScreen(BlockPos anchorPos, Direction facing, StickerMode preferredMode) {
        this();
        StickerEditorController ctrl = StickerClientController.controller();
        if (anchorPos != null && facing != null && !ctrl.state().isFreeCamActive()) {
            StickerEntry existing = StickerClientController.findExact(anchorPos, facing)
                    .filter(e -> e.mode() == StickerMode.WINDOW)
                    .or(() -> StickerClientController.findTouchingWindow(anchorPos, facing))
                    .orElseGet(() -> new StickerEntry(
                            UUID.randomUUID(),
                            NeoForgeLevelBlockSpace.toCell(anchorPos),
                            NeoForgeLevelBlockSpace.toFace(facing),
                            StickerMode.WINDOW,
                            ctrl.state().windowParams(),
                            DecalParams.DEFAULT,
                            1L));
            ctrl.startFreeCam(existing);
        }
    }

    @Override
    protected void init() {
        cleanedUp = false;
        refreshSurfaceOffset();
        rebuildPanelWidgets();
        emitChannelEGizmos();
    }

    private void refreshSurfaceOffset() {
        StickerEditorController ctrl = StickerClientController.controller();
        StickerEntry entry = ctrl.state().editingEntry();
        if (entry != null && minecraft != null && minecraft.level != null) {
            double offset = StickerClientController.sampleSurfaceOutwardOffset(minecraft.level, entry);
            ctrl.setCachedSurfaceOffset(offset);
        }
    }

    private void rebuildPanelWidgets() {
        clearWidgets();
        StickerEditorController ctrl = StickerClientController.controller();
        StickerEntry entry = ctrl.state().editingEntry();
        if (entry == null) return;
        WindowParams p = entry.window();
        int px = ctrl.panelX();
        int py = ctrl.panelY();

        int y = py + TITLE_H + 6;
        frameColorBox = addColorField(WindowField.FRAME_COLOR, p, px, y); y += 21;
        glassColorBox = addColorField(WindowField.GLASS_COLOR, p, px, y); y += 21;
        glassAlphaBox = addParamRow(WindowField.GLASS_ALPHA, p, px, y); y += 21;
        thicknessBox = addParamRow(WindowField.FRAME_THICKNESS, p, px, y); y += 21;
        radiusBox = addParamRow(WindowField.CORNER_RADIUS, p, px, y); y += 21;
        widthBox = addParamRow(WindowField.WIDTH, p, px, y); y += 21;
        heightBox = addParamRow(WindowField.HEIGHT, p, px, y); y += 21;
        offUBox = addParamRow(WindowField.OFFSET_U, p, px, y); y += 21;
        offVBox = addParamRow(WindowField.OFFSET_V, p, px, y); y += 24;

        addRenderableWidget(Button.builder(
                Component.translatable(StickerEditorController.KEY_APPLY_VALUES),
                b -> applyFieldsAndCommit())
                .bounds(px + 10, y, 108, 18).build());
        addRenderableWidget(Button.builder(
                Component.translatable(StickerEditorController.KEY_DONE_ESC),
                b -> onClose())
                .bounds(px + 126, y, 112, 18).build());
    }

    private EditBox addColorField(WindowField field, WindowParams params, int px, int y) {
        EditBox box = new EditBox(font, px + 76, y, 110, 17, Component.translatable(field.editorLabelKey()));
        box.setValue(field.formatValue(params));
        box.setResponder(s -> { if (!syncingBoxes) applyFieldsLive(); });
        addRenderableWidget(box);
        return box;
    }

    private EditBox addParamRow(WindowField field, WindowParams params, int px, int y) {
        EditBox box = new EditBox(font, px + 76, y, 76, 17, Component.translatable(field.editorLabelKey()));
        box.setValue(field.formatValue(params));
        box.setResponder(s -> { if (!syncingBoxes) applyFieldsLive(); });
        addRenderableWidget(box);
        addRenderableWidget(Button.builder(Component.literal("-"), b -> stepParam(field, -1))
                .bounds(px + 156, y, 20, 17).build());
        addRenderableWidget(Button.builder(Component.literal("+"), b -> stepParam(field, 1))
                .bounds(px + 178, y, 20, 17).build());
        return box;
    }

    private void stepParam(WindowField field, int directionSign) {
        applyFieldsLive();
        if (StickerClientController.controller().stepEditingWindowField(field, directionSign).isPresent()) {
            syncTextBoxesFromState();
            refreshSurfaceOffset();
            emitChannelEGizmos();
            commitLive();
        }
    }

    private void applyFieldsLive() {
        if (frameColorBox == null) return;
        Optional<StickerEntry> updated = StickerClientController.controller().applyEditorWindowInputs(
                frameColorBox.getValue(),
                glassColorBox.getValue(),
                glassAlphaBox.getValue(),
                thicknessBox.getValue(),
                radiusBox.getValue(),
                widthBox.getValue(),
                heightBox.getValue(),
                offUBox.getValue(),
                offVBox.getValue());
        if (updated.isPresent()) {
            refreshSurfaceOffset();
            emitChannelEGizmos();
        }
    }

    private void applyFieldsAndCommit() {
        applyFieldsLive();
        syncTextBoxesFromState();
        commitLive();
    }

    private void syncTextBoxesFromState() {
        StickerEntry entry = StickerClientController.toolState().editingEntry();
        if (entry == null || frameColorBox == null) return;
        WindowParams p = entry.window();
        syncingBoxes = true;
        try {
            frameColorBox.setValue(WindowField.FRAME_COLOR.formatValue(p));
            glassColorBox.setValue(WindowField.GLASS_COLOR.formatValue(p));
            glassAlphaBox.setValue(WindowField.GLASS_ALPHA.formatValue(p));
            thicknessBox.setValue(WindowField.FRAME_THICKNESS.formatValue(p));
            radiusBox.setValue(WindowField.CORNER_RADIUS.formatValue(p));
            widthBox.setValue(WindowField.WIDTH.formatValue(p));
            heightBox.setValue(WindowField.HEIGHT.formatValue(p));
            offUBox.setValue(WindowField.OFFSET_U.formatValue(p));
            offVBox.setValue(WindowField.OFFSET_V.formatValue(p));
        } finally {
            syncingBoxes = false;
        }
    }

    private void commitLive() {
        StickerEntry entry = StickerClientController.toolState().editingEntry();
        if (entry != null) {
            StickerClientController.applyOptimisticLocalEntry(entry);
            CustomNetworkHandlers.sendStickerUpsert(entry);
        }
    }

    @Override
    public void tick() {
        super.tick();
        StickerEditorController ctrl = StickerClientController.controller();
        if (!ctrl.state().isFreeCamActive()) {
            cleanupSession(false);
            super.onClose();
            return;
        }
        emitChannelEGizmos();
        boolean textFocused = getFocused() instanceof EditBox box && box.isFocused();
        long win = Minecraft.getInstance().getWindow().getWindow();
        ctrl.tickFreeCamMovement(
                keyDown(win, GLFW.GLFW_KEY_W),
                keyDown(win, GLFW.GLFW_KEY_S),
                keyDown(win, GLFW.GLFW_KEY_D),
                keyDown(win, GLFW.GLFW_KEY_A),
                keyDown(win, GLFW.GLFW_KEY_SPACE),
                keyDown(win, GLFW.GLFW_KEY_LEFT_SHIFT),
                textFocused);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        lastMouseX = mouseX;
        lastMouseY = mouseY;
        StickerEditorController ctrl = StickerClientController.controller();
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            boolean nextUnlocked = ctrl.toggleCursorUnlocked();
            long win = Minecraft.getInstance().getWindow().getWindow();
            GLFW.glfwSetInputMode(win, GLFW.GLFW_CURSOR,
                    nextUnlocked ? GLFW.GLFW_CURSOR_NORMAL : GLFW.GLFW_CURSOR_DISABLED);
            return true;
        }
        if (!ctrl.state().isCursorUnlocked()) return true;

        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && ctrl.beginPanelDrag(mouseX, mouseY)) {
            return true;
        }
        if (ctrl.isPointInPanel(mouseX, mouseY)) {
            return super.mouseClicked(mouseX, mouseY, button);
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT
                && ctrl.beginGizmoDrag(mouseX, mouseY, width, height, currentFovDegrees())) {
            emitChannelEGizmos();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        double dx = mouseX - lastMouseX;
        double dy = mouseY - lastMouseY;
        lastMouseX = mouseX;
        lastMouseY = mouseY;
        StickerEditorController ctrl = StickerClientController.controller();
        if (!ctrl.state().isCursorUnlocked()) {
            ctrl.applyMouseLookDelta(dx, dy);
            return;
        }
        if (ctrl.updateGizmoHover(mouseX, mouseY, width, height, currentFovDegrees())) {
            emitChannelEGizmos();
        }
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        StickerEditorController ctrl = StickerClientController.controller();
        if (ctrl.dragPanel(mouseX, mouseY, width, height)) {
            rebuildPanelWidgets();
            return true;
        }
        if (ctrl.updateGizmoDrag(mouseX, mouseY, width, height, currentFovDegrees())) {
            syncTextBoxesFromState();
            refreshSurfaceOffset();
            emitChannelEGizmos();
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        StickerEditorController ctrl = StickerClientController.controller();
        if (ctrl.endPanelDrag()) {
            return true;
        }
        if (ctrl.endGizmoDrag().isPresent()) {
            emitChannelEGizmos();
            commitLive();
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private void emitChannelEGizmos() {
        StickerEditorController ctrl = StickerClientController.controller();
        var entry = ctrl.state().editingEntry();
        if (entry == null) return;
        var frame = NeoForgeWorldRenderBridge.blockFrame(NeoForgeLevelBlockSpace.toBlockPos(entry.anchorCell()));
        HexieCore.renderer().submit(frame.attach(ctrl.buildEditorGizmoSubmission(ctrl.cachedSurfaceOffset())));
    }

    private void clearChannelEGizmos() {
        HexieCore.renderer().submit(StickerClientController.controller().buildClearEditorGizmoSubmission());
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        StickerEditorController ctrl = StickerClientController.controller();
        int px = ctrl.panelX();
        int py = ctrl.panelY();
        gui.fill(px, py, px + PANEL_W, py + PANEL_H, 0xCC161A22);
        gui.fill(px, py, px + PANEL_W, py + TITLE_H, 0xEE263042);
        gui.renderOutline(px, py, PANEL_W, PANEL_H, 0xFF6B7B94);
        gui.drawString(font, Component.translatable(StickerEditorController.KEY_EDITOR_PANEL_TITLE),
                px + 8, py + 6, 0xFFFFFF);

        int y = py + TITLE_H + 10;
        for (WindowField field : WindowField.editorScreenFields()) {
            gui.drawString(font, Component.translatable(field.editorLabelKey()), px + 10, y, 0xDCE3EC);
            y += 21;
        }

        Component hint = Component.translatable(ctrl.state().isCursorUnlocked()
                ? StickerEditorController.KEY_EDITOR_HINT_UNLOCKED
                : StickerEditorController.KEY_EDITOR_HINT_LOCKED);
        gui.drawCenteredString(font, hint, width / 2, height - 18, 0xFFE6A3);

        super.render(gui, mouseX, mouseY, partialTick);
    }

    @Override
    public void renderBackground(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {}

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private void cleanupSession(boolean commit) {
        if (cleanedUp) return;
        cleanedUp = true;
        if (commit) {
            applyFieldsLive();
        }
        long win = Minecraft.getInstance().getWindow().getWindow();
        GLFW.glfwSetInputMode(win, GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_NORMAL);
        clearChannelEGizmos();
        StickerEntry saved = StickerClientController.controller().stopFreeCam(false);
        if (commit && saved != null) {
            StickerClientController.applyOptimisticLocalEntry(saved);
            CustomNetworkHandlers.sendStickerUpsert(saved);
        }
    }

    @Override
    public void onClose() {
        cleanupSession(true);
        super.onClose();
    }

    @Override
    public void removed() {
        cleanupSession(true);
        super.removed();
    }

    private static double currentFovDegrees() {
        return Minecraft.getInstance().options.fov().get();
    }

    private static boolean keyDown(long win, int key) {
        return GLFW.glfwGetKey(win, key) == GLFW.GLFW_PRESS;
    }
}
