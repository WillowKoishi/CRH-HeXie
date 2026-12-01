package willow.train.hexie.ui.screens.itrains;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import willow.train.hexie.core.HexieConstants;
import willow.train.hexie.ui.hud.HudFonts;

/**
 * 2001–2010 Mac OS X Aqua (Tiger / Leopard / Snow Leopard + classic iTunes) UI theme,
 * texture atlas slicing helpers, and custom glossy Aqua widgets for iTrains.
 */
final class iTrainsAquaTheme {
    private iTrainsAquaTheme() {}

    static final ResourceLocation ATLAS = HexieConstants.asResource("textures/gui/itrains_aqua.png");
    static final int TEX_W = 256;
    static final int TEX_H = 256;

    // Classic Mac OS X 10.4–10.6 Aqua + iTunes palette
    static final int WINDOW_BG_A = 0xFFF0F2F6;       // Pinstripe light row
    static final int WINDOW_BG_B = 0xFFE9ECF1;       // Pinstripe alt row
    static final int TITLEBAR_TOP = 0xFFEAECEF;      // Brushed silver titlebar top
    static final int TITLEBAR_BOT = 0xFFC5CBD4;      // Brushed silver titlebar bottom
    static final int TOOLBAR_TOP = 0xFFD9DFE7;       // Consist toolbar top
    static final int TOOLBAR_BOT = 0xFFC0C8D4;       // Consist toolbar bottom
    static final int FOOTER_TOP = 0xFFDCE0E7;        // Bottom status bar top
    static final int FOOTER_BOT = 0xFFC1C7D1;        // Bottom status bar bottom
    static final int SIDEBAR_BG = 0xFFD9E1EC;        // Finder / iTunes blue-gray source list
    static final int BORDER_OUTER = 0xFF6B737F;      // Window outer metallic edge
    static final int BORDER_INNER = 0xFF9EA6B3;      // Section hairline divider
    static final int BORDER_HIGHLIGHT = 0xE8FFFFFF;  // Top bevel specular hairline

    static final int TEXT_PRIMARY = 0xFF202731;      // Crisp dark graphite
    static final int TEXT_SECONDARY = 0xFF556070;    // Muted slate hint
    static final int TEXT_HEADER_NAVY = 0xFF1A56A6;  // Aqua category header blue
    static final int TEXT_LCD_TITLE = 0xFF1F2D23;    // Classic iTunes LCD dark ink
    static final int TEXT_LCD_SUB = 0xFF45594B;      // Classic iTunes LCD secondary ink
    static final int TEXT_DISABLED = 0xFF838C99;

    static final int AQUA_BLUE = 0xFF2882EC;
    static final int AQUA_CYAN = 0xFF58B9FF;
    static final int AQUA_GREEN = 0xFF198744;
    static final int AQUA_RED = 0xFFC92A2A;
    static final int AQUA_AMBER = 0xFFD48806;

    // =========================================================================
    // Heiti Optional Font Helpers (auto-fallback to Minecraft built-in font)
    // =========================================================================

    static int textWidth(Font fallback, String text) {
        return HudFonts.layoutHeiti(fallback, text).width();
    }

    static int textWidth(Font fallback, Component text) {
        return text == null ? 0 : textWidth(fallback, text.getString());
    }

    static String trimText(Font fallback, String text, int maxWidth) {
        return HudFonts.trimHeiti(fallback, text, maxWidth);
    }

    static void drawText(GuiGraphics gui, Font fallback, String text, float x, float y, int color) {
        if (text == null || text.isEmpty()) return;
        HudFonts.layoutHeiti(fallback, text).draw(gui, x, y, color);
    }

    static void drawText(GuiGraphics gui, Font fallback, Component text, float x, float y, int color) {
        if (text == null) return;
        drawText(gui, fallback, text.getString(), x, y, color);
    }

    static void drawTextCentered(GuiGraphics gui, Font fallback, String text, int centerX, float y, int color) {
        if (text == null || text.isEmpty()) return;
        HudFonts.Text laid = HudFonts.layoutHeiti(fallback, text);
        laid.draw(gui, centerX - laid.width() / 2f, y, color);
    }

    /** Renders a recessed Mac OS X Aqua color swatch well that highlights softly on hover. */
    static void drawClickableSwatch(GuiGraphics gui, int x, int y, int w, int h, int rgb, boolean hovered) {
        gui.fill(x, y, x + w, y + h, 0xFF000000 | (rgb & 0xFFFFFF));
        // Subtle glossy upper sheen inside swatch
        gui.fill(x + 1, y + 1, x + w - 1, y + Math.max(2, h / 3), 0x26FFFFFF);
        gui.renderOutline(x, y, w, h, hovered ? AQUA_BLUE : 0xFF8490A0);
        gui.renderOutline(x + 1, y + 1, w - 2, h - 2, hovered ? 0xCCFFFFFF : 0x66FFFFFF);
        if (hovered) {
            gui.renderOutline(x - 1, y - 1, w + 2, h + 2, 0x9958B0FF);
        }
    }

