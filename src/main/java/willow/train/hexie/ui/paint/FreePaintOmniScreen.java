package willow.train.hexie.ui.paint;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.paint.CrhPanelBinaryCodec;
import willow.train.hexie.core.paint.CrhPanelType;
import willow.train.hexie.core.paint.FreePaintOmniConfig;
import willow.train.hexie.core.paint.FreePaintOmniGeometry;
import willow.train.hexie.core.paint.OmniFaceMode;
import willow.train.hexie.core.paint.OmniUvMode;
import willow.train.hexie.core.paint.PaintFace;
import willow.train.hexie.core.paint.PaintImageCodec;
import willow.train.hexie.core.paint.PaintLimits;
import willow.train.hexie.core.paint.PaintPresetEntry;
import willow.train.hexie.core.paint.PaintResolution;
import willow.train.hexie.ui.screens.itrains.aqua.AquaColorPicker;
import willow.train.hexie.ui.screens.itrains.aqua.AquaEditBox;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;
import willow.train.hexie.ui.screens.itrains.aqua.iTrainsGenieEffect;

/**
 * Strict Mac OS X 10.4 Tiger Aqua (Apple Preview / Keynote Graphics Studio) 3D editor for
 * Free Paint Omni Block (随心涂·万象方块):
 * <ul>
 *   <li>Custom 3-axis size (1..32 sixteenths), custom 3-axis offset (-16..+16 sixteenths), and no-collision toggle.</li>
 *   <li>Dual UV modes (pixel-lock vs stretch-fit) and 3 face link modes (6-independent / all-same / top-bottom-sides).</li>
 *   <li>All 6 playful 3D entrance animations + Aqua Genie handoff + Shift+Reset replay.</li>
 *   <li>Strict Aqua chrome, crisp white AquaEditBox, interactive Crystal-Orb sliders, and built-in Heiti font.</li>
 * </ul>
 */
public final class FreePaintOmniScreen extends Screen {
    private enum Tool {
        BRUSH, ERASER, FILL, LINE, RECT, EYEDROPPER
    }

    private record UndoEntry(PaintFace face, OmniFaceMode faceMode, int[] pixels) {}

    private static final int WIN_W = 540;
    private static final int WIN_H = 342;
    private static final int HEADER_H = 20;
    private static final int TOP_AREA_H = 56;
    private static final int LEFT_W = 108;
    private static final int RIGHT_X = 344;
    private static final int FOOTER_H = 26;
    private static final int VIEW_X = 114;
    private static final int VIEW_Y = 62;
    private static final int VIEW_W = 224;
    private static final int VIEW_H = 170;
    private static final int PRESET_VISIBLE_ROWS = 6;
    private static final int MAX_UNDO = 48;

    private static final int[] RAILWAY_SWATCHES = {
            0x1E5631, // 25G 绿皮车绿
            0xE6C229, // 25G 黄腰带
            0xB82424, // 25G 红皮红
            0x1D4E89, // 25K/25T 蓝
            0xECEAE2, // 动车白
            0xD6D2C4, // 25G 内壁米白
            0xC83E2B, // 复兴号红腰带
            0x2B303A, // 车窗深灰
            0x6E7887, // 金属银灰
            0x1A1D22, // 纯黑
            0xFFFFFF, // 纯白
            0x2C8C99  // CRH 青蓝
    };

    private final FreePaintOmniConfig initialConfig;
    private final String titleSuffix;
    private final Consumer<FreePaintOmniConfig> onApply;

    private final iTrainsGenieEffect genieEffect = new iTrainsGenieEffect();
    private final FreePaintOmni3DViewport viewport3D = new FreePaintOmni3DViewport();
    private final FreePaintEntranceAnimator entranceAnimator = new FreePaintEntranceAnimator();
    private final FreePaintEntranceAnimator.WorldAnchor worldAnchor;
    private boolean entranceStarted = false;
    private boolean genieOpenTriggered = false;

    private int screenWinX, screenWinY;
    private int scaledWinW = WIN_W, scaledWinH = WIN_H;
    private float uiScale = 1.0f;

    private PaintResolution resolution;
    private float sizeX, sizeY, sizeZ;
    private float offsetX, offsetY, offsetZ;
    private OmniUvMode uvMode;
    private OmniFaceMode faceMode;
    private boolean noCollision;
    private int edgeColorRgb;
    private String presetId;

    private final Map<PaintFace, int[]> facePixels = new EnumMap<>(PaintFace.class);
    private final Set<PaintFace> customizedFaces = EnumSet.noneOf(PaintFace.class);
    private PaintFace activeFace = PaintFace.FRONT;
    private boolean view2DMode = false;
    private boolean metricsOffsetTab = false; // false = Size W/H/D, true = Offset X/Y/Z

    private Tool tool = Tool.BRUSH;
    private int currentColorRgb = 0x1E5631;
    private boolean showGrid = true;

    private final Deque<UndoEntry> undoStack = new ArrayDeque<>();
    private final Deque<UndoEntry> redoStack = new ArrayDeque<>();

    private boolean paintingStroke = false;
    private boolean orbiting3D = false;
    private boolean panning3D = false;
    private int draggingAxisSlider = -1; // 0=X, 1=Y, 2=Z
    private boolean sliderFineMode = false;
    private double sliderFineAccum = 0.0;
    private int viewportCtrlDragMode = 0; // 0=none, 1=Ctrl+Left position, 2=Ctrl+Right size
    private int viewportCtrlLockedAxis = -1;
    private float viewportCtrlNormX = 0f, viewportCtrlNormY = 0f, viewportCtrlNormZ = 0f;
    private int viewportCtrlHorizAxis = 0, viewportCtrlHorizSign = 1;
    private int viewportCtrlVertAxis = 1, viewportCtrlVertSign = -1;
    private double viewportCtrlAccumH = 0.0, viewportCtrlAccumV = 0.0;
    private static final double SLIDER_FINE_PX_PER_TENTH = 4.0;
    private static final double VIEWPORT_FINE_PX_PER_TENTH = 3.0;
    private PaintFace strokeFace = null;
    private int lastPaintX = -1, lastPaintY = -1;
    private int shapeStartX = -1, shapeStartY = -1;
    private int shapeHoverX = -1, shapeHoverY = -1;
    private int[] shapeBaseSnapshot = null;
    private FreePaintOmni3DViewport.PickHit lastHoverHit = null;

    private int presetScroll = 0;
    private String statusMsg = "";
    private long statusUntilMs = 0L;

    private AquaEditBox presetNameBox;
    private AquaColorPicker colorPicker;
    private CarriageTexturePickerPopup texturePicker;
    private ImageImportCropOverlay cropOverlay;
    private CrhOmniSharePopup sharePopup;

    public FreePaintOmniScreen(FreePaintOmniConfig initialConfig, String titleSuffix,
                               Consumer<FreePaintOmniConfig> onApply) {
        this(initialConfig, titleSuffix, FreePaintEntranceAnimator.WorldAnchor.NONE, onApply);
    }

    FreePaintOmniScreen(FreePaintOmniConfig initialConfig, String titleSuffix,
                        FreePaintEntranceAnimator.WorldAnchor worldAnchor,
                        Consumer<FreePaintOmniConfig> onApply) {
        super(Component.translatable("gui.hexie.free_paint_omni.title"));
        this.initialConfig = initialConfig != null ? initialConfig : FreePaintOmniConfig.DEFAULT;
        this.titleSuffix = titleSuffix != null ? titleSuffix : "";
        this.worldAnchor = worldAnchor != null ? worldAnchor : FreePaintEntranceAnimator.WorldAnchor.NONE;
        this.onApply = onApply;
        loadConfigIntoWorkspace(this.initialConfig, false);
    }

    private void loadConfigIntoWorkspace(FreePaintOmniConfig cfg, boolean updateNameBox) {
        this.resolution = cfg.resolution();
        this.sizeX = cfg.sizeX();
        this.sizeY = cfg.sizeY();
        this.sizeZ = cfg.sizeZ();
        this.offsetX = cfg.offsetX();
        this.offsetY = cfg.offsetY();
        this.offsetZ = cfg.offsetZ();
        this.uvMode = cfg.uvMode();
        this.faceMode = cfg.faceMode();
        this.noCollision = cfg.noCollision();
        this.edgeColorRgb = cfg.edgeColorRgb();
        this.presetId = cfg.presetId();
        if (updateNameBox && presetNameBox != null) {
            presetNameBox.setValue(cfg.presetName());
        }

        int sz = this.resolution.size();
        customizedFaces.clear();
        for (PaintFace face : PaintFace.values()) {
            String h = cfg.rawHash(face);
            if (!h.isEmpty()) {
                facePixels.put(face, loadPixelsOrDefault(h, sz, face));
                customizedFaces.add(face);
            } else {
                facePixels.put(face, FreePaintOmniConfig.generateDefaultPixels(face, sz));
            }
        }
        undoStack.clear();
        redoStack.clear();
        viewport3D.markAllDirty();
    }

