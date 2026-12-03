package willow.train.hexie.ui.paint;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.PaintBackMode;
import willow.train.hexie.core.paint.PaintImageCodec;
import willow.train.hexie.core.paint.PaintLimits;
import willow.train.hexie.core.paint.PaintPresetEntry;
import willow.train.hexie.core.paint.PaintResolution;
import willow.train.hexie.ui.screens.itrains.aqua.AquaColorPicker;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;
import willow.train.hexie.ui.screens.itrains.aqua.iTrainsGenieEffect;

/**
 * Mac OS X Aqua-styled Free Paint (随心画 / 随心涂) Pixel Studio Screen:
 * - 16x16 (default) or 32x32 pixel editing for Front and Back faces.
 * - Default back mode is INDEPENDENT (initialized with 25G interior panel look), switchable to MIRROR_FRONT or DEFAULT_25G_BACK.
 * - Editable panel thickness (1..16 sixteenths, default 2) and translation along the thickness normal axis (-8..+8) with live cross-section preview.
 * - Tools: Brush, Eraser, Fill Bucket, Line, Rectangle, Eyedropper, Flip H/V, Rotate 90°, Grid toggle, Undo/Redo.
 * - Extract existing carriage panel livery as a base canvas ({@link CarriageTexturePickerPopup}).
 * - Local image import with interactive free-pan crop overlay ({@link ImageImportCropOverlay}).
 * - One-click switch to any saved livery preset + Save to Creative Mode Inventory button.
 */
public final class FreePaintScreen extends Screen {
    private enum Tool {
        BRUSH, ERASER, FILL, LINE, RECT, EYEDROPPER
    }

    private static final int WIN_W = 472;
    private static final int WIN_H = 276;
    private static final int CANVAS_PX = 160;
    private static final int MAX_UNDO = 40;

    // Classic Chinese railway livery quick palette
    private static final int[] RAILWAY_SWATCHES = {
            0x1E5631, // 25G / 绿皮车绿
            0xE6C229, // 25G 黄腰带
            0xB82424, // 25G 红皮红
            0x1D4E89, // 25K/25T 蓝
            0xECEAE2, // 复兴号/动车白
            0xD6D2C4, // 25G 内壁米白
            0xC83E2B, // 复兴号红腰带
            0x2B303A, // 车窗深灰
            0x6E7887, // 金属银灰
            0x1A1D22, // 纯黑
            0xFFFFFF, // 纯白
            0x2C8C99  // CRH 青蓝
    };

    private final FreePaintConfig initialConfig;
    private final String titleSuffix;
    private final Consumer<FreePaintConfig> onApply;

    private int winX, winY;
    private int canvasX, canvasY;

    private PaintResolution resolution;
    private PaintBackMode backMode;
    private int thickness;
    private int depthOffset;
    private int edgeColorRgb;
    private String presetId;

    private int[] frontPixels;
    private int[] backPixels;
    private boolean editingBack = false;
    private boolean backCustomized = false;

    private Tool tool = Tool.BRUSH;
    private int currentColorRgb = 0x1E5631;
    private boolean showGrid = true;

    private final Deque<int[]> undoStack = new ArrayDeque<>();
    private final Deque<int[]> redoStack = new ArrayDeque<>();
    private boolean paintingStroke = false;
    private int shapeStartX = -1, shapeStartY = -1;
    private int shapeHoverX = -1, shapeHoverY = -1;
    private int[] shapeBaseSnapshot = null;

    private int presetScroll = 0;
    private String statusMsg = "";
    private long statusUntilMs = 0L;

    private EditBox presetNameBox;
    private AquaColorPicker colorPicker;
    private CarriageTexturePickerPopup texturePicker;
    private ImageImportCropOverlay cropOverlay;

    private final iTrainsGenieEffect genieEffect = new iTrainsGenieEffect();
    private boolean genieOpenTriggered = false;

    public FreePaintScreen(FreePaintConfig initialConfig, String titleSuffix, Consumer<FreePaintConfig> onApply) {
        super(Component.translatable("gui.hexie.free_paint.title"));
        this.initialConfig = initialConfig != null ? initialConfig : FreePaintConfig.DEFAULT;
        this.titleSuffix = titleSuffix != null ? titleSuffix : "";
        this.onApply = onApply;

        this.resolution = this.initialConfig.resolution();
        this.backMode = this.initialConfig.backMode();
        this.thickness = this.initialConfig.thickness();
        this.depthOffset = this.initialConfig.depthOffset();
        this.edgeColorRgb = this.initialConfig.edgeColorRgb();
        this.presetId = this.initialConfig.presetId();

        int sz = this.resolution.size();
        this.frontPixels = loadPixelsOrDefault(this.initialConfig.frontHash(), sz, true);
        if (this.initialConfig.hasBackTexture()) {
            this.backPixels = loadPixelsOrDefault(this.initialConfig.backHash(), sz, false);
            this.backCustomized = true;
        } else {
            this.backPixels = PaintImageCodec.generateDefault25GBackPixels(sz);
            this.backCustomized = false;
        }
    }

    private static int[] loadPixelsOrDefault(String hash, int targetSize, boolean isFront) {
        var client = HexieBridges.Client.freePaintClient();
        if (client != null && hash != null && !hash.isEmpty()) {
            byte[] png = client.getOrRequestBlob(hash);
            if (png != null) {
                var decoded = PaintImageCodec.decodeAndValidate(png);
                if (decoded != null) {
                    if (decoded.width() == targetSize) {
                        return decoded.argbPixels().clone();
                    }
                    return resampleArgb(decoded.argbPixels(), decoded.width(), targetSize);
                }
            }
        }
        return isFront
                ? PaintImageCodec.generateDefault25GFrontPixels(targetSize)
                : PaintImageCodec.generateDefault25GBackPixels(targetSize);
    }

