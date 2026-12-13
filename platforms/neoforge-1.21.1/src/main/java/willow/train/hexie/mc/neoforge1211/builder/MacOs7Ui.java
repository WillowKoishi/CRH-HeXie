package willow.train.hexie.mc.neoforge1211.builder;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * Texture-backed Macintosh 128K / Mac OS System 7 UI toolkit for {@link McIntosh128KScreen}:
 * <ul>
 *   <li>{@code textures/gui/builder/mcintosh128k_chassis.png} (420×264): warm putty-beige casing,
 *       recessed CRT bezel, System 7 menu bar with rainbow badge, 1-bit dithered desktop, pinstripe
 *       windows, baked 9×3+9 Finder inventory slots, status card, and 3.5&quot;/MO drive bay;</li>
 *   <li>{@code textures/gui/builder/mcintosh128k_widgets.png} (256×256): 9-slice System 7 buttons,
 *       default double-rings, recessed panels, text fields, launcher cards, checkboxes, close boxes,
 *       menu tabs, scrollbars, LEDs, eject pinhole, slot/swatch frames, app icons, badges, Happy/Idle/Sad
 *       Mac faces, Sad Mac alert banner, and rejected media sprite.</li>
 * </ul>
 */
final class MacOs7Ui {
    static final ResourceLocation CHASSIS_TEX =
            ResourceLocation.fromNamespaceAndPath("hexie", "textures/gui/builder/mcintosh128k_chassis.png");
    static final ResourceLocation WIDGETS_TEX =
            ResourceLocation.fromNamespaceAndPath("hexie", "textures/gui/builder/mcintosh128k_widgets.png");
    private static final int CHASSIS_TEX_W = 420;
    private static final int CHASSIS_TEX_H = 264;
    private static final int WIDGETS_TEX_W = 256;
    private static final int WIDGETS_TEX_H = 256;

    // Unified McIntosh 128K GUI footprint (matches McIntosh128KMenu)
    static final int GUI_WIDTH = 420;
    static final int GUI_HEIGHT = 264;

    static final int MEDIA_SLOT_X = 344;
    static final int MEDIA_SLOT_Y = 190;

    static final int INV_START_X = 129;
    static final int INV_START_Y = 179;
    static final int HOTBAR_OFFSET_Y = 56;

    // Recessed CRT screen interior (x=10..410, y=8..256)
    static final int SCREEN_X = 10;
    static final int SCREEN_Y = 8;
    static final int SCREEN_W = 400;
    static final int SCREEN_H = 248;

    // System 7 Menu Bar (y=10..22)
    static final int MENUBAR_X = 10;
    static final int MENUBAR_Y = 10;
    static final int MENUBAR_W = 400;
    static final int MENUBAR_H = 12;

    // Upper CRT App Window (x=14..406, y=24..166; content y=37..165)
    static final int APP_WIN_X = 14;
    static final int APP_WIN_Y = 24;
    static final int APP_WIN_W = 392;
    static final int APP_WIN_H = 142;
    static final int APP_TITLEBAR_H = 12;

    static final int CLOSE_BOX_X = APP_WIN_X + 5;
    static final int CLOSE_BOX_Y = APP_WIN_Y + 2;
    static final int CLOSE_BOX_SIZE = 8;

    // Lower area: Left Status Card, Center Finder Inventory Window, Right 3.5"/MO Drive Bay
    static final int STATUS_CARD_X = 14;
    static final int STATUS_CARD_Y = 176;
    static final int STATUS_CARD_W = 108;
    static final int STATUS_CARD_H = 76;

    static final int INV_WIN_X = 126;
    static final int INV_WIN_Y = 170;
    static final int INV_WIN_W = 168;
    static final int INV_WIN_H = 84;
    static final int INV_TITLEBAR_H = 8;

    static final int DRIVE_BAY_X = 298;
    static final int DRIVE_BAY_Y = 176;
    static final int DRIVE_BAY_W = 108;
    static final int DRIVE_BAY_H = 76;

    static final int DRIVE_SLIT_X = 315;
    static final int DRIVE_SLIT_Y = 196;
    static final int DRIVE_SLIT_W = 74;
    static final int DRIVE_SLIT_H = 4;