    private static int[] loadPixelsOrDefault(String hash, int targetSize, PaintFace face) {
        var client = HexieBridges.Client.freePaintClient();
        if (client != null && hash != null && !hash.isEmpty()) {
            byte[] png = client.getOrRequestBlob(hash);
            if (png != null) {
                var decoded = PaintImageCodec.decodeAndValidate(png);
                if (decoded != null) {
                    if (decoded.width() == targetSize) return decoded.argbPixels().clone();
                    return resampleArgb(decoded.argbPixels(), decoded.width(), targetSize);
                }
            }
        }
        return FreePaintOmniConfig.generateDefaultPixels(face, targetSize);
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

    private FreePaintOmniConfig livePreviewConfig() {
        return new FreePaintOmniConfig(
                "", "", "", "", "", "",
                resolution, sizeX, sizeY, sizeZ,
                offsetX, offsetY, offsetZ,
                uvMode, faceMode, noCollision, edgeColorRgb,
                presetId, presetNameBox != null ? presetNameBox.getValue() : initialConfig.presetName()
        );
    }

    private double toLocalX(double screenX) { return (screenX - screenWinX) / uiScale; }
    private double toLocalY(double screenY) { return (screenY - screenWinY) / uiScale; }

    private boolean hasModalPopup() {
        return colorPicker != null || texturePicker != null || cropOverlay != null || sharePopup != null;
    }

    private PaintFace storageFace(PaintFace face) {
        return faceMode.storageFace(face);
    }

    private int[] displayPixelsFor(PaintFace face) {
        return facePixels.get(storageFace(face));
    }

    private void markAffectedFacesDirty(PaintFace editedFace) {
        if (faceMode == OmniFaceMode.ALL_SAME) {
            viewport3D.markAllDirty();
        } else if (faceMode == OmniFaceMode.TOP_BOTTOM_SIDES
                && editedFace != PaintFace.TOP && editedFace != PaintFace.BOTTOM) {
            viewport3D.markFaceDirty(PaintFace.FRONT);
            viewport3D.markFaceDirty(PaintFace.BACK);
            viewport3D.markFaceDirty(PaintFace.LEFT);
            viewport3D.markFaceDirty(PaintFace.RIGHT);
        } else {
            viewport3D.markFaceDirty(editedFace);
        }
    }

    @Override
    protected void init() {
        String presetName = presetNameBox != null ? presetNameBox.getValue() : initialConfig.presetName();
        super.init();

        float sx = (width - 8.0f) / (float) WIN_W;
        float sy = (height - 8.0f) / (float) WIN_H;
        uiScale = Math.max(0.45f, Math.min(1.0f, Math.min(sx, sy)));
        scaledWinW = Math.round(WIN_W * uiScale);
        scaledWinH = Math.round(WIN_H * uiScale);
        screenWinX = Math.max(2, (width - scaledWinW) / 2);
        screenWinY = Math.max(2, (height - scaledWinH) / 2);

        presetNameBox = new AquaEditBox(font, RIGHT_X + 6, 256, 116, 18,
                Component.translatable("gui.hexie.free_paint.preset_name"));
        presetNameBox.setMaxLength(PaintLimits.MAX_PRESET_NAME_LENGTH);
        presetNameBox.setValue(presetName);
        presetNameBox.setHint(Component.translatable("gui.hexie.free_paint.preset_name_hint"));
        addWidget(presetNameBox);

        if (!entranceStarted) {
            entranceStarted = true;
            if (!view2DMode && worldAnchor.valid()) {
                entranceAnimator.startRandom(worldAnchor);
            } else {
                genieOpenTriggered = true;
                genieEffect.startOpen();
                entranceAnimator.startRandom(worldAnchor);
            }
        } else if (genieEffect.isClosing()) {
            finishClosingNow();
        } else if (genieEffect.isOpening()) {
            genieEffect.finishImmediately();
        }
    }

    @Override
    public void onClose() {
        entranceAnimator.finishImmediately();
        closePopups();
        if (genieEffect.isClosing()) {
            finishClosingNow();
            return;
        }
        paintingStroke = false;
        orbiting3D = false;
        panning3D = false;
        draggingAxisSlider = -1;
        shapeBaseSnapshot = null;
        setDragging(false);
        clearFocus();
        if (!genieOpenTriggered) {
            finishClosingNow();
            return;
        }
        genieEffect.startClose();
    }

    private void closePopups() {
        if (cropOverlay != null) { cropOverlay.close(); cropOverlay = null; }
        if (sharePopup != null) { sharePopup.close(); sharePopup = null; }
        colorPicker = null;
        texturePicker = null;
    }

    private void finishClosingNow() {
        genieEffect.finishImmediately();
        super.onClose();
    }

    @Override
    public void removed() {
        closePopups();
        genieEffect.close();
        viewport3D.close();
        super.removed();
    }

    private void setStatus(String msg) {
        statusMsg = msg != null ? msg : "";
        statusUntilMs = System.currentTimeMillis() + 3500L;
    }

    private void pushUndoSnapshot(PaintFace face) {
        PaintFace slot = storageFace(face);
        if (undoStack.size() >= MAX_UNDO) undoStack.removeLast();
        undoStack.push(new UndoEntry(slot, faceMode, facePixels.get(slot).clone()));
        redoStack.clear();
    }

    private void undo() {
        if (undoStack.isEmpty()) return;
        UndoEntry prev = undoStack.pop();
        redoStack.push(new UndoEntry(prev.face(), faceMode, facePixels.get(prev.face()).clone()));
        faceMode = prev.faceMode();
        facePixels.put(prev.face(), prev.pixels());
        customizedFaces.add(prev.face());
        viewport3D.markAllDirty();
    }

    private void redo() {
        if (redoStack.isEmpty()) return;
        UndoEntry next = redoStack.pop();
        undoStack.push(new UndoEntry(next.face(), faceMode, facePixels.get(next.face()).clone()));
        faceMode = next.faceMode();
        facePixels.put(next.face(), next.pixels());
        customizedFaces.add(next.face());
        viewport3D.markAllDirty();
    }

    private void switchResolution(PaintResolution target) {
        if (target == resolution) return;
        int oldSize = resolution.size();
        int newSize = target.size();
        for (PaintFace face : PaintFace.values()) {
            facePixels.put(face, resampleArgb(facePixels.get(face), oldSize, newSize));
        }
        resolution = target;
        undoStack.clear();
        redoStack.clear();
        viewport3D.markAllDirty();
    }

    private void flipHorizontal() {
        pushUndoSnapshot(activeFace);
        int sz = resolution.size();
        FreePaintOmniConfig cfg = livePreviewConfig();
        int effW = FreePaintOmniGeometry.effectivePixelWidth(activeFace, cfg);
        int effH = FreePaintOmniGeometry.effectivePixelHeight(activeFace, cfg);
        PaintFace slot = storageFace(activeFace);
        int[] src = facePixels.get(slot);
        int[] dst = src.clone();
        for (int y = 0; y < effH; y++) {
            for (int x = 0; x < effW; x++) {
                dst[y * sz + (effW - 1 - x)] = src[y * sz + x];
            }
        }
        facePixels.put(slot, dst);
        customizedFaces.add(slot);
        markAffectedFacesDirty(activeFace);
    }

    private void flipVertical() {
        pushUndoSnapshot(activeFace);
        int sz = resolution.size();
        FreePaintOmniConfig cfg = livePreviewConfig();
        int effW = FreePaintOmniGeometry.effectivePixelWidth(activeFace, cfg);
        int effH = FreePaintOmniGeometry.effectivePixelHeight(activeFace, cfg);
        PaintFace slot = storageFace(activeFace);
        int[] src = facePixels.get(slot);
        int[] dst = src.clone();
        for (int y = 0; y < effH; y++) {
            for (int x = 0; x < effW; x++) {
                dst[(effH - 1 - y) * sz + x] = src[y * sz + x];
            }
        }
        facePixels.put(slot, dst);
        customizedFaces.add(slot);
        markAffectedFacesDirty(activeFace);
    }

    private void rotate90() {
        pushUndoSnapshot(activeFace);
        int sz = resolution.size();
        PaintFace slot = storageFace(activeFace);
        int[] src = facePixels.get(slot);
        int[] dst = new int[sz * sz];
        for (int y = 0; y < sz; y++) {
            for (int x = 0; x < sz; x++) {
                dst[x * sz + (sz - 1 - y)] = src[y * sz + x];
            }
        }
        facePixels.put(slot, dst);
        customizedFaces.add(slot);
        markAffectedFacesDirty(activeFace);
    }

    private void wrapFrontEdgesToSides() {
        int sz = resolution.size();
        int[] front = facePixels.get(PaintFace.FRONT);
        if (faceMode != OmniFaceMode.INDEPENDENT_6) {
            faceMode = OmniFaceMode.INDEPENDENT_6;
        }
        // Top gets front's top row, Bottom gets front's bottom row, Left/Right get front's left/right columns
        int[] top = new int[sz * sz];
        int[] bot = new int[sz * sz];
        int[] left = new int[sz * sz];
        int[] right = new int[sz * sz];
        for (int y = 0; y < sz; y++) {
            for (int x = 0; x < sz; x++) {
                top[y * sz + x] = front[x];
                bot[y * sz + x] = front[(sz - 1) * sz + x];
                left[y * sz + x] = front[y * sz];
                right[y * sz + x] = front[y * sz + (sz - 1)];
            }
        }
        facePixels.put(PaintFace.TOP, top);
        facePixels.put(PaintFace.BOTTOM, bot);
        facePixels.put(PaintFace.LEFT, left);
        facePixels.put(PaintFace.RIGHT, right);
        customizedFaces.add(PaintFace.TOP);
        customizedFaces.add(PaintFace.BOTTOM);
        customizedFaces.add(PaintFace.LEFT);
        customizedFaces.add(PaintFace.RIGHT);
        viewport3D.markAllDirty();
        setStatus(tr("gui.hexie.free_paint.wrapped_ok"));
    }

    // ---- Painting tools ----

    private void beginPaintOnFace(PaintFace face, int px, int py) {
        activeFace = face;
        strokeFace = face;
        lastPaintX = px;
        lastPaintY = py;
        if (tool == Tool.EYEDROPPER) {
            int c = displayPixelsFor(face)[py * resolution.size() + px];
            if (((c >>> 24) & 0xFF) > 0) {
                currentColorRgb = c & 0xFFFFFF;
                tool = Tool.BRUSH;
            }
            return;
        }
        pushUndoSnapshot(face);
        if (tool == Tool.LINE || tool == Tool.RECT) {
            PaintFace slot = storageFace(face);
            shapeBaseSnapshot = facePixels.get(slot).clone();
            shapeStartX = px;
            shapeStartY = py;
            shapeHoverX = px;
            shapeHoverY = py;
            paintingStroke = true;
            if (tool == Tool.LINE) applyLinePreview(face, px, py, px, py);
            else applyRectPreview(face, px, py, px, py);
        } else {
            paintingStroke = (tool == Tool.BRUSH || tool == Tool.ERASER);
            applyToolAt(face, px, py);
        }
    }

    private void applyToolAt(PaintFace face, int px, int py) {
        int sz = resolution.size();
        FreePaintOmniConfig cfg = livePreviewConfig();
        int effW = FreePaintOmniGeometry.effectivePixelWidth(face, cfg);
        int effH = FreePaintOmniGeometry.effectivePixelHeight(face, cfg);
        if (px < 0 || py < 0 || px >= effW || py >= effH) return;

        PaintFace slot = storageFace(face);
        int[] pixels = facePixels.get(slot);
        switch (tool) {
            case BRUSH -> {
                pixels[py * sz + px] = 0xFF000000 | currentColorRgb;
                customizedFaces.add(slot);
                markAffectedFacesDirty(face);
            }
            case ERASER -> {
                pixels[py * sz + px] = 0x00000000;
                customizedFaces.add(slot);
                markAffectedFacesDirty(face);
            }
            case FILL -> {
                floodFill(pixels, sz, effW, effH, px, py, 0xFF000000 | currentColorRgb);
                customizedFaces.add(slot);
                markAffectedFacesDirty(face);
            }
            default -> {}
        }
    }

    private void paintInterpolatedStroke(PaintFace face, int x0, int y0, int x1, int y1) {
        int dx = Math.abs(x1 - x0), dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1;
        int err = dx - dy;
        while (true) {
            applyToolAt(face, x0, y0);
            if (x0 == x1 && y0 == y1) break;
            int e2 = err * 2;
            if (e2 > -dy) { err -= dy; x0 += sx; }
            if (e2 < dx) { err += dx; y0 += sy; }
        }
    }

    private void applyLinePreview(PaintFace face, int x0, int y0, int x1, int y1) {
        if (shapeBaseSnapshot == null) return;
        PaintFace slot = storageFace(face);
        int sz = resolution.size();
        int[] dst = shapeBaseSnapshot.clone();
        int argb = 0xFF000000 | currentColorRgb;
        int dx = Math.abs(x1 - x0), dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1;
        int err = dx - dy;
        while (true) {
            if (x0 >= 0 && x0 < sz && y0 >= 0 && y0 < sz) dst[y0 * sz + x0] = argb;
            if (x0 == x1 && y0 == y1) break;
            int e2 = err * 2;
            if (e2 > -dy) { err -= dy; x0 += sx; }
            if (e2 < dx) { err += dx; y0 += sy; }
        }
        facePixels.put(slot, dst);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
    }

    private void applyRectPreview(PaintFace face, int x0, int y0, int x1, int y1) {
        if (shapeBaseSnapshot == null) return;
        PaintFace slot = storageFace(face);
        int sz = resolution.size();
        int[] dst = shapeBaseSnapshot.clone();
        int argb = 0xFF000000 | currentColorRgb;
        int minX = Math.max(0, Math.min(x0, x1)), maxX = Math.min(sz - 1, Math.max(x0, x1));
        int minY = Math.max(0, Math.min(y0, y1)), maxY = Math.min(sz - 1, Math.max(y0, y1));
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                dst[y * sz + x] = argb;
            }
        }
        facePixels.put(slot, dst);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
    }

    private static void floodFill(int[] pixels, int sz, int effW, int effH, int startX, int startY, int replacement) {
        int target = pixels[startY * sz + startX];
        if (target == replacement) return;
        boolean[][] visited = new boolean[effH][effW];
        Deque<int[]> q = new ArrayDeque<>();
        q.add(new int[]{startX, startY});
        visited[startY][startX] = true;
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!q.isEmpty()) {
            int[] p = q.poll();
            int x = p[0], y = p[1];
            pixels[y * sz + x] = replacement;
            for (int[] d : dirs) {
                int nx = x + d[0], ny = y + d[1];
                if (nx >= 0 && nx < effW && ny >= 0 && ny < effH
                        && !visited[ny][nx] && pixels[ny * sz + nx] == target) {
                    visited[ny][nx] = true;
                    q.add(new int[]{nx, ny});
                }
            }
        }
    }

    // ---- Encoding & Persistence ----

    private record EncodedBundle(FreePaintOmniConfig config, Map<String, byte[]> newBlobsForServer) {}

    private EncodedBundle buildEncodedConfig() {
        var client = HexieBridges.Client.freePaintClient();
        int sz = resolution.size();
        EnumMap<PaintFace, String> hashes = new EnumMap<>(PaintFace.class);
        Map<String, byte[]> newBlobs = new LinkedHashMap<>();

        try {
            for (PaintFace face : PaintFace.values()) {
                if (!customizedFaces.contains(face)) continue;
                int[] px = facePixels.get(face);
                byte[] png = PaintImageCodec.encodeArgbToPng(sz, px);
                String hash = PaintLimits.sha256Hex(png);
                hashes.put(face, hash);
                if (client != null) {
                    client.putLocalBlob(hash, png);
                    if (!client.serverKnowsHash(hash)) newBlobs.put(hash, png);
                } else {
                    newBlobs.put(hash, png);
                }
            }
        } catch (Exception e) {
            setStatus(tr("gui.hexie.free_paint.encode_failed", e.getMessage()));
            return null;
        }

        int computedEdge = customizedFaces.contains(PaintFace.FRONT)
                ? FreePaintOmniConfig.computeAverageEdgeColor(facePixels.get(PaintFace.FRONT))
                : edgeColorRgb;
        String pName = presetNameBox != null ? presetNameBox.getValue().trim() : "";
        FreePaintOmniConfig cfg = new FreePaintOmniConfig(
                hashes.getOrDefault(PaintFace.FRONT, ""),
                hashes.getOrDefault(PaintFace.BACK, ""),
                hashes.getOrDefault(PaintFace.TOP, ""),
                hashes.getOrDefault(PaintFace.BOTTOM, ""),
                hashes.getOrDefault(PaintFace.LEFT, ""),
                hashes.getOrDefault(PaintFace.RIGHT, ""),
                resolution, sizeX, sizeY, sizeZ,
                offsetX, offsetY, offsetZ,
                uvMode, faceMode, noCollision, computedEdge,
                presetId, pName
        );
        return new EncodedBundle(cfg, newBlobs);
    }

    private void commitApplyAndClose() {
        EncodedBundle bundle = buildEncodedConfig();
        if (bundle == null) return;
        if (onApply != null) onApply.accept(bundle.config);
        onClose();
    }

    private void commitSavePreset() {
        EncodedBundle bundle = buildEncodedConfig();
        if (bundle == null) return;
        String name = presetNameBox != null ? presetNameBox.getValue().trim() : "";
        if (name.isEmpty()) {
            name = tr("gui.hexie.free_paint_omni.default_preset_name");
            if (presetNameBox != null) presetNameBox.setValue(name);
        }
        String newId = (presetId == null || presetId.isEmpty()) ? UUID.randomUUID().toString() : presetId;
        presetId = newId;
        FreePaintOmniConfig withPreset = bundle.config.withPreset(newId, name);
        HexieBridges.sync().sendFreePaintOmniPresetSave(newId, name, withPreset, bundle.newBlobsForServer);
        var client = HexieBridges.Client.freePaintClient();
        if (client != null) client.setActiveOmniStampConfig(withPreset);
        setStatus(tr("gui.hexie.free_paint.preset_saved", name));
    }

    private CrhPanelBinaryCodec.OmniData buildShareOmniData() {
        EnumMap<PaintFace, int[]> copy = new EnumMap<>(PaintFace.class);
        for (PaintFace f : PaintFace.values()) {
            copy.put(f, displayPixelsFor(f).clone());
        }
        String name = presetNameBox != null ? presetNameBox.getValue().trim() : "";
        Minecraft mc = Minecraft.getInstance();
        String author = (mc != null && mc.player != null) ? mc.player.getGameProfile().getName() : "";
        int edge = customizedFaces.contains(PaintFace.FRONT)
                ? FreePaintOmniConfig.computeAverageEdgeColor(facePixels.get(PaintFace.FRONT))
                : edgeColorRgb;
        return new CrhPanelBinaryCodec.OmniData(
                CrhPanelType.OMNI_BLOCK, resolution, sizeX, sizeY, sizeZ,
                offsetX, offsetY, offsetZ, uvMode, faceMode, noCollision, edge,
                copy, name, author, System.currentTimeMillis(), "1.21.1");
    }

    private void applyImportedOmniData(CrhPanelBinaryCodec.OmniData data) {
        if (data == null) return;
        resolution = data.resolution();
        sizeX = data.sizeX();
        sizeY = data.sizeY();
        sizeZ = data.sizeZ();
        offsetX = data.offsetX();
        offsetY = data.offsetY();
        offsetZ = data.offsetZ();
        uvMode = data.uvMode();
        faceMode = data.faceMode();
        noCollision = data.noCollision();
        edgeColorRgb = data.edgeColorRgb();
        if (!data.name().isEmpty() && presetNameBox != null) {
            presetNameBox.setValue(data.name());
        }
        int sz = resolution.size();
        customizedFaces.clear();
        for (PaintFace f : PaintFace.values()) {
            int[] px = data.facePixels().get(f);
            if (px != null && px.length == sz * sz) {
                facePixels.put(f, px.clone());
                customizedFaces.add(f);
            } else {
                facePixels.put(f, FreePaintOmniConfig.generateDefaultPixels(f, sz));
            }
        }
        undoStack.clear();
        redoStack.clear();
        viewport3D.markAllDirty();
        setStatus(tr("gui.hexie.free_paint.share_imported_ok", data.name().isEmpty() ? "Omni" : data.name()));
    }

    private List<PaintPresetEntry> omniPresets() {
        var client = HexieBridges.Client.freePaintClient();
        if (client == null) return List.of();
        return client.savedPresets().stream().filter(PaintPresetEntry::isOmni).toList();
    }

    // ---- Rendering ----

    @Override
    public void renderBackground(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        // Rendered inside render() to preserve Aqua Genie & 6 entrance animations cleanly.
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        float entranceT = entranceAnimator.updateFrame();
        boolean entranceActiveThisFrame = entranceAnimator.isActive();
        FreePaintOmniConfig liveCfg = livePreviewConfig();

        if (!genieOpenTriggered) {
            viewport3D.prepareTargetForEntrance(screenWinX, screenWinY, uiScale,
                    VIEW_X, VIEW_Y, VIEW_W, VIEW_H, liveCfg, this::displayPixelsFor);
            if (!entranceActiveThisFrame || entranceT >= 0.72f) {
                genieOpenTriggered = true;
                genieEffect.startOpen();
            } else {
                entranceAnimator.renderOmniOverlay(gui, width, height, viewport3D, liveCfg, entranceT);
                return;
            }
        }

        if (genieEffect.isAnimating()) {
            boolean wasClosing = genieEffect.isClosing();
            boolean still = genieEffect.renderFrame(
                    gui, width, height, screenWinX, screenWinY, scaledWinW, scaledWinH,
                    InteractionHand.MAIN_HAND,
                    () -> renderScaledWindow(gui, -1000, -1000, partialTick, !wasClosing));
            if (still) {
                if (!wasClosing && !view2DMode) {
                    if (entranceActiveThisFrame) {
                        entranceAnimator.renderOmniOverlay(gui, width, height, viewport3D, liveCfg, entranceT);
                    } else {
                        entranceAnimator.renderOmniLandedOverlay(gui, viewport3D, liveCfg);
                    }
                }
                return;
            }
            if (wasClosing) {
                finishClosingNow();
                return;
            }
        }

        renderTransparentBackground(gui);
        boolean hideViewportBody = !view2DMode && entranceActiveThisFrame;
        renderScaledWindow(gui, mouseX, mouseY, partialTick, hideViewportBody);

        if (hideViewportBody) {
            entranceAnimator.renderOmniOverlay(gui, width, height, viewport3D, liveCfg, entranceT);
        }

        if (hasModalPopup()) {
            gui.flush();
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            gui.pose().pushPose();
            gui.pose().translate(0.0f, 0.0f, 600.0f);
            gui.fill(0, 0, width, height, 0x66000000);
            if (colorPicker != null) colorPicker.render(gui, font, mouseX, mouseY);
            else if (texturePicker != null) texturePicker.render(gui, font, mouseX, mouseY);
            else if (cropOverlay != null) cropOverlay.render(gui, font, mouseX, mouseY);
            else if (sharePopup != null) sharePopup.render(gui, font, mouseX, mouseY);
            gui.pose().popPose();
        }
    }

    private void renderScaledWindow(GuiGraphics gui, int screenMouseX, int screenMouseY, float partialTick,
                                    boolean hideViewportBody) {
        int localMouseX = (int) Math.floor(toLocalX(screenMouseX));
        int localMouseY = (int) Math.floor(toLocalY(screenMouseY));

        gui.pose().pushPose();
        gui.pose().translate(screenWinX, screenWinY, 0.0f);
        if (uiScale < 0.999f) gui.pose().scale(uiScale, uiScale, 1.0f);
        renderWindowLocal(gui, localMouseX, localMouseY, screenMouseX, screenMouseY, partialTick, hideViewportBody);
        gui.pose().popPose();
    }

    private void renderWindowLocal(GuiGraphics gui, int mouseX, int mouseY,
                                   int screenMouseX, int screenMouseY, float partialTick,
                                   boolean hideViewportBody) {
        boolean modalOpen = hasModalPopup();
        int effMx = modalOpen ? -1000 : mouseX;
        int effMy = modalOpen ? -1000 : mouseY;

        // 1. Rounded Mac OS X 10.4 Tiger window frame with pinstripe canvas & unified brushed-aluminum toolbar
        AquaTheme.drawWindowFrame(gui, 0, 0, WIN_W, WIN_H, HEADER_H, TOP_AREA_H, 0, FOOTER_H, true);
        gui.fillGradient(1, 8, WIN_W - 1, TOP_AREA_H, 0xFFE3E7EE, 0xFFC2C9D4);
        gui.hLine(8, WIN_W - 9, 1, AquaTheme.BORDER_HIGHLIGHT);
        gui.hLine(1, WIN_W - 2, TOP_AREA_H, 0xFF838C9A);
        gui.hLine(1, WIN_W - 2, TOP_AREA_H + 1, 0xAAFFFFFF);

        // Right Finder blue-gray Inspector Source-List backdrop + dividers
        gui.fill(RIGHT_X, TOP_AREA_H + 1, WIN_W - 1, WIN_H - FOOTER_H, AquaTheme.SIDEBAR_BG);
        gui.vLine(LEFT_W, TOP_AREA_H + 1, WIN_H - FOOTER_H - 1, AquaTheme.BORDER_INNER);
        gui.vLine(LEFT_W + 1, TOP_AREA_H + 1, WIN_H - FOOTER_H - 1, 0x99FFFFFF);
        gui.vLine(RIGHT_X, TOP_AREA_H + 1, WIN_H - FOOTER_H - 1, AquaTheme.BORDER_INNER);

        // 2. Titlebar: Traffic Lights + Live Swatch Proxy Icon + Engraved Title
        AquaTheme.drawTrafficLights(gui, 8, 6,
                hit(effMx, effMy, 8, 6, 8, 8),
                hit(effMx, effMy, 20, 6, 8, 8),
                hit(effMx, effMy, 32, 6, 8, 8));
        String header = titleSuffix.isEmpty() ? title.getString() : (title.getString() + " — " + titleSuffix);
        int titleW = AquaTheme.textWidth(font, header);
        int titleCx = WIN_W / 2 + 5;
        int proxyX = titleCx - titleW / 2 - 14;
        gui.fill(proxyX, 5, proxyX + 10, 15, 0xFF000000 | currentColorRgb);
        gui.fill(proxyX + 1, 6, proxyX + 9, 9, 0x38FFFFFF);
        gui.renderOutline(proxyX, 5, 10, 10, 0xFF5D6775);
        AquaTheme.drawTextCentered(gui, font, header, titleCx, 6.8f, 0xB8FFFFFF);
        AquaTheme.drawTextCentered(gui, font, header, titleCx, 6.0f, AquaTheme.TEXT_PRIMARY);

        // 3. Toolbar Row 1 (y = 20, h = 16)
        int r1 = 20;
        AquaTheme.drawSegmentedControl(gui, font, 8, r1, 16,
                new String[]{tr("gui.hexie.free_paint.mode_3d"), tr("gui.hexie.free_paint.mode_2d")},
                new int[]{42, 42}, view2DMode ? 1 : 0, effMx, effMy);
        AquaTheme.drawSegmentedControl(gui, font, 97, r1, 16,
                new String[]{"16px", "32px"},
                new int[]{32, 32}, resolution == PaintResolution.RES_32 ? 1 : 0, effMx, effMy);
        AquaTheme.drawSegmentedControl(gui, font, 166, r1, 16,
                new String[]{tr("gui.hexie.free_paint.extract_btn"), tr("gui.hexie.free_paint.import_btn")},
                new int[]{58, 52}, -1, effMx, effMy);
        AquaTheme.drawPopupButton(gui, font, 281, r1, 122, 16, uvModeLabel(),
                hit(effMx, effMy, 281, r1, 122, 16), uvMode == OmniUvMode.STRETCH_FIT);
        AquaTheme.drawPopupButton(gui, font, 407, r1, 125, 16, faceModeLabel(),
                hit(effMx, effMy, 407, r1, 125, 16), faceMode != OmniFaceMode.INDEPENDENT_6);

        // 4. Toolbar Row 2 (y = 38, h = 16)
        int r2 = 38;
        PaintFace[] faces = PaintFace.values();
        String[] faceLabels = new String[faces.length];
        int[] faceWidths = {38, 38, 38, 38, 38, 38};
        int activeFaceIdx = 0;
        for (int i = 0; i < faces.length; i++) {
            faceLabels[i] = faceShortLabel(faces[i]);
            if (faces[i] == activeFace) activeFaceIdx = i;
        }
        AquaTheme.drawSegmentedControl(gui, font, 8, r2, 16, faceLabels, faceWidths, activeFaceIdx, effMx, effMy);
        AquaTheme.drawSegmentedControl(gui, font, 242, r2, 16,
                new String[]{tr("gui.hexie.free_paint.cam_reset")}, new int[]{44}, -1, effMx, effMy);
        AquaTheme.drawSegmentedControl(gui, font, 290, r2, 16,
                new String[]{viewport3D.isShadingEnabled()
                        ? tr("gui.hexie.free_paint.lit") : tr("gui.hexie.free_paint.unlit")},
                new int[]{48}, viewport3D.isShadingEnabled() ? -1 : 0, effMx, effMy);
        AquaTheme.drawSegmentedControl(gui, font, 342, r2, 16,
                new String[]{tr("gui.hexie.free_paint_omni.no_collision")},
                new int[]{52}, noCollision ? 0 : -1, effMx, effMy);
        AquaTheme.drawSegmentedControl(gui, font, 398, r2, 16,
                new String[]{tr("gui.hexie.free_paint.wrap_sides")}, new int[]{134}, -1, effMx, effMy);

        // 5. Left Palette (Tools / Transform / Color Well)
        renderLeftPanel(gui, effMx, effMy);

        // 6. Center Studio Viewport
        FreePaintOmniConfig liveCfg = livePreviewConfig();
        gui.fill(VIEW_X - 1, VIEW_Y - 1, VIEW_X + VIEW_W + 1, VIEW_Y + VIEW_H + 1, 0xFF6B7482);
        gui.hLine(VIEW_X - 1, VIEW_X + VIEW_W, VIEW_Y + VIEW_H + 1, 0xCCFFFFFF);
        if (!view2DMode) {
            lastHoverHit = (modalOpen || hideViewportBody)
                    ? null : viewport3D.pick(screenMouseX, screenMouseY, liveCfg);
            viewport3D.render(gui, VIEW_X, VIEW_Y, VIEW_W, VIEW_H,
                    liveCfg, showGrid, activeFace, lastHoverHit, hideViewportBody, this::displayPixelsFor);
            if (!hideViewportBody && (viewportCtrlDragMode != 0 || (draggingAxisSlider >= 0 && hasControlDown()))) {
                String ctrlHud = buildCtrlFineHud();
                gui.fill(VIEW_X + 3, VIEW_Y + 3, VIEW_X + VIEW_W - 3, VIEW_Y + 15, 0xCC164A8A);
                gui.renderOutline(VIEW_X + 3, VIEW_Y + 3, VIEW_W - 6, 12, 0xFF6AB3FF);
                AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, ctrlHud, VIEW_W - 12),
                        VIEW_X + VIEW_W / 2, VIEW_Y + 5, 0xFFFFFFFF);
            }
            String hud = hideViewportBody
                    ? tr(entranceAnimator.currentStyle().langKey)
                    : lastHoverHit != null
                            ? faceShortLabel(lastHoverHit.face()) + " (" + lastHoverHit.px() + "," + lastHoverHit.py() + ") · "
                                    + fmt(sizeX) + "×" + fmt(sizeY) + "×" + fmt(sizeZ)
                            : tr("gui.hexie.free_paint.viewport_hint");
            gui.fill(VIEW_X + 3, VIEW_Y + VIEW_H - 13, VIEW_X + VIEW_W - 3, VIEW_Y + VIEW_H - 2, 0xA8121720);
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, hud, VIEW_W - 10),
                    VIEW_X + 6, VIEW_Y + VIEW_H - 11, 0xFFE3ECF8);
        } else {
            lastHoverHit = null;
            render2DCanvas(gui, effMx, effMy, modalOpen, liveCfg);
        }

        // 7. Center Metrics Inspector NSBox (Size W/H/D <-> Offset X/Y/Z with 3 Aqua Crystal-Orb Sliders)
        renderMetricsInspector(gui, effMx, effMy);

        // 8. Right Source-List Preset Inspector Drawer
        renderRightPresetsPanel(gui, effMx, effMy, partialTick);

        // 9. Brushed-Silver Dialog Footer
        int fy = WIN_H - FOOTER_H;
        if (!statusMsg.isEmpty() && System.currentTimeMillis() < statusUntilMs) {
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, statusMsg, 368), 12, fy + 9, AquaTheme.TEXT_HEADER_NAVY);
        } else {
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, tr("gui.hexie.free_paint_omni.footer_hint"), 368),
                    12, fy + 9, AquaTheme.TEXT_SECONDARY);
        }
        AquaTheme.drawAquaPill(gui, font, WIN_W - 152, fy + 4, 68, 18,
                Component.translatable("gui.cancel").getString(),
                hit(effMx, effMy, WIN_W - 152, fy + 4, 68, 18), false, false);
        AquaTheme.drawAquaPill(gui, font, WIN_W - 78, fy + 4, 70, 18,
                tr("gui.hexie.free_paint.apply"),
                hit(effMx, effMy, WIN_W - 78, fy + 4, 70, 18), true, true);
    }

    private void renderLeftPanel(GuiGraphics gui, int mouseX, int mouseY) {
        AquaTheme.drawGroupBox(gui, 6, 62, 96, 68);
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.tools"), 11, 65, AquaTheme.TEXT_HEADER_NAVY);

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
            int bx = 10 + (i % 2) * 45;
            int by = 77 + (i / 2) * 17;
            drawBtn(gui, bx, by, 43, 15, toolLabels[i], mouseX, mouseY, tool == tools[i]);
        }

        AquaTheme.drawGroupBox(gui, 6, 134, 96, 48);
        AquaTheme.drawSegmentedControl(gui, font, 10, 139, 15,
                new String[]{"H↔", "V↕", "90°"}, new int[]{29, 29, 30}, -1, mouseX, mouseY);
        drawBtn(gui, 10, 159, 30, 15, tr("gui.hexie.free_paint.grid"), mouseX, mouseY, showGrid);
        AquaTheme.drawSegmentedControl(gui, font, 42, 159, 15,
                new String[]{"↩", "↪"}, new int[]{28, 28}, -1, mouseX, mouseY);

        AquaTheme.drawGroupBox(gui, 6, 186, 96, 124);
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint.color"), 11, 189, AquaTheme.TEXT_HEADER_NAVY);
        AquaTheme.drawText(gui, font, String.format("#%06X", currentColorRgb), 54, 189, AquaTheme.TEXT_SECONDARY);
        AquaTheme.drawClickableSwatch(gui, 10, 201, 88, 16, currentColorRgb,
                hit(mouseX, mouseY, 10, 201, 88, 16));

        for (int i = 0; i < RAILWAY_SWATCHES.length; i++) {
            int sx = 11 + (i % 4) * 22;
            int sy = 221 + (i / 4) * 16;
            int rgb = RAILWAY_SWATCHES[i];
            AquaTheme.drawClickableSwatch(gui, sx, sy, 20, 14, rgb, hit(mouseX, mouseY, sx, sy, 20, 14));
            if (rgb == currentColorRgb) {
                gui.renderOutline(sx - 1, sy - 1, 22, 16, AquaTheme.AQUA_BLUE);
            }
        }

        FreePaintOmniConfig cfg = livePreviewConfig();
        int effW = FreePaintOmniGeometry.effectivePixelWidth(activeFace, cfg);
        int effH = FreePaintOmniGeometry.effectivePixelHeight(activeFace, cfg);
        String faceInfo = faceShortLabel(activeFace) + " · " + effW + "×" + effH;
        gui.fill(10, 275, 98, 289, 0xFFD9E3F0);
        gui.renderOutline(10, 275, 88, 14, 0xFF9FB0C6);
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, faceInfo, 84),
                54, 278, AquaTheme.TEXT_HEADER_NAVY);

        String dimInfo = fmt(sizeX) + "×" + fmt(sizeY) + "×" + fmt(sizeZ) + "  (" + formatSigned(offsetX) + ","
                + formatSigned(offsetY) + "," + formatSigned(offsetZ) + ")";
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, dimInfo, 90),
                54, 295, AquaTheme.TEXT_SECONDARY);
    }

    private void render2DCanvas(GuiGraphics gui, int mouseX, int mouseY, boolean modalOpen, FreePaintOmniConfig cfg) {
        gui.fill(VIEW_X, VIEW_Y, VIEW_X + VIEW_W, VIEW_Y + VIEW_H, 0xFF20252E);
        int sz = resolution.size();
        int effW = FreePaintOmniGeometry.effectivePixelWidth(activeFace, cfg);
        int effH = FreePaintOmniGeometry.effectivePixelHeight(activeFace, cfg);
        int cell = Math.max(4, Math.min((VIEW_W - 12) / effW, (VIEW_H - 18) / effH));
        int cw = effW * cell, ch = effH * cell;
        int cx = VIEW_X + (VIEW_W - cw) / 2;
        int cy = VIEW_Y + (VIEW_H - ch) / 2;

        int[] display = displayPixelsFor(activeFace);
        for (int y = 0; y < effH; y++) {
            for (int x = 0; x < effW; x++) {
                int rx = cx + x * cell, ry = cy + y * cell;
                int bg = ((x + y) & 1) == 0 ? 0xFFD0D4DA : 0xFFB4B9C2;
                gui.fill(rx, ry, rx + cell, ry + cell, bg);
                int argb = display[y * sz + x];
                if (((argb >>> 24) & 0xFF) > 0) gui.fill(rx, ry, rx + cell, ry + cell, argb);
                if (showGrid && cell >= 5) {
                    gui.fill(rx, ry, rx + cell, ry + 1, 0x22000000);
                    gui.fill(rx, ry, rx + 1, ry + cell, 0x22000000);
                }
            }
        }
        gui.renderOutline(cx - 1, cy - 1, cw + 2, ch + 2, AquaTheme.AQUA_BLUE);
        if (!modalOpen && mouseX >= cx && mouseX < cx + cw && mouseY >= cy && mouseY < cy + ch) {
            int px = (mouseX - cx) / cell;
            int py = (mouseY - cy) / cell;
            gui.renderOutline(cx + px * cell, cy + py * cell, cell, cell, 0xFFFFFFFF);
        }
    }

    private void renderMetricsInspector(GuiGraphics gui, int mouseX, int mouseY) {
        int bx = VIEW_X, by = 236, bw = VIEW_W, bh = 74;
        AquaTheme.drawGroupBox(gui, bx, by, bw, bh);

        // Top row: [尺寸 W/H/D | 位移 X/Y/Z] segmented tabs + 3 quick preset capsules
        AquaTheme.drawSegmentedControl(gui, font, bx + 4, by + 4, 15,
                new String[]{tr("gui.hexie.free_paint_omni.tab_size"), tr("gui.hexie.free_paint_omni.tab_offset")},
                new int[]{56, 56}, metricsOffsetTab ? 1 : 0, mouseX, mouseY);
        String[] quick = metricsOffsetTab
                ? new String[]{tr("gui.hexie.free_paint_omni.align_center"),
                        tr("gui.hexie.free_paint_omni.align_bottom"),
                        tr("gui.hexie.free_paint_omni.align_back")}
                : new String[]{tr("gui.hexie.free_paint_omni.preset_cube"),
                        tr("gui.hexie.free_paint_omni.preset_pillar"),
                        tr("gui.hexie.free_paint_omni.preset_box")};
        AquaTheme.drawSegmentedControl(gui, font, bx + 120, by + 4, 15,
                quick, new int[]{33, 33, 34}, -1, mouseX, mouseY);

        int[] dots = {0xFFE5484D, 0xFF30A46C, 0xFF3B82F6};
        float[] vals = metricsOffsetTab ? new float[]{offsetX, offsetY, offsetZ} : new float[]{sizeX, sizeY, sizeZ};
        float minV = metricsOffsetTab ? FreePaintOmniConfig.MIN_OFFSET : FreePaintOmniConfig.MIN_SIZE;
        float maxV = metricsOffsetTab ? FreePaintOmniConfig.MAX_OFFSET : FreePaintOmniConfig.MAX_SIZE;
        String[] axisNames = metricsOffsetTab
                ? new String[]{tr("gui.hexie.free_paint_omni.off_x", formatSigned(offsetX)),
                        tr("gui.hexie.free_paint_omni.off_y", formatSigned(offsetY)),
                        tr("gui.hexie.free_paint_omni.off_z", formatSigned(offsetZ))}
                : new String[]{tr("gui.hexie.free_paint_omni.size_x", fmt(sizeX)),
                        tr("gui.hexie.free_paint_omni.size_y", fmt(sizeY)),
                        tr("gui.hexie.free_paint_omni.size_z", fmt(sizeZ))};

        for (int i = 0; i < 3; i++) {
            int ry = by + 22 + i * 16;
            gui.fill(bx + 6, ry + 5, bx + 10, ry + 9, dots[i]);
            boolean fineActive = draggingAxisSlider == i && hasControlDown();
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, axisNames[i], 42),
                    bx + 13, ry + 3, fineActive ? AquaTheme.TEXT_HEADER_NAVY : AquaTheme.TEXT_PRIMARY);
            drawBtn(gui, bx + 54, ry, 14, 14, "-", mouseX, mouseY, false);
            float norm = (vals[i] - minV) / Math.max(1.0f, maxV - minV);
            boolean hov = draggingAxisSlider == i || hit(mouseX, mouseY, bx + 71, ry, 130, 14);
            AquaTheme.drawAquaSlider(gui, bx + 71, ry, 130, norm, hov);
            drawBtn(gui, bx + 204, ry, 14, 14, "+", mouseX, mouseY, false);
        }
    }

    private void renderRightPresetsPanel(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        int rx = RIGHT_X + 6;
        int rw = WIN_W - RIGHT_X - 12;

        List<PaintPresetEntry> presets = omniPresets();
        AquaTheme.drawText(gui, font, Component.translatable("gui.hexie.free_paint_omni.presets_title"),
                rx + 1, 62, AquaTheme.TEXT_HEADER_NAVY);
        String countStr = String.valueOf(presets.size());
        int cw = Math.max(16, AquaTheme.textWidth(font, countStr) + 8);
        int cx = rx + rw - cw;
        gui.fill(cx + 1, 61, cx + cw - 1, 72, 0xFF8EA1BC);
        gui.fill(cx, 62, cx + cw, 71, 0xFF8EA1BC);
        AquaTheme.drawTextCentered(gui, font, countStr, cx + cw / 2, 62.5f, 0xFFFFFFFF);

        int listY = 76, listH = 172;
        gui.fill(rx, listY, rx + rw, listY + listH, 0xFFFFFFFF);
        gui.renderOutline(rx, listY, rw, listH, AquaTheme.BORDER_INNER);
        gui.hLine(rx, rx + rw - 1, listY + listH, 0xAAFFFFFF);

        boolean hasScroll = presets.size() > PRESET_VISIBLE_ROWS;
        int innerW = hasScroll ? (rw - 10) : (rw - 2);
        int rowH = 28;
        int maxScroll = Math.max(0, presets.size() - PRESET_VISIBLE_ROWS);
        presetScroll = Mth.clamp(presetScroll, 0, maxScroll);

        for (int i = 0; i < PRESET_VISIBLE_ROWS; i++) {
            int idx = presetScroll + i;
            if (idx >= presets.size()) break;
            PaintPresetEntry entry = presets.get(idx);
            FreePaintOmniConfig oc = entry.omniConfig();
            if (oc == null) continue;
            int y0 = listY + 2 + i * rowH;
            int delX = rx + innerW - 16;
            int expX = rx + innerW - 33;
            boolean selected = entry.id().equals(presetId);
            boolean hov = hit(mouseX, mouseY, rx + 1, y0, innerW, rowH);

            if (selected) {
                RenderSystem.enableBlend();
                gui.blit(AquaTheme.ATLAS, rx + 1, y0, innerW, rowH, 0, 142, 128, 20, AquaTheme.TEX_W, AquaTheme.TEX_H);
                RenderSystem.disableBlend();
            } else if (hov) {
                RenderSystem.enableBlend();
                gui.blit(AquaTheme.ATLAS, rx + 1, y0, innerW, rowH, 132, 142, 64, 20, AquaTheme.TEX_W, AquaTheme.TEX_H);
                RenderSystem.disableBlend();
            } else if ((i & 1) == 1) {
                gui.fill(rx + 1, y0, rx + 1 + innerW, y0 + rowH, 0xFFF3F6FB);
            }

            int swX = rx + 5, swY = y0 + 6;
            gui.fill(swX, swY, swX + 15, swY + 15, 0xFF000000 | oc.edgeColorRgb());
            gui.fill(swX + 1, swY + 1, swX + 14, swY + 5, 0x33FFFFFF);
            gui.renderOutline(swX, swY, 15, 15, selected ? 0xDDFFFFFF : 0xFF7D8796);

            String label = AquaTheme.trimText(font, entry.name(), innerW - 60);
            if (selected) {
                AquaTheme.drawText(gui, font, label, rx + 24, y0 + 5.5f, 0x550C2B5C);
                AquaTheme.drawText(gui, font, label, rx + 24, y0 + 4.5f, 0xFFFFFFFF);
            } else {
                AquaTheme.drawText(gui, font, label, rx + 24, y0 + 4.5f, AquaTheme.TEXT_PRIMARY);
            }
            String meta = oc.resolution().size() + "px · " + fmt(oc.sizeX()) + "×" + fmt(oc.sizeY()) + "×" + fmt(oc.sizeZ());
            AquaTheme.drawText(gui, font, meta, rx + 24, y0 + 16,
                    selected ? 0xFFE3F0FF : AquaTheme.TEXT_SECONDARY);

            boolean expHov = hit(mouseX, mouseY, expX, y0 + 7, 14, 14);
            AquaTheme.drawCompactPill(gui, expX, y0 + 7, 14, 14, expHov ? 2 : 0);
            AquaTheme.drawTextCentered(gui, font, "↑", expX + 7, y0 + 10, expHov ? 0xFFFFFFFF : AquaTheme.TEXT_HEADER_NAVY);

            boolean delHov = hit(mouseX, mouseY, delX, y0 + 7, 14, 14);
            if (delHov) {
                gui.fill(delX + 1, y0 + 7, delX + 13, y0 + 21, 0xFFD94A4A);
                gui.renderOutline(delX, y0 + 7, 14, 14, 0xFFA62828);
            } else {
                AquaTheme.drawCompactPill(gui, delX, y0 + 7, 14, 14, 0);
            }
            AquaTheme.drawTextCentered(gui, font, "×", delX + 7, y0 + 10, delHov ? 0xFFFFFFFF : AquaTheme.TEXT_SECONDARY);
        }

        if (presets.isEmpty()) {
            AquaTheme.drawTextCentered(gui, font, tr("gui.hexie.free_paint.no_presets"),
                    rx + rw / 2, listY + 80, AquaTheme.TEXT_DISABLED);
        }
        if (hasScroll) {
            AquaTheme.drawVerticalScrollbar(gui, rx + rw - 8, listY + 2, listH - 4,
                    presetScroll, maxScroll, PRESET_VISIBLE_ROWS, presets.size());
        }

        if (presetNameBox != null) {
            if (!hasModalPopup()) {
                presetNameBox.render(gui, mouseX, mouseY, partialTick);
            } else {
                AquaTheme.blitNineSlice(gui, rx, 256, 116, 18, 0, 120, 64, 18, 4, 4);
                String val = presetNameBox.getValue();
                if (!val.isEmpty()) {
                    AquaTheme.drawText(gui, font, AquaTheme.trimText(font, val, 108), rx + 5, 261, AquaTheme.TEXT_PRIMARY);
                }
            }
        }
        AquaTheme.drawAquaPill(gui, font, rx + 120, 256, 64, 18,
                tr("gui.hexie.free_paint.save_preset"),
                hit(mouseX, mouseY, rx + 120, 256, 64, 18), true, false);
        AquaTheme.drawAquaPill(gui, font, rx, 280, rw, 18,
                tr("gui.hexie.free_paint.share_btn"),
                hit(mouseX, mouseY, rx, 280, rw, 18), false, false);
    }

    private void drawBtn(GuiGraphics gui, int bx, int by, int bw, int bh, String label, int mx, int my, boolean active) {
        AquaTheme.drawAquaPill(gui, font, bx, by, bw, bh, label, hit(mx, my, bx, by, bw, bh), active, false);
    }

    private void applyAxisFromSliderX(int axis, double mx) {
        double sliderX = VIEW_X + 71.0;
        double sliderW = 130.0;
        double norm = Mth.clamp((mx - sliderX - 7.0) / (sliderW - 14.0), 0.0, 1.0);
        if (metricsOffsetTab) {
            float next = Math.round(FreePaintOmniConfig.MIN_OFFSET
                    + norm * (FreePaintOmniConfig.MAX_OFFSET - FreePaintOmniConfig.MIN_OFFSET));
            setOffsetAxis(axis, next);
        } else {
            float next = Math.round(FreePaintOmniConfig.MIN_SIZE
                    + norm * (FreePaintOmniConfig.MAX_SIZE - FreePaintOmniConfig.MIN_SIZE));
            setSizeAxis(axis, next);
        }
    }

    private void setSizeAxis(int axis, float val) {
        float c = FreePaintOmniConfig.clampSize(val);
        if (axis == 0) sizeX = c;
        else if (axis == 1) sizeY = c;
        else sizeZ = c;
    }

    private void setOffsetAxis(int axis, float val) {
        float c = FreePaintOmniConfig.clampOffset(val);
        if (axis == 0) offsetX = c;
        else if (axis == 1) offsetY = c;
        else offsetZ = c;
    }

    private void stepAxis(int axis, float delta) {
        if (metricsOffsetTab) {
            if (axis == 0) setOffsetAxis(0, offsetX + delta);
            else if (axis == 1) setOffsetAxis(1, offsetY + delta);
            else setOffsetAxis(2, offsetZ + delta);
        } else {
            if (axis == 0) setSizeAxis(0, sizeX + delta);
            else if (axis == 1) setSizeAxis(1, sizeY + delta);
            else setSizeAxis(2, sizeZ + delta);
        }
    }

    // ---- Input ----

    @Override
    public boolean mouseClicked(double screenMx, double screenMy, int button) {
        if (genieEffect.isAnimating()) return true;
        if (entranceAnimator.isActive()) {
            entranceAnimator.finishImmediately();
            if (!genieOpenTriggered) {
                genieOpenTriggered = true;
                genieEffect.startOpen();
            }
            return true;
        }
        if (sharePopup != null) return sharePopup.mouseClicked(screenMx, screenMy, button);
        if (cropOverlay != null) return cropOverlay.mouseClicked(screenMx, screenMy, button);
        if (texturePicker != null) return texturePicker.mouseClicked(screenMx, screenMy, button);
        if (colorPicker != null) {
            if (colorPicker.mouseClicked(screenMx, screenMy, button)) return true;
            colorPicker = null;
            return true;
        }

        double mx = toLocalX(screenMx);
        double my = toLocalY(screenMy);

        if (presetNameBox != null) {
            if (presetNameBox.mouseClicked(mx, my, button)) {
                setFocused(presetNameBox);
                return true;
            } else if (getFocused() == presetNameBox) {
                presetNameBox.setFocused(false);
                setFocused(null);
            }
        }

        // Viewport interactions
        if (hit(mx, my, VIEW_X, VIEW_Y, VIEW_W, VIEW_H)) {
            if (!view2DMode) {
                if (hasControlDown() && (button == 0 || button == 1)) {
                    var h = viewport3D.pick(screenMx, screenMy, livePreviewConfig());
                    beginViewportCtrlDrag(button == 0 ? 1 : 2, h != null ? h.face() : null);
                    return true;
                }
                if (button == 1) {
                    if (hasShiftDown()) panning3D = true;
                    else orbiting3D = true;
                    return true;
                }
                if (button == 2) { panning3D = true; return true; }
                if (button == 0) {
                    var h = viewport3D.pick(screenMx, screenMy, livePreviewConfig());
                    if (h != null) {
                        if (hasAltDown()) {
                            int c = displayPixelsFor(h.face())[h.py() * resolution.size() + h.px()];
                            if (((c >>> 24) & 0xFF) > 0) currentColorRgb = c & 0xFFFFFF;
                            activeFace = h.face();
                        } else {
                            beginPaintOnFace(h.face(), h.px(), h.py());
                        }
                    } else {
                        orbiting3D = true;
                    }
                    return true;
                }
            } else {
                int[] p2 = pick2DPixel(mx, my);
                if (p2 != null) {
                    if (button == 1) {
                        int c = displayPixelsFor(activeFace)[p2[1] * resolution.size() + p2[0]];
                        if (((c >>> 24) & 0xFF) > 0) currentColorRgb = c & 0xFFFFFF;
                        return true;
                    }
                    if (button == 0) {
                        beginPaintOnFace(activeFace, p2[0], p2[1]);
                        return true;
                    }
                }
            }
        }

        if (button != 0) return false;

        // Traffic Lights
        if (hit(mx, my, 8, 6, 8, 8)) { onClose(); return true; }
        if (hit(mx, my, 20, 6, 8, 8)) { view2DMode = !view2DMode; return true; }
        if (hit(mx, my, 32, 6, 8, 8)) {
            viewport3D.snapIsoReset();
            if (hasShiftDown() && !view2DMode) {
                entranceAnimator.startRandom(worldAnchor);
                setStatus(tr(entranceAnimator.currentStyle().langKey));
            }
            return true;
        }

        // Toolbar Row 1
        int r1 = 20;
        if (hit(mx, my, 8, r1, 42, 16)) { view2DMode = false; return true; }
        if (hit(mx, my, 50, r1, 42, 16)) { view2DMode = true; return true; }
        if (hit(mx, my, 97, r1, 32, 16)) { switchResolution(PaintResolution.RES_16); return true; }
        if (hit(mx, my, 129, r1, 32, 16)) { switchResolution(PaintResolution.RES_32); return true; }
        if (hit(mx, my, 166, r1, 58, 16)) {
            texturePicker = new CarriageTexturePickerPopup(width, height, resolution.size(), pixels -> {
                pushUndoSnapshot(activeFace);
                PaintFace slot = storageFace(activeFace);
                facePixels.put(slot, pixels);
                customizedFaces.add(slot);
                markAffectedFacesDirty(activeFace);
                setStatus(tr("gui.hexie.free_paint.extracted_ok"));
            }, () -> texturePicker = null);
            return true;
        }
        if (hit(mx, my, 224, r1, 52, 16)) {
            FreePaintOmniConfig cfg = livePreviewConfig();
            int sz = resolution.size();
            int effW = FreePaintOmniGeometry.effectivePixelWidth(activeFace, cfg);
            int effH = FreePaintOmniGeometry.effectivePixelHeight(activeFace, cfg);
            ImageImportCropOverlay.openFilePickerAsync(img -> {
                if (cropOverlay != null) cropOverlay.close();
                cropOverlay = new ImageImportCropOverlay(width, height, effW, effH, img, res -> {
                    pushUndoSnapshot(activeFace);
                    PaintFace slot = storageFace(activeFace);
                    int[] dst = facePixels.get(slot).clone();
                    for (int py = 0; py < res.height(); py++) {
                        for (int px = 0; px < res.width(); px++) {
                            int src = res.argbPixels()[py * res.width() + px];
                            int idx = py * sz + px;
                            if (res.compositeAlpha()) {
                                int sa = (src >>> 24) & 0xFF;
                                if (sa == 255) dst[idx] = src;
                                else if (sa > 0) {
                                    int d = dst[idx];
                                    int inv = 255 - sa;
                                    dst[idx] = 0xFF000000
                                            | (((((src >>> 16) & 0xFF) * sa + ((d >>> 16) & 0xFF) * inv) / 255) << 16)
                                            | (((((src >>> 8) & 0xFF) * sa + ((d >>> 8) & 0xFF) * inv) / 255) << 8)
                                            | (((src & 0xFF) * sa + (d & 0xFF) * inv) / 255);
                                }
                            } else {
                                dst[idx] = src;
                            }
                        }
                    }
                    facePixels.put(slot, dst);
                    customizedFaces.add(slot);
                    markAffectedFacesDirty(activeFace);
                    cropOverlay = null;
                    setStatus(tr("gui.hexie.free_paint.imported_ok"));
                }, () -> cropOverlay = null);
            }, this::setStatus);
            return true;
        }
        if (hit(mx, my, 281, r1, 122, 16)) {
            uvMode = uvMode.next();
            return true;
        }
        if (hit(mx, my, 407, r1, 125, 16)) {
            faceMode = faceMode.next();
            viewport3D.markAllDirty();
            return true;
        }

        // Toolbar Row 2
        int r2 = 38;
        int fx = 8;
        for (PaintFace f : PaintFace.values()) {
            if (hit(mx, my, fx, r2, 38, 16)) {
                activeFace = f;
                if (!view2DMode) viewport3D.snapToFace(f);
                return true;
            }
            fx += 38;
        }
        if (hit(mx, my, 242, r2, 44, 16)) {
            viewport3D.snapIsoReset();
            if (hasShiftDown() && !view2DMode) {
                entranceAnimator.startRandom(worldAnchor);
                setStatus(tr(entranceAnimator.currentStyle().langKey));
            }
            return true;
        }
        if (hit(mx, my, 290, r2, 48, 16)) { viewport3D.toggleShading(); return true; }
        if (hit(mx, my, 342, r2, 52, 16)) { noCollision = !noCollision; return true; }
        if (hit(mx, my, 398, r2, 134, 16)) { wrapFrontEdgesToSides(); return true; }

        // Left Palette
        Tool[] tools = Tool.values();
        for (int i = 0; i < tools.length; i++) {
            int bx = 10 + (i % 2) * 45;
            int by = 77 + (i / 2) * 17;
            if (hit(mx, my, bx, by, 43, 15)) { tool = tools[i]; return true; }
        }
        if (hit(mx, my, 10, 139, 29, 15)) { flipHorizontal(); return true; }
        if (hit(mx, my, 39, 139, 29, 15)) { flipVertical(); return true; }
        if (hit(mx, my, 68, 139, 30, 15)) { rotate90(); return true; }
        if (hit(mx, my, 10, 159, 30, 15)) { showGrid = !showGrid; return true; }
        if (hit(mx, my, 42, 159, 28, 15)) { undo(); return true; }
        if (hit(mx, my, 70, 159, 28, 15)) { redo(); return true; }

        if (hit(mx, my, 10, 201, 88, 16)) {
            int pickerX = screenWinX + Math.round(112 * uiScale);
            int pickerY = screenWinY + Math.round(196 * uiScale);
            colorPicker = new AquaColorPicker(pickerX, pickerY, width, height, currentColorRgb,
                    rgb -> currentColorRgb = rgb & 0xFFFFFF, () -> colorPicker = null);
            return true;
        }
        for (int i = 0; i < RAILWAY_SWATCHES.length; i++) {
            int sx = 11 + (i % 4) * 22;
            int sy = 221 + (i / 4) * 16;
            if (hit(mx, my, sx, sy, 20, 14)) {
                currentColorRgb = RAILWAY_SWATCHES[i];
                if (tool == Tool.ERASER) tool = Tool.BRUSH;
                return true;
            }
        }

        // Metrics Inspector NSBox
        int bx = VIEW_X, by = 236;
        if (hit(mx, my, bx + 4, by + 4, 56, 15)) { metricsOffsetTab = false; return true; }
        if (hit(mx, my, bx + 60, by + 4, 56, 15)) { metricsOffsetTab = true; return true; }
        if (hit(mx, my, bx + 120, by + 4, 33, 15)) {
            if (metricsOffsetTab) { offsetX = 0; offsetY = 0; offsetZ = 0; }
            else { sizeX = 16; sizeY = 16; sizeZ = 16; }
            return true;
        }
        if (hit(mx, my, bx + 153, by + 4, 33, 15)) {
            if (metricsOffsetTab) {
                // Snap bottom flush to Y=0 (offsetY = (sizeY - 16) / 2)
                offsetY = FreePaintOmniConfig.clampOffset((sizeY - 16.0f) * 0.5f);
            } else {
                sizeX = 4; sizeY = 16; sizeZ = 4;
            }
            return true;
        }
        if (hit(mx, my, bx + 186, by + 4, 34, 15)) {
            if (metricsOffsetTab) {
                // Snap back flush to Z=0 (offsetZ = (sizeZ - 16) / 2)
                offsetZ = FreePaintOmniConfig.clampOffset((sizeZ - 16.0f) * 0.5f);
            } else {
                sizeX = 8; sizeY = 8; sizeZ = 8;
            }
            return true;
        }
        for (int i = 0; i < 3; i++) {
            int ry = by + 22 + i * 16;
            if (hit(mx, my, bx + 54, ry, 14, 14)) { stepAxis(i, hasControlDown() ? -0.1f : -1.0f); return true; }
            if (hit(mx, my, bx + 71, ry, 130, 14)) {
                draggingAxisSlider = i;
                sliderFineAccum = 0.0;
                sliderFineMode = hasControlDown();
                if (!sliderFineMode) {
                    applyAxisFromSliderX(i, mx);
                }
                return true;
            }
            if (hit(mx, my, bx + 204, ry, 14, 14)) { stepAxis(i, hasControlDown() ? 0.1f : 1.0f); return true; }
        }

        // Right Presets
        int rx = RIGHT_X + 6;
        int rw = WIN_W - RIGHT_X - 12;
        List<PaintPresetEntry> presets = omniPresets();
        boolean hasScroll = presets.size() > PRESET_VISIBLE_ROWS;
        int innerW = hasScroll ? (rw - 10) : (rw - 2);
        int rowH = 28;
        for (int i = 0; i < PRESET_VISIBLE_ROWS; i++) {
            int idx = presetScroll + i;
            if (idx >= presets.size()) break;
            PaintPresetEntry entry = presets.get(idx);
            int y0 = 78 + i * rowH;
            int delX = rx + innerW - 16;
            int expX = rx + innerW - 33;
            if (hit(mx, my, delX, y0 + 7, 14, 14)) {
                HexieBridges.sync().sendFreePaintPresetDelete(entry.id());
                if (entry.id().equals(presetId)) presetId = "";
                return true;
            }
            if (hit(mx, my, expX, y0 + 7, 14, 14)) {
                exportPresetToFile(entry);
                return true;
            }
            if (hit(mx, my, rx + 1, y0, innerW - 36, rowH) && entry.omniConfig() != null) {
                loadConfigIntoWorkspace(entry.omniConfig().withPreset(entry.id(), entry.name()), true);
                setStatus(tr("gui.hexie.free_paint.preset_loaded", entry.name()));
                return true;
            }
        }
        if (hit(mx, my, rx + 120, 256, 64, 18)) { commitSavePreset(); return true; }
        if (hit(mx, my, rx, 280, rw, 18)) {
            if (sharePopup != null) sharePopup.close();
            sharePopup = new CrhOmniSharePopup(width, height,
                    presetNameBox != null ? presetNameBox.getValue().trim() : "",
                    this::buildShareOmniData,
                    this::applyImportedOmniData,
                    () -> { if (sharePopup != null) { sharePopup.close(); sharePopup = null; } });
            return true;
        }

        int fy = WIN_H - FOOTER_H;
        if (hit(mx, my, WIN_W - 152, fy + 4, 68, 18)) { onClose(); return true; }
        if (hit(mx, my, WIN_W - 78, fy + 4, 70, 18)) { commitApplyAndClose(); return true; }

        return false;
    }

    private void exportPresetToFile(PaintPresetEntry entry) {
        if (entry == null || entry.omniConfig() == null) return;
        try {
            FreePaintOmniConfig oc = entry.omniConfig();
            int sz = oc.resolution().size();
            EnumMap<PaintFace, int[]> map = new EnumMap<>(PaintFace.class);
            for (PaintFace f : PaintFace.values()) {
                map.put(f, loadPixelsOrDefault(oc.effectiveHash(f), sz, f));
            }
            var data = new CrhPanelBinaryCodec.OmniData(
                    CrhPanelType.OMNI_BLOCK, oc.resolution(), oc.sizeX(), oc.sizeY(), oc.sizeZ(),
                    oc.offsetX(), oc.offsetY(), oc.offsetZ(), oc.uvMode(), oc.faceMode(),
                    oc.noCollision(), oc.edgeColorRgb(), map,
                    entry.name(), entry.authorName(), entry.updatedAtEpochMs(), "1.21.1");
            var out = CrhPanelStorage.saveOmniToLibrary(data, entry.name());
            setStatus(tr("gui.hexie.free_paint_roof.share_exported", out.file().getFileName().toString(), out.byteSize()));
        } catch (Exception e) {
            setStatus(e.getMessage());
        }
    }

    private void beginViewportCtrlDrag(int mode, @Nullable PaintFace clickedFace) {
        viewportCtrlDragMode = mode;
        viewportCtrlAccumH = 0.0;
        viewportCtrlAccumV = 0.0;
        viewportCtrlLockedAxis = -1;
        metricsOffsetTab = (mode == 1);

        if (mode == 2 && clickedFace != null) {
            switch (clickedFace) {
                case RIGHT -> { viewportCtrlLockedAxis = 0; viewportCtrlNormX = 1f; viewportCtrlNormY = 0f; viewportCtrlNormZ = 0f; }
                case LEFT  -> { viewportCtrlLockedAxis = 0; viewportCtrlNormX = -1f; viewportCtrlNormY = 0f; viewportCtrlNormZ = 0f; }
                case TOP   -> { viewportCtrlLockedAxis = 1; viewportCtrlNormX = 0f; viewportCtrlNormY = 1f; viewportCtrlNormZ = 0f; }
                case BOTTOM -> { viewportCtrlLockedAxis = 1; viewportCtrlNormX = 0f; viewportCtrlNormY = -1f; viewportCtrlNormZ = 0f; }
                case FRONT -> { viewportCtrlLockedAxis = 2; viewportCtrlNormX = 0f; viewportCtrlNormY = 0f; viewportCtrlNormZ = 1f; }
                case BACK  -> { viewportCtrlLockedAxis = 2; viewportCtrlNormX = 0f; viewportCtrlNormY = 0f; viewportCtrlNormZ = -1f; }
            }
        }

        float[][] dirs = {
                viewport3D.projectAxisScreenDir(1f, 0f, 0f),
                viewport3D.projectAxisScreenDir(0f, 1f, 0f),
                viewport3D.projectAxisScreenDir(0f, 0f, 1f)
        };
        int hAxis = 0;
        float bestH = -1f;
        for (int a = 0; a < 3; a++) {
            float ax = Math.abs(dirs[a][0]);
            if (ax > bestH) { bestH = ax; hAxis = a; }
        }
        int vAxis = 1;
        float bestV = -1f;
        for (int a = 0; a < 3; a++) {
            if (a == hAxis) continue;
            float ay = Math.abs(dirs[a][1]);
            if (ay > bestV) { bestV = ay; vAxis = a; }
        }
        viewportCtrlHorizAxis = hAxis;
        viewportCtrlHorizSign = dirs[hAxis][0] >= 0f ? 1 : -1;
        viewportCtrlVertAxis = vAxis;
        viewportCtrlVertSign = dirs[vAxis][1] >= 0f ? 1 : -1;
    }

    private void handleViewportCtrlDrag(double dx, double dy) {
        if (viewportCtrlDragMode == 2 && viewportCtrlLockedAxis >= 0) {
            float[] dir = viewport3D.projectAxisScreenDir(viewportCtrlNormX, viewportCtrlNormY, viewportCtrlNormZ);
            double proj = (dx * dir[0] + dy * dir[1]) / uiScale;
            viewportCtrlAccumH += proj;
            int tenths = (int) (viewportCtrlAccumH / VIEWPORT_FINE_PX_PER_TENTH);
            if (tenths != 0) {
                stepSizeAxis(viewportCtrlLockedAxis, tenths * 0.1f);
                viewportCtrlAccumH -= tenths * VIEWPORT_FINE_PX_PER_TENTH;
            }
            return;
        }
        viewportCtrlAccumH += (dx / uiScale) * viewportCtrlHorizSign;
        viewportCtrlAccumV += (dy / uiScale) * viewportCtrlVertSign;
        int tenthsH = (int) (viewportCtrlAccumH / VIEWPORT_FINE_PX_PER_TENTH);
        int tenthsV = (int) (viewportCtrlAccumV / VIEWPORT_FINE_PX_PER_TENTH);
        if (tenthsH != 0) {
            if (viewportCtrlDragMode == 1) stepOffsetAxis(viewportCtrlHorizAxis, tenthsH * 0.1f);
            else stepSizeAxis(viewportCtrlHorizAxis, tenthsH * 0.1f);
            viewportCtrlAccumH -= tenthsH * VIEWPORT_FINE_PX_PER_TENTH;
        }
        if (tenthsV != 0) {
            if (viewportCtrlDragMode == 1) stepOffsetAxis(viewportCtrlVertAxis, tenthsV * 0.1f);
            else stepSizeAxis(viewportCtrlVertAxis, tenthsV * 0.1f);
            viewportCtrlAccumV -= tenthsV * VIEWPORT_FINE_PX_PER_TENTH;
        }
    }

    private void stepSizeAxis(int axis, float delta) {
        if (axis == 0) setSizeAxis(0, sizeX + delta);
        else if (axis == 1) setSizeAxis(1, sizeY + delta);
        else setSizeAxis(2, sizeZ + delta);
    }

    private void stepOffsetAxis(int axis, float delta) {
        if (axis == 0) setOffsetAxis(0, offsetX + delta);
        else if (axis == 1) setOffsetAxis(1, offsetY + delta);
        else setOffsetAxis(2, offsetZ + delta);
    }

    private String buildCtrlFineHud() {
        String[] axisNames = {"X", "Y", "Z"};
        if (viewportCtrlDragMode == 1) {
            return tr("gui.hexie.free_paint_omni.ctrl_pos_hud",
                    formatSigned(offsetX), formatSigned(offsetY), formatSigned(offsetZ));
        }
        if (viewportCtrlDragMode == 2) {
            if (viewportCtrlLockedAxis >= 0) {
                return tr("gui.hexie.free_paint_omni.ctrl_size_axis_hud",
                        axisNames[viewportCtrlLockedAxis], fmt(sizeX), fmt(sizeY), fmt(sizeZ));
            }
            return tr("gui.hexie.free_paint_omni.ctrl_size_hud", fmt(sizeX), fmt(sizeY), fmt(sizeZ));
        }
        return metricsOffsetTab
                ? tr("gui.hexie.free_paint_omni.ctrl_pos_hud",
                        formatSigned(offsetX), formatSigned(offsetY), formatSigned(offsetZ))
                : tr("gui.hexie.free_paint_omni.ctrl_size_hud", fmt(sizeX), fmt(sizeY), fmt(sizeZ));
    }

    @Override
    public boolean mouseDragged(double screenMx, double screenMy, int button, double dx, double dy) {
        if (genieEffect.isAnimating() || entranceAnimator.isActive()) return true;
        if (sharePopup != null) return true;
        if (cropOverlay != null) return cropOverlay.mouseDragged(screenMx, screenMy, button);
        if (colorPicker != null) return colorPicker.mouseDragged(screenMx, screenMy);
        if (draggingAxisSlider >= 0) {
            if (hasControlDown()) {
                if (!sliderFineMode) {
                    sliderFineMode = true;
                    sliderFineAccum = 0.0;
                }
                sliderFineAccum += (dx / uiScale);
                int tenths = (int) (sliderFineAccum / SLIDER_FINE_PX_PER_TENTH);
                if (tenths != 0) {
                    stepAxis(draggingAxisSlider, tenths * 0.1f);
                    sliderFineAccum -= tenths * SLIDER_FINE_PX_PER_TENTH;
                }
            } else {
                sliderFineMode = false;
                sliderFineAccum = 0.0;
                applyAxisFromSliderX(draggingAxisSlider, toLocalX(screenMx));
            }
            return true;
        }
        if (viewportCtrlDragMode != 0) {
            handleViewportCtrlDrag(dx, dy);
            return true;
        }

        if (!view2DMode) {
            if (orbiting3D) { viewport3D.orbit(dx / uiScale, dy / uiScale); return true; }
            if (panning3D) { viewport3D.pan(dx / uiScale, dy / uiScale); return true; }
            if (paintingStroke && button == 0) {
                var h = viewport3D.pick(screenMx, screenMy, livePreviewConfig());
                if (h != null) {
                    if (tool == Tool.LINE || tool == Tool.RECT) {
                        if (h.face() == strokeFace && (h.px() != shapeHoverX || h.py() != shapeHoverY)) {
                            shapeHoverX = h.px();
                            shapeHoverY = h.py();
                            if (tool == Tool.LINE) applyLinePreview(strokeFace, shapeStartX, shapeStartY, h.px(), h.py());
                            else applyRectPreview(strokeFace, shapeStartX, shapeStartY, h.px(), h.py());
                        }
                    } else if (h.face() == strokeFace) {
                        paintInterpolatedStroke(h.face(), lastPaintX, lastPaintY, h.px(), h.py());
                        lastPaintX = h.px();
                        lastPaintY = h.py();
                    } else {
                        pushUndoSnapshot(h.face());
                        strokeFace = h.face();
                        lastPaintX = h.px();
                        lastPaintY = h.py();
                        applyToolAt(h.face(), h.px(), h.py());
                    }
                }
                return true;
            }
        } else if (paintingStroke && button == 0) {
            int[] p2 = pick2DPixel(toLocalX(screenMx), toLocalY(screenMy));
            if (p2 != null && strokeFace != null) {
                if (tool == Tool.LINE) {
                    if (p2[0] != shapeHoverX || p2[1] != shapeHoverY) {
                        shapeHoverX = p2[0]; shapeHoverY = p2[1];
                        applyLinePreview(strokeFace, shapeStartX, shapeStartY, p2[0], p2[1]);
                    }
                } else if (tool == Tool.RECT) {
                    if (p2[0] != shapeHoverX || p2[1] != shapeHoverY) {
                        shapeHoverX = p2[0]; shapeHoverY = p2[1];
                        applyRectPreview(strokeFace, shapeStartX, shapeStartY, p2[0], p2[1]);
                    }
                } else {
                    paintInterpolatedStroke(strokeFace, lastPaintX, lastPaintY, p2[0], p2[1]);
                    lastPaintX = p2[0]; lastPaintY = p2[1];
                }
            }
            return true;
        }
        return super.mouseDragged(toLocalX(screenMx), toLocalY(screenMy), button, dx / uiScale, dy / uiScale);
    }

    @Override
    public boolean mouseReleased(double screenMx, double screenMy, int button) {
        if (genieEffect.isAnimating()) return true;
        if (sharePopup != null) return true;
        if (cropOverlay != null) return cropOverlay.mouseReleased();
        if (colorPicker != null) return colorPicker.mouseReleased();
        paintingStroke = false;
        orbiting3D = false;
        panning3D = false;
        draggingAxisSlider = -1;
        sliderFineMode = false;
        sliderFineAccum = 0.0;
        viewportCtrlDragMode = 0;
        viewportCtrlLockedAxis = -1;
        viewportCtrlAccumH = 0.0;
        viewportCtrlAccumV = 0.0;
        strokeFace = null;
        shapeBaseSnapshot = null;
        return super.mouseReleased(toLocalX(screenMx), toLocalY(screenMy), button);
    }

    @Override
    public boolean mouseScrolled(double screenMx, double screenMy, double scrollX, double scrollY) {
        if (genieEffect.isAnimating() || entranceAnimator.isActive()) return true;
        if (sharePopup != null) return sharePopup.mouseScrolled(screenMx, screenMy, scrollY);
        if (cropOverlay != null) return cropOverlay.mouseScrolled(scrollY);
        if (texturePicker != null) return texturePicker.mouseScrolled(scrollY);

        double mx = toLocalX(screenMx);
        double my = toLocalY(screenMy);
        if (!view2DMode && hit(mx, my, VIEW_X, VIEW_Y, VIEW_W, VIEW_H)) {
            viewport3D.zoom(scrollY);
            return true;
        }
        int rx = RIGHT_X + 6, rw = WIN_W - RIGHT_X - 12;
        if (hit(mx, my, rx, 76, rw, 172)) {
            int maxScroll = Math.max(0, omniPresets().size() - PRESET_VISIBLE_ROWS);
            presetScroll = Math.clamp(presetScroll + (scrollY < 0 ? 1 : -1), 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mx, my, scrollX, scrollY);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (genieEffect.isAnimating()) return true;
        if (texturePicker != null) return texturePicker.charTyped(codePoint);
        if (hasModalPopup()) return true;
        return super.charTyped(codePoint, modifiers);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 256) {
            if (hasModalPopup()) { closePopups(); return true; }
            onClose();
            return true;
        }
        if (genieEffect.isAnimating()) return true;
        if (cropOverlay != null) return cropOverlay.keyPressed(keyCode);
        if (texturePicker != null) return texturePicker.keyPressed(keyCode);
        if (colorPicker != null) return true;
        if (hasModalPopup()) return true;

        if (hasControlDown()) {
            if (keyCode == 90) { undo(); return true; }
            if (keyCode == 89) { redo(); return true; }
        }
        if (presetNameBox == null || !presetNameBox.isFocused()) {
            if (keyCode >= 49 && keyCode <= 54) {
                PaintFace f = PaintFace.values()[keyCode - 49];
                activeFace = f;
                if (!view2DMode) viewport3D.snapToFace(f);
                return true;
            }
            if (keyCode == 82) { viewport3D.snapIsoReset(); return true; }
            if (keyCode == 71) { showGrid = !showGrid; return true; }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private int[] pick2DPixel(double lx, double ly) {
        FreePaintOmniConfig cfg = livePreviewConfig();
        int effW = FreePaintOmniGeometry.effectivePixelWidth(activeFace, cfg);
        int effH = FreePaintOmniGeometry.effectivePixelHeight(activeFace, cfg);
        int cell = Math.max(4, Math.min((VIEW_W - 12) / effW, (VIEW_H - 18) / effH));
        int cw = effW * cell, ch = effH * cell;
        int cx = VIEW_X + (VIEW_W - cw) / 2;
        int cy = VIEW_Y + (VIEW_H - ch) / 2;
        if (lx < cx || lx >= cx + cw || ly < cy || ly >= cy + ch) return null;
        return new int[]{
                Mth.clamp((int) ((lx - cx) / cell), 0, effW - 1),
                Mth.clamp((int) ((ly - cy) / cell), 0, effH - 1)
        };
    }

    private String uvModeLabel() {
        return uvMode == OmniUvMode.STRETCH_FIT
                ? tr("gui.hexie.free_paint_omni.uv_stretch")
                : tr("gui.hexie.free_paint_omni.uv_pixel_lock");
    }

    private String faceModeLabel() {
        return switch (faceMode) {
            case INDEPENDENT_6 -> tr("gui.hexie.free_paint_omni.face_independent");
            case ALL_SAME -> tr("gui.hexie.free_paint_omni.face_all_same");
            case TOP_BOTTOM_SIDES -> tr("gui.hexie.free_paint_omni.face_top_bot_sides");
        };
    }

    private static String faceShortLabel(PaintFace f) {
        return switch (f) {
            case FRONT -> tr("gui.hexie.free_paint.front");
            case BACK -> tr("gui.hexie.free_paint.back");
            case TOP -> tr("gui.hexie.free_paint.face_top");
            case BOTTOM -> tr("gui.hexie.free_paint.face_bottom");
            case LEFT -> tr("gui.hexie.free_paint.face_left");
            case RIGHT -> tr("gui.hexie.free_paint.face_right");
        };
    }

    private static String fmt(float v) {
        return PaintLimits.formatTenth(v);
    }

    private static String formatSigned(float v) {
        return PaintLimits.formatSignedTenth(v);
    }

    private static boolean hit(double mx, double my, int bx, int by, int bw, int bh) {
        return mx >= bx && mx < bx + bw && my >= by && my < by + bh;
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
