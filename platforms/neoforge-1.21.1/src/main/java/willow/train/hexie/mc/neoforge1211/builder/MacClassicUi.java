package willow.train.hexie.mc.neoforge1211.builder;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.builder.carrier.StorageMediaRef;

/**
 * Texture-backed Macintosh 128K / Mac OS System 7.6 classic UI toolkit for {@link BlueprintTableScreen}:
 * <ul>
 *   <li>{@code textures/gui/builder/mac128k_chassis.png} (348×264): warm putty-beige casing, recessed CRT
 *       bezel, System 7.6 menu bar, 1-bit dithered desktop, pinstripe windows, inventory slots, and 3.5&quot; drive bay;</li>
 *   <li>{@code textures/gui/builder/mac128k_widgets.png} (256×128): 9-slice System 7.6 buttons &amp; default
 *       double-ring, scrollbar arrows/thumb, LEDs, eject pinhole, Happy/Idle/Sad Mac faces, and 3.5&quot; media disks;</li>
 *   <li>Scissor-clipped 3.5&quot; floppy / magneto-optical disc insert (&quot;吸入&quot;), eject (&quot;弹出&quot;), and reject animations.</li>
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

        // 1. Blit full Macintosh 128K chassis + System 7.6 desktop texture
        gui.blit(CHASSIS_TEX, x, y, 0, 0, GUI_WIDTH, GUI_HEIGHT, CHASSIS_TEX_W, CHASSIS_TEX_H);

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

        // 3. Window title text knockouts centered cleanly over the baked pinstripes
        drawWindowTitleOverlay(gui, font, x + APP_WIN_X, y + APP_WIN_Y, APP_WIN_W, 11, appWindowTitle);
        drawWindowTitleOverlay(gui, font, x + INV_WIN_X, y + INV_WIN_Y, INV_WIN_W, 9, invWindowTitle);

        // 4. Dark CRT backdrop inside left companion card when Sad Mac is active
        if (sadActive) {
            gui.fill(x + STATUS_BOX_X + 1, y + STATUS_BOX_Y + 1,
                    x + STATUS_BOX_X + STATUS_BOX_W - 1, y + STATUS_BOX_Y + STATUS_BOX_H - 1,
                    0xFF1A1616);
        }

        // 5. Lower-left nameplate text beside baked rainbow badge
        gui.drawString(font, "CRH 128K", x + 42, y + 226, 0xFF4A473F, false);
        gui.drawString(font, "System 7.6", x + 42, y + 236, 0xFF757166, false);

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

    /** Renders the textured System 7.6 vertical scrollbar (arrows + 9-slice thumb from {@code mac128k_widgets.png}). */
    static void renderScrollbar(GuiGraphics gui, int sbx, int ly, int listH, int scrollW,
                                int totalItems, int visibleRows, int scrollOffset) {
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();

        // Track fill + left separator
        gui.fill(sbx, ly + 1, sbx + scrollW - 1, ly + listH - 1, 0xFFE2E2DE);
        gui.fill(sbx, ly, sbx + 1, ly + listH, COL_INK);

        // Up & Down arrow button sprites (10x10 at 36,0 and 36,12)
        gui.blit(WIDGETS_TEX, sbx, ly, 36, 0, 10, 10, WIDGETS_TEX_W, WIDGETS_TEX_H);
        gui.blit(WIDGETS_TEX, sbx, ly + listH - 10, 36, 12, 10, 10, WIDGETS_TEX_W, WIDGETS_TEX_H);

        // 9-slice scroll thumb sprite (8x12 at 36,24)
        int trackTop = ly + 11;
        int trackH = listH - 22;
        if (trackH > 6 && totalItems > visibleRows) {
            int maxScroll = Math.max(1, totalItems - visibleRows);
            int thumbH = Math.max(6, trackH * visibleRows / totalItems);
            int thumbY = trackTop + (trackH - thumbH) * scrollOffset / maxScroll;
            blitNineSlice(gui, WIDGETS_TEX,
                    sbx + 1, thumbY, Math.max(4, scrollW - 2), thumbH,
                    36, 24, 8, 12, 2, 2, WIDGETS_TEX_W, WIDGETS_TEX_H);
        }
    }

    /**
     * Renders our pixel-art Macintosh status face sprite from {@code mac128k_widgets.png} inside
     * the left CRT companion card (Happy Mac, blinking Idle '?' Mac, or shaking Sad Mac with hex code).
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

        int spriteU;
        if (mood == FaceMood.SAD) {
            spriteU = 172;
        } else if (mood == FaceMood.HAPPY) {
            spriteU = 96;
        } else {
            spriteU = ((System.currentTimeMillis() / 650L) & 1L) == 0 ? 134 : 96;
        }

        int artX = centerX - 18 + shakeX;
        int artY = boxY + 6;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        gui.blit(WIDGETS_TEX, artX, artY, spriteU, 0, 36, 36, WIDGETS_TEX_W, WIDGETS_TEX_H);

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
     * Renders the scissor-clipped textured 3.5&quot; floppy / magneto-optical disc insert (&quot;吸入&quot;),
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
        int diskW = 46;
        int diskH = 40;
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
        int diskU = anim.isRejecting() ? 96 : (anim.isMagnetoOpticalDisc() ? 48 : 0);

        int screenW = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int screenH = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        gui.enableScissor(0, slitCenterY, screenW, screenH);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, alpha);
        try {
            gui.blit(WIDGETS_TEX, drawX, drawY, diskU, 76, diskW, diskH, WIDGETS_TEX_W, WIDGETS_TEX_H);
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
        private boolean hadMedia;
        private boolean lastWasMagnetoOpticalDisc;

        private Mode mode = Mode.IDLE;
        private long animStartMs;
        private long animDurationMs;
        private boolean animMagnetoOpticalDisc;

        private long sadStartMs;
        private long sadUntilMs;
        private String sadHexCode = "0F0003";
        private Component sadMessage = Component.empty();

        void observe(ItemStack currentMedia) {
            boolean hasNow = currentMedia != null && !currentMedia.isEmpty();
            boolean isMoDisc = hasNow
                    && currentMedia.getItem() instanceof HarmonyMediaItem m
                    && m.mediaKind() == StorageMediaRef.MediaKind.MAGNETO_OPTICAL_DISC;
            if (!initialized) {
                initialized = true;
                hadMedia = hasNow;
                lastWasMagnetoOpticalDisc = isMoDisc;
                return;
            }
            if (!hadMedia && hasNow) {
                startInsert(isMoDisc);
                clearSadMac();
            } else if (hadMedia && !hasNow) {
                startEject(lastWasMagnetoOpticalDisc);
            }
            hadMedia = hasNow;
            if (hasNow) {
                lastWasMagnetoOpticalDisc = isMoDisc;
            }
        }

        void startInsert(boolean magnetoOpticalDisc) {
            this.mode = Mode.INSERTING;
            this.animStartMs = System.currentTimeMillis();
            this.animDurationMs = INSERT_DURATION_MS;
            this.animMagnetoOpticalDisc = magnetoOpticalDisc;
            playInsertSound();
        }

        void startEject(boolean magnetoOpticalDisc) {
            this.mode = Mode.EJECTING;
            this.animStartMs = System.currentTimeMillis();
            this.animDurationMs = EJECT_DURATION_MS;
            this.animMagnetoOpticalDisc = magnetoOpticalDisc;
            playEjectSound();
        }

        void triggerUnsupportedReject(ItemStack attempted, Component message, String hexCode) {
            long now = System.currentTimeMillis();
            this.mode = Mode.REJECTING;
            this.animStartMs = now;
            this.animDurationMs = REJECT_DURATION_MS;
            this.animMagnetoOpticalDisc = attempted != null
                    && attempted.getItem() instanceof HarmonyMediaItem m
                    && m.mediaKind() == StorageMediaRef.MediaKind.MAGNETO_OPTICAL_DISC;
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
        boolean isMagnetoOpticalDisc() { return animMagnetoOpticalDisc; }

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

    /** 9-slice textured Mac OS System 7.6 crisp rounded button with optional bold default double-ring. */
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

            boolean active = isActive();
            boolean hovered = active && isHoveredOrFocused();

            // Optional Mac OS bold double-ring texture (36x20 at 0,48 active / 40,48 disabled)
            if (defaultRing) {
                blitNineSlice(gui, WIDGETS_TEX,
                        bx - 2, by - 2, bw + 4, bh + 4,
                        active ? 0 : 40, 48, 36, 20, 3, 3, WIDGETS_TEX_W, WIDGETS_TEX_H);
            }

            // 9-slice classic button texture (32x16 at 0,0 normal / 0,16 hover / 0,32 disabled)
            int btnV = !active ? 32 : (hovered ? 16 : 0);
            blitNineSlice(gui, WIDGETS_TEX,
                    bx, by, bw, bh,
                    0, btnV, 32, 16, 3, 3, WIDGETS_TEX_W, WIDGETS_TEX_H);

            int fg = !active ? 0xFF8C8C88 : (hovered ? 0xFFFFFFFF : COL_INK);
            Font font = Minecraft.getInstance().font;
            String label = font.plainSubstrByWidth(getMessage().getString(), Math.max(4, bw - 6));
            int tx = bx + (bw - font.width(label)) / 2;
            int ty = by + (bh - 7) / 2;
            gui.drawString(font, label, tx, ty, fg, false);
        }
    }
}
