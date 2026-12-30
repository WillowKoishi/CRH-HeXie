package willow.train.hexie.mc.neoforge1211.custom.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceEditSession;
import willow.train.hexie.custom.freeplace.RoofVentPlacement;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.custom.FreePlaceBlockEntity;
import willow.train.hexie.mc.neoforge1211.world.NeoForgeLevelBlockSpace;

/**
 * Thin MC 1.21.1 left-docked, draggable non-dimming live editor for a placed Free Place (随心放) block,
 * delegating panel geometry, drag clamping, rotation/offset stepping, text parsing, and pose reset
 * preserving {@code modelId} directly to {@code :core} {@link FreePlaceEditSession}.
 */
public final class FreePlaceEditScreen extends Screen {
    private static final Component LABEL_YAW = Component.translatableWithFallback(
            FreePlaceEditSession.KEY_YAW, FreePlaceEditSession.LABEL_YAW);
    private static final Component LABEL_PITCH = Component.translatableWithFallback(
            FreePlaceEditSession.KEY_PITCH, FreePlaceEditSession.LABEL_PITCH);
    private static final Component LABEL_ROLL = Component.translatableWithFallback(
            FreePlaceEditSession.KEY_ROLL, FreePlaceEditSession.LABEL_ROLL);
    private static final Component LABEL_OFFSET_X = Component.translatableWithFallback(
            FreePlaceEditSession.KEY_OFFSET_X, FreePlaceEditSession.LABEL_OFFSET_X);
    private static final Component LABEL_OFFSET_Y = Component.translatableWithFallback(
            FreePlaceEditSession.KEY_OFFSET_Y, FreePlaceEditSession.LABEL_OFFSET_Y);
    private static final Component LABEL_OFFSET_Z = Component.translatableWithFallback(
            FreePlaceEditSession.KEY_OFFSET_Z, FreePlaceEditSession.LABEL_OFFSET_Z);

    private final BlockPos pos;
    private final FreePlaceEditSession session;
    private final RackEditPanel rack;

    private EditBox yawBox, pitchBox, rollBox;
    private EditBox offXBox, offYBox, offZBox;

    public FreePlaceEditScreen(BlockPos pos, FreePlaceConfig initial) {
        super(Component.translatableWithFallback(
                FreePlaceEditSession.KEY_TITLE, FreePlaceEditSession.TITLE_DEFAULT));
        this.pos = pos.immutable();
        this.session = new FreePlaceEditSession(NeoForgeLevelBlockSpace.toCell(this.pos), initial);
        this.rack = session.current().model() == willow.train.hexie.custom.freeplace.FreePlaceModel.LUGGAGE_RACK
                ? new RackEditPanel(session, () -> syncCurrent(true)) : null;
    }

    @Override
    protected void init() {
        session.clampToViewport(width, height);
        rebuildPanelWidgets();
    }