    static final int EJECT_PIN_X = 393;
    static final int EJECT_PIN_Y = 194;
    static final int EJECT_PIN_W = 8;
    static final int EJECT_PIN_H = 8;

    static final int MEDIA_INFO_X = 302;
    static final int MEDIA_INFO_Y = 211;
    static final int MEDIA_INFO_W = 100;
    static final int MEDIA_INFO_H = 37;

    // Semantic Mac OS 9 Platinum text & highlight colors paired with the texture palette
    static final int COL_TITLEBAR_BG = 0xFFDDDDDD;
    static final int COL_INK = 0xFF1A1A1A;
    static final int COL_MUTED_INK = 0xFF555566;
    static final int COL_DISABLED_INK = 0xFF888894;
    static final int COL_PLATINUM_SELECT = 0xFF4444AA;
    static final int COL_PLATINUM_HOVER = 0xFFE2E2EE;
    static final int COL_ALERT_RED = 0xFFC62828;
    static final int COL_OK_GREEN = 0xFF1E7E34;

    enum ListBadgeKind {
        ALL(104),
        CONSIST(116),
        CARRIAGE(128);

        final int u;

        ListBadgeKind(int u) {
            this.u = u;
        }
    }

    record MenuTabRect(int x, int y, int w, int h, Component label) {
        boolean contains(double mouseX, double mouseY) {
            return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
        }
    }

    private MacOs7Ui() {}

    static boolean isInCloseBox(double relX, double relY) {
        return relX >= CLOSE_BOX_X - 1 && relX < CLOSE_BOX_X + CLOSE_BOX_SIZE + 1
                && relY >= CLOSE_BOX_Y - 1 && relY < CLOSE_BOX_Y + CLOSE_BOX_SIZE + 1;
    }

    static boolean isInDriveBay(double relX, double relY) {
        return relX >= DRIVE_BAY_X && relX < DRIVE_BAY_X + DRIVE_BAY_W
                && relY >= DRIVE_BAY_Y && relY < DRIVE_BAY_Y + DRIVE_BAY_H;
    }

    static boolean isInEjectPinhole(double relX, double relY) {
        return relX >= EJECT_PIN_X - 1 && relX < EJECT_PIN_X + EJECT_PIN_W + 1
                && relY >= EJECT_PIN_Y - 1 && relY < EJECT_PIN_Y + EJECT_PIN_H + 1;
    }

    static MenuTabRect[] computeMenuTabs(Font font, int leftPos, int topPos, Component[] tabLabels) {
        int startX = leftPos + MENUBAR_X + 16 + font.width("McIntosh 128K") + 10;
        int tabY = topPos + MENUBAR_Y;
        MenuTabRect[] rects = new MenuTabRect[tabLabels.length];
        int cx = startX;
        for (int i = 0; i < tabLabels.length; i++) {
            int w = font.width(tabLabels[i]) + 10;
            rects[i] = new MenuTabRect(cx, tabY, w, MENUBAR_H, tabLabels[i]);
            cx += w + 2;
        }
        return rects;
    }

    static void renderChassisAndDesktop(GuiGraphics gui, Font font, int x, int y,
                                        MenuTabRect[] menuTabs, int activeTabIndex,
                                        int mouseX, int mouseY,
                                        String rightMenuStatus,
                                        Component appWindowTitle, boolean showCloseBox, boolean closeHovered,
                                        Component invWindowTitle,
                                        boolean sadActive, DriveBayAnimator driveAnim,
                                        boolean hasMedia, boolean driveHovered, boolean ejectHovered) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();

        // 1. Single full-frame blit of baked Macintosh 128K chassis + System 7 desktop & windows
        gui.blit(CHASSIS_TEX, x, y, 0, 0, GUI_WIDTH, GUI_HEIGHT, CHASSIS_TEX_W, CHASSIS_TEX_H);

        // 2. Dynamic System 7 Menu Bar labels & textured tab pills
        int mx = x + MENUBAR_X;
        int my = y + MENUBAR_Y;
        gui.drawString(font, "McIntosh 128K", mx + 16, my + 2, COL_INK, false);

