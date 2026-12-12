package willow.train.hexie.mc.neoforge1211.builder;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;
import willow.train.hexie.builder.carrier.MediaMotion;

/**
 * Texture-backed pixel-art iMac G3 (Rev. A/B Bondi Blue — frosted ribbed snow-white front mask,
 * translucent turquoise-cyan rear shell shoulders, dual round turquoise speakers, dual headphone
 * jacks, centered cyan pill tray-loading optical drive, frosted white power button, cyan tilt bar)
 * &amp; Mac OS X 10.1 Puma (Aqua) UI toolkit for {@link BlueprintTableScreen}:
 * <ul>
 *   <li>{@code textures/gui/builder/imac_g3_chassis.png} (348×264): complete iMac G3 front chassis,
 *       Aqua Blue wave desktop, Aqua windows with traffic lights, frosted Dock shelf, and optical cavity;</li>
 *   <li>{@code textures/gui/builder/imac_g3_widgets.png} (256×192): 9-slice Aqua gel pill buttons,
 *       Aqua value boxes, eject pill button, 4-state power button &amp; LEDs, mini iMac Happy/Idle/Sad
 *       faces, closed cyan optical pill bezel, sliding optical tray sled, and animated iridescent discs.</li>
 * </ul>
 */
final class IMacG3AquaUi {
    static final ResourceLocation CHASSIS_TEX =
            ResourceLocation.fromNamespaceAndPath("hexie", "textures/gui/builder/imac_g3_chassis.png");
    private static final ResourceLocation MEDIA_TEX =
            ResourceLocation.fromNamespaceAndPath("hexie", "textures/gui/builder/media_tray.png");
    static final ResourceLocation WIDGETS_TEX =
            ResourceLocation.fromNamespaceAndPath("hexie", "textures/gui/builder/imac_g3_widgets.png");
    private static final int CHASSIS_TEX_W = 348;
    private static final int CHASSIS_TEX_H = 264;
    private static final int WIDGETS_TEX_W = 256;
    private static final int WIDGETS_TEX_H = 192;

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

    // Centered Tray-Loading Optical Drive Bay on the frosted-white iMac G3 chin
    static final int TRAY_BAY_X = 88;
    static final int TRAY_BAY_Y = 224;
    static final int TRAY_BAY_W = 172;
    static final int TRAY_BAY_H = 22;

    static final int TRAY_SLOT_X = 166;
    static final int TRAY_SLOT_Y = 227;

    static final int TRAY_OPEN_BTN_X = 236;
    static final int TRAY_OPEN_BTN_Y = 230;
    static final int TRAY_OPEN_BTN_W = 18;
    static final int TRAY_OPEN_BTN_H = 10;

    // Semantic Aqua text & status accent colors paired with the texture palette
    static final int COL_CYAN_GLOSS = 0xFF8EF4FF;
    static final int COL_AQUA_INK = 0xFF18222E;
    static final int COL_AQUA_MUTED = 0xFF566678;
    static final int COL_AQUA_OK = 0xFF1A7F37;
    static final int COL_AQUA_ALERT = 0xFFD1242F;

    enum FaceMood {
        IDLE,
        HAPPY,
        SAD
    }

    private IMacG3AquaUi() {}

