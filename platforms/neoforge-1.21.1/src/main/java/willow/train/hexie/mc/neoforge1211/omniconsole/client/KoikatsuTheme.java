package willow.train.hexie.mc.neoforge1211.omniconsole.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import willow.train.hexie.HexieCore;

/**
 * 4x-supersampled vanilla Koikatsu! ({@code コイカツ！} / Koikatsu Party) Character Maker UI renderer
 * backed by the antialiased 9-slice/3-slice sprite atlas {@code textures/gui/koikatsu_console_studio.png}
 * and 100% pure 1:1 native Minecraft {@link Font} rendering (zero AquaTheme, zero HudFonts, zero fractional
 * text downscaling).
 */
public final class KoikatsuTheme {
    public static final ResourceLocation ATLAS =
            ResourceLocation.fromNamespaceAndPath(HexieCore.MOD_ID, "textures/gui/koikatsu_console_studio.png");
    public static final int TEX_W = 512;
    public static final int TEX_H = 512;

    // Exact vanilla Koikatsu! CharaMaker text & chrome colors
    public static final int TEXT_WHITE      = 0xFFFFFFFF;
    public static final int TEXT_TITLE      = 0xFFFFFFFF;
    public static final int TEXT_MAIN       = 0xFFF2F5F8;
    public static final int TEXT_DARK       = 0xFF1A1E24;
    public static final int TEXT_SUB        = 0xFFD4DCE6;
    public static final int TEXT_MUTED      = 0xFF9EA8B8;
    public static final int TEXT_PINK       = 0xFFFF8EC4;
    public static final int TEXT_PINK_DEEP  = 0xFFFFA8D2;
    public static final int TEXT_CREATE     = 0xFFFFD07A;
    public static final int TEXT_SABLE      = 0xFF82D2FF;
    public static final int TEXT_DMI        = 0xFF7FF0C8;
    public static final int TEXT_REDSTONE   = 0xFFFF9090;
    public static final int TEXT_CUSTOM     = 0xFFDAB4FF;
    public static final int TEXT_DANGER     = 0xFFFF969E;
    public static final int TEXT_LOCKED     = 0xFF8E97A6;
    public static final int TEXT_WARN       = 0xFFFFCC78;

    public static final int LEFT_SCRIM      = 0x460D121A;
    public static final int OP_PANEL_BG     = 0xDC101216;
    public static final int GOLD_DIVIDER    = 0xAA9A8B4A;
    public static final int CRIMSON_TOP     = 0xFFCE4E5E;
    public static final int ACT_BLUE_TOP    = 0xFF2894F4;
    public static final int SUB_PINK_BOT    = 0xFFD64482;
    public static final int TILE_SEL_BORDER = 0xFFE84D6A;

    // Pure 1:1 native Minecraft Font scales — NEVER shrink below 1.0f so every 16x16 CJK glyph stays razor-sharp!
    public static final float FONT_TITLE = 1.0f;
    public static final float FONT_BODY  = 1.0f;
    public static final float FONT_SMALL = 1.0f;
    public static final float FONT_BADGE = 1.0f;

    public enum SliderTone { TEAL, PINK, BLUE, RED }

    private KoikatsuTheme() {}

    // =========================================================================
    // Low-level 4x-SSAA 9-slice & 3-slice Sprite Blitters
    // =========================================================================

