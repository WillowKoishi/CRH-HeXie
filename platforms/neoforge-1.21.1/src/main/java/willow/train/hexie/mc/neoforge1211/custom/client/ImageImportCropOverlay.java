package willow.train.hexie.mc.neoforge1211.custom.client;

import java.awt.FileDialog;
import java.awt.Frame;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Path;
import java.util.Locale;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;
import willow.train.hexie.custom.paint.ImageCropResampler;
import willow.train.hexie.mc.neoforge1211.base.client.AquaTheme;

/**
 * Thin NeoForge 1.21.1 Aqua modal shell for local image import and interactive 3x3 (9-tile) alignment cropping
 * in Free Paint and Free Paint Roof.
 *
 * <p>Delegates all 3x3 stage layout math, center-preserving zoom, pan/nudge, checkerboard preview compositing,
 * outer-8-tile dimming, and center-tile nearest-neighbor sampling strictly to {@link ImageCropResampler}
 * ({@code :core}) and renders via {@link AquaTheme#drawPixelGrid} (ZERO {@code DynamicTexture}, ZERO GL calls).</p>
 */
public final class ImageImportCropOverlay implements AutoCloseable {
    public static final int STAGE_W = ImageCropResampler.STAGE_W;
    public static final int STAGE_H = ImageCropResampler.STAGE_H;

    public record CropResult(int width, int height, int[] argbPixels, boolean compositeAlpha) {}

    private final int x, y, width, height;
    private final int stageX, stageY;
    private final int gridX, gridY, gridW, gridH;
    private final int tileW, tileH;
    private final int centerX, centerY;

    private final ImageCropResampler resampler;
    private final Consumer<CropResult> onConfirm;
    private final Runnable onCancel;

    private boolean dragging = false;
    private double dragStartMouseX, dragStartMouseY;
    private double dragStartOffX, dragStartOffY;

    public ImageImportCropOverlay(int screenW, int screenH, int targetW, int targetH, BufferedImage img,
                                  Consumer<CropResult> onConfirm, Runnable onCancel) {
        this.width = 296;
        this.height = 286;
        this.x = Math.max(4, (screenW - width) / 2);
        this.y = Math.max(4, (screenH - height) / 2);

        int srcWidth = img.getWidth();
        int srcHeight = img.getHeight();
        int[] srcArgb = new int[srcWidth * srcHeight];
        img.getRGB(0, 0, srcWidth, srcHeight, srcArgb, 0, srcWidth);

        this.resampler = new ImageCropResampler(targetW, targetH, srcWidth, srcHeight, srcArgb);
        this.onConfirm = onConfirm;
        this.onCancel = onCancel;

        this.stageX = x + (width - STAGE_W) / 2;
        this.stageY = y + 24;

        ImageCropResampler.StageGridLayout layout = resampler.stageLayout();
        this.tileW = layout.tileW();
        this.tileH = layout.tileH();
        this.gridW = layout.gridW();
        this.gridH = layout.gridH();
        this.gridX = stageX + layout.gridOffsetX();
        this.gridY = stageY + layout.gridOffsetY();
        this.centerX = stageX + layout.centerOffsetX();
        this.centerY = stageY + layout.centerOffsetY();
    }

    public static void openFilePickerAsync(Consumer<BufferedImage> onLoaded, Consumer<String> onError) {
        final String dialogTitle = Component.translatable("gui.hexie.free_paint.import_title").getString();
        Thread picker = new Thread(() -> {
            String picked;
            try {
                picked = pickWithTinyFd(dialogTitle);
            } catch (Throwable t) {
                picked = pickWithAwtFallback(dialogTitle);
            }
            if (picked == null || picked.isBlank()) return;
            File f = new File(picked.trim());
            if (!f.isFile()) {
                dispatchClient(() -> {
                    if (onError != null) onError.accept("File not found");
                });
                return;
            }
            try {
                BufferedImage img = ImageIO.read(f);
                if (img == null || img.getWidth() <= 0 || img.getHeight() <= 0) {
                    dispatchClient(() -> {
                        if (onError != null) onError.accept("Unsupported image");
                    });
                    return;
                }
                dispatchClient(() -> {
                    if (onLoaded != null) onLoaded.accept(img);
                });
            } catch (Throwable ex) {
                dispatchClient(() -> {
                    if (onError != null) onError.accept("Failed to read image");
                });
            }
        }, "HeXie-FreePaint-FilePicker");
        picker.setDaemon(true);
        picker.start();
    }

