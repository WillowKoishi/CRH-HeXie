package willow.train.hexie.mc.neoforge1211.base.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import willow.train.hexie.HexieCore;
import willow.train.hexie.mc.neoforge1211.traincontrol.HudFonts;

/**
 * Classic 2001–2010 Mac OS X Aqua (Tiger / Leopard / Snow Leopard + classic iTunes) palette,
 * Heiti typography helpers, authentic {@code itrains_aqua.png} 3-slice/9-slice window chrome,
 * single red inspector close orb, iTunes LCD capsule, and gel scrollbars — strictly via
 * {@link GuiGraphics} (ZERO {@code VertexConsumer}, ZERO {@code DynamicTexture}).
 */
public final class AquaTheme {
    public static final ResourceLocation ATLAS =
            ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "textures/gui/itrains_aqua.png");
    public static final int TEX_W = 256;
    public static final int TEX_H = 256;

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
    public static final int TEXT_LCD_TITLE   = 0xFF1F2D23;
    public static final int TEXT_LCD_SUB     = 0xFF45594B;
    public static final int TEXT_DISABLED    = 0xFF838C99;

    public static final int AQUA_BLUE        = 0xFF2882EC;
    public static final int AQUA_CYAN        = 0xFF58B9FF;
    public static final int AQUA_GREEN       = 0xFF198744;
    public static final int AQUA_RED         = 0xFFC92A2A;
    public static final int AQUA_AMBER       = 0xFFD48806;

    private AquaTheme() {}

    /** Backward-compatible 8-arg window frame delegate (renders rounded Aqua chrome cleanly). */
    public static void drawWindowFrame(GuiGraphics g, int x0, int y0, int w, int h,
                                       int headerH, int sidebarW, int footerH) {
        drawWindowFrame(g, x0, y0, w, h, headerH, headerH, sidebarW, footerH, false);
    }

    /** Full Ref 10-arg Aqua window chrome with optional consist bar and 8×8 rounded corners. */
    public static void drawWindowFrame(GuiGraphics gui, int x0, int y0, int w, int h,
                                       int headerH, int topAreaH, int sidebarW, int footerH, boolean hasTrainBar) {
        drawWindowFrame(gui, x0, y0, w, h, headerH, topAreaH, sidebarW, footerH, hasTrainBar, false);
    }

    public static void drawWindowFrame(GuiGraphics gui, int x0, int y0, int w, int h,
                                       int headerH, int topAreaH, int sidebarW, int footerH, boolean hasTrainBar,
                                       boolean fullscreen) {
        int x1 = x0 + w;
        int y1 = y0 + h;
        final int corner = fullscreen ? 0 : 8;

        // Soft macOS drop shadow tucked inside rounded corners
        if (!fullscreen) {
            gui.fill(x0 + 6, y0 + 3, x1 - 2, y1 + 4, 0x26000000);
            gui.fill(x0 + 2, y0 + 6, x1 + 4, y1 - 3, 0x22000000);
            gui.fill(x0 + 4, y0 + 4, x1 + 2, y1 + 2, 0x24000000);
        }

        // Main content pinstripe
        gui.fill(x0 + sidebarW, y0 + topAreaH, x1, y1 - footerH, WINDOW_BG_A);
        for (int py = y0 + topAreaH; py < y1 - footerH; py += 2) {
            gui.fill(x0 + sidebarW, py, x1, Math.min(py + 1, y1 - footerH), WINDOW_BG_B);
        }

        // Finder / iTunes blue-gray sidebar
        if (sidebarW > 0) {
            gui.fill(x0, y0 + topAreaH, x0 + sidebarW, y1 - footerH, SIDEBAR_BG);
        }

        // Unified brushed-silver metallic Titlebar
        int titleSplit = lerpColor(TITLEBAR_TOP, TITLEBAR_BOT, Math.min(1.0f, corner / (float) Math.max(1, headerH)));
        gui.fillGradient(x0 + corner, y0, x1 - corner, y0 + corner, TITLEBAR_TOP, titleSplit);
        if (headerH > corner) {
            gui.fillGradient(x0, y0 + corner, x1, y0 + headerH, titleSplit, TITLEBAR_BOT);
        }
        gui.hLine(x0 + corner, x1 - corner - 1, y0 + 1, BORDER_HIGHLIGHT);

        // Optional Consist Toolbar
        if (hasTrainBar && topAreaH > headerH) {
            gui.fillGradient(x0, y0 + headerH, x1, y0 + topAreaH, TOOLBAR_TOP, TOOLBAR_BOT);
            gui.hLine(x0 + 1, x1 - 2, y0 + headerH + 1, 0x99FFFFFF);
        }

        // Brushed-silver metallic Footer status bar
        if (footerH > 0) {
            int footSplit = lerpColor(FOOTER_TOP, FOOTER_BOT, Math.max(0.0f, (footerH - corner) / (float) Math.max(1, footerH)));
            if (footerH > corner) {
                gui.fillGradient(x0, y1 - footerH, x1, y1 - corner, FOOTER_TOP, footSplit);
            }
            gui.fillGradient(x0 + corner, y1 - corner, x1 - corner, y1, footSplit, FOOTER_BOT);
            gui.hLine(x0 + 1, x1 - 2, y1 - footerH + 1, 0xB8FFFFFF);
            gui.hLine(x0 + corner, x1 - corner - 1, y1 - 2, 0x55FFFFFF);
            gui.hLine(x0 + 1, x1 - 2, y1 - footerH, 0xFF8E96A3);
        }

        // Metallic section dividers
        gui.hLine(x0 + 1, x1 - 2, y0 + headerH, 0xFF8C94A1);
        if (hasTrainBar && topAreaH > headerH) {
            gui.hLine(x0 + 1, x1 - 2, y0 + topAreaH, BORDER_INNER);
        }
        if (sidebarW > 0) {
            gui.vLine(x0 + sidebarW, y0 + topAreaH, y1 - footerH, BORDER_INNER);
        }

        if (fullscreen) return;
        // Outer metallic edges connecting 4 rounded corners
        gui.hLine(x0 + corner, x1 - corner - 1, y0, BORDER_OUTER);
        gui.hLine(x0 + corner, x1 - corner - 1, y1 - 1, BORDER_OUTER);
        gui.vLine(x0, y0 + corner, y1 - corner - 1, BORDER_OUTER);
        gui.vLine(x1 - 1, y0 + corner, y1 - corner - 1, BORDER_OUTER);

        // Anti-aliased 8x8 rounded Mac OS X corners from itrains_aqua.png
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

    public static void drawCloseOrb(GuiGraphics gui, int x, int y, boolean hovered) {
        RenderSystem.enableBlend();
        gui.blit(ATLAS, x, y, hovered ? 94 : 84, 80, 8, 8, TEX_W, TEX_H);
        RenderSystem.disableBlend();
    }

    /** Renders the Mac OS X Panther/Tiger traffic-light trio (Red Close, Yellow Minimize, Green Zoom). */
    public static void drawTrafficLights(GuiGraphics gui, int x, int y,
                                         boolean closeHovered, boolean minHovered, boolean zoomHovered) {
        RenderSystem.enableBlend();
        gui.blit(ATLAS, x, y, closeHovered ? 94 : 84, 80, 8, 8, TEX_W, TEX_H);
        gui.blit(ATLAS, x + 12, y, 104, 80, 8, 8, TEX_W, TEX_H);
        gui.blit(ATLAS, x + 24, y, 114, 80, 8, 8, TEX_W, TEX_H);
        RenderSystem.disableBlend();
        if (minHovered) {
            gui.hLine(x + 14, x + 17, y + 4, 0xCC6B4200);
        }
        if (zoomHovered) {
            gui.hLine(x + 26, x + 29, y + 4, 0xCC0D4F18);
            gui.vLine(x + 27, y + 2, y + 5, 0xCC0D4F18);
        }
    }

    /** The fullscreen control uses opposing arrows instead of the classic zoom plus. */
    public static void drawFullscreenLights(GuiGraphics gui, int x, int y, boolean closeHover,
                                            boolean greenHover, boolean fullscreen) {
        drawTrafficLights(gui, x, y, closeHover, false, false);
        if (!greenHover) return;
        int ink = 0xEA0D4F18;
        int gx = x + 24;
        for (int i = 0; i < 3; i++) {
            int j = fullscreen ? 2 - i : i;
            gui.hLine(gx + (fullscreen ? 4 : 4 + j), gx + (fullscreen ? 6 - j : 6), y + 1 + i, ink);
            gui.hLine(gx + (fullscreen ? 1 + j : 1), gx + (fullscreen ? 3 : 3 - j), y + 6 - i, ink);
        }
    }

    /** Renders a classic Mac OS X Tiger {@code NSBox} recessed translucent group container. */
    public static void drawGroupBox(GuiGraphics gui, int x, int y, int w, int h) {
        if (w < 6 || h < 6) return;
        gui.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0x52FFFFFF);
        gui.fill(x + 2, y + 2, x + w - 2, y + h - 2, 0x160E2038);
        gui.hLine(x + 2, x + w - 3, y, 0xFFADB5C2);
        gui.hLine(x + 2, x + w - 3, y + h - 1, 0xFFB8C0CC);
        gui.vLine(x, y + 2, y + h - 3, 0xFFB2BAC6);
        gui.vLine(x + w - 1, y + 2, y + h - 3, 0xFFB2BAC6);
        gui.fill(x + 1, y + 1, x + 2, y + 2, 0xFFB2BAC6);
        gui.fill(x + w - 2, y + 1, x + w - 1, y + 2, 0xFFB2BAC6);
        gui.fill(x + 1, y + h - 2, x + 2, y + h - 1, 0xFFB8C0CC);
        gui.fill(x + w - 2, y + h - 2, x + w - 1, y + h - 1, 0xFFB8C0CC);
        gui.hLine(x + 2, x + w - 3, y + h, 0xAAFFFFFF);
    }

    /**
     * Renders an authentic Mac OS X Aqua button using the 3-slice atlas sprites:
     * 18px Silver Pill ({@code v=0}), 18px Pulsing Blue Gel Primary ({@code v=20}),
     * or 16px Compact Aqua Pill ({@code v=60}).
     */
    public static void drawAquaPill(GuiGraphics gui, Font fallback, int x, int y, int w, int h,
                                    String label, boolean hovered, boolean active, boolean primaryDefault) {
        boolean compact = h <= 16 && !primaryDefault;
        if (compact) {
            int stateIdx = active ? 2 : (hovered ? 1 : 0);
            drawCompactPill(gui, x, y, w, h, stateIdx);
        } else {
            int v = primaryDefault ? 20 : 0;
            int col = primaryDefault ? (hovered ? 1 : 0) : (active ? 2 : (hovered ? 1 : 0));
            blitHorizontal3Slice(gui, x, y, w, h, col * 64, v, 64, 18, 7);
            if (primaryDefault) {
                float pulse = 0.5f + 0.5f * (float) Math.sin(System.currentTimeMillis() / 420.0);
                int glowAlpha = Math.round((0.06f + 0.14f * pulse) * 255.0f);
                gui.fill(x + 5, y + 2, x + w - 5, y + h / 2, (glowAlpha << 24) | 0xA8E0FF);
            }
        }
        if (label == null || label.isEmpty()) return;
        boolean whiteText = primaryDefault || active;
        String clipped = trimText(fallback, label, Math.max(4, w - 8));
        int tw = textWidth(fallback, clipped);
        float tx = x + (w - tw) / 2.0f;
        float ty = y + (h - 9.0f) / 2.0f;
        if (whiteText) {
            drawText(gui, fallback, clipped, tx, ty - 0.5f, 0x550B2A5A);
            drawText(gui, fallback, clipped, tx, ty, 0xFFFFFFFF);
        } else {
            drawText(gui, fallback, clipped, tx, ty + 0.7f, 0x99FFFFFF);
            drawText(gui, fallback, clipped, tx, ty, TEXT_PRIMARY);
        }
    }

    /** Renders a Mac OS X 10.4 Tiger Unified-Toolbar {@code NSSegmentedControl} capsule bar. */
    public static void drawSegmentedControl(GuiGraphics gui, Font fallback, int x, int y, int w, int h,
                                            String[] labels, int activeIdx, int hoveredIdx) {
        if (labels == null || labels.length == 0 || w <= 0 || h <= 0) return;
        int n = labels.length;
        int[] widths = new int[n];
        int curX = x;
        for (int i = 0; i < n; i++) {
            int segW = (i == n - 1) ? (x + w - curX) : (w / n);
            widths[i] = segW;
            curX += segW;
        }
        drawSegmentedControlByWidths(gui, fallback, x, y, h, labels, widths, activeIdx, hoveredIdx);
    }

    /** Renders a variable-width Tiger {@code NSSegmentedControl} capsule bar with per-segment mouse hover. */
    public static void drawSegmentedControl(GuiGraphics gui, Font fallback, int x, int y, int h,
                                            String[] labels, int[] widths, int activeIdx, int mouseX, int mouseY) {
        if (labels == null || widths == null || labels.length == 0 || widths.length != labels.length || h <= 0) return;
        int hoveredIdx = -1;
        if (mouseY >= y && mouseY < y + h) {
            int curX = x;
            for (int i = 0; i < widths.length; i++) {
                if (mouseX >= curX && mouseX < curX + widths[i]) {
                    hoveredIdx = i;
                    break;
                }
                curX += widths[i];
            }
        }
        drawSegmentedControlByWidths(gui, fallback, x, y, h, labels, widths, activeIdx, hoveredIdx);
    }

    private static void drawSegmentedControlByWidths(GuiGraphics gui, Font fallback, int x, int y, int h,
                                                     String[] labels, int[] widths, int activeIdx, int hoveredIdx) {
        int n = labels.length;
        int curX = x;
        for (int i = 0; i < n; i++) {
            int segW = widths[i];
            if (segW <= 0) continue;
            boolean isActive = i == activeIdx;
            boolean isHov = i == hoveredIdx && !isActive;
            int stateU = isActive ? 128 : (isHov ? 64 : 0);
            if (n == 1) {
                blitHorizontal3Slice(gui, curX, y, segW, h, stateU, 40, 64, 18, 5);
            } else {
                RenderSystem.enableBlend();
                int cap = Math.min(5, segW / 2);
                if (i == 0) {
                    gui.blit(ATLAS, curX, y, cap, h, stateU, 40, cap, 18, TEX_W, TEX_H);
                    if (segW > cap) {
                        gui.blit(ATLAS, curX + cap, y, segW - cap, h, stateU + cap, 40, 64 - cap * 2, 18, TEX_W, TEX_H);
                    }
                } else if (i == n - 1) {
                    if (segW > cap) {
                        gui.blit(ATLAS, curX, y, segW - cap, h, stateU + cap, 40, 64 - cap * 2, 18, TEX_W, TEX_H);
                    }
                    gui.blit(ATLAS, curX + segW - cap, y, cap, h, stateU + 64 - cap, 40, cap, 18, TEX_W, TEX_H);
                } else {
                    gui.blit(ATLAS, curX, y, segW, h, stateU + 5, 40, 54, 18, TEX_W, TEX_H);
                }
                RenderSystem.disableBlend();
            }
            if (i > 0) {
                gui.vLine(curX, y + 1, y + h - 2, (isActive || i - 1 == activeIdx) ? 0xFF4F5661 : 0xFF8C94A1);
            }
            String lbl = trimText(fallback, labels[i], Math.max(4, segW - 4));
            int tw = textWidth(fallback, lbl);
            float tx = curX + (segW - tw) / 2.0f;
            float ty = y + (h - 9.0f) / 2.0f;
            if (isActive) {
                drawText(gui, fallback, lbl, tx, ty - 0.5f, 0x66000000);
                drawText(gui, fallback, lbl, tx, ty, 0xFFFFFFFF);
            } else {
                drawText(gui, fallback, lbl, tx, ty + 0.6f, 0x99FFFFFF);
                drawText(gui, fallback, lbl, tx, ty, TEXT_PRIMARY);
            }
            curX += segW;
        }
    }

    /** Renders a Mac OS X Tiger {@code NSPopUpButton} with Aqua blue double-chevron cap on the right. */
    public static void drawPopupButton(GuiGraphics gui, Font fallback, int x, int y, int w, int h,
                                       String label, boolean hovered, boolean highlighted) {
        int capW = 13;
        int leftW = Math.max(8, w - capW);
        blitHorizontal3Slice(gui, x, y, w, h, hovered ? 64 : 0, 40, 64, 18, 5);
        RenderSystem.enableBlend();
        int capSrcU = highlighted ? 128 : (hovered ? 64 : 0);
        int capSrcV = 20;
        int rc = Math.min(6, capW / 2);
        gui.blit(ATLAS, x + leftW, y, capW - rc, h, capSrcU + rc, capSrcV, 64 - rc * 2, 18, TEX_W, TEX_H);
        gui.blit(ATLAS, x + w - rc, y, rc, h, capSrcU + 64 - rc, capSrcV, rc, 18, TEX_W, TEX_H);
        RenderSystem.disableBlend();
        gui.vLine(x + leftW, y + 1, y + h - 2, 0xFF3474C4);

        int ax = x + leftW + capW / 2;
        int ay = y + h / 2;
        gui.fill(ax, ay - 3, ax + 1, ay - 2, 0xFFFFFFFF);
        gui.fill(ax - 1, ay - 2, ax + 2, ay - 1, 0xFFFFFFFF);
        gui.fill(ax - 1, ay + 1, ax + 2, ay + 2, 0xFFFFFFFF);
        gui.fill(ax, ay + 2, ax + 1, ay + 3, 0xFFFFFFFF);

        String clipped = trimText(fallback, label, Math.max(4, leftW - 7));
        float ty = y + (h - 9.0f) / 2.0f;
        drawText(gui, fallback, clipped, x + 5, ty + 0.6f, 0x99FFFFFF);
        drawText(gui, fallback, clipped, x + 5, ty, TEXT_PRIMARY);
    }

    /** Renders a glossy Mac OS X Aqua horizontal slider groove with sky-blue fill and 14x14 crystal orb knob. */
    public static void drawAquaSlider(GuiGraphics gui, int x, int y, int w, float normValue, boolean hovered) {
        float v = Mth.clamp(normValue, 0.0f, 1.0f);
        int trackY = y + 3;
        blitHorizontal3Slice(gui, x, trackY, w, 8, 0, 104, 64, 8, 4);
        int knobSize = 14;
        int travel = Math.max(0, w - knobSize);
        int knobX = x + Math.round(v * travel);
        int fillW = Math.min(w, (knobX - x) + knobSize / 2 + 2);
        if (fillW >= 6) {
            blitHorizontal3Slice(gui, x, trackY, fillW, 8, 64, 104, 64, 8, 4);
        }
        RenderSystem.enableBlend();
        gui.blit(ATLAS, knobX, y, hovered ? 148 : 132, 101, knobSize, knobSize, TEX_W, TEX_H);
        RenderSystem.disableBlend();
    }

    public static void drawItunesLcd(GuiGraphics gui, int x, int y, int w, int h) {
        blitNineSlice(gui, x, y, w, h, 192, 120, 64, 18, 6, 5);
    }

    public static void drawAppIcon(GuiGraphics gui, int x, int y) {
        RenderSystem.enableBlend();
        gui.blit(ATLAS, x, y, 144, 80, 16, 16, TEX_W, TEX_H);
        RenderSystem.disableBlend();
    }

    public static void drawCompactPill(GuiGraphics gui, int x, int y, int w, int h, int stateIdx) {
        int u = Mth.clamp(stateIdx, 0, 3) * 64;
        blitHorizontal3Slice(gui, x, y, w, h, u, 60, 64, 16, 6);
    }

    public static void drawAquaPill(GuiGraphics g, Font font, int x, int y, int w, int h,
                                    String text, boolean active, boolean hovered) {
        drawCompactPill(g, x, y, w, h, active ? 2 : (hovered ? 1 : 0));
        int txtCol = active ? 0xFFFFFFFF : TEXT_PRIMARY;
        int tw = textWidth(font, text);
        drawText(g, font, text, x + (w - tw) / 2f, y + (h - 9) / 2f, txtCol);
    }

    public static void drawClickableSwatch(GuiGraphics g, int x, int y, int w, int h, int rgb, boolean hovered) {
        g.fill(x, y, x + w, y + h, 0xFF000000 | (rgb & 0xFFFFFF));
        g.fill(x + 1, y + 1, x + w - 1, y + Math.max(2, h / 3), 0x26FFFFFF);
        g.renderOutline(x, y, w, h, hovered ? AQUA_BLUE : 0xFF8490A0);
        g.renderOutline(x + 1, y + 1, w - 2, h - 2, hovered ? 0xCCFFFFFF : 0x66FFFFFF);
        if (hovered) {
            g.renderOutline(x - 1, y - 1, w + 2, h + 2, 0x9958B0FF);
        }
    }

    // ---- Heiti Font Helpers (auto-fallback to Minecraft built-in font) ----

    public static int textWidth(Font fallback, String text) {
        return text == null || text.isEmpty() ? 0 : HudFonts.layoutHeiti(fallback, text).width();
    }

    public static int textWidth(Font fallback, Component text) {
        return text == null ? 0 : textWidth(fallback, text.getString());
    }

    public static String trimText(Font fallback, String text, int maxWidth) {
        if (text == null || text.isEmpty() || maxWidth <= 0) return "";
        return HudFonts.trimHeiti(fallback, text, maxWidth);
    }

    public static void drawText(GuiGraphics g, Font fallback, String text, int x, int y, int color) {
        drawText(g, fallback, text, (float) x, (float) y, color);
    }

    public static void drawText(GuiGraphics g, Font fallback, String text, float x, float y, int color) {
        if (text != null && !text.isEmpty()) HudFonts.layoutHeiti(fallback, text).draw(g, x, y, color);
    }

    public static void drawText(GuiGraphics g, Font fallback, Component text, int x, int y, int color) {
        drawText(g, fallback, text, (float) x, (float) y, color);
    }

    public static void drawText(GuiGraphics g, Font fallback, Component text, float x, float y, int color) {
        if (text != null) drawText(g, fallback, text.getString(), x, y, color);
    }

    public static void drawTextCentered(GuiGraphics g, Font fallback, String text, int cx, int y, int color) {
        drawTextCentered(g, fallback, text, (float) cx, (float) y, color);
    }

    public static void drawTextCentered(GuiGraphics g, Font fallback, String text, float cx, float y, int color) {
        if (text == null || text.isEmpty()) return;
        HudFonts.Text laid = HudFonts.layoutHeiti(fallback, text);
        laid.draw(g, cx - laid.width() * 0.5f, y, color);
    }

    // ---- Gel Scrollbars & 3-Slice / 9-Slice Atlas Primitives ----

    public static void drawVerticalScrollbar(GuiGraphics gui, int x, int top, int height,
                                             int scroll, int maxScroll, int visible, int total) {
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

    public static void drawHorizontalScrollbar(GuiGraphics gui, int left, int y, int width,
                                               int scroll, int maxScroll, int visible, int total) {
        if (maxScroll <= 0 || total <= 0 || width < 16) return;
        gui.fill(left, y, left + width, y + 3, 0xFFB4BDCB);
        int thumbW = Math.max(18, (width * visible) / total);
        int thumbOff = (width - thumbW) * scroll / maxScroll;
        gui.fill(left + thumbOff, y, left + thumbOff + thumbW, y + 1, 0xFF82C8FF);
        gui.fill(left + thumbOff, y + 1, left + thumbOff + thumbW, y + 2, 0xFF2E84EC);
        gui.fill(left + thumbOff, y + 2, left + thumbOff + thumbW, y + 3, 0xFF6BBFFF);
    }

    public static void blitHorizontal3Slice(GuiGraphics gui, int x, int y, int w, int h,
                                            int u, int v, int sw, int sh, int cap) {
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

    public static void blitNineSlice(GuiGraphics gui, int x, int y, int w, int h,
                                     int u, int v, int sw, int sh, int borderX, int borderY) {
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

    /** Fast scanline run-length pixel grid blit using pure {@link GuiGraphics#fill} (ZERO DynamicTexture). */
    public static void drawPixelGrid(GuiGraphics g, int x, int y, int drawW, int drawH,
                                     int[] argb, int srcW, int srcH, boolean checker) {
        if (argb == null || srcW <= 0 || srcH <= 0 || drawW <= 0 || drawH <= 0) return;
        for (int row = 0; row < drawH; row++) {
            int sy = Math.min(srcH - 1, (row * srcH) / drawH);
            int runStart = 0;
            int runColor = sampleGridColor(argb, srcW, 0, sy, 0, row, checker);
            for (int col = 1; col < drawW; col++) {
                int sx = Math.min(srcW - 1, (col * srcW) / drawW);
                int c = sampleGridColor(argb, srcW, sx, sy, col, row, checker);
                if (c != runColor) {
                    if (((runColor >>> 24) & 0xFF) > 0) {
                        g.fill(x + runStart, y + row, x + col, y + row + 1, runColor);
                    }
                    runStart = col;
                    runColor = c;
                }
            }
            if (((runColor >>> 24) & 0xFF) > 0) {
                g.fill(x + runStart, y + row, x + drawW, y + row + 1, runColor);
            }
        }
    }

    private static int sampleGridColor(int[] argb, int srcW, int sx, int sy, int col, int row, boolean checker) {
        int idx = sy * srcW + sx;
        int c = (idx >= 0 && idx < argb.length) ? argb[idx] : 0;
        int a = (c >>> 24) & 0xFF;
        if (!checker) return c;
        if (a == 255) return c;
        int bg = (((col / 4) + (row / 4)) & 1) == 0 ? 0xC8 : 0xA2;
        if (a == 0) return (0xFF << 24) | (bg << 16) | (bg << 8) | bg;
        int r = (((c >>> 16) & 0xFF) * a + bg * (255 - a)) / 255;
        int gr = (((c >>> 8) & 0xFF) * a + bg * (255 - a)) / 255;
        int b = ((c & 0xFF) * a + bg * (255 - a)) / 255;
        return (0xFF << 24) | (r << 16) | (gr << 8) | b;
    }
}