    public static void blit9Slice(GuiGraphics gui, int x, int y, int w, int h,
                                  int u, int v, int sw, int sh, int border) {
        if (w <= 0 || h <= 0) return;
        int b = Math.min(border, Math.min(w / 2, h / 2));
        int midW = Math.max(0, w - b * 2);
        int midH = Math.max(0, h - b * 2);
        int srcMidW = Math.max(1, sw - b * 2);
        int srcMidH = Math.max(1, sh - b * 2);
        RenderSystem.enableBlend();
        gui.blit(ATLAS, x, y, b, b, u, v, b, b, TEX_W, TEX_H);
        gui.blit(ATLAS, x + w - b, y, b, b, u + sw - b, v, b, b, TEX_W, TEX_H);
        gui.blit(ATLAS, x, y + h - b, b, b, u, v + sh - b, b, b, TEX_W, TEX_H);
        gui.blit(ATLAS, x + w - b, y + h - b, b, b, u + sw - b, v + sh - b, b, b, TEX_W, TEX_H);
        if (midW > 0) {
            gui.blit(ATLAS, x + b, y, midW, b, u + b, v, srcMidW, b, TEX_W, TEX_H);
            gui.blit(ATLAS, x + b, y + h - b, midW, b, u + b, v + sh - b, srcMidW, b, TEX_W, TEX_H);
        }
        if (midH > 0) {
            gui.blit(ATLAS, x, y + b, b, midH, u, v + b, b, srcMidH, TEX_W, TEX_H);
            gui.blit(ATLAS, x + w - b, y + b, b, midH, u + sw - b, v + b, b, srcMidH, TEX_W, TEX_H);
        }
        if (midW > 0 && midH > 0) {
            gui.blit(ATLAS, x + b, y + b, midW, midH, u + b, v + b, srcMidW, srcMidH, TEX_W, TEX_H);
        }
        RenderSystem.disableBlend();
    }

    public static void blit3SliceH(GuiGraphics gui, int x, int y, int w, int h,
                                   int u, int v, int sw, int sh, int cap) {
        if (w <= 0 || h <= 0) return;
        int c = Math.min(cap, w / 2);
        int midW = Math.max(0, w - c * 2);
        int srcMidW = Math.max(1, sw - c * 2);
        RenderSystem.enableBlend();
        gui.blit(ATLAS, x, y, c, h, u, v, c, sh, TEX_W, TEX_H);
        if (midW > 0) {
            gui.blit(ATLAS, x + c, y, midW, h, u + c, v, srcMidW, sh, TEX_W, TEX_H);
        }
        gui.blit(ATLAS, x + w - c, y, c, h, u + sw - c, v, c, sh, TEX_W, TEX_H);
        RenderSystem.disableBlend();
    }

    public static void blit3SliceV(GuiGraphics gui, int x, int y, int w, int h,
                                   int u, int v, int sw, int sh, int cap) {
        if (w <= 0 || h <= 0) return;
        int c = Math.min(cap, h / 2);
        int midH = Math.max(0, h - c * 2);
        int srcMidH = Math.max(1, sh - c * 2);
        RenderSystem.enableBlend();
        gui.blit(ATLAS, x, y, w, c, u, v, sw, c, TEX_W, TEX_H);
        if (midH > 0) {
            gui.blit(ATLAS, x, y + c, w, midH, u, v + c, sw, srcMidH, TEX_W, TEX_H);
        }
        gui.blit(ATLAS, x, y + h - c, w, c, u, v + sh - c, sw, c, TEX_W, TEX_H);
        RenderSystem.disableBlend();
    }

    // =========================================================================
    // 1. Top-Left Main Category Bar, BGM-Style Stadium Pill & Outfit Box
    // =========================================================================

    public static void drawMainCategoryTab(GuiGraphics gui, Font font, int x, int y, int w, int h,
                                           int iconIndex, String label, int badgeCount,
                                           boolean active, boolean hovered) {
        int u = active ? 108 : (hovered ? 56 : 4);
        blit9Slice(gui, x, y, w, h, u, 4, 48, 48, 9);

        int iconU = iconIndex == 5 ? 204 : (4 + Mth.clamp(iconIndex, 0, 4) * 26);
        int iconSize = Math.min(16, h - 16);
        RenderSystem.enableBlend();
        gui.blit(ATLAS, x + (w - iconSize) / 2, y + 3, iconSize, iconSize, iconU, 230, 20, 20, TEX_W, TEX_H);
        RenderSystem.disableBlend();

        drawCenteredLabel(gui, font, label, x, y + h - 13, w, 12, FONT_SMALL, TEXT_WHITE, true);

        if (badgeCount > 0) {
            String bStr = Integer.toString(badgeCount);
            int bw = Math.max(12, font.width(bStr) + 4);
            int bx = x + w - bw - 1;
            int by = y + 1;
            gui.fill(bx, by, bx + bw, by + 11, active ? 0xE614181F : 0xE6D83476);
            gui.renderOutline(bx, by, bw, 11, TEXT_WHITE);
            drawCenteredLabel(gui, font, bStr, bx, by, bw, 11, FONT_BADGE, TEXT_WHITE, false);
        }
    }

