package willow.train.hexie.mc.neoforge1211.builder;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.builder.carrier.StorageMediaRef;

/**
 * Shared Macintosh 128K / Mac OS System 7.6 classic UI toolkit for the Blueprint Table and
 * Carriage Assembly Bench:
 * <ul>
 *   <li>Warm putty-beige Macintosh 128K chassis with recessed CRT bezel and lower 3.5&quot; drive chin;</li>
 *   <li>System 7.6 menu bar, dithered platinum desktop, pinstripe windows, rounded classic buttons;</li>
 *   <li>Original procedural 1-bit pixel art Happy Mac, Idle Wait Mac, and Sad Mac (with hex code &amp; shake);</li>
 *   <li>Scissor-clipped 3.5&quot; floppy / hard-drive insert (&quot;吸入&quot;), eject (&quot;弹出&quot;), and reject animations.</li>
 * </ul>
 */
final class MacClassicUi {
    // Shared Macintosh 128K GUI footprint (fits 1080p at GUI Scale 3 and 4)
    static final int GUI_WIDTH = 348;
    static final int GUI_HEIGHT = 264;

    // Upper recessed CRT screen interior
    static final int SCREEN_X = 16;
    static final int SCREEN_Y = 14;
    static final int SCREEN_W = 316;
    static final int SCREEN_H = 196;

    // System 7.6 Menu Bar (top of CRT screen)
    static final int MENUBAR_H = 12;

    // Upper application window inside CRT screen
    static final int APP_WIN_X = 20;
    static final int APP_WIN_Y = 29;
    static final int APP_WIN_W = 308;
    static final int APP_WIN_H = 92;

    // Lower Finder / Inventory window inside CRT screen
    static final int INV_WIN_X = 20;
    static final int INV_WIN_Y = 123;
    static final int INV_WIN_W = 308;
    static final int INV_WIN_H = 85;

    // Player inventory grid centered inside the CRT Finder window
    static final int INV_START_X = 93;
    static final int INV_START_Y = 134;
    static final int HOTBAR_OFFSET_Y = 56;

    // Status companion (Happy / Idle / Sad Mac) on left of inventory inside CRT
    static final int STATUS_BOX_X = 24;
    static final int STATUS_BOX_Y = 134;
    static final int STATUS_BOX_W = 65;
    static final int STATUS_BOX_H = 71;

    // Media readout box on right of inventory inside CRT
    static final int INFO_BOX_X = 259;
    static final int INFO_BOX_Y = 134;
    static final int INFO_BOX_W = 65;
    static final int INFO_BOX_H = 71;

    // Lower front chin 3.5" Floppy Drive Bay (classic Macintosh 128K front-right drive)
    static final int DRIVE_BAY_X = 168;
    static final int DRIVE_BAY_Y = 219;
    static final int DRIVE_BAY_W = 162;
    static final int DRIVE_BAY_H = 32;

    static final int DRIVE_SLIT_X = 192;
    static final int DRIVE_SLIT_Y = 233;
    static final int DRIVE_SLIT_W = 120;
    static final int DRIVE_SLIT_H = 4;

    static final int EJECT_PIN_X = 316;
    static final int EJECT_PIN_Y = 231;
    static final int EJECT_PIN_W = 8;
    static final int EJECT_PIN_H = 8;

    // Slot 0 centered inside the drive bay thumb-notch cutout
    static final int DRIVE_SLOT_X = 245;
    static final int DRIVE_SLOT_Y = 227;

    // Authentic Macintosh 128K & System 7.6 palette
    static final int COL_CASE_BODY = 0xFFDAD5C7;
    static final int COL_CASE_LIGHT = 0xFFEEEADF;
    static final int COL_CASE_MID = 0xFFCBC6B8;
    static final int COL_CASE_SHADOW = 0xFF9C978A;
    static final int COL_CASE_FOOT = 0xFFB8B3A5;
    static final int COL_OUTLINE = 0xFF1E1D1A;
    static final int COL_BEZEL_OUTER = 0xFF8C887C;
    static final int COL_BEZEL_MID = 0xFF56544D;
    static final int COL_BEZEL_DARK = 0xFF282724;

    static final int COL_DESKTOP_A = 0xFFCACAC6;
    static final int COL_DESKTOP_B = 0xFFBEBEBA;
    static final int COL_WINDOW_BG = 0xFFF7F7F4;
    static final int COL_INK = 0xFF141414;
    static final int COL_MUTED_INK = 0xFF5A5A56;
    static final int COL_SLOT_BG = 0xFFE6E6E2;
    static final int COL_SLOT_DARK = 0xFF8E8E8A;
    static final int COL_SLOT_LIGHT = 0xFFFFFFFF;
    static final int COL_ALERT_RED = 0xFFC62828;
    static final int COL_OK_GREEN = 0xFF1E7E34;

