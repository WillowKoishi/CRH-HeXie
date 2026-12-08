package willow.train.hexie.custom.paint;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.PaintTypes.CrhPanelType;
import willow.train.hexie.custom.paint.PaintTypes.OmniFaceMode;
import willow.train.hexie.custom.paint.PaintTypes.OmniUvMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;

/**
 * Pure-Java 17 stateful canvas session for the 6-face Free Paint Omni Block Studio (随心涂·万象方块).
 *
 * <p>Zero Minecraft/Swing/OpenGL/JOML dependency; mirrors {@link FreePaintCanvasSession} with
 * arbitrary 3-axis size ({@code 1..32} sixteenths, 0.1 fine steps), 3-axis offset ({@code -16..+16}
 * sixteenths, 0.1 fine steps), {@link OmniUvMode}, {@link OmniFaceMode}, {@code noCollision},
 * shape presets, alignment shortcuts, 48-step undo/redo, and {@code .crhpanel} / {@code CRHP1:} I/O.</p>
 */
public final class FreePaintOmniCanvasSession {
    public enum Tool {
        BRUSH("gui.hexie.free_paint.tool_brush"),
        ERASER("gui.hexie.free_paint.tool_eraser"),
        FILL("gui.hexie.free_paint.tool_fill"),
        LINE("gui.hexie.free_paint.tool_line"),
        RECT("gui.hexie.free_paint.tool_rect"),
        EYEDROPPER("gui.hexie.free_paint.tool_pick");

        private final String langKey;

        Tool(String langKey) { this.langKey = langKey; }
        public String langKey() { return langKey; }
    }

