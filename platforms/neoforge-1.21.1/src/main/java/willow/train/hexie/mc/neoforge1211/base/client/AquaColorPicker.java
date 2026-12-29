package willow.train.hexie.mc.neoforge1211.base.client;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;

/**
 * Classic Mac OS X Aqua floating HSV color wheel + H/S/V sliders popup window:
 * supports draggable titlebar, split original/current revert swatch, {@code #HEX} &amp; {@code R, G, B}
 * readouts, close orb, {@code OK}/{@code Cancel}, right-click/ESC cancel-revert, and click-outside capture.
 */
public final class AquaColorPicker {
    public static final int WIDTH = 166;
    public static final int HEIGHT = 166;
    private static final int TITLE_H = 20;
    private static final int FOOT_H = 24;
    private static final int WHEEL_SIZE = 64;
    private static final float WHEEL_RADIUS = 29.5f;
    private static final int SLIDER_X_OFF = 20;
    private static final int SLIDER_W = 108;
    private static final int SLIDER_H = 8;
    private static final int SLIDER_START_Y = 94;
    private static final int SLIDER_STRIDE = 16;
    private static final int SAFE_MARGIN = 6;

    private int x, y;
    private final int screenW, screenH;
    private final int originalRgb;
    private final IntConsumer onLiveChange;
    private final Runnable onClose;
    private @Nullable AquaHexColorBox hexBox;

    private float hue; // 0..360
    private float sat; // 0..1
    private float val; // 0..1

    // 0 = none, 1 = wheel, 2 = H slider, 3 = S slider, 4 = V slider, 5 = titlebar drag
    private int dragTarget = 0;
    private double dragOffsetX = 0.0;
    private double dragOffsetY = 0.0;

    /** Full Ref constructor with viewport clamping and explicit close callback. */
    public AquaColorPicker(int anchorX, int anchorY, int screenW, int screenH, int initialRgb,
                           IntConsumer onLiveChange, Runnable onClose) {
        this.screenW = screenW;
        this.screenH = screenH;
        this.originalRgb = initialRgb & 0xFFFFFF;
        this.onLiveChange = onLiveChange != null ? onLiveChange : ignored -> {};
        this.onClose = onClose != null ? onClose : () -> {};
        setRgb(this.originalRgb);
        int px = anchorX - WIDTH / 2;
        int py = anchorY - HEIGHT - 6;
        if (py < SAFE_MARGIN) py = anchorY + 18;
        this.x = clampX(px);
        this.y = clampY(py);
    }

    /** Backward-compatible 4-arg constructor (used by FreePaint studio popups). */
    public AquaColorPicker(int x, int y, int initialRgb, IntConsumer onChange) {
        this.screenW = Math.max(x + WIDTH + 32, 640);
        this.screenH = Math.max(y + HEIGHT + 32, 360);
        this.x = x;
        this.y = y;
        this.originalRgb = initialRgb & 0xFFFFFF;
        this.onLiveChange = onChange != null ? onChange : ignored -> {};
        this.onClose = () -> {};
        setRgb(this.originalRgb);
    }

    public void setPosition(int x, int y) {
        this.x = x;
        this.y = y;
        if (hexBox != null) {
            hexBox.setPosition(wellX(), wellY() + 28);
            hexBox.pasteButton().setPosition(wellX() + 80 - hexBox.pasteButton().getWidth(), wellY() + 28);
        }
    }

    /** Opt in only for screens that forward keyboard events to the popup. */
    public AquaColorPicker withHexInput(Font font) {
        hexBox = new AquaHexColorBox(font, wellX(), wellY() + 28, 80, 14, currentRgb(), color -> {
            setRgb(color);
            onLiveChange.accept(color);
        });
        return this;
    }

    public void keyPressed(int keyCode, int scanCode, int modifiers) {
        if (hexBox != null) hexBox.keyPressed(keyCode, scanCode, modifiers);
    }

    public void charTyped(char codePoint, int modifiers) {
        if (hexBox != null) hexBox.charTyped(codePoint, modifiers);
    }