    private void rebuildPanelWidgets() {
        clearWidgets();
        if (rack != null) {
            rack.build(font, this::addRenderableWidget, this::onClose);
            return;
        }
        int px = session.panelX();
        int py = session.panelY();
        int y = py + FreePlaceEditSession.TITLE_H + 8;

        yawBox = addAngleRow(session.formattedYaw(), px, y, FreePlaceEditSession.AXIS_X_OR_YAW); y += 22;
        pitchBox = addAngleRow(session.formattedPitch(), px, y, FreePlaceEditSession.AXIS_Y_OR_PITCH); y += 22;
        rollBox = addAngleRow(session.formattedRoll(), px, y, FreePlaceEditSession.AXIS_Z_OR_ROLL); y += 24;

        offXBox = addOffsetRow(session.formattedOffsetX(), px, y, FreePlaceEditSession.AXIS_X_OR_YAW); y += 22;
        offYBox = addOffsetRow(session.formattedOffsetY(), px, y, FreePlaceEditSession.AXIS_Y_OR_PITCH); y += 22;
        offZBox = addOffsetRow(session.formattedOffsetZ(), px, y, FreePlaceEditSession.AXIS_Z_OR_ROLL); y += 26;

        boolean vent = RoofVentPlacement.isVent(session.current().model());
        addRenderableWidget(Button.builder(
                Component.translatableWithFallback(FreePlaceEditSession.KEY_RESET, FreePlaceEditSession.LABEL_RESET),
                b -> {
                    session.resetPose();
                    syncCurrent(true);
                }).bounds(px + 10, y, vent ? 50 : 56, 18).build());

        addRenderableWidget(Button.builder(
                Component.translatableWithFallback(FreePlaceEditSession.KEY_APPLY, FreePlaceEditSession.LABEL_APPLY),
                b -> {
                    applyTextBoxesQuietly();
                    syncCurrent(true);
                }).bounds(px + (vent ? 64 : 72), y, vent ? 64 : 90, 18).build());

        if (vent) {
            addRenderableWidget(Button.builder(Component.translatable("gui.hexie.free_place.fit_roof"),
                    b -> fitRoof()).bounds(px + 132, y, 64, 18).build());
        }

        addRenderableWidget(Button.builder(
                Component.translatableWithFallback(FreePlaceEditSession.KEY_DONE, FreePlaceEditSession.LABEL_DONE),
                b -> onClose()).bounds(px + (vent ? 200 : 168), y, vent ? 54 : 86, 18).build());
    }

    private void fitRoof() {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        applyTextBoxesQuietly();
        FreePlaceConfig cfg = session.current();
        FreePlaceConfig fitted = RoofVentSurface.fit(level, pos, cfg);
        session.stepOffsetY(fitted.offsetY() - cfg.offsetY());
        syncCurrent(false);
    }

    private EditBox addAngleRow(String initial, int px, int y, int axis) {
        addRenderableWidget(Button.builder(Component.literal("-15"),
                b -> stepAngle(axis, -FreePlaceEditSession.ANGLE_COARSE_STEP))
                .bounds(px + 68, y, 28, 17).build());
        addRenderableWidget(Button.builder(Component.literal("-1"),
                b -> stepAngle(axis, -FreePlaceEditSession.ANGLE_FINE_STEP))
                .bounds(px + 98, y, 22, 17).build());
        EditBox box = new EditBox(font, px + 123, y, 76, 17, Component.empty());
        box.setValue(initial);
        addRenderableWidget(box);
        addRenderableWidget(Button.builder(Component.literal("+1"),
                b -> stepAngle(axis, FreePlaceEditSession.ANGLE_FINE_STEP))
                .bounds(px + 202, y, 22, 17).build());
        addRenderableWidget(Button.builder(Component.literal("+15"),
                b -> stepAngle(axis, FreePlaceEditSession.ANGLE_COARSE_STEP))
                .bounds(px + 226, y, 28, 17).build());
        return box;
    }

    private EditBox addOffsetRow(String initial, int px, int y, int axis) {
        addRenderableWidget(Button.builder(Component.literal("-¼"),
                b -> stepOffset(axis, -FreePlaceEditSession.OFFSET_COARSE_STEP))
                .bounds(px + 68, y, 24, 17).build());
        addRenderableWidget(Button.builder(Component.literal("-1px"),
                b -> stepOffset(axis, -FreePlaceEditSession.OFFSET_FINE_STEP))
                .bounds(px + 94, y, 30, 17).build());
        EditBox box = new EditBox(font, px + 126, y, 72, 17, Component.empty());
        box.setValue(initial);
        addRenderableWidget(box);
        addRenderableWidget(Button.builder(Component.literal("+1px"),
                b -> stepOffset(axis, FreePlaceEditSession.OFFSET_FINE_STEP))
                .bounds(px + 200, y, 30, 17).build());
        addRenderableWidget(Button.builder(Component.literal("+¼"),
                b -> stepOffset(axis, FreePlaceEditSession.OFFSET_COARSE_STEP))
                .bounds(px + 232, y, 22, 17).build());
        return box;
    }