    private static int[] resampleArgb(int[] src, int oldSize, int newSize) {
        int[] out = new int[newSize * newSize];
        for (int y = 0; y < newSize; y++) {
            int sy = Math.min(oldSize - 1, (y * oldSize) / newSize);
            for (int x = 0; x < newSize; x++) {
                int sx = Math.min(oldSize - 1, (x * oldSize) / newSize);
                out[y * newSize + x] = src[sy * oldSize + sx];
            }
        }
        return out;
    }

    @Override
    protected void init() {
        String presetName = presetNameBox != null ? presetNameBox.getValue() : initialConfig.presetName();
        super.init();
        winX = Math.max(4, (width - WIN_W) / 2);
        winY = Math.max(4, (height - WIN_H) / 2);
        canvasX = winX + 108;
        canvasY = winY + 46;

        presetNameBox = new EditBox(font, winX + 278, winY + 216, 118, 16,
                Component.translatable("gui.hexie.free_paint.preset_name"));
        presetNameBox.setMaxLength(PaintLimits.MAX_PRESET_NAME_LENGTH);
        presetNameBox.setValue(presetName);
        presetNameBox.setHint(Component.translatable("gui.hexie.free_paint.preset_name_hint"));
        addRenderableWidget(presetNameBox);

        if (!genieOpenTriggered) {
            genieOpenTriggered = true;
            genieEffect.startOpen();
        } else if (genieEffect.isClosing()) {
            finishClosingNow();
        } else if (genieEffect.isOpening()) {
            genieEffect.finishImmediately();
        }
    }

    @Override
    public void onClose() {
        if (genieEffect.isClosing()) {
            finishClosingNow();
            return;
        }
        colorPicker = null;
        texturePicker = null;
        cropOverlay = null;
        paintingStroke = false;
        shapeBaseSnapshot = null;
        setDragging(false);
        clearFocus();
        genieEffect.startClose();
    }

    private void finishClosingNow() {
        genieEffect.finishImmediately();
        super.onClose();
    }

    @Override
    public void removed() {
        genieEffect.close();
        colorPicker = null;
        texturePicker = null;
        cropOverlay = null;
        paintingStroke = false;
        shapeBaseSnapshot = null;
        super.removed();
    }

    private int[] activePixels() {
        return editingBack ? backPixels : frontPixels;
    }

    private void setActivePixels(int[] px) {
        if (editingBack) {
            backPixels = px;
            backCustomized = true;
        } else {
            frontPixels = px;
        }
    }

    private void pushUndoSnapshot() {
        if (undoStack.size() >= MAX_UNDO) undoStack.removeLast();
        undoStack.push(activePixels().clone());
        redoStack.clear();
    }

    private void undo() {
        if (undoStack.isEmpty()) return;
        redoStack.push(activePixels().clone());
        setActivePixels(undoStack.pop());
    }

    private void redo() {
        if (redoStack.isEmpty()) return;
        undoStack.push(activePixels().clone());
        setActivePixels(redoStack.pop());
    }

    private void setStatus(String msg) {
        statusMsg = msg;
        statusUntilMs = System.currentTimeMillis() + 3500L;
    }

    private void switchResolution(PaintResolution nextRes) {
        if (nextRes == resolution) return;
        int oldSize = resolution.size();
        int newSize = nextRes.size();
        frontPixels = resampleArgb(frontPixels, oldSize, newSize);
        backPixels = resampleArgb(backPixels, oldSize, newSize);
        resolution = nextRes;
        undoStack.clear();
        redoStack.clear();
    }

    private void loadPresetIntoCanvas(PaintPresetEntry preset) {
        if (preset == null) return;
        FreePaintConfig cfg = preset.config();
        resolution = cfg.resolution();
        backMode = cfg.backMode();
        thickness = cfg.thickness();
        depthOffset = cfg.depthOffset();
        edgeColorRgb = cfg.edgeColorRgb();
        presetId = preset.id();
        if (presetNameBox != null) presetNameBox.setValue(preset.name());
        int sz = resolution.size();
        frontPixels = loadPixelsOrDefault(cfg.frontHash(), sz, true);
        if (cfg.hasBackTexture()) {
            backPixels = loadPixelsOrDefault(cfg.backHash(), sz, false);
            backCustomized = true;
        } else {
            backPixels = PaintImageCodec.generateDefault25GBackPixels(sz);
            backCustomized = false;
        }
        undoStack.clear();
        redoStack.clear();
        setStatus(Component.translatable("gui.hexie.free_paint.preset_loaded", preset.name()).getString());
    }

    private record EncodedPair(FreePaintConfig config, byte[] frontPng, byte[] backPng) {}

    private EncodedPair buildEncodedConfig() {
        try {
            int sz = resolution.size();
            byte[] frontPng = PaintImageCodec.encodeArgbToPng(sz, frontPixels);
            String frontHash = PaintLimits.sha256Hex(frontPng);

            var client = HexieBridges.Client.freePaintClient();
            if (client != null) client.putLocalBlob(frontHash, frontPng);

            byte[] backPng = null;
            String backHash = "";
            if (backMode == PaintBackMode.INDEPENDENT && backCustomized) {
                backPng = PaintImageCodec.encodeArgbToPng(sz, backPixels);
                backHash = PaintLimits.sha256Hex(backPng);
                if (client != null) client.putLocalBlob(backHash, backPng);
            }

            int sampledEdge = PaintImageCodec.sampleEdgeColorRgb(sz, frontPixels);
            String pname = presetNameBox != null ? presetNameBox.getValue().trim() : "";
            FreePaintConfig cfg = new FreePaintConfig(
                    frontHash, backHash, resolution, backMode, thickness, depthOffset, sampledEdge, presetId, pname);
            return new EncodedPair(cfg, frontPng, backPng);
        } catch (Throwable t) {
            setStatus("Encode failed: " + t.getMessage());
            return null;
        }
    }

