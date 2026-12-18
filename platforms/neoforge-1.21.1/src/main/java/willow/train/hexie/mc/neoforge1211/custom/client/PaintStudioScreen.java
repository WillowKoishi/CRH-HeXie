package willow.train.hexie.mc.neoforge1211.custom.client;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.ImageCropResampler;
import willow.train.hexie.custom.paint.PaintCanvasSession;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.mc.neoforge1211.base.client.AquaColorPicker;
import willow.train.hexie.mc.neoforge1211.base.client.AquaEditBox;
import willow.train.hexie.mc.neoforge1211.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.neoforge1211.render.NeoForgeGenieEffectBridge;

/** Common lifecycle, input routing, preset actions and entrance animation for paint studios. */
abstract class PaintStudioScreen<C extends PaintConfig, S extends PaintCanvasSession<C, ?>,
                                 V extends PaintStudioViewport> extends Screen {
    static final int FOOTER_H = 26;
    static final int PRESET_VISIBLE_ROWS = 6;
    static final double SLIDER_FINE_PX_PER_TENTH = 4.0;
    static final double VIEWPORT_FINE_PX_PER_TENTH = 3.0;

    record Rect(int x, int y, int w, int h) {
        boolean contains(double mx, double my) {
            return hit(mx, my, x, y, w, h);
        }
    }

    record Layout(int width, int height, Rect viewport, PaintPresetList presetList) {}

    final S session;
    final V viewport3D;
    final String titleSuffix;
    final FreePaintEntranceAnimator.WorldAnchor worldAnchor;
    final FreePaintEntranceAnimator entranceAnimator = new FreePaintEntranceAnimator();
    private final NeoForgeGenieEffectBridge genieEffect = new NeoForgeGenieEffectBridge();
    final Layout layout;
    private int imageRequest;
    private final String defaultNameKey;
    private final Supplier<List<PaintPresetEntry>> presets;
    private final Consumer<C> onApply;
    private final Runnable presetListener = this::clampPresetScroll;
    private boolean entranceStarted;
    private boolean genieOpenTriggered;

    int screenWinX, screenWinY;
    private int scaledWinW, scaledWinH;
    float uiScale = 1f;
    boolean orbiting3D, panning3D, sliderFineMode;
    double sliderFineAccum;
    int viewportCtrlDragMode;
    int presetScroll;
    String statusMsg = "";
    long statusUntilMs;
    AquaEditBox presetNameBox;
    AquaColorPicker colorPicker;
    CarriageTexturePickerPopup texturePicker;
    ImageImportCropOverlay cropOverlay;
    CrhSharePopup<?, ?> sharePopup;

    PaintStudioScreen(String translationPrefix, String titleSuffix, Layout layout, S session, V viewport,
                      FreePaintEntranceAnimator.WorldAnchor anchor, Supplier<List<PaintPresetEntry>> presets,
                      Consumer<C> onApply) {
        super(Component.translatable(translationPrefix + ".title"));
        this.titleSuffix = titleSuffix == null ? "" : titleSuffix;
        this.layout = layout;
        this.defaultNameKey = translationPrefix + ".default_preset_name";
        this.session = session;
        this.viewport3D = viewport;
        this.worldAnchor = anchor == null ? FreePaintEntranceAnimator.WorldAnchor.NONE : anchor;
        this.presets = presets;
        this.onApply = onApply;
    }

    abstract void resetGeometryDrag();
    abstract void openSharePopup();
    abstract void exportPresetToFile(PaintPresetEntry entry);
    abstract void selectSurfaceByIndex(int index);
    abstract void prepareEntrance();
    abstract void renderEntrance(GuiGraphics gui, float progress, boolean landed);
    abstract void renderWindowLocal(GuiGraphics gui, int localX, int localY, int mouseX, int mouseY,
                                    float partialTick, boolean hideViewportBody);
    abstract boolean clickStudio(double screenX, double screenY, int button, double localX, double localY);
    abstract boolean dragStudio(double screenX, double screenY, int button, double dx, double dy);

    boolean waitForEntrance() {
        return worldAnchor.valid();
    }

    int localPixel(double value) {
        return (int) Math.floor(value);
    }

    int popupDepth() {
        return 400;
    }

    final boolean hasModalPopup() {
        return colorPicker != null || texturePicker != null || cropOverlay != null || sharePopup != null;
    }

    final double toLocalX(double screenX) {
        return (screenX - screenWinX) / uiScale;
    }

    final double toLocalY(double screenY) {
        return (screenY - screenWinY) / uiScale;
    }

    final String currentPresetName() {
        return presetNameBox != null ? presetNameBox.getValue().trim() : session.presetName();
    }

    final void syncNameBoxFromSession() {
        if (presetNameBox != null) {
            presetNameBox.setValue(session.presetName());
        }
    }

    final void setStatus(String msg) {
        this.statusMsg = msg != null ? msg : "";
        this.statusUntilMs = System.currentTimeMillis() + 3500L;
    }

    final void flushSessionStatus() {
        var hint = session.consumeStatus();
        if (hint == null) return;
        if (!hint.arg().isEmpty()) {
            setStatus(tr(hint.langKey(), hint.arg()));
        } else if ("gui.hexie.free_paint.share_imported_ok".equals(hint.langKey())) {
            setStatus(tr(hint.langKey(), tr(defaultNameKey)));
        } else {
            setStatus(tr(hint.langKey()));
        }
    }

    final List<PaintPresetEntry> savedPresets() {
        return presets.get();
    }

    final void clampPresetScroll() {
        presetScroll = Math.clamp(presetScroll, 0, Math.max(0, savedPresets().size() - PRESET_VISIBLE_ROWS));
    }

    @Override
    protected void init() {
        String existingName = presetNameBox != null ? presetNameBox.getValue() : session.presetName();
        super.init();

        float sx = (width - 8.0f) / (float) layout.width;
        float sy = (height - 8.0f) / (float) layout.height;
        uiScale = Math.max(0.45f, Math.min(1.0f, Math.min(sx, sy)));
        scaledWinW = Math.round(layout.width * uiScale);
        scaledWinH = Math.round(layout.height * uiScale);
        screenWinX = Math.max(2, (width - scaledWinW) / 2);
        screenWinY = Math.max(2, (height - scaledWinH) / 2);

        Rect box = layout.presetList.nameBox();
        presetNameBox = new AquaEditBox(font, box.x, box.y, box.w, box.h,
                Component.translatable("gui.hexie.free_paint.preset_name"));
        presetNameBox.setMaxLength(PaintLimits.MAX_PRESET_NAME_LENGTH);
        presetNameBox.setValue(existingName != null ? existingName : "");
        presetNameBox.setHint(Component.translatable("gui.hexie.free_paint.preset_name_hint"));
        addWidget(presetNameBox);

        if (!entranceStarted) {
            entranceStarted = true;
            CustomClientAssetCache.addPresetChangeListener(presetListener);
            if (session.isView2DMode() || !waitForEntrance()) openWindow();
            entranceAnimator.startRandom(worldAnchor);
        } else if (genieEffect.isClosing()) {
            finishClosingNow();
        } else if (genieEffect.isOpening()) {
            genieEffect.finishImmediately();
        }
        clampPresetScroll();
    }

    private void openWindow() {
        if (genieOpenTriggered) return;
        genieOpenTriggered = true;
        genieEffect.startOpen();
    }

    @Override
    public void onClose() {
        entranceAnimator.finishImmediately();
        closePopups();
        if (genieEffect.isClosing()) {
            finishClosingNow();
            return;
        }
        endAllInteractions();
        setDragging(false);
        clearFocus();
        if (!genieOpenTriggered) {
            finishClosingNow();
            return;
        }
        genieEffect.startClose();
    }

    private void finishClosingNow() {
        genieEffect.finishImmediately();
        super.onClose();
    }

    final void closePopups() {
        imageRequest++;
        if (cropOverlay != null) {
            cropOverlay.close();
            cropOverlay = null;
        }
        if (sharePopup != null) {
            sharePopup.close();
            sharePopup = null;
        }
        colorPicker = null;
        texturePicker = null;
    }

    final void endAllInteractions() {
        session.endStroke();
        orbiting3D = panning3D = sliderFineMode = false;
        sliderFineAccum = 0.0;
        viewportCtrlDragMode = 0;
        resetGeometryDrag();
    }

    @Override
    public void removed() {
        CustomClientAssetCache.removePresetChangeListener(presetListener);
        closePopups();
        endAllInteractions();
        genieEffect.close();
        super.removed();
    }

    private static void activateBrush(PaintConfig config) {
        switch (config) {
            case PanelConfig panel -> CustomClientAssetCache.setActiveBrushPanelConfig(panel);
            case OmniConfig omni -> CustomClientAssetCache.setActiveBrushOmniConfig(omni);
            case RoofConfig roof -> CustomClientAssetCache.setActiveBrushRoofConfig(roof);
        }
    }

    final void commitApplyAndClose() {
        try {
            session.setPresetName(currentPresetName());
            var exported = session.exportConfig(
                    CustomClientAssetCache::serverKnowsHash,
                    CustomClientAssetCache::putLocalBlob);
            for (Map.Entry<String, byte[]> entry : exported.dirtyPngBlobs().entrySet()) {
                if (!CustomNetworkHandlers.sendAssetUpload(AssetKind.PAINT_PNG, entry.getKey(), entry.getValue())) return;
            }
            C result = exported.config();
            activateBrush(result);
            if (onApply != null) {
                onApply.accept(result);
            }
            onClose();
        } catch (IOException ex) {
            setStatus(tr("gui.hexie.free_paint.encode_failed", ex.getMessage()));
        }
    }

    final void loadPreset(PaintPresetEntry entry) {
        if (session.loadPreset(entry, CustomClientAssetCache::getRawBlob)) {
            syncNameBoxFromSession();
            flushSessionStatus();
        }
    }

    final void deletePreset(PaintPresetEntry entry) {
        CustomNetworkHandlers.sendPaintPresetDelete(entry.id());
        if (entry.id().equals(session.presetId())) session.setPresetId("");
    }

    final void renderPresets(GuiGraphics gui, int mx, int my, float partialTick) {
        layout.presetList.render(this, gui, font, mx, my, partialTick);
    }

    final void extractTexture(Consumer<int[]> apply) {
        texturePicker = new CarriageTexturePickerPopup(width, height, session.resolutionSize(), pixels -> {
            apply.accept(pixels);
            flushSessionStatus();
        }, () -> texturePicker = null);
    }

    final void importImage(int targetWidth, int targetHeight, Consumer<ImageCropResampler.CropResult> apply) {
        int request = ++imageRequest;
        ImageImportCropOverlay.openFilePickerAsync(image -> {
            if (request != imageRequest || hasModalPopup()) return;
            cropOverlay = new ImageImportCropOverlay(width, height, targetWidth, targetHeight, image, result -> {
                apply.accept(new ImageCropResampler.CropResult(result.width(), result.height(),
                        result.argbPixels(), result.compositeAlpha()));
                cropOverlay = null;
                flushSessionStatus();
            }, () -> cropOverlay = null);
        }, error -> {
            if (request == imageRequest) setStatus(error);
        });
    }

    final void commitSavePreset() {
        try {
            var exported = session.exportForPresetSave(currentPresetName(), tr(defaultNameKey),
                    CustomClientAssetCache::serverKnowsHash, CustomClientAssetCache::putLocalBlob);
            PaintConfig config = exported.config();
            String name = config.presetName();
            if (presetNameBox != null) presetNameBox.setValue(name);
            Map<String, byte[]> blobs = exported.dirtyPngBlobs();
            switch (config) {
                case PanelConfig panel -> CustomNetworkHandlers.sendPaintPresetSavePanel(panel.presetId(), name, panel, blobs);
                case OmniConfig omni -> CustomNetworkHandlers.sendPaintPresetSaveOmni(omni.presetId(), name, omni, blobs);
                case RoofConfig roof -> CustomNetworkHandlers.sendPaintPresetSaveRoof(roof.presetId(), name, roof, blobs);
            }
            activateBrush(config);
            setStatus(tr("gui.hexie.free_paint.preset_saved", name));
        } catch (IOException ex) {
            setStatus(tr("gui.hexie.free_paint.encode_failed", ex.getMessage()));
        }
    }

    @Override
    public void renderBackground(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        // Rendered inside render() to preserve Aqua Genie capture & transition cleanly.
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        if (session.consumeTextureChanges()) viewport3D.markAllDirty();
        float progress = entranceAnimator.updateFrame();
        boolean arriving = entranceAnimator.isActive();

        if (!genieOpenTriggered) {
            prepareEntrance();
            if (arriving && !entranceAnimator.shouldTriggerGenie(progress)) {
                renderEntrance(gui, progress, false);
                return;
            }
            openWindow();
        }

        if (genieEffect.isAnimating()) {
            boolean closing = genieEffect.isClosing();
            boolean animating = genieEffect.renderFrame(
                    gui, width, height, screenWinX, screenWinY, scaledWinW, scaledWinH,
                    InteractionHand.MAIN_HAND,
                    () -> renderScaledWindow(gui, -1000, -1000, partialTick, !closing));
            if (animating) {
                if (!closing && !session.isView2DMode()) renderEntrance(gui, progress, !arriving);
                return;
            }
            if (closing) {
                finishClosingNow();
                return;
            }
        }

        renderTransparentBackground(gui);
        boolean hideViewport = !session.isView2DMode() && arriving;
        renderScaledWindow(gui, mouseX, mouseY, partialTick, hideViewport);
        if (hideViewport) renderEntrance(gui, progress, false);
        if (hasModalPopup()) renderPopup(gui, mouseX, mouseY);
    }

    private void renderScaledWindow(GuiGraphics gui, int mouseX, int mouseY, float partialTick, boolean hideViewport) {
        boolean modal = hasModalPopup();
        int localX = modal ? -1000 : localPixel(toLocalX(mouseX));
        int localY = modal ? -1000 : localPixel(toLocalY(mouseY));
        gui.pose().pushPose();
        try {
            gui.pose().translate(screenWinX, screenWinY, 0f);
            if (uiScale < 0.999f) gui.pose().scale(uiScale, uiScale, 1f);
            renderWindowLocal(gui, localX, localY, mouseX, mouseY, partialTick, hideViewport);
        } finally {
            gui.pose().popPose();
        }
    }

    private void renderPopup(GuiGraphics gui, int mouseX, int mouseY) {
        gui.pose().pushPose();
        try {
            gui.pose().translate(0f, 0f, popupDepth());
            if (colorPicker != null) colorPicker.render(gui, font, mouseX, mouseY);
            if (texturePicker != null) texturePicker.render(gui, font, mouseX, mouseY);
            if (cropOverlay != null) cropOverlay.render(gui, font, mouseX, mouseY);
            if (sharePopup != null) sharePopup.render(gui, font, mouseX, mouseY);
        } finally {
            gui.pose().popPose();
        }
    }

    @Override
    public boolean mouseClicked(double screenX, double screenY, int button) {
        if (genieEffect.isAnimating()) return true;
        if (entranceAnimator.isActive()) {
            entranceAnimator.finishImmediately();
            openWindow();
            return true;
        }
        if (sharePopup != null) return sharePopup.mouseClicked(screenX, screenY, button);
        if (cropOverlay != null) return cropOverlay.mouseClicked(screenX, screenY, button);
        if (texturePicker != null) return texturePicker.mouseClicked(screenX, screenY, button);
        if (colorPicker != null) {
            if (!colorPicker.mouseClicked(screenX, screenY, button)) colorPicker = null;
            return true;
        }
        double localX = toLocalX(screenX), localY = toLocalY(screenY);
        if (presetNameBox != null) {
            if (presetNameBox.mouseClicked(localX, localY, button)) {
                setFocused(presetNameBox);
                presetNameBox.setFocused(true);
                return true;
            }
            if (getFocused() == presetNameBox || presetNameBox.isFocused()) {
                presetNameBox.setFocused(false);
                setFocused(null);
            }
        }
        if (button == 0 && layout.presetList.click(this, localX, localY)) return true;
        return clickStudio(screenX, screenY, button, localX, localY);
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (genieEffect.isAnimating() || entranceAnimator.isActive()) return true;
        if (sharePopup != null || texturePicker != null) return true;
        if (cropOverlay != null) return cropOverlay.mouseDragged(x, y, button);
        if (colorPicker != null) return colorPicker.mouseDragged(x, y);
        return dragStudio(x, y, button, dx, dy)
                || super.mouseDragged(toLocalX(x), toLocalY(y), button, dx / uiScale, dy / uiScale);
    }

    @Override
    public boolean mouseReleased(double screenMx, double screenMy, int button) {
        if (genieEffect.isAnimating()) return true;
        if (sharePopup != null) return true;
        if (cropOverlay != null) return cropOverlay.mouseReleased();
        if (colorPicker != null) return colorPicker.mouseReleased();
        endAllInteractions();
        return super.mouseReleased(toLocalX(screenMx), toLocalY(screenMy), button);
    }

    @Override
    public boolean mouseScrolled(double screenX, double screenY, double scrollX, double scrollY) {
        if (genieEffect.isAnimating() || entranceAnimator.isActive()) return true;
        if (sharePopup != null) return sharePopup.mouseScrolled(scrollY);
        if (cropOverlay != null) return cropOverlay.mouseScrolled(scrollY);
        if (texturePicker != null) return texturePicker.mouseScrolled(scrollY);
        if (colorPicker != null) return true;
        double mx = toLocalX(screenX), my = toLocalY(screenY);
        if (!session.isView2DMode() && layout.viewport.contains(mx, my)) {
            viewport3D.zoom(scrollY);
            return true;
        }
        if (layout.presetList.bounds().contains(mx, my)) {
            presetScroll -= (int) Math.signum(scrollY);
            clampPresetScroll();
            return true;
        }
        return super.mouseScrolled(mx, my, scrollX, scrollY);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (genieEffect.isAnimating()) return true;
        if (sharePopup != null) return sharePopup.charTyped(codePoint);
        if (texturePicker != null) return texturePicker.charTyped(codePoint);
        if (cropOverlay != null || colorPicker != null) return true;
        if (presetNameBox != null && presetNameBox.isFocused()) {
            return presetNameBox.charTyped(codePoint, modifiers);
        }
        return super.charTyped(codePoint, modifiers);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (genieEffect.isAnimating()) {
            if (keyCode == 256) onClose();
            return true;
        }
        if (sharePopup != null) return sharePopup.keyPressed(keyCode);
        if (cropOverlay != null) return cropOverlay.keyPressed(keyCode);
        if (texturePicker != null) return texturePicker.keyPressed(keyCode);
        if (colorPicker != null) {
            if (keyCode == 256) {
                colorPicker.cancelAndClose();
                return true;
            }
            return true;
        }
        if (presetNameBox != null && presetNameBox.isFocused()) {
            if (keyCode == 256) {
                presetNameBox.setFocused(false);
                setFocused(null);
                return true;
            }
            return presetNameBox.keyPressed(keyCode, scanCode, modifiers);
        }
        if (hasControlDown()) {
            if (keyCode == 90) {
                session.undo();
                return true;
            }
            if (keyCode == 89) {
                session.redo();
                return true;
            }
        }
        if (keyCode >= 49 && keyCode <= 54) {
            selectSurfaceByIndex(keyCode - 49);
            return true;
        }
        if (keyCode == 82) {
            resetCamera();
            return true;
        }
        if (keyCode == 71) {
            session.toggleShowGrid();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    final void resetCamera() {
        viewport3D.snapIsoReset();
        if (hasShiftDown() && !session.isView2DMode()) {
            entranceAnimator.startRandom(worldAnchor);
            setStatus(tr(entranceAnimator.currentStyle().langKey()));
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    static boolean hit(double mx, double my, int bx, int by, int bw, int bh) {
        return mx >= bx && mx < bx + bw && my >= by && my < by + bh;
    }

    static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }
}
