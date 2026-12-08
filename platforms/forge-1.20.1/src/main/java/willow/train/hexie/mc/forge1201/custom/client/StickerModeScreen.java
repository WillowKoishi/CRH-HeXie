package willow.train.hexie.mc.forge1201.custom.client;

import java.awt.FileDialog;
import java.awt.Frame;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;

/**
 * Authentic parameter dialog for the dedicated window (万象车窗) or image-decal (图片贴花) tool,
 * featuring native TinyFileDialogs / AWT image picker and precision window parameters.
 */
public final class StickerModeScreen extends Screen {
    private static final int PANEL_W = 290;
    private static final int PANEL_H = 236;

    private final StickerMode mode;
    private int left, top;
    private EditBox frameColorBox, glassColorBox, glassAlphaBox, thicknessBox, radiusBox, widthBox, heightBox;
    private EditBox imagePathBox;
    private String statusMessage = "";
    private String lastLoadedPath = "";

    public StickerModeScreen(StickerMode mode) {
        super(Component.translatable(mode == StickerMode.WINDOW
                ? "gui.hexie.sticker.window_title" : "gui.hexie.sticker.decal_title"));
        this.mode = mode;
    }

    @Override
    protected void init() {
        clearWidgets();
        left = (width - PANEL_W) / 2;
        top = (height - PANEL_H) / 2;

        if (mode == StickerMode.WINDOW) {
            initWindowControls();
        } else {
            initDecalControls();
        }

        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.sticker.confirm"), b -> {
            applyCurrentInputs();
            onClose();
        }).bounds(left + PANEL_W - 82, top + PANEL_H - 28, 70, 20).build());
    }

    private void initWindowControls() {
        WindowParams p = StickerToolClientState.windowParams();
        int y = top + 54;
        frameColorBox = addRow(Component.translatable("gui.hexie.sticker.frame_color"), String.format("#%06X", p.frameColorRgb()), y); y += 22;
        glassColorBox = addRow(Component.translatable("gui.hexie.sticker.glass_color"), String.format("#%06X", p.glassColorRgb()), y); y += 22;
        glassAlphaBox = addNumericRow(Component.translatable("gui.hexie.sticker.glass_opacity"), fmt(p.glassAlpha()), y, -0.05f, 0.05f, 0); y += 22;
        thicknessBox = addNumericRow(Component.translatable("gui.hexie.sticker.frame_thickness"), fmt(p.frameThickness()), y, -0.015625f, 0.015625f, 1); y += 22;
        radiusBox = addNumericRow(Component.translatable("gui.hexie.sticker.corner_radius"), fmt(p.cornerRadius()), y, -0.03125f, 0.03125f, 2); y += 22;
        widthBox = addNumericRow(Component.translatable("gui.hexie.sticker.width_blocks"), fmt(p.width()), y, -0.0625f, 0.0625f, 3); y += 22;
        heightBox = addNumericRow(Component.translatable("gui.hexie.sticker.height_blocks"), fmt(p.height()), y, -0.0625f, 0.0625f, 4);
    }

    private EditBox addRow(Component label, String initial, int y) {
        EditBox box = new EditBox(font, left + 112, y, 118, 18, label);
        box.setValue(initial);
        addRenderableWidget(box);
        return box;
    }

    private EditBox addNumericRow(Component label, String initial, int y, float minusStep, float plusStep, int fieldIndex) {
        EditBox box = new EditBox(font, left + 112, y, 80, 18, label);
        box.setValue(initial);
        addRenderableWidget(box);
        addRenderableWidget(Button.builder(Component.literal("-"), b -> stepWindowField(fieldIndex, minusStep))
                .bounds(left + 196, y, 22, 18).build());
        addRenderableWidget(Button.builder(Component.literal("+"), b -> stepWindowField(fieldIndex, plusStep))
                .bounds(left + 220, y, 22, 18).build());
        return box;
    }

    private void stepWindowField(int fieldIndex, float delta) {
        applyWindowInputs();
        WindowParams p = StickerToolClientState.windowParams();
        WindowParams next = switch (fieldIndex) {
            case 0 -> new WindowParams(p.frameColorRgb(), p.glassColorRgb(), p.glassAlpha() + delta,
                    p.frameThickness(), p.cornerRadius(), p.width(), p.height(), p.offsetU(), p.offsetV());
            case 1 -> new WindowParams(p.frameColorRgb(), p.glassColorRgb(), p.glassAlpha(),
                    p.frameThickness() + delta, p.cornerRadius(), p.width(), p.height(), p.offsetU(), p.offsetV());
            case 2 -> new WindowParams(p.frameColorRgb(), p.glassColorRgb(), p.glassAlpha(),
                    p.frameThickness(), p.cornerRadius() + delta, p.width(), p.height(), p.offsetU(), p.offsetV());
            case 3 -> new WindowParams(p.frameColorRgb(), p.glassColorRgb(), p.glassAlpha(),
                    p.frameThickness(), p.cornerRadius(), p.width() + delta, p.height(), p.offsetU(), p.offsetV());
            case 4 -> new WindowParams(p.frameColorRgb(), p.glassColorRgb(), p.glassAlpha(),
                    p.frameThickness(), p.cornerRadius(), p.width(), p.height() + delta, p.offsetU(), p.offsetV());
            default -> p;
        };
        StickerToolClientState.setWindowParams(next);
        init();
    }

    private void initDecalControls() {
        imagePathBox = new EditBox(font, left + 14, top + 64, PANEL_W - 28, 18,
                Component.translatable("gui.hexie.sticker.image_path"));
        imagePathBox.setMaxLength(512);
        addRenderableWidget(imagePathBox);

        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.sticker.browse_image"), b -> openNativeFileDialog())
                .bounds(left + 14, top + 90, 132, 20).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.sticker.load_path"), b -> loadPath(imagePathBox.getValue()))
                .bounds(left + 154, top + 90, 122, 20).build());
    }

    private void openNativeFileDialog() {
        Thread picker = new Thread(() -> {
            String picked;
            try {
                picked = pickWithTinyFd();
            } catch (Throwable t) {
                picked = pickWithAwtFallback();
            }
            if (picked != null && !picked.isBlank()) {
                final String finalPath = picked;
                Minecraft.getInstance().execute(() -> {
                    if (imagePathBox != null) imagePathBox.setValue(finalPath);
                    loadPath(finalPath);
                });
            }
        }, "HeXie-Sticker-FilePicker");
        picker.setDaemon(true);
        picker.start();
    }

    private String pickWithTinyFd() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer filters = stack.mallocPointer(4);
            filters.put(stack.UTF8("*.png"));
            filters.put(stack.UTF8("*.jpg"));
            filters.put(stack.UTF8("*.jpeg"));
            filters.put(stack.UTF8("*.bmp"));
            filters.flip();
            return TinyFileDialogs.tinyfd_openFileDialog(
                    Component.translatable("gui.hexie.sticker.file_dialog_title").getString(), "", filters,
                    Component.translatable("gui.hexie.sticker.file_filter").getString(), false);
        }
    }

    private String pickWithAwtFallback() {
        try {
            FileDialog dialog = new FileDialog((Frame) null,
                    Component.translatable("gui.hexie.sticker.file_dialog_title").getString(), FileDialog.LOAD);
            dialog.setFile("*.png;*.jpg;*.jpeg;*.bmp");
            dialog.setVisible(true);
            String dir = dialog.getDirectory();
            String file = dialog.getFile();
            dialog.dispose();
            return (dir != null && file != null) ? Path.of(dir, file).toString() : null;
        } catch (Throwable t) {
            Minecraft.getInstance().execute(() -> statusMessage = Component.translatable("gui.hexie.sticker.file_dialog_failed").getString());
            return null;
        }
    }

    private void loadPath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            statusMessage = Component.translatable("gui.hexie.sticker.choose_path").getString();
            return;
        }
        String cleaned = rawPath.trim().replace("\"", "");
        Path p = Path.of(cleaned);
        if (!Files.isRegularFile(p)) {
            statusMessage = Component.translatable("gui.hexie.sticker.file_not_found", p.getFileName()).getString();
            return;
        }
        String err = StickerToolClientState.loadLocalImage(p);
        if (err == null) {
            lastLoadedPath = cleaned;
            statusMessage = Component.translatable("gui.hexie.sticker.preview_loaded").getString();
        } else {
            statusMessage = err;
        }
    }

    private void applyWindowInputs() {
        if (mode != StickerMode.WINDOW || frameColorBox == null) return;
        WindowParams cur = StickerToolClientState.windowParams();
        StickerToolClientState.setWindowParams(new WindowParams(
                parseColor(frameColorBox.getValue(), cur.frameColorRgb()),
                parseColor(glassColorBox.getValue(), cur.glassColorRgb()),
                parseFloat(glassAlphaBox.getValue(), cur.glassAlpha()),
                parseFloat(thicknessBox.getValue(), cur.frameThickness()),
                parseFloat(radiusBox.getValue(), cur.cornerRadius()),
                parseFloat(widthBox.getValue(), cur.width()),
                parseFloat(heightBox.getValue(), cur.height()),
                cur.offsetU(),
                cur.offsetV()));
    }

    @Override
    public void renderBackground(GuiGraphics gui) {
        this.renderBackground(gui);
        gui.fill(left, top, left + PANEL_W, top + PANEL_H, 0xCC181C24);
        gui.renderOutline(left, top, PANEL_W, PANEL_H, 0xFF5A6577);
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        super.render(gui, mouseX, mouseY, partialTick);
        gui.drawCenteredString(font, title, left + PANEL_W / 2, top + 8, 0xFFFFFF);

        if (mode == StickerMode.WINDOW) {
            int y = top + 59;
            gui.drawString(font, Component.translatable("gui.hexie.sticker.frame_color"), left + 16, y, 0xDCE3EC); y += 22;
            gui.drawString(font, Component.translatable("gui.hexie.sticker.glass_color"), left + 16, y, 0xDCE3EC); y += 22;
            gui.drawString(font, Component.translatable("gui.hexie.sticker.glass_opacity"), left + 16, y, 0xDCE3EC); y += 22;
            gui.drawString(font, Component.translatable("gui.hexie.sticker.frame_thickness"), left + 16, y, 0xDCE3EC); y += 22;
            gui.drawString(font, Component.translatable("gui.hexie.sticker.corner_radius"), left + 16, y, 0xDCE3EC); y += 22;
            gui.drawString(font, Component.translatable("gui.hexie.sticker.width_blocks"), left + 16, y, 0xDCE3EC); y += 22;
            gui.drawString(font, Component.translatable("gui.hexie.sticker.height_blocks"), left + 16, y, 0xDCE3EC);
            gui.drawString(font, Component.translatable("gui.hexie.sticker.precision_hint"), left + 14, top + PANEL_H - 22, 0x9BB4D0);
        } else {
            gui.drawString(font, Component.translatable("gui.hexie.sticker.local_image_path"), left + 14, top + 52, 0xDCE3EC);
            String loaded = StickerToolClientState.hasLocalImage()
                    ? Component.translatable("gui.hexie.sticker.image_loaded", StickerToolClientState.localImageName()).getString()
                    : Component.translatable("gui.hexie.sticker.no_image").getString();
            gui.drawString(font, loaded, left + 14, top + 122, 0xA8E0B4);
            gui.drawString(font, Component.translatable("gui.hexie.sticker.decal_controls"), left + 14, top + 140, 0x9BB4D0);
            if (!statusMessage.isEmpty()) {
                gui.drawString(font, statusMessage, left + 14, top + 160, 0xFFD27F);
            }
        }
    }

    @Override public boolean isPauseScreen() { return false; }

    private void applyCurrentInputs() {
        if (mode == StickerMode.WINDOW) {
            applyWindowInputs();
        } else if (imagePathBox != null) {
            String raw = imagePathBox.getValue().trim().replace("\"", "");
            if (!raw.isEmpty() && (!StickerToolClientState.hasLocalImage() || !raw.equals(lastLoadedPath))) {
                loadPath(raw);
            }
        }
    }

    @Override
    public void onClose() {
        applyCurrentInputs();
        super.onClose();
    }

    private static String fmt(float v) { return String.format(Locale.ROOT, "%.3f", v); }

    private static int parseColor(String s, int fallback) {
        try {
            String t = s.trim();
            if (t.startsWith("#")) t = t.substring(1);
            return Integer.parseInt(t, 16) & 0x00FFFFFF;
        } catch (Exception e) { return fallback; }
    }

    private static float parseFloat(String s, float fallback) {
        try { return Float.parseFloat(s.trim()); } catch (Exception e) { return fallback; }
    }
}