    private void commitApplyAndClose() {
        EncodedPair pair = buildEncodedConfig();
        if (pair == null) return;
        if (onApply != null) {
            onApply.accept(pair.config);
        }
        onClose();
    }

    private void commitSavePreset() {
        EncodedPair pair = buildEncodedConfig();
        if (pair == null) return;
        String name = presetNameBox != null ? presetNameBox.getValue().trim() : "";
        if (name.isEmpty()) {
            name = Component.translatable("gui.hexie.free_paint.default_preset_name").getString();
            if (presetNameBox != null) presetNameBox.setValue(name);
        }
        String newId = (presetId == null || presetId.isEmpty()) ? UUID.randomUUID().toString() : presetId;
        presetId = newId;
        var client = HexieBridges.Client.freePaintClient();
        byte[] uploadFront = (client != null && client.serverKnowsHash(pair.config.frontHash())) ? null : pair.frontPng;
        byte[] uploadBack = (pair.backPng != null && client != null && client.serverKnowsHash(pair.config.backHash()))
                ? null : pair.backPng;
        HexieBridges.sync().sendFreePaintPresetSave(newId, name, pair.config.withPreset(newId, name), uploadFront, uploadBack);
        if (client != null) client.setActiveStampConfig(pair.config.withPreset(newId, name));
        setStatus(Component.translatable("gui.hexie.free_paint.preset_saved", name).getString());
    }

    @Override
    public void renderBackground(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        // The backdrop is drawn before the window; Screen's default background would blur it.
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        if (genieEffect.isAnimating()) {
            boolean wasClosing = genieEffect.isClosing();
            boolean stillAnimating = genieEffect.renderFrame(
                    gui, width, height, winX, winY, WIN_W, WIN_H,
                    InteractionHand.MAIN_HAND,
                    () -> renderWindow(gui, -1000, -1000, partialTick));
            if (stillAnimating) return;
            if (wasClosing) {
                finishClosingNow();
                return;
            }
        }

        renderTransparentBackground(gui);
        renderWindow(gui, mouseX, mouseY, partialTick);

        if (colorPicker != null) colorPicker.render(gui, font, mouseX, mouseY);
        if (texturePicker != null) texturePicker.render(gui, font, mouseX, mouseY);
        if (cropOverlay != null) cropOverlay.render(gui, font, mouseX, mouseY);
    }