    static boolean isInTrayBay(double relX, double relY) {
        return relX >= TRAY_BAY_X && relX < TRAY_BAY_X + TRAY_BAY_W
                && relY >= TRAY_BAY_Y - 2 && relY < TRAY_BAY_Y + TRAY_BAY_H + 4;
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
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();

        // 1. Blit full iMac G3 Bondi Blue chassis + Mac OS X 10.1 Aqua desktop texture
        gui.blit(CHASSIS_TEX, x, y, 0, 0, GUI_WIDTH, GUI_HEIGHT, CHASSIS_TEX_W, CHASSIS_TEX_H);

        // 2. Dynamic Aqua Menu Bar text
        int sx = x + SCREEN_X;
        int sy = y + SCREEN_Y;
        gui.drawString(font, appMenuTitle, sx + 16, sy + 2, COL_AQUA_INK, false);
        int menuNextX = sx + 22 + font.width(appMenuTitle);
        if (menuNextX + 74 < sx + SCREEN_W - 72) {
            gui.drawString(font, "File  Edit  Drive", menuNextX, sy + 2, COL_AQUA_MUTED, false);
        }
        if (rightMenuStatus != null && !rightMenuStatus.isEmpty()) {
            int statusCol = sadActive ? COL_AQUA_ALERT : 0xFF1858A8;
            gui.drawString(font, rightMenuStatus,
                    sx + SCREEN_W - font.width(rightMenuStatus) - 5, sy + 2, statusCol, false);
        }

        // 3. Dynamic Aqua window titles centered in title bars
        drawAquaTitleOverlay(gui, font, x + APP_WIN_X, y + APP_WIN_Y, APP_WIN_W, 11, appWindowTitle);
        drawAquaTitleOverlay(gui, font, x + INV_WIN_X, y + INV_WIN_Y, INV_WIN_W, 9, invWindowTitle);

        // 4. Dark CRT backdrop inside left companion card when Sad Mac is active
        if (sadActive) {
            gui.fill(x + STATUS_BOX_X + 1, y + STATUS_BOX_Y + 1,
                    x + STATUS_BOX_X + STATUS_BOX_W - 1, y + STATUS_BOX_Y + STATUS_BOX_H - 1,
                    0xFF1C171B);
        }

        // 5. Centered "iMac" wordmark directly under CRT screen
        String brand = "iBuild";
        gui.drawString(font, brand, x + (GUI_WIDTH - font.width(brand)) / 2, y + 214, 0xFF4F5A64, false);

        // 6. Dynamic Center Tray-Loading Optical Drive Bay overlays
        int bx = x + TRAY_BAY_X;
        int by = y + TRAY_BAY_Y;
        boolean trayVisibleOpen = trayAnim.isOpenOrOpening() || trayAnim.isClosing();
        if (!trayVisibleOpen) {
            // Blit closed glossy cyan pill optical bezel (172x22 at 0,84 normal / 0,108 hover)
            gui.blit(WIDGETS_TEX, bx, by, 0, trayHovered ? 108 : 84,
                    TRAY_BAY_W, TRAY_BAY_H, WIDGETS_TEX_W, WIDGETS_TEX_H);

            // Dynamic Slot 0 status ring inside center window cutout
            int ringCol = sadActive ? 0xFFFF5252 : (hasMedia ? 0xFF7AF29B : COL_CYAN_GLOSS);
            gui.renderOutline(x + TRAY_SLOT_X - 2, y + TRAY_SLOT_Y - 2, 20, 20, ringCol);
        }

        long now = System.currentTimeMillis();
        // Optical Activity LED sprite (5x4 at x=86, y=0/6/12/18: off, green, amber, red)
        int ledIdx = 0;
        if (sadActive || trayAnim.isRejecting()) {
            ledIdx = ((now / 120L) & 1L) == 0 ? 3 : 0;
        } else if (trayAnim.isMoving()) {
            ledIdx = ((now / 85L) & 1L) == 0 ? 2 : 0;
        } else if (hasMedia) {
            ledIdx = 1;
        }
        gui.blit(WIDGETS_TEX, bx + 8, by + 9, 86, ledIdx * 6, 5, 4, WIDGETS_TEX_W, WIDGETS_TEX_H);

        // Right physical Open/Close Tray Eject Pill Button ("⏏", 18x10 at 46,0 normal / 46,12 hover)
        gui.blit(WIDGETS_TEX, x + TRAY_OPEN_BTN_X, y + TRAY_OPEN_BTN_Y,
                46, ejectBtnHovered ? 12 : 0, TRAY_OPEN_BTN_W, TRAY_OPEN_BTN_H, WIDGETS_TEX_W, WIDGETS_TEX_H);

        // 7. Frosted white circular Power Button with glowing LED state (12x12 at 68, 0/14/28/42)
        int powerIdx = 0;
        if (sadActive || trayAnim.isRejecting()) {
            powerIdx = ((now / 120L) & 1L) == 0 ? 3 : 0;
        } else if (trayAnim.isMoving()) {
            powerIdx = ((now / 90L) & 1L) == 0 ? 2 : 0;
        } else if (hasMedia) {
            powerIdx = 1;
        }
        gui.blit(WIDGETS_TEX, x + 281, y + 229, 68, powerIdx * 14, 12, 12, WIDGETS_TEX_W, WIDGETS_TEX_H);
    }

    private static void drawAquaTitleOverlay(GuiGraphics gui, Font font,
                                             int wx, int wy, int ww, int titleH, Component title) {
        if (title == null || title.getString().isEmpty()) return;
        String text = font.plainSubstrByWidth(title.getString(), ww - 62);
        int tw = font.width(text);
        int tx = wx + (ww - tw) / 2;
        int ty = wy + Math.max(1, (titleH - 7) / 2);
        gui.drawString(font, text, tx, ty, COL_AQUA_INK, false);
    }