    /** True full-pill rounded stadium toggle matching Koikatsu's {@code BGM ON / OFF}. */
    public static void drawModePill(GuiGraphics gui, Font font, int x, int y, int w, int h,
                                    String label, boolean pinkTone, boolean hovered) {
        blit3SliceH(gui, x, y, w, h, pinkTone ? 4 : 72, 112, 64, 24, 12);
        if (hovered) {
            gui.fill(x + 4, y + 2, x + w - 4, y + h - 2, 0x22FFFFFF);
        }
        drawCenteredLabel(gui, font, label, x, y, w, h, FONT_SMALL, TEXT_WHITE, true);
    }

    /** Vanilla Koikatsu two-row {@code Outfit} box: crimson top bar + sky-blue rounded dropdown bar. */
    public static void drawOutfitSelectorBox(GuiGraphics gui, Font font, int x, int y, int w, int h,
                                             String headerTitle, String currentValue, boolean hovered) {
        int topH = Math.max(14, h / 2 - 1);
        int botY = y + topH;
        int botH = h - topH;
        blit3SliceH(gui, x, y, w, topH, 344, 112, 64, 24, 5);
        drawCenteredLabel(gui, font, headerTitle, x, y, w, topH, FONT_SMALL, TEXT_WHITE, true);

        blit3SliceH(gui, x, botY, w, botH, 412, 112, 64, 24, 5);
        if (hovered) {
            gui.fill(x + 2, botY + 1, x + w - 2, botY + botH - 1, 0x22FFFFFF);
        }
        String clipped = trimText(font, currentValue, Math.max(16, w - 18), FONT_SMALL);
        drawText(gui, font, clipped, x + 6, botY + (botH - font.lineHeight) / 2 + 1, TEXT_WHITE, true);
        drawArrowSprite(gui, x + w - 13, botY + (botH - 9) / 2, 140, 9);
    }

    // =========================================================================
    // 2. Left Vertical Rounded Sub-Menu Pills (Royal-Blue / Rose-Pink)
    // =========================================================================

    public static void drawVerticalSubtab(GuiGraphics gui, Font font, int x, int y, int w, int h,
                                          String label, boolean active, boolean hovered) {
        int u = active ? 276 : (hovered ? 208 : 140);
        blit3SliceH(gui, x, y, w, h, u, 112, 64, 24, 7);
        drawCenteredLabel(gui, font, label, x + 2, y, w - 4, h, FONT_SMALL, TEXT_WHITE, true);
    }

    // =========================================================================
    // 3. Translucent Rounded Windows, Crimson Headers & Ice-Blue Thumbnail Tiles
    // =========================================================================

    public static void drawKoikatsuWindow(GuiGraphics gui, int x, int y, int w, int h) {
        blit9Slice(gui, x, y, w, h, 160, 4, 48, 48, 7);
    }

    public static void drawCrimsonHeader(GuiGraphics gui, Font font, int x, int y, int w, int h, String title) {
        blit3SliceH(gui, x, y, w, h, 344, 112, 64, 24, 5);
        drawCenteredLabel(gui, font, title, x + 4, y, w - 8, h, FONT_TITLE, TEXT_WHITE, true);
    }

    public static void drawPrevNextHeaderBar(GuiGraphics gui, Font font, int x, int y, int w, int h, String text) {
        blit3SliceH(gui, x, y, w, h, 290, 172, 48, 18, 4);
        drawArrowSprite(gui, x + 4, y + (h - 9) / 2, 172, 9);
        drawArrowSprite(gui, x + w - 13, y + (h - 9) / 2, 188, 9);
        String clipped = trimText(font, text, Math.max(16, w - 30), FONT_SMALL);
        drawText(gui, font, clipped, x + 16, y + (h - font.lineHeight) / 2 + 1, TEXT_WHITE, true);
    }

    public static void drawGoldDivider(GuiGraphics gui, int x, int y, int w) {
        gui.hLine(x, x + w - 1, y, GOLD_DIVIDER);
    }

    public static void drawSectionBar(GuiGraphics gui, Font font, int x, int y, int w, int h, String title) {
        gui.fill(x, y, x + w, y + h, 0x990C1016);
        gui.hLine(x, x + w - 1, y + h - 1, GOLD_DIVIDER);
        gui.fill(x, y + 2, x + 3, y + h - 3, CRIMSON_TOP);
        drawText(gui, font, title, x + 7, y + (h - font.lineHeight) / 2, TEXT_WHITE, true);
    }

