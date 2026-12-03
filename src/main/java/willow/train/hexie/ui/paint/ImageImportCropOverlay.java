package willow.train.hexie.ui.paint;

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
import net.minecraft.network.chat.Component;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;

/**
 * Interactive local image import & free-pan crop overlay for Free Paint.
 * Example: importing a 40x40 image onto a 16x16 face lets the player freely drag the image
 * underneath the fixed 16x16 crop window (and optionally zoom/scale or toggle overwrite vs alpha-composite),
 * then click Confirm to apply the cropped 16x16/32x32 pixels onto the active face.
 */
final class ImageImportCropOverlay {
    private final int x, y, width, height;
    private final int targetSize;
    private final int srcWidth, srcHeight;
    private final int[] srcArgb;
    private final Consumer<CropResult> onConfirm;
    private final Runnable onCancel;

    record CropResult(int[] argbPixels, boolean compositeAlpha) {}

    // Source pixel coordinates corresponding to the top-left of the targetSize x targetSize crop window
    private double cropOffsetX;
    private double cropOffsetY;
    private double scale = 1.0; // 1.0 = exact 1:1 pixel mapping (e.g. 16x16 window inside 40x40 image)
    private boolean compositeAlpha = false;
    private boolean dragging = false;
    private double dragStartMouseX, dragStartMouseY;
    private double dragStartOffX, dragStartOffY;

    private final int viewX, viewY, viewSize;