    public void setRgb(int rgb) {
        float[] hsv = rgbToHsv(rgb & 0xFFFFFF);
        this.hue = hsv[0];
        this.sat = hsv[1];
        this.val = hsv[2];
    }

    public int rgb() { return hsvToRgb(hue, sat, val); }
    public int currentRgb() { return rgb(); }

    public boolean contains(double mx, double my) {
        return hitRect(mx, my, x, y, WIDTH, HEIGHT);
    }

    public void cancelAndClose() {
        onLiveChange.accept(originalRgb);
        onClose.run();
    }

    private int clampX(int candidate) {
        int maxX = screenW - WIDTH - SAFE_MARGIN;
        return maxX <= SAFE_MARGIN ? Math.max(0, (screenW - WIDTH) / 2) : Mth.clamp(candidate, SAFE_MARGIN, maxX);
    }

    private int clampY(int candidate) {
        int maxY = screenH - HEIGHT - SAFE_MARGIN;
        return maxY <= SAFE_MARGIN ? Math.max(0, (screenH - HEIGHT) / 2) : Mth.clamp(candidate, SAFE_MARGIN, maxY);
    }

    private boolean canDragWindow() {
        return screenW > WIDTH + SAFE_MARGIN * 2 || screenH > HEIGHT + SAFE_MARGIN * 2;
    }

    private void emitLive() {
        int color = currentRgb();
        if (hexBox != null) hexBox.setRgb(color);
        onLiveChange.accept(color);
    }
    private int wheelX() { return x + 8; }
    private int wheelY() { return y + TITLE_H + 5; }
    private int wellX() { return x + 78; }
    private int wellY() { return y + TITLE_H + 8; }
    private int cancelBtnX() { return x + WIDTH - 104; }
    private int okBtnX() { return x + WIDTH - 54; }
    private int footBtnY() { return y + HEIGHT - FOOT_H + 4; }

    public void render(GuiGraphics gui, Font font) {
        render(gui, font, -1, -1);
    }