        if (menuTabs != null) {
            for (int i = 0; i < menuTabs.length; i++) {
                MenuTabRect tab = menuTabs[i];
                boolean active = i == activeTabIndex;
                boolean hovered = tab.contains(mouseX, mouseY);
                if (active || hovered) {
                    MacClassicUi.blitNineSlice(gui, WIDGETS_TEX,
                            tab.x(), tab.y(), tab.w(), tab.h(),
                            active ? 106 : 124, 72, 16, 12, 3, 2, WIDGETS_TEX_W, WIDGETS_TEX_H);
                    gui.drawString(font, tab.label(), tab.x() + 5, tab.y() + 2, 0xFFFFFFFF, false);
                } else {
                    gui.drawString(font, tab.label(), tab.x() + 5, tab.y() + 2, COL_INK, false);
                }
                if (i + 1 < menuTabs.length) {
                    gui.blit(WIDGETS_TEX, tab.x() + tab.w() + 1, tab.y() + 3,
                            142, 72, 1, 6, WIDGETS_TEX_W, WIDGETS_TEX_H);
                }
            }
        }

        if (rightMenuStatus != null && !rightMenuStatus.isEmpty()) {
            int statusCol = sadActive ? COL_ALERT_RED : COL_INK;
            gui.drawString(font, rightMenuStatus,
                    mx + MENUBAR_W - font.width(rightMenuStatus) - 5, my + 2, statusCol, false);
        }

        // 3. Upper App Window close box sprite & centered title text knockouts over baked pinstripes
        if (showCloseBox) {
            gui.blit(WIDGETS_TEX, x + APP_WIN_X + 4, y + APP_WIN_Y + 1,
                    closeHovered ? 92 : 80, 72, 10, 10, WIDGETS_TEX_W, WIDGETS_TEX_H);
        }
        drawWindowTitleOverlay(gui, font, x + APP_WIN_X, y + APP_WIN_Y, APP_WIN_W, APP_TITLEBAR_H,
                appWindowTitle, showCloseBox);
        drawWindowTitleOverlay(gui, font, x + INV_WIN_X, y + INV_WIN_Y, INV_WIN_W, INV_TITLEBAR_H,
                invWindowTitle, false);

        // 4. Dark Sad Mac CRT card overlay inside lower-left status card when Sad Mac is active
        if (sadActive) {
            MacClassicUi.blitNineSlice(gui, WIDGETS_TEX,
                    x + STATUS_CARD_X, y + STATUS_CARD_Y, STATUS_CARD_W, STATUS_CARD_H,
                    36, 25, 24, 21, 3, 3, WIDGETS_TEX_W, WIDGETS_TEX_H);
        }

        // 5. Dynamic lower-right 3.5"/MO Drive Bay overlays (hover frame, LED, Slot 0 ring, eject pinhole)
        int bx = x + DRIVE_BAY_X;
        int by = y + DRIVE_BAY_Y;
        if (driveHovered) {
            MacClassicUi.blitNineSlice(gui, WIDGETS_TEX,
                    bx + 2, by + 2, DRIVE_BAY_W - 4, 30,
                    144, 160, 24, 24, 3, 3, WIDGETS_TEX_W, WIDGETS_TEX_H);
        }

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
        gui.blit(WIDGETS_TEX, bx + 6, y + DRIVE_SLIT_Y,
                48, 88 + ledRow * 6, 7, 4, WIDGETS_TEX_W, WIDGETS_TEX_H);

        int slotFrameU = sadActive ? 140 : (hasMedia ? 120 : (driveHovered ? 100 : 80));
        gui.blit(WIDGETS_TEX, x + MEDIA_SLOT_X - 1, y + MEDIA_SLOT_Y - 1,
                slotFrameU, 88, 18, 18, WIDGETS_TEX_W, WIDGETS_TEX_H);

