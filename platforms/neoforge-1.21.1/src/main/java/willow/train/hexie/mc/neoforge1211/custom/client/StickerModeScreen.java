package willow.train.hexie.mc.neoforge1211.custom.client;

import java.awt.FileDialog;
import java.awt.Frame;
import java.nio.file.Path;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.custom.sticker.DecalProjection.Range;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerData.WindowParams;
import willow.train.hexie.custom.sticker.StickerEditorController;
import willow.train.hexie.custom.sticker.StickerEditorController.WindowField;
import willow.train.hexie.custom.sticker.StickerToolState;
import willow.train.hexie.custom.sticker.StickerToolState.ImageLoadResult;
import willow.train.hexie.mc.neoforge1211.base.client.AquaIntSlider;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;

/**
 * Thin NeoForge 1.21.1 parameter dialog for the dedicated window (万象车窗) or image-decal (图片贴花) tool,
 * delegating all parameter parsing/stepping and local ARGB PNG image encoding/downscaling to
 * {@code :core} {@link StickerEditorController} and {@link StickerToolState}, keeping only MC widgets
 * and the OS TinyFileDialogs / AWT file picker here.
 */
public final class StickerModeScreen extends Screen {
    private static final int PANEL_W = StickerEditorController.MODE_PANEL_W;
    private static final int PANEL_H = StickerEditorController.MODE_PANEL_H;
    private static final int STEPS_PER_BLOCK = 16;

    private final StickerMode mode;
    private int left, top;
    private EditBox frameColorBox, glassColorBox, glassAlphaBox, thicknessBox, radiusBox, widthBox, heightBox;
    private EditBox imagePathBox;
    private AquaIntSlider towardPlayer, inward;
    private StickerGallery gallery;
    private String statusMessage = "";

    public StickerModeScreen(StickerMode mode) {
        super(Component.translatable(mode == StickerMode.WINDOW
                ? StickerEditorController.KEY_WINDOW_TITLE
                : StickerEditorController.KEY_DECAL_TITLE));
        this.mode = mode == null ? StickerMode.WINDOW : mode;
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

        addRenderableWidget(Button.builder(Component.translatable(StickerEditorController.KEY_CONFIRM), b -> onClose())
                .bounds(left + PANEL_W - 82, top + PANEL_H - 28, 70, 20).build());
    }

    private void initWindowControls() {
        WindowParams p = StickerClientController.toolState().windowParams();
        int y = top + 54;
        frameColorBox = addColorRow(WindowField.FRAME_COLOR, p, y); y += 22;
        glassColorBox = addColorRow(WindowField.GLASS_COLOR, p, y); y += 22;
        glassAlphaBox = addNumericRow(WindowField.GLASS_ALPHA, p, y); y += 22;
        thicknessBox = addNumericRow(WindowField.FRAME_THICKNESS, p, y); y += 22;
        radiusBox = addNumericRow(WindowField.CORNER_RADIUS, p, y); y += 22;
        widthBox = addNumericRow(WindowField.WIDTH, p, y); y += 22;
        heightBox = addNumericRow(WindowField.HEIGHT, p, y);
    }

    private EditBox addColorRow(WindowField field, WindowParams params, int y) {
        EditBox box = new EditBox(font, left + 112, y, 118, 18, Component.translatable(field.modeLabelKey()));
        box.setValue(field.formatValue(params));
        addRenderableWidget(box);
        return box;
    }

    private EditBox addNumericRow(WindowField field, WindowParams params, int y) {
        EditBox box = new EditBox(font, left + 112, y, 80, 18, Component.translatable(field.modeLabelKey()));
        box.setValue(field.formatValue(params));
        addRenderableWidget(box);
        addRenderableWidget(Button.builder(Component.literal("-"), b -> stepWindowField(field, -1))
                .bounds(left + 196, y, 22, 18).build());
        addRenderableWidget(Button.builder(Component.literal("+"), b -> stepWindowField(field, 1))
                .bounds(left + 220, y, 22, 18).build());
        return box;
    }

    private void stepWindowField(WindowField field, int directionSign) {
        applyWindowInputs();
        StickerClientController.controller().stepModeWindowField(field, directionSign);
        init();
    }