    // =========================================================================
    // Window Chrome Drawing Helpers
    // =========================================================================

    static void drawWindowFrame(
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

        // Unified brushed-silver metallic Titlebar (trimmed at top-left / top-right 8x8 corners)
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

        // Brushed-silver metallic Footer status bar (trimmed at bottom-left / bottom-right 8x8 corners)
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
    static void drawCloseOrb(GuiGraphics gui, int x, int y, boolean closeHovered) {
        RenderSystem.enableBlend();
        gui.blit(ATLAS, x, y, closeHovered ? 94 : 84, 80, 8, 8, TEX_W, TEX_H);
        RenderSystem.disableBlend();
    }

    /** Renders the recessed classic iTunes 7–9 celadon LCD status capsule in the header. */
    static void drawItunesLcd(GuiGraphics gui, int x, int y, int w, int h) {
        blitNineSlice(gui, x, y, w, h, 192, 120, 64, 18, 6, 5);
    }

    /** Renders the 16x16 glossy Aqua iTrains app icon. */
    static void drawAppIcon(GuiGraphics gui, int x, int y) {
        RenderSystem.enableBlend();
        gui.blit(ATLAS, x, y, 144, 80, 16, 16, TEX_W, TEX_H);
        RenderSystem.disableBlend();
    }

    /** Renders an Aqua vertical scrollbar with glossy blue gel capsule thumb. */
    static void drawVerticalScrollbar(GuiGraphics gui, int x, int top, int height, int scroll, int maxScroll, int visible, int total) {
        if (maxScroll <= 0 || total <= 0 || height < 12) return;
        int w = 6;
        // Subtle recessed track
        gui.fill(x, top, x + w, top + height, 0xFFDDE2EA);
        gui.vLine(x, top, top + height - 1, 0xFFBFC6D1);
        gui.vLine(x + w - 1, top, top + height - 1, 0xFFCFD6E0);

        int thumbH = Math.max(16, (height * visible) / total);
        int thumbOff = (height - thumbH) * scroll / maxScroll;
        int ty = top + thumbOff;
        // Glossy blue Aqua capsule thumb
        gui.fill(x + 1, ty + 1, x + w - 1, ty + thumbH - 1, 0xFF4296F2);
        gui.fill(x + 1, ty + 1, x + 3, ty + thumbH - 1, 0xFF88CAFF); // left glass shine
        gui.fill(x + w - 2, ty + 1, x + w - 1, ty + thumbH - 1, 0xFF72C2FF); // right caustic
        gui.hLine(x + 2, x + w - 3, ty, 0xFF2C6CC0);
        gui.hLine(x + 2, x + w - 3, ty + thumbH - 1, 0xFF245AA8);
    }

    /** Renders an Aqua horizontal scrollbar indicator under the consist bar. */
    static void drawHorizontalScrollbar(GuiGraphics gui, int left, int y, int width, int scroll, int maxScroll, int visible, int total) {
        if (maxScroll <= 0 || total <= 0 || width < 16) return;
        gui.fill(left, y, left + width, y + 3, 0xFFB4BDCB);
        int thumbW = Math.max(18, (width * visible) / total);
        int thumbOff = (width - thumbW) * scroll / maxScroll;
        gui.fill(left + thumbOff, y, left + thumbOff + thumbW, y + 1, 0xFF82C8FF);
        gui.fill(left + thumbOff, y + 1, left + thumbOff + thumbW, y + 2, 0xFF2E84EC);
        gui.fill(left + thumbOff, y + 2, left + thumbOff + thumbW, y + 3, 0xFF6BBFFF);
    }

    /** Draws a compact 16px Aqua consist pill (0=silver normal, 1=silver hover, 2=aqua blue active, 3=disabled). */
    static void drawCompactPill(GuiGraphics gui, int x, int y, int w, int h, int stateIdx) {
        int u = Mth.clamp(stateIdx, 0, 3) * 64;
        blitHorizontal3Slice(gui, x, y, w, h, u, 60, 64, 16, 6);
    }

    // =========================================================================
    // Blitting Primitives (3-Slice & 9-Slice)
    // =========================================================================

    static void blitHorizontal3Slice(GuiGraphics gui, int x, int y, int w, int h, int u, int v, int sw, int sh, int cap) {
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

    static void blitNineSlice(GuiGraphics gui, int x, int y, int w, int h, int u, int v, int sw, int sh, int borderX, int borderY) {
        if (w <= 0 || h <= 0) return;
        RenderSystem.enableBlend();
        int bx = Math.min(borderX, Math.min(w / 2, sw / 2));
        int by = Math.min(borderY, Math.min(h / 2, sh / 2));
        int mw = w - bx * 2;
        int mh = h - by * 2;
        int smw = sw - bx * 2;
        int smh = sh - by * 2;

        // Four corners
        gui.blit(ATLAS, x, y, bx, by, u, v, bx, by, TEX_W, TEX_H);
        gui.blit(ATLAS, x + w - bx, y, bx, by, u + sw - bx, v, bx, by, TEX_W, TEX_H);
        gui.blit(ATLAS, x, y + h - by, bx, by, u, v + sh - by, bx, by, TEX_W, TEX_H);
        gui.blit(ATLAS, x + w - bx, y + h - by, bx, by, u + sw - bx, v + sh - by, bx, by, TEX_W, TEX_H);

        // Top & bottom edges
        if (mw > 0 && smw > 0) {
            gui.blit(ATLAS, x + bx, y, mw, by, u + bx, v, smw, by, TEX_W, TEX_H);
            gui.blit(ATLAS, x + bx, y + h - by, mw, by, u + bx, v + sh - by, smw, by, TEX_W, TEX_H);
        }
        // Left & right edges
        if (mh > 0 && smh > 0) {
            gui.blit(ATLAS, x, y + by, bx, mh, u, v + by, bx, smh, TEX_W, TEX_H);
            gui.blit(ATLAS, x + w - bx, y + by, bx, mh, u + sw - bx, v + by, bx, smh, TEX_W, TEX_H);
        }
        // Center fill
        if (mw > 0 && mh > 0 && smw > 0 && smh > 0) {
            gui.blit(ATLAS, x + bx, y + by, mw, mh, u + bx, v + by, smw, smh, TEX_W, TEX_H);
        }
        RenderSystem.disableBlend();
    }

    // =========================================================================
    // Custom Mac OS X Aqua Widgets
    // =========================================================================

    enum ButtonStyle {
        SILVER_PILL,
        BLUE_PRIMARY,
        TOOLBAR
    }

    static final class AquaButton extends Button {
        private ButtonStyle style;
        private boolean selected;

        AquaButton(int x, int y, int w, int h, Component message, OnPress onPress, ButtonStyle style) {
            super(x, y, w, h, message, onPress, DEFAULT_NARRATION);
            this.style = style;
        }

        AquaButton style(ButtonStyle style) {
            this.style = style;
            return this;
        }

        AquaButton selected(boolean selected) {
            this.selected = selected;
            return this;
        }

        AquaButton withTooltip(@Nullable Tooltip tip) {
            setTooltip(tip);
            return this;
        }

        @Override
        protected void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
            boolean compact = this.height <= 16 && style != ButtonStyle.TOOLBAR;
            int stateCol;
            if (!this.active) {
                stateCol = 3;
            } else if (this.selected) {
                stateCol = 2;
            } else if (this.isHoveredOrFocused()) {
                stateCol = 1;
            } else {
                stateCol = 0;
            }

            if (compact) {
                // Row 3 (16px compact pill): 0=silver, 1=silver hover, 2=aqua blue active, 3=disabled
                int col = !this.active ? 3
                        : (style == ButtonStyle.BLUE_PRIMARY || this.selected ? 2
                        : (this.isHoveredOrFocused() ? 1 : 0));
                blitHorizontal3Slice(gui, getX(), getY(), width, height, col * 64, 60, 64, 16, 6);
            } else {
                int v = switch (style) {
                    case SILVER_PILL -> 0;
                    case BLUE_PRIMARY -> 20;
                    case TOOLBAR -> 40;
                };
                int cap = style == ButtonStyle.TOOLBAR ? 5 : 7;
                blitHorizontal3Slice(gui, getX(), getY(), width, height, stateCol * 64, v, 64, 18, cap);
            }

            Component msg = getMessage();
            if (msg == null || msg.getString().isEmpty()) return;

            Font font = Minecraft.getInstance().font;
            boolean whiteText = (style == ButtonStyle.BLUE_PRIMARY && this.active)
                    || (this.selected && this.active);

            int textColor = !this.active ? TEXT_DISABLED : (whiteText ? 0xFFFFFFFF : TEXT_PRIMARY);
            int maxW = Math.max(4, width - 6);
            String raw = msg.getString();
            String drawStr = trimText(font, raw, maxW);
            int tx = getX() + (width - textWidth(font, drawStr)) / 2;
            int ty = getY() + (height - 9) / 2;

            if (this.active) {
                if (whiteText) {
                    // Subtle embossed dark blue top shadow for Aqua blue gel legibility
                    drawText(gui, font, drawStr, tx, ty - 1, 0x550B2A5A);
                } else {
                    // Classic OS X brushed-metal / silver 1px white bottom emboss
                    drawText(gui, font, drawStr, tx, ty + 1, 0x99FFFFFF);
                }
            }
            drawText(gui, font, drawStr, tx, ty, textColor);
        }
    }

    static final class AquaCheckbox extends Button {
        private boolean checked;

        AquaCheckbox(int x, int y, int w, int h, boolean checked, OnPress onPress) {
            super(x, y, w, h, Component.empty(), onPress, DEFAULT_NARRATION);
            this.checked = checked;
        }

        void setChecked(boolean checked) {
            this.checked = checked;
        }

        @Override
        protected void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
            int u;
            if (!this.active) {
                u = 64;
            } else if (this.checked) {
                u = this.isHoveredOrFocused() ? 48 : 32;
            } else {
                u = this.isHoveredOrFocused() ? 16 : 0;
            }
            int ix = getX() + (width - 14) / 2;
            int iy = getY() + (height - 14) / 2;
            RenderSystem.enableBlend();
            gui.blit(ATLAS, ix, iy, u, 80, 14, 14, TEX_W, TEX_H);
            RenderSystem.disableBlend();
        }
    }

