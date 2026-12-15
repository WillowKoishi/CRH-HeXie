package willow.train.hexie.mc.neoforge1211.builder;

import com.mojang.blaze3d.systems.RenderSystem;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;

/**
 * Texture-backed Macintosh 128K / Mac OS System 7.6 classic UI toolkit for {@link AssemblyBenchScreen}:
 * <ul>
 *   <li>{@code textures/gui/builder/mac128k_chassis.png} (348×264): warm putty-beige casing, recessed CRT
 *       bezel, System 7.6 menu bar, 1-bit dithered desktop, pinstripe windows, inventory slots, and 3.5&quot; drive bay;</li>
 *   <li>{@code textures/gui/builder/mac128k_widgets.png} (256×128): 9-slice System 7.6 buttons &amp; default
 *       double-ring, scrollbar arrows/thumb, LEDs, eject pinhole, Happy/Idle/Sad Mac faces, and 3.5&quot; media disks;</li>
 *   <li>Scissor-clipped 3.5&quot; floppy insert (&quot;吸入&quot;), eject (&quot;弹出&quot;), and reject animations.</li>
 * </ul>
 */
final class MacClassicUi {
    static final ResourceLocation CHASSIS_TEX =
            ResourceLocation.fromNamespaceAndPath("hexie", "textures/gui/builder/mac128k_chassis.png");
    static final ResourceLocation WIDGETS_TEX =
            ResourceLocation.fromNamespaceAndPath("hexie", "textures/gui/builder/mac128k_widgets.png");
    private static final int CHASSIS_TEX_W = 348;
    private static final int CHASSIS_TEX_H = 264;
    private static final int WIDGETS_TEX_W = 256;
    private static final int WIDGETS_TEX_H = 128;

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

    // Upper application window inside CRT screen (expanded to fit 5-row controls incl. offset row)
    static final int APP_WIN_X = 20;
    static final int APP_WIN_Y = 29;
    static final int APP_WIN_W = 308;
    static final int APP_WIN_H = 104;

    // Lower Finder / Inventory window inside CRT screen (compact 15px slot grid)
    static final int INV_WIN_X = 20;
    static final int INV_WIN_Y = 135;
    static final int INV_WIN_W = 308;
    static final int INV_WIN_H = 73;

    // Compact player inventory grid centered inside the CRT Finder window
    static final int INV_START_X = AssemblyBenchMenu.INV_START_X;
    static final int INV_START_Y = AssemblyBenchMenu.INV_START_Y;
    static final int INV_SLOT_STEP = AssemblyBenchMenu.INV_SLOT_STEP;
    static final int INV_SLOT_INNER = 13;
    static final int HOTBAR_OFFSET_Y = AssemblyBenchMenu.HOTBAR_OFFSET_Y;

    // Status companion (Happy / Idle / Sad Mac / Morph) on left of inventory inside CRT
    static final int STATUS_BOX_X = 24;
    static final int STATUS_BOX_Y = 145;
    static final int STATUS_BOX_W = 78;
    static final int STATUS_BOX_H = 60;

    // Media readout box on right of inventory inside CRT
    static final int INFO_BOX_X = 246;
    static final int INFO_BOX_Y = 145;
    static final int INFO_BOX_W = 78;
    static final int INFO_BOX_H = 60;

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

    // Semantic text & accent colors paired with the texture palette
    static final int COL_WINDOW_BG = 0xFFF7F7F4;
    static final int COL_INK = 0xFF141414;
    static final int COL_MUTED_INK = 0xFF5A5A56;
    static final int COL_ALERT_RED = 0xFFC62828;
    static final int COL_OK_GREEN = 0xFF1E7E34;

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

