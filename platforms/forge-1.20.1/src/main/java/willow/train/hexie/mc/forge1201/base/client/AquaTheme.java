package willow.train.hexie.mc.forge1201.base.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * Classic 2001–2010 Mac OS X Aqua (Tiger / Leopard / Snow Leopard + iTunes) palette and chrome
 * helpers shared across {@code FreePaintStudioScreen}, {@code FreePaintRoofStudioScreen}, and {@code ITrainsScreen}.
 */
public final class AquaTheme {
    public static final int WINDOW_BG_A      = 0xFFF0F2F6;
    public static final int WINDOW_BG_B      = 0xFFE9ECF1;
    public static final int TITLEBAR_TOP     = 0xFFEAECEF;
    public static final int TITLEBAR_BOT     = 0xFFC5CBD4;
    public static final int TOOLBAR_TOP      = 0xFFD9DFE7;
    public static final int TOOLBAR_BOT      = 0xFFC0C8D4;
    public static final int FOOTER_TOP       = 0xFFDCE0E7;
    public static final int FOOTER_BOT       = 0xFFC1C7D1;
    public static final int SIDEBAR_BG       = 0xFFD9E1EC;
    public static final int SIDEBAR_ACTIVE   = 0xFF3E84E8;
    public static final int BORDER_OUTER     = 0xFF6B737F;
    public static final int BORDER_INNER     = 0xFF9EA6B3;
    public static final int BORDER_HIGHLIGHT = 0xE8FFFFFF;

    public static final int TEXT_PRIMARY     = 0xFF202731;
    public static final int TEXT_SECONDARY   = 0xFF556070;
    public static final int TEXT_HEADER_NAVY = 0xFF1A56A6;
    public static final int TEXT_DISABLED    = 0xFF838C99;

    public static final int AQUA_BLUE        = 0xFF2882EC;
    public static final int AQUA_CYAN        = 0xFF58B9FF;
    public static final int AQUA_GREEN       = 0xFF198744;
    public static final int AQUA_RED         = 0xFFC92A2A;
    public static final int AQUA_AMBER       = 0xFFD48806;

    private AquaTheme() {}

    public static void drawWindowFrame(GuiGraphics g, int x0, int y0, int w, int h,
                                       int headerH, int sidebarW, int footerH) {
        int x1 = x0 + w;
        int y1 = y0 + h;
        // Drop shadow
        g.fill(x0 + 3, y0 + 4, x1 + 3, y1 + 4, 0x44000000);
        // Pinstripe window body
        g.fill(x0, y0, x1, y1, WINDOW_BG_A);
        for (int py = y0 + headerH; py < y1 - footerH; py += 2) {
            g.fill(x0 + sidebarW, py, x1, py + 1, WINDOW_BG_B);
        }
        // Brushed-silver title bar gradient
        g.fillGradient(x0, y0, x1, y0 + headerH, TITLEBAR_TOP, TITLEBAR_BOT);
        g.fill(x0 + 1, y0 + 1, x1 - 1, y0 + 2, BORDER_HIGHLIGHT);
        g.fill(x0, y0 + headerH - 1, x1, y0 + headerH, BORDER_INNER);

        // macOS traffic lights (Red / Yellow / Green)
        int cy = y0 + headerH / 2 - 4;
        g.fill(x0 + 8, cy, x0 + 16, cy + 8, 0xFFFF5F56);
        g.renderOutline(x0 + 8, cy, 8, 8, 0xFFE0443E);
        g.fill(x0 + 20, cy, x0 + 28, cy + 8, 0xFFFFBD2E);
        g.renderOutline(x0 + 20, cy, 8, 8, 0xFFDEA123);
        g.fill(x0 + 32, cy, x0 + 40, cy + 8, 0xFF27C93F);
        g.renderOutline(x0 + 32, cy, 8, 8, 0xFF1AAB29);

        // Finder/iTunes blue-gray sidebar
        if (sidebarW > 0) {
            g.fill(x0, y0 + headerH, x0 + sidebarW, y1 - footerH, SIDEBAR_BG);
            g.fill(x0 + sidebarW - 1, y0 + headerH, x0 + sidebarW, y1 - footerH, BORDER_INNER);
        }

        // Bottom status/action bar
        if (footerH > 0) {
            g.fillGradient(x0, y1 - footerH, x1, y1, FOOTER_TOP, FOOTER_BOT);
            g.fill(x0, y1 - footerH, x1, y1 - footerH + 1, BORDER_INNER);
        }

        g.renderOutline(x0, y0, w, h, BORDER_OUTER);
    }

    public static void drawAquaPill(GuiGraphics g, Font font, int x, int y, int w, int h,
                                    String text, boolean active, boolean hovered) {
        int top = active ? 0xFF5FA8F8 : (hovered ? 0xFFF6F8FB : 0xFFECEFF4);
        int bot = active ? 0xFF2575E0 : (hovered ? 0xFFD9E1EC : 0xFFCFD6E0);
        int border = active ? 0xFF1C5CB5 : 0xFF8C96A4;
        int txtCol = active ? 0xFFFFFFFF : TEXT_PRIMARY;
        g.fillGradient(x, y, x + w, y + h, top, bot);
        g.fill(x + 1, y + 1, x + w - 1, y + Math.max(2, h / 3), active ? 0x44FFFFFF : 0x88FFFFFF);
        g.renderOutline(x, y, w, h, border);
        int tw = font.width(text);
        g.drawString(font, text, x + (w - tw) / 2, y + (h - 8) / 2, txtCol, false);
    }

    public static void drawClickableSwatch(GuiGraphics g, int x, int y, int w, int h, int rgb, boolean hovered) {
        g.fill(x, y, x + w, y + h, 0xFF000000 | (rgb & 0xFFFFFF));
        g.fill(x + 1, y + 1, x + w - 1, y + Math.max(2, h / 3), 0x26FFFFFF);
        g.renderOutline(x, y, w, h, hovered ? AQUA_BLUE : 0xFF8490A0);
        g.renderOutline(x + 1, y + 1, w - 2, h - 2, hovered ? 0xCCFFFFFF : 0x66FFFFFF);
    }

    public static void drawText(GuiGraphics g, Font font, String text, int x, int y, int color) {
        if (text != null && !text.isEmpty()) g.drawString(font, text, x, y, color, false);
    }

    public static void drawText(GuiGraphics g, Font font, Component text, int x, int y, int color) {
        if (text != null) g.drawString(font, text, x, y, color, false);
    }

    public static void drawTextCentered(GuiGraphics g, Font font, String text, int cx, int y, int color) {
        if (text != null && !text.isEmpty()) g.drawString(font, text, cx - font.width(text) / 2, y, color, false);
    }
}