    /** Classic Mac OS X Finder / iTunes Source-List sidebar row with pill count badge. */
    static final class AquaSidebarRow extends Button {
        private final boolean selected;
        private final int hitCount;

        AquaSidebarRow(int x, int y, int w, int h, Component label, int hitCount, boolean selected, OnPress onPress) {
            super(x, y, w, h, label, onPress, DEFAULT_NARRATION);
            this.hitCount = hitCount;
            this.selected = selected;
        }

        @Override
        protected void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
            if (this.selected) {
                RenderSystem.enableBlend();
                gui.blit(ATLAS, getX(), getY(), width, height, 0, 142, 128, 20, TEX_W, TEX_H);
                RenderSystem.disableBlend();
            } else if (this.isHoveredOrFocused()) {
                RenderSystem.enableBlend();
                gui.blit(ATLAS, getX(), getY(), width, height, 132, 142, 64, 20, TEX_W, TEX_H);
                RenderSystem.disableBlend();
            }

            Font font = Minecraft.getInstance().font;
            String badge = Integer.toString(hitCount);
            int badgeTextW = textWidth(font, badge);
            int badgeW = Math.max(14, badgeTextW + 6);
            int badgeH = 11;
            int badgeX = getX() + width - badgeW - 3;
            int badgeY = getY() + (height - badgeH) / 2;