    private void renderWindow(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        // Main Aqua window frame
        gui.fill(winX, winY, winX + WIN_W, winY + WIN_H, AquaTheme.WINDOW_BG_A);
        gui.fillGradient(winX, winY, winX + WIN_W, winY + 20, AquaTheme.TITLEBAR_TOP, AquaTheme.TITLEBAR_BOT);
        gui.fillGradient(winX, winY + 20, winX + WIN_W, winY + 40, AquaTheme.TOOLBAR_TOP, AquaTheme.TOOLBAR_BOT);
        gui.fillGradient(winX, winY + WIN_H - 26, winX + WIN_W, winY + WIN_H, AquaTheme.FOOTER_TOP, AquaTheme.FOOTER_BOT);
        gui.renderOutline(winX, winY, WIN_W, WIN_H, AquaTheme.BORDER_OUTER);

        String header = titleSuffix.isEmpty() ? title.getString() : (title.getString() + " - " + titleSuffix);
        AquaTheme.drawTextCentered(gui, font, header, winX + WIN_W / 2, winY + 6, AquaTheme.TEXT_PRIMARY);

        // Top toolbar: [Front] [Back] | [16x16] [32x32] | [Extract Carriage] [Import Image]
        int ty = winY + 22;
        drawBtn(gui, winX + 8, ty, 44, 15, tr("gui.hexie.free_paint.front"), mouseX, mouseY, !editingBack);
        drawBtn(gui, winX + 54, ty, 44, 15, tr("gui.hexie.free_paint.back"), mouseX, mouseY, editingBack);

        drawBtn(gui, winX + 108, ty, 38, 15, "16x16", mouseX, mouseY, resolution == PaintResolution.RES_16);
        drawBtn(gui, winX + 148, ty, 38, 15, "32x32", mouseX, mouseY, resolution == PaintResolution.RES_32);

        drawBtn(gui, winX + 196, ty, 78, 15, tr("gui.hexie.free_paint.extract_btn"), mouseX, mouseY, false);
        drawBtn(gui, winX + 278, ty, 74, 15, tr("gui.hexie.free_paint.import_btn"), mouseX, mouseY, false);
        drawBtn(gui, winX + 356, ty, 108, 15, backModeLabel(), mouseX, mouseY, false);

        // Left sidebar: Tools + Transform + Swatches
        renderLeftPanel(gui, mouseX, mouseY);

        // Center: Pixel Canvas + Geometry Sliders below
        renderCanvas(gui, mouseX, mouseY);
        renderGeometryControls(gui, mouseX, mouseY);

        // Right sidebar: Saved Liveries (Creative Mode presets) + Save Preset
        renderRightPresetsPanel(gui, mouseX, mouseY);

        // Footer: Status + [Cancel] [Apply]
        int fy = winY + WIN_H - 22;
        if (!statusMsg.isEmpty() && System.currentTimeMillis() < statusUntilMs) {
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, statusMsg, 270), winX + 10, fy + 5, AquaTheme.TEXT_HEADER_NAVY);
        } else {
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, tr("gui.hexie.free_paint.footer_hint"), WIN_W - 170),
                    winX + 10, fy + 5, AquaTheme.TEXT_SECONDARY);
        }
        drawBtn(gui, winX + WIN_W - 154, fy + 1, 68, 17, Component.translatable("gui.cancel").getString(), mouseX, mouseY, false);
        drawBtn(gui, winX + WIN_W - 80, fy + 1, 72, 17, tr("gui.hexie.free_paint.apply"), mouseX, mouseY, true);

        super.render(gui, mouseX, mouseY, partialTick);
    }

    private void renderLeftPanel(GuiGraphics gui, int mouseX, int mouseY) {
        int lx = winX + 8;
        int ly = winY + 46;
        gui.fill(lx - 2, ly - 2, lx + 94, winY + WIN_H - 30, AquaTheme.SIDEBAR_BG);
        gui.renderOutline(lx - 2, ly - 2, 96, WIN_H - 74, AquaTheme.BORDER_INNER);

        String[] toolLabels = {
                tr("gui.hexie.free_paint.tool_brush"),
                tr("gui.hexie.free_paint.tool_eraser"),
                tr("gui.hexie.free_paint.tool_fill"),
                tr("gui.hexie.free_paint.tool_line"),
                tr("gui.hexie.free_paint.tool_rect"),
                tr("gui.hexie.free_paint.tool_pick")
        };
        Tool[] tools = Tool.values();
        for (int i = 0; i < tools.length; i++) {
            int col = i % 2;
            int row = i / 2;
            int bx = lx + col * 46;
            int by = ly + row * 17;
            drawBtn(gui, bx, by, 44, 15, toolLabels[i], mouseX, mouseY, tool == tools[i]);
        }

        // Utility row: Flip H, Flip V, Rot 90, Grid, Undo, Redo
        int uy = ly + 56;
        drawBtn(gui, lx, uy, 29, 14, "H<>", mouseX, mouseY, false);
        drawBtn(gui, lx + 31, uy, 29, 14, "V<>", mouseX, mouseY, false);
        drawBtn(gui, lx + 62, uy, 29, 14, "90°", mouseX, mouseY, false);
        drawBtn(gui, lx, uy + 16, 29, 14, tr("gui.hexie.free_paint.grid"), mouseX, mouseY, showGrid);
        drawBtn(gui, lx + 31, uy + 16, 29, 14, "<-", mouseX, mouseY, false);
        drawBtn(gui, lx + 62, uy + 16, 29, 14, "->", mouseX, mouseY, false);

        // Current color swatch (opens AquaColorPicker)
        int cy = uy + 36;
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint.color"), lx, cy, AquaTheme.TEXT_PRIMARY);
        int swX = lx + 44, swY = cy - 2;
        gui.fill(swX, swY, swX + 46, swY + 14, 0xFF000000 | currentColorRgb);
        gui.renderOutline(swX, swY, 46, 14, AquaTheme.BORDER_OUTER);

        // Railway quick palette (4x3 grid)
        int py = cy + 18;
        for (int i = 0; i < RAILWAY_SWATCHES.length; i++) {
            int col = i % 4;
            int row = i / 4;
            int sx = lx + col * 23;
            int sy = py + row * 18;
            int rgb = RAILWAY_SWATCHES[i];
            gui.fill(sx, sy, sx + 20, sy + 15, 0xFF000000 | rgb);
            gui.renderOutline(sx, sy, 20, 15, rgb == currentColorRgb ? AquaTheme.AQUA_BLUE : AquaTheme.BORDER_OUTER);
        }
    }

    private void renderCanvas(GuiGraphics gui, int mouseX, int mouseY) {
        int sz = resolution.size();
        int cell = CANVAS_PX / sz;

        gui.fill(canvasX - 2, canvasY - 2, canvasX + CANVAS_PX + 2, canvasY + CANVAS_PX + 2, 0xFF2B303A);
        int[] pixels = activePixels();

        // If viewing back in MIRROR_FRONT mode, show mirrored front preview
        boolean backLocked = editingBack && backMode != PaintBackMode.INDEPENDENT;
        int[] display = pixels;
        if (editingBack && backMode == PaintBackMode.MIRROR_FRONT) {
            display = new int[sz * sz];
            for (int y = 0; y < sz; y++) {
                for (int x = 0; x < sz; x++) {
                    display[y * sz + x] = frontPixels[y * sz + (sz - 1 - x)];
                }
            }
        } else if (editingBack && backMode == PaintBackMode.DEFAULT_25G_BACK) {
            display = PaintImageCodec.generateDefault25GBackPixels(sz);
        }

        for (int y = 0; y < sz; y++) {
            for (int x = 0; x < sz; x++) {
                int rx = canvasX + x * cell;
                int ry = canvasY + y * cell;
                int bg = ((x + y) & 1) == 0 ? 0xFFD0D4DA : 0xFFB4B9C2;
                gui.fill(rx, ry, rx + cell, ry + cell, bg);
                int argb = display[y * sz + x];
                if (((argb >>> 24) & 0xFF) > 0) {
                    gui.fill(rx, ry, rx + cell, ry + cell, argb);
                }
                if (showGrid && cell >= 5) {
                    gui.fill(rx, ry, rx + cell, ry + 1, 0x22000000);
                    gui.fill(rx, ry, rx + 1, ry + cell, 0x22000000);
                }
            }
        }

        // Hover pixel cursor
        if (!backLocked && isInCanvas(mouseX, mouseY) && colorPicker == null && texturePicker == null && cropOverlay == null) {
            int px = (mouseX - canvasX) / cell;
            int py = (mouseY - canvasY) / cell;
            gui.renderOutline(canvasX + px * cell, canvasY + py * cell, cell, cell, 0xFFFFFFFF);
        }

        if (backLocked) {
            gui.fill(canvasX, canvasY + CANVAS_PX - 18, canvasX + CANVAS_PX, canvasY + CANVAS_PX, 0xBB181E28);
            AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, tr("gui.hexie.free_paint.back_readonly"), CANVAS_PX - 8),
                    canvasX + CANVAS_PX / 2, canvasY + CANVAS_PX - 13, 0xFFE6C229);
        }
    }

    private void renderGeometryControls(GuiGraphics gui, int mouseX, int mouseY) {
        int gx = canvasX;
        int gy = canvasY + CANVAS_PX + 6;

        // Thickness controls: [-] [Thickness: N/16] [+]
        drawBtn(gui, gx, gy, 16, 15, "-", mouseX, mouseY, false);
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, tr("gui.hexie.free_paint.thickness", thickness), 72),
                gx + 54, gy + 3, AquaTheme.TEXT_PRIMARY);
        drawBtn(gui, gx + 92, gy, 16, 15, "+", mouseX, mouseY, false);

        // Depth Offset controls: [-] [Offset: ±N/16] [+]
        int oy = gy + 19;
        drawBtn(gui, gx, oy, 16, 15, "-", mouseX, mouseY, false);
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, tr("gui.hexie.free_paint.offset", depthOffset), 72),
                gx + 54, oy + 3, AquaTheme.TEXT_PRIMARY);
        drawBtn(gui, gx + 92, oy, 16, 15, "+", mouseX, mouseY, false);

        // Live 1-block cross-section mini diagram (right of thickness/offset)
        int dx = gx + 114, dy = gy, dw = 46, dh = 34;
        gui.fill(dx, dy, dx + dw, dy + dh, 0xFF20252E);
        gui.renderOutline(dx, dy, dw, dh, AquaTheme.BORDER_OUTER);
        FreePaintConfig previewCfg = FreePaintConfig.DEFAULT.withGeometry(thickness, depthOffset);
        int slabX0 = dx + 2 + Math.round(previewCfg.minAlongNormal() * (dw - 4));
        int slabX1 = Math.max(slabX0 + 2, dx + 2 + Math.round(previewCfg.maxAlongNormal() * (dw - 4)));
        gui.fill(slabX0, dy + 4, slabX1, dy + dh - 4, 0xFF348CF2);
        gui.fill(slabX1 - 1, dy + 4, slabX1, dy + dh - 4, 0xFFE6C229); // Front face marker
    }

    private void renderRightPresetsPanel(GuiGraphics gui, int mouseX, int mouseY) {
        int rx = winX + 276;
        int ry = winY + 46;
        int rw = WIN_W - 284;
        int rh = 164;

        gui.fill(rx, ry, rx + rw, ry + rh, AquaTheme.SIDEBAR_BG);
        gui.renderOutline(rx, ry, rw, rh, AquaTheme.BORDER_INNER);
        AquaTheme.drawText(gui, font, Component.translatable("gui.hexie.free_paint.presets_title"),
                rx + 6, ry + 5, AquaTheme.TEXT_HEADER_NAVY);

        var client = HexieBridges.Client.freePaintClient();
        List<PaintPresetEntry> presets = client != null ? client.savedPresets() : List.of();
        int rowY = ry + 19;
        int rowH = 22;
        int maxVisible = 6;
        for (int i = 0; i < maxVisible; i++) {
            int idx = presetScroll + i;
            if (idx >= presets.size()) break;
            PaintPresetEntry entry = presets.get(idx);
            int y0 = rowY + i * (rowH + 1);
            boolean hov = mouseX >= rx + 4 && mouseX < rx + rw - 24 && mouseY >= y0 && mouseY < y0 + rowH;
            boolean selected = entry.id().equals(presetId);
            gui.fill(rx + 4, y0, rx + rw - 4, y0 + rowH,
                    selected ? 0xFFC5DFFF : (hov ? 0xFFE4ECF7 : 0xFFF5F7FA));
            gui.renderOutline(rx + 4, y0, rw - 8, rowH, selected ? AquaTheme.AQUA_BLUE : AquaTheme.BORDER_INNER);

            // Mini color badge
            gui.fill(rx + 7, y0 + 4, rx + 21, y0 + rowH - 4, 0xFF000000 | entry.config().edgeColorRgb());
            gui.renderOutline(rx + 7, y0 + 4, 14, rowH - 8, AquaTheme.BORDER_OUTER);

            String label = AquaTheme.trimText(font, entry.name(), rw - 54);
            AquaTheme.drawText(gui, font, label, rx + 25, y0 + 2, AquaTheme.TEXT_PRIMARY);
            String meta = entry.config().resolution().size() + "px  T:" + entry.config().thickness();
            AquaTheme.drawText(gui, font, meta, rx + 25, y0 + 12, AquaTheme.TEXT_SECONDARY);

            // Delete [x] button
            int delX = rx + rw - 20;
            boolean delHov = mouseX >= delX && mouseX < delX + 14 && mouseY >= y0 + 4 && mouseY < y0 + 18;
            gui.fill(delX, y0 + 4, delX + 14, y0 + 18, delHov ? 0xFFD94A4A : 0xFFD4DBE5);
            AquaTheme.drawTextCentered(gui, font, "x", delX + 7, y0 + 6, delHov ? 0xFFFFFFFF : AquaTheme.TEXT_SECONDARY);
        }

        if (presets.isEmpty()) {
            AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, tr("gui.hexie.free_paint.no_presets"), rw - 12),
                    rx + rw / 2, ry + 76, AquaTheme.TEXT_DISABLED);
        }

        // Save to Creative Tab button (beside presetNameBox at winY + 216)
        drawBtn(gui, winX + 400, winY + 216, 64, 16, tr("gui.hexie.free_paint.save_preset"), mouseX, mouseY, true);
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, tr("gui.hexie.free_paint.creative_note"), rw - 4),
                winX + 278, winY + 236, AquaTheme.TEXT_SECONDARY);
    }

    private void drawBtn(GuiGraphics gui, int bx, int by, int bw, int bh, String label, int mx, int my, boolean active) {
        boolean hov = mx >= bx && mx < bx + bw && my >= by && my < by + bh;
        int top = active ? (hov ? 0xFF4CA2FF : 0xFF348CF2) : (hov ? 0xFFE6EDF6 : 0xFFECEFF4);
        int bot = active ? (hov ? 0xFF287EE0 : 0xFF1E6ED0) : (hov ? 0xFFCFD8E6 : 0xFFD4DBE5);
        gui.fillGradient(bx, by, bx + bw, by + bh, top, bot);
        gui.renderOutline(bx, by, bw, bh, active ? 0xFF1A56A6 : AquaTheme.BORDER_OUTER);
        // Use the same face for clipping and drawing, without vanilla's overlapping drop shadow.
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, label, bw - 6),
                bx + bw / 2, by + (bh - 9) / 2, active ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY);
    }

    private String backModeLabel() {
        return switch (backMode) {
            case INDEPENDENT -> tr("gui.hexie.free_paint.back_independent");
            case MIRROR_FRONT -> tr("gui.hexie.free_paint.back_mirror");
            case DEFAULT_25G_BACK -> tr("gui.hexie.free_paint.back_25g");
        };
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    private boolean isInCanvas(double mx, double my) {
        return mx >= canvasX && mx < canvasX + CANVAS_PX && my >= canvasY && my < canvasY + CANVAS_PX;
    }

    private void applyToolAt(int px, int py) {
        if (editingBack && backMode != PaintBackMode.INDEPENDENT) return;
        int sz = resolution.size();
        if (px < 0 || py < 0 || px >= sz || py >= sz) return;
        int[] pixels = activePixels();
        switch (tool) {
            case BRUSH -> {
                pixels[py * sz + px] = 0xFF000000 | currentColorRgb;
                if (editingBack) backCustomized = true;
            }
            case ERASER -> {
                pixels[py * sz + px] = 0x00000000;
                if (editingBack) backCustomized = true;
            }
            case EYEDROPPER -> {
                int sampled = pixels[py * sz + px];
                if (((sampled >>> 24) & 0xFF) > 0) {
                    currentColorRgb = sampled & 0xFFFFFF;
                    tool = Tool.BRUSH;
                }
            }
            case FILL -> {
                floodFill(pixels, sz, px, py, 0xFF000000 | currentColorRgb);
                if (editingBack) backCustomized = true;
            }
            default -> {}
        }
    }

    private static void floodFill(int[] px, int sz, int sx, int sy, int replacement) {
        int target = px[sy * sz + sx];
        if (target == replacement) return;
        Deque<Integer> q = new ArrayDeque<>();
        q.add(sy * sz + sx);
        while (!q.isEmpty()) {
            int idx = q.poll();
            if (px[idx] != target) continue;
            px[idx] = replacement;
            int x = idx % sz;
            int y = idx / sz;
            if (x > 0 && px[idx - 1] == target) q.add(idx - 1);
            if (x + 1 < sz && px[idx + 1] == target) q.add(idx + 1);
            if (y > 0 && px[idx - sz] == target) q.add(idx - sz);
            if (y + 1 < sz && px[idx + sz] == target) q.add(idx + sz);
        }
    }

    private void applyLinePreview(int x0, int y0, int x1, int y1) {
        if (shapeBaseSnapshot == null) return;
        int sz = resolution.size();
        int[] dst = shapeBaseSnapshot.clone();
        int col = 0xFF000000 | currentColorRgb;
        int dx = Math.abs(x1 - x0), dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1;
        int err = dx - dy;
        int cx = x0, cy = y0;
        while (true) {
            if (cx >= 0 && cy >= 0 && cx < sz && cy < sz) dst[cy * sz + cx] = col;
            if (cx == x1 && cy == y1) break;
            int e2 = 2 * err;
            if (e2 > -dy) { err -= dy; cx += sx; }
            if (e2 < dx) { err += dx; cy += sy; }
        }
        setActivePixels(dst);
    }

    private void applyRectPreview(int x0, int y0, int x1, int y1) {
        if (shapeBaseSnapshot == null) return;
        int sz = resolution.size();
        int[] dst = shapeBaseSnapshot.clone();
        int col = 0xFF000000 | currentColorRgb;
        int minX = Math.max(0, Math.min(x0, x1)), maxX = Math.min(sz - 1, Math.max(x0, x1));
        int minY = Math.max(0, Math.min(y0, y1)), maxY = Math.min(sz - 1, Math.max(y0, y1));
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                dst[y * sz + x] = col;
            }
        }
        setActivePixels(dst);
    }

    private void flipHorizontal() {
        if (editingBack && backMode != PaintBackMode.INDEPENDENT) return;
        pushUndoSnapshot();
        int sz = resolution.size();
        int[] src = activePixels();
        int[] dst = new int[sz * sz];
        for (int y = 0; y < sz; y++) {
            for (int x = 0; x < sz; x++) {
                dst[y * sz + x] = src[y * sz + (sz - 1 - x)];
            }
        }
        setActivePixels(dst);
    }

    private void flipVertical() {
        if (editingBack && backMode != PaintBackMode.INDEPENDENT) return;
        pushUndoSnapshot();
        int sz = resolution.size();
        int[] src = activePixels();
        int[] dst = new int[sz * sz];
        for (int y = 0; y < sz; y++) {
            System.arraycopy(src, (sz - 1 - y) * sz, dst, y * sz, sz);
        }
        setActivePixels(dst);
    }

    private void rotate90() {
        if (editingBack && backMode != PaintBackMode.INDEPENDENT) return;
        pushUndoSnapshot();
        int sz = resolution.size();
        int[] src = activePixels();
        int[] dst = new int[sz * sz];
        for (int y = 0; y < sz; y++) {
            for (int x = 0; x < sz; x++) {
                dst[x * sz + (sz - 1 - y)] = src[y * sz + x];
            }
        }
        setActivePixels(dst);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (genieEffect.isAnimating()) return true;
        if (cropOverlay != null) return cropOverlay.mouseClicked(mx, my, button);
        if (texturePicker != null) return texturePicker.mouseClicked(mx, my, button);
        if (colorPicker != null) {
            if (colorPicker.mouseClicked(mx, my, button)) return true;
            colorPicker = null;
            return true;
        }
        if (super.mouseClicked(mx, my, button)) return true;

        // Canvas painting
        if (isInCanvas(mx, my) && (button == 0 || button == 1)) {
            if (editingBack && backMode != PaintBackMode.INDEPENDENT) {
                setStatus(tr("gui.hexie.free_paint.back_readonly"));
                return true;
            }
            int sz = resolution.size();
            int cell = CANVAS_PX / sz;
            int px = Math.clamp((int) ((mx - canvasX) / cell), 0, sz - 1);
            int py = Math.clamp((int) ((my - canvasY) / cell), 0, sz - 1);
            if (button == 1) {
                // Right-click on canvas = quick eyedropper
                int c = activePixels()[py * sz + px];
                if (((c >>> 24) & 0xFF) > 0) currentColorRgb = c & 0xFFFFFF;
                return true;
            }
            if (tool == Tool.LINE || tool == Tool.RECT) {
                pushUndoSnapshot();
                shapeBaseSnapshot = activePixels().clone();
                shapeStartX = px;
                shapeStartY = py;
                shapeHoverX = px;
                shapeHoverY = py;
                paintingStroke = true;
                if (tool == Tool.LINE) applyLinePreview(px, py, px, py);
                else applyRectPreview(px, py, px, py);
            } else {
                if (tool != Tool.EYEDROPPER) pushUndoSnapshot();
                paintingStroke = (tool == Tool.BRUSH || tool == Tool.ERASER);
                applyToolAt(px, py);
            }
            return true;
        }

        if (button != 0) return false;

        // Top toolbar hits
        int ty = winY + 22;
        if (hit(mx, my, winX + 8, ty, 44, 15)) { editingBack = false; undoStack.clear(); redoStack.clear(); return true; }
        if (hit(mx, my, winX + 54, ty, 44, 15)) { editingBack = true; undoStack.clear(); redoStack.clear(); return true; }
        if (hit(mx, my, winX + 108, ty, 38, 15)) { switchResolution(PaintResolution.RES_16); return true; }
        if (hit(mx, my, winX + 148, ty, 38, 15)) { switchResolution(PaintResolution.RES_32); return true; }
        if (hit(mx, my, winX + 196, ty, 78, 15)) {
            if (editingBack && backMode != PaintBackMode.INDEPENDENT) {
                backMode = PaintBackMode.INDEPENDENT;
            }
            texturePicker = new CarriageTexturePickerPopup(width, height, resolution.size(), pixels -> {
                pushUndoSnapshot();
                setActivePixels(pixels);
                setStatus(tr("gui.hexie.free_paint.extracted_ok"));
            }, () -> texturePicker = null);
            return true;
        }
        if (hit(mx, my, winX + 278, ty, 74, 15)) {
            if (editingBack && backMode != PaintBackMode.INDEPENDENT) {
                backMode = PaintBackMode.INDEPENDENT;
            }
            ImageImportCropOverlay.openFilePickerAsync(img -> {
                cropOverlay = new ImageImportCropOverlay(width, height, resolution.size(), img, res -> {
                    pushUndoSnapshot();
                    int[] dst = activePixels().clone();
                    if (res.compositeAlpha()) {
                        for (int i = 0; i < dst.length; i++) {
                            int src = res.argbPixels()[i];
                            int sa = (src >>> 24) & 0xFF;
                            if (sa == 255) dst[i] = src;
                            else if (sa > 0) {
                                int d = dst[i];
                                int dr = (d >>> 16) & 0xFF, dg = (d >>> 8) & 0xFF, db = d & 0xFF;
                                int sr = (src >>> 16) & 0xFF, sg = (src >>> 8) & 0xFF, sb = src & 0xFF;
                                int inv = 255 - sa;
                                dst[i] = 0xFF000000
                                        | (((sr * sa + dr * inv) / 255) << 16)
                                        | (((sg * sa + dg * inv) / 255) << 8)
                                        | ((sb * sa + db * inv) / 255);
                            }
                        }
                    } else {
                        System.arraycopy(res.argbPixels(), 0, dst, 0, dst.length);
                    }
                    setActivePixels(dst);
                    cropOverlay = null;
                    setStatus(tr("gui.hexie.free_paint.imported_ok"));
                }, () -> cropOverlay = null);
            }, this::setStatus);
            return true;
        }
        if (hit(mx, my, winX + 356, ty, 108, 15)) {
            backMode = backMode.next();
            return true;
        }

        // Left tool buttons
        int lx = winX + 8, ly = winY + 46;
        Tool[] tools = Tool.values();
        for (int i = 0; i < tools.length; i++) {
            int bx = lx + (i % 2) * 46;
            int by = ly + (i / 2) * 17;
            if (hit(mx, my, bx, by, 44, 15)) { tool = tools[i]; return true; }
        }
        int uy = ly + 56;
        if (hit(mx, my, lx, uy, 29, 14)) { flipHorizontal(); return true; }
        if (hit(mx, my, lx + 31, uy, 29, 14)) { flipVertical(); return true; }
        if (hit(mx, my, lx + 62, uy, 29, 14)) { rotate90(); return true; }
        if (hit(mx, my, lx, uy + 16, 29, 14)) { showGrid = !showGrid; return true; }
        if (hit(mx, my, lx + 31, uy + 16, 29, 14)) { undo(); return true; }
        if (hit(mx, my, lx + 62, uy + 16, 29, 14)) { redo(); return true; }

        int cy = uy + 36;
        if (hit(mx, my, lx + 44, cy - 2, 46, 14)) {
            colorPicker = new AquaColorPicker(lx + 96, cy, width, height, currentColorRgb,
                    rgb -> currentColorRgb = rgb & 0xFFFFFF, () -> colorPicker = null);
            return true;
        }
        int py = cy + 18;
        for (int i = 0; i < RAILWAY_SWATCHES.length; i++) {
            int sx = lx + (i % 4) * 23;
            int sy = py + (i / 4) * 18;
            if (hit(mx, my, sx, sy, 20, 15)) {
                currentColorRgb = RAILWAY_SWATCHES[i];
                if (tool == Tool.ERASER) tool = Tool.BRUSH;
                return true;
            }
        }

        // Geometry controls
        int gx = canvasX, gy = canvasY + CANVAS_PX + 6;
        if (hit(mx, my, gx, gy, 16, 15)) { thickness = PaintLimits.clampThickness(thickness - 1); return true; }
        if (hit(mx, my, gx + 92, gy, 16, 15)) { thickness = PaintLimits.clampThickness(thickness + 1); return true; }
        int oy = gy + 19;
        if (hit(mx, my, gx, oy, 16, 15)) { depthOffset = PaintLimits.clampDepthOffset(depthOffset - 1); return true; }
        if (hit(mx, my, gx + 92, oy, 16, 15)) { depthOffset = PaintLimits.clampDepthOffset(depthOffset + 1); return true; }

        // Right presets list
        int rx = winX + 276, ry = winY + 46, rw = WIN_W - 284;
        var client = HexieBridges.Client.freePaintClient();
        List<PaintPresetEntry> presets = client != null ? client.savedPresets() : List.of();
        int rowY = ry + 19, rowH = 22;
        for (int i = 0; i < 6; i++) {
            int idx = presetScroll + i;
            if (idx >= presets.size()) break;
            PaintPresetEntry entry = presets.get(idx);
            int y0 = rowY + i * (rowH + 1);
            int delX = rx + rw - 20;
            if (hit(mx, my, delX, y0 + 4, 14, 14)) {
                HexieBridges.sync().sendFreePaintPresetDelete(entry.id());
                if (entry.id().equals(presetId)) presetId = "";
                return true;
            }
            if (hit(mx, my, rx + 4, y0, rw - 28, rowH)) {
                loadPresetIntoCanvas(entry);
                return true;
            }
        }

        // Save Preset button
        if (hit(mx, my, winX + 400, winY + 216, 64, 16)) {
            commitSavePreset();
            return true;
        }

        // Footer Cancel / Apply
        int fy = winY + WIN_H - 22;
        if (hit(mx, my, winX + WIN_W - 154, fy + 1, 68, 17)) { onClose(); return true; }
        if (hit(mx, my, winX + WIN_W - 80, fy + 1, 72, 17)) { commitApplyAndClose(); return true; }

        return false;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (genieEffect.isAnimating()) return true;
        if (cropOverlay != null) return cropOverlay.mouseDragged(mx, my, button);
        if (colorPicker != null) return colorPicker.mouseDragged(mx, my);
        if (paintingStroke && button == 0 && isInCanvas(mx, my)) {
            int sz = resolution.size();
            int cell = CANVAS_PX / sz;
            int px = Math.clamp((int) ((mx - canvasX) / cell), 0, sz - 1);
            int py = Math.clamp((int) ((my - canvasY) / cell), 0, sz - 1);
            if (tool == Tool.LINE) {
                if (px != shapeHoverX || py != shapeHoverY) {
                    shapeHoverX = px;
                    shapeHoverY = py;
                    applyLinePreview(shapeStartX, shapeStartY, px, py);
                }
            } else if (tool == Tool.RECT) {
                if (px != shapeHoverX || py != shapeHoverY) {
                    shapeHoverX = px;
                    shapeHoverY = py;
                    applyRectPreview(shapeStartX, shapeStartY, px, py);
                }
            } else {
                applyToolAt(px, py);
            }
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (genieEffect.isAnimating()) return true;
        if (cropOverlay != null) return cropOverlay.mouseReleased();
        if (colorPicker != null) return colorPicker.mouseReleased();
        paintingStroke = false;
        shapeBaseSnapshot = null;
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
        if (genieEffect.isAnimating()) return true;
        if (cropOverlay != null) return cropOverlay.mouseScrolled(scrollY);
        if (texturePicker != null) return texturePicker.mouseScrolled(scrollY);
        int rx = winX + 276, ry = winY + 46, rw = WIN_W - 284;
        if (hit(mx, my, rx, ry, rw, 164)) {
            var client = HexieBridges.Client.freePaintClient();
            int total = client != null ? client.savedPresets().size() : 0;
            int maxScroll = Math.max(0, total - 6);
            presetScroll = Math.clamp(presetScroll + (scrollY < 0 ? 1 : -1), 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mx, my, scrollX, scrollY);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (genieEffect.isAnimating()) return true;
        if (texturePicker != null) return texturePicker.charTyped(codePoint);
        return super.charTyped(codePoint, modifiers);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (genieEffect.isAnimating()) {
            if (keyCode == 256) onClose();
            return true;
        }
        if (cropOverlay != null) return cropOverlay.keyPressed(keyCode);
        if (texturePicker != null) return texturePicker.keyPressed(keyCode);
        if (colorPicker != null) {
            if (keyCode == 256) { colorPicker.cancelAndClose(); return true; }
            return true;
        }
        if (hasControlDown()) {
            if (keyCode == 90) { undo(); return true; } // Ctrl+Z
            if (keyCode == 89) { redo(); return true; } // Ctrl+Y
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static boolean hit(double mx, double my, int bx, int by, int bw, int bh) {
        return mx >= bx && mx < bx + bw && my >= by && my < by + bh;
    }
}