    /** 9-slice textured Aqua numeric value readout box (24x14 at 0,66). */
    static void renderScrollbar(GuiGraphics gui, int x, int y, int h, int w,
                                int count, int visible, int offset) {
        gui.fill(x, y, x + w, y + h, 0xFFD8EAF7);
        gui.renderOutline(x, y, w, h, 0xFF7998B9);
        int track = h - 22;
        int thumb = Math.max(6, track * visible / Math.max(visible, count));
        int top = y + 11 + (track - thumb) * offset / Math.max(1, count - visible);
        gui.fill(x + 1, top, x + w - 1, top + thumb, 0xFF2589D0);
        gui.fill(x + 2, top + 1, x + 4, top + thumb - 1, 0xFF87E4FF);
        for (int i = 0; i < 3; ++i) {
            int mid = x + w / 2;
            gui.fill(mid - i, y + 3 + i, mid + i + 1, y + 4 + i, COL_AQUA_INK);
            gui.fill(mid - i, y + h - 4 - i, mid + i + 1, y + h - 3 - i, COL_AQUA_INK);
        }
    }

    static void drawAquaValueBox(GuiGraphics gui, int x, int y, int w, int h) {
        MacClassicUi.blitNineSlice(gui, WIDGETS_TEX,
                x, y, w, h,
                0, 66, 24, 14, 2, 2, WIDGETS_TEX_W, WIDGETS_TEX_H);
    }

    /** Renders the pixel-art mini iMac G3 status face sprite (36x36 at x=104/142/180, y=0). */
    static void renderIMacStatusFace(GuiGraphics gui, Font font, int x, int y,
                                     FaceMood mood, String caption, String sadHexCode, long sadStartedMs, OpticalTrayAnimator drive) {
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
            spriteU = 180;
        } else if (mood == FaceMood.HAPPY) {
            spriteU = 104;
        } else {
            spriteU = ((System.currentTimeMillis() / 650L) & 1L) == 0 ? 142 : 104;
        }

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        if (mood != FaceMood.SAD && drive.hasPreview()) {
            drive.drawMedium(gui, centerX - 24, boxY + 1, 48, 48);
        } else {
            gui.blit(WIDGETS_TEX, centerX - 18 + shakeX, boxY + 5,
                    spriteU, 0, 36, 36, WIDGETS_TEX_W, WIDGETS_TEX_H);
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

        // Mini Sad Mac banner sprite (9x10 at 86, 30)
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        gui.blit(WIDGETS_TEX, bx + 7, by + 7, 86, 30, 9, 10, WIDGETS_TEX_W, WIDGETS_TEX_H);

        String titleLine = "SAD MAC [" + (hexCode == null ? "0F0003" : hexCode) + "]  " + message.getString();
        String trimmed = font.plainSubstrByWidth(titleLine, bw - 26);
        gui.drawString(font, trimmed, bx + 20, by + 8, 0xFFFFFFFF, false);
    }

