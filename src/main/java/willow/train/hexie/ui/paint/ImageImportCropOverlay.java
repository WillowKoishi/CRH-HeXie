package willow.train.hexie.ui.paint;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import java.awt.FileDialog;
import java.awt.Frame;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Path;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;

/**
 * Interactive local image import & free-pan 3x3 (9-tile) crop overlay for Free Paint:
 * - Displays a 3x3 grid of tiles around the active crop region (center tile = exact cropped selection;
 *   8 surrounding tiles = dimmed context preview for precise alignment without entering the final crop).
 * - Supports both square faces (16x16 / 32x32) and rectangular side faces (e.g. 16x2 or 4x32 depending on thickness).
 * - Uses a GL_NEAREST {@link DynamicTexture} for ultra-smooth 60fps panning & zooming of large source images.
 */
final class ImageImportCropOverlay implements AutoCloseable {
    private static final int STAGE_W = 240;
    private static final int STAGE_H = 186;

    private final int x, y, width, height;
    private final int targetW, targetH;
    private final int srcWidth, srcHeight;
    private final int[] srcArgb;
    private final Consumer<CropResult> onConfirm;
    private final Runnable onCancel;

    record CropResult(int width, int height, int[] argbPixels, boolean compositeAlpha) {}

    private double cropOffsetX;
    private double cropOffsetY;
    private double scale = 1.0;
    private boolean compositeAlpha = false;
    private boolean dragging = false;
    private double dragStartMouseX, dragStartMouseY;
    private double dragStartOffX, dragStartOffY;

    // 3x3 grid layout inside stage: center tile is [centerX..centerX+tileW] x [centerY..centerY+tileH]
    private final int stageX, stageY;
    private final int gridX, gridY, gridW, gridH;
    private final int tileW, tileH;
    private final int centerX, centerY;
    private final double pxPerTargetW, pxPerTargetH;

    private DynamicTexture previewTexture;
    private ResourceLocation previewLocation;
    private int previewTexW, previewTexH;
    private boolean previewDirty = true;

    ImageImportCropOverlay(int screenW, int screenH, int targetW, int targetH, BufferedImage img,
                           Consumer<CropResult> onConfirm, Runnable onCancel) {
        this.width = 296;
        this.height = 286;
        this.x = Math.max(4, (screenW - width) / 2);
        this.y = Math.max(4, (screenH - height) / 2);
        this.targetW = Math.max(1, targetW);
        this.targetH = Math.max(1, targetH);
        this.srcWidth = img.getWidth();
        this.srcHeight = img.getHeight();
        this.srcArgb = new int[srcWidth * srcHeight];
        img.getRGB(0, 0, srcWidth, srcHeight, srcArgb, 0, srcWidth);
        this.onConfirm = onConfirm;
        this.onCancel = onCancel;

        this.stageX = x + (width - STAGE_W) / 2;
        this.stageY = y + 24;

        // Compute 3x3 tile pixel size while preserving targetW : targetH aspect ratio
        double cellScale = Math.min((STAGE_W - 12.0) / (3.0 * this.targetW), (STAGE_H - 12.0) / (3.0 * this.targetH));
        this.tileW = Math.max(6, (int) Math.floor(this.targetW * cellScale));
        this.tileH = Math.max(6, (int) Math.floor(this.targetH * cellScale));
        this.gridW = this.tileW * 3;
        this.gridH = this.tileH * 3;
        this.gridX = stageX + (STAGE_W - gridW) / 2;
        this.gridY = stageY + (STAGE_H - gridH) / 2;
        this.centerX = gridX + tileW;
        this.centerY = gridY + tileH;
        this.pxPerTargetW = (double) tileW / (double) this.targetW;
        this.pxPerTargetH = (double) tileH / (double) this.targetH;

        // Start cleanly fitted so the player immediately sees the whole image centered inside the 3x3 crop frame
        double fitScale = Math.min((double) this.targetW / srcWidth, (double) this.targetH / srcHeight);
        this.scale = Math.max(0.01, Math.min(8.0, fitScale));
        this.cropOffsetX = (srcWidth - this.targetW / this.scale) * 0.5;
        this.cropOffsetY = (srcHeight - this.targetH / this.scale) * 0.5;
    }