    private static void dispatchClient(Runnable task) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null) {
            mc.execute(task);
        }
    }

    private static String pickWithTinyFd(String dialogTitle) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer filters = stack.mallocPointer(4);
            filters.put(stack.UTF8("*.png"));
            filters.put(stack.UTF8("*.jpg"));
            filters.put(stack.UTF8("*.jpeg"));
            filters.put(stack.UTF8("*.bmp"));
            filters.flip();
            return TinyFileDialogs.tinyfd_openFileDialog(
                    dialogTitle, "", filters,
                    "Images (*.png, *.jpg, *.jpeg, *.bmp)", false);
        }
    }

    private static String pickWithAwtFallback(String dialogTitle) {
        try {
            FileDialog dialog = new FileDialog((Frame) null, dialogTitle, FileDialog.LOAD);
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

    public void render(GuiGraphics gui, Font font, int mouseX, int mouseY) {
        int[] previewPixels = resampler.previewGrid3x3Argb();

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
                resampler.srcWidth(), resampler.srcHeight(),
                resampler.targetWidth(), resampler.targetHeight()).getString();
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, title, width - 16),
                x + 8, y + 6, AquaTheme.TEXT_PRIMARY);

        // Dark stage housing the 3x3 (9-tile) alignment crop preview
        gui.fill(stageX, stageY, stageX + STAGE_W, stageY + STAGE_H, 0xFF1A1F28);
        gui.renderOutline(stageX, stageY, STAGE_W, STAGE_H, 0xFF3A4354);

        AquaTheme.drawPixelGrid(gui, gridX, gridY, gridW, gridH,
                previewPixels, resampler.previewWidth(), resampler.previewHeight(), false);

        // Subtle outer 3x3 grid divider lines separating the 8 outer helper cells from the center crop cell
        int gridDivCol = 0x77A8B6CC;
        gui.renderOutline(gridX, gridY, gridW, gridH, 0x8864728A);
        gui.vLine(gridX + tileW, gridY, gridY + gridH - 1, gridDivCol);
        gui.vLine(gridX + tileW * 2, gridY, gridY + gridH - 1, gridDivCol);
        gui.hLine(gridX, gridX + gridW - 1, gridY + tileH, gridDivCol);
        gui.hLine(gridX, gridX + gridW - 1, gridY + tileH * 2, gridDivCol);

        // Bright Aqua highlight border around the CENTER selected crop tile
        gui.renderOutline(centerX - 1, centerY - 1, tileW + 2, tileH + 2, AquaTheme.AQUA_CYAN);
        gui.renderOutline(centerX, centerY, tileW, tileH, 0xFFFFFFFF);

        String info = Component.translatable("gui.hexie.free_paint.crop_hint",
                Math.round(resampler.offsetX()), Math.round(resampler.offsetY()),
                String.format(Locale.ROOT, "%.2fx", resampler.scale())).getString();
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, info, width - 16),
                x + width / 2, stageY + STAGE_H + 5, AquaTheme.TEXT_SECONDARY);

        int btnY = stageY + STAGE_H + 19;
        drawMiniBtn(gui, font, x + 12, btnY, 36, 16, "1:1", mouseX, mouseY, false);
        drawMiniBtn(gui, font, x + 52, btnY, 42, 16,
                Component.translatable("gui.hexie.free_paint.crop_fit").getString(), mouseX, mouseY, false);
        drawMiniBtn(gui, font, x + 98, btnY, 20, 16, "-", mouseX, mouseY, false);
        drawMiniBtn(gui, font, x + 122, btnY, 20, 16, "+", mouseX, mouseY, false);
        boolean compositeAlpha = resampler.compositeAlpha();
        String modeLabel = compositeAlpha
                ? Component.translatable("gui.hexie.free_paint.crop_overlay").getString()
                : Component.translatable("gui.hexie.free_paint.crop_overwrite").getString();
        drawMiniBtn(gui, font, x + 148, btnY, 136, 16, modeLabel, mouseX, mouseY, compositeAlpha);

        int footY = y + height - 24;
        drawMiniBtn(gui, font, x + 54, footY, 84, 18,
                Component.translatable("gui.cancel").getString(), mouseX, mouseY, false);
        drawMiniBtn(gui, font, x + 158, footY, 84, 18,
                Component.translatable("gui.hexie.free_paint.crop_confirm").getString(), mouseX, mouseY, true);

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
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, label, bw - 4),
                bx + bw / 2, by + (bh - 8) / 2, primary ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY);
    }

    public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) return true;
        if (mx >= stageX && mx < stageX + STAGE_W && my >= stageY && my < stageY + STAGE_H) {
            dragging = true;
            dragStartMouseX = mx;
            dragStartMouseY = my;
            dragStartOffX = resampler.offsetX();
            dragStartOffY = resampler.offsetY();
            return true;
        }
        int btnY = stageY + STAGE_H + 19;
        if (hit(mx, my, x + 12, btnY, 36, 16)) {
            resampler.resetOneToOne();
            return true;
        }
        if (hit(mx, my, x + 52, btnY, 42, 16)) {
            resampler.resetFit();
            return true;
        }
        if (hit(mx, my, x + 98, btnY, 20, 16)) {
            resampler.zoomKeepingCenter(1.0 / ImageCropResampler.BUTTON_ZOOM_FACTOR);
            return true;
        }
        if (hit(mx, my, x + 122, btnY, 20, 16)) {
            resampler.zoomKeepingCenter(ImageCropResampler.BUTTON_ZOOM_FACTOR);
            return true;
        }
        if (hit(mx, my, x + 148, btnY, 136, 16)) {
            resampler.toggleCompositeAlpha();
            return true;
        }
        int footY = y + height - 24;
        if (hit(mx, my, x + 54, footY, 84, 18)) {
            close();
            if (onCancel != null) onCancel.run();
            return true;
        }
        if (hit(mx, my, x + 158, footY, 84, 18)) {
            ImageCropResampler.CropResult sampled = resampler.sampleCrop();
            close();
            if (onConfirm != null) {
                onConfirm.accept(new CropResult(
                        sampled.width(), sampled.height(), sampled.argbPixels(), sampled.compositeAlpha()));
            }
            return true;
        }
        return true;
    }

    public boolean mouseDragged(double mx, double my, int button) {
        if (dragging && button == 0) {
            resampler.panFromAnchorStagePixels(
                    dragStartOffX, dragStartOffY, mx - dragStartMouseX, my - dragStartMouseY);
            return true;
        }
        return true;
    }

    public boolean mouseReleased() {
        dragging = false;
        return true;
    }

    public boolean mouseScrolled(double delta) {
        resampler.zoomByScroll(delta);
        return true;
    }

    public boolean keyPressed(int keyCode) {
        if (keyCode == 256) {
            close();
            if (onCancel != null) onCancel.run();
            return true;
        }
        if (keyCode == 263) resampler.nudgeTargetPixels(1.0, 0.0);
        else if (keyCode == 262) resampler.nudgeTargetPixels(-1.0, 0.0);
        else if (keyCode == 265) resampler.nudgeTargetPixels(0.0, 1.0);
        else if (keyCode == 264) resampler.nudgeTargetPixels(0.0, -1.0);
        return true;
    }

    @Override
    public void close() {
        dragging = false;
    }

    private static boolean hit(double mx, double my, int bx, int by, int bw, int bh) {
        return mx >= bx && mx < bx + bw && my >= by && my < by + bh;
    }
}
