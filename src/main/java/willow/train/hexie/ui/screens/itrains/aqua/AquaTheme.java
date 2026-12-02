package willow.train.hexie.ui.screens.itrains.aqua;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.ui.hud.HudFonts;

/**
 * 2001–2010 Mac OS X Aqua (Tiger / Leopard / Snow Leopard + classic iTunes) palette,
 * Heiti typography helpers, window chrome drawing, and 3-slice / 9-slice atlas primitives.
 */
public final class AquaTheme {
    private AquaTheme() {}

    public static final ResourceLocation ATLAS = HexieConstants.asResource("textures/gui/itrains_aqua.png");
    public static final int TEX_W = 256;
    public static final int TEX_H = 256;

    // Classic Mac OS X 10.4–10.6 Aqua + iTunes palette
    public static final int WINDOW_BG_A = 0xFFF0F2F6;       // Pinstripe light row
    public static final int WINDOW_BG_B = 0xFFE9ECF1;       // Pinstripe alt row
    public static final int TITLEBAR_TOP = 0xFFEAECEF;      // Brushed silver titlebar top
    public static final int TITLEBAR_BOT = 0xFFC5CBD4;      // Brushed silver titlebar bottom
    public static final int TOOLBAR_TOP = 0xFFD9DFE7;       // Consist toolbar top
    public static final int TOOLBAR_BOT = 0xFFC0C8D4;       // Consist toolbar bottom
    public static final int FOOTER_TOP = 0xFFDCE0E7;        // Bottom status bar top
    public static final int FOOTER_BOT = 0xFFC1C7D1;        // Bottom status bar bottom
    public static final int SIDEBAR_BG = 0xFFD9E1EC;        // Finder / iTunes blue-gray source list
    public static final int BORDER_OUTER = 0xFF6B737F;      // Window outer metallic edge
    public static final int BORDER_INNER = 0xFF9EA6B3;      // Section hairline divider
    public static final int BORDER_HIGHLIGHT = 0xE8FFFFFF;  // Top bevel specular hairline

    public static final int TEXT_PRIMARY = 0xFF202731;      // Crisp dark graphite
    public static final int TEXT_SECONDARY = 0xFF556070;    // Muted slate hint
    public static final int TEXT_HEADER_NAVY = 0xFF1A56A6;  // Aqua category header blue
    public static final int TEXT_LCD_TITLE = 0xFF1F2D23;    // Classic iTunes LCD dark ink
    public static final int TEXT_LCD_SUB = 0xFF45594B;      // Classic iTunes LCD secondary ink
    public static final int TEXT_DISABLED = 0xFF838C99;

    public static final int AQUA_BLUE = 0xFF2882EC;
    public static final int AQUA_CYAN = 0xFF58B9FF;
    public static final int AQUA_GREEN = 0xFF198744;
    public static final int AQUA_RED = 0xFFC92A2A;
    public static final int AQUA_AMBER = 0xFFD48806;

    // ---- Heiti Optional Font Helpers (auto-fallback to Minecraft built-in font) ----

    public static int textWidth(Font fallback, String text) {
        return HudFonts.layoutHeiti(fallback, text).width();
    }

    public static int textWidth(Font fallback, Component text) {
        return text == null ? 0 : textWidth(fallback, text.getString());
    }

    public static String trimText(Font fallback, String text, int maxWidth) {
        return HudFonts.trimHeiti(fallback, text, maxWidth);
    }

    public static void drawText(GuiGraphics gui, Font fallback, String text, float x, float y, int color) {
        if (text == null || text.isEmpty()) return;
        HudFonts.layoutHeiti(fallback, text).draw(gui, x, y, color);
    }

    public static void drawText(GuiGraphics gui, Font fallback, Component text, float x, float y, int color) {
        if (text == null) return;
        drawText(gui, fallback, text.getString(), x, y, color);
    }

    public static void drawTextCentered(GuiGraphics gui, Font fallback, String text, int centerX, float y, int color) {
        if (text == null || text.isEmpty()) return;
        HudFonts.Text laid = HudFonts.layoutHeiti(fallback, text);
        laid.draw(gui, centerX - laid.width() / 2f, y, color);
    }

