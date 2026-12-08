package willow.train.hexie.mc.forge1201.base.client;

import java.awt.Color;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * Interactive floating Mac OS X Aqua HSV color picker (Saturation/Value square + Hue slider + Hex preview)
 * shared by FreePaint studios and {@code ITrainsScreen}.
 */
public final class AquaColorPicker {
    public static final int WIDTH = 148;
    public static final int HEIGHT = 128;
    private static final int SV_X = 8, SV_Y = 20, SV_SIZE = 92;
    private static final int HUE_X = 108, HUE_Y = 20, HUE_W = 14, HUE_H = 92;

    private int x, y;
    private float hue, sat, val;
    private final IntConsumer onChange;
    private boolean draggingSv, draggingHue;

    public AquaColorPicker(int x, int y, int initialRgb, IntConsumer onChange) {
        this.x = x;
        this.y = y;
        this.onChange = onChange;
        setRgb(initialRgb);
    }

    public void setPosition(int x, int y) {
        this.x = x;
        this.y = y;
    }

    public void setRgb(int rgb) {
        float[] hsb = Color.RGBtoHSB((rgb >>> 16) & 0xFF, (rgb >>> 8) & 0xFF, rgb & 0xFF, null);
        this.hue = hsb[0];
        this.sat = hsb[1];
        this.val = hsb[2];
    }

    public int rgb() {
        return Color.HSBtoRGB(hue, sat, val) & 0xFFFFFF;
    }

    public boolean contains(double mx, double my) {
        return mx >= x && mx <= x + WIDTH && my >= y && my <= y + HEIGHT;
    }

    public void render(GuiGraphics g, Font font) {
        g.fill(x + 2, y + 2, x + WIDTH + 2, y + HEIGHT + 2, 0x55000000);
        g.fill(x, y, x + WIDTH, y + HEIGHT, AquaTheme.WINDOW_BG_A);
        g.fillGradient(x, y, x + WIDTH, y + 16, AquaTheme.TITLEBAR_TOP, AquaTheme.TITLEBAR_BOT);
        g.renderOutline(x, y, WIDTH, HEIGHT, AquaTheme.BORDER_OUTER);
        AquaTheme.drawText(g, font, String.format("#%06X", rgb()), x + 8, y + 4, AquaTheme.TEXT_PRIMARY);
        AquaTheme.drawClickableSwatch(g, x + WIDTH - 24, y + 3, 18, 10, rgb(), false);

        // SV grid (coarse 4px cells for fast crisp UI rendering)
        int step = 4;
        for (int dy = 0; dy < SV_SIZE; dy += step) {
            float v = 1.0f - (dy / (float) SV_SIZE);
            for (int dx = 0; dx < SV_SIZE; dx += step) {
                float s = dx / (float) SV_SIZE;
                int argb = 0xFF000000 | (Color.HSBtoRGB(hue, s, v) & 0xFFFFFF);
                g.fill(x + SV_X + dx, y + SV_Y + dy,
                        x + SV_X + Math.min(SV_SIZE, dx + step),
                        y + SV_Y + Math.min(SV_SIZE, dy + step), argb);
            }
        }
        g.renderOutline(x + SV_X - 1, y + SV_Y - 1, SV_SIZE + 2, SV_SIZE + 2, AquaTheme.BORDER_INNER);
        int cx = x + SV_X + Math.round(sat * SV_SIZE);
        int cy = y + SV_Y + Math.round((1.0f - val) * SV_SIZE);
        g.renderOutline(cx - 3, cy - 3, 6, 6, 0xFFFFFFFF);
        g.renderOutline(cx - 4, cy - 4, 8, 8, 0xFF000000);

        // Hue bar
        for (int dy = 0; dy < HUE_H; dy += 2) {
            float h = dy / (float) HUE_H;
            int argb = 0xFF000000 | (Color.HSBtoRGB(h, 1.0f, 1.0f) & 0xFFFFFF);
            g.fill(x + HUE_X, y + HUE_Y + dy, x + HUE_X + HUE_W, y + HUE_Y + Math.min(HUE_H, dy + 2), argb);
        }
        g.renderOutline(x + HUE_X - 1, y + HUE_Y - 1, HUE_W + 2, HUE_H + 2, AquaTheme.BORDER_INNER);
        int hy = y + HUE_Y + Math.round(hue * HUE_H);
        g.fill(x + HUE_X - 2, hy - 1, x + HUE_X + HUE_W + 2, hy + 2, 0xFFFFFFFF);
        g.renderOutline(x + HUE_X - 2, hy - 1, HUE_W + 4, 3, 0xFF000000);
    }

    public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0 || !contains(mx, my)) return false;
        if (mx >= x + SV_X && mx <= x + SV_X + SV_SIZE && my >= y + SV_Y && my <= y + SV_Y + SV_SIZE) {
            draggingSv = true;
            updateSv(mx, my);
            return true;
        }
        if (mx >= x + HUE_X && mx <= x + HUE_X + HUE_W && my >= y + HUE_Y && my <= y + HUE_Y + HUE_H) {
            draggingHue = true;
            updateHue(my);
            return true;
        }
        return true;
    }

    public boolean mouseDragged(double mx, double my) {
        if (draggingSv) { updateSv(mx, my); return true; }
        if (draggingHue) { updateHue(my); return true; }
        return false;
    }

    public void mouseReleased() {
        draggingSv = false;
        draggingHue = false;
    }

    private void updateSv(double mx, double my) {
        sat = Math.max(0f, Math.min(1f, (float) ((mx - (x + SV_X)) / SV_SIZE)));
        val = Math.max(0f, Math.min(1f, 1.0f - (float) ((my - (y + SV_Y)) / SV_SIZE)));
        if (onChange != null) onChange.accept(rgb());
    }

    private void updateHue(double my) {
        hue = Math.max(0f, Math.min(0.999f, (float) ((my - (y + HUE_Y)) / HUE_H)));
        if (onChange != null) onChange.accept(rgb());
    }
}