    /** Crisp pixel-art 9-slice texture helper shared by classic Mac and Aqua widgets. */
    static void blitNineSlice(GuiGraphics gui, ResourceLocation tex,
                              int x, int y, int w, int h,
                              int u, int v, int srcW, int srcH,
                              int borderX, int borderY, int texW, int texH) {
        if (w <= 0 || h <= 0) return;
        int bx = Math.min(borderX, Math.min(w / 2, srcW / 2));
        int by = Math.min(borderY, Math.min(h / 2, srcH / 2));
        int dstMidW = w - bx * 2;
        int dstMidH = h - by * 2;
        int srcMidW = srcW - bx * 2;
        int srcMidH = srcH - by * 2;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();

        if (bx > 0 && by > 0) {
            gui.blit(tex, x, y, u, v, bx, by, texW, texH);
            gui.blit(tex, x + w - bx, y, u + srcW - bx, v, bx, by, texW, texH);
            gui.blit(tex, x, y + h - by, u, v + srcH - by, bx, by, texW, texH);
            gui.blit(tex, x + w - bx, y + h - by, u + srcW - bx, v + srcH - by, bx, by, texW, texH);
        }
        if (dstMidW > 0 && by > 0) {
            gui.blit(tex, x + bx, y, dstMidW, by, u + bx, v, srcMidW, by, texW, texH);
            gui.blit(tex, x + bx, y + h - by, dstMidW, by, u + bx, v + srcH - by, srcMidW, by, texW, texH);
        }
        if (bx > 0 && dstMidH > 0) {
            gui.blit(tex, x, y + by, bx, dstMidH, u, v + by, bx, srcMidH, texW, texH);
            gui.blit(tex, x + w - bx, y + by, bx, dstMidH, u + srcW - bx, v + by, bx, srcMidH, texW, texH);
        }
        if (dstMidW > 0 && dstMidH > 0) {
            gui.blit(tex, x + bx, y + by, dstMidW, dstMidH, u + bx, v + by, srcMidW, srcMidH, texW, texH);
        }
    }

    static void renderChassisAndDesktop(GuiGraphics gui, Font font, int x, int y,
                                        Component appMenuTitle, String rightMenuStatus,
                                        Component appWindowTitle, Component invWindowTitle,
                                        boolean sadActive, FloppyDriveAnimator driveAnim,
                                        boolean hasMedia, boolean driveHovered, boolean ejectHovered) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();

        // 1. Blit full Macintosh 128K chassis + System 7.6 desktop texture (outer chassis, menu bar,
        //    APP_WIN title bar y=29..40, rainbow badge, and lower 3.5" drive bay stay verbatim)
        gui.blit(CHASSIS_TEX, x, y, 0, 0, GUI_WIDTH, GUI_HEIGHT, CHASSIS_TEX_W, CHASSIS_TEX_H);

        // 1b. Dynamically repaint CRT interior below APP_WIN title bar (y=41..209) with taller APP_WIN,
        //     compact INV_WIN, 15px recessed inventory slots, and wider STATUS_BOX / INFO_BOX cards
        renderDynamicCrtWindows(gui, x, y, sadActive);

        // 2. Dynamic System 7.6 Menu Bar labels
        int sx = x + SCREEN_X;
        int sy = y + SCREEN_Y;
        gui.drawString(font, appMenuTitle, sx + 16, sy + 2, COL_INK, false);
        int menuNextX = sx + 22 + font.width(appMenuTitle);
        if (menuNextX + 76 < sx + SCREEN_W - 74) {
            gui.drawString(font, "File  Edit  Disk", menuNextX, sy + 2, COL_MUTED_INK, false);
        }
        if (rightMenuStatus != null && !rightMenuStatus.isEmpty()) {
            int statusCol = sadActive ? COL_ALERT_RED : COL_INK;
            gui.drawString(font, rightMenuStatus,
                    sx + SCREEN_W - font.width(rightMenuStatus) - 5, sy + 2, statusCol, false);
        }

        // 3. Window title text knockouts centered cleanly over the pinstripes
        drawWindowTitleOverlay(gui, font, x + APP_WIN_X, y + APP_WIN_Y, APP_WIN_W, 11, appWindowTitle);
        drawWindowTitleOverlay(gui, font, x + INV_WIN_X, y + INV_WIN_Y, INV_WIN_W, 8, invWindowTitle);

        // 5. Lower-left nameplate text beside baked rainbow badge
        gui.drawString(font, "McIntosh", x + 42, y + 226, 0xFF4A473F, false);
        gui.drawString(font, "128K", x + 42, y + 236, 0xFF757166, false);

        // 6. Dynamic 3.5" Drive Bay overlays (hover outline, LED sprite, Slot 0 status ring, eject pinhole sprite)
        int bx = x + DRIVE_BAY_X;
        int by = y + DRIVE_BAY_Y;
        if (driveHovered) {
            gui.renderOutline(bx + 1, by + 1, DRIVE_BAY_W - 2, DRIVE_BAY_H - 2, 0xFF52504A);
        }