            // Classic Mac Mail / iTunes pill count badge
            int badgeBg = this.selected ? 0xE6FFFFFF : 0xFF8EA1BC;
            int badgeFg = this.selected ? 0xFF286AC2 : 0xFFFFFFFF;
            gui.fill(badgeX + 1, badgeY, badgeX + badgeW - 1, badgeY + badgeH, badgeBg);
            gui.fill(badgeX, badgeY + 1, badgeX + badgeW, badgeY + badgeH - 1, badgeBg);
            drawText(gui, font, badge, badgeX + (badgeW - badgeTextW) / 2f, badgeY + 1.5f, badgeFg);

            int textX = getX() + 4;
            int maxLabelW = Math.max(8, badgeX - textX - 3);
            String labelStr = trimText(font, getMessage().getString(), maxLabelW);
            int ty = getY() + (height - 9) / 2;
            if (this.selected) {
                drawText(gui, font, labelStr, textX, ty + 1, 0x550C2B5C);
                drawText(gui, font, labelStr, textX, ty, 0xFFFFFFFF);
            } else {
                drawText(gui, font, labelStr, textX, ty, TEXT_PRIMARY);
            }
        }
    }

    /** Crisp white recessed Mac OS X Aqua text field with glowing blue focus halo and Heiti font support. */
    static final class AquaEditBox extends EditBox {
        AquaEditBox(Font fallbackFont, int x, int y, int w, int h, Component message) {
            super(HudFonts.heitiOrFallback(fallbackFont), x, y, w, h, message);
            setBordered(false);
            setTextShadow(false);
            setTextColor(TEXT_PRIMARY);
            setTextColorUneditable(TEXT_DISABLED);
        }

        @Override
        public void setValue(String value) {
            HudFonts.primeHeiti(value);
            super.setValue(value);
        }

        @Override
        public void insertText(String text) {
            HudFonts.primeHeiti(text);
            super.insertText(text);
        }

        @Override
        public void setHint(Component hint) {
            if (hint != null) {
                HudFonts.primeHeiti(hint.getString());
            }
            super.setHint(hint);
        }

        @Override
        public boolean charTyped(char codePoint, int modifiers) {
            HudFonts.primeHeiti(codePoint);
            return super.charTyped(codePoint, modifiers);
        }

        @Override
        public int getInnerWidth() {
            return Math.max(8, this.width - 8);
        }

        @Override
        public void onClick(double mouseX, double mouseY) {
            super.onClick(mouseX - 4.0, mouseY);
        }

        @Override
        public void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
            if (!isVisible()) return;
            HudFonts.primeHeiti(getValue());
            int u = !this.active ? 128 : (this.isFocused() ? 64 : 0);
            blitNineSlice(gui, getX(), getY(), width, height, u, 120, 64, 18, 4, 4);

            float padY = Math.max(2.0f, (height - 9.0f) / 2.0f) + HudFonts.heitiYOffset();
            gui.pose().pushPose();
            gui.pose().translate(4.0f, padY, 0.0f);
            super.renderWidget(gui, mouseX, mouseY, partialTick);
            gui.pose().popPose();
        }
    }

    /** Glossy Mac OS X Aqua slider with recessed groove, sky-blue progress bar, and crystal orb knob. */
    static final class AquaIntSlider extends AbstractSliderButton {
        private final int min;
        private final int max;
        private final IntFunction<Component> labelFormatter;
        private final IntConsumer onChange;
        private int currentValue;

        AquaIntSlider(int x, int y, int width, int height, int min, int max, int initial,
                IntFunction<Component> labelFormatter, IntConsumer onChange) {
            super(x, y, width, height, Component.empty(),
                    max > min ? (double) (Mth.clamp(initial, min, max) - min) / (double) (max - min) : 0.0);
            this.min = min;
            this.max = max;
            this.labelFormatter = labelFormatter;
            this.onChange = onChange;
            this.currentValue = Mth.clamp(initial, min, max);
            updateMessage();
        }

        void setIntValue(int val) {
            int clamped = Mth.clamp(val, min, max);
            this.currentValue = clamped;
            this.value = max > min ? (double) (clamped - min) / (double) (max - min) : 0.0;
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(labelFormatter.apply(currentValue));
        }

        @Override
        protected void applyValue() {
            int next = min + (int) Math.round(this.value * (max - min));
            next = Mth.clamp(next, min, max);
            if (next != currentValue) {
                currentValue = next;
                updateMessage();
                onChange.accept(currentValue);
            } else {
                updateMessage();
            }
        }

        @Override
        public void onRelease(double mouseX, double mouseY) {
            super.onRelease(mouseX, mouseY);
            if (max > min) {
                this.value = (double) (currentValue - min) / (double) (max - min);
            }
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            if (keyCode == 263 || keyCode == 262) {
                int delta = keyCode == 263 ? -1 : 1;
                int next = Mth.clamp(currentValue + delta, min, max);
                if (next != currentValue) {
                    setIntValue(next);
                    onChange.accept(currentValue);
                }
                return true;
            }
            return super.keyPressed(keyCode, scanCode, modifiers);
        }

        @Override
        public void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
            int trackY = getY() + (height - 8) / 2;
            // Recessed groove track
            blitHorizontal3Slice(gui, getX(), trackY, width, 8, 0, 104, 64, 8, 4);

            // Aqua Blue filled progress up to thumb center
            int thumbSize = 14;
            int travel = Math.max(0, width - thumbSize);
            int thumbX = getX() + (int) Math.round(this.value * travel);
            int fillW = Math.min(width, (thumbX - getX()) + thumbSize / 2 + 2);
            if (fillW >= 6) {
                blitHorizontal3Slice(gui, getX(), trackY, fillW, 8, 64, 104, 64, 8, 4);
            }

            // Glossy crystal Aqua orb thumb
            int thumbY = getY() + (height - thumbSize) / 2;
            RenderSystem.enableBlend();
            gui.blit(ATLAS, thumbX, thumbY, this.isHoveredOrFocused() ? 148 : 132, 101, thumbSize, thumbSize, TEX_W, TEX_H);
            RenderSystem.disableBlend();

            // Crisp value pill centered on slider
            Font font = Minecraft.getInstance().font;
            String text = getMessage().getString();
            int tw = textWidth(font, text);
            int pillW = Math.min(width - 4, tw + 8);
            int px = getX() + (width - pillW) / 2;
            int py = getY() + (height - 11) / 2;
            gui.fill(px + 1, py, px + pillW - 1, py + 11, 0xD8FFFFFF);
            gui.fill(px, py + 1, px + pillW, py + 10, 0xD8FFFFFF);
            gui.renderOutline(px, py, pillW, 11, 0x887C94B4);
            String clipped = trimText(font, text, pillW - 4);
            drawText(gui, font, clipped, px + (pillW - textWidth(font, clipped)) / 2f, py + 1.5f, TEXT_PRIMARY);
        }
    }

    // =========================================================================
    // Classic Mac OS X Aqua Floating Color Picker (HSV Wheel + HSV Sliders)
    // =========================================================================

    static final class AquaColorPicker {
        static final int WIDTH = 166;
        static final int HEIGHT = 166;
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

        private int x;
        private int y;
        private final int screenW;
        private final int screenH;
        private final int originalRgb;
        private final IntConsumer onLiveChange;
        private final Runnable onClose;

        private float hue; // 0..360
        private float sat; // 0..1
        private float val; // 0..1

        // 0 = none, 1 = wheel, 2 = H slider, 3 = S slider, 4 = V slider, 5 = titlebar window drag
        private int dragTarget = 0;
        private double dragOffsetX = 0.0;
        private double dragOffsetY = 0.0;

        AquaColorPicker(int anchorX, int anchorY, int screenW, int screenH, int initialRgb,
                IntConsumer onLiveChange, Runnable onClose) {
            this.screenW = screenW;
            this.screenH = screenH;
            this.originalRgb = initialRgb & 0xFFFFFF;
            this.onLiveChange = onLiveChange;
            this.onClose = onClose;
            float[] hsv = rgbToHsv(this.originalRgb);
            this.hue = hsv[0];
            this.sat = hsv[1];
            this.val = hsv[2];
            int px = anchorX - WIDTH / 2;
            int py = anchorY - HEIGHT - 6;
            if (py < SAFE_MARGIN) {
                py = anchorY + 18;
            }
            this.x = clampX(px);
            this.y = clampY(py);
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

        int currentRgb() {
            return hsvToRgb(hue, sat, val);
        }

        void cancelAndClose() {
            onLiveChange.accept(originalRgb);
            onClose.run();
        }

        private void emitLive() {
            onLiveChange.accept(currentRgb());
        }

        private int wheelX() { return x + 8; }
        private int wheelY() { return y + TITLE_H + 5; }
        private int wellX() { return x + 78; }
        private int wellY() { return y + TITLE_H + 8; }
        private int cancelBtnX() { return x + WIDTH - 104; }
        private int okBtnX() { return x + WIDTH - 54; }
        private int footBtnY() { return y + HEIGHT - FOOT_H + 4; }

        void render(GuiGraphics gui, Font font, int mouseX, int mouseY) {
            gui.pose().pushPose();
            gui.pose().translate(0, 0, 320);

            // Soft backdrop dim behind popup so floating Aqua palette stands out
            gui.fill(x + 4, y + 4, x + WIDTH + 5, y + HEIGHT + 5, 0x44000000);
            drawWindowFrame(gui, x, y, WIDTH, HEIGHT, TITLE_H, TITLE_H, 0, FOOT_H, false);

            // Red close orb on popup titlebar
            boolean overClose = mouseX >= x + 6 && mouseX < x + 16 && mouseY >= y + 5 && mouseY < y + 15;
            drawCloseOrb(gui, x + 7, y + 6, overClose);

            // Popup title ("颜色" / "Colors")
            Component titleComp = Component.translatable("gui.hexie.itrains.color_picker_title");
            drawTextCentered(gui, font, titleComp.getString(), x + WIDTH / 2, y + 6, 0xAAFFFFFF);
            drawTextCentered(gui, font, titleComp.getString(), x + WIDTH / 2, y + 5, TEXT_PRIMARY);

            // 64x64 Interactive HSV Color Wheel rendered cleanly at full vibrancy (transparent corners, unaffected by V)
            int wx = wheelX();
            int wy = wheelY();
            RenderSystem.enableBlend();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            gui.blit(ATLAS, wx, wy, 184, 190, WHEEL_SIZE, WHEEL_SIZE, TEX_W, TEX_H);
            RenderSystem.disableBlend();

            // Crosshair reticle on wheel
            double rad = Math.toRadians(hue);
            int rx = wx + Math.round((WHEEL_SIZE - 1) / 2.0f + (float) (Math.cos(rad) * sat * WHEEL_RADIUS));
            int ry = wy + Math.round((WHEEL_SIZE - 1) / 2.0f + (float) (Math.sin(rad) * sat * WHEEL_RADIUS));
            gui.renderOutline(rx - 3, ry - 3, 7, 7, 0xDD000000);
            gui.renderOutline(rx - 2, ry - 2, 5, 5, 0xFFFFFFFF);

            // Right side: Before / After Color Comparison Well + Hex & RGB readout
            int curRgb = currentRgb();
            int cx = wellX();
            int cy = wellY();
            int wellW = 80;
            int wellH = 24;
            gui.fill(cx, cy, cx + wellW / 2, cy + wellH, 0xFF000000 | originalRgb);
            gui.fill(cx + wellW / 2, cy, cx + wellW, cy + wellH, 0xFF000000 | curRgb);
            gui.fill(cx + 1, cy + 1, cx + wellW - 1, cy + 7, 0x24FFFFFF);
            gui.renderOutline(cx, cy, wellW, wellH, 0xFF7B8594);
            gui.vLine(cx + wellW / 2, cy + 1, cy + wellH - 2, 0x88FFFFFF);

            // Hex pill & RGB numbers
            String hex = String.format(java.util.Locale.ROOT, "#%06X", curRgb);
            gui.fill(cx, cy + 28, cx + wellW, cy + 42, 0xFFFFFFFF);
            gui.renderOutline(cx, cy + 28, wellW, 14, 0xFFAEB7C4);
            drawTextCentered(gui, font, hex, cx + wellW / 2, cy + 31, TEXT_PRIMARY);

            int r = (curRgb >> 16) & 0xFF;
            int g = (curRgb >> 8) & 0xFF;
            int b = curRgb & 0xFF;
            String rgbStr = r + ", " + g + ", " + b;
            drawTextCentered(gui, font, rgbStr, cx + wellW / 2, cy + 46, TEXT_SECONDARY);

            // Hairline divider above HSV sliders
            gui.hLine(x + 8, x + WIDTH - 9, y + SLIDER_START_Y - 5, 0xFFC5CDD8);
            gui.hLine(x + 8, x + WIDTH - 9, y + SLIDER_START_Y - 4, 0xCCFFFFFF);

            // 3 Aqua HSV Sliders (H, S, V)
            renderHsvSlider(gui, font, 0, "H", hue / 360.0f, Math.round(hue) + "°", mouseX, mouseY);
            renderHsvSlider(gui, font, 1, "S", sat, Math.round(sat * 100) + "%", mouseX, mouseY);
            renderHsvSlider(gui, font, 2, "V", val, Math.round(val * 100) + "%", mouseX, mouseY);

            // Footer buttons: [取消] [确定]
            int fy = footBtnY();
            boolean overCancel = hitRect(mouseX, mouseY, cancelBtnX(), fy, 46, 16);
            boolean overOk = hitRect(mouseX, mouseY, okBtnX(), fy, 48, 16);

            drawCompactPill(gui, cancelBtnX(), fy, 46, 16, overCancel ? 1 : 0);
            String cancelTxt = Component.translatable("container.hexie.carriage_type_sign_edit_menu.cancel").getString();
            drawTextCentered(gui, font, cancelTxt, cancelBtnX() + 23, fy + 4, 0x88FFFFFF);
            drawTextCentered(gui, font, cancelTxt, cancelBtnX() + 23, fy + 3, TEXT_PRIMARY);

            drawCompactPill(gui, okBtnX(), fy, 48, 16, 2);
            if (overOk) {
                gui.renderOutline(okBtnX(), fy, 48, 15, 0x8899D6FF);
            }
            String okTxt = Component.translatable("gui.hexie.itrains.color_picker_ok").getString();
            drawTextCentered(gui, font, okTxt, okBtnX() + 24, fy + 2, 0x550B2A5A);
            drawTextCentered(gui, font, okTxt, okBtnX() + 24, fy + 3, 0xFFFFFFFF);

            gui.pose().popPose();
        }

        private void renderHsvSlider(GuiGraphics gui, Font font, int row, String label, float norm, String valueText, int mouseX, int mouseY) {
            int sy = y + SLIDER_START_Y + row * SLIDER_STRIDE;
            int sx = x + SLIDER_X_OFF;

            drawText(gui, font, label, x + 8, sy, TEXT_PRIMARY);

            // Gradient track inside recessed bezel
            if (row == 0) {
                // Smooth 360° rainbow spectrum
                for (int px = 0; px < SLIDER_W; px++) {
                    float hDeg = (px / (float) Math.max(1, SLIDER_W - 1)) * 360.0f;
                    int col = 0xFF000000 | hsvToRgb(hDeg, 1.0f, 1.0f);
                    gui.fill(sx + px, sy + 1, sx + px + 1, sy + SLIDER_H - 1, col);
                }
            } else if (row == 1) {
                // Saturation: gray(V) -> pure(H, 1, V)
                for (int px = 0; px < SLIDER_W; px++) {
                    float s = px / (float) Math.max(1, SLIDER_W - 1);
                    int col = 0xFF000000 | hsvToRgb(hue, s, Math.max(0.15f, val));
                    gui.fill(sx + px, sy + 1, sx + px + 1, sy + SLIDER_H - 1, col);
                }
            } else {
                // Value: black -> bright(H, S, 1)
                for (int px = 0; px < SLIDER_W; px++) {
                    float v = px / (float) Math.max(1, SLIDER_W - 1);
                    int col = 0xFF000000 | hsvToRgb(hue, sat, v);
                    gui.fill(sx + px, sy + 1, sx + px + 1, sy + SLIDER_H - 1, col);
                }
            }
            // Glossy top sheen & metallic track rim
            gui.fill(sx + 1, sy + 1, sx + SLIDER_W - 1, sy + 3, 0x38FFFFFF);
            gui.renderOutline(sx, sy, SLIDER_W, SLIDER_H, 0xFF7D8695);

            // Glossy Aqua crystal orb thumb (12x12 scaled from 14x14 orb sprite)
            int thumbSize = 12;
            int tx = sx + Math.round(Mth.clamp(norm, 0f, 1f) * (SLIDER_W - thumbSize));
            int ty = sy + (SLIDER_H - thumbSize) / 2;
            boolean activeThumb = dragTarget == (row + 2)
                    || (dragTarget == 0 && hitRect(mouseX, mouseY, sx - 2, sy - 3, SLIDER_W + 4, SLIDER_H + 6));
            RenderSystem.enableBlend();
            gui.blit(ATLAS, tx, ty, thumbSize, thumbSize, activeThumb ? 148 : 132, 101, 14, 14, TEX_W, TEX_H);
            RenderSystem.disableBlend();

            // Numeric readout right of slider
            drawText(gui, font, valueText, sx + SLIDER_W + 4, sy, TEXT_SECONDARY);
        }

        boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (button != 0) {
                cancelAndClose();
                return true;
            }
            // Click outside popup commits & closes
            if (!hitRect(mouseX, mouseY, x, y, WIDTH, HEIGHT)) {
                onClose.run();
                return true;
            }
            // Red close orb or Cancel button
            if (hitRect(mouseX, mouseY, x + 5, y + 4, 12, 12)
                    || hitRect(mouseX, mouseY, cancelBtnX(), footBtnY(), 46, 16)) {
                cancelAndClose();
                return true;
            }
            // Draggable popup titlebar (whenever screen has spare space beyond safe margin)
            if (canDragWindow() && hitRect(mouseX, mouseY, x, y, WIDTH, TITLE_H)) {
                dragTarget = 5;
                dragOffsetX = mouseX - x;
                dragOffsetY = mouseY - y;
                return true;
            }
            // OK button
            if (hitRect(mouseX, mouseY, okBtnX(), footBtnY(), 48, 16)) {
                onClose.run();
                return true;
            }
            // Left half of comparison well reverts to original color
            if (hitRect(mouseX, mouseY, wellX(), wellY(), 40, 24)) {
                float[] hsv = rgbToHsv(originalRgb);
                this.hue = hsv[0];
                this.sat = hsv[1];
                this.val = hsv[2];
                emitLive();
                return true;
            }
            // Color wheel hit test
            double wcx = wheelX() + (WHEEL_SIZE - 1) / 2.0;
            double wcy = wheelY() + (WHEEL_SIZE - 1) / 2.0;
            double dx = mouseX - wcx;
            double dy = mouseY - wcy;
            if (dx * dx + dy * dy <= (WHEEL_RADIUS + 3.0) * (WHEEL_RADIUS + 3.0)) {
                dragTarget = 1;
                updateWheelFromMouse(mouseX, mouseY);
                return true;
            }
            // HSV sliders hit test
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

        boolean mouseDragged(double mouseX, double mouseY) {
            if (dragTarget == 5) {
                this.x = clampX((int) Math.round(mouseX - dragOffsetX));
                this.y = clampY((int) Math.round(mouseY - dragOffsetY));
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

        boolean mouseReleased() {
            dragTarget = 0;
            return true;
        }

        private void updateWheelFromMouse(double mouseX, double mouseY) {
            double wcx = wheelX() + (WHEEL_SIZE - 1) / 2.0;
            double wcy = wheelY() + (WHEEL_SIZE - 1) / 2.0;
            double dx = mouseX - wcx;
            double dy = mouseY - wcy;
            double angle = Math.toDegrees(Math.atan2(dy, dx));
            if (angle < 0.0) angle += 360.0;
            double dist = Math.hypot(dx, dy);
            this.hue = (float) angle;
            this.sat = (float) Mth.clamp(dist / WHEEL_RADIUS, 0.0, 1.0);
            if (this.val < 0.05f) {
                this.val = 1.0f; // Ensure picking on wheel from pure black immediately shows color
            }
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

        static float[] rgbToHsv(int rgb) {
            float r = ((rgb >> 16) & 0xFF) / 255.0f;
            float g = ((rgb >> 8) & 0xFF) / 255.0f;
            float b = (rgb & 0xFF) / 255.0f;
            float max = Math.max(r, Math.max(g, b));
            float min = Math.min(r, Math.min(g, b));
            float delta = max - min;
            float h;
            if (delta < 1e-5f) {
                h = 0.0f;
            } else if (max == r) {
                h = 60.0f * (((g - b) / delta) % 6.0f);
            } else if (max == g) {
                h = 60.0f * (((b - r) / delta) + 2.0f);
            } else {
                h = 60.0f * (((r - g) / delta) + 4.0f);
            }
            if (h < 0.0f) h += 360.0f;
            float s = max < 1e-5f ? 0.0f : delta / max;
            return new float[] { h, s, max };
        }

        static int hsvToRgb(float h, float s, float v) {
            float hh = ((h % 360.0f) + 360.0f) % 360.0f;
            float ss = Mth.clamp(s, 0.0f, 1.0f);
            float vv = Mth.clamp(v, 0.0f, 1.0f);
            float c = vv * ss;
            float x = c * (1.0f - Math.abs((hh / 60.0f) % 2.0f - 1.0f));
            float m = vv - c;
            float r1, g1, b1;
            if (hh < 60f)      { r1 = c; g1 = x; b1 = 0; }
            else if (hh < 120f){ r1 = x; g1 = c; b1 = 0; }
            else if (hh < 180f){ r1 = 0; g1 = c; b1 = x; }
            else if (hh < 240f){ r1 = 0; g1 = x; b1 = c; }
            else if (hh < 300f){ r1 = x; g1 = 0; b1 = c; }
            else               { r1 = c; g1 = 0; b1 = x; }
            int r = Mth.clamp(Math.round((r1 + m) * 255.0f), 0, 255);
            int g = Mth.clamp(Math.round((g1 + m) * 255.0f), 0, 255);
            int b = Mth.clamp(Math.round((b1 + m) * 255.0f), 0, 255);
            return (r << 16) | (g << 8) | b;
        }
    }
}
