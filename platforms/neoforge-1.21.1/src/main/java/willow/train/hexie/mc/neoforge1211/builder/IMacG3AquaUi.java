package willow.train.hexie.mc.neoforge1211.builder;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;

/**
 * Pixel-art iMac G3 (Bondi Blue translucent shell) &amp; Mac OS X 10.1 Puma (Aqua) UI toolkit
 * exclusively for the Carriage Assembly Bench ({@link AssemblyBenchScreen}):
 * <ul>
 *   <li>Translucent Bondi Blue + Ice White iMac G3 pixel chassis with dual stereo speaker grilles
 *       and glowing circular power button;</li>
 *   <li>Mac OS X 10.1 Aqua menu bar, pixel-dithered Aqua Blue wallpaper, pinstripe windows with
 *       red/yellow/green traffic lights, translucent Aqua Dock hotbar, and gel pill buttons;</li>
 *   <li>Center tray-loading optical drive (&quot;托盘式光驱&quot;) with smooth scissor-clipped tray
 *       open/close animations, spinning pixel disc, manual eject toggle, and Sad Mac rejection.</li>
 * </ul>
 */
final class IMacG3AquaUi {
    static final int GUI_WIDTH = 348;
    static final int GUI_HEIGHT = 264;

    // Upper recessed CRT screen interior
    static final int SCREEN_X = 16;
    static final int SCREEN_Y = 14;
    static final int SCREEN_W = 316;
    static final int SCREEN_H = 196;
    static final int MENUBAR_H = 12;

    // Upper Aqua application window inside CRT screen
    static final int APP_WIN_X = 20;
    static final int APP_WIN_Y = 29;
    static final int APP_WIN_W = 308;
    static final int APP_WIN_H = 92;

    // Lower Aqua Finder / Inventory + Dock window inside CRT screen
    static final int INV_WIN_X = 20;
    static final int INV_WIN_Y = 123;
    static final int INV_WIN_W = 308;
    static final int INV_WIN_H = 85;

    // Player inventory grid centered inside CRT Finder window
    static final int INV_START_X = 93;
    static final int INV_START_Y = 134;
    static final int HOTBAR_OFFSET_Y = 56;

    // Status companion (pixel iMac Happy / Idle / Sad) on left of inventory
    static final int STATUS_BOX_X = 24;
    static final int STATUS_BOX_Y = 134;
    static final int STATUS_BOX_W = 65;
    static final int STATUS_BOX_H = 71;

    // Media info readout on right of inventory
    static final int INFO_BOX_X = 259;
    static final int INFO_BOX_Y = 134;
    static final int INFO_BOX_W = 65;
    static final int INFO_BOX_H = 71;

    // Centered Tray-Loading Optical Drive Bay on the iMac G3 front chin
    static final int TRAY_BAY_X = 96;
    static final int TRAY_BAY_Y = 220;
    static final int TRAY_BAY_W = 156;
    static final int TRAY_BAY_H = 30;

    static final int TRAY_SLOT_X = 166;
    static final int TRAY_SLOT_Y = 227;

    static final int TRAY_OPEN_BTN_X = 227;
    static final int TRAY_OPEN_BTN_Y = 230;
    static final int TRAY_OPEN_BTN_W = 18;
    static final int TRAY_OPEN_BTN_H = 10;

    // Translucent Bondi Blue iMac G3 palette (pixel-art stepped tones)
    static final int COL_BONDI_OUTLINE = 0xFF0A2E34;
    static final int COL_BONDI_DARK = 0xFF105259;
    static final int COL_BONDI_MID = 0xFF1B7B83;
    static final int COL_BONDI_BRIGHT = 0xFF2EA1A9;
    static final int COL_BONDI_GLOSS = 0xFF6DD4DA;
    static final int COL_BONDI_RIB = 0xFF15656C;

    // Ice-White inner iMac CRT faceplate
    static final int COL_ICE_OUTER = 0xFFCDE1E4;
    static final int COL_ICE_BODY = 0xFFE8F2F4;
    static final int COL_ICE_HIGHLIGHT = 0xFFF7FCFD;
    static final int COL_ICE_SHADOW = 0xFF9BB6BC;

    // Mac OS X 10.1 Puma Aqua palette
    static final int COL_AQUA_INK = 0xFF18222E;
    static final int COL_AQUA_MUTED = 0xFF566678;
    static final int COL_AQUA_BORDER = 0xFF6F8094;
    static final int COL_AQUA_WIN_BG_A = 0xFFF7FAFC;
    static final int COL_AQUA_WIN_BG_B = 0xFFEDF2F7;
    static final int COL_AQUA_TITLE_A = 0xFFFAFBFD;
    static final int COL_AQUA_TITLE_B = 0xFFE4EBF2;
    static final int COL_AQUA_OK = 0xFF1A7F37;
    static final int COL_AQUA_ALERT = 0xFFD1242F;

    // Original procedural pixel-art mini iMac G3 faces (18x18: 'B'=Bondi shell, 'W'=Ice bezel, 'K'=dark border, '.'=CRT)
    private static final String[] IMAC_HAPPY_PIXELS = {
            "   BBBBBBBBBBBB   ",
            "  BWWWWWWWWWWWWB  ",
            " BWWKKKKKKKKKKWWB ",
            " BWK..........KWB ",
            " BWK..K....K..KWB ",
            " BWK..K..K.K..KWB ",
            " BWK....KK....KWB ",
            " BWK..........KWB ",
            " BWK..K....K..KWB ",
            " BWK...KKKK...KWB ",
            " BWK..........KWB ",
            " BWWKKKKKKKKKKWWB ",
            "  BWWWWWWWWWWWWB  ",
            "  BBBBBBBBBBBBBB  ",
            "  BB.BKKKKKKBGBB  ",
            "   BBBBBBBBBBBB   ",
            "    KKKKKKKKKK    ",
            "   BBBBBBBBBBBB   "
    };

    private static final String[] IMAC_IDLE_PIXELS = {
            "   BBBBBBBBBBBB   ",
            "  BWWWWWWWWWWWWB  ",
            " BWWKKKKKKKKKKWWB ",
            " BWK..........KWB ",
            " BWK...KKKK...KWB ",
            " BWK..K....K..KWB ",
            " BWK......K...KWB ",
            " BWK.....K....KWB ",
            " BWK..........KWB ",
            " BWK.....K....KWB ",
            " BWK..........KWB ",
            " BWWKKKKKKKKKKWWB ",
            "  BWWWWWWWWWWWWB  ",
            "  BBBBBBBBBBBBBB  ",
            "  BB.BKKKKKKBGBB  ",
            "   BBBBBBBBBBBB   ",
            "    KKKKKKKKKK    ",
            "   BBBBBBBBBBBB   "
    };