        int pinU = (ejectHovered && hasMedia) ? 68 : 58;
        gui.blit(WIDGETS_TEX, x + EJECT_PIN_X, y + EJECT_PIN_Y,
                pinU, 88, EJECT_PIN_W, EJECT_PIN_H, WIDGETS_TEX_W, WIDGETS_TEX_H);
    }

    private static void drawWindowTitleOverlay(GuiGraphics gui, Font font,
                                               int wx, int wy, int ww, int titleH,
                                               Component title, boolean hasCloseBox) {
        if (title == null || title.getString().isEmpty()) return;
        int maxW = Math.max(24, ww - (hasCloseBox ? 44 : 20));
        String text = font.plainSubstrByWidth(title.getString(), maxW);
        int tw = font.width(text);
        int tx = wx + (ww - tw) / 2;
        gui.fill(tx - 4, wy + 1, tx + tw + 4, wy + titleH, COL_TITLEBAR_BG);
        int ty = wy + Math.max(1, (titleH - 7) / 2);
        gui.drawString(font, text, tx, ty, COL_INK, false);
    }

    static void drawInsetWhitePanel(GuiGraphics gui, int x, int y, int w, int h) {
        MacClassicUi.blitNineSlice(gui, WIDGETS_TEX, x, y, w, h,
                36, 0, 24, 24, 3, 3, WIDGETS_TEX_W, WIDGETS_TEX_H);
    }

    static void drawInsetPaperPanel(GuiGraphics gui, int x, int y, int w, int h) {
        MacClassicUi.blitNineSlice(gui, WIDGETS_TEX, x, y, w, h,
                62, 0, 24, 24, 3, 3, WIDGETS_TEX_W, WIDGETS_TEX_H);
    }

    static void drawLauncherCardFrame(GuiGraphics gui, int x, int y, int w, int h, boolean hovered) {
        // Sprite includes 1px bottom-right System 7 drop shadow
        MacClassicUi.blitNineSlice(gui, WIDGETS_TEX, x, y, w + 1, h + 1,
                116, hovered ? 34 : 0, 32, 32, 4, 4, WIDGETS_TEX_W, WIDGETS_TEX_H);
    }

    static void drawBlueprintCardIcon(GuiGraphics gui, int x, int y) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        gui.blit(WIDGETS_TEX, x, y, 0, 114, 36, 36, WIDGETS_TEX_W, WIDGETS_TEX_H);
    }

    static void drawMediaCardIcon(GuiGraphics gui, int x, int y) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        gui.blit(WIDGETS_TEX, x, y, 40, 114, 36, 36, WIDGETS_TEX_W, WIDGETS_TEX_H);
    }

    static void drawListRowBadge(GuiGraphics gui, int x, int y, ListBadgeKind kind, boolean selected) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        gui.blit(WIDGETS_TEX, x, y, kind.u, selected ? 172 : 160, 10, 10, WIDGETS_TEX_W, WIDGETS_TEX_H);
    }

    static void drawSwatchFrame(GuiGraphics gui, int swatchX, int swatchY,
                                boolean active, boolean selected, boolean hovered) {
        int u = !active ? 228 : (selected ? 206 : (hovered ? 184 : 162));
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        gui.blit(WIDGETS_TEX, swatchX - 1, swatchY - 1, u, 88, 20, 15, WIDGETS_TEX_W, WIDGETS_TEX_H);
    }

    static void drawHorizontalDivider(GuiGraphics gui, int x, int y, int width) {
        if (width <= 0) return;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        gui.blit(WIDGETS_TEX, x, y, width, 1, 172f, 160f, 16, 1, WIDGETS_TEX_W, WIDGETS_TEX_H);
    }

    static void drawVerticalDivider(GuiGraphics gui, int x, int y, int height) {
        if (height <= 0) return;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        gui.blit(WIDGETS_TEX, x, y, 1, height, 192f, 160f, 1, 16, WIDGETS_TEX_W, WIDGETS_TEX_H);
    }

    /** Mac OS 9 Platinum floating variant-picker popup frame (includes 2px right/bottom shadow). */
    static void drawPopupFrame(GuiGraphics gui, int x, int y, int w, int h) {
        MacClassicUi.blitNineSlice(gui, WIDGETS_TEX, x, y, w + 2, h + 2,
                0, 214, 32, 32, 5, 5, WIDGETS_TEX_W, WIDGETS_TEX_H);
    }

    /** Mac OS 9 Platinum recessed 18×18 popup slot (normal or lavender-blue hover). */
    static void drawPopupSlot(GuiGraphics gui, int x, int y, boolean hovered) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        gui.blit(WIDGETS_TEX, x, y, hovered ? 56 : 36, 214, 18, 18, WIDGETS_TEX_W, WIDGETS_TEX_H);
    }

    /**
     * Renders the Happy / Idle / Sad Mac face (or inserted media preview) + "McIntosh 128K" nameplate
     * + live status caption inside the lower-left status card ({@code x=14..122, y=176..252}).
     */
    static void renderStatusCardContent(GuiGraphics gui, Font font, int x, int y,
                                        MacClassicUi.FaceMood mood, String caption, String sadHexCode,
                                        long sadStartedMs, DriveBayAnimator drive) {
        int boxX = x + STATUS_CARD_X;
        int boxY = y + STATUS_CARD_Y;
        int centerX = boxX + STATUS_CARD_W / 2;

        int shakeX = 0;
        if (mood == MacClassicUi.FaceMood.SAD && sadStartedMs > 0L) {
            long elapsed = System.currentTimeMillis() - sadStartedMs;
            if (elapsed >= 0L && elapsed < 360L) {
                shakeX = ((elapsed / 45L) & 1L) == 0 ? -2 : 2;
            }
        }

        int spriteU;
        int spriteV;
        if (mood == MacClassicUi.FaceMood.SAD) {
            spriteU = 152;
            spriteV = 38;
        } else if (mood == MacClassicUi.FaceMood.HAPPY) {
            spriteU = 152;
            spriteV = 0;
        } else {
            boolean showQuestion = ((System.currentTimeMillis() / 650L) & 1L) == 0;
            spriteU = showQuestion ? 190 : 152;
            spriteV = 0;
        }

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        if (mood != MacClassicUi.FaceMood.SAD && drive.hasPreview()) {
            drive.medium.draw(gui, centerX - 20, boxY + 4, 40);
        } else {
            gui.blit(WIDGETS_TEX, centerX - 18 + shakeX, boxY + 6,
                    spriteU, spriteV, 36, 36, WIDGETS_TEX_W, WIDGETS_TEX_H);
        }

        if (mood == MacClassicUi.FaceMood.SAD) {
            String code = (sadHexCode == null || sadHexCode.isBlank()) ? "0F0003" : sadHexCode;
            gui.drawString(font, code, centerX - font.width(code) / 2, boxY + 46, 0xFFFF7A7A, false);
            String cap = font.plainSubstrByWidth(caption == null ? "SAD MAC" : caption, STATUS_CARD_W - 8);
            gui.drawString(font, cap, centerX - font.width(cap) / 2, boxY + 59, 0xFFF2ECEC, false);
        } else {
            String cap = font.plainSubstrByWidth(caption == null ? "" : caption, STATUS_CARD_W - 8);
            int capCol = mood == MacClassicUi.FaceMood.HAPPY ? COL_OK_GREEN : COL_MUTED_INK;
            gui.drawString(font, cap, centerX - font.width(cap) / 2, boxY + 49, capCol, false);
            // Rainbow badge is baked into mcintosh128k_chassis.png at (20, 242)
            gui.drawString(font, "McIntosh 128K", boxX + 16, boxY + STATUS_CARD_H - 10, 0xFF4A473F, false);
        }
    }

    /**
     * Scissor-clipped insert/eject/reject animation directly at the lower-right 3.5"/MO drive bay slit.
     */
    static void renderDriveAnimation(GuiGraphics gui, int x, int y, DriveBayAnimator anim) {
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
        int diskX = x + MEDIA_SLOT_X + 8 - diskW / 2;

        float offsetY;
        float alpha = 1.0f;
        int rattleX = 0;

        if (anim.isInserting()) {
            float moveT = Math.min(1.0f, progress / 0.80f);
            float eased = moveT * moveT * (3.0f - 2.0f * moveT);
            offsetY = 26.0f - eased * (26.0f + diskH);
            if (progress > 0.80f) {
                offsetY = -diskH - 2.0f;
            }
        } else if (anim.isEjecting()) {
            float kickT = Math.max(0.0f, (progress - 0.10f) / 0.90f);
            float inv = 1.0f - kickT;
            float eased = 1.0f - inv * inv * inv;
            offsetY = -diskH + eased * (diskH + 24.0f);
            if (progress > 0.82f) {
                alpha = Math.max(0.0f, 1.0f - (progress - 0.82f) / 0.18f);
            }
        } else {
            float wave = (float) Math.sin(progress * Math.PI);
            offsetY = 18.0f - wave * 12.0f;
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
                gui.blit(WIDGETS_TEX, drawX, drawY, 82, 114, diskW, diskH, WIDGETS_TEX_W, WIDGETS_TEX_H);
            } else {
                anim.medium.draw(gui, drawX, drawY, diskW);
            }
        } finally {
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            gui.disableScissor();
        }
    }

    /** Non-blocking classic System 7 Sad Mac alert banner near the top of the CRT. */
    static void renderSadMacBanner(GuiGraphics gui, Font font, int x, int y,
                                   Component message, String hexCode) {
        if (message == null || message.getString().isEmpty()) return;
        int bw = 300;
        int bh = 24;
        int bx = x + SCREEN_X + (SCREEN_W - bw) / 2;
        int by = y + MENUBAR_Y + MENUBAR_H + 5;

        gui.pose().pushPose();
        gui.pose().translate(0.0f, 0.0f, 350.0f);
        try {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            MacClassicUi.blitNineSlice(gui, WIDGETS_TEX, bx, by, bw + 1, bh + 1,
                    190, 38, 32, 24, 5, 5, WIDGETS_TEX_W, WIDGETS_TEX_H);
            gui.blit(WIDGETS_TEX, bx + 7, by + 7, 228, 0, 9, 10, WIDGETS_TEX_W, WIDGETS_TEX_H);

            String titleLine = "SAD MAC [" + (hexCode == null ? "0F0003" : hexCode) + "]  " + message.getString();
            String trimmed = font.plainSubstrByWidth(titleLine, bw - 26);
            gui.drawString(font, trimmed, bx + 20, by + 8, 0xFFFFFFFF, false);
        } finally {
            gui.pose().popPose();
        }
    }

    /** Texture-backed System 7 vertical scrollbar: arrow buttons, tiled dithered track, 9-slice thumb. */
    static void renderScrollbar(GuiGraphics gui, int x, int y, int h, int w,
                                int count, int visible, int offset) {
        int arrowH = 10;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();

        // Up & down arrow boxes (10x10)
        gui.blit(WIDGETS_TEX, x, y, 0, 88, Math.min(w, 10), arrowH, WIDGETS_TEX_W, WIDGETS_TEX_H);
        gui.blit(WIDGETS_TEX, x, y + h - arrowH, 12, 88, Math.min(w, 10), arrowH, WIDGETS_TEX_W, WIDGETS_TEX_H);

        // Tiled dithered track (10x16) between arrows
        int trackTop = y + arrowH;
        int trackBottom = y + h - arrowH;
        for (int ty = trackTop; ty < trackBottom; ty += 16) {
            int sliceH = Math.min(16, trackBottom - ty);
            gui.blit(WIDGETS_TEX, x, ty, 24, 88, Math.min(w, 10), sliceH, WIDGETS_TEX_W, WIDGETS_TEX_H);
        }

        // 9-slice thumb when scrollable
        int trackH = Math.max(8, trackBottom - trackTop);
        if (count > visible) {
            int thumbH = Math.max(8, trackH * visible / count);
            int maxOffset = Math.max(1, count - visible);
            int thumbY = trackTop + (trackH - thumbH) * Math.max(0, Math.min(offset, maxOffset)) / maxOffset;
            MacClassicUi.blitNineSlice(gui, WIDGETS_TEX,
                    x + 1, thumbY, Math.max(4, w - 2), thumbH,
                    36, 88, 8, 16, 2, 3, WIDGETS_TEX_W, WIDGETS_TEX_H);
        }
    }

    /** 9-slice Mac OS System 7 crisp rounded button with optional bold double-ring default border. */
    static final class Mac7Button extends Button {
        private final boolean defaultRing;

        Mac7Button(int x, int y, int width, int height, Component message, OnPress onPress, boolean defaultRing) {
            super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
            this.defaultRing = defaultRing;
        }

        @Override
        protected void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
            int bx = getX();
            int by = getY();
            int bw = getWidth();
            int bh = getHeight();

            boolean active = isActive();
            boolean hovered = active && isHoveredOrFocused();

            if (defaultRing) {
                MacClassicUi.blitNineSlice(gui, WIDGETS_TEX,
                        bx - 2, by - 2, bw + 4, bh + 4,
                        active ? 0 : 40, 48, 36, 20, 4, 4, WIDGETS_TEX_W, WIDGETS_TEX_H);
            }

            int btnV = !active ? 32 : (hovered ? 16 : 0);
            MacClassicUi.blitNineSlice(gui, WIDGETS_TEX,
                    bx, by, bw, bh,
                    0, btnV, 32, 16, 3, 3, WIDGETS_TEX_W, WIDGETS_TEX_H);

            int fg = !active ? COL_DISABLED_INK : (hovered ? 0xFFFFFFFF : COL_INK);
            Font font = Minecraft.getInstance().font;
            String label = font.plainSubstrByWidth(getMessage().getString(), Math.max(4, bw - 6));
            int tx = bx + (bw - font.width(label)) / 2;
            int ty = by + (bh - 7) / 2;
            gui.drawString(font, label, tx, ty, fg, false);
        }
    }

    /** Texture-backed Mac OS 7 11×11 square checkbox with crisp X check mark sprites. */
    static final class Mac7Checkbox extends AbstractButton {
        private static final int BOX_SIZE = 11;
        private boolean selected;
        private final Consumer<Boolean> onChange;

        Mac7Checkbox(int x, int y, int width, int height, Component label, boolean initial, Consumer<Boolean> onChange) {
            super(x, y, width, height, label);
            this.selected = initial;
            this.onChange = onChange;
        }

        boolean selected() {
            return selected;
        }

        void setSelected(boolean value) {
            this.selected = value;
        }

        @Override
        public void onPress() {
            selected = !selected;
            if (onChange != null) {
                onChange.accept(selected);
            }
        }

        @Override
        protected void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
            int bx = getX();
            int by = getY() + Math.max(0, (height - BOX_SIZE) / 2);
            boolean active = isActive();
            boolean hovered = active && isHoveredOrFocused();

            int u;
            if (!active) {
                u = selected ? 65 : 52;
            } else if (hovered) {
                u = selected ? 39 : 26;
            } else {
                u = selected ? 13 : 0;
            }
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            gui.blit(WIDGETS_TEX, bx, by, u, 72, BOX_SIZE, BOX_SIZE, WIDGETS_TEX_W, WIDGETS_TEX_H);

            Font font = Minecraft.getInstance().font;
            String text = font.plainSubstrByWidth(getMessage().getString(), Math.max(4, width - BOX_SIZE - 4));
            gui.drawString(font, text, bx + BOX_SIZE + 4, getY() + (height - 7) / 2,
                    active ? COL_INK : COL_DISABLED_INK, false);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
        }
    }

    /** 9-slice texture-backed Mac OS 7 recessed text field (normal, focused, disabled). */
    static final class Mac7EditBox extends EditBox {
        Mac7EditBox(Font font, int x, int y, int width, int height, Component message) {
            super(font, x, y, width, height, message);
            setBordered(false);
            setTextShadow(false);
            setTextColor(COL_INK);
            setTextColorUneditable(COL_MUTED_INK);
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
            boolean editable = this.active;
            boolean focused = editable && this.isFocused();

            int v = !editable ? 36 : (focused ? 18 : 0);
            MacClassicUi.blitNineSlice(gui, WIDGETS_TEX,
                    getX(), getY(), width, height,
                    88, v, 24, 16, 3, 3, WIDGETS_TEX_W, WIDGETS_TEX_H);

            int padY = Math.max(2, (height - 8) / 2);
            gui.pose().pushPose();
            gui.pose().translate(4.0f, padY, 0.0f);
            super.renderWidget(gui, mouseX, mouseY, partialTick);
            gui.pose().popPose();
        }
    }

    /**
     * Tracks 3.5&quot;/MO drive insert, eject, and reject animations + Sad Mac state for
     * {@link McIntosh128KScreen} without duplicating vanilla lever clicks over world drive audio.
     */
    static final class DriveBayAnimator {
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
            } else {
                mode = Mode.EJECTING;
                animDurationMs = EJECT_DURATION_MS;
            }
        }

        void triggerUnsupportedReject(Component message, String hexCode) {
            long now = System.currentTimeMillis();
            this.mode = Mode.REJECTING;
            this.animStartMs = now;
            this.animDurationMs = REJECT_DURATION_MS;
            this.sadStartMs = now;
            this.sadUntilMs = now + SAD_DURATION_MS;
            this.sadHexCode = hexCode == null ? "0F0003" : hexCode;
            this.sadMessage = message == null ? Component.empty() : message;
            MacClassicUi.playSadMacBeep();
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
}