    /**
     * Renders the textured pixel-art tray-loading optical drive sled sliding OUT (open) and IN (close),
     * clipped cleanly below the top optical bay edge so it physically emerges from inside the iMac G3.
     */
    static void renderOpticalTrayOverlay(GuiGraphics gui, int x, int y, OpticalTrayAnimator anim, boolean hasMedia) {
        float ext = anim.extension();
        if (ext <= 0.01f && !anim.isRejecting()) return;

        int bayTopY = y + TRAY_BAY_Y + 2;
        int sledW = 136;
        int sledH = 28;
        int sledX = x + TRAY_BAY_X + 12;

        int rattleX = 0;
        if (anim.isRejecting()) {
            rattleX = ((int) (anim.animProgress() * 16.0f) & 1) == 0 ? -2 : 2;
        }

        float slideY = -26.0f + ext * (26.0f + 16.0f);
        int drawX = sledX + rattleX;
        int drawY = Math.round(bayTopY + slideY);

        int screenW = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int screenH = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        gui.enableScissor(0, bayTopY, screenW, screenH);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        try {
            // Sliding optical tray sled sprite (136x28 at 0, 136)
            gui.blit(WIDGETS_TEX, drawX, drawY, 0, 136, sledW, sledH, WIDGETS_TEX_W, WIDGETS_TEX_H);

            if (anim.showDiscOnTray(hasMedia)) {
                if (anim.isRejecting()) {
                    gui.blit(WIDGETS_TEX, drawX + 43, drawY, 194, 156, 50, 18, WIDGETS_TEX_W, WIDGETS_TEX_H);
                } else {
                    anim.drawMedium(gui, drawX + 60, drawY + 2, 16, 16);
                }
            }
        } finally {
            gui.disableScissor();
        }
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

    static final class OpticalTrayAnimator {
        private static final long OPEN_MS = 460L;
        private static final long CLOSE_MS = 480L;
        private static final long REJECT_MS = 420L;
        private static final long SAD_DURATION_MS = 3800L;

        private enum State { CLOSED, OPENING, OPEN, CLOSING, REJECTING }

        private boolean initialized;
        private boolean hadMedia;
        private int lastTile, animationTile;
        private long insertedAt, ejectedAt;
        private float travel, travelAtEject;
        private int frame;

        // Sample once for the status panel, slot and moving tray. No per-tick work or item mutation.
        void sample() {
            updateState();
            if (!hasPreview()) return;
            long now = Util.getMillis();
            frame = MediaMotion.tableFrame(now - insertedAt);
            travel = hadMedia ? MediaMotion.slide(now - insertedAt)
                    : travelAtEject * (1 - MediaMotion.slide(now - ejectedAt));
        }

        boolean hasPreview() {
            return hadMedia || (state == State.OPENING && discPresentDuringAnim);
        }

        void drawMedium(GuiGraphics gui, int x, int y, int width, int height) {
            int variant = isMoving() ? animationTile : lastTile;
            if (variant < 0) return;
            boolean disc = variant >= 128;
            int accent = (variant >> 5) & 3;
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            layer(gui, x, y, width, height, (disc ? 32 : 0) + (variant & 31));
            layer(gui, x, y, width, height, (disc ? 74 + accent * MediaMotion.FRAMES : 64) + frame);
            int step = Math.round(2 * travel);
            layer(gui, x, y, width, height, 114 + step * 12 + (disc ? 4 + (variant & 7) : accent));
        }

        private static void layer(GuiGraphics gui, int x, int y, int w, int h, int tile) {
            gui.blit(MEDIA_TEX, x, y, w, h, tile % 16 * 16f, tile / 16 * 16f,
                    16, 16, 256, 160);
        }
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
            if (hasNow) {
                int tile = NeoForgeMediaItemCodec.variant(currentMedia);
                if (!hadMedia || (tile >= 128) != (lastTile >= 128)) insertedAt = Util.getMillis();
                lastTile = tile;
                if (state == State.CLOSING) animationTile = tile;
            } else if (hadMedia) {
                ejectedAt = Util.getMillis();
                travelAtEject = MediaMotion.slide(ejectedAt - insertedAt);
            }
            if (!initialized) {
                initialized = true;
                hadMedia = hasNow;
                if (hasNow) {
                    state = State.CLOSED;
                    discPresentDuringAnim = true;
                } else {
                    startOpen(false, false);
                }
                return;
            }
            if (!hadMedia && hasNow) {
                startClose(true);
                clearSadMac();
            } else if (hadMedia && !hasNow) {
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
            this.animationTile = lastTile;
            if (withSound) playTrayOpenSound();
        }

        void startClose(boolean showDisc) {
            this.state = State.CLOSING;
            this.animStartMs = System.currentTimeMillis();
            this.animDurationMs = CLOSE_MS;
            this.discPresentDuringAnim = showDisc;
            this.animationTile = lastTile;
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

        float extension() {
            updateState();
            return switch (state) {
                case CLOSED -> 0.0f;
                case OPEN -> 1.0f;
                case OPENING -> {
                    float t = animProgress();
                    float inv = 1.0f - t;
                    yield 1.0f - inv * inv * inv;
                }
                case CLOSING -> {
                    float t = animProgress();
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

    /** 9-slice textured Mac OS X 10.1 Puma Aqua Gel Pill button (pulsing blue default or pearl standard). */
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

            int pillV;
            int textCol;
            if (!active) {
                pillV = 48;
                textCol = 0xFF8B99A8;
            } else if (useBlueGel) {
                boolean pulseBright = hovered || ((System.currentTimeMillis() / 520L) & 1L) == 0;
                pillV = pulseBright ? 16 : 32;
                textCol = 0xFFFFFFFF;
            } else {
                pillV = 0;
                textCol = COL_AQUA_INK;
            }

            MacClassicUi.blitNineSlice(gui, WIDGETS_TEX,
                    bx, by, bw, bh,
                    0, pillV, 40, 16, 4, 4, WIDGETS_TEX_W, WIDGETS_TEX_H);

            Font font = Minecraft.getInstance().font;
            String label = font.plainSubstrByWidth(getMessage().getString(), Math.max(4, bw - 6));
            int tx = bx + (bw - font.width(label)) / 2;
            int ty = by + (bh - 7) / 2;
            gui.drawString(font, label, tx, ty, textCol, false);
        }
    }
}