    private static final String[] IMAC_SAD_PIXELS = {
            "   BBBBBBBBBBBB   ",
            "  BWWWWWWWWWWWWB  ",
            " BWWKKKKKKKKKKWWB ",
            " BWK..........KWB ",
            " BWK.R.R..R.R.KWB ",
            " BWK..R....R..KWB ",
            " BWK.R.R..R.R.KWB ",
            " BWK..........KWB ",
            " BWK...WWWW...KWB ",
            " BWK..W....W..KWB ",
            " BWK..........KWB ",
            " BWWKKKKKKKKKKWWB ",
            "  BWWWWWWWWWWWWB  ",
            "  BBBBBBBBBBBBBB  ",
            "  BB.BKKKKKKBRBB  ",
            "   BBBBBBBBBBBB   ",
            "    KKKKKKKKKK    ",
            "   BBBBBBBBBBBB   "
    };

    enum FaceMood {
        IDLE,
        HAPPY,
        SAD
    }

    private IMacG3AquaUi() {}

    static boolean isInTrayBay(double relX, double relY) {
        return relX >= TRAY_BAY_X && relX < TRAY_BAY_X + TRAY_BAY_W
                && relY >= TRAY_BAY_Y && relY < TRAY_BAY_Y + TRAY_BAY_H;
    }

    static boolean isInTrayOpenButton(double relX, double relY) {
        return relX >= TRAY_OPEN_BTN_X && relX < TRAY_OPEN_BTN_X + TRAY_OPEN_BTN_W
                && relY >= TRAY_OPEN_BTN_Y && relY < TRAY_OPEN_BTN_Y + TRAY_OPEN_BTN_H;
    }