    // Original procedural 1-bit pixel art bitmaps (18x18, 10px inner CRT) for Macintosh status face
    private static final String[] HAPPY_MAC_PIXELS = {
            "  ##############  ",
            " #..............# ",
            " #.############.# ",
            " #.#..........#.# ",
            " #.#..#....#..#.# ",
            " #.#..#..#.#..#.# ",
            " #.#....##....#.# ",
            " #.#..........#.# ",
            " #.#..#....#..#.# ",
            " #.#...####...#.# ",
            " #.#..........#.# ",
            " #.############.# ",
            " #..............# ",
            " #.##......####.# ",
            " #..............# ",
            " ################ ",
            "  #............#  ",
            "  ##############  "
    };

    private static final String[] IDLE_MAC_PIXELS = {
            "  ##############  ",
            " #..............# ",
            " #.############.# ",
            " #.#..........#.# ",
            " #.#...####...#.# ",
            " #.#..#....#..#.# ",
            " #.#......#...#.# ",
            " #.#.....#....#.# ",
            " #.#..........#.# ",
            " #.#.....#....#.# ",
            " #.#..........#.# ",
            " #.############.# ",
            " #..............# ",
            " #.##......####.# ",
            " #..............# ",
            " ################ ",
            "  #............#  ",
            "  ##############  "
    };

    private static final String[] SAD_MAC_PIXELS = {
            "  ##############  ",
            " #..............# ",
            " #.############.# ",
            " #.#..........#.# ",
            " #.#.#.#..#.#.#.# ",
            " #.#..#....#..#.# ",
            " #.#.#.#..#.#.#.# ",
            " #.#..........#.# ",
            " #.#...####...#.# ",
            " #.#..#....#..#.# ",
            " #.#..........#.# ",
            " #.############.# ",
            " #..............# ",
            " #.##......####.# ",
            " #..............# ",
            " ################ ",
            "  #............#  ",
            "  ##############  "
    };

    // Classic 6-stripe retro badge colors
    private static final int[] RAINBOW_STRIPES = {
            0xFF61BB46, 0xFFFDB827, 0xFFF5821F, 0xFFE03A3E, 0xFF963D97, 0xFF009DDC
    };

    enum FaceMood {
        IDLE,
        HAPPY,
        SAD
    }

    private MacClassicUi() {}

    static boolean isInDriveBay(double relX, double relY) {
        return relX >= DRIVE_BAY_X && relX < DRIVE_BAY_X + DRIVE_BAY_W
                && relY >= DRIVE_BAY_Y && relY < DRIVE_BAY_Y + DRIVE_BAY_H;
    }

    static boolean isInEjectPinhole(double relX, double relY) {
        return relX >= EJECT_PIN_X && relX < EJECT_PIN_X + EJECT_PIN_W
                && relY >= EJECT_PIN_Y && relY < EJECT_PIN_Y + EJECT_PIN_H;
    }