    static void openFilePickerAsync(Consumer<BufferedImage> onLoaded, Consumer<String> onError) {
        Thread picker = new Thread(() -> {
            String picked = null;
            try {
                picked = pickWithTinyFd();
            } catch (Throwable t) {
                picked = pickWithAwtFallback();
            }
            if (picked == null || picked.isBlank()) return;
            File f = new File(picked.trim());
            if (!f.isFile()) {
                Minecraft.getInstance().execute(() -> onError.accept("File not found"));
                return;
            }
            try {
                BufferedImage img = ImageIO.read(f);
                if (img == null || img.getWidth() <= 0 || img.getHeight() <= 0) {
                    Minecraft.getInstance().execute(() -> onError.accept("Unsupported image"));
                    return;
                }
                Minecraft.getInstance().execute(() -> onLoaded.accept(img));
            } catch (Throwable ex) {
                Minecraft.getInstance().execute(() -> onError.accept("Failed to read image"));
            }
        }, "HeXie-FreePaint-FilePicker");
        picker.setDaemon(true);
        picker.start();
    }

    private static String pickWithTinyFd() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer filters = stack.mallocPointer(4);
            filters.put(stack.UTF8("*.png"));
            filters.put(stack.UTF8("*.jpg"));
            filters.put(stack.UTF8("*.jpeg"));
            filters.put(stack.UTF8("*.bmp"));
            filters.flip();
            return TinyFileDialogs.tinyfd_openFileDialog(
                    Component.translatable("gui.hexie.free_paint.import_title").getString(), "", filters,
                    "Images (*.png, *.jpg, *.jpeg, *.bmp)", false);
        }
    }

    private static String pickWithAwtFallback() {
        try {
            FileDialog dialog = new FileDialog((Frame) null,
                    Component.translatable("gui.hexie.free_paint.import_title").getString(), FileDialog.LOAD);
            dialog.setFile("*.png;*.jpg;*.jpeg;*.bmp");
            dialog.setVisible(true);
            String dir = dialog.getDirectory();
            String file = dialog.getFile();
            dialog.dispose();
            return (dir != null && file != null) ? Path.of(dir, file).toString() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Samples ONLY the center tile [0..targetW) x [0..targetH) for the final cropped texture. */
    private int[] sampleCroppedPixels() {
        int[] out = new int[targetW * targetH];
        double step = 1.0 / scale;
        for (int py = 0; py < targetH; py++) {
            int sy = (int) Math.floor(cropOffsetY + py * step);
            for (int px = 0; px < targetW; px++) {
                int sx = (int) Math.floor(cropOffsetX + px * step);
                if (sx >= 0 && sx < srcWidth && sy >= 0 && sy < srcHeight) {
                    out[py * targetW + px] = srcArgb[sy * srcWidth + sx];
                } else {
                    out[py * targetW + px] = 0x00000000;
                }
            }
        }
        return out;
    }

    /** Uploads the 3x3 preview texture (3*targetW x 3*targetH) so all 9 tiles render in a single crisp quad. */
    private void ensurePreviewTexture() {
        var mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null) return;
        int pw = targetW * 3;
        int ph = targetH * 3;
        if (!previewDirty && previewTexture != null && previewTexW == pw && previewTexH == ph) return;

        if (previewTexture == null || previewTexW != pw || previewTexH != ph) {
            close();
            NativeImage img = new NativeImage(NativeImage.Format.RGBA, pw, ph, false);
            fill3x3PreviewImage(img, pw, ph);
            previewTexture = new DynamicTexture(img);
            previewTexture.bind();
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            previewLocation = ResourceLocation.fromNamespaceAndPath("hexie", "free_paint_crop_3x3_preview");
            mc.getTextureManager().register(previewLocation, previewTexture);
            previewTexW = pw;
            previewTexH = ph;
        } else {
            NativeImage img = previewTexture.getPixels();
            if (img != null) {
                fill3x3PreviewImage(img, pw, ph);
                previewTexture.upload();
                previewTexture.bind();
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            }
        }
        previewDirty = false;
    }

    private void fill3x3PreviewImage(NativeImage img, int pw, int ph) {
        double step = 1.0 / scale;
        // Origin of the 3x3 grid is shifted by (-targetW, -targetH) in target-pixel units relative to the center crop tile
        double baseOffX = cropOffsetX - targetW * step;
        double baseOffY = cropOffsetY - targetH * step;
        for (int py = 0; py < ph; py++) {
            int sy = (int) Math.floor(baseOffY + py * step);
            boolean inCenterY = py >= targetH && py < targetH * 2;
            for (int px = 0; px < pw; px++) {
                int sx = (int) Math.floor(baseOffX + px * step);
                boolean inCenter = inCenterY && px >= targetW && px < targetW * 2;
                int bg = ((px + py) & 1) == 0
                        ? (inCenter ? 0xC8 : 0x4A)
                        : (inCenter ? 0xA4 : 0x3E);
                int r = bg, g = bg, b = bg;
                if (sx >= 0 && sx < srcWidth && sy >= 0 && sy < srcHeight) {
                    int argb = srcArgb[sy * srcWidth + sx];
                    int a = (argb >>> 24) & 0xFF;
                    int sr = (argb >>> 16) & 0xFF;
                    int sg = (argb >>> 8) & 0xFF;
                    int sb = argb & 0xFF;
                    if (a > 0) {
                        r = (sr * a + bg * (255 - a)) / 255;
                        g = (sg * a + bg * (255 - a)) / 255;
                        b = (sb * a + bg * (255 - a)) / 255;
                    }
                }
                // Dim the 8 outer helper tiles so the active center crop tile pops clearly
                if (!inCenter) {
                    r = (r * 115) / 255;
                    g = (g * 120) / 255;
                    b = (b * 132) / 255;
                }
                img.setPixelRGBA(px, py, (0xFF << 24) | (b << 16) | (g << 8) | r);
            }
        }
    }

    void render(GuiGraphics gui, Font font, int mouseX, int mouseY) {
        ensurePreviewTexture();

        // Flush underlying screen & lift Z above all underlying widgets (such as EditBox text)
        gui.flush();
        gui.pose().pushPose();
        gui.pose().translate(0.0f, 0.0f, 600.0f);

        // Modal scrim + opaque Aqua dialog frame
        gui.fill(x - 8, y - 8, x + width + 8, y + height + 8, 0xAA000000);
        gui.fill(x, y, x + width, y + height, AquaTheme.WINDOW_BG_A);
        gui.fillGradient(x, y, x + width, y + 20, AquaTheme.TITLEBAR_TOP, AquaTheme.TITLEBAR_BOT);
        gui.renderOutline(x, y, width, height, AquaTheme.BORDER_OUTER);

        String title = Component.translatable("gui.hexie.free_paint.crop_title",
                srcWidth, srcHeight, targetW, targetH).getString();
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, title, width - 16), x + 8, y + 6, AquaTheme.TEXT_PRIMARY);

        // Dark stage housing the 3x3 (9-tile) alignment crop preview
        gui.fill(stageX, stageY, stageX + STAGE_W, stageY + STAGE_H, 0xFF1A1F28);
        gui.renderOutline(stageX, stageY, STAGE_W, STAGE_H, 0xFF3A4354);

        if (previewLocation != null) {
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            gui.blit(previewLocation, gridX, gridY, gridW, gridH, 0, 0, previewTexW, previewTexH, previewTexW, previewTexH);
        }

        // Subtle outer 3x3 grid divider lines separating the 8 outer helper cells from the center crop cell
        int gridDivCol = 0x77A8B6CC;
        gui.renderOutline(gridX, gridY, gridW, gridH, 0x8864728A);
        gui.vLine(gridX + tileW, gridY, gridY + gridH - 1, gridDivCol);
        gui.vLine(gridX + tileW * 2, gridY, gridY + gridH - 1, gridDivCol);
        gui.hLine(gridX, gridX + gridW - 1, gridY + tileH, gridDivCol);
        gui.hLine(gridX, gridX + gridW - 1, gridY + tileH * 2, gridDivCol);

        // Bright Aqua highlight border + corner ticks around the CENTER selected crop tile
        gui.renderOutline(centerX - 1, centerY - 1, tileW + 2, tileH + 2, AquaTheme.AQUA_CYAN);
        gui.renderOutline(centerX, centerY, tileW, tileH, 0xFFFFFFFF);

        String info = Component.translatable("gui.hexie.free_paint.crop_hint",
                Math.round(cropOffsetX), Math.round(cropOffsetY), String.format("%.2fx", scale)).getString();
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, info, width - 16),
                x + width / 2, stageY + STAGE_H + 5, AquaTheme.TEXT_SECONDARY);

        int btnY = stageY + STAGE_H + 19;
        drawMiniBtn(gui, font, x + 12, btnY, 36, 16, "1:1", mouseX, mouseY, false);
        drawMiniBtn(gui, font, x + 52, btnY, 42, 16, Component.translatable("gui.hexie.free_paint.crop_fit").getString(), mouseX, mouseY, false);
        drawMiniBtn(gui, font, x + 98, btnY, 20, 16, "-", mouseX, mouseY, false);
        drawMiniBtn(gui, font, x + 122, btnY, 20, 16, "+", mouseX, mouseY, false);
        String modeLabel = compositeAlpha
                ? Component.translatable("gui.hexie.free_paint.crop_overlay").getString()
                : Component.translatable("gui.hexie.free_paint.crop_overwrite").getString();
        drawMiniBtn(gui, font, x + 148, btnY, 136, 16, modeLabel, mouseX, mouseY, compositeAlpha);

        int footY = y + height - 24;
        drawMiniBtn(gui, font, x + 54, footY, 84, 18, Component.translatable("gui.cancel").getString(), mouseX, mouseY, false);
        drawMiniBtn(gui, font, x + 158, footY, 84, 18, Component.translatable("gui.hexie.free_paint.crop_confirm").getString(), mouseX, mouseY, true);

        gui.flush();
        gui.pose().popPose();
    }

    private static void drawMiniBtn(GuiGraphics gui, Font font, int bx, int by, int bw, int bh,
                                    String label, int mx, int my, boolean primary) {
        boolean hov = mx >= bx && mx < bx + bw && my >= by && my < by + bh;
        int top = primary ? (hov ? 0xFF4CA2FF : 0xFF348CF2) : (hov ? 0xFFE6EDF6 : 0xFFECEFF4);
        int bot = primary ? (hov ? 0xFF287EE0 : 0xFF1E6ED0) : (hov ? 0xFFCFD8E6 : 0xFFD4DBE5);
        gui.fillGradient(bx, by, bx + bw, by + bh, top, bot);
        gui.renderOutline(bx, by, bw, bh, primary ? 0xFF1A56A6 : AquaTheme.BORDER_OUTER);
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, label, bw - 4), bx + bw / 2, by + (bh - 8) / 2,
                primary ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY);
    }

    boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) return true;
        if (mx >= stageX && mx < stageX + STAGE_W && my >= stageY && my < stageY + STAGE_H) {
            dragging = true;
            dragStartMouseX = mx;
            dragStartMouseY = my;
            dragStartOffX = cropOffsetX;
            dragStartOffY = cropOffsetY;
            return true;
        }
        int btnY = stageY + STAGE_H + 19;
        if (hit(mx, my, x + 12, btnY, 36, 16)) {
            scale = 1.0;
            cropOffsetX = (srcWidth - targetW) * 0.5;
            cropOffsetY = (srcHeight - targetH) * 0.5;
            previewDirty = true;
            return true;
        }
        if (hit(mx, my, x + 52, btnY, 42, 16)) {
            double fitScale = Math.min((double) targetW / srcWidth, (double) targetH / srcHeight);
            scale = Math.max(0.01, Math.min(8.0, fitScale));
            cropOffsetX = (srcWidth - targetW / scale) * 0.5;
            cropOffsetY = (srcHeight - targetH / scale) * 0.5;
            previewDirty = true;
            return true;
        }
        if (hit(mx, my, x + 98, btnY, 20, 16)) {
            zoomKeepingCenter(1.0 / 1.25);
            return true;
        }
        if (hit(mx, my, x + 122, btnY, 20, 16)) {
            zoomKeepingCenter(1.25);
            return true;
        }
        if (hit(mx, my, x + 148, btnY, 136, 16)) {
            compositeAlpha = !compositeAlpha;
            return true;
        }
        int footY = y + height - 24;
        if (hit(mx, my, x + 54, footY, 84, 18)) {
            close();
            onCancel.run();
            return true;
        }
        if (hit(mx, my, x + 158, footY, 84, 18)) {
            int[] pixels = sampleCroppedPixels();
            close();
            onConfirm.accept(new CropResult(targetW, targetH, pixels, compositeAlpha));
            return true;
        }
        return true;
    }

    private void zoomKeepingCenter(double factor) {
        double centerSrcX = cropOffsetX + (targetW * 0.5) / scale;
        double centerSrcY = cropOffsetY + (targetH * 0.5) / scale;
        scale = Math.max(0.01, Math.min(8.0, scale * factor));
        cropOffsetX = centerSrcX - (targetW * 0.5) / scale;
        cropOffsetY = centerSrcY - (targetH * 0.5) / scale;
        previewDirty = true;
    }

    boolean mouseDragged(double mx, double my, int button) {
        if (dragging && button == 0) {
            double dx = (mx - dragStartMouseX) / (pxPerTargetW * scale);
            double dy = (my - dragStartMouseY) / (pxPerTargetH * scale);
            cropOffsetX = dragStartOffX - dx;
            cropOffsetY = dragStartOffY - dy;
            previewDirty = true;
            return true;
        }
        return true;
    }

    boolean mouseReleased() {
        dragging = false;
        return true;
    }

    boolean mouseScrolled(double delta) {
        zoomKeepingCenter(delta > 0 ? 1.15 : (1.0 / 1.15));
        return true;
    }

    boolean keyPressed(int keyCode) {
        if (keyCode == 256) {
            close();
            onCancel.run();
            return true;
        }
        if (keyCode == 263) { cropOffsetX += 1.0 / scale; previewDirty = true; }
        else if (keyCode == 262) { cropOffsetX -= 1.0 / scale; previewDirty = true; }
        else if (keyCode == 265) { cropOffsetY += 1.0 / scale; previewDirty = true; }
        else if (keyCode == 264) { cropOffsetY -= 1.0 / scale; previewDirty = true; }
        return true;
    }

    @Override
    public void close() {
        var mc = Minecraft.getInstance();
        var tm = mc != null ? mc.getTextureManager() : null;
        if (tm != null && previewLocation != null) {
            tm.release(previewLocation);
        } else if (previewTexture != null) {
            previewTexture.close();
        }
        previewTexture = null;
        previewLocation = null;
        previewTexW = 0;
        previewTexH = 0;
        previewDirty = true;
    }

    private static boolean hit(double mx, double my, int bx, int by, int bw, int bh) {
        return mx >= bx && mx < bx + bw && my >= by && my < by + bh;
    }
}