    public void render(GuiGraphics gui, Font font, int mouseX, int mouseY) {
        gui.pose().pushPose();
        gui.pose().translate(0, 0, 320);

        gui.fill(x + 4, y + 4, x + WIDTH + 5, y + HEIGHT + 5, 0x44000000);
        AquaTheme.drawWindowFrame(gui, x, y, WIDTH, HEIGHT, TITLE_H, TITLE_H, 0, FOOT_H, false);

        boolean overClose = hitRect(mouseX, mouseY, x + 6, y + 5, 10, 10);
        AquaTheme.drawCloseOrb(gui, x + 7, y + 6, overClose);

        String titleStr = Component.translatable("gui.hexie.itrains.color_picker_title").getString();
        AquaTheme.drawTextCentered(gui, font, titleStr, x + WIDTH / 2, y + 6, 0xAAFFFFFF);
        AquaTheme.drawTextCentered(gui, font, titleStr, x + WIDTH / 2, y + 5, AquaTheme.TEXT_PRIMARY);

        // Authentic 64x64 HSV wheel from itrains_aqua.png
        int wx = wheelX(), wy = wheelY();
        RenderSystem.enableBlend();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        gui.blit(AquaTheme.ATLAS, wx, wy, 184, 190, WHEEL_SIZE, WHEEL_SIZE, AquaTheme.TEX_W, AquaTheme.TEX_H);
        RenderSystem.disableBlend();

        double rad = Math.toRadians(hue);
        int rx = wx + Math.round((WHEEL_SIZE - 1) / 2.0f + (float) (Math.cos(rad) * sat * WHEEL_RADIUS));
        int ry = wy + Math.round((WHEEL_SIZE - 1) / 2.0f + (float) (Math.sin(rad) * sat * WHEEL_RADIUS));
        gui.renderOutline(rx - 3, ry - 3, 7, 7, 0xDD000000);
        gui.renderOutline(rx - 2, ry - 2, 5, 5, 0xFFFFFFFF);

        // Split Original | Current revert swatch well
        int curRgb = currentRgb();
        int cx = wellX(), cy = wellY(), wellW = 80, wellH = 24;
        gui.fill(cx, cy, cx + wellW / 2, cy + wellH, 0xFF000000 | originalRgb);
        gui.fill(cx + wellW / 2, cy, cx + wellW, cy + wellH, 0xFF000000 | curRgb);
        gui.fill(cx + 1, cy + 1, cx + wellW - 1, cy + 7, 0x24FFFFFF);
        gui.renderOutline(cx, cy, wellW, wellH, 0xFF7B8594);
        gui.vLine(cx + wellW / 2, cy + 1, cy + wellH - 2, 0x88FFFFFF);

        if (hexBox != null) {
            hexBox.render(gui, mouseX, mouseY, 0);
            hexBox.pasteButton().render(gui, mouseX, mouseY, 0);
        } else {
            gui.fill(cx, cy + 28, cx + wellW, cy + 42, 0xFFFFFFFF);
            gui.renderOutline(cx, cy + 28, wellW, 14, 0xFFAEB7C4);
            AquaTheme.drawTextCentered(gui, font, HexColorInput.format(curRgb), cx + wellW / 2, cy + 31, AquaTheme.TEXT_PRIMARY);
        }

        String rgbStr = ((curRgb >> 16) & 0xFF) + ", " + ((curRgb >> 8) & 0xFF) + ", " + (curRgb & 0xFF);
        AquaTheme.drawTextCentered(gui, font, rgbStr, cx + wellW / 2, cy + 46, AquaTheme.TEXT_SECONDARY);

        gui.hLine(x + 8, x + WIDTH - 9, y + SLIDER_START_Y - 5, 0xFFC5CDD8);
        gui.hLine(x + 8, x + WIDTH - 9, y + SLIDER_START_Y - 4, 0xCCFFFFFF);

        renderHsvSlider(gui, font, 0, "H", hue / 360.0f, Math.round(hue) + "°", mouseX, mouseY);
        renderHsvSlider(gui, font, 1, "S", sat, Math.round(sat * 100) + "%", mouseX, mouseY);
        renderHsvSlider(gui, font, 2, "V", val, Math.round(val * 100) + "%", mouseX, mouseY);

        int fy = footBtnY();
        boolean overCancel = hitRect(mouseX, mouseY, cancelBtnX(), fy, 46, 16);
        boolean overOk = hitRect(mouseX, mouseY, okBtnX(), fy, 48, 16);

        AquaTheme.drawCompactPill(gui, cancelBtnX(), fy, 46, 16, overCancel ? 1 : 0);
        String cancelTxt = Component.translatable("container.hexie.carriage_type_sign_edit_menu.cancel").getString();
        AquaTheme.drawTextCentered(gui, font, cancelTxt, cancelBtnX() + 23, fy + 4, 0x88FFFFFF);
        AquaTheme.drawTextCentered(gui, font, cancelTxt, cancelBtnX() + 23, fy + 3, AquaTheme.TEXT_PRIMARY);

        AquaTheme.drawCompactPill(gui, okBtnX(), fy, 48, 16, 2);
        if (overOk) gui.renderOutline(okBtnX(), fy, 48, 15, 0x8899D6FF);
        String okTxt = Component.translatable("gui.hexie.itrains.color_picker_ok").getString();
        AquaTheme.drawTextCentered(gui, font, okTxt, okBtnX() + 24, fy + 2, 0x550B2A5A);
        AquaTheme.drawTextCentered(gui, font, okTxt, okBtnX() + 24, fy + 3, 0xFFFFFFFF);

        gui.pose().popPose();
    }