        // Drive Activity LED (7x4 sprite at x=52, y=0/6/12/18: off, green, amber, red)
        long now = System.currentTimeMillis();
        int ledRow = 0;
        if (sadActive || driveAnim.isRejecting()) {
            ledRow = ((now / 120L) & 1L) == 0 ? 3 : 0;
        } else if (driveAnim.isInserting()) {
            ledRow = ((now / 80L) & 1L) == 0 ? 1 : 0;
        } else if (driveAnim.isEjecting()) {
            ledRow = ((now / 90L) & 1L) == 0 ? 2 : 0;
        } else if (hasMedia) {
            ledRow = 1;
        }
        gui.blit(WIDGETS_TEX, bx + 8, by + 14, 52, ledRow * 6, 7, 4, WIDGETS_TEX_W, WIDGETS_TEX_H);

        // Slot 0 inner status ring inside baked thumb-notch cutout
        int innerBorder = sadActive ? 0xFFE53935
                : (hasMedia ? 0xFF43C064 : (driveHovered ? 0xFFAFA99C : 0xFF45433D));
        gui.renderOutline(x + DRIVE_SLOT_X - 1, y + DRIVE_SLOT_Y - 1, 18, 18, innerBorder);

        // Right-side manual eject pinhole sprite (8x8 at 52,26 normal / 62,26 hover)
        int pinU = (ejectHovered && hasMedia) ? 62 : 52;
        gui.blit(WIDGETS_TEX, x + EJECT_PIN_X, y + EJECT_PIN_Y,
                pinU, 26, EJECT_PIN_W, EJECT_PIN_H, WIDGETS_TEX_W, WIDGETS_TEX_H);
    }

    private static void renderDynamicCrtWindows(GuiGraphics gui, int x, int y, boolean sadActive) {
        // Tile exact 2px dithered System 7 desktop strip (y=27..28 in CHASSIS_TEX) across y=41..209
        int desktopEndY = SCREEN_Y + SCREEN_H; // 210 (exclusive -> covers y=41..209)
        for (int rowY = 41; rowY < desktopEndY; rowY += 2) {
            int h = Math.min(2, desktopEndY - rowY);
            gui.blit(CHASSIS_TEX, x + SCREEN_X, y + rowY, SCREEN_X, 27, SCREEN_W, h, CHASSIS_TEX_W, CHASSIS_TEX_H);
        }

        // Extended APP_WIN body (title bar y=29..40 stays verbatim from CHASSIS_TEX)
        int appX = x + APP_WIN_X;
        int appBottomY = y + APP_WIN_Y + APP_WIN_H; // 133 exclusive -> bottom border at 132
        gui.fill(appX + APP_WIN_W, y + 41, appX + APP_WIN_W + 1, appBottomY + 1, 0xFF777774);
        gui.fill(appX + 1, appBottomY, appX + APP_WIN_W + 1, appBottomY + 1, 0xFF777774);
        gui.fill(appX + 1, y + 41, appX + APP_WIN_W - 1, appBottomY - 1, COL_WINDOW_BG);
        gui.fill(appX, y + 41, appX + 1, appBottomY, COL_INK);
        gui.fill(appX + APP_WIN_W - 1, y + 41, appX + APP_WIN_W, appBottomY, COL_INK);
        gui.fill(appX, appBottomY - 1, appX + APP_WIN_W, appBottomY, COL_INK);

        // Compact lower INV_WIN (y=135..207, 1px drop shadow at x=328 and y=208)
        int invX = x + INV_WIN_X;
        int invY = y + INV_WIN_Y;
        gui.fill(invX + INV_WIN_W, invY + 1, invX + INV_WIN_W + 1, invY + INV_WIN_H + 1, 0xFF777774);
        gui.fill(invX + 1, invY + INV_WIN_H, invX + INV_WIN_W + 1, invY + INV_WIN_H + 1, 0xFF777774);
        gui.fill(invX + 1, invY + 1, invX + INV_WIN_W - 1, invY + INV_WIN_H - 1, COL_WINDOW_BG);
        gui.renderOutline(invX, invY, INV_WIN_W, INV_WIN_H, COL_INK);
        // Sleek 3-pinstripe Finder title bar (y=136..142) + bottom divider at y=143
        gui.fill(invX + 3, invY + 2, invX + INV_WIN_W - 3, invY + 3, COL_INK);
        gui.fill(invX + 3, invY + 4, invX + INV_WIN_W - 3, invY + 5, COL_INK);
        gui.fill(invX + 3, invY + 6, invX + INV_WIN_W - 3, invY + 7, COL_INK);
        gui.fill(invX, invY + 8, invX + INV_WIN_W, invY + 9, COL_INK);

        // Left STATUS_BOX companion card
        int sbX = x + STATUS_BOX_X;
        int sbY = y + STATUS_BOX_Y;
        gui.fill(sbX + 1, sbY + 1, sbX + STATUS_BOX_W - 1, sbY + STATUS_BOX_H - 1,
                sadActive ? 0xFF1A1616 : 0xFFFFFFFF);
        gui.renderOutline(sbX, sbY, STATUS_BOX_W, STATUS_BOX_H, COL_INK);

        // Right INFO_BOX media summary card
        int ibX = x + INFO_BOX_X;
        int ibY = y + INFO_BOX_Y;
        gui.fill(ibX + 1, ibY + 1, ibX + INFO_BOX_W - 1, ibY + INFO_BOX_H - 1, 0xFFF2F2EE);
        gui.renderOutline(ibX, ibY, INFO_BOX_W, INFO_BOX_H, COL_INK);

        // Compact 9x3 + 9 recessed 15x15 (13x13 inner) inventory slots
        for (int row = 0; row < 3; row++) {
            int slotY = y + INV_START_Y + row * INV_SLOT_STEP;
            for (int col = 0; col < 9; col++) {
                drawCompactInvSlot(gui, x + INV_START_X + col * INV_SLOT_STEP, slotY);
            }
        }
        int hotbarY = y + INV_START_Y + HOTBAR_OFFSET_Y;
        for (int col = 0; col < 9; col++) {
            drawCompactInvSlot(gui, x + INV_START_X + col * INV_SLOT_STEP, hotbarY);
        }
    }

    private static void drawCompactInvSlot(GuiGraphics gui, int slotX, int slotY) {
        int inner = INV_SLOT_INNER;
        gui.fill(slotX - 1, slotY - 1, slotX + inner, slotY, 0xFF8E8E8A);
        gui.fill(slotX - 1, slotY, slotX, slotY + inner, 0xFF8E8E8A);
        gui.fill(slotX, slotY, slotX + inner, slotY + inner, 0xFFE6E6E2);
        gui.fill(slotX + inner, slotY - 1, slotX + inner + 1, slotY, 0xFFE6E6E2);
        gui.fill(slotX - 1, slotY + inner, slotX, slotY + inner + 1, 0xFFE6E6E2);
        gui.fill(slotX, slotY + inner, slotX + inner + 1, slotY + inner + 1, 0xFFFFFFFF);
        gui.fill(slotX + inner, slotY, slotX + inner + 1, slotY + inner, 0xFFFFFFFF);
    }

    private static void drawWindowTitleOverlay(GuiGraphics gui, Font font,
                                               int wx, int wy, int ww, int titleH, Component title) {
        if (title == null || title.getString().isEmpty()) return;
        String text = font.plainSubstrByWidth(title.getString(), ww - 44);
        int tw = font.width(text);
        int tx = wx + (ww - tw) / 2;
        gui.fill(tx - 4, wy + 1, tx + tw + 4, wy + titleH, COL_WINDOW_BG);
        int ty = wy + Math.max(1, (titleH - 7) / 2);
        gui.drawString(font, text, tx, ty, COL_INK, false);
    }

    static void drawValueBox(GuiGraphics gui, int x, int y, int w, int h) {
        gui.fill(x, y, x + w, y + h, 0xFFFFFFFF);
        gui.renderOutline(x, y, w, h, COL_INK);
        gui.fill(x + 1, y + 1, x + w - 1, y + 2, 0xFFB8B8B5);
    }

    /**
     * Renders our pixel-art Macintosh status face sprite from {@code mac128k_widgets.png} inside
     * the left CRT companion card (Happy Mac, blinking Idle '?' Mac, or shaking Sad Mac with hex code).
     */
    static void renderMacStatusFace(GuiGraphics gui, Font font, int x, int y,
                                    FaceMood mood, String caption, String sadHexCode, long sadStartedMs,
                                    FloppyDriveAnimator drive) {
        renderMacStatusFace(gui, font, x, y, mood, caption, sadHexCode, sadStartedMs, drive, null);
    }

    /**
     * Renders the left CRT companion card, optionally playing a 6-style Create-schematic-to-floppy
     * morph animation in place of the static media/face icon while active.
     */
    static void renderMacStatusFace(GuiGraphics gui, Font font, int x, int y,
                                    FaceMood mood, String caption, String sadHexCode, long sadStartedMs,
                                    FloppyDriveAnimator drive,
                                    @Nullable CreateToFloppyMorphAnimator morphAnim) {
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

        int spriteU;
        if (mood == FaceMood.SAD) {
            spriteU = 172;
        } else if (mood == FaceMood.HAPPY) {
            spriteU = 96;
        } else {
            spriteU = ((System.currentTimeMillis() / 650L) & 1L) == 0 ? 134 : 96;
        }

        int artX = centerX - 18 + shakeX;
        int artY = mood == FaceMood.SAD ? boxY + 2 : boxY + 5;
        boolean morphActive = mood != FaceMood.SAD && morphAnim != null && morphAnim.isActive();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        if (morphActive) {
            morphAnim.renderInStatusBox(gui, font, x, y);
        } else if (mood != FaceMood.SAD && drive.hasPreview()) {
            drive.medium.draw(gui, centerX - 21, boxY + 2, 42);
        } else {
            gui.blit(WIDGETS_TEX, artX, artY, spriteU, 0, 36, 36, WIDGETS_TEX_W, WIDGETS_TEX_H);
        }

        if (mood == FaceMood.SAD) {
            String code = (sadHexCode == null || sadHexCode.isBlank()) ? "0F0003" : sadHexCode;
            gui.drawString(font, code, centerX - font.width(code) / 2, boxY + 39, 0xFFFF7A7A, false);
            String cap = font.plainSubstrByWidth(caption == null ? "SAD MAC" : caption, STATUS_BOX_W - 6);
            gui.drawString(font, cap, centerX - font.width(cap) / 2, boxY + 49, 0xFFF2ECEC, false);
        } else {
            String cap = font.plainSubstrByWidth(caption == null ? "" : caption, STATUS_BOX_W - 6);
            int capCol = mood == FaceMood.HAPPY ? COL_OK_GREEN : COL_MUTED_INK;
            if (morphActive) {
                gui.pose().pushPose();
                gui.pose().translate(0.0f, 0.0f, 195.0f);
                gui.drawString(font, cap, centerX - font.width(cap) / 2, boxY + 47, capCol, false);
                gui.pose().popPose();
            } else {
                gui.drawString(font, cap, centerX - font.width(cap) / 2, boxY + 47, capCol, false);
            }
        }
    }

    /**
     * Renders a non-blocking classic System 7.6 Sad Mac alert banner near the top of the CRT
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

        // Mini Sad Mac banner sprite (9x10 at 80, 48)
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        gui.blit(WIDGETS_TEX, bx + 7, by + 7, 80, 48, 9, 10, WIDGETS_TEX_W, WIDGETS_TEX_H);

        String titleLine = "SAD MAC [" + (hexCode == null ? "0F0003" : hexCode) + "]  "
                + message.getString();
        String trimmed = font.plainSubstrByWidth(titleLine, bw - 26);
        gui.drawString(font, trimmed, bx + 20, by + 8, 0xFFFFFFFF, false);
    }

    /**
     * Renders the scissor-clipped textured 3.5&quot; floppy insert (&quot;吸入&quot;),
     * eject (&quot;弹出&quot;), or bounce-back reject animation directly at the lower drive slit.
     */
    static void renderFloppyAnimation(GuiGraphics gui, int x, int y, FloppyDriveAnimator anim) {
        if (!anim.isAnimating()) return;
        float progress = anim.progress();
        if (progress >= 1.0f) {
            anim.finishIfDone();
            return;
        }

        int slitCenterY = y + DRIVE_SLIT_Y + 2;
        boolean rejecting = anim.isRejecting();
        int diskW = rejecting ? 46 : 32;
        int diskH = rejecting ? 40 : 32;
        int diskX = x + DRIVE_SLOT_X + 8 - diskW / 2;

        float offsetY;
        float alpha = 1.0f;
        int rattleX = 0;

        if (anim.isInserting()) {
            // Smooth upward suction ("吸入") into the horizontal drive slit with latch pause
            float moveT = Math.min(1.0f, progress / 0.80f);
            float eased = moveT * moveT * (3.0f - 2.0f * moveT);
            offsetY = 30.0f - eased * (30.0f + diskH);
            if (progress > 0.80f) {
                offsetY = -diskH - 2.0f;
            }
        } else if (anim.isEjecting()) {
            // Spring-out ejection ("弹出") smoothly emerging from inside the drive slit
            float kickT = Math.max(0.0f, (progress - 0.10f) / 0.90f);
            float inv = 1.0f - kickT;
            float eased = 1.0f - inv * inv * inv;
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

        if (alpha <= 0.02f) return;

        int drawX = diskX + rattleX;
        int drawY = Math.round(slitCenterY + offsetY);

        int screenW = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int screenH = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        gui.enableScissor(0, slitCenterY, screenW, screenH);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, alpha);
        try {
            if (rejecting) {
                gui.blit(WIDGETS_TEX, drawX, drawY, 96, 76, diskW, diskH, WIDGETS_TEX_W, WIDGETS_TEX_H);
            } else {
                anim.medium.draw(gui, drawX, drawY, diskW);
            }
        } finally {
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            gui.disableScissor();
        }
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
        final DriveMediaAnimation medium = new DriveMediaAnimation();

        private Mode mode = Mode.IDLE;
        private long animStartMs;
        private long animDurationMs;

        private long sadStartMs;
        private long sadUntilMs;
        private String sadHexCode = "0F0003";
        private Component sadMessage = Component.empty();

        boolean hasPreview() {
            return medium.present() || isEjecting();
        }

        void observe(ItemStack currentMedia) {
            boolean hadMedia = medium.present();
            medium.observe(currentMedia);
            if (!initialized) {
                initialized = true;
                return;
            }
            if (hadMedia == medium.present()) return;
            animStartMs = System.currentTimeMillis();
            if (medium.present()) {
                mode = Mode.INSERTING;
                animDurationMs = INSERT_DURATION_MS;
                clearSadMac();
                playInsertSound();
            } else {
                mode = Mode.EJECTING;
                animDurationMs = EJECT_DURATION_MS;
                playEjectSound();
            }
        }

        void triggerUnsupportedReject(ItemStack attempted, Component message, String hexCode) {
            long now = System.currentTimeMillis();
            this.mode = Mode.REJECTING;
            this.animStartMs = now;
            this.animDurationMs = REJECT_DURATION_MS;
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

    static void drawMacButton(GuiGraphics gui, Font font, int bx, int by, int bw, int bh,
                              Component message, boolean active, boolean hovered, boolean defaultRing) {
        if (defaultRing) {
            blitNineSlice(gui, WIDGETS_TEX,
                    bx - 2, by - 2, bw + 4, bh + 4,
                    active ? 0 : 40, 48, 36, 20, 3, 3, WIDGETS_TEX_W, WIDGETS_TEX_H);
        }

        int btnV = !active ? 32 : (hovered ? 16 : 0);
        blitNineSlice(gui, WIDGETS_TEX,
                bx, by, bw, bh,
                0, btnV, 32, 16, 3, 3, WIDGETS_TEX_W, WIDGETS_TEX_H);

        int fg = !active ? 0xFF8C8C88 : (hovered ? 0xFFFFFFFF : COL_INK);
        String label = font.plainSubstrByWidth(message.getString(), Math.max(4, bw - 6));
        int tx = bx + (bw - font.width(label)) / 2;
        int ty = by + (bh - 7) / 2;
        gui.drawString(font, label, tx, ty, fg, false);
    }

    /** 9-slice textured Mac OS System 7.6 crisp rounded button with optional bold default double-ring. */
    static final class MacButton extends Button {
        private final boolean defaultRing;

        MacButton(int x, int y, int width, int height, Component message, OnPress onPress, boolean defaultRing) {
            super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
            this.defaultRing = defaultRing;
        }

        @Override
        protected void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
            boolean active = isActive();
            boolean hovered = active && isHoveredOrFocused();
            drawMacButton(gui, Minecraft.getInstance().font,
                    getX(), getY(), getWidth(), getHeight(),
                    getMessage(), active, hovered, defaultRing);
        }
    }
}