    static void renderChassisAndDesktop(GuiGraphics gui, Font font, int x, int y,
                                        Component appMenuTitle, String rightMenuStatus,
                                        Component appWindowTitle, Component invWindowTitle,
                                        boolean sadActive, OpticalTrayAnimator trayAnim,
                                        boolean hasMedia, boolean trayHovered, boolean ejectBtnHovered) {
        // 1. iMac G3 curved pedestal foot at very bottom (Bondi Blue pixel base)
        gui.fill(x + 28, y + GUI_HEIGHT - 8, x + GUI_WIDTH - 28, y + GUI_HEIGHT - 1, COL_BONDI_DARK);
        gui.fill(x + 30, y + GUI_HEIGHT - 7, x + GUI_WIDTH - 30, y + GUI_HEIGHT - 5, COL_BONDI_MID);
        gui.fill(x + 28, y + GUI_HEIGHT - 1, x + GUI_WIDTH - 28, y + GUI_HEIGHT, COL_BONDI_OUTLINE);
        gui.fill(x + 27, y + GUI_HEIGHT - 8, x + 28, y + GUI_HEIGHT - 1, COL_BONDI_OUTLINE);
        gui.fill(x + GUI_WIDTH - 28, y + GUI_HEIGHT - 8, x + GUI_WIDTH - 27, y + GUI_HEIGHT - 1, COL_BONDI_OUTLINE);

        // 2. Outer translucent Bondi Blue iMac G3 rounded pixel shell
        int bodyH = GUI_HEIGHT - 7;
        // Rounded 3px pixel corners
        gui.fill(x + 4, y + 1, x + GUI_WIDTH - 4, y + bodyH - 1, COL_BONDI_MID);
        gui.fill(x + 2, y + 3, x + GUI_WIDTH - 2, y + bodyH - 3, COL_BONDI_MID);
        gui.fill(x + 1, y + 5, x + GUI_WIDTH - 1, y + bodyH - 5, COL_BONDI_MID);

        // Translucent pixel internal structural ribs visible along outer Bondi shell
        for (int rx = x + 16; rx < x + GUI_WIDTH - 16; rx += 12) {
            gui.fill(rx, y + 2, rx + 2, y + 8, COL_BONDI_RIB);
            gui.fill(rx, y + bodyH - 8, rx + 2, y + bodyH - 2, COL_BONDI_DARK);
        }
        // Top translucent candy gloss highlight pixels
        gui.fill(x + 8, y + 2, x + GUI_WIDTH - 8, y + 4, COL_BONDI_BRIGHT);
        gui.fill(x + 24, y + 2, x + GUI_WIDTH - 24, y + 3, COL_BONDI_GLOSS);
        // Bottom shell shading
        gui.fill(x + 6, y + bodyH - 4, x + GUI_WIDTH - 6, y + bodyH - 1, COL_BONDI_DARK);

        // Outer crisp dark pixel silhouette outline
        gui.fill(x + 4, y, x + GUI_WIDTH - 4, y + 1, COL_BONDI_OUTLINE);
        gui.fill(x + 4, y + bodyH - 1, x + GUI_WIDTH - 4, y + bodyH, COL_BONDI_OUTLINE);
        gui.fill(x, y + 5, x + 1, y + bodyH - 5, COL_BONDI_OUTLINE);
        gui.fill(x + GUI_WIDTH - 1, y + 5, x + GUI_WIDTH, y + bodyH - 5, COL_BONDI_OUTLINE);
        // Corner staircase pixels
        drawRoundedCornerPixels(gui, x, y, GUI_WIDTH, bodyH, COL_BONDI_OUTLINE);

        // 3. Inner Ice-White translucent CRT Faceplate (upper half around screen)
        int faceX = x + 8;
        int faceY = y + 7;
        int faceW = GUI_WIDTH - 16;
        int faceH = 208;
        gui.fill(faceX + 2, faceY + 1, faceX + faceW - 2, faceY + faceH - 1, COL_ICE_BODY);
        gui.fill(faceX + 1, faceY + 2, faceX + faceW - 1, faceY + faceH - 2, COL_ICE_BODY);
        gui.fill(faceX + 4, faceY + 1, faceX + faceW - 4, faceY + 3, COL_ICE_HIGHLIGHT);
        gui.fill(faceX + 2, faceY + faceH - 3, faceX + faceW - 2, faceY + faceH - 1, COL_ICE_OUTER);
        gui.renderOutline(faceX + 1, faceY + 1, faceW - 2, faceH - 2, COL_BONDI_DARK);

        // Recessed pixel CRT monitor bezel
        int bx = x + SCREEN_X - 4;
        int by = y + SCREEN_Y - 4;
        int bw = SCREEN_W + 8;
        int bh = SCREEN_H + 8;
        gui.fill(bx, by, bx + bw, by + bh, COL_ICE_SHADOW);
        gui.fill(bx + 1, by + 1, bx + bw - 1, by + bh - 1, 0xFF3E4C52);
        gui.fill(bx + 2, by + 2, bx + bw - 2, by + bh - 2, 0xFF1A2226);
        gui.fill(bx + 3, by + 3, bx + bw - 3, by + bh - 3, 0xFF0E1316);
        gui.fill(bx + 1, by + bh - 1, bx + bw, by + bh, COL_ICE_HIGHLIGHT);
        gui.fill(bx + bw - 1, by + 1, bx + bw, by + bh, COL_ICE_HIGHLIGHT);

        // 4. Mac OS X 10.1 Puma (Aqua) CRT Desktop
        int sx = x + SCREEN_X;
        int sy = y + SCREEN_Y;

        // Aqua pinstripe menu bar (top 12px)
        for (int py = 0; py < MENUBAR_H; py++) {
            gui.fill(sx, sy + py, sx + SCREEN_W, sy + py + 1, (py & 1) == 0 ? 0xFFFFFFFF : 0xFFEEF3F8);
        }
        gui.fill(sx, sy + MENUBAR_H, sx + SCREEN_W, sy + MENUBAR_H + 1, 0xFF7B8FA4);
        // Rounded CRT corner pixels
        gui.fill(sx, sy, sx + 1, sy + 1, 0xFF0E1316);
        gui.fill(sx + SCREEN_W - 1, sy, sx + SCREEN_W, sy + 1, 0xFF0E1316);

        // Iconic Mac OS X 10.1 Aqua Blue pixel emblem in menu bar
        drawAquaMiniEmblem(gui, sx + 5, sy + 2);
        gui.drawString(font, appMenuTitle, sx + 16, sy + 2, COL_AQUA_INK, false);
        int menuNextX = sx + 22 + font.width(appMenuTitle);
        if (menuNextX + 74 < sx + SCREEN_W - 72) {
            gui.drawString(font, "File  Edit  Drive", menuNextX, sy + 2, COL_AQUA_MUTED, false);
        }
        if (rightMenuStatus != null && !rightMenuStatus.isEmpty()) {
            int statusCol = sadActive ? COL_AQUA_ALERT : 0xFF1858A8;
            gui.drawString(font, rightMenuStatus, sx + SCREEN_W - font.width(rightMenuStatus) - 5, sy + 2, statusCol, false);
        }

        // Pixel-art Mac OS X 10.1 "Aqua Blue" wave wallpaper
        drawPixelAquaWallpaper(gui, sx, sy + MENUBAR_H + 1, SCREEN_W, SCREEN_H - MENUBAR_H - 1);

        // 5. Upper Aqua Application Window
        drawAquaWindow(gui, font, x + APP_WIN_X, y + APP_WIN_Y, APP_WIN_W, APP_WIN_H, 11, appWindowTitle, true);

        // 6. Lower Aqua Finder + Translucent Dock Window inside CRT
        drawAquaWindow(gui, font, x + INV_WIN_X, y + INV_WIN_Y, INV_WIN_W, INV_WIN_H, 9, invWindowTitle, false);

        // Frosted translucent Aqua Dock glass shelf under the 9-slot Hotbar!
        int dockX = x + INV_START_X - 4;
        int dockY = y + INV_START_Y + HOTBAR_OFFSET_Y - 3;
        int dockW = 162 + 8;
        int dockH = 22;
        gui.fill(dockX, dockY, dockX + dockW, dockY + dockH, 0xCCDFEBF6);
        gui.fill(dockX, dockY, dockX + dockW, dockY + 1, 0xFFFFFFFF);
        gui.renderOutline(dockX, dockY, dockW, dockH, 0xFF7D95AE);

        // Player Inventory slots inside Aqua Finder Window
        int ix = x + INV_START_X - 1;
        int iy = y + INV_START_Y - 1;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                drawAquaSlot(gui, ix + col * 18, iy + row * 18, false);
            }
        }
        for (int col = 0; col < 9; col++) {
            drawAquaSlot(gui, ix + col * 18, iy + HOTBAR_OFFSET_Y, true);
        }

        // Left & Right companion cards inside Finder window
        drawAquaInsetCard(gui, x + STATUS_BOX_X, y + STATUS_BOX_Y, STATUS_BOX_W, STATUS_BOX_H,
                sadActive ? 0xFF1C171B : 0xFFEAF3FA);
        drawAquaInsetCard(gui, x + INFO_BOX_X, y + INFO_BOX_Y, INFO_BOX_W, INFO_BOX_H, 0xFFF2F6FA);

        // 7. Lower iMac G3 Chin: Dual Stereo Speaker Grilles + Glowing Power Button + Center Optical Tray
        drawSpeakerGrille(gui, x + 22, y + 223, 50, 24);
        drawSpeakerGrille(gui, x + 278, y + 223, 48, 24);

        // Glowing translucent circular iMac G3 power button (between drive and right speaker)
        drawPowerButton(gui, x + 258, y + 228, sadActive, trayAnim, hasMedia);

        // Tiny embossed "iMac" pixel badge between left speaker and drive
        gui.drawString(font, "iMac", x + 76, y + 224, COL_BONDI_GLOSS, false);
        gui.drawString(font, "10.1", x + 76, y + 235, 0xFFA2E2E6, false);

        // Center Tray-Loading Optical Drive Bay
        drawOpticalDriveBay(gui, x, y, trayAnim, hasMedia, sadActive, trayHovered, ejectBtnHovered);
    }

    private static void drawRoundedCornerPixels(GuiGraphics gui, int x, int y, int w, int h, int col) {
        // Top-left & Top-right
        gui.fill(x + 2, y + 1, x + 4, y + 2, col);
        gui.fill(x + 1, y + 2, x + 2, y + 3, col);
        gui.fill(x + 1, y + 3, x + 2, y + 5, col);
        gui.fill(x + w - 4, y + 1, x + w - 2, y + 2, col);
        gui.fill(x + w - 2, y + 2, x + w - 1, y + 5, col);
        // Bottom-left & Bottom-right
        gui.fill(x + 2, y + h - 2, x + 4, y + h - 1, col);
        gui.fill(x + 1, y + h - 5, x + 2, y + h - 2, col);
        gui.fill(x + w - 4, y + h - 2, x + w - 2, y + h - 1, col);
        gui.fill(x + w - 2, y + h - 5, x + w - 1, y + h - 2, col);
    }

    private static void drawAquaMiniEmblem(GuiGraphics gui, int x, int y) {
        // Translucent Aqua Blue pixel droplet icon (7x8)
        gui.fill(x + 2, y, x + 5, y + 1, 0xFF1557B0);
        gui.fill(x + 1, y + 1, x + 6, y + 3, 0xFF287EEB);
        gui.fill(x, y + 3, x + 7, y + 6, 0xFF3E98FA);
        gui.fill(x + 1, y + 6, x + 6, y + 7, 0xFF1E66CC);
        gui.fill(x + 2, y + 7, x + 5, y + 8, 0xFF1557B0);
        // Glossy pixel highlight
        gui.fill(x + 2, y + 2, x + 4, y + 3, 0xFFB8E2FF);
        gui.fill(x + 2, y + 5, x + 5, y + 6, 0xFF8CD0FF);
    }

    private static void drawPixelAquaWallpaper(GuiGraphics gui, int x, int y, int w, int h) {
        // Stepped pixel-art Aqua Blue bands inspired by Mac OS X 10.1 Puma default wallpaper
        int[] bands = {0xFF1F5FA8, 0xFF2B74C2, 0xFF3C8CD8, 0xFF56A6EA, 0xFF3A87D2, 0xFF266BB8};
        int bandCount = bands.length;
        for (int py = 0; py < h; py += 2) {
            int bIdx = Math.min(bandCount - 1, (py * bandCount) / Math.max(1, h));
            int col = bands[bIdx];
            gui.fill(x, y + py, x + w, Math.min(y + h, y + py + 2), col);
        }
        // Subtle pixel-art diagonal light ribbons
        for (int i = 0; i < 6; i++) {
            int ry = y + 14 + i * 28;
            if (ry + 4 < y + h) {
                gui.fill(x, ry, x + w, ry + 2, 0x1EFFFFFF);
            }
        }
    }

    static void drawAquaWindow(GuiGraphics gui, Font font, int wx, int wy, int ww, int wh,
                               int titleH, Component title, boolean showTrafficLights) {
        // Soft pixel drop shadow
        gui.fill(wx + 2, wy + 2, wx + ww + 2, wy + wh + 2, 0x550A1B2E);

        // Aqua pinstripe window body
        for (int py = titleH + 1; py < wh - 1; py++) {
            gui.fill(wx + 1, wy + py, wx + ww - 1, wy + py + 1,
                    (py & 1) == 0 ? COL_AQUA_WIN_BG_A : COL_AQUA_WIN_BG_B);
        }

        // Aqua pinstripe title bar
        for (int py = 1; py <= titleH; py++) {
            gui.fill(wx + 1, wy + py, wx + ww - 1, wy + py + 1,
                    (py & 1) == 0 ? COL_AQUA_TITLE_B : COL_AQUA_TITLE_A);
        }
        gui.fill(wx + 1, wy + titleH, wx + ww - 1, wy + titleH + 1, 0xFF9FB0C2);

        // Crisp 1px window border
        gui.renderOutline(wx, wy, ww, wh, COL_AQUA_BORDER);

        // Iconic Mac OS X 10.1 Red / Yellow / Green pixel traffic-light gel buttons
        if (showTrafficLights && titleH >= 10) {
            int ly = wy + 3;
            drawTrafficLight(gui, wx + 6, ly, 0xFFE54845, 0xFFFFB2AE, 0xFF9C2522);
            drawTrafficLight(gui, wx + 14, ly, 0xFFF2B632, 0xFFFFE59E, 0xFFA67312);
            drawTrafficLight(gui, wx + 22, ly, 0xFF4CC148, 0xFFA8F2A5, 0xFF237D20);
        }

        // Centered title text
        if (title != null && !title.getString().isEmpty()) {
            String text = font.plainSubstrByWidth(title.getString(), ww - 62);
            int tw = font.width(text);
            int tx = wx + (ww - tw) / 2;
            int ty = wy + Math.max(1, (titleH - 7) / 2);
            gui.drawString(font, text, tx, ty, COL_AQUA_INK, false);
        }
    }

    private static void drawTrafficLight(GuiGraphics gui, int x, int y, int main, int glint, int rim) {
        gui.fill(x + 1, y, x + 5, y + 6, rim);
        gui.fill(x, y + 1, x + 6, y + 5, rim);
        gui.fill(x + 1, y + 1, x + 5, y + 5, main);
        gui.fill(x + 2, y + 1, x + 4, y + 2, glint);
    }

    static void drawAquaSlot(GuiGraphics gui, int x, int y, boolean dockSlot) {
        int bg = dockSlot ? 0xFFF5FAFF : 0xFFE6EDF4;
        int dark = dockSlot ? 0xFF7D96B2 : 0xFF9AA9BA;
        gui.fill(x, y, x + 18, y + 18, bg);
        gui.fill(x, y, x + 17, y + 1, dark);
        gui.fill(x, y, x + 1, y + 17, dark);
        gui.fill(x + 1, y + 17, x + 18, y + 18, 0xFFFFFFFF);
        gui.fill(x + 17, y + 1, x + 18, y + 18, 0xFFFFFFFF);
    }

    static void drawAquaInsetCard(GuiGraphics gui, int x, int y, int w, int h, int bg) {
        gui.fill(x, y, x + w, y + h, bg);
        gui.renderOutline(x, y, w, h, 0xFF8FA2B8);
        gui.fill(x + 1, y + 1, x + w - 1, y + 2, 0x40FFFFFF);
    }

    static void drawAquaValueBox(GuiGraphics gui, int x, int y, int w, int h) {
        gui.fill(x, y, x + w, y + h, 0xFFFFFFFF);
        gui.renderOutline(x, y, w, h, 0xFF7C8FA4);
        gui.fill(x + 1, y + 1, x + w - 1, y + 2, 0xFFD9E3ED);
    }

    private static void drawSpeakerGrille(GuiGraphics gui, int x, int y, int w, int h) {
        gui.fill(x + 2, y, x + w - 2, y + h, COL_BONDI_DARK);
        gui.fill(x, y + 2, x + w, y + h - 2, COL_BONDI_DARK);
        gui.fill(x + 2, y + 1, x + w - 2, y + h - 1, COL_BONDI_RIB);
        // Pixel dot-matrix speaker perforations
        for (int py = y + 3; py < y + h - 3; py += 4) {
            for (int px = x + 4; px < x + w - 4; px += 4) {
                gui.fill(px, py, px + 2, py + 2, 0xFF0A3238);
                gui.fill(px + 1, py + 2, px + 2, py + 3, 0xFF2D8D94);
            }
        }
    }

    private static void drawPowerButton(GuiGraphics gui, int x, int y,
                                        boolean sadActive, OpticalTrayAnimator anim, boolean hasMedia) {
        long now = System.currentTimeMillis();
        int glow;
        if (sadActive || anim.isRejecting()) {
            glow = ((now / 120L) & 1L) == 0 ? 0xFFFF5252 : 0xFF8A1E1E;
        } else if (anim.isMoving()) {
            glow = ((now / 90L) & 1L) == 0 ? 0xFFFFB74D : 0xFF9A6618;
        } else if (hasMedia) {
            glow = 0xFF45E874;
        } else {
            glow = 0xFF7CE8A4;
        }
        // Circular translucent pixel power button (14x14)
        gui.fill(x + 3, y, x + 11, y + 14, COL_BONDI_OUTLINE);
        gui.fill(x, y + 3, x + 14, y + 11, COL_BONDI_OUTLINE);
        gui.fill(x + 1, y + 1, x + 13, y + 13, COL_BONDI_DARK);
        gui.fill(x + 3, y + 2, x + 11, y + 12, glow);
        gui.fill(x + 2, y + 3, x + 12, y + 11, glow);
        // Pixel gloss + tiny power icon
        gui.fill(x + 4, y + 3, x + 10, y + 4, 0xB0FFFFFF);
        gui.fill(x + 6, y + 4, x + 8, y + 7, 0xFF0F3B24);
        gui.fill(x + 5, y + 8, x + 9, y + 9, 0xFF0F3B24);
    }

    private static void drawOpticalDriveBay(GuiGraphics gui, int x, int y,
                                            OpticalTrayAnimator anim, boolean hasMedia,
                                            boolean sadActive, boolean trayHovered, boolean ejectBtnHovered) {
        int bx = x + TRAY_BAY_X;
        int by = y + TRAY_BAY_Y;

        // Recessed optical drive housing on Bondi Blue chin
        gui.fill(bx, by, bx + TRAY_BAY_W, by + TRAY_BAY_H, COL_BONDI_DARK);
        gui.renderOutline(bx, by, TRAY_BAY_W, TRAY_BAY_H, COL_BONDI_OUTLINE);
        gui.fill(bx + 1, by + 1, bx + TRAY_BAY_W - 1, by + 2, 0xFF09363B);
        gui.fill(bx + 1, by + TRAY_BAY_H - 1, bx + TRAY_BAY_W - 1, by + TRAY_BAY_H, COL_BONDI_BRIGHT);

        // Translucent front CD-ROM door bezel (shows dark bay opening when tray is open or moving)
        int doorX = bx + 12;
        int doorY = by + 4;
        int doorW = 116;
        int doorH = 22;

        boolean trayVisibleOpen = anim.isOpenOrOpening() || anim.isClosing();
        if (trayVisibleOpen) {
            // Deep dark interior cavity while tray is slid out
            gui.fill(doorX, doorY, doorX + doorW, doorY + doorH, 0xFF0D1418);
            gui.fill(doorX + 1, doorY + 1, doorX + doorW - 1, doorY + 4, 0xFF060A0C);
            gui.renderOutline(doorX, doorY, doorW, doorH, 0xFF1F666D);
        } else {
            // Closed translucent Bondi Blue CD-ROM tray faceplate with pixel specular bar
            gui.fill(doorX, doorY, doorX + doorW, doorY + doorH, trayHovered ? 0xFF289098 : 0xFF1F7C84);
            gui.fill(doorX + 1, doorY + 1, doorX + doorW - 1, doorY + 4, COL_BONDI_GLOSS);
            gui.fill(doorX + 1, doorY + doorH - 3, doorX + doorW - 1, doorY + doorH - 1, COL_BONDI_DARK);
            gui.renderOutline(doorX, doorY, doorW, doorH, COL_BONDI_OUTLINE);
            // Center translucent disc window around Slot 0 so inserted disk remains clearly visible
            int wx = x + TRAY_SLOT_X - 2;
            int wy = y + TRAY_SLOT_Y - 2;
            gui.fill(wx, wy, wx + 20, wy + 20, 0xFF12373C);
            int ringCol = sadActive ? 0xFFFF5252 : (hasMedia ? 0xFF55E080 : 0xFF4CAEB5);
            gui.renderOutline(wx, wy, 20, 20, ringCol);
        }

        // Left drive activity LED
        long now = System.currentTimeMillis();
        int ledCol = 0xFF163A3E;
        if (sadActive || anim.isRejecting()) {
            ledCol = ((now / 120L) & 1L) == 0 ? 0xFFFF4D4D : 0xFF661818;
        } else if (anim.isMoving()) {
            ledCol = ((now / 85L) & 1L) == 0 ? 0xFFFFC14D : 0xFF8C6214;
        } else if (hasMedia) {
            ledCol = 0xFF45E874;
        }
        gui.fill(bx + 4, by + 13, bx + 9, by + 17, COL_BONDI_OUTLINE);
        gui.fill(bx + 5, by + 14, bx + 8, by + 16, ledCol);

        // Right physical Open/Close Tray Eject Button (pixel "⏏" icon!)
        int ex = x + TRAY_OPEN_BTN_X;
        int ey = y + TRAY_OPEN_BTN_Y;
        int btnBg = ejectBtnHovered ? COL_BONDI_GLOSS : COL_BONDI_BRIGHT;
        gui.fill(ex, ey, ex + TRAY_OPEN_BTN_W, ey + TRAY_OPEN_BTN_H, btnBg);
        gui.renderOutline(ex, ey, TRAY_OPEN_BTN_W, TRAY_OPEN_BTN_H, COL_BONDI_OUTLINE);
        gui.fill(ex + 1, ey + 1, ex + TRAY_OPEN_BTN_W - 1, ey + 2, 0x90FFFFFF);
        // Pixel eject symbol (triangle + bar)
        int cx = ex + TRAY_OPEN_BTN_W / 2;
        gui.fill(cx - 1, ey + 2, cx + 1, ey + 3, COL_BONDI_OUTLINE);
        gui.fill(cx - 2, ey + 3, cx + 2, ey + 4, COL_BONDI_OUTLINE);
        gui.fill(cx - 3, ey + 4, cx + 3, ey + 5, COL_BONDI_OUTLINE);
        gui.fill(cx - 3, ey + 6, cx + 3, ey + 7, COL_BONDI_OUTLINE);
    }

    /**
     * Renders our original pixel-art mini iMac G3 status face inside the left CRT companion box
     * (Happy iMac, Idle Wait iMac, or Sad Mac with error code &amp; shake).
     */
    static void renderIMacStatusFace(GuiGraphics gui, Font font, int x, int y,
                                     FaceMood mood, String caption, String sadHexCode, long sadStartedMs) {
        int boxX = x + STATUS_BOX_X;
        int boxY = y + STATUS_BOX_Y;
        int centerX = boxX + STATUS_BOX_W / 2;

        int shakeX = 0;
        if (mood == FaceMood.SAD && sadStartedMs > 0L) {
            long elapsed = System.currentTimeMillis() - sadStartedMs;
            if (elapsed >= 0L && elapsed < 360L) {
                shakeX = ((elapsed / 45L) & 1L) == 0 ? -2 : 2;
            }
        }

        String[] bitmap;
        if (mood == FaceMood.SAD) {
            bitmap = IMAC_SAD_PIXELS;
        } else if (mood == FaceMood.HAPPY) {
            bitmap = IMAC_HAPPY_PIXELS;
        } else {
            bitmap = ((System.currentTimeMillis() / 650L) & 1L) == 0 ? IMAC_IDLE_PIXELS : IMAC_HAPPY_PIXELS;
        }

        int scale = 2;
        int artW = bitmap[0].length() * scale;
        int artX = centerX - artW / 2 + shakeX;
        int artY = boxY + 5;

        int crtBg = mood == FaceMood.SAD ? 0xFF22161A : 0xFFD9F0FF;
        for (int row = 0; row < bitmap.length; row++) {
            String line = bitmap[row];
            for (int col = 0; col < line.length(); col++) {
                char c = line.charAt(col);
                if (c == ' ') continue;
                int pxCol = switch (c) {
                    case 'B' -> COL_BONDI_BRIGHT;
                    case 'W' -> 0xFFF2F8FA;
                    case 'K' -> COL_AQUA_INK;
                    case 'G' -> 0xFF45E874;
                    case 'R' -> 0xFFFF5252;
                    case '.' -> crtBg;
                    default -> COL_AQUA_INK;
                };
                gui.fill(artX + col * scale, artY + row * scale,
                        artX + (col + 1) * scale, artY + (row + 1) * scale, pxCol);
            }
        }

        if (mood == FaceMood.SAD) {
            String code = (sadHexCode == null || sadHexCode.isBlank()) ? "0F0003" : sadHexCode;
            gui.drawString(font, code, centerX - font.width(code) / 2, boxY + 46, 0xFFFF7A7A, false);
            String cap = font.plainSubstrByWidth(caption == null ? "SAD MAC" : caption, STATUS_BOX_W - 6);
            gui.drawString(font, cap, centerX - font.width(cap) / 2, boxY + 57, 0xFFF5ECEC, false);
        } else {
            String cap = font.plainSubstrByWidth(caption == null ? "" : caption, STATUS_BOX_W - 6);
            int capCol = mood == FaceMood.HAPPY ? COL_AQUA_OK : COL_AQUA_MUTED;
            gui.drawString(font, cap, centerX - font.width(cap) / 2, boxY + 51, capCol, false);
        }
    }

    /** Non-blocking Aqua-styled Sad Mac alert banner inside the CRT screen. */
    static void renderSadMacBanner(GuiGraphics gui, Font font, int x, int y,
                                   Component message, String hexCode) {
        if (message == null || message.getString().isEmpty()) return;
        int bw = 252;
        int bh = 24;
        int bx = x + SCREEN_X + (SCREEN_W - bw) / 2;
        int by = y + SCREEN_Y + MENUBAR_H + 5;

        gui.fill(bx + 2, by + 2, bx + bw + 2, by + bh + 2, 0x88081422);
        gui.fill(bx, by, bx + bw, by + bh, 0xFF1A1418);
        gui.renderOutline(bx, by, bw, bh, 0xFFFF5E62);
        gui.fill(bx + 1, by + 1, bx + bw - 1, by + 3, 0x45FF8A8A);

        // Mini pixel Sad Mac glyph
        int mx = bx + 7;
        int my = by + 7;
        gui.fill(mx, my, mx + 9, my + 10, COL_BONDI_BRIGHT);
        gui.fill(mx + 1, my + 1, mx + 8, my + 6, 0xFF1A1418);
        gui.fill(mx + 2, my + 2, mx + 3, my + 3, 0xFFFF5E62);
        gui.fill(mx + 6, my + 2, mx + 7, my + 3, 0xFFFF5E62);
        gui.fill(mx + 3, my + 4, mx + 6, my + 5, 0xFFFFFFFF);
        gui.fill(mx + 2, my + 5, mx + 3, my + 6, 0xFFFFFFFF);
        gui.fill(mx + 6, my + 5, mx + 7, my + 6, 0xFFFFFFFF);

        String titleLine = "SAD MAC [" + (hexCode == null ? "0F0003" : hexCode) + "]  " + message.getString();
        String trimmed = font.plainSubstrByWidth(titleLine, bw - 26);
        gui.drawString(font, trimmed, bx + 20, by + 8, 0xFFFFFFFF, false);
    }

    /**
     * Renders the pixel-art tray-loading optical drive sled sliding OUT (open) and IN (close),
     * clipped cleanly below the top optical bay opening so it physically emerges from inside the iMac G3.
     */
    static void renderOpticalTrayOverlay(GuiGraphics gui, int x, int y, OpticalTrayAnimator anim, boolean hasMedia) {
        float ext = anim.extension(); // 0.0 = fully closed, 1.0 = fully open
        if (ext <= 0.01f && !anim.isRejecting()) return;

        int bayTopY = y + TRAY_BAY_Y + 4;
        int trayW = 114;
        int trayH = 26;
        int trayX = x + TRAY_BAY_X + 13;

        int rattleX = 0;
        if (anim.isRejecting()) {
            rattleX = ((int) (anim.animProgress() * 16.0f) & 1) == 0 ? -2 : 2;
        }

        // Slide smoothly from hidden inside bay (-trayH) to open tray presentation (+18px below bay top)
        float slideY = -trayH + ext * (trayH + 16.0f);
        int drawX = trayX + rattleX;
        int drawY = Math.round(bayTopY + slideY);

        int screenW = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int screenH = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        gui.enableScissor(0, bayTopY, screenW, screenH);
        try {
            drawPixelOpticalTray(gui, drawX, drawY, trayW, trayH, anim.showDiscOnTray(hasMedia), anim.isRejecting());
        } finally {
            gui.disableScissor();
        }
    }

    private static void drawPixelOpticalTray(GuiGraphics gui, int x, int y, int w, int h,
                                             boolean showDisc, boolean rejected) {
        // Dark matte optical tray sled body (pixel-art stepped shading)
        gui.fill(x + 2, y, x + w - 2, y + h - 5, 0xFF2B323A);
        gui.fill(x + 4, y + 1, x + w - 4, y + h - 6, 0xFF39424D);
        // Side guide rails
        gui.fill(x, y, x + 3, y + h - 4, 0xFF1B2026);
        gui.fill(x + w - 3, y, x + w, y + h - 4, 0xFF1B2026);
        gui.fill(x + 3, y + 1, x + 4, y + h - 6, 0xFF566373);
        gui.fill(x + w - 4, y + 1, x + w - 3, y + h - 6, 0xFF232930);

        // Recessed circular CD spindle well (pixel oval in perspective)
        int cx = x + w / 2;
        int cy = y + (h - 6) / 2;
        gui.fill(cx - 26, cy - 6, cx + 26, cy + 6, 0xFF1E242B);
        gui.fill(cx - 22, cy - 8, cx + 22, cy + 8, 0xFF1E242B);
        gui.fill(cx - 20, cy - 7, cx + 20, cy + 7, 0xFF252C34);

        if (showDisc) {
            // Gleaming pixel-art iridescent CD/media disc seated in the optical tray!
            int discBase = rejected ? 0xFFD9534F : 0xFFDDE6EE;
            int sheenA = rejected ? 0xFFFF8A80 : 0xFF7BE8FF;
            int sheenB = rejected ? 0xFFFFCDD2 : 0xFFF3A6FF;
            int sheenC = rejected ? 0xFFEF9A9A : 0xFFFFF2A6;

            gui.fill(cx - 24, cy - 5, cx + 24, cy + 5, discBase);
            gui.fill(cx - 20, cy - 7, cx + 20, cy + 7, discBase);
            gui.fill(cx - 14, cy - 8, cx + 14, cy + 8, discBase);

            // Animated pixel rainbow optical sheen rotating subtly across the disc
            int phase = (int) ((System.currentTimeMillis() / 110L) % 6L);
            int sOff = (phase - 3) * 3;
            gui.fill(cx - 16 + sOff, cy - 5, cx - 10 + sOff, cy + 5, sheenA);
            gui.fill(cx - 10 + sOff, cy - 5, cx - 6 + sOff, cy + 5, sheenB);
            gui.fill(cx + 8 - sOff, cy - 5, cx + 14 - sOff, cy + 5, sheenC);

            // Inner transparent hub ring
            gui.fill(cx - 7, cy - 2, cx + 7, cy + 2, 0xFFA5B4C2);
            gui.fill(cx - 5, cy - 3, cx + 5, cy + 3, 0xFFA5B4C2);
        }

        // Center clamping spindle hub
        gui.fill(cx - 4, cy - 2, cx + 4, cy + 2, 0xFF15191E);
        gui.fill(cx - 2, cy - 1, cx + 2, cy + 1, 0xFF6B7888);

        // Front translucent Bondi Blue bezel lip attached to the moving tray
        int lipY = y + h - 6;
        gui.fill(x - 1, lipY, x + w + 1, lipY + 6, COL_BONDI_MID);
        gui.fill(x, lipY, x + w, lipY + 2, COL_BONDI_GLOSS);
        gui.fill(x, lipY + 4, x + w, lipY + 6, COL_BONDI_DARK);
        gui.renderOutline(x - 1, lipY, w + 2, 6, COL_BONDI_OUTLINE);
    }

    static void playTrayOpenSound() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.PISTON_EXTEND, 1.55f, 0.28f));
        }
    }

    static void playTrayCloseSound() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.PISTON_CONTRACT, 1.45f, 0.30f));
        }
    }

    static void playSadMacBeep() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BIT.value(), 0.52f, 0.55f));
        }
    }

    /**
     * Stateful animator for the iMac G3 tray-loading optical drive (OPEN / OPENING / CLOSED / CLOSING / REJECTING)
     * plus Sad Mac alert timer.
     */
    static final class OpticalTrayAnimator {
        private static final long OPEN_MS = 460L;
        private static final long CLOSE_MS = 480L;
        private static final long REJECT_MS = 420L;
        private static final long SAD_DURATION_MS = 3800L;

        private enum State { CLOSED, OPENING, OPEN, CLOSING, REJECTING }

        private boolean initialized;
        private boolean hadMedia;
        private State state = State.CLOSED;
        private long animStartMs;
        private long animDurationMs;
        private boolean discPresentDuringAnim;

        private long sadStartMs;
        private long sadUntilMs;
        private String sadHexCode = "0F0003";
        private Component sadMessage = Component.empty();

        void observe(ItemStack currentMedia) {
            boolean hasNow = currentMedia != null && !currentMedia.isEmpty();
            if (!initialized) {
                initialized = true;
                hadMedia = hasNow;
                if (hasNow) {
                    state = State.CLOSED;
                    discPresentDuringAnim = true;
                } else {
                    // Empty bench opens the tray smoothly on open so the disc tray invites insertion
                    startOpen(false, false);
                }
                return;
            }
            if (!hadMedia && hasNow) {
                // Disk placed -> pull tray smoothly CLOSED into the iMac G3!
                startClose(true);
                clearSadMac();
            } else if (hadMedia && !hasNow) {
                // Disk packed & ejected -> slide tray OPEN presenting the ejected disc!
                startOpen(true, true);
            }
            hadMedia = hasNow;
        }

        void toggleManualTray(boolean hasMedia) {
            updateState();
            if (state == State.OPEN || state == State.OPENING) {
                startClose(hasMedia);
            } else {
                startOpen(hasMedia, true);
            }
        }

        void startOpen(boolean showDisc, boolean withSound) {
            this.state = State.OPENING;
            this.animStartMs = System.currentTimeMillis();
            this.animDurationMs = OPEN_MS;
            this.discPresentDuringAnim = showDisc;
            if (withSound) playTrayOpenSound();
        }

        void startClose(boolean showDisc) {
            this.state = State.CLOSING;
            this.animStartMs = System.currentTimeMillis();
            this.animDurationMs = CLOSE_MS;
            this.discPresentDuringAnim = showDisc;
            playTrayCloseSound();
        }

        void triggerUnsupportedReject(Component message, String hexCode) {
            long now = System.currentTimeMillis();
            this.state = State.REJECTING;
            this.animStartMs = now;
            this.animDurationMs = REJECT_MS;
            this.discPresentDuringAnim = true;
            this.sadStartMs = now;
            this.sadUntilMs = now + SAD_DURATION_MS;
            this.sadHexCode = hexCode == null ? "0F0003" : hexCode;
            this.sadMessage = message == null ? Component.empty() : message;
            playSadMacBeep();
        }

        void triggerErrorSadMac(Component message, String hexCode) {
            long now = System.currentTimeMillis();
            this.sadStartMs = now;
            this.sadUntilMs = now + SAD_DURATION_MS;
            this.sadHexCode = hexCode == null ? "0F0001" : hexCode;
            this.sadMessage = message == null ? Component.empty() : message;
        }

        void clearSadMac() {
            this.sadUntilMs = 0L;
            this.sadMessage = Component.empty();
        }

        private void updateState() {
            long elapsed = System.currentTimeMillis() - animStartMs;
            if (state == State.OPENING && elapsed >= animDurationMs) {
                state = State.OPEN;
                discPresentDuringAnim = false;
            } else if (state == State.CLOSING && elapsed >= animDurationMs) {
                state = State.CLOSED;
            } else if (state == State.REJECTING && elapsed >= animDurationMs) {
                state = hadMedia ? State.CLOSED : State.OPEN;
                discPresentDuringAnim = false;
            }
        }

        float animProgress() {
            if (animDurationMs <= 0L) return 1.0f;
            float p = (float) (System.currentTimeMillis() - animStartMs) / (float) animDurationMs;
            return Math.max(0.0f, Math.min(1.0f, p));
        }

        /** Normalized tray extension: {@code 0.0} = closed, {@code 1.0} = fully open. */
        float extension() {
            updateState();
            return switch (state) {
                case CLOSED -> 0.0f;
                case OPEN -> 1.0f;
                case OPENING -> {
                    float t = animProgress();
                    float inv = 1.0f - t;
                    yield 1.0f - inv * inv * inv; // cubic ease-out
                }
                case CLOSING -> {
                    float t = animProgress();
                    // Brief latch settle before sliding smoothly back into the iMac G3
                    float moveT = Math.max(0.0f, (t - 0.12f) / 0.88f);
                    float smooth = moveT * moveT * (3.0f - 2.0f * moveT);
                    yield 1.0f - smooth;
                }
                case REJECTING -> {
                    float t = animProgress();
                    yield 0.72f + (float) Math.sin(t * Math.PI) * 0.28f;
                }
            };
        }

        boolean showDiscOnTray(boolean hasMediaNow) {
            updateState();
            if (state == State.CLOSING || state == State.OPENING || state == State.REJECTING) {
                return discPresentDuringAnim || hasMediaNow;
            }
            return hasMediaNow;
        }

        boolean isOpenOrOpening() {
            updateState();
            return state == State.OPEN || state == State.OPENING || state == State.REJECTING;
        }

        boolean isOpening() {
            updateState();
            return state == State.OPENING;
        }

        boolean isClosing() {
            updateState();
            return state == State.CLOSING;
        }

        boolean isRejecting() {
            updateState();
            return state == State.REJECTING;
        }

        boolean isMoving() {
            updateState();
            return state == State.OPENING || state == State.CLOSING;
        }

        boolean isSadActive() {
            return System.currentTimeMillis() < sadUntilMs;
        }

        long sadStartMs() { return sadStartMs; }
        String sadHexCode() { return sadHexCode; }
        Component sadMessage() { return sadMessage; }
    }

    /** Pixel-art Mac OS X 10.1 Puma Aqua Gel Pill button (pulsing blue default or pearl standard). */
    static final class AquaButton extends Button {
        private final boolean aquaDefault;

        AquaButton(int x, int y, int width, int height, Component message, OnPress onPress, boolean aquaDefault) {
            super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
            this.aquaDefault = aquaDefault;
        }

        @Override
        protected void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
            int bx = getX();
            int by = getY();
            int bw = getWidth();
            int bh = getHeight();

            boolean active = isActive();
            boolean hovered = active && isHoveredOrFocused();
            boolean useBlueGel = active && (aquaDefault || hovered);

            int border;
            int topGloss;
            int midBody;
            int bottomGlow;
            int textCol;

            if (!active) {
                border = 0xFFA2B0BE;
                topGloss = 0xFFF2F6FA;
                midBody = 0xFFE3EBF2;
                bottomGlow = 0xFFEDF2F7;
                textCol = 0xFF8B99A8;
            } else if (useBlueGel) {
                // Iconic subtle Mac OS X 10.1 Puma Aqua blue gel pulse on default button
                boolean pulseBright = aquaDefault && !hovered && ((System.currentTimeMillis() / 520L) & 1L) == 0;
                border = hovered ? 0xFF124694 : 0xFF1D5BB0;
                topGloss = hovered ? 0xFFB0DBFF : (pulseBright ? 0xFFA8D6FF : 0xFF91C8FF);
                midBody = hovered ? 0xFF287DE3 : (pulseBright ? 0xFF3E94F2 : 0xFF2D82E5);
                bottomGlow = hovered ? 0xFF7EC8FF : 0xFF72C0FF;
                textCol = 0xFFFFFFFF;
            } else {
                // Pearl white/graphite Aqua gel button
                border = 0xFF6E8094;
                topGloss = 0xFFFFFFFF;
                midBody = 0xFFE5EDF5;
                bottomGlow = 0xFFF7FBFF;
                textCol = COL_AQUA_INK;
            }

            // Pill-shaped pixel button body (1px chamfered corners)
            int halfH = Math.max(2, bh / 2);
            gui.fill(bx + 1, by + 1, bx + bw - 1, by + halfH, topGloss);
            gui.fill(bx + 1, by + halfH, bx + bw - 1, by + bh - 2, midBody);
            gui.fill(bx + 2, by + bh - 2, bx + bw - 2, by + bh - 1, bottomGlow);
            // Crisp specular top highlight pixel line
            if (active && bw > 6) {
                gui.fill(bx + 3, by + 1, bx + bw - 3, by + 2, useBlueGel ? 0xC8FFFFFF : 0xFFFFFFFF);
            }

            // Crisp rounded pixel outline
            gui.fill(bx + 2, by, bx + bw - 2, by + 1, border);
            gui.fill(bx + 2, by + bh - 1, bx + bw - 2, by + bh, border);
            gui.fill(bx, by + 2, bx + 1, by + bh - 2, border);
            gui.fill(bx + bw - 1, by + 2, bx + bw, by + bh - 2, border);
            gui.fill(bx + 1, by + 1, bx + 2, by + 2, border);
            gui.fill(bx + bw - 2, by + 1, bx + bw - 1, by + 2, border);
            gui.fill(bx + 1, by + bh - 2, bx + 2, by + bh - 1, border);
            gui.fill(bx + bw - 2, by + bh - 2, bx + bw - 1, by + bh - 1, border);

            Font font = Minecraft.getInstance().font;
            String label = font.plainSubstrByWidth(getMessage().getString(), Math.max(4, bw - 6));
            int tx = bx + (bw - font.width(label)) / 2;
            int ty = by + (bh - 7) / 2;
            gui.drawString(font, label, tx, ty, textCol, false);
        }
    }
}