    public static void drawCard(GuiGraphics gui, int x, int y, int w, int h, boolean selected, boolean hovered) {
        if (w <= 0 || h <= 0) return;
        blit9Slice(gui, x, y, w, h, 4, 58, 48, 48, 7);
        if (selected) {
            gui.renderOutline(x, y, w, h, TILE_SEL_BORDER);
        } else if (hovered) {
            gui.renderOutline(x, y, w, h, 0xCC6EA8E8);
        }
    }

    /** 4x-SSAA rounded ice-blue/white Koikatsu thumbnail tile with coral-red selected rim. */
    public static void drawThumbTile(GuiGraphics gui, int x, int y, int w, int h, boolean selected, boolean hovered) {
        int u = selected ? 420 : (hovered ? 368 : 316);
        blit9Slice(gui, x, y, w, h, u, 4, 48, 48, 8);
    }

    public static void drawCreateCard(GuiGraphics gui, int x, int y, int w, int h) {
        blit9Slice(gui, x, y, w, h, 56, 58, 48, 48, 7);
    }

    public static void drawSableCard(GuiGraphics gui, int x, int y, int w, int h) {
        blit9Slice(gui, x, y, w, h, 108, 58, 48, 48, 7);
    }

    public static void drawWarnCard(GuiGraphics gui, int x, int y, int w, int h) {
        blit9Slice(gui, x, y, w, h, 212, 58, 48, 48, 7);
    }

    public static void drawRedstoneCard(GuiGraphics gui, int x, int y, int w, int h) {
        blit9Slice(gui, x, y, w, h, 160, 58, 48, 48, 7);
    }

    public static void drawCustomBadge(GuiGraphics gui, int x, int y, int w, int h) {
        gui.fill(x, y, x + w, y + h, 0xE635204D);
        gui.renderOutline(x, y, w, h, 0xFFA674ED);
    }

    public static void drawDmiBadge(GuiGraphics gui, int x, int y, int w, int h) {
        gui.fill(x, y, x + w, y + h, 0xE614362B);
        gui.renderOutline(x, y, w, h, 0xFF38B88C);
    }

    // =========================================================================
    // 4. 4x-SSAA Rounded Buttons, Teal/Mint Sliders, White Selectors, Radios & Checks
    // =========================================================================

    public static void drawSlider(GuiGraphics gui, int x, int y, int w, float norm, SliderTone tone) {
        float v = Mth.clamp(norm, 0.0f, 1.0f);
        int knob = 14;
        int trackH = 6;
        int trackY = y + (knob - trackH) / 2;
        blit3SliceH(gui, x, trackY, w, trackH, tone == SliderTone.RED ? 76 : 4, 176, 64, 8, 4);

        int travel = Math.max(0, w - knob);
        int kx = x + Math.round(v * travel);
        RenderSystem.enableBlend();
        gui.blit(ATLAS, kx, y, knob, knob, tone == SliderTone.RED ? 174 : 152, 172, 16, 16, TEX_W, TEX_H);
        RenderSystem.disableBlend();
    }

    public static void drawValuePill(GuiGraphics gui, Font font, int x, int y, int w, int h, String text) {
        blit3SliceH(gui, x, y, w, h, 290, 172, 48, 18, 4);
        drawCenteredLabel(gui, font, text, x, y, w, h, FONT_SMALL, TEXT_WHITE, false);
    }

    public static void drawSilverButton(GuiGraphics gui, Font font, int x, int y, int w, int h,
                                        String label, boolean hovered) {
        blit3SliceH(gui, x, y, w, h, hovered ? 208 : 140, 142, 64, 22, 6);
        drawCenteredLabel(gui, font, label, x, y, w, h, FONT_SMALL, TEXT_DARK, false);
    }

    public static void drawRoyalBlueButton(GuiGraphics gui, Font font, int x, int y, int w, int h,
                                           String label, boolean hovered) {
        blit3SliceH(gui, x, y, w, h, hovered ? 72 : 4, 142, 64, 22, 6);
        drawCenteredLabel(gui, font, label, x, y, w, h, FONT_SMALL, TEXT_WHITE, true);
    }