    private void stepAngle(int axis, float delta) {
        applyTextBoxesQuietly();
        session.stepAngle(axis, delta);
        syncCurrent(false);
    }

    private void stepOffset(int axis, float delta) {
        applyTextBoxesQuietly();
        session.stepOffset(axis, delta);
        syncCurrent(false);
    }

    private void applyTextBoxesQuietly() {
        if (rack != null) { rack.read(); return; }
        if (yawBox == null) return;
        session.applyTextInputs(
                yawBox.getValue(), pitchBox.getValue(), rollBox.getValue(),
                offXBox.getValue(), offYBox.getValue(), offZBox.getValue());
    }

    private void syncBoxesFromSession() {
        if (yawBox == null) return;
        yawBox.setValue(session.formattedYaw());
        pitchBox.setValue(session.formattedPitch());
        rollBox.setValue(session.formattedRoll());
        offXBox.setValue(session.formattedOffsetX());
        offYBox.setValue(session.formattedOffsetY());
        offZBox.setValue(session.formattedOffsetZ());
    }

    private void syncCurrent(boolean rebuild) {
        FreePlaceConfig next = session.current();
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null && mc.level.getBlockEntity(pos) instanceof FreePlaceBlockEntity be) {
            be.setConfig(next);
        }
        CustomNetworkHandlers.sendFreePlaceUpdate(pos, next);
        if (rebuild || rack != null) rebuildPanelWidgets();
        else syncBoxesFromSession();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (session.beginDrag(mouseX, mouseY, button)) {
            if (rack != null) rack.read();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (session.dragTo(mouseX, mouseY, width, height)) {
            rebuildPanelWidgets();
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        session.endDrag();
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 257 || keyCode == 335) {
            applyTextBoxesQuietly();
            syncCurrent(false);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void renderBackground(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        if (rack != null) { rack.draw(gui, font); return; }
        // Intentionally skip full-screen blur/dim so the player sees the placed model live while editing.
        int px = session.panelX();
        int py = session.panelY();
        gui.fill(px, py, px + FreePlaceEditSession.PANEL_W, py + FreePlaceEditSession.PANEL_H,
                FreePlaceEditSession.COLOR_PANEL_BG);
        gui.fill(px, py, px + FreePlaceEditSession.PANEL_W, py + FreePlaceEditSession.TITLE_H,
                FreePlaceEditSession.COLOR_TITLE_BG);
        gui.renderOutline(px, py, FreePlaceEditSession.PANEL_W, FreePlaceEditSession.PANEL_H,
                FreePlaceEditSession.COLOR_PANEL_OUTLINE);
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        super.render(gui, mouseX, mouseY, partialTick);
        if (rack != null) return;
        int px = session.panelX();
        int py = session.panelY();
        gui.drawCenteredString(font, title, px + FreePlaceEditSession.PANEL_W / 2, py + 6,
                FreePlaceEditSession.COLOR_TITLE_TEXT);

        int y = py + FreePlaceEditSession.TITLE_H + 8 + 5;
        gui.drawString(font, LABEL_YAW, px + 12, y, FreePlaceEditSession.COLOR_ROTATION_LABEL); y += 22;
        gui.drawString(font, LABEL_PITCH, px + 12, y, FreePlaceEditSession.COLOR_ROTATION_LABEL); y += 22;
        gui.drawString(font, LABEL_ROLL, px + 12, y, FreePlaceEditSession.COLOR_ROTATION_LABEL); y += 24;
        gui.drawString(font, LABEL_OFFSET_X, px + 12, y, FreePlaceEditSession.COLOR_OFFSET_LABEL); y += 22;
        gui.drawString(font, LABEL_OFFSET_Y, px + 12, y, FreePlaceEditSession.COLOR_OFFSET_LABEL); y += 22;
        gui.drawString(font, LABEL_OFFSET_Z, px + 12, y, FreePlaceEditSession.COLOR_OFFSET_LABEL);
    }

    @Override
    public void onClose() {
        applyTextBoxesQuietly();
        syncCurrent(false);
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
