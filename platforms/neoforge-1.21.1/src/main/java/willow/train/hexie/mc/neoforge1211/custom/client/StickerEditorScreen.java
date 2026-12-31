package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.HexieCore;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerEditorController;
import willow.train.hexie.custom.sticker.WindowEditMerge;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.host.NeoForgeWorldRenderBridge;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Thin NeoForge 1.21.1 Free-Camera Window Editor shell, delegating 100% of free-camera WASD/look,
 * ray-to-window-plane intersection, 4-arrow gizmo picking/dragging, draggable panel geometry,
 * 9-field window parameter parsing/stepping, and API-6 Channel E gizmo submissions to
 * {@code :core} {@link StickerEditorController}.
 */
public final class StickerEditorScreen extends WindowPanelScreen {
    private double lastMouseX, lastMouseY;
    private boolean cleanedUp;
    private StickerEntry baseline;

    public StickerEditorScreen() {
        super(Component.translatable(StickerEditorController.KEY_EDITOR_TITLE), true, true);
        StickerClientController.controller().setPanelPosition(
                StickerEditorController.DEFAULT_EDITOR_PANEL_X,
                StickerEditorController.DEFAULT_EDITOR_PANEL_Y);
    }

    public StickerEditorScreen(StickerEntry existing) {
        this();
        StickerEditorController ctrl = StickerClientController.controller();
        if (existing != null && existing.mode() == StickerMode.WINDOW) {
            baseline = existing;
            if (!ctrl.state().isFreeCamActive()) ctrl.startFreeCam(existing);
        }
    }

    public StickerEditorScreen(BlockPos anchorPos, Direction facing, StickerMode preferredMode) {
        this();
        StickerEditorController ctrl = StickerClientController.controller();
        if (anchorPos != null && facing != null && !ctrl.state().isFreeCamActive()) {
            baseline = StickerClientController.findExact(anchorPos, facing)
                    .filter(e -> e.mode() == StickerMode.WINDOW)
                    .or(() -> StickerClientController.findTouchingWindow(anchorPos, facing))
                    .orElse(null);
            ctrl.startFreeCam(baseline != null ? baseline : new StickerEntry(
                            UUID.randomUUID(),
                            NeoForgeLevelBlockSpace.toCell(anchorPos),
                            NeoForgeLevelBlockSpace.toFace(facing),
                            StickerMode.WINDOW,
                            ctrl.state().windowParams(),
                            DecalParams.DEFAULT,
                            1L));
        }
    }

    @Override
    protected void init() {
        cleanedUp = false;
        buildWindowPanel();
        previewWindow();
    }

    @Override
    protected void previewWindow() {
        refreshSurfaceOffset();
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

    @Override
    protected void applyWindow() {
        save(StickerClientController.toolState().editingEntry());
    }

    private void save(StickerEntry draft) {
        if (draft == null || draft.equals(baseline)) return;
        var next = draft;
        if (baseline != null) {
            var live = WindowInteractionClient.lookup(null, baseline);
            if (!WindowEditMerge.sameStructure(baseline, live)) {
                if (minecraft.player != null) minecraft.player.displayClientMessage(
                        Component.translatable("gui.hexie.itrains.pro.server.stale"), true);
                return;
            }
            next = WindowEditMerge.mergeOpenings(baseline, live, draft);
        }
        if (CustomNetworkHandlers.sendStickerUpsert(next)) {
            StickerClientController.applyOptimisticLocalEntry(next);
            // The local draft still contains its original sash values. Compare only player edits next time.
            baseline = draft;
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
        boolean textFocused = pickingColor() || getFocused() instanceof EditBox box && box.isFocused();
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
        if (pickingColor()) return super.mouseClicked(mouseX, mouseY, button);
        if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            boolean nextUnlocked = ctrl.toggleCursorUnlocked();
            long win = Minecraft.getInstance().getWindow().getWindow();
            GLFW.glfwSetInputMode(win, GLFW.GLFW_CURSOR,
                    nextUnlocked ? GLFW.GLFW_CURSOR_NORMAL : GLFW.GLFW_CURSOR_DISABLED);
            return true;
        }
        if (!ctrl.state().isCursorUnlocked()) return true;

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
        if (pickingColor() || ctrl.isDraggingPanel()) {
            return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
        }
        if (ctrl.updateGizmoDrag(mouseX, mouseY, width, height, currentFovDegrees())) {
            syncWindowFields();
            refreshSurfaceOffset();
            emitChannelEGizmos();
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        StickerEditorController ctrl = StickerClientController.controller();
        if (pickingColor() || ctrl.isDraggingPanel()) return super.mouseReleased(mouseX, mouseY, button);
        if (ctrl.endGizmoDrag().isPresent()) {
            emitChannelEGizmos();
            applyWindow();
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
        super.render(gui, mouseX, mouseY, partialTick);
        if (pickingColor() || minecraft.options.hideGui) return;
        Component hint = Component.translatable(ctrl.state().isCursorUnlocked()
                ? StickerEditorController.KEY_EDITOR_HINT_UNLOCKED
                : StickerEditorController.KEY_EDITOR_HINT_LOCKED);
        String text = AquaTheme.trimText(font, hint.getString(), width - 20);
        int half = AquaTheme.textWidth(font, text) / 2 + 5;
        int bottom = height - Math.max(44, Math.max(minecraft.gui.leftHeight, minecraft.gui.rightHeight) + 5);
        if (overlapsPanel(width / 2 - half, bottom - 15, width / 2 + half, bottom)) return;
        gui.fill(width / 2 - half, bottom - 15, width / 2 + half, bottom, 0xCA20334A);
        AquaTheme.drawTextCentered(gui, font, text, width / 2, bottom - 12, 0xFFFFFFFF);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private void cleanupSession(boolean commit) {
        if (cleanedUp) return;
        cleanedUp = true;
        long win = Minecraft.getInstance().getWindow().getWindow();
        GLFW.glfwSetInputMode(win, GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_NORMAL);
        clearChannelEGizmos();
        StickerEntry saved = StickerClientController.controller().stopFreeCam(false);
        if (commit) save(saved);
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
