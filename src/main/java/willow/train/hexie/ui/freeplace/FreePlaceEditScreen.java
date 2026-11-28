package willow.train.hexie.ui.freeplace;

import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.bridge.world.BlockEntityViews.FreePlaceBlockEntityView;
import willow.train.hexie.core.freeplace.FreePlaceConfig;
import willow.train.hexie.core.freeplace.FreePlaceModel;
import willow.train.hexie.core.freeplace.FreePlaceBlockType;

/**
 * Left-docked, draggable live editor for a placed Free Place (随心放) block.
 * Adjusts model (硬座 / 软座), 3D rotation (Yaw/Pitch/Roll), and position offset (X/Y/Z) in real time
 * without obscuring the placed block in the center of the viewport.
 */
public final class FreePlaceEditScreen extends Screen {
    private static final int PANEL_W = 264;
    private static final int PANEL_H = 228;
    private static final int TITLE_H = 20;

    private final BlockPos pos;
    private FreePlaceConfig current;

    private int panelX = 16;
    private int panelY = 24;
    private boolean draggingPanel;
    private int dragOffX, dragOffY;

    private EditBox yawBox, pitchBox, rollBox;
    private EditBox offXBox, offYBox, offZBox;

    public FreePlaceEditScreen(BlockPos pos, FreePlaceConfig initial) {
        super(Component.literal("随心放 · 姿态与模型调整"));
        this.pos = pos.immutable();
        this.current = initial == null ? FreePlaceConfig.DEFAULT : initial;
    }

    @Override
    protected void init() {
        rebuildPanelWidgets();
    }

    private void rebuildPanelWidgets() {
        clearWidgets();
        int y = panelY + TITLE_H + 8;

        // Model selector row
        var level = Minecraft.getInstance().level;
        FreePlaceModel[] models = level != null && level.getBlockState(pos).getBlock() instanceof FreePlaceBlockType type
                ? type.placementModels() : new FreePlaceModel[] {current.model()};
        int modelW = (PANEL_W - 24 - (models.length - 1) * 6) / Math.max(1, models.length);
        int mx = panelX + 12;
        for (FreePlaceModel m : models) {
            boolean active = m.id().equals(current.modelId());
            String label = active ? "● " + m.displayName() : m.displayName();
            addRenderableWidget(Button.builder(Component.literal(label), b -> {
                applyTextBoxesQuietly();
                updateAndSync(current.withModel(m.id()), true);
            }).bounds(mx, y, modelW, 18).build());
            mx += modelW + 6;
        }
        y += 24;

        // Rotation rows (Yaw, Pitch, Roll)
        yawBox = addAngleRow(fmtDeg(current.yaw()), y, 0); y += 22;
        pitchBox = addAngleRow(fmtDeg(current.pitch()), y, 1); y += 22;
        rollBox = addAngleRow(fmtDeg(current.roll()), y, 2); y += 24;

        // Position offset rows (X, Y, Z) in blocks (1/16 = 0.0625 step)
        offXBox = addOffsetRow(fmtOff(current.offsetX()), y, 0); y += 22;
        offYBox = addOffsetRow(fmtOff(current.offsetY()), y, 1); y += 22;
        offZBox = addOffsetRow(fmtOff(current.offsetZ()), y, 2); y += 26;

        // Bottom actions
        addRenderableWidget(Button.builder(Component.literal("归零"), b -> {
            updateAndSync(new FreePlaceConfig(current.modelId(), 0f, 0f, 0f, 0f, 0f, 0f), true);
        }).bounds(panelX + 10, y, 56, 18).build());

        addRenderableWidget(Button.builder(Component.literal("应用数值"), b -> {
            applyTextBoxesQuietly();
            updateAndSync(current, true);
        }).bounds(panelX + 72, y, 90, 18).build());

        addRenderableWidget(Button.builder(Component.literal("完成"), b -> onClose())
                .bounds(panelX + 168, y, 86, 18).build());
    }

    private EditBox addAngleRow(String initial, int y, int axis) {
        addRenderableWidget(Button.builder(Component.literal("-15"), b -> stepAngle(axis, -15f))
                .bounds(panelX + 68, y, 28, 17).build());
        addRenderableWidget(Button.builder(Component.literal("-1"), b -> stepAngle(axis, -1f))
                .bounds(panelX + 98, y, 22, 17).build());
        EditBox box = new EditBox(font, panelX + 123, y, 76, 17, Component.empty());
        box.setValue(initial);
        addRenderableWidget(box);
        addRenderableWidget(Button.builder(Component.literal("+1"), b -> stepAngle(axis, 1f))
                .bounds(panelX + 202, y, 22, 17).build());
        addRenderableWidget(Button.builder(Component.literal("+15"), b -> stepAngle(axis, 15f))
                .bounds(panelX + 226, y, 28, 17).build());
        return box;
    }

    private EditBox addOffsetRow(String initial, int y, int axis) {
        addRenderableWidget(Button.builder(Component.literal("-¼"), b -> stepOffset(axis, -0.25f))
                .bounds(panelX + 68, y, 24, 17).build());
        addRenderableWidget(Button.builder(Component.literal("-1px"), b -> stepOffset(axis, -0.0625f))
                .bounds(panelX + 94, y, 30, 17).build());
        EditBox box = new EditBox(font, panelX + 126, y, 72, 17, Component.empty());
        box.setValue(initial);
        addRenderableWidget(box);
        addRenderableWidget(Button.builder(Component.literal("+1px"), b -> stepOffset(axis, 0.0625f))
                .bounds(panelX + 200, y, 30, 17).build());
        addRenderableWidget(Button.builder(Component.literal("+¼"), b -> stepOffset(axis, 0.25f))
                .bounds(panelX + 232, y, 22, 17).build());
        return box;
    }