    /** Renders a recessed Mac OS X Aqua color swatch well that highlights softly on hover. */
    public static void drawClickableSwatch(GuiGraphics gui, int x, int y, int w, int h, int rgb, boolean hovered) {
        gui.fill(x, y, x + w, y + h, 0xFF000000 | (rgb & 0xFFFFFF));
        gui.fill(x + 1, y + 1, x + w - 1, y + Math.max(2, h / 3), 0x26FFFFFF);
        gui.renderOutline(x, y, w, h, hovered ? AQUA_BLUE : 0xFF8490A0);
        gui.renderOutline(x + 1, y + 1, w - 2, h - 2, hovered ? 0xCCFFFFFF : 0x66FFFFFF);
        if (hovered) {
            gui.renderOutline(x - 1, y - 1, w + 2, h + 2, 0x9958B0FF);
        }
    }

    // ---- Window Chrome Drawing Helpers ----

    public static void drawWindowFrame(
            GuiGraphics gui, int x0, int y0, int w, int h,
            int headerH, int topAreaH, int sidebarW, int footerH, boolean hasTrainBar) {
        int x1 = x0 + w;
        int y1 = y0 + h;
        final int corner = 8;

        // Soft macOS drop shadow tucked cleanly inside the rounded corners
        gui.fill(x0 + 6, y0 + 3, x1 - 2, y1 + 4, 0x26000000);
        gui.fill(x0 + 2, y0 + 6, x1 + 4, y1 - 3, 0x22000000);
        gui.fill(x0 + 4, y0 + 4, x1 + 2, y1 + 2, 0x24000000);

        // Main content area: classic Mac OS X Tiger/Snow Leopard subtle 2px horizontal pinstripe
        gui.fill(x0 + sidebarW, y0 + topAreaH, x1, y1 - footerH, WINDOW_BG_A);
        for (int py = y0 + topAreaH; py < y1 - footerH; py += 2) {
            gui.fill(x0 + sidebarW, py, x1, Math.min(py + 1, y1 - footerH), WINDOW_BG_B);
        }

        // Left sidebar: Finder / iTunes blue-gray source list
        gui.fill(x0, y0 + topAreaH, x0 + sidebarW, y1 - footerH, SIDEBAR_BG);

        // Unified brushed-silver metallic Titlebar
        int titleSplit = lerpColor(TITLEBAR_TOP, TITLEBAR_BOT, Math.min(1.0f, corner / (float) Math.max(1, headerH)));
        gui.fillGradient(x0 + corner, y0, x1 - corner, y0 + corner, TITLEBAR_TOP, titleSplit);
        if (headerH > corner) {
            gui.fillGradient(x0, y0 + corner, x1, y0 + headerH, titleSplit, TITLEBAR_BOT);
        }
        gui.hLine(x0 + corner, x1 - corner - 1, y0 + 1, BORDER_HIGHLIGHT);

        // Optional Consist Toolbar
        if (hasTrainBar) {
            gui.fillGradient(x0, y0 + headerH, x1, y0 + topAreaH, TOOLBAR_TOP, TOOLBAR_BOT);
            gui.hLine(x0 + 1, x1 - 2, y0 + headerH + 1, 0x99FFFFFF);
        }

        // Brushed-silver metallic Footer status bar
        int footSplit = lerpColor(FOOTER_TOP, FOOTER_BOT, Math.max(0.0f, (footerH - corner) / (float) Math.max(1, footerH)));
        if (footerH > corner) {
            gui.fillGradient(x0, y1 - footerH, x1, y1 - corner, FOOTER_TOP, footSplit);
        }
        gui.fillGradient(x0 + corner, y1 - corner, x1 - corner, y1, footSplit, FOOTER_BOT);
        gui.hLine(x0 + 1, x1 - 2, y1 - footerH + 1, 0xB8FFFFFF);
        gui.hLine(x0 + corner, x1 - corner - 1, y1 - 2, 0x55FFFFFF);

        // Crisp metallic section dividers
        gui.hLine(x0 + 1, x1 - 2, y0 + headerH, 0xFF8C94A1);
        if (hasTrainBar) {
            gui.hLine(x0 + 1, x1 - 2, y0 + topAreaH, BORDER_INNER);
        }
        gui.hLine(x0 + 1, x1 - 2, y1 - footerH, 0xFF8E96A3);
        if (sidebarW > 0) {
            gui.vLine(x0 + sidebarW, y0 + topAreaH, y1 - footerH, BORDER_INNER);
        }

        // Outer metallic edges connecting the 4 anti-aliased rounded corners
        gui.hLine(x0 + corner, x1 - corner - 1, y0, BORDER_OUTER);
        gui.hLine(x0 + corner, x1 - corner - 1, y1 - 1, BORDER_OUTER);
        gui.vLine(x0, y0 + corner, y1 - corner - 1, BORDER_OUTER);
        gui.vLine(x1 - 1, y0 + corner, y1 - corner - 1, BORDER_OUTER);

        // Anti-aliased 8x8 rounded Mac OS X window corners
        RenderSystem.enableBlend();
        gui.blit(ATLAS, x0, y0, 0, 196, corner, corner, TEX_W, TEX_H);
        gui.blit(ATLAS, x1 - corner, y0, 10, 196, corner, corner, TEX_W, TEX_H);
        gui.blit(ATLAS, x0, y1 - corner, 20, 196, corner, corner, TEX_W, TEX_H);
        gui.blit(ATLAS, x1 - corner, y1 - corner, 30, 196, corner, corner, TEX_W, TEX_H);
        RenderSystem.disableBlend();
    }