    public static void drawPinkButton(GuiGraphics gui, Font font, int x, int y, int w, int h,
                                      String label, boolean hovered) {
        blit3SliceH(gui, x, y, w, h, 276, 112, 64, 24, 7);
        if (hovered) {
            gui.fill(x + 2, y + 2, x + w - 2, y + h - 2, 0x20FFFFFF);
        }
        drawCenteredLabel(gui, font, label, x, y, w, h, FONT_SMALL, TEXT_WHITE, true);
    }

    public static void drawSoftButton(GuiGraphics gui, Font font, int x, int y, int w, int h,
                                      String label, boolean active, boolean hovered) {
        if (active) {
            drawPinkButton(gui, font, x, y, w, h, label, hovered);
            return;
        }
        blit3SliceH(gui, x, y, w, h, hovered ? 208 : 140, 112, 64, 24, 7);
        drawCenteredLabel(gui, font, label, x, y, w, h, FONT_SMALL, TEXT_WHITE, true);
    }

    public static void drawDangerButton(GuiGraphics gui, Font font, int x, int y, int w, int h, String label) {
        blit3SliceH(gui, x, y, w, h, 276, 142, 64, 22, 6);
        drawCenteredLabel(gui, font, label, x, y, w, h, FONT_SMALL, TEXT_WHITE, true);
    }

    public static void drawAmberButton(GuiGraphics gui, Font font, int x, int y, int w, int h, String label) {
        blit3SliceH(gui, x, y, w, h, 344, 142, 64, 22, 6);
        drawCenteredLabel(gui, font, label, x, y, w, h, FONT_SMALL, TEXT_WHITE, true);
    }

    public static void drawLockedPill(GuiGraphics gui, Font font, int x, int y, int w, int h, String label) {
        blit3SliceH(gui, x, y, w, h, 412, 142, 64, 22, 6);
        drawCenteredLabel(gui, font, label, x, y, w, h, FONT_BADGE, TEXT_LOCKED, false);
    }

    public static void drawWhiteSelector(GuiGraphics gui, Font font, int x, int y, int w, int h,
                                         String label, boolean open, boolean hovered) {
        blit9Slice(gui, x, y, w, h, open ? 264 : 212, 4, 48, 48, 7);
        if (hovered && !open) {
            gui.fill(x + 2, y + 2, x + w - 2, y + h - 2, 0x182688EE);
        }
        String clipped = trimText(font, label, Math.max(16, w - 20), FONT_SMALL);
        drawText(gui, font, clipped, x + 7, y + (h - font.lineHeight) / 2 + 1, TEXT_DARK, false);
        drawArrowSprite(gui, x + w - 13, y + (h - 9) / 2, open ? 252 : 236, 9);
    }

    public static void drawInputBox(GuiGraphics gui, int x, int y, int w, int h, boolean focused) {
        blit9Slice(gui, x, y, w, h, focused ? 264 : 212, 4, 48, 48, 7);
    }

    public static void drawCheckbox(GuiGraphics gui, Font font, int x, int y, String label, boolean checked, boolean hovered) {
        int size = 12;
        RenderSystem.enableBlend();
        gui.blit(ATLAS, x, y, size, size, checked ? 264 : 244, 173, 14, 14, TEX_W, TEX_H);
        RenderSystem.disableBlend();
        if (label != null && !label.isEmpty()) {
            drawText(gui, font, label, x + size + 4, y + 2, hovered ? TEXT_WHITE : TEXT_SUB, true);
        }
    }

    public static void drawRadio(GuiGraphics gui, Font font, int x, int y, String label, boolean selected, boolean hovered) {
        int size = 11;
        RenderSystem.enableBlend();
        gui.blit(ATLAS, x, y, size, size, selected ? 220 : 200, 173, 14, 14, TEX_W, TEX_H);
        RenderSystem.disableBlend();
        if (label != null && !label.isEmpty()) {
            drawText(gui, font, label, x + size + 4, y + 1, selected || hovered ? TEXT_WHITE : TEXT_SUB, true);
        }
    }

    // =========================================================================
    // 5. Orange Back Button, Black Nameplate, White-Silver Scrollbar & Icons
    // =========================================================================