    private void renderHsvSlider(GuiGraphics gui, Font font, int row, String label, float norm, String valueText,
                                 int mouseX, int mouseY) {
        int sy = y + SLIDER_START_Y + row * SLIDER_STRIDE;
        int sx = x + SLIDER_X_OFF;
        AquaTheme.drawText(gui, font, label, x + 8, sy, AquaTheme.TEXT_PRIMARY);

        for (int px = 0; px < SLIDER_W; px++) {
            float t = px / (float) Math.max(1, SLIDER_W - 1);
            int col = switch (row) {
                case 0 -> 0xFF000000 | hsvToRgb(t * 360.0f, 1.0f, 1.0f);
                case 1 -> 0xFF000000 | hsvToRgb(hue, t, Math.max(0.15f, val));
                default -> 0xFF000000 | hsvToRgb(hue, sat, t);
            };
            gui.fill(sx + px, sy + 1, sx + px + 1, sy + SLIDER_H - 1, col);
        }
        gui.fill(sx + 1, sy + 1, sx + SLIDER_W - 1, sy + 3, 0x38FFFFFF);
        gui.renderOutline(sx, sy, SLIDER_W, SLIDER_H, 0xFF7D8695);

        int thumbSize = 12;
        int tx = sx + Math.round(Mth.clamp(norm, 0f, 1f) * (SLIDER_W - thumbSize));
        int ty = sy + (SLIDER_H - thumbSize) / 2;
        boolean activeThumb = dragTarget == (row + 2)
                || (dragTarget == 0 && hitRect(mouseX, mouseY, sx - 2, sy - 3, SLIDER_W + 4, SLIDER_H + 6));
        RenderSystem.enableBlend();
        gui.blit(AquaTheme.ATLAS, tx, ty, thumbSize, thumbSize, activeThumb ? 148 : 132, 101, 14, 14,
                AquaTheme.TEX_W, AquaTheme.TEX_H);
        RenderSystem.disableBlend();

        AquaTheme.drawText(gui, font, valueText, sx + SLIDER_W + 4, sy, AquaTheme.TEXT_SECONDARY);
    }

    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) {
            cancelAndClose();
            return true;
        }
        if (!hitRect(mouseX, mouseY, x, y, WIDTH, HEIGHT)) {
            onClose.run();
            return true;
        }
        if (hexBox != null) {
            boolean editing = hexBox.mouseClicked(mouseX, mouseY, button);
            hexBox.setFocused(editing);
            if (editing || hexBox.pasteButton().mouseClicked(mouseX, mouseY, button)) return true;
        }
        if (hitRect(mouseX, mouseY, x + 5, y + 4, 12, 12)
                || hitRect(mouseX, mouseY, cancelBtnX(), footBtnY(), 46, 16)) {
            cancelAndClose();
            return true;
        }
        if (canDragWindow() && hitRect(mouseX, mouseY, x, y, WIDTH, TITLE_H)) {
            dragTarget = 5;
            dragOffsetX = mouseX - x;
            dragOffsetY = mouseY - y;
            return true;
        }
        if (hitRect(mouseX, mouseY, okBtnX(), footBtnY(), 48, 16)) {
            onClose.run();
            return true;
        }
        if (hitRect(mouseX, mouseY, wellX(), wellY(), 40, 24)) {
            setRgb(originalRgb);
            emitLive();
            return true;
        }
        double wcx = wheelX() + (WHEEL_SIZE - 1) / 2.0;
        double wcy = wheelY() + (WHEEL_SIZE - 1) / 2.0;
        double dx = mouseX - wcx, dy = mouseY - wcy;
        if (dx * dx + dy * dy <= (WHEEL_RADIUS + 3.0) * (WHEEL_RADIUS + 3.0)) {
            dragTarget = 1;
            updateWheelFromMouse(mouseX, mouseY);
            return true;
        }
        for (int row = 0; row < 3; row++) {
            int sy = y + SLIDER_START_Y + row * SLIDER_STRIDE;
            if (hitRect(mouseX, mouseY, x + SLIDER_X_OFF - 4, sy - 3, SLIDER_W + 8, SLIDER_H + 6)) {
                dragTarget = row + 2;
                updateSliderFromMouse(row, mouseX);
                return true;
            }
        }
        return true;
    }

    public boolean mouseDragged(double mouseX, double mouseY) {
        if (dragTarget == 5) {
            setPosition(clampX((int) Math.round(mouseX - dragOffsetX)), clampY((int) Math.round(mouseY - dragOffsetY)));
            return true;
        }
        if (dragTarget == 1) {
            updateWheelFromMouse(mouseX, mouseY);
            return true;
        }
        if (dragTarget >= 2 && dragTarget <= 4) {
            updateSliderFromMouse(dragTarget - 2, mouseX);
            return true;
        }
        return true;
    }

    public boolean mouseReleased() {
        dragTarget = 0;
        return true;
    }

    private void updateWheelFromMouse(double mouseX, double mouseY) {
        double wcx = wheelX() + (WHEEL_SIZE - 1) / 2.0;
        double wcy = wheelY() + (WHEEL_SIZE - 1) / 2.0;
        double dx = mouseX - wcx, dy = mouseY - wcy;
        double angle = Math.toDegrees(Math.atan2(dy, dx));
        if (angle < 0.0) angle += 360.0;
        this.hue = (float) angle;
        this.sat = (float) Mth.clamp(Math.hypot(dx, dy) / WHEEL_RADIUS, 0.0, 1.0);
        if (this.val < 0.05f) this.val = 1.0f;
        emitLive();
    }

    private void updateSliderFromMouse(int row, double mouseX) {
        float norm = (float) Mth.clamp((mouseX - (x + SLIDER_X_OFF)) / (double) SLIDER_W, 0.0, 1.0);
        switch (row) {
            case 0 -> this.hue = norm * 360.0f;
            case 1 -> this.sat = norm;
            case 2 -> this.val = norm;
        }
        emitLive();
    }

    private static boolean hitRect(double mx, double my, int rx, int ry, int rw, int rh) {
        return mx >= rx && mx < rx + rw && my >= ry && my < ry + rh;
    }

    public static float[] rgbToHsv(int rgb) {
        float r = ((rgb >> 16) & 0xFF) / 255.0f;
        float g = ((rgb >> 8) & 0xFF) / 255.0f;
        float b = (rgb & 0xFF) / 255.0f;
        float max = Math.max(r, Math.max(g, b));
        float min = Math.min(r, Math.min(g, b));
        float delta = max - min;
        float h;
        if (delta < 1e-5f) h = 0.0f;
        else if (max == r) h = 60.0f * (((g - b) / delta) % 6.0f);
        else if (max == g) h = 60.0f * (((b - r) / delta) + 2.0f);
        else h = 60.0f * (((r - g) / delta) + 4.0f);
        if (h < 0.0f) h += 360.0f;
        float s = max < 1e-5f ? 0.0f : delta / max;
        return new float[]{h, s, max};
    }

    public static int hsvToRgb(float h, float s, float v) {
        float hh = ((h % 360.0f) + 360.0f) % 360.0f;
        float ss = Mth.clamp(s, 0.0f, 1.0f);
        float vv = Mth.clamp(v, 0.0f, 1.0f);
        float c = vv * ss;
        float x = c * (1.0f - Math.abs((hh / 60.0f) % 2.0f - 1.0f));
        float m = vv - c;
        float r1, g1, b1;
        if (hh < 60f) { r1 = c; g1 = x; b1 = 0; }
        else if (hh < 120f) { r1 = x; g1 = c; b1 = 0; }
        else if (hh < 180f) { r1 = 0; g1 = c; b1 = x; }
        else if (hh < 240f) { r1 = 0; g1 = x; b1 = c; }
        else if (hh < 300f) { r1 = x; g1 = 0; b1 = c; }
        else { r1 = c; g1 = 0; b1 = x; }
        int r = Mth.clamp(Math.round((r1 + m) * 255.0f), 0, 255);
        int g = Mth.clamp(Math.round((g1 + m) * 255.0f), 0, 255);
        int b = Mth.clamp(Math.round((b1 + m) * 255.0f), 0, 255);
        return (r << 16) | (g << 8) | b;
    }
}