    static void renderChassisAndDesktop(GuiGraphics gui, Font font, int x, int y,
                                        Component appMenuTitle, String rightMenuStatus,
                                        Component appWindowTitle, Component invWindowTitle,
                                        boolean sadActive, FloppyDriveAnimator driveAnim,
                                        boolean hasMedia, boolean driveHovered, boolean ejectHovered) {
        // 1. Macintosh 128K plinth/foot at very bottom
        gui.fill(x + 6, y + GUI_HEIGHT - 8, x + GUI_WIDTH - 6, y + GUI_HEIGHT, COL_CASE_FOOT);
        gui.renderOutline(x + 5, y + GUI_HEIGHT - 9, GUI_WIDTH - 10, 9, COL_OUTLINE);

        // 2. Main Macintosh 128K warm putty-beige casing
        int bodyH = GUI_HEIGHT - 8;
        gui.fill(x + 1, y + 1, x + GUI_WIDTH - 1, y + bodyH - 1, COL_CASE_BODY);
        // Chamfered 1px outer frame
        gui.fill(x + 2, y, x + GUI_WIDTH - 2, y + 1, COL_OUTLINE);
        gui.fill(x + 2, y + bodyH - 1, x + GUI_WIDTH - 2, y + bodyH, COL_OUTLINE);
        gui.fill(x, y + 2, x + 1, y + bodyH - 2, COL_OUTLINE);
        gui.fill(x + GUI_WIDTH - 1, y + 2, x + GUI_WIDTH, y + bodyH - 2, COL_OUTLINE);
        gui.fill(x + 1, y + 1, x + 2, y + 2, COL_OUTLINE);
        gui.fill(x + GUI_WIDTH - 2, y + 1, x + GUI_WIDTH - 1, y + 2, COL_OUTLINE);
        gui.fill(x + 1, y + bodyH - 2, x + 2, y + bodyH - 1, COL_OUTLINE);
        gui.fill(x + GUI_WIDTH - 2, y + bodyH - 2, x + GUI_WIDTH - 1, y + bodyH - 1, COL_OUTLINE);

        // 3D casing bevels
        gui.fill(x + 2, y + 1, x + GUI_WIDTH - 2, y + 3, COL_CASE_LIGHT);
        gui.fill(x + 1, y + 2, x + 3, y + bodyH - 2, COL_CASE_LIGHT);
        gui.fill(x + 2, y + bodyH - 3, x + GUI_WIDTH - 2, y + bodyH - 1, COL_CASE_SHADOW);
        gui.fill(x + GUI_WIDTH - 3, y + 2, x + GUI_WIDTH - 1, y + bodyH - 2, COL_CASE_SHADOW);

        // 3. Recessed CRT monitor bezel
        int bx = x + SCREEN_X - 5;
        int by = y + SCREEN_Y - 5;
        int bw = SCREEN_W + 10;
        int bh = SCREEN_H + 10;
        gui.fill(bx, by, bx + bw, by + bh, COL_BEZEL_OUTER);
        gui.fill(bx + 1, by + 1, bx + bw - 1, by + bh - 1, COL_CASE_MID);
        gui.fill(bx + 2, by + 2, bx + bw - 2, by + bh - 2, COL_BEZEL_MID);
        gui.fill(bx + 3, by + 3, bx + bw - 3, by + bh - 3, COL_BEZEL_DARK);
        gui.fill(bx + 4, by + 4, bx + bw - 4, by + bh - 4, COL_OUTLINE);
        // Subtle lower-right monitor recess light reflection
        gui.fill(bx + 1, by + bh - 1, bx + bw, by + bh, COL_CASE_LIGHT);
        gui.fill(bx + bw - 1, by + 1, bx + bw, by + bh, COL_CASE_LIGHT);

        // 4. CRT Screen interior
        int sx = x + SCREEN_X;
        int sy = y + SCREEN_Y;
        // System 7.6 Menu Bar
        gui.fill(sx, sy, sx + SCREEN_W, sy + MENUBAR_H, 0xFFFFFFFF);
        gui.fill(sx, sy + MENUBAR_H, sx + SCREEN_W, sy + MENUBAR_H + 1, COL_INK);
        // Tiny CRT corner rounding pixels
        gui.fill(sx, sy, sx + 1, sy + 1, COL_OUTLINE);
        gui.fill(sx + SCREEN_W - 1, sy, sx + SCREEN_W, sy + 1, COL_OUTLINE);

        // Rainbow mini-emblem in menu bar
        for (int i = 0; i < 6; i++) {
            gui.fill(sx + 5, sy + 2 + i, sx + 11, sy + 3 + i, RAINBOW_STRIPES[i]);
        }
        gui.drawString(font, appMenuTitle, sx + 16, sy + 2, COL_INK, false);
        int menuNextX = sx + 22 + font.width(appMenuTitle);
        if (menuNextX + 76 < sx + SCREEN_W - 74) {
            gui.drawString(font, "File  Edit  Disk", menuNextX, sy + 2, COL_MUTED_INK, false);
        }
        if (rightMenuStatus != null && !rightMenuStatus.isEmpty()) {
            int statusCol = sadActive ? COL_ALERT_RED : COL_INK;
            gui.drawString(font, rightMenuStatus, sx + SCREEN_W - font.width(rightMenuStatus) - 5, sy + 2, statusCol, false);
        }

        // System 7.6 subtle dithered platinum desktop
        int dy0 = sy + MENUBAR_H + 1;
        int dy1 = sy + SCREEN_H;
        gui.fill(sx, dy0, sx + SCREEN_W, dy1, COL_DESKTOP_A);
        for (int py = dy0; py < dy1; py += 2) {
            gui.fill(sx, py, sx + SCREEN_W, py + 1, COL_DESKTOP_B);
        }

        // 5. Upper App Window (System 7.6 classic pinstripe frame)
        drawClassicWindow(gui, font, x + APP_WIN_X, y + APP_WIN_Y, APP_WIN_W, APP_WIN_H, 11, appWindowTitle, true);

        // 6. Lower Inventory Finder Window inside CRT
        drawClassicWindow(gui, font, x + INV_WIN_X, y + INV_WIN_Y, INV_WIN_W, INV_WIN_H, 9, invWindowTitle, false);

        // Player Inventory slot grid inside CRT Finder window
        int ix = x + INV_START_X - 1;
        int iy = y + INV_START_Y - 1;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                drawClassicSlot(gui, ix + col * 18, iy + row * 18);
            }
        }
        for (int col = 0; col < 9; col++) {
            drawClassicSlot(gui, ix + col * 18, iy + HOTBAR_OFFSET_Y);
        }

        // Left & Right companion sub-panels inside Finder window
        drawInsetPanel(gui, x + STATUS_BOX_X, y + STATUS_BOX_Y, STATUS_BOX_W, STATUS_BOX_H,
                sadActive ? 0xFF1A1616 : 0xFFFFFFFF);
        drawInsetPanel(gui, x + INFO_BOX_X, y + INFO_BOX_Y, INFO_BOX_W, INFO_BOX_H, 0xFFF2F2EE);

        // 7. Lower Macintosh 128K Chin: Left Rainbow Badge + Nameplate
        int badgeX = x + 20;
        int badgeY = y + 226;
        gui.fill(badgeX - 1, badgeY - 1, badgeX + 17, badgeY + 17, COL_CASE_SHADOW);
        gui.fill(badgeX, badgeY, badgeX + 16, badgeY + 16, COL_CASE_LIGHT);
        gui.fill(badgeX + 1, badgeY + 1, badgeX + 15, badgeY + 15, COL_CASE_BODY);
        for (int i = 0; i < 6; i++) {
            gui.fill(badgeX + 3, badgeY + 2 + i * 2, badgeX + 13, badgeY + 4 + i * 2, RAINBOW_STRIPES[i]);
        }
        gui.drawString(font, "CRH 128K", x + 42, y + 226, 0xFF4A473F, false);
        gui.drawString(font, "System 7.6", x + 42, y + 236, 0xFF757166, false);

        // 8. Lower Right: Interactive 3.5" Sony Floppy Drive Bay
        drawFloppyDriveBay(gui, x, y, driveAnim, hasMedia, sadActive, driveHovered, ejectHovered);
    }

    static void drawClassicWindow(GuiGraphics gui, Font font, int wx, int wy, int ww, int wh,
                                  int titleH, Component title, boolean showCloseBox) {
        // 1px drop shadow
        gui.fill(wx + 2, wy + 2, wx + ww + 1, wy + wh + 1, 0x70141414);
        // Body + crisp 1px black border
        gui.fill(wx, wy, wx + ww, wy + wh, COL_WINDOW_BG);
        gui.renderOutline(wx, wy, ww, wh, COL_INK);
        // Title bar separator
        gui.fill(wx + 1, wy + titleH, wx + ww - 1, wy + titleH + 1, COL_INK);

        // Classic System 7.6 horizontal pinstripes
        int stripeStart = wy + 2;
        int stripeEnd = wy + titleH - 1;
        for (int py = stripeStart; py < stripeEnd; py += 2) {
            gui.fill(wx + 3, py, wx + ww - 3, py + 1, COL_INK);
        }

        // Classic close box on left of title bar
        if (showCloseBox && titleH >= 10) {
            int cb = wy + 2;
            gui.fill(wx + 6, cb, wx + 15, cb + 7, COL_WINDOW_BG);
            gui.renderOutline(wx + 7, cb, 7, 7, COL_INK);
        }

        // Centered title text with clean white knockout behind it
        if (title != null && !title.getString().isEmpty()) {
            String text = font.plainSubstrByWidth(title.getString(), ww - 44);
            int tw = font.width(text);
            int tx = wx + (ww - tw) / 2;
            gui.fill(tx - 4, wy + 1, tx + tw + 4, wy + titleH, COL_WINDOW_BG);
            int ty = wy + Math.max(1, (titleH - 7) / 2);
            gui.drawString(font, text, tx, ty, COL_INK, false);
        }
    }

    static void drawClassicSlot(GuiGraphics gui, int x, int y) {
        gui.fill(x, y, x + 18, y + 18, COL_SLOT_BG);
        gui.fill(x, y, x + 17, y + 1, COL_SLOT_DARK);
        gui.fill(x, y, x + 1, y + 17, COL_SLOT_DARK);
        gui.fill(x + 1, y + 17, x + 18, y + 18, COL_SLOT_LIGHT);
        gui.fill(x + 17, y + 1, x + 18, y + 18, COL_SLOT_LIGHT);
    }

    static void drawInsetPanel(GuiGraphics gui, int x, int y, int w, int h, int bgColor) {
        gui.fill(x, y, x + w, y + h, bgColor);
        gui.renderOutline(x, y, w, h, COL_INK);
    }

    static void drawValueBox(GuiGraphics gui, int x, int y, int w, int h) {
        gui.fill(x, y, x + w, y + h, 0xFFFFFFFF);
        gui.renderOutline(x, y, w, h, COL_INK);
        gui.fill(x + 1, y + 1, x + w - 1, y + 2, 0xFFDADAD6);
    }

    private static void drawFloppyDriveBay(GuiGraphics gui, int x, int y,
                                           FloppyDriveAnimator anim, boolean hasMedia,
                                           boolean sadActive, boolean driveHovered, boolean ejectHovered) {
        int bx = x + DRIVE_BAY_X;
        int by = y + DRIVE_BAY_Y;

        // Recessed faceplate
        gui.fill(bx, by, bx + DRIVE_BAY_W, by + DRIVE_BAY_H, COL_CASE_MID);
        gui.fill(bx, by, bx + DRIVE_BAY_W, by + 1, COL_CASE_SHADOW);
        gui.fill(bx, by, bx + 1, by + DRIVE_BAY_H, COL_CASE_SHADOW);
        gui.fill(bx, by + DRIVE_BAY_H - 1, bx + DRIVE_BAY_W, by + DRIVE_BAY_H, COL_CASE_LIGHT);
        gui.fill(bx + DRIVE_BAY_W - 1, by, bx + DRIVE_BAY_W, by + DRIVE_BAY_H, COL_CASE_LIGHT);
        if (driveHovered) {
            gui.renderOutline(bx + 1, by + 1, DRIVE_BAY_W - 2, DRIVE_BAY_H - 2, 0xFF52504A);
        }

        // Drive Activity LED
        int ledX = bx + 8;
        int ledY = by + 14;
        long now = System.currentTimeMillis();
        int ledCol = 0xFF3E403A;
        if (sadActive || anim.isRejecting()) {
            ledCol = ((now / 120L) & 1L) == 0 ? 0xFFE53935 : 0xFF6B1A1A;
        } else if (anim.isInserting()) {
            ledCol = ((now / 80L) & 1L) == 0 ? 0xFF43E86B : 0xFF1F7A35;
        } else if (anim.isEjecting()) {
            ledCol = ((now / 90L) & 1L) == 0 ? 0xFFFFB74D : 0xFF8C5A18;
        } else if (hasMedia) {
            ledCol = 0xFF34C759;
        }
        gui.fill(ledX - 1, ledY - 1, ledX + 8, ledY + 5, COL_CASE_SHADOW);
        gui.fill(ledX, ledY, ledX + 7, ledY + 4, ledCol);

        // Horizontal 3.5" floppy drive slit
        int slitX = x + DRIVE_SLIT_X;
        int slitY = y + DRIVE_SLIT_Y;
        gui.fill(slitX - 1, slitY - 1, slitX + DRIVE_SLIT_W + 1, slitY + DRIVE_SLIT_H + 1, COL_CASE_SHADOW);
        gui.fill(slitX, slitY, slitX + DRIVE_SLIT_W, slitY + DRIVE_SLIT_H, 0xFF141412);
        gui.fill(slitX, slitY + DRIVE_SLIT_H, slitX + DRIVE_SLIT_W, slitY + DRIVE_SLIT_H + 1, COL_CASE_LIGHT);

        // Center recessed thumb-notch cutout containing Slot 0
        int sx = x + DRIVE_SLOT_X - 2;
        int sy = y + DRIVE_SLOT_Y - 2;
        gui.fill(sx, sy, sx + 20, sy + 20, 0xFF22211E);
        gui.fill(sx, sy, sx + 20, sy + 1, 0xFF0E0E0C);
        gui.fill(sx, sy, sx + 1, sy + 20, 0xFF0E0E0C);
        gui.fill(sx + 1, sy + 19, sx + 20, sy + 20, COL_CASE_LIGHT);
        gui.fill(sx + 19, sy + 1, sx + 20, sy + 20, COL_CASE_LIGHT);
        int innerBorder = sadActive ? 0xFFE53935 : (hasMedia ? 0xFF43C064 : (driveHovered ? 0xFFAFA99C : 0xFF45433D));
        gui.renderOutline(sx + 1, sy + 1, 18, 18, innerBorder);

        // Right-side manual eject pinhole/button
        int px = x + EJECT_PIN_X;
        int py = y + EJECT_PIN_Y;
        gui.fill(px, py, px + EJECT_PIN_W, py + EJECT_PIN_H, ejectHovered && hasMedia ? 0xFFE8E4D8 : COL_CASE_BODY);
        gui.renderOutline(px, py, EJECT_PIN_W, EJECT_PIN_H, COL_CASE_SHADOW);
        gui.fill(px + 3, py + 3, px + 5, py + 5, 0xFF282724);
    }

    /**
     * Renders our original procedural 1-bit pixel-art Macintosh status face inside the left
     * CRT companion box (Happy Mac, Idle Wait Mac, or Sad Mac with error code &amp; shake).
     */
    static void renderMacStatusFace(GuiGraphics gui, Font font, int x, int y,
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
            bitmap = SAD_MAC_PIXELS;
        } else if (mood == FaceMood.HAPPY) {
            bitmap = HAPPY_MAC_PIXELS;
        } else {
            // Subtle classic blinking "?" on idle screen
            bitmap = ((System.currentTimeMillis() / 650L) & 1L) == 0 ? IDLE_MAC_PIXELS : HAPPY_MAC_PIXELS;
        }

        int scale = 2;
        int artW = bitmap[0].length() * scale;
        int artX = centerX - artW / 2 + shakeX;
        int artY = boxY + 6;

        int fg = mood == FaceMood.SAD ? 0xFFF8F8F4 : COL_INK;
        int bg = mood == FaceMood.SAD ? 0xFF2E2222 : 0xFFFFFFFF;
        for (int row = 0; row < bitmap.length; row++) {
            String line = bitmap[row];
            for (int col = 0; col < line.length(); col++) {
                char c = line.charAt(col);
                if (c == '#') {
                    gui.fill(artX + col * scale, artY + row * scale,
                            artX + (col + 1) * scale, artY + (row + 1) * scale, fg);
                } else if (c == '.') {
                    gui.fill(artX + col * scale, artY + row * scale,
                            artX + (col + 1) * scale, artY + (row + 1) * scale, bg);
                }
            }
        }

        if (mood == FaceMood.SAD) {
            String code = (sadHexCode == null || sadHexCode.isBlank()) ? "0F0003" : sadHexCode;
            gui.drawString(font, code, centerX - font.width(code) / 2, boxY + 46, 0xFFFF7A7A, false);
            String cap = font.plainSubstrByWidth(caption == null ? "SAD MAC" : caption, STATUS_BOX_W - 6);
            gui.drawString(font, cap, centerX - font.width(cap) / 2, boxY + 57, 0xFFF2ECEC, false);
        } else {
            String cap = font.plainSubstrByWidth(caption == null ? "" : caption, STATUS_BOX_W - 6);
            int capCol = mood == FaceMood.HAPPY ? COL_OK_GREEN : COL_MUTED_INK;
            gui.drawString(font, cap, centerX - font.width(cap) / 2, boxY + 52, capCol, false);
        }
    }

    /**
     * Renders a non-blocking classic System 7.6 Sad Mac alert banner near the bottom of the CRT
     * when the player attempts to insert an unsupported item.
     */
    static void renderSadMacBanner(GuiGraphics gui, Font font, int x, int y,
                                   Component message, String hexCode) {
        if (message == null || message.getString().isEmpty()) return;
        int bw = 248;
        int bh = 24;
        int bx = x + SCREEN_X + (SCREEN_W - bw) / 2;
        int by = y + SCREEN_Y + MENUBAR_H + 5;

        gui.fill(bx + 2, by + 2, bx + bw + 2, by + bh + 2, 0x90000000);
        gui.fill(bx, by, bx + bw, by + bh, 0xFF1A1414);
        gui.renderOutline(bx, by, bw, bh, 0xFFFF6B6B);
        gui.renderOutline(bx + 2, by + 2, bw - 4, bh - 4, 0xFFFFFFFF);

        // Mini inline Sad Mac glyph (8x9)
        int mx = bx + 7;
        int my = by + 7;
        gui.fill(mx, my, mx + 9, my + 10, 0xFFFFFFFF);
        gui.fill(mx + 1, my + 1, mx + 8, my + 6, 0xFF1A1414);
        // X X eyes + sad bar
        gui.fill(mx + 2, my + 2, mx + 3, my + 3, 0xFFFF6B6B);
        gui.fill(mx + 6, my + 2, mx + 7, my + 3, 0xFFFF6B6B);
        gui.fill(mx + 3, my + 4, mx + 6, my + 5, 0xFFFFFFFF);
        gui.fill(mx + 2, my + 5, mx + 3, my + 6, 0xFFFFFFFF);
        gui.fill(mx + 6, my + 5, mx + 7, my + 6, 0xFFFFFFFF);

        String titleLine = "SAD MAC [" + (hexCode == null ? "0F0003" : hexCode) + "]  "
                + message.getString();
        String trimmed = font.plainSubstrByWidth(titleLine, bw - 26);
        gui.drawString(font, trimmed, bx + 20, by + 8, 0xFFFFFFFF, false);
    }

    /**
     * Renders the scissor-clipped 3.5&quot; floppy / hard drive insert (&quot;吸入&quot;), eject (&quot;弹出&quot;),
     * or bounce-back reject animation directly at the lower drive slit.
     */
    static void renderFloppyAnimation(GuiGraphics gui, int x, int y, FloppyDriveAnimator anim) {
        if (!anim.isAnimating()) return;
        float progress = anim.progress();
        if (progress >= 1.0f) {
            anim.finishIfDone();
            return;
        }

        int slitCenterY = y + DRIVE_SLIT_Y + 2;
        int diskW = 46;
        int diskH = 40;
        int diskX = x + DRIVE_SLOT_X + 8 - diskW / 2;

        float offsetY;
        float alpha = 1.0f;
        int rattleX = 0;

        if (anim.isInserting()) {
            // Smooth upward suction ("吸入") into the horizontal drive slit with latch pause
            float moveT = Math.min(1.0f, progress / 0.80f);
            float eased = moveT * moveT * (3.0f - 2.0f * moveT); // smoothstep
            offsetY = 30.0f - eased * (30.0f + diskH);
            if (progress > 0.80f) {
                offsetY = -diskH - 2.0f;
            }
        } else if (anim.isEjecting()) {
            // Spring-out ejection ("弹出") smoothly emerging from inside the drive slit
            float kickT = Math.max(0.0f, (progress - 0.10f) / 0.90f);
            float inv = 1.0f - kickT;
            float eased = 1.0f - inv * inv * inv; // cubic ease-out
            offsetY = -diskH + eased * (diskH + 28.0f);
            if (progress > 0.82f) {
                alpha = Math.max(0.0f, 1.0f - (progress - 0.82f) / 0.18f);
            }
        } else {
            // Unsupported item reject bounce
            float wave = (float) Math.sin(progress * Math.PI);
            offsetY = 22.0f - wave * 14.0f;
            rattleX = ((int) (progress * 14.0f) & 1) == 0 ? -2 : 2;
            if (progress > 0.75f) {
                alpha = Math.max(0.0f, 1.0f - (progress - 0.75f) / 0.25f);
            }
        }

        int drawX = diskX + rattleX;
        int drawY = Math.round(slitCenterY + offsetY);

        // Clip strictly at the drive slit so the disk physically vanishes INSIDE the Macintosh casing!
        int screenW = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int screenH = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        gui.enableScissor(0, slitCenterY, screenW, screenH);
        try {
            drawProceduralFloppyDisk(gui, drawX, drawY, diskW, diskH, anim.isHardDrive(), anim.isRejecting(), alpha);
        } finally {
            gui.disableScissor();
        }
    }

    private static void drawProceduralFloppyDisk(GuiGraphics gui, int x, int y, int w, int h,
                                                 boolean hardDrive, boolean rejected, float alpha) {
        int a = Math.max(0, Math.min(255, Math.round(alpha * 255.0f)));
        if (a <= 4) return;

        int outline = (a << 24) | 0x161616;
        int shell = (a << 24) | (rejected ? 0x9E2B2B : (hardDrive ? 0x4E5866 : 0x2B5EA7));
        int shellLight = (a << 24) | (rejected ? 0xC94444 : (hardDrive ? 0x738092 : 0x4A7EC7));
        int shellDark = (a << 24) | (rejected ? 0x6B1A1A : (hardDrive ? 0x333A44 : 0x1D4075));
        int shutter = (a << 24) | 0xD2D6DC;
        int shutterDark = (a << 24) | 0x8E949C;
        int labelBg = (a << 24) | 0xF7F6F0;
        int labelStripe = (a << 24) | (rejected ? 0xD32F2F : (hardDrive ? 0xE69B2E : 0x2B7DE9));
        int labelLine = (a << 24) | 0xC6C4BC;

        // Body with classic 3.5" floppy top-right chamfer
        gui.fill(x + 1, y + 1, x + w - 4, y + h - 1, shell);
        gui.fill(x + w - 4, y + 4, x + w - 1, y + h - 1, shell);
        gui.fill(x + 1, y + 1, x + w - 4, y + 2, shellLight);
        gui.fill(x + 1, y + 1, x + 2, y + h - 1, shellLight);
        gui.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, shellDark);
        gui.fill(x + w - 2, y + 4, x + w - 1, y + h - 1, shellDark);

        // Outer border
        gui.fill(x, y, x + w - 3, y + 1, outline);
        gui.fill(x, y + h - 1, x + w, y + h, outline);
        gui.fill(x, y, x + 1, y + h, outline);
        gui.fill(x + w - 1, y + 3, x + w, y + h, outline);
        gui.fill(x + w - 3, y + 1, x + w - 2, y + 2, outline);
        gui.fill(x + w - 2, y + 2, x + w - 1, y + 3, outline);

        // Top metal shutter (goes into the drive first!)
        int sw = 22;
        int sh = 13;
        int sx = x + (w - sw) / 2 - 2;
        int sy = y + 1;
        gui.fill(sx, sy, sx + sw, sy + sh, shutter);
        gui.renderOutline(sx, sy, sw, sh, shutterDark);
        gui.fill(sx + 13, sy + 2, sx + 18, sy + sh - 2, shellDark);

        // Paper label on lower half of floppy
        int lx = x + 6;
        int ly = y + 18;
        int lw = w - 12;
        int lh = h - 21;
        gui.fill(lx, ly, lx + lw, ly + lh, labelBg);
        gui.fill(lx, ly, lx + lw, ly + 3, labelStripe);
        gui.fill(lx + 3, ly + 6, lx + lw - 3, ly + 7, labelLine);
        gui.fill(lx + 3, ly + 10, lx + lw - 6, ly + 11, labelLine);
        gui.fill(lx + 3, ly + 14, lx + lw - 4, ly + 15, labelLine);
        gui.renderOutline(lx, ly, lw, lh, outline);
    }

    static void playInsertSound() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.LEVER_CLICK, 1.45f, 0.45f));
        }
    }

    static void playEjectSound() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.LEVER_CLICK, 0.85f, 0.50f));
        }
    }

    static void playSadMacBeep() {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BIT.value(), 0.52f, 0.55f));
        }
    }

    /** Tracks floppy insert/eject/reject animations and Sad Mac state across frames. */
    static final class FloppyDriveAnimator {
        private static final long INSERT_DURATION_MS = 460L;
        private static final long EJECT_DURATION_MS = 460L;
        private static final long REJECT_DURATION_MS = 380L;
        private static final long SAD_DURATION_MS = 3800L;

        private enum Mode { IDLE, INSERTING, EJECTING, REJECTING }

        private boolean initialized;
        private boolean hadMedia;
        private boolean lastWasHardDrive;

        private Mode mode = Mode.IDLE;
        private long animStartMs;
        private long animDurationMs;
        private boolean animHardDrive;

        private long sadStartMs;
        private long sadUntilMs;
        private String sadHexCode = "0F0003";
        private Component sadMessage = Component.empty();

        void observe(ItemStack currentMedia) {
            boolean hasNow = currentMedia != null && !currentMedia.isEmpty();
            boolean isHdd = hasNow
                    && currentMedia.getItem() instanceof HarmonyMediaItem m
                    && m.mediaKind() == StorageMediaRef.MediaKind.HARD_DRIVE;
            if (!initialized) {
                initialized = true;
                hadMedia = hasNow;
                lastWasHardDrive = isHdd;
                return;
            }
            if (!hadMedia && hasNow) {
                startInsert(isHdd);
                clearSadMac();
            } else if (hadMedia && !hasNow) {
                startEject(lastWasHardDrive);
            }
            hadMedia = hasNow;
            if (hasNow) {
                lastWasHardDrive = isHdd;
            }
        }

        void startInsert(boolean hardDrive) {
            this.mode = Mode.INSERTING;
            this.animStartMs = System.currentTimeMillis();
            this.animDurationMs = INSERT_DURATION_MS;
            this.animHardDrive = hardDrive;
            playInsertSound();
        }

        void startEject(boolean hardDrive) {
            this.mode = Mode.EJECTING;
            this.animStartMs = System.currentTimeMillis();
            this.animDurationMs = EJECT_DURATION_MS;
            this.animHardDrive = hardDrive;
            playEjectSound();
        }

        void triggerUnsupportedReject(ItemStack attempted, Component message, String hexCode) {
            long now = System.currentTimeMillis();
            this.mode = Mode.REJECTING;
            this.animStartMs = now;
            this.animDurationMs = REJECT_DURATION_MS;
            this.animHardDrive = attempted != null
                    && attempted.getItem() instanceof HarmonyMediaItem m
                    && m.mediaKind() == StorageMediaRef.MediaKind.HARD_DRIVE;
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

        boolean isSadActive() {
            return System.currentTimeMillis() < sadUntilMs;
        }

        long sadStartMs() { return sadStartMs; }
        String sadHexCode() { return sadHexCode; }
        Component sadMessage() { return sadMessage; }

        boolean isAnimating() {
            if (mode == Mode.IDLE) return false;
            if (System.currentTimeMillis() - animStartMs >= animDurationMs) {
                mode = Mode.IDLE;
                return false;
            }
            return true;
        }

        boolean isInserting() { return isAnimating() && mode == Mode.INSERTING; }
        boolean isEjecting() { return isAnimating() && mode == Mode.EJECTING; }
        boolean isRejecting() { return isAnimating() && mode == Mode.REJECTING; }
        boolean isHardDrive() { return animHardDrive; }

        float progress() {
            if (mode == Mode.IDLE || animDurationMs <= 0L) return 1.0f;
            float p = (float) (System.currentTimeMillis() - animStartMs) / (float) animDurationMs;
            return Math.max(0.0f, Math.min(1.0f, p));
        }

        void finishIfDone() {
            if (mode != Mode.IDLE && System.currentTimeMillis() - animStartMs >= animDurationMs) {
                mode = Mode.IDLE;
            }
        }
    }

    /** Authentic Mac OS System 7.6 crisp white rounded button with optional bold default ring. */
    static final class MacButton extends Button {
        private final boolean defaultRing;

        MacButton(int x, int y, int width, int height, Component message, OnPress onPress, boolean defaultRing) {
            super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
            this.defaultRing = defaultRing;
        }

        @Override
        protected void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
            int bx = getX();
            int by = getY();
            int bw = getWidth();
            int bh = getHeight();

            boolean hovered = isActive() && isHoveredOrFocused();

            // Optional Mac OS bold double-ring around primary/default action button
            if (defaultRing) {
                int ringCol = isActive() ? COL_INK : 0xFF9A9A96;
                gui.fill(bx - 1, by - 2, bx + bw + 1, by - 1, ringCol);
                gui.fill(bx - 1, by + bh + 1, bx + bw + 1, by + bh + 2, ringCol);
                gui.fill(bx - 2, by - 1, bx - 1, by + bh + 1, ringCol);
                gui.fill(bx + bw + 1, by - 1, bx + bw + 2, by + bh + 1, ringCol);
            }

            int bg = !isActive() ? 0xFFE6E6E2 : (hovered ? COL_INK : 0xFFFFFFFF);
            int border = isActive() ? COL_INK : 0xFF8C8C88;
            int fg = !isActive() ? 0xFF8C8C88 : (hovered ? 0xFFFFFFFF : COL_INK);

            // Chamfered 1px rounded classic Mac button fill
            gui.fill(bx + 1, by + 1, bx + bw - 1, by + bh - 1, bg);
            if (isActive() && !hovered) {
                gui.fill(bx + 1, by + bh - 2, bx + bw - 1, by + bh - 1, 0xFFD8D8D4);
            }

            // Crisp 1px rounded outline
            gui.fill(bx + 1, by, bx + bw - 1, by + 1, border);
            gui.fill(bx + 1, by + bh - 1, bx + bw - 1, by + bh, border);
            gui.fill(bx, by + 1, bx + 1, by + bh - 1, border);
            gui.fill(bx + bw - 1, by + 1, bx + bw, by + bh - 1, border);

            Font font = Minecraft.getInstance().font;
            String label = font.plainSubstrByWidth(getMessage().getString(), Math.max(4, bw - 6));
            int tx = bx + (bw - font.width(label)) / 2;
            int ty = by + (bh - 7) / 2;
            gui.drawString(font, label, tx, ty, fg, false);
        }
    }
}