    ImageImportCropOverlay(int screenW, int screenH, int targetSize, BufferedImage img,
                           Consumer<CropResult> onConfirm, Runnable onCancel) {
        this.width = 276;
        this.height = 258;
        this.x = Math.max(8, (screenW - width) / 2);
        this.y = Math.max(8, (screenH - height) / 2);
        this.targetSize = targetSize;
        this.srcWidth = img.getWidth();
        this.srcHeight = img.getHeight();
        this.srcArgb = new int[srcWidth * srcHeight];
        img.getRGB(0, 0, srcWidth, srcHeight, srcArgb, 0, srcWidth);
        this.onConfirm = onConfirm;
        this.onCancel = onCancel;
        this.viewSize = 160;
        this.viewX = x + (width - viewSize) / 2;
        this.viewY = y + 28;
        // Center the crop window on the imported image at 1:1 pixel scale
        this.cropOffsetX = (srcWidth - targetSize) * 0.5;
        this.cropOffsetY = (srcHeight - targetSize) * 0.5;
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

    private int[] sampleCroppedPixels() {
        int[] out = new int[targetSize * targetSize];
        double step = 1.0 / scale;
        for (int py = 0; py < targetSize; py++) {
            int sy = (int) Math.floor(cropOffsetY + py * step);
            for (int px = 0; px < targetSize; px++) {
                int sx = (int) Math.floor(cropOffsetX + px * step);
                if (sx >= 0 && sx < srcWidth && sy >= 0 && sy < srcHeight) {
                    out[py * targetSize + px] = srcArgb[sy * srcWidth + sx];
                } else {
                    out[py * targetSize + px] = 0x00000000;
                }
            }
        }
        return out;
    }

    void render(GuiGraphics gui, Font font, int mouseX, int mouseY) {
        gui.fill(x - 6, y - 6, x + width + 6, y + height + 6, 0x99000000);
        gui.fill(x, y, x + width, y + height, AquaTheme.WINDOW_BG_A);
        gui.fillGradient(x, y, x + width, y + 20, AquaTheme.TITLEBAR_TOP, AquaTheme.TITLEBAR_BOT);
        gui.renderOutline(x, y, width, height, AquaTheme.BORDER_OUTER);

        String title = Component.translatable("gui.hexie.free_paint.crop_title",
                srcWidth, srcHeight, targetSize, targetSize).getString();
        AquaTheme.drawText(gui, font, title, x + 8, y + 6, AquaTheme.TEXT_PRIMARY);

        // Checkerboard background + live cropped preview
        gui.fill(viewX - 1, viewY - 1, viewX + viewSize + 1, viewY + viewSize + 1, 0xFF2B303A);
        int cellPx = viewSize / targetSize;
        int[] preview = sampleCroppedPixels();
        for (int py = 0; py < targetSize; py++) {
            for (int px = 0; px < targetSize; px++) {
                int rx = viewX + px * cellPx;
                int ry = viewY + py * cellPx;
                int checker = ((px + py) & 1) == 0 ? 0xFFC8CCD2 : 0xFFA4A8B0;
                gui.fill(rx, ry, rx + cellPx, ry + cellPx, checker);
                int argb = preview[py * targetSize + px];
                if (((argb >>> 24) & 0xFF) > 0) {
                    gui.fill(rx, ry, rx + cellPx, ry + cellPx, argb);
                }
            }
        }
        gui.renderOutline(viewX, viewY, viewSize, viewSize, AquaTheme.AQUA_BLUE);

        // Info line: drag hint & offset readout
        String info = Component.translatable("gui.hexie.free_paint.crop_hint",
                Math.round(cropOffsetX), Math.round(cropOffsetY), String.format("%.2fx", scale)).getString();
        gui.drawCenteredString(font, info, x + width / 2, viewY + viewSize + 6, AquaTheme.TEXT_SECONDARY);

        // Row 1 controls: [1:1] [Fit] [-] [+] [Mode: Overwrite/Overlay]
        int btnY = viewY + viewSize + 20;
        drawMiniBtn(gui, font, x + 10, btnY, 36, 16, "1:1", mouseX, mouseY, false);
        drawMiniBtn(gui, font, x + 50, btnY, 40, 16, Component.translatable("gui.hexie.free_paint.crop_fit").getString(), mouseX, mouseY, false);
        drawMiniBtn(gui, font, x + 94, btnY, 20, 16, "-", mouseX, mouseY, false);
        drawMiniBtn(gui, font, x + 118, btnY, 20, 16, "+", mouseX, mouseY, false);
        String modeLabel = compositeAlpha
                ? Component.translatable("gui.hexie.free_paint.crop_overlay").getString()
                : Component.translatable("gui.hexie.free_paint.crop_overwrite").getString();
        drawMiniBtn(gui, font, x + 144, btnY, 122, 16, modeLabel, mouseX, mouseY, compositeAlpha);

        // Row 2: [Cancel] [Confirm]
        int footY = y + height - 24;
        drawMiniBtn(gui, font, x + 46, footY, 84, 18, Component.translatable("gui.cancel").getString(), mouseX, mouseY, false);
        drawMiniBtn(gui, font, x + 146, footY, 84, 18, Component.translatable("gui.hexie.free_paint.crop_confirm").getString(), mouseX, mouseY, true);
    }

    private static void drawMiniBtn(GuiGraphics gui, Font font, int bx, int by, int bw, int bh,
                                    String label, int mx, int my, boolean primary) {
        boolean hov = mx >= bx && mx < bx + bw && my >= by && my < by + bh;
        int top = primary ? (hov ? 0xFF4CA2FF : 0xFF348CF2) : (hov ? 0xFFE6EDF6 : 0xFFECEFF4);
        int bot = primary ? (hov ? 0xFF287EE0 : 0xFF1E6ED0) : (hov ? 0xFFCFD8E6 : 0xFFD4DBE5);
        gui.fillGradient(bx, by, bx + bw, by + bh, top, bot);
        gui.renderOutline(bx, by, bw, bh, primary ? 0xFF1A56A6 : AquaTheme.BORDER_OUTER);
        gui.drawCenteredString(font, label, bx + bw / 2, by + (bh - 8) / 2,
                primary ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY);
    }

    boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) return true;
        if (mx >= viewX && mx < viewX + viewSize && my >= viewY && my < viewY + viewSize) {
            dragging = true;
            dragStartMouseX = mx;
            dragStartMouseY = my;
            dragStartOffX = cropOffsetX;
            dragStartOffY = cropOffsetY;
            return true;
        }
        int btnY = viewY + viewSize + 20;
        if (hit(mx, my, x + 10, btnY, 36, 16)) {
            scale = 1.0;
            cropOffsetX = (srcWidth - targetSize) * 0.5;
            cropOffsetY = (srcHeight - targetSize) * 0.5;
            return true;
        }
        if (hit(mx, my, x + 50, btnY, 40, 16)) {
            double fitScale = (double) targetSize / Math.max(srcWidth, srcHeight);
            scale = Math.max(0.05, Math.min(8.0, fitScale));
            cropOffsetX = (srcWidth - targetSize / scale) * 0.5;
            cropOffsetY = (srcHeight - targetSize / scale) * 0.5;
            return true;
        }
        if (hit(mx, my, x + 94, btnY, 20, 16)) {
            scale = Math.max(0.1, scale / 1.25);
            return true;
        }
        if (hit(mx, my, x + 118, btnY, 20, 16)) {
            scale = Math.min(8.0, scale * 1.25);
            return true;
        }
        if (hit(mx, my, x + 144, btnY, 122, 16)) {
            compositeAlpha = !compositeAlpha;
            return true;
        }
        int footY = y + height - 24;
        if (hit(mx, my, x + 46, footY, 84, 18)) {
            onCancel.run();
            return true;
        }
        if (hit(mx, my, x + 146, footY, 84, 18)) {
            onConfirm.accept(new CropResult(sampleCroppedPixels(), compositeAlpha));
            return true;
        }
        return true;
    }

    boolean mouseDragged(double mx, double my, int button) {
        if (dragging && button == 0) {
            double pixelsPerCanvasCell = (double) viewSize / targetSize;
            double dx = (mx - dragStartMouseX) / (pixelsPerCanvasCell * scale);
            double dy = (my - dragStartMouseY) / (pixelsPerCanvasCell * scale);
            // Dragging right pulls the underlying image right -> crop window moves left
            cropOffsetX = dragStartOffX - dx;
            cropOffsetY = dragStartOffY - dy;
            return true;
        }
        return true;
    }

    boolean mouseReleased() {
        dragging = false;
        return true;
    }

    boolean mouseScrolled(double delta) {
        double factor = delta > 0 ? 1.15 : (1.0 / 1.15);
        scale = Math.max(0.05, Math.min(8.0, scale * factor));
        return true;
    }

    boolean keyPressed(int keyCode) {
        if (keyCode == 256) {
            onCancel.run();
            return true;
        }
        // Arrow key pixel-exact nudging
        if (keyCode == 263) cropOffsetX += 1.0 / scale; // Left
        else if (keyCode == 262) cropOffsetX -= 1.0 / scale; // Right
        else if (keyCode == 265) cropOffsetY += 1.0 / scale; // Up
        else if (keyCode == 264) cropOffsetY -= 1.0 / scale; // Down
        return true;
    }

    private static boolean hit(double mx, double my, int bx, int by, int bw, int bh) {
        return mx >= bx && mx < bx + bw && my >= by && my < by + bh;
    }
}