    private void initDecalControls() {
        String previous = imagePathBox != null ? imagePathBox.getValue() : "";
        imagePathBox = new EditBox(font, left + 14, top + 40, PANEL_W - 28, 18,
                Component.translatable("gui.hexie.sticker.image_path"));
        imagePathBox.setMaxLength(512);
        if (!previous.isEmpty()) {
            imagePathBox.setValue(previous);
        }
        addRenderableWidget(imagePathBox);

        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.sticker.gallery.import"), b ->
                pickFile(picked -> {
                    if (picked == null) return;
                    imagePathBox.setValue(picked);
                    loadPath(picked);
                }, () -> statusMessage = Component.translatable("gui.hexie.sticker.file_dialog_failed").getString()))
                .bounds(left + 14, top + 65, 76, 20).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.sticker.load_path"), b -> loadPath(imagePathBox.getValue()))
                .bounds(left + 94, top + 65, 76, 20).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.sticker.gallery.title"), b -> {
            gallery = new StickerGallery(image -> {
                imagePathBox.setValue("");
                statusMessage = Component.translatable("gui.hexie.sticker.gallery.loaded").getString();
            }, () -> gallery = null);
        }).bounds(left + 174, top + 65, 102, 20).build());

        Range range = StickerClientController.toolState().projectionRange();
        towardPlayer = addDepthSlider("gui.hexie.sticker.depth_toward_player", top + 120, range.towardPlayer());
        inward = addDepthSlider("gui.hexie.sticker.depth_inward", top + 144, range.inward());
        addRenderableWidget(Button.builder(Component.translatable("gui.hexie.sticker.reset_depth"), b -> {
            towardPlayer.setIntValue(steps(Range.DEFAULT.towardPlayer()));
            inward.setIntValue(steps(Range.DEFAULT.inward()));
            updateRange();
        }).bounds(left + 14, top + PANEL_H - 28, 132, 20).build());
    }

    private static int steps(double blocks) {
        return (int) Math.round(blocks * STEPS_PER_BLOCK);
    }

    private AquaIntSlider addDepthSlider(String key, int y, double blocks) {
        return addRenderableWidget(new AquaIntSlider(left + 14, y, PANEL_W - 28, 20,
                0, Range.MAX * STEPS_PER_BLOCK, steps(blocks),
                value -> Component.translatable(key, value / (float) STEPS_PER_BLOCK),
                value -> updateRange()));
    }

    private void updateRange() {
        StickerClientController.toolState().setProjectionRange(new Range(
                towardPlayer.intValue() / (double) STEPS_PER_BLOCK, inward.intValue() / (double) STEPS_PER_BLOCK));
    }

    static void pickFile(Consumer<String> accept, Runnable onError) {
        Minecraft mc = Minecraft.getInstance();
        Screen owner = mc.screen;
        Thread picker = new Thread(() -> {
            String picked;
            try {
                picked = pickWithTinyFd();
            } catch (Throwable t) {
                try {
                    picked = pickWithAwtFallback();
                } catch (Throwable unavailable) {
                    mc.execute(() -> { if (mc.screen == owner) onError.run(); });
                    return;
                }
            }
            final String path = picked;
            mc.execute(() -> { if (mc.screen == owner) accept.accept(path == null || path.isBlank() ? null : path); });
        }, "HeXie-Sticker-FilePicker");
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
                    Component.translatable("gui.hexie.sticker.file_dialog_title").getString(), "", filters,
                    Component.translatable("gui.hexie.sticker.file_filter").getString(), false);
        }
    }

    private static String pickWithAwtFallback() {
        FileDialog dialog = new FileDialog((Frame) null,
                Component.translatable("gui.hexie.sticker.file_dialog_title").getString(), FileDialog.LOAD);
        try {
            dialog.setFile("*.png;*.jpg;*.jpeg;*.bmp");
            dialog.setVisible(true);
            String dir = dialog.getDirectory();
            String file = dialog.getFile();
            return (dir != null && file != null) ? Path.of(dir, file).toString() : null;
        } finally {
            dialog.dispose();
        }
    }

    private void loadPath(String rawPath) {
        ImageLoadResult result = StickerClientController.toolState().loadLocalImagePath(
                rawPath,
                (hash, pngBytes) -> CustomClientAssetCache.putLocalBlob(AssetKind.STICKER_PNG, hash, pngBytes));
        if (result.success()) CustomNetworkHandlers.rememberLocalSticker(result.hash());
        if (StickerToolState.KEY_FILE_NOT_FOUND.equals(result.messageKey())
                || StickerToolState.KEY_READ_FAILED.equals(result.messageKey())) {
            statusMessage = Component.translatable(result.messageKey(), result.messageArg()).getString();
        } else {
            statusMessage = Component.translatable(result.messageKey()).getString();
        }
    }

    private void applyWindowInputs() {
        if (mode != StickerMode.WINDOW || frameColorBox == null) return;
        StickerClientController.controller().applyModeWindowInputs(
                frameColorBox.getValue(),
                glassColorBox.getValue(),
                glassAlphaBox.getValue(),
                thicknessBox.getValue(),
                radiusBox.getValue(),
                widthBox.getValue(),
                heightBox.getValue());
    }

    @Override
    public void renderBackground(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        this.renderTransparentBackground(gui);
        gui.fill(left, top, left + PANEL_W, top + PANEL_H, 0xCC181C24);
        gui.renderOutline(left, top, PANEL_W, PANEL_H, 0xFF5A6577);
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        super.render(gui, gallery == null ? mouseX : -1, gallery == null ? mouseY : -1, partialTick);
        gui.drawCenteredString(font, title, left + PANEL_W / 2, top + 8, 0xFFFFFF);

        if (mode == StickerMode.WINDOW) {
            int y = top + 59;
            for (WindowField field : WindowField.modeScreenFields()) {
                gui.drawString(font, Component.translatable(field.modeLabelKey()), left + 16, y, 0xDCE3EC);
                y += 22;
            }
            gui.drawString(font, Component.translatable("gui.hexie.sticker.precision_hint"),
                    left + 14, top + PANEL_H - 22, 0x9BB4D0);
        } else {
            StickerToolState state = StickerClientController.toolState();
            gui.drawString(font, Component.translatable("gui.hexie.sticker.local_image_path"),
                    left + 14, top + 28, 0xDCE3EC);
            String loaded = state.hasLocalImage()
                    ? Component.translatable("gui.hexie.sticker.image_loaded", state.localImageName()).getString()
                    : Component.translatable("gui.hexie.sticker.no_image").getString();
            gui.drawString(font, font.plainSubstrByWidth(loaded, PANEL_W - 28), left + 14, top + 92, 0xA8E0B4);
            if (!statusMessage.isEmpty()) {
                gui.drawString(font, font.plainSubstrByWidth(statusMessage, PANEL_W - 28),
                        left + 14, top + 105, 0xFFD27F);
            }
            gui.drawWordWrap(font, Component.translatable("gui.hexie.sticker.projection_controls"),
                    left + 14, top + 174, PANEL_W - 28, 0x9BB4D0);
            if (gallery != null) gallery.render(gui, mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        return gallery != null ? gallery.mouseClicked(x, y, button) : super.mouseClicked(x, y, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        return gallery != null ? gallery.mouseScrolled(x, y, dx, dy) : super.mouseScrolled(x, y, dx, dy);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        return gallery != null ? gallery.keyPressed(key, scan, mods) : super.keyPressed(key, scan, mods);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        return gallery != null || super.charTyped(codePoint, modifiers);
    }

    @Override
    public void removed() {
        if (gallery != null) gallery.close();
        super.removed();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private void applyCurrentInputs() {
        if (mode == StickerMode.WINDOW) {
            applyWindowInputs();
        } else if (imagePathBox != null) {
            String raw = imagePathBox.getValue().trim().replace("\"", "");
            StickerToolState state = StickerClientController.toolState();
            if (!raw.isEmpty() && (!state.hasLocalImage() || !raw.equals(state.lastLoadedPath()))) {
                loadPath(raw);
            }
        }
    }

    @Override
    public void onClose() {
        if (gallery != null) {
            gallery.close();
            return;
        }
        applyCurrentInputs();
        super.onClose();
    }
}