    private void stepAngle(int axis, float delta) {
        applyTextBoxesQuietly();
        FreePlaceConfig next = switch (axis) {
            case 0 -> current.withRotation(current.yaw() + delta, current.pitch(), current.roll());
            case 1 -> current.withRotation(current.yaw(), current.pitch() + delta, current.roll());
            case 2 -> current.withRotation(current.yaw(), current.pitch(), current.roll() + delta);
            default -> current;
        };
        updateAndSync(next, false);
    }

    private void stepOffset(int axis, float delta) {
        applyTextBoxesQuietly();
        FreePlaceConfig next = switch (axis) {
            case 0 -> current.withOffset(current.offsetX() + delta, current.offsetY(), current.offsetZ());
            case 1 -> current.withOffset(current.offsetX(), current.offsetY() + delta, current.offsetZ());
            case 2 -> current.withOffset(current.offsetX(), current.offsetY(), current.offsetZ() + delta);
            default -> current;
        };
        updateAndSync(next, false);
    }

    private void applyTextBoxesQuietly() {
        if (yawBox == null) return;
        current = new FreePlaceConfig(
                current.modelId(),
                parseFloat(yawBox.getValue(), current.yaw()),
                parseFloat(pitchBox.getValue(), current.pitch()),
                parseFloat(rollBox.getValue(), current.roll()),
                parseFloat(offXBox.getValue(), current.offsetX()),
                parseFloat(offYBox.getValue(), current.offsetY()),
                parseFloat(offZBox.getValue(), current.offsetZ()));
    }

    private void syncBoxesFromCurrent() {
        if (yawBox == null) return;
        yawBox.setValue(fmtDeg(current.yaw()));
        pitchBox.setValue(fmtDeg(current.pitch()));
        rollBox.setValue(fmtDeg(current.roll()));
        offXBox.setValue(fmtOff(current.offsetX()));
        offYBox.setValue(fmtOff(current.offsetY()));
        offZBox.setValue(fmtOff(current.offsetZ()));
    }

    private void updateAndSync(FreePlaceConfig next, boolean rebuild) {
        this.current = next;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null && mc.level.getBlockEntity(pos) instanceof FreePlaceBlockEntityView view) {
            view.setConfig(next);
        }
        HexieBridges.sync().sendFreePlaceUpdate(pos, next);
        if (rebuild) rebuildPanelWidgets();
        else syncBoxesFromCurrent();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && mouseX >= panelX && mouseX <= panelX + PANEL_W
                && mouseY >= panelY && mouseY <= panelY + TITLE_H) {
            draggingPanel = true;
            dragOffX = (int) mouseX - panelX;
            dragOffY = (int) mouseY - panelY;
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (draggingPanel) {
            panelX = Math.max(4, Math.min(width - PANEL_W - 4, (int) mouseX - dragOffX));
            panelY = Math.max(4, Math.min(height - PANEL_H - 4, (int) mouseY - dragOffY));
            rebuildPanelWidgets();
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        draggingPanel = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 257 || keyCode == 335) { // Enter / Numpad Enter
            applyTextBoxesQuietly();
            updateAndSync(current, false);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void renderBackground(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        // Intentionally skip full-screen blur/dim so the player sees the placed model live while editing.
        gui.fill(panelX, panelY, panelX + PANEL_W, panelY + PANEL_H, 0xCC181C24);
        gui.fill(panelX, panelY, panelX + PANEL_W, panelY + TITLE_H, 0xDD232A36);
        gui.renderOutline(panelX, panelY, PANEL_W, PANEL_H, 0xFF5A6577);
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        super.render(gui, mouseX, mouseY, partialTick);
        gui.drawCenteredString(font, title, panelX + PANEL_W / 2, panelY + 6, 0xFFFFFF);

        int y = panelY + TITLE_H + 8 + 24 + 5;
        gui.drawString(font, "偏航 Yaw", panelX + 12, y, 0xDCE3EC); y += 22;
        gui.drawString(font, "俯仰 Pitch", panelX + 12, y, 0xDCE3EC); y += 22;
        gui.drawString(font, "滚转 Roll", panelX + 12, y, 0xDCE3EC); y += 24;
        gui.drawString(font, "X 偏移", panelX + 12, y, 0xA8E0B4); y += 22;
        gui.drawString(font, "Y 偏移", panelX + 12, y, 0xA8E0B4); y += 22;
        gui.drawString(font, "Z 偏移", panelX + 12, y, 0xA8E0B4);
    }

    @Override
    public void onClose() {
        applyTextBoxesQuietly();
        updateAndSync(current, false);
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static String fmtDeg(float v) {
        return String.format(Locale.ROOT, "%.1f", v);
    }

    private static String fmtOff(float v) {
        return String.format(Locale.ROOT, "%.4f", v);
    }

    private static float parseFloat(String s, float fallback) {
        try {
            return Float.parseFloat(s.trim());
        } catch (Exception e) {
            return fallback;
        }
    }
}