    public static void drawOrangeBackButton(GuiGraphics gui, int x, int y, int size, boolean hovered) {
        RenderSystem.enableBlend();
        gui.blit(ATLAS, x, y, size, size, hovered ? 312 : 264, 58, 40, 40, TEX_W, TEX_H);
        RenderSystem.disableBlend();
    }

    public static void drawNameplate(GuiGraphics gui, Font font, int x, int y, int w, int h, String title, String badge) {
        drawNameplate(gui, font, x, y, w, h, title, badge, false, false, false);
    }

    public static void drawNameplate(GuiGraphics gui, Font font, int x, int y, int w, int h,
                                     String title, String badge, boolean hovered, boolean editing, boolean placeholder) {
        gui.fill(x, y, x + w, y + h, editing ? 0xE80C121D : 0xCC05070A);
        int borderCol = editing ? 0xFF52B4FF : (hovered ? 0xFFA8D4FF : 0xFFE2E8F0);
        gui.renderOutline(x, y, w, h, borderCol);
        int textMax = badge != null && !badge.isEmpty() ? w - font.width(badge) - 26 : w - 18;
        String clipped = trimText(font, title, Math.max(24, textMax), FONT_TITLE);
        int textCol = placeholder ? TEXT_MUTED : TEXT_WHITE;
        drawText(gui, font, clipped, x + 10, y + (h - font.lineHeight) / 2 + 1, textCol, !placeholder);
        if (badge != null && !badge.isEmpty()) {
            int bw = font.width(badge) + 10;
            int bx = x + w - bw - 5;
            gui.fill(bx, y + 3, bx + bw, y + h - 3, 0xDD322048);
            gui.renderOutline(bx, y + 3, bw, h - 6, 0xFFA674ED);
            drawCenteredLabel(gui, font, badge, bx, y + 3, bw, h - 6, FONT_BADGE, TEXT_WHITE, false);
        }
    }

    public static final int SCROLLBAR_W = 7;

    public static int scrollbarThumbHeight(int trackH, int maxScroll) {
        return Math.max(22, Math.round(trackH * (trackH / (float) (trackH + maxScroll))));
    }

    public static int scrollbarThumbY(int y, int trackH, int scroll, int maxScroll) {
        if (maxScroll <= 0) return y + 1;
        int thumbH = scrollbarThumbHeight(trackH, maxScroll);
        int travel = Math.max(1, trackH - thumbH - 2);
        return y + 1 + Math.round((scroll / (float) maxScroll) * travel);
    }

    public static void drawScrollbar(GuiGraphics gui, int x, int y, int trackH, int scroll, int maxScroll) {
        drawScrollbar(gui, x, y, trackH, scroll, maxScroll, false);
    }

    public static void drawScrollbar(GuiGraphics gui, int x, int y, int trackH, int scroll, int maxScroll, boolean highlighted) {
        if (maxScroll <= 0 || trackH <= 20) return;
        gui.fill(x, y, x + SCROLLBAR_W, y + trackH, 0xEE080A0D);
        gui.renderOutline(x, y, SCROLLBAR_W, trackH, highlighted ? 0xFF6FA8FF : 0xFF424A56);
        int thumbH = scrollbarThumbHeight(trackH, maxScroll);
        int thumbY = scrollbarThumbY(y, trackH, scroll, maxScroll);
        blit3SliceV(gui, x + 1, thumbY, 5, thumbH, 360, 58, 10, 40, 5);
        if (highlighted) {
            gui.fill(x + 1, thumbY, x + 6, thumbY + thumbH, 0x4480C4FF);
        }
    }

    public static void drawNotchCircle(GuiGraphics gui, Font font, int x, int y, int size, int number, boolean active) {
        blit9Slice(gui, x, y, size, size, active ? 108 : 4, 4, 48, 48, 6);
        drawCenteredLabel(gui, font, Integer.toString(number), x, y, size, size, FONT_SMALL, TEXT_WHITE, true);
    }