    public record ExportedOmni(OmniConfig config, Map<String, byte[]> dirtyPngBlobs) {
        public ExportedOmni {
            config = config != null ? config : OmniConfig.DEFAULT;
            dirtyPngBlobs = dirtyPngBlobs == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(dirtyPngBlobs));
        }
    }

    public record Canvas2DRect(int x, int y, int width, int height, int cellSize, int resSize) {}

    public record StatusHint(String langKey, String arg) {}

    private record UndoEntry(
            PaintFace activeFace,
            OmniFaceMode faceMode,
            Map<PaintFace, int[]> changedBuffers,
            Set<PaintFace> customizedSnapshot
    ) {}

    public static final int MAX_UNDO = 48;
    public static final int MIN_BRUSH_SIZE = 1;
    public static final int MAX_BRUSH_SIZE = 4;
    public static final int MAX_RECENT_COLORS = 12;
    public static final int DEFAULT_COLOR_RGB = 0x1E5631;
    public static final String DEFAULT_MOD_VERSION = "1.1.4";

    private static final PaintFace[] ALL_FACES = PaintFace.values();
    private static final PaintFace[] HORIZONTAL_FACES = {
            PaintFace.FRONT, PaintFace.BACK, PaintFace.LEFT, PaintFace.RIGHT
    };

    private PaintResolution resolution = PaintResolution.RES_16;
    private float sizeX = OmniConfig.DEFAULT_SIZE;
    private float sizeY = OmniConfig.DEFAULT_SIZE;
    private float sizeZ = OmniConfig.DEFAULT_SIZE;
    private float offsetX = OmniConfig.DEFAULT_OFFSET;
    private float offsetY = OmniConfig.DEFAULT_OFFSET;
    private float offsetZ = OmniConfig.DEFAULT_OFFSET;
    private OmniUvMode uvMode = OmniUvMode.PIXEL_LOCK;
    private OmniFaceMode faceMode = OmniFaceMode.INDEPENDENT_6;
    private boolean noCollision = false;
    private int edgeColorRgb = OmniConfig.DEFAULT_EDGE_COLOR;
    private String presetId = "";
    private String presetName = "";

    private final Map<PaintFace, int[]> facePixels = new EnumMap<>(PaintFace.class);
    private final Set<PaintFace> customizedFaces = EnumSet.noneOf(PaintFace.class);
    private final Set<PaintFace> dirtyFaces = EnumSet.allOf(PaintFace.class);

    private PaintFace activeFace = PaintFace.FRONT;
    private Tool tool = Tool.BRUSH;
    private int currentColorRgb = DEFAULT_COLOR_RGB;
    private int brushSize = 1;
    private boolean mirrorH = false;
    private boolean mirrorV = false;
    private boolean view2DMode = false;
    private boolean showGrid = true;

    private final Deque<Integer> recentColors = new ArrayDeque<>();
    private final Deque<UndoEntry> undoStack = new ArrayDeque<>();
    private final Deque<UndoEntry> redoStack = new ArrayDeque<>();

    private boolean strokeActive = false;
    private boolean externalUndoArmed = false;
    private PaintFace strokeFace = null;
    private int lastPaintX = -1;
    private int lastPaintY = -1;
    private int shapeStartX = -1;
    private int shapeStartY = -1;
    private int shapeHoverX = -1;
    private int shapeHoverY = -1;
    private int[] shapeBaseSnapshot = null;

    private long revision = 1L;
    private StatusHint pendingStatus = null;

    public FreePaintOmniCanvasSession() {
        this(OmniConfig.DEFAULT, null);
    }

    public FreePaintOmniCanvasSession(OmniConfig initialConfig, Function<String, byte[]> blobLookup) {
        loadConfig(initialConfig != null ? initialConfig : OmniConfig.DEFAULT, blobLookup);
    }

    public static int swatchCount() { return FreePaintCanvasSession.swatchCount(); }
    public static int swatchRgb(int index) { return FreePaintCanvasSession.swatchRgb(index); }
    public static int[] railwaySwatches() { return FreePaintCanvasSession.railwaySwatches(); }

    public void loadConfig(OmniConfig cfg, Function<String, byte[]> blobLookup) {
        OmniConfig safe = cfg != null ? cfg : OmniConfig.DEFAULT;
        this.resolution = safe.resolution();
        this.sizeX = safe.sizeX();
        this.sizeY = safe.sizeY();
        this.sizeZ = safe.sizeZ();
        this.offsetX = safe.offsetX();
        this.offsetY = safe.offsetY();
        this.offsetZ = safe.offsetZ();
        this.uvMode = safe.uvMode();
        this.faceMode = safe.faceMode();
        this.noCollision = safe.noCollision();
        this.edgeColorRgb = safe.edgeColorRgb();
        this.presetId = safe.presetId();
        this.presetName = safe.presetName();

        int sz = this.resolution.size();
        customizedFaces.clear();
        for (PaintFace f : ALL_FACES) {
            int[] decoded = decodeCachedPixels(safe.rawHash(f), sz, blobLookup);
            if (decoded != null) {
                facePixels.put(f, decoded);
                customizedFaces.add(f);
            } else {
                facePixels.put(f, OmniConfig.generateDefaultPixels(f, sz));
            }
        }
        endStroke();
        undoStack.clear();
        redoStack.clear();
        markAllFacesDirty();
    }

    public boolean loadPreset(PaintPresetEntry preset, Function<String, byte[]> blobLookup) {
        if (preset == null || !preset.isOmni() || preset.omniConfig() == null) {
            return false;
        }
        loadConfig(preset.omniConfig().withPreset(preset.id(), preset.name()), blobLookup);
        setStatus("gui.hexie.free_paint.preset_loaded", preset.name());
        return true;
    }

    // ---- Getters & Mutators ----

    public PaintResolution resolution() { return resolution; }
    public int resolutionSize() { return resolution.size(); }
    public float sizeX() { return sizeX; }
    public float sizeY() { return sizeY; }
    public float sizeZ() { return sizeZ; }
    public float offsetX() { return offsetX; }
    public float offsetY() { return offsetY; }
    public float offsetZ() { return offsetZ; }
    public OmniUvMode uvMode() { return uvMode; }
    public OmniFaceMode faceMode() { return faceMode; }
    public boolean isNoCollision() { return noCollision; }
    public int edgeColorRgb() { return edgeColorRgb; }
    public String presetId() { return presetId; }
    public String presetName() { return presetName; }
    public PaintFace activeFace() { return activeFace; }
    public Tool tool() { return tool; }
    public int currentColorRgb() { return currentColorRgb; }
    public int currentColorArgb() { return 0xFF000000 | currentColorRgb; }
    public int brushSize() { return brushSize; }
    public boolean mirrorH() { return mirrorH; }
    public boolean mirrorV() { return mirrorV; }
    public boolean isView2DMode() { return view2DMode; }
    public boolean isShowGrid() { return showGrid; }
    public boolean isStrokeActive() { return strokeActive; }
    public PaintFace strokeFace() { return strokeFace; }
    public long revision() { return revision; }

    public PaintFace storageFace(PaintFace face) {
        return faceMode.storageFace(face != null ? face : PaintFace.FRONT);
    }

    public boolean isFaceCustomized(PaintFace face) {
        return face != null && customizedFaces.contains(face);
    }

    public Set<PaintFace> customizedFaces() {
        return Collections.unmodifiableSet(EnumSet.copyOf(customizedFaces));
    }

    public void setActiveFace(PaintFace face) {
        if (face != null) this.activeFace = face;
    }

    public void setTool(Tool tool) {
        if (tool != null && tool != this.tool) {
            endStroke();
            this.tool = tool;
        }
    }

    public void setCurrentColorRgb(int rgb) {
        this.currentColorRgb = rgb & 0xFFFFFF;
        recordRecentColor(this.currentColorRgb);
    }

    public void setCurrentColorArgb(int argb) { setCurrentColorRgb(argb & 0xFFFFFF); }

    public void selectSwatch(int index) {
        if (index < 0 || index >= swatchCount()) return;
        this.currentColorRgb = swatchRgb(index);
        recordRecentColor(this.currentColorRgb);
        if (this.tool == Tool.ERASER) {
            endStroke();
            this.tool = Tool.BRUSH;
        }
    }

    public List<Integer> recentColors() { return List.copyOf(recentColors); }
    public void setBrushSize(int size) { this.brushSize = clamp(size, MIN_BRUSH_SIZE, MAX_BRUSH_SIZE); }
    public void setMirrorH(boolean mirrorH) { this.mirrorH = mirrorH; }
    public void toggleMirrorH() { this.mirrorH = !this.mirrorH; }
    public void setMirrorV(boolean mirrorV) { this.mirrorV = mirrorV; }
    public void toggleMirrorV() { this.mirrorV = !this.mirrorV; }
    public void setView2DMode(boolean view2DMode) { this.view2DMode = view2DMode; }
    public void toggleView2DMode() { this.view2DMode = !this.view2DMode; }
    public void setShowGrid(boolean showGrid) { this.showGrid = showGrid; }
    public void toggleShowGrid() { this.showGrid = !this.showGrid; }
    public void setPresetId(String presetId) { this.presetId = presetId != null ? presetId.trim() : ""; }
    public void setPresetName(String presetName) { this.presetName = PaintLimits.sanitizePresetName(presetName); }

    public void setSizeX(float v) {
        float c = OmniConfig.clampSize(v);
        if (Float.compare(c, this.sizeX) != 0) { this.sizeX = c; revision++; }
    }
    public void setSizeY(float v) {
        float c = OmniConfig.clampSize(v);
        if (Float.compare(c, this.sizeY) != 0) { this.sizeY = c; revision++; }
    }
    public void setSizeZ(float v) {
        float c = OmniConfig.clampSize(v);
        if (Float.compare(c, this.sizeZ) != 0) { this.sizeZ = c; revision++; }
    }
    public void stepSizeX(float d) { setSizeX(this.sizeX + d); }
    public void stepSizeY(float d) { setSizeY(this.sizeY + d); }
    public void stepSizeZ(float d) { setSizeZ(this.sizeZ + d); }

    public void setOffsetX(float v) {
        float c = OmniConfig.clampOffset(v);
        if (Float.compare(c, this.offsetX) != 0) { this.offsetX = c; revision++; }
    }
    public void setOffsetY(float v) {
        float c = OmniConfig.clampOffset(v);
        if (Float.compare(c, this.offsetY) != 0) { this.offsetY = c; revision++; }
    }
    public void setOffsetZ(float v) {
        float c = OmniConfig.clampOffset(v);
        if (Float.compare(c, this.offsetZ) != 0) { this.offsetZ = c; revision++; }
    }
    public void stepOffsetX(float d) { setOffsetX(this.offsetX + d); }
    public void stepOffsetY(float d) { setOffsetY(this.offsetY + d); }
    public void stepOffsetZ(float d) { setOffsetZ(this.offsetZ + d); }

    public void applyPresetCube() {
        this.sizeX = 16f; this.sizeY = 16f; this.sizeZ = 16f; revision++;
    }
    public void applyPresetPillar() {
        this.sizeX = 4f; this.sizeY = 16f; this.sizeZ = 4f; revision++;
    }
    public void applyPresetBox() {
        this.sizeX = 8f; this.sizeY = 8f; this.sizeZ = 8f; revision++;
    }
    public void alignCenter() {
        this.offsetX = 0f; this.offsetY = 0f; this.offsetZ = 0f; revision++;
    }
    public void alignBottom() {
        this.offsetY = OmniConfig.clampOffset((this.sizeY - 16.0f) * 0.5f); revision++;
    }
    public void alignBack() {
        this.offsetZ = OmniConfig.clampOffset((this.sizeZ - 16.0f) * 0.5f); revision++;
    }

    public void setUvMode(OmniUvMode mode) {
        if (mode != null && mode != this.uvMode) { this.uvMode = mode; revision++; }
    }
    public OmniUvMode cycleUvMode() { setUvMode(this.uvMode.next()); return this.uvMode; }

    public void setFaceMode(OmniFaceMode mode) {
        if (mode != null && mode != this.faceMode) {
            endStroke();
            this.faceMode = mode;
            markAllFacesDirty();
        }
    }
    public OmniFaceMode cycleFaceMode() { setFaceMode(this.faceMode.next()); return this.faceMode; }

    public void setNoCollision(boolean noCollision) {
        if (this.noCollision != noCollision) { this.noCollision = noCollision; revision++; }
    }
    public void toggleNoCollision() { setNoCollision(!this.noCollision); }

    public StatusHint peekStatus() { return pendingStatus; }
    public StatusHint consumeStatus() { StatusHint out = pendingStatus; pendingStatus = null; return out; }

    public OmniConfig livePreviewConfig() {
        return new OmniConfig(
                "", "", "", "", "", "",
                resolution, sizeX, sizeY, sizeZ, offsetX, offsetY, offsetZ,
                uvMode, faceMode, noCollision, edgeColorRgb, presetId, presetName);
    }

    // ---- Pixels & Dirty Tracking ----

    public int[] rawFacePixels(PaintFace face) {
        PaintFace f = face != null ? face : PaintFace.FRONT;
        return facePixels.get(f).clone();
    }

    public int[] displayPixelsFor(PaintFace face) {
        PaintFace slot = storageFace(face);
        return facePixels.get(slot).clone();
    }

    public Set<PaintFace> peekDirtyFaces() {
        return dirtyFaces.isEmpty() ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(dirtyFaces));
    }

    public Set<PaintFace> consumeDirtyFaces() {
        if (dirtyFaces.isEmpty()) return Set.of();
        Set<PaintFace> out = EnumSet.copyOf(dirtyFaces);
        dirtyFaces.clear();
        return out;
    }

    public void markAllFacesDirty() {
        dirtyFaces.addAll(Arrays.asList(ALL_FACES));
        revision++;
    }

    // ---- 2D Canvas Layout & Hit-Test ----

    public Canvas2DRect compute2DCanvasRect(int viewX, int viewY, int viewW, int viewH) {
        return compute2DCanvasRect(viewX, viewY, viewW, viewH, 12, 22, 14);
    }

    public Canvas2DRect compute2DCanvasRect(int viewX, int viewY, int viewW, int viewH,
                                            int padW, int padH, int bottomReserved) {
        int sz = resolution.size();
        int cell = Math.max(4, Math.min((viewW - padW) / sz, (viewH - padH) / sz));
        int cw = sz * cell;
        int ch = sz * cell;
        int cx = viewX + (viewW - cw) / 2;
        int cy = viewY + (viewH - bottomReserved - ch) / 2;
        return new Canvas2DRect(cx, cy, cw, ch, cell, sz);
    }

    public int[] pick2DPixel(double localX, double localY, Canvas2DRect rect) {
        if (rect == null || !Double.isFinite(localX) || !Double.isFinite(localY)
                || rect.cellSize() <= 0 || rect.width() <= 0 || rect.height() <= 0 || rect.resSize() <= 0) {
            return null;
        }
        if (!(localX >= rect.x() && localX < rect.x() + rect.width()
                && localY >= rect.y() && localY < rect.y() + rect.height())) {
            return null;
        }
        int px = clamp((int) ((localX - rect.x()) / rect.cellSize()), 0, rect.resSize() - 1);
        int py = clamp((int) ((localY - rect.y()) / rect.cellSize()), 0, rect.resSize() - 1);
        return new int[]{px, py};
    }

    // ---- Undo / Redo ----

    public boolean canUndo() { return !undoStack.isEmpty(); }
    public boolean canRedo() { return !redoStack.isEmpty(); }
    public int undoCount() { return undoStack.size(); }
    public int redoCount() { return redoStack.size(); }

    public boolean undo() {
        if (undoStack.isEmpty()) return false;
        endStroke();
        UndoEntry entry = undoStack.pop();
        Map<PaintFace, int[]> redoBufs = new EnumMap<>(PaintFace.class);
        for (PaintFace f : entry.changedBuffers().keySet()) {
            redoBufs.put(f, facePixels.get(f).clone());
        }
        redoStack.push(new UndoEntry(activeFace, faceMode, redoBufs, copyCustomized()));
        for (Map.Entry<PaintFace, int[]> e : entry.changedBuffers().entrySet()) {
            facePixels.put(e.getKey(), e.getValue().clone());
        }
        customizedFaces.clear();
        customizedFaces.addAll(entry.customizedSnapshot());
        faceMode = entry.faceMode();
        activeFace = entry.activeFace();
        markAllFacesDirty();
        return true;
    }

    public boolean redo() {
        if (redoStack.isEmpty()) return false;
        endStroke();
        UndoEntry entry = redoStack.pop();
        Map<PaintFace, int[]> undoBufs = new EnumMap<>(PaintFace.class);
        for (PaintFace f : entry.changedBuffers().keySet()) {
            undoBufs.put(f, facePixels.get(f).clone());
        }
        undoStack.push(new UndoEntry(activeFace, faceMode, undoBufs, copyCustomized()));
        for (Map.Entry<PaintFace, int[]> e : entry.changedBuffers().entrySet()) {
            facePixels.put(e.getKey(), e.getValue().clone());
        }
        customizedFaces.clear();
        customizedFaces.addAll(entry.customizedSnapshot());
        faceMode = entry.faceMode();
        activeFace = entry.activeFace();
        markAllFacesDirty();
        return true;
    }

    // ---- Interactive 2D / 3D Strokes ----

    public boolean beginStroke(PaintFace face, int px, int py) {
        endStroke();
        if (face == null) return false;
        int sz = resolution.size();
        if (px < 0 || py < 0 || px >= sz || py >= sz) return false;

        if (tool == Tool.EYEDROPPER) {
            activeFace = face;
            pickColor(face, px, py, true);
            endStroke();
            return true;
        }
        if (tool == Tool.FILL) {
            return floodFill(face, px, py);
        }
        pushSingleFaceUndo(face);
        PaintFace slot = storageFace(face);
        strokeFace = face;
        lastPaintX = px;
        lastPaintY = py;
        externalUndoArmed = false;

        if (tool == Tool.LINE || tool == Tool.RECT) {
            shapeBaseSnapshot = facePixels.get(slot).clone();
            shapeStartX = px;
            shapeStartY = py;
            shapeHoverX = px;
            shapeHoverY = py;
            strokeActive = true;
            if (tool == Tool.LINE) applyLinePreview(face, px, py, px, py);
            else applyRectPreview(face, px, py, px, py);
        } else {
            strokeActive = (tool == Tool.BRUSH || tool == Tool.ERASER);
            applyDabNoUndo(face, px, py, tool == Tool.ERASER ? 0x00000000 : currentColorArgb());
        }
        return true;
    }

    public boolean continueStroke(PaintFace face, int px, int py) {
        if (!strokeActive || face == null) return false;
        int sz = resolution.size();
        if (px < 0 || py < 0 || px >= sz || py >= sz) return false;

        if (tool == Tool.LINE || tool == Tool.RECT) {
            if (face == strokeFace && (px != shapeHoverX || py != shapeHoverY)) {
                shapeHoverX = px;
                shapeHoverY = py;
                if (tool == Tool.LINE) applyLinePreview(strokeFace, shapeStartX, shapeStartY, px, py);
                else applyRectPreview(strokeFace, shapeStartX, shapeStartY, px, py);
                return true;
            }
            return false;
        }
        if (tool != Tool.BRUSH && tool != Tool.ERASER) return false;
        int argb = tool == Tool.ERASER ? 0x00000000 : currentColorArgb();
        if (face == strokeFace) {
            if (lastPaintX >= 0 && lastPaintY >= 0) {
                paintInterpolatedStrokeNoUndo(face, lastPaintX, lastPaintY, px, py, argb);
            } else {
                applyDabNoUndo(face, px, py, argb);
            }
            lastPaintX = px;
            lastPaintY = py;
            return true;
        }
        pushSingleFaceUndo(face);
        strokeFace = face;
        lastPaintX = px;
        lastPaintY = py;
        applyDabNoUndo(face, px, py, argb);
        return true;
    }

    public void endStroke() {
        strokeActive = false;
        externalUndoArmed = false;
        strokeFace = null;
        lastPaintX = -1;
        lastPaintY = -1;
        shapeStartX = -1;
        shapeStartY = -1;
        shapeHoverX = -1;
        shapeHoverY = -1;
        shapeBaseSnapshot = null;
    }

    public boolean floodFill(PaintFace face, int px, int py) {
        endStroke();
        if (face == null) return false;
        int sz = resolution.size();
        if (px < 0 || py < 0 || px >= sz || py >= sz) return false;
        int replacement = currentColorArgb();
        PaintFace slot = storageFace(face);
        int[] current = facePixels.get(slot);
        if (current[py * sz + px] == replacement) {
            activeFace = face;
            return false;
        }
        pushSingleFaceUndo(face);
        floodFillPixels(facePixels.get(slot), sz, px, py, replacement);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
        return true;
    }

    public boolean pickColor(PaintFace face, int px, int py, boolean switchToBrush) {
        if (face == null) return false;
        int sz = resolution.size();
        if (px < 0 || py < 0 || px >= sz || py >= sz) return false;
        int sampled = displayPixelsFor(face)[py * sz + px];
        if (((sampled >>> 24) & 0xFF) == 0) return false;
        this.currentColorRgb = sampled & 0xFFFFFF;
        recordRecentColor(this.currentColorRgb);
        if (switchToBrush && this.tool != Tool.BRUSH) {
            endStroke();
            this.tool = Tool.BRUSH;
        }
        return true;
    }

    // ---- Transforms, Reset, Wrap, Extract, Crop, Resolution ----

    public boolean flipHorizontal() {
        endStroke();
        pushSingleFaceUndo(activeFace);
        int sz = resolution.size();
        PaintFace slot = storageFace(activeFace);
        int[] src = facePixels.get(slot);
        int[] dst = new int[sz * sz];
        for (int y = 0; y < sz; y++) {
            for (int x = 0; x < sz; x++) {
                dst[y * sz + x] = src[y * sz + (sz - 1 - x)];
            }
        }
        facePixels.put(slot, dst);
        customizedFaces.add(slot);
        markAffectedFacesDirty(activeFace);
        return true;
    }

    public boolean flipVertical() {
        endStroke();
        pushSingleFaceUndo(activeFace);
        int sz = resolution.size();
        PaintFace slot = storageFace(activeFace);
        int[] src = facePixels.get(slot);
        int[] dst = new int[sz * sz];
        for (int y = 0; y < sz; y++) {
            for (int x = 0; x < sz; x++) {
                dst[y * sz + x] = src[(sz - 1 - y) * sz + x];
            }
        }
        facePixels.put(slot, dst);
        customizedFaces.add(slot);
        markAffectedFacesDirty(activeFace);
        return true;
    }

    public boolean rotate90CW() {
        endStroke();
        pushSingleFaceUndo(activeFace);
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
        return true;
    }

    public boolean clearFace() {
        endStroke();
        pushSingleFaceUndo(activeFace);
        int sz = resolution.size();
        PaintFace slot = storageFace(activeFace);
        facePixels.put(slot, new int[sz * sz]);
        customizedFaces.add(slot);
        markAffectedFacesDirty(activeFace);
        return true;
    }

    public boolean resetActiveFaceToDefault() {
        endStroke();
        pushSingleFaceUndo(activeFace);
        int sz = resolution.size();
        PaintFace slot = storageFace(activeFace);
        facePixels.put(slot, OmniConfig.generateDefaultPixels(slot, sz));
        customizedFaces.remove(slot);
        markAffectedFacesDirty(activeFace);
        return true;
    }

    /** Copies the active face texture onto all 6 faces (or switches to independent and clones). */
    public void copyActiveFaceToAll() {
        endStroke();
        Map<PaintFace, int[]> prev = new EnumMap<>(PaintFace.class);
        for (PaintFace f : ALL_FACES) prev.put(f, facePixels.get(f).clone());
        pushUndoEntry(new UndoEntry(activeFace, faceMode, prev, copyCustomized()));
        int[] src = displayPixelsFor(activeFace);
        for (PaintFace f : ALL_FACES) {
            facePixels.put(f, src.clone());
            customizedFaces.add(f);
        }
        markAllFacesDirty();
        setStatus("gui.hexie.free_paint.wrapped_sides", "");
    }

    public boolean applyExtractedTexture(int[] argbPixels) {
        return applyExtractedTexture(activeFace, argbPixels);
    }

    public boolean applyExtractedTexture(PaintFace targetFace, int[] argbPixels) {
        endStroke();
        if (targetFace == null || argbPixels == null) return false;
        int sz = resolution.size();
        if (argbPixels.length != sz * sz) return false;
        pushSingleFaceUndo(targetFace);
        PaintFace slot = storageFace(targetFace);
        facePixels.put(slot, argbPixels.clone());
        customizedFaces.add(slot);
        markAffectedFacesDirty(targetFace);
        setStatus("gui.hexie.free_paint.extracted_ok", "");
        return true;
    }

    public boolean applyImportedCrop(ImageCropResampler.CropResult crop) {
        return applyImportedCrop(activeFace, crop);
    }

    public boolean applyImportedCrop(PaintFace targetFace, ImageCropResampler.CropResult crop) {
        endStroke();
        if (targetFace == null || crop == null || crop.argbPixels() == null
                || crop.width() <= 0 || crop.height() <= 0
                || crop.argbPixels().length < (long) crop.width() * crop.height()) {
            return false;
        }
        pushSingleFaceUndo(targetFace);
        int sz = resolution.size();
        int maxW = Math.min(sz, crop.width());
        int maxH = Math.min(sz, crop.height());
        PaintFace slot = storageFace(targetFace);
        int[] dst = facePixels.get(slot).clone();
        int[] srcPixels = crop.argbPixels();
        for (int py = 0; py < maxH; py++) {
            for (int px = 0; px < maxW; px++) {
                int src = srcPixels[py * crop.width() + px];
                int idx = py * sz + px;
                dst[idx] = crop.compositeAlpha()
                        ? ImageCropResampler.compositeOverOpaqueArgb(dst[idx], src)
                        : src;
            }
        }
        facePixels.put(slot, dst);
        customizedFaces.add(slot);
        markAffectedFacesDirty(targetFace);
        setStatus("gui.hexie.free_paint.imported_ok", "");
        return true;
    }

    public void changeResolution(PaintResolution nextRes) {
        if (nextRes == null || nextRes == this.resolution) return;
        endStroke();
        int oldSize = this.resolution.size();
        int newSize = nextRes.size();
        for (PaintFace f : ALL_FACES) {
            facePixels.put(f, ImageCropResampler.resampleNearest(facePixels.get(f), oldSize, oldSize, newSize, newSize));
        }
        this.resolution = nextRes;
        undoStack.clear();
        redoStack.clear();
        markAllFacesDirty();
    }

    // ---- Export to OmniConfig + Content-Addressed PNG Blobs ----

    public ExportedOmni exportConfig() throws IOException {
        return exportConfig(null, null);
    }

    public ExportedOmni exportConfig(Predicate<String> serverKnowsHash,
                                     BiConsumer<String, byte[]> localBlobSink) throws IOException {
        int sz = resolution.size();
        Map<String, byte[]> allEncoded = new LinkedHashMap<>();
        EnumMap<PaintFace, String> hashes = new EnumMap<>(PaintFace.class);

        for (PaintFace f : ALL_FACES) {
            boolean shouldEncode = switch (faceMode) {
                case INDEPENDENT_6 -> customizedFaces.contains(f);
                case ALL_SAME -> f == PaintFace.FRONT && customizedFaces.contains(PaintFace.FRONT);
                case TOP_BOTTOM_SIDES -> (f == PaintFace.FRONT || f == PaintFace.TOP || f == PaintFace.BOTTOM)
                        && customizedFaces.contains(f);
            };
            if (shouldEncode) {
                hashes.put(f, encodeFaceBlob(sz, facePixels.get(f), allEncoded, localBlobSink));
            }
        }

        int sampledEdge = OmniConfig.computeAverageEdgeColor(facePixels.get(PaintFace.FRONT));
        this.edgeColorRgb = sampledEdge;
        OmniConfig cfg = new OmniConfig(
                hashes.getOrDefault(PaintFace.FRONT, ""),
                hashes.getOrDefault(PaintFace.BACK, ""),
                hashes.getOrDefault(PaintFace.TOP, ""),
                hashes.getOrDefault(PaintFace.BOTTOM, ""),
                hashes.getOrDefault(PaintFace.LEFT, ""),
                hashes.getOrDefault(PaintFace.RIGHT, ""),
                resolution, sizeX, sizeY, sizeZ, offsetX, offsetY, offsetZ,
                uvMode, faceMode, noCollision, sampledEdge, presetId, presetName);

        Map<String, byte[]> dirtyBlobs = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> e : allEncoded.entrySet()) {
            if (serverKnowsHash == null || !serverKnowsHash.test(e.getKey())) {
                dirtyBlobs.put(e.getKey(), e.getValue());
            }
        }
        return new ExportedOmni(cfg, dirtyBlobs);
    }

    public ExportedOmni exportForPresetSave(String requestedName, String fallbackDefaultName,
                                            Predicate<String> serverKnowsHash,
                                            BiConsumer<String, byte[]> localBlobSink) throws IOException {
        String trimmed = requestedName != null ? requestedName.trim() : this.presetName;
        if (trimmed.isEmpty()) {
            trimmed = (fallbackDefaultName != null && !fallbackDefaultName.isBlank())
                    ? fallbackDefaultName.trim() : "omni_preset";
        }
        String sanitized = PaintLimits.sanitizePresetName(trimmed);
        String targetId = (presetId != null && !presetId.isEmpty()
                && !presetId.endsWith(CrhPanelBinaryCodec.FILE_EXTENSION))
                ? presetId : UUID.randomUUID().toString();
        this.presetId = targetId;
        this.presetName = sanitized;
        ExportedOmni exported = exportConfig(serverKnowsHash, localBlobSink);
        return new ExportedOmni(exported.config().withPreset(targetId, sanitized), exported.dirtyPngBlobs());
    }

    // ---- .crhpanel Omni & Share-Code Import / Export ----

    public CrhPanelBinaryCodec.OmniData toCrhOmniData(String name, String author) {
        return toCrhOmniData(name, author, DEFAULT_MOD_VERSION);
    }

    public CrhPanelBinaryCodec.OmniData toCrhOmniData(String name, String author, String modVersion) {
        int sz = resolution.size();
        Map<PaintFace, int[]> map = new EnumMap<>(PaintFace.class);
        for (PaintFace f : ALL_FACES) {
            boolean include = switch (faceMode) {
                case INDEPENDENT_6 -> customizedFaces.contains(f) || f == PaintFace.FRONT;
                case ALL_SAME -> f == PaintFace.FRONT;
                case TOP_BOTTOM_SIDES -> f == PaintFace.FRONT || f == PaintFace.TOP || f == PaintFace.BOTTOM;
            };
            if (include) {
                map.put(f, facePixels.get(f).clone());
            }
        }
        int sampledEdge = OmniConfig.computeAverageEdgeColor(facePixels.get(PaintFace.FRONT));
        String effectiveName = (name != null && !name.isBlank()) ? name.trim() : this.presetName;
        String effectiveVer = (modVersion != null && !modVersion.isBlank()) ? modVersion.trim() : DEFAULT_MOD_VERSION;
        return new CrhPanelBinaryCodec.OmniData(
                CrhPanelType.OMNI_BLOCK,
                resolution,
                sizeX, sizeY, sizeZ,
                offsetX, offsetY, offsetZ,
                uvMode, faceMode, noCollision, sampledEdge,
                map, effectiveName, author != null ? author : "",
                System.currentTimeMillis(), effectiveVer);
    }

    public static CrhPanelBinaryCodec.OmniData buildCrhOmniDataFromPreset(
            PaintPresetEntry entry, Function<String, byte[]> blobLookup, String fallbackAuthor) {
        if (entry == null || !entry.isOmni() || entry.omniConfig() == null) {
            throw new IllegalArgumentException("Expected an omni PaintPresetEntry");
        }
        OmniConfig cfg = entry.omniConfig();
        int sz = cfg.resolution().size();
        Map<PaintFace, int[]> map = new EnumMap<>(PaintFace.class);
        for (PaintFace f : ALL_FACES) {
            int[] decoded = decodeCachedPixels(cfg.rawHash(f), sz, blobLookup);
            if (decoded != null) {
                map.put(f, decoded);
            } else if (f == PaintFace.FRONT) {
                map.put(f, OmniConfig.generateDefaultPixels(f, sz));
            }
        }
        String author = !entry.authorName().isEmpty() ? entry.authorName() : (fallbackAuthor != null ? fallbackAuthor : "");
        long ts = entry.updatedAtEpochMs() > 0L ? entry.updatedAtEpochMs() : System.currentTimeMillis();
        return new CrhPanelBinaryCodec.OmniData(
                CrhPanelType.OMNI_BLOCK, cfg.resolution(),
                cfg.sizeX(), cfg.sizeY(), cfg.sizeZ(),
                cfg.offsetX(), cfg.offsetY(), cfg.offsetZ(),
                cfg.uvMode(), cfg.faceMode(), cfg.noCollision(), cfg.edgeColorRgb(),
                map, entry.name(), author, ts, DEFAULT_MOD_VERSION);
    }

    public void importCrhOmniData(CrhPanelBinaryCodec.OmniData data) {
        if (data == null) return;
        endStroke();
        this.resolution = data.resolution();
        this.sizeX = data.sizeX();
        this.sizeY = data.sizeY();
        this.sizeZ = data.sizeZ();
        this.offsetX = data.offsetX();
        this.offsetY = data.offsetY();
        this.offsetZ = data.offsetZ();
        this.uvMode = data.uvMode();
        this.faceMode = data.faceMode();
        this.noCollision = data.noCollision();
        this.edgeColorRgb = data.edgeColorRgb();
        this.presetId = "";
        if (!data.name().isEmpty()) {
            this.presetName = data.name();
        }
        int sz = this.resolution.size();
        customizedFaces.clear();
        for (PaintFace f : ALL_FACES) {
            int[] px = data.facePixels().get(f);
            if (px != null && px.length == sz * sz) {
                facePixels.put(f, px.clone());
                customizedFaces.add(f);
            } else {
                facePixels.put(f, OmniConfig.generateDefaultPixels(f, sz));
            }
        }
        undoStack.clear();
        redoStack.clear();
        markAllFacesDirty();
        setStatus("gui.hexie.free_paint.share_imported_ok", data.name());
    }

    public CrhPanelLibraryService.SaveOutcome exportToLibrary(
            CrhPanelLibraryService library, Path libraryDir, String name, String author) throws IOException {
        if (library == null) throw new IllegalArgumentException("library is null");
        CrhPanelBinaryCodec.OmniData data = toCrhOmniData(name, author);
        String requested = (name != null && !name.isBlank()) ? name : this.presetName;
        return library.saveOmniToLibrary(libraryDir, data, requested);
    }

    public String exportShareCode(String name, String author) throws IOException {
        return CrhPanelBinaryCodec.encodeShareCode(CrhPanelBinaryCodec.encodeOmni(toCrhOmniData(name, author)).bytes());
    }

    public CrhPanelBinaryCodec.OmniDecodeResult importFromFile(
            CrhPanelLibraryService library, Path file) throws IOException {
        if (library == null) throw new IllegalArgumentException("library is null");
        CrhPanelBinaryCodec.OmniDecodeResult decoded = library.loadOmniFromFile(file);
        importCrhOmniData(decoded.omni());
        return decoded;
    }

    public CrhPanelBinaryCodec.OmniDecodeResult importFromShareCode(String rawShareCode) throws IOException {
        CrhPanelBinaryCodec.OmniDecodeResult decoded = CrhPanelBinaryCodec.decodeOmniShareCode(rawShareCode);
        importCrhOmniData(decoded.omni());
        return decoded;
    }

    // ---- Internal Helpers ----

    private void pushSingleFaceUndo(PaintFace face) {
        PaintFace slot = storageFace(face);
        Map<PaintFace, int[]> prev = new EnumMap<>(PaintFace.class);
        prev.put(slot, facePixels.get(slot).clone());
        pushUndoEntry(new UndoEntry(activeFace, faceMode, prev, copyCustomized()));
        activeFace = face;
    }

    private void pushUndoEntry(UndoEntry entry) {
        if (undoStack.size() >= MAX_UNDO) undoStack.removeLast();
        undoStack.push(entry);
        redoStack.clear();
    }

    private Set<PaintFace> copyCustomized() {
        return customizedFaces.isEmpty() ? EnumSet.noneOf(PaintFace.class) : EnumSet.copyOf(customizedFaces);
    }

    private void markAffectedFacesDirty(PaintFace editedFace) {
        PaintFace slot = storageFace(editedFace);
        if (faceMode == OmniFaceMode.ALL_SAME) {
            dirtyFaces.addAll(Arrays.asList(ALL_FACES));
        } else if (faceMode == OmniFaceMode.TOP_BOTTOM_SIDES && slot == PaintFace.FRONT) {
            dirtyFaces.addAll(Arrays.asList(HORIZONTAL_FACES));
        } else {
            dirtyFaces.add(slot);
        }
        revision++;
    }

    private void applyDabNoUndo(PaintFace face, int px, int py, int argb) {
        int sz = resolution.size();
        PaintFace slot = storageFace(face);
        stampWithSymmetry(facePixels.get(slot), sz, px, py, argb);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
    }

    private void paintInterpolatedStrokeNoUndo(PaintFace face, int x0, int y0, int x1, int y1, int argb) {
        int sz = resolution.size();
        PaintFace slot = storageFace(face);
        drawLineWithSymmetry(facePixels.get(slot), sz, x0, y0, x1, y1, argb);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
    }

    private void applyLinePreview(PaintFace face, int x0, int y0, int x1, int y1) {
        if (shapeBaseSnapshot == null) return;
        int sz = resolution.size();
        int[] dst = shapeBaseSnapshot.clone();
        drawLineWithSymmetry(dst, sz, x0, y0, x1, y1, currentColorArgb());
        PaintFace slot = storageFace(face);
        facePixels.put(slot, dst);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
    }

    private void applyRectPreview(PaintFace face, int x0, int y0, int x1, int y1) {
        if (shapeBaseSnapshot == null) return;
        int sz = resolution.size();
        int[] dst = shapeBaseSnapshot.clone();
        drawRectWithSymmetry(dst, sz, x0, y0, x1, y1, currentColorArgb());
        PaintFace slot = storageFace(face);
        facePixels.put(slot, dst);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
    }

    private void stampWithSymmetry(int[] pixels, int sz, int cx, int cy, int argb) {
        stampBrush(pixels, sz, cx, cy, argb);
        if (mirrorH) stampBrush(pixels, sz, sz - 1 - cx, cy, argb);
        if (mirrorV) stampBrush(pixels, sz, cx, sz - 1 - cy, argb);
        if (mirrorH && mirrorV) stampBrush(pixels, sz, sz - 1 - cx, sz - 1 - cy, argb);
    }

    private void stampBrush(int[] pixels, int sz, int cx, int cy, int argb) {
        if (brushSize <= 1) {
            if (cx >= 0 && cy >= 0 && cx < sz && cy < sz) pixels[cy * sz + cx] = argb;
            return;
        }
        int start = -(brushSize - 1) / 2;
        int end = start + brushSize - 1;
        for (int dy = start; dy <= end; dy++) {
            int y = cy + dy;
            if (y < 0 || y >= sz) continue;
            for (int dx = start; dx <= end; dx++) {
                int x = cx + dx;
                if (x >= 0 && x < sz) pixels[y * sz + x] = argb;
            }
        }
    }

    private void drawLineWithSymmetry(int[] dst, int sz, int x0, int y0, int x1, int y1, int argb) {
        int dx = Math.abs(x1 - x0), dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1;
        int err = dx - dy, cx = x0, cy = y0;
        while (true) {
            stampWithSymmetry(dst, sz, cx, cy, argb);
            if (cx == x1 && cy == y1) break;
            int e2 = 2 * err;
            if (e2 > -dy) { err -= dy; cx += sx; }
            if (e2 < dx) { err += dx; cy += sy; }
        }
    }

    private void drawRectWithSymmetry(int[] dst, int sz, int x0, int y0, int x1, int y1, int argb) {
        fillRect(dst, sz, x0, y0, x1, y1, argb);
        if (mirrorH) fillRect(dst, sz, sz - 1 - x0, y0, sz - 1 - x1, y1, argb);
        if (mirrorV) fillRect(dst, sz, x0, sz - 1 - y0, x1, sz - 1 - y1, argb);
        if (mirrorH && mirrorV) fillRect(dst, sz, sz - 1 - x0, sz - 1 - y0, sz - 1 - x1, sz - 1 - y1, argb);
    }

    private static void fillRect(int[] dst, int sz, int x0, int y0, int x1, int y1, int argb) {
        int minX = Math.max(0, Math.min(x0, x1)), maxX = Math.min(sz - 1, Math.max(x0, x1));
        int minY = Math.max(0, Math.min(y0, y1)), maxY = Math.min(sz - 1, Math.max(y0, y1));
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) dst[y * sz + x] = argb;
        }
    }

    private static void floodFillPixels(int[] px, int sz, int sx, int sy, int replacement) {
        int target = px[sy * sz + sx];
        if (target == replacement) return;
        boolean[] visited = new boolean[sz * sz];
        Deque<Integer> q = new ArrayDeque<>();
        int startIdx = sy * sz + sx;
        visited[startIdx] = true;
        q.add(startIdx);
        while (!q.isEmpty()) {
            int idx = q.poll();
            if (px[idx] != target) continue;
            px[idx] = replacement;
            int x = idx % sz, y = idx / sz;
            if (x > 0 && !visited[idx - 1] && px[idx - 1] == target) { visited[idx - 1] = true; q.add(idx - 1); }
            if (x + 1 < sz && !visited[idx + 1] && px[idx + 1] == target) { visited[idx + 1] = true; q.add(idx + 1); }
            if (y > 0 && !visited[idx - sz] && px[idx - sz] == target) { visited[idx - sz] = true; q.add(idx - sz); }
            if (y + 1 < sz && !visited[idx + sz] && px[idx + sz] == target) { visited[idx + sz] = true; q.add(idx + sz); }
        }
    }

    private void recordRecentColor(int rgb) {
        int masked = rgb & 0xFFFFFF;
        recentColors.remove(masked);
        recentColors.addFirst(masked);
        while (recentColors.size() > MAX_RECENT_COLORS) recentColors.removeLast();
    }

    private void setStatus(String langKey, String arg) {
        this.pendingStatus = new StatusHint(langKey, arg != null ? arg : "");
    }

    private static String encodeFaceBlob(int sz, int[] pixels, Map<String, byte[]> out,
                                         BiConsumer<String, byte[]> localBlobSink) throws IOException {
        byte[] png = PaintImageCodec.encodeArgbToPng(sz, pixels);
        String hash = PaintLimits.sha256Hex(png);
        if (localBlobSink != null) localBlobSink.accept(hash, png);
        out.putIfAbsent(hash, png);
        return hash;
    }

    private static int[] decodeCachedPixels(String hash, int targetSize, Function<String, byte[]> blobLookup) {
        if (blobLookup == null || hash == null || hash.isEmpty()) return null;
        byte[] png = blobLookup.apply(hash);
        if (png == null) return null;
        PaintImageCodec.DecodedPaint decoded = PaintImageCodec.decodeAndValidate(png);
        if (decoded == null) return null;
        if (decoded.width() == targetSize && decoded.height() == targetSize) {
            return decoded.argbPixels().clone();
        }
        return ImageCropResampler.resampleNearest(
                decoded.argbPixels(), decoded.width(), decoded.height(), targetSize, targetSize);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