    private static int lerpColor(int c1, int c2, float t) {
        float k = Mth.clamp(t, 0.0f, 1.0f);
        int a = (int) Mth.lerp(k, (c1 >>> 24) & 0xFF, (c2 >>> 24) & 0xFF);
        int r = (int) Mth.lerp(k, (c1 >>> 16) & 0xFF, (c2 >>> 16) & 0xFF);
        int g = (int) Mth.lerp(k, (c1 >>> 8) & 0xFF, (c2 >>> 8) & 0xFF);
        int b = (int) Mth.lerp(k, c1 & 0xFF, c2 & 0xFF);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** Renders the single delicate 8x8 Mac OS X inspector close orb (red) at top-left of the titlebar. */
    public static void drawCloseOrb(GuiGraphics gui, int x, int y, boolean closeHovered) {
        RenderSystem.enableBlend();
        gui.blit(ATLAS, x, y, closeHovered ? 94 : 84, 80, 8, 8, TEX_W, TEX_H);
        RenderSystem.disableBlend();
    }

    /** Renders the recessed classic iTunes 7–9 celadon LCD status capsule in the header. */
    public static void drawItunesLcd(GuiGraphics gui, int x, int y, int w, int h) {
        blitNineSlice(gui, x, y, w, h, 192, 120, 64, 18, 6, 5);
    }

    /** Renders the 16x16 glossy Aqua iTrains app icon. */
    public static void drawAppIcon(GuiGraphics gui, int x, int y) {
        RenderSystem.enableBlend();
        gui.blit(ATLAS, x, y, 144, 80, 16, 16, TEX_W, TEX_H);
        RenderSystem.disableBlend();
    }

    /** Renders an Aqua vertical scrollbar with glossy blue gel capsule thumb. */
    public static void drawVerticalScrollbar(GuiGraphics gui, int x, int top, int height, int scroll, int maxScroll, int visible, int total) {
        if (maxScroll <= 0 || total <= 0 || height < 12) return;
        int w = 6;
        gui.fill(x, top, x + w, top + height, 0xFFDDE2EA);
        gui.vLine(x, top, top + height - 1, 0xFFBFC6D1);
        gui.vLine(x + w - 1, top, top + height - 1, 0xFFCFD6E0);

        int thumbH = Math.max(16, (height * visible) / total);
        int thumbOff = (height - thumbH) * scroll / maxScroll;
        int ty = top + thumbOff;
        gui.fill(x + 1, ty + 1, x + w - 1, ty + thumbH - 1, 0xFF4296F2);
        gui.fill(x + 1, ty + 1, x + 3, ty + thumbH - 1, 0xFF88CAFF);
        gui.fill(x + w - 2, ty + 1, x + w - 1, ty + thumbH - 1, 0xFF72C2FF);
        gui.hLine(x + 2, x + w - 3, ty, 0xFF2C6CC0);
        gui.hLine(x + 2, x + w - 3, ty + thumbH - 1, 0xFF245AA8);
    }

    /** Renders an Aqua horizontal scrollbar indicator under the consist bar. */
    public static void drawHorizontalScrollbar(GuiGraphics gui, int left, int y, int width, int scroll, int maxScroll, int visible, int total) {
        if (maxScroll <= 0 || total <= 0 || width < 16) return;
        gui.fill(left, y, left + width, y + 3, 0xFFB4BDCB);
        int thumbW = Math.max(18, (width * visible) / total);
        int thumbOff = (width - thumbW) * scroll / maxScroll;
        gui.fill(left + thumbOff, y, left + thumbOff + thumbW, y + 1, 0xFF82C8FF);
        gui.fill(left + thumbOff, y + 1, left + thumbOff + thumbW, y + 2, 0xFF2E84EC);
        gui.fill(left + thumbOff, y + 2, left + thumbOff + thumbW, y + 3, 0xFF6BBFFF);
    }

    /** Draws a compact 16px Aqua consist pill (0=silver normal, 1=silver hover, 2=aqua blue active, 3=disabled). */
    public static void drawCompactPill(GuiGraphics gui, int x, int y, int w, int h, int stateIdx) {
        int u = Mth.clamp(stateIdx, 0, 3) * 64;
        blitHorizontal3Slice(gui, x, y, w, h, u, 60, 64, 16, 6);
    }

    // ---- Blitting Primitives (3-Slice & 9-Slice) ----

    public static void blitHorizontal3Slice(GuiGraphics gui, int x, int y, int w, int h, int u, int v, int sw, int sh, int cap) {
        if (w <= 0 || h <= 0) return;
        RenderSystem.enableBlend();
        int c = Math.min(cap, Math.min(w / 2, sw / 2));
        int midW = w - c * 2;
        int srcMidW = sw - c * 2;
        if (c > 0) {
            gui.blit(ATLAS, x, y, c, h, u, v, c, sh, TEX_W, TEX_H);
            gui.blit(ATLAS, x + w - c, y, c, h, u + sw - c, v, c, sh, TEX_W, TEX_H);
        }
        if (midW > 0 && srcMidW > 0) {
            gui.blit(ATLAS, x + c, y, midW, h, u + c, v, srcMidW, sh, TEX_W, TEX_H);
        }
        RenderSystem.disableBlend();
    }

    public static void blitNineSlice(GuiGraphics gui, int x, int y, int w, int h, int u, int v, int sw, int sh, int borderX, int borderY) {
        if (w <= 0 || h <= 0) return;
        RenderSystem.enableBlend();
        int bx = Math.min(borderX, Math.min(w / 2, sw / 2));
        int by = Math.min(borderY, Math.min(h / 2, sh / 2));
        int mw = w - bx * 2;
        int mh = h - by * 2;
        int smw = sw - bx * 2;
        int smh = sh - by * 2;

        gui.blit(ATLAS, x, y, bx, by, u, v, bx, by, TEX_W, TEX_H);
        gui.blit(ATLAS, x + w - bx, y, bx, by, u + sw - bx, v, bx, by, TEX_W, TEX_H);
        gui.blit(ATLAS, x, y + h - by, bx, by, u, v + sh - by, bx, by, TEX_W, TEX_H);
        gui.blit(ATLAS, x + w - bx, y + h - by, bx, by, u + sw - bx, v + sh - by, bx, by, TEX_W, TEX_H);

        if (mw > 0 && smw > 0) {
            gui.blit(ATLAS, x + bx, y, mw, by, u + bx, v, smw, by, TEX_W, TEX_H);
            gui.blit(ATLAS, x + bx, y + h - by, mw, by, u + bx, v + sh - by, smw, by, TEX_W, TEX_H);
        }
        if (mh > 0 && smh > 0) {
            gui.blit(ATLAS, x, y + by, bx, mh, u, v + by, bx, smh, TEX_W, TEX_H);
            gui.blit(ATLAS, x + w - bx, y + by, bx, mh, u + sw - bx, v + by, bx, smh, TEX_W, TEX_H);
        }
        if (mw > 0 && mh > 0 && smw > 0 && smh > 0) {
            gui.blit(ATLAS, x + bx, y + by, mw, mh, u + bx, v + by, smw, smh, TEX_W, TEX_H);
        }
        RenderSystem.disableBlend();
    }
}
