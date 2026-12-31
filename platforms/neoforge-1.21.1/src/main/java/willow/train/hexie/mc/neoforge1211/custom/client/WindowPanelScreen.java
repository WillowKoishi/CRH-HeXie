package willow.train.hexie.mc.neoforge1211.custom.client;

import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerEditorController;
import willow.train.hexie.mc.neoforge1211.base.client.AquaButton;
import willow.train.hexie.mc.neoforge1211.base.client.AquaColorPicker;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;
import willow.train.hexie.mc.neoforge1211.render.WindowStylePreview;

/** Aqua chrome shared by tool setup and the floating world inspector. */
abstract class WindowPanelScreen extends Screen {
    private static final int HEADER = StickerEditorController.EDITOR_TITLE_H;
    private static final int FOOTER = 24;
    private final boolean windows;
    private final boolean editing;
    private final StickerEditorController ctrl = StickerClientController.controller();
    private boolean minimized, maximized, presets, positioned;
    private int panelW, panelH, side, formW, formH, formY;
    private int restoreX, restoreY;
    private WindowControls controls;
    private AquaColorPicker picker;

    WindowPanelScreen(Component title, boolean windows, boolean editing) {
        super(title);
        this.windows = windows;
        this.editing = editing;
    }

    protected void previewWindow() {}
    protected void applyWindow() {}
    protected final boolean pickingColor() { return picker != null; }
    protected final boolean overlapsPanel(int left, int top, int right, int bottom) {
        return left < ctrl.panelX() + panelW && right > ctrl.panelX()
                && top < ctrl.panelY() + panelH && bottom > ctrl.panelY();
    }
    protected final void syncWindowFields() { if (controls != null) controls.sync(); }
    private boolean freeCamera() { return editing && ctrl.state().editingEntry() != null; }

    protected final void buildWindowPanel() {
        clearWidgets();
        clearFocus();
        picker = null;
        controls = null;
        int normalWidth = Math.min(width - 10, freeCamera() ? StickerEditorController.EDITOR_PANEL_W : 476);
        panelW = maximized ? width : minimized ? Math.min(248, normalWidth) : normalWidth;
        int preferredHeight = !freeCamera() && panelW < 396 ? 340 : StickerEditorController.EDITOR_PANEL_H;
        panelH = maximized ? height : minimized ? HEADER + 8
                : Math.min(height - 6, preferredHeight);
        int x = positioned || freeCamera() ? ctrl.panelX() : (width - panelW) / 2;
        int y = positioned || freeCamera() ? ctrl.panelY() : (height - panelH) / 2;
        positioned = true;
        ctrl.setPanelSize(panelW, panelH);
        ctrl.setPanelPosition(Mth.clamp(x, 0, width - panelW), Mth.clamp(y, 0, height - panelH));
        x = ctrl.panelX();
        y = ctrl.panelY();
        if (minimized) return;
        int content = panelH - HEADER - FOOTER;
        side = panelW >= 396 ? panelW - Math.min(maximized ? 368 : 322, panelW - 94) : 0;
        formW = panelW - side - 18;
        formH = WindowControls.height(params().motion().style(), editing, presets);
        formY = HEADER + Math.max(5, (content - formH) / 2);
        if (!freeCamera() && side == 0) formY = HEADER + 5;
        controls = new WindowControls(font, this::addRenderableWidget, x + side + 9, y + formY,
                formW, editing, presets, show -> { presets = show; buildWindowPanel(); }, this::previewWindow);
        int footer = y + panelH - FOOTER + 3;
        if (editing) {
            addRenderableWidget(AquaButton.silver(x + panelW - 179, footer, 83, 18,
                    Component.translatable(StickerEditorController.KEY_APPLY_VALUES),
                    b -> { syncWindowFields(); applyWindow(); }));
        }
        addRenderableWidget(AquaButton.primary(x + panelW - 92, footer, 84, 18, Component.translatable(
                editing ? StickerEditorController.KEY_DONE_ESC : StickerEditorController.KEY_CONFIRM), b -> onClose()));
    }

    private int light(double mx, double my) {
        if (my < ctrl.panelY() + 8 || my >= ctrl.panelY() + 18) return -1;
        for (int i = 0; i < 3; i++) {
            double dx = mx - ctrl.panelX() - 8 - i * 12;
            if (dx >= -1 && dx < 9) return i;
        }
        return -1;
    }

    private void zoom() {
        if (maximized) ctrl.setPanelPosition(restoreX, restoreY);
        else {
            restoreX = ctrl.panelX();
            restoreY = ctrl.panelY();
        }
        maximized = !maximized;
        minimized = false;
        buildWindowPanel();
    }

    private WindowParams params() {
        var e = editing ? ctrl.state().editingEntry() : null;
        return e == null ? ctrl.state().windowParams() : e.window();
    }