    public static void drawColorDot(GuiGraphics gui, int x, int y, int size, int rgb) {
        float r = ((rgb >> 16) & 0xFF) / 255.0f;
        float g = ((rgb >> 8) & 0xFF) / 255.0f;
        float b = (rgb & 0xFF) / 255.0f;
        RenderSystem.enableBlend();
        RenderSystem.setShaderColor(r, g, b, 1.0f);
        gui.blit(ATLAS, x, y, size, size, 346, 172, 16, 16, TEX_W, TEX_H);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.disableBlend();
    }

    public static void drawChevron(GuiGraphics gui, int x, int y, boolean up, int color) {
        int u = (color == TEXT_DARK) ? (up ? 252 : 236) : (up ? 156 : 140);
        drawArrowSprite(gui, x - 1, y - 2, u, 9);
    }

    private static void drawArrowSprite(GuiGraphics gui, int x, int y, int u, int size) {
        RenderSystem.enableBlend();
        gui.blit(ATLAS, x, y, size, size, u, 204, 12, 12, TEX_W, TEX_H);
        RenderSystem.disableBlend();
    }

    public static void drawMcFreqSlot(GuiGraphics gui, int x, int y, int size, String itemId) {
        blit3SliceH(gui, x, y, size, size, 290, 172, 48, 18, 4);
        ItemStack stack = resolveItemStack(itemId);
        if (!stack.isEmpty()) {
            float scale = (size - 4) / 16.0f;
            var pose = gui.pose();
            pose.pushPose();
            pose.translate(x + 2, y + 2, 0);
            pose.scale(scale, scale, 1.0f);
            gui.renderFakeItem(stack, 0, 0);
            pose.popPose();
        }
    }

    public static ItemStack resolveItemStack(String itemId) {
        if (itemId == null || itemId.isBlank()) return ItemStack.EMPTY;
        ResourceLocation rl = ResourceLocation.tryParse(itemId);
        if (rl == null) return ItemStack.EMPTY;
        Item item = BuiltInRegistries.ITEM.get(rl);
        return item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item, 1);
    }

    public static String displayItemName(String itemId) {
        ItemStack st = resolveItemStack(itemId);
        return st.isEmpty() ? "空" : st.getHoverName().getString();
    }

    // =========================================================================
    // 6. Pure 1:1 Native Minecraft Font Helpers (ZERO Fractional Scaling!)
    // =========================================================================

    public static int textWidth(Font font, String text, float scale) {
        if (text == null || text.isEmpty()) return 0;
        return font.width(text);
    }

    public static String trimText(Font font, String text, int maxWidthPx, float scale) {
        if (text == null || text.isEmpty()) return "";
        int maxW = Math.max(4, maxWidthPx);
        if (font.width(text) <= maxW) return text;
        int ellW = font.width("...");
        if (maxW <= ellW) return font.plainSubstrByWidth(text, maxW);
        return font.plainSubstrByWidth(text, maxW - ellW) + "...";
    }

    public static void drawText(GuiGraphics gui, Font font, String text, int x, int y, int color, boolean shadow) {
        if (text == null || text.isEmpty()) return;
        gui.drawString(font, text, x, y, color, shadow);
    }

    public static void drawCenteredLabel(GuiGraphics gui, Font font, String text,
                                         int x, int y, int w, int h, int color, boolean shadow) {
        drawCenteredLabel(gui, font, text, x, y, w, h, FONT_BODY, color, shadow);
    }

    public static void drawCenteredLabel(GuiGraphics gui, Font font, String text,
                                         int x, int y, int w, int h, float scale, int color, boolean shadow) {
        if (text == null || text.isEmpty()) return;
        String clipped = trimText(font, text, Math.max(6, w - 4), 1.0f);
        int tw = font.width(clipped);
        int tx = x + (w - tw) / 2;
        int ty = y + (h - font.lineHeight) / 2 + 1;
        gui.drawString(font, clipped, tx, ty, color, shadow);
    }

    public static void drawScaledText(GuiGraphics gui, Font font, String text, float x, float y, float scale, int color) {
        if (text == null || text.isEmpty()) return;
        gui.drawString(font, text, Math.round(x), Math.round(y), color, true);
    }

    public static void drawScaledTextCentered(GuiGraphics gui, Font font, String text, float cx, float y, float scale, int color) {
        if (text == null || text.isEmpty()) return;
        int tw = font.width(text);
        gui.drawString(font, text, Math.round(cx - tw * 0.5f), Math.round(y), color, true);
    }
}