    @Override
    public void renderBackground(GuiGraphics gui, int mx, int my, float partialTick) {
        if (!windows) return;
        if (!freeCamera() && !minimized && !maximized) renderTransparentBackground(gui);
        int x = ctrl.panelX(), y = ctrl.panelY(), hover = light(mx, my);
        AquaTheme.drawWindowFrame(gui, x, y, panelW, panelH, HEADER, HEADER, minimized ? 0 : side,
                minimized ? 8 : FOOTER, false, maximized);
        AquaTheme.drawTrafficLights(gui, x + 8, y + 9, hover == 0, hover == 1, hover == 2);
        int lcd = x + 46, lcdW = panelW - 53;
        AquaTheme.drawItunesLcd(gui, lcd, y + 3, lcdW, 20);
        AquaTheme.drawAppIcon(gui, lcd + 4, y + 5);
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, title.getString(), lcdW - 27),
                lcd + 23, y + 4.5f, AquaTheme.TEXT_LCD_TITLE);
        var w = params();
        var motion = w.motion();
        String kind = motion.reversed() ? switch (motion.style()) {
            case INWARD_TILT -> "rescue";
            default -> "upper";
        } : motion.style().name().toLowerCase(Locale.ROOT);
        String caption = Component.translatable("gui.hexie.sticker.window." + kind).getString()
                + "  ·  " + Math.round(1000 * w.width()) + " × " + Math.round(1000 * w.height()) + " mm";
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, caption, lcdW - 27),
                lcd + 23, y + 13.5f, AquaTheme.TEXT_LCD_SUB);
        if (minimized) return;
        if (side > 0) {
            int h = panelH - HEADER - FOOTER;
            AquaTheme.drawGroupBox(gui, x + 6, y + HEADER + 7, side - 12, h - 14);
            WindowStylePreview.draw(gui, x + 10, y + HEADER + 11, side - 20, h - 22, w);
        } else if (!freeCamera() && !presets) {
            int start = formY + formH + 6;
            int h = panelH - FOOTER - start - 2;
            if (h >= 12) WindowStylePreview.draw(gui, x + 10, y + start, panelW - 20, h, w);
        }
        AquaTheme.drawGroupBox(gui, x + side + 5, y + formY - 4, formW + 8, formH + 8);
        if (controls != null) controls.draw(gui, mx, my);
        String hint = Component.translatable(freeCamera() ? "gui.hexie.sticker.window.editHint"
                : editing ? "gui.hexie.sticker.editor_title" : "gui.hexie.sticker.window.alignHint").getString();
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, hint, panelW - (editing ? 194 : 106)),
                x + 9, y + panelH - FOOTER + 8, AquaTheme.TEXT_SECONDARY);
    }

    @Override
    public void render(GuiGraphics gui, int mx, int my, float partialTick) {
        super.render(gui, picker == null ? mx : -1, picker == null ? my : -1, partialTick);
        if (picker != null) picker.render(gui, font, mx, my);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (picker != null) {
            picker.mouseClicked(mx, my, button);
            return true;
        }
        if (windows && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            switch (light(mx, my)) {
                case 0 -> { onClose(); return true; }
                case 1 -> {
                    if (maximized) ctrl.setPanelPosition(restoreX, restoreY);
                    maximized = false;
                    minimized = !minimized;
                    buildWindowPanel();
                    return true;
                }
                case 2 -> { zoom(); return true; }
            }
            if (!maximized && ctrl.beginPanelDrag(mx, my)) return true;
            var color = controls == null ? null : controls.swatchAt(mx, my);
            if (color != null) {
                clearFocus();
                picker = new AquaColorPicker(color.getX() - 8, color.getY(), width, height,
                        color.rgb(), rgb -> controls.color(color, rgb), () -> picker = null).withHexInput(font);
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (picker != null) {
            picker.mouseDragged(mx, my);
            return true;
        }
        if (windows && ctrl.isDraggingPanel()) {
            int x = ctrl.panelX(), y = ctrl.panelY();
            if (ctrl.dragPanel(mx, my, width, height)) {
                for (var child : children()) {
                    if (child instanceof AbstractWidget w) {
                        w.setPosition(w.getX() + ctrl.panelX() - x, w.getY() + ctrl.panelY() - y);
                    }
                }
            }
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (picker != null) {
            picker.mouseReleased();
            return true;
        }
        if (windows && ctrl.endPanelDrag()) return true;
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (picker != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE) picker.cancelAndClose();
            else if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) picker = null;
            else picker.keyPressed(key, scan, mods);
            return true;
        }
        if (windows && key == GLFW.GLFW_KEY_ESCAPE) {
            if (presets) { presets = false; buildWindowPanel(); return true; }
            if (maximized) { zoom(); return true; }
        }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean charTyped(char code, int mods) {
        if (picker == null) return super.charTyped(code, mods);
        picker.charTyped(code, mods);
        return true;
    }

    @Override
    public void removed() {
        if (windows) ctrl.endPanelDrag();
        super.removed();
    }
}
