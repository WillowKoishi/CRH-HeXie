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
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.PaintTypes.CrhPanelType;
import willow.train.hexie.custom.paint.PaintTypes.PaintBackMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;
import willow.train.hexie.custom.paint.PaintTypes.PaintSideMode;

/**
 * Pure-Java 17 stateful canvas session for the 6-face Free Paint Panel Studio ({@code FreePaintStudioScreen}).
 *
 * <p>Preserves verbatim all original {@code FreePaintScreen} behavior without any Minecraft, Swing/AWT,
 * OpenGL, or JOML dependency:</p>
 * <ul>
 *   <li>All 6 faces ({@code FRONT/BACK/TOP/BOTTOM/LEFT/RIGHT}) with thickness-aware {@code effW x effH},
 *       {@link PaintBackMode} ({@code INDEPENDENT/MIRROR_FRONT/DEFAULT_25G_BACK}), and
 *       {@link PaintSideMode} ({@code AUTO_EDGE/UNIFIED_SIDE/INDEPENDENT_SIDES}) including automatic
 *       promotion from {@code AUTO_EDGE} to {@code INDEPENDENT_SIDES} when painting a side face.</li>
 *   <li>All 6 tools ({@code BRUSH, ERASER, FILL, LINE, RECT, EYEDROPPER}), 12 authentic Chinese railway
 *       swatches, recent color history, configurable brush size ({@code 1..4}), and H/V symmetry toggles.</li>
 *   <li>48-step undo/redo stack, horizontal/vertical flip, 90° clockwise rotation, seamless
 *       front-edge wrap to all 4 sides, 16↔32 nearest-neighbor resolution resampling, 2D canvas
 *       layout/hit-testing, and continuous 3D direct-paint stroke projection across adjacent faces.</li>
 *   <li>Dirty PNG + SHA-256 export to {@link PanelConfig} and lossless {@code .crhpanel} /
 *       {@code CRHP1:} share-code import/export via {@link CrhPanelBinaryCodec} and
 *       {@link CrhPanelLibraryService}.</li>
 * </ul>
 */
public final class FreePaintCanvasSession {
    public enum Tool {
        BRUSH("gui.hexie.free_paint.tool_brush"),
        ERASER("gui.hexie.free_paint.tool_eraser"),
        FILL("gui.hexie.free_paint.tool_fill"),
        LINE("gui.hexie.free_paint.tool_line"),
        RECT("gui.hexie.free_paint.tool_rect"),
        EYEDROPPER("gui.hexie.free_paint.tool_pick");

        private final String langKey;

        Tool(String langKey) {
            this.langKey = langKey;
        }

        public String langKey() {
            return langKey;
        }
    }

    /** Exported content-addressed panel configuration plus PNG blobs not yet known to the server. */
    public record ExportedPanel(PanelConfig config, Map<String, byte[]> dirtyPngBlobs) {
        public ExportedPanel {
            config = config != null ? config : PanelConfig.DEFAULT;
            dirtyPngBlobs = dirtyPngBlobs == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(dirtyPngBlobs));
        }
    }

    /** Computed 2D flat-canvas rectangle inside a viewport stage box. */
    public record Canvas2DRect(int x, int y, int width, int height, int cellSize, int effW, int effH) {}

    /** Pure-Java status hint emitted by session state transitions (e.g. read-only back, side auto-enable). */
    public record StatusHint(String langKey, String arg) {}

    private record UndoEntry(
            PaintFace activeFace,
            PaintSideMode sideMode,
            Map<PaintFace, int[]> changedBuffers,
            Set<PaintFace> customizedSnapshot
    ) {}

    public static final int MAX_UNDO = 48;
    public static final int MIN_BRUSH_SIZE = 1;
    public static final int MAX_BRUSH_SIZE = 4;
    public static final int MAX_RECENT_COLORS = 12;
    public static final int DEFAULT_COLOR_RGB = 0x1E5631;
    public static final String DEFAULT_MOD_VERSION = "1.1.4";

    private static final PaintFace[] SIDE_FACES = {
            PaintFace.TOP, PaintFace.BOTTOM, PaintFace.LEFT, PaintFace.RIGHT
    };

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

    private PaintResolution resolution = PaintResolution.RES_16;
    private PaintBackMode backMode = PaintBackMode.INDEPENDENT;
    private PaintSideMode sideMode = PaintSideMode.AUTO_EDGE;
    private float thickness = PaintLimits.DEFAULT_THICKNESS;
    private float depthOffset = PaintLimits.DEFAULT_DEPTH_OFFSET;
    private int edgeColorRgb = PaintLimits.DEFAULT_EDGE_COLOR;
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

    // Interactive 2D/3D stroke tracking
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

    public FreePaintCanvasSession() {
        this(PanelConfig.DEFAULT, null);
    }

    public FreePaintCanvasSession(PanelConfig initialConfig, Function<String, byte[]> blobLookup) {
        loadConfig(initialConfig != null ? initialConfig : PanelConfig.DEFAULT, blobLookup);
    }

    // ---- Swatches ----

    public static int swatchCount() {
        return RAILWAY_SWATCHES.length;
    }

    public static int swatchRgb(int index) {
        if (index < 0 || index >= RAILWAY_SWATCHES.length) {
            return DEFAULT_COLOR_RGB;
        }
        return RAILWAY_SWATCHES[index];
    }

    public static int[] railwaySwatches() {
        return RAILWAY_SWATCHES.clone();
    }

    // ---- Workspace Load & Reset ----

    /**
     * Loads a {@link PanelConfig} into the editing workspace using RAW per-face hashes (never effective
     * derived hashes) so {@code MIRROR_FRONT} / {@code UNIFIED_SIDE} never pollute independent buffers.
     */
    public void loadConfig(PanelConfig cfg, Function<String, byte[]> blobLookup) {
        PanelConfig safe = cfg != null ? cfg : PanelConfig.DEFAULT;
        this.resolution = safe.resolution();
        this.backMode = safe.backMode();
        this.sideMode = safe.sideMode();
        this.thickness = safe.thickness();
        this.depthOffset = clampDepthOffsetForThickness(safe.depthOffset(), this.thickness);
        this.edgeColorRgb = safe.edgeColorRgb();
        this.presetId = safe.presetId();
        this.presetName = safe.presetName();

        int sz = this.resolution.size();
        customizedFaces.clear();

        int[] decodedFront = decodeCachedPixels(safe.frontHash(), sz, blobLookup);
        if (decodedFront != null) {
            facePixels.put(PaintFace.FRONT, decodedFront);
            customizedFaces.add(PaintFace.FRONT);
        } else {
            facePixels.put(PaintFace.FRONT, PaintImageCodec.generateDefault25GFrontPixels(sz));
        }

        int[] decodedBack = decodeCachedPixels(safe.backHash(), sz, blobLookup);
        if (decodedBack != null) {
            facePixels.put(PaintFace.BACK, decodedBack);
            customizedFaces.add(PaintFace.BACK);
        } else {
            facePixels.put(PaintFace.BACK, PaintImageCodec.generateDefault25GBackPixels(sz));
        }

        int edgeArgb = 0xFF000000 | (this.edgeColorRgb & 0xFFFFFF);
        for (PaintFace side : SIDE_FACES) {
            int[] decodedSide = decodeCachedPixels(safe.rawHash(side), sz, blobLookup);
            if (decodedSide != null) {
                facePixels.put(side, decodedSide);
                customizedFaces.add(side);
            } else {
                int[] solid = new int[sz * sz];
                Arrays.fill(solid, edgeArgb);
                facePixels.put(side, solid);
            }
        }

        endStroke();
        undoStack.clear();
        redoStack.clear();
        markAllFacesDirty();
    }

    /** Loads a server-synced flat-panel preset entry into this workspace. */
    public boolean loadPreset(PaintPresetEntry preset, Function<String, byte[]> blobLookup) {
        if (preset == null || !preset.isFlatPanel()) {
            return false;
        }
        loadConfig(preset.panelConfig().withPreset(preset.id(), preset.name()), blobLookup);
        setStatus("gui.hexie.free_paint.preset_loaded", preset.name());
        return true;
    }

    // ---- State Getters & Setters ----

    public PaintResolution resolution() { return resolution; }
    public int resolutionSize() { return resolution.size(); }
    public PaintBackMode backMode() { return backMode; }
    public PaintSideMode sideMode() { return sideMode; }
    public float thickness() { return thickness; }
    public float depthOffset() { return depthOffset; }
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

    public int effectiveWidth(PaintFace face) {
        PaintFace f = face != null ? face : activeFace;
        return f.effectiveWidth(resolution.size(), thickness);
    }

    public int effectiveHeight(PaintFace face) {
        PaintFace f = face != null ? face : activeFace;
        return f.effectiveHeight(resolution.size(), thickness);
    }

    public boolean isFaceCustomized(PaintFace face) {
        return face != null && customizedFaces.contains(face);
    }

    public Set<PaintFace> customizedFaces() {
        return Collections.unmodifiableSet(EnumSet.copyOf(customizedFaces));
    }

    public boolean isFaceReadOnly(PaintFace face) {
        return face == PaintFace.BACK && backMode != PaintBackMode.INDEPENDENT;
    }

    /** Storage slot backing {@code face} (in {@code UNIFIED_SIDE} mode all 4 sides share {@code TOP}). */
    public PaintFace storageFace(PaintFace face) {
        PaintFace f = face != null ? face : PaintFace.FRONT;
        if (f.isSide() && sideMode == PaintSideMode.UNIFIED_SIDE) {
            return PaintFace.TOP;
        }
        return f;
    }

    public void setActiveFace(PaintFace face) {
        if (face != null) {
            this.activeFace = face;
        }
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

    public void setCurrentColorArgb(int argb) {
        setCurrentColorRgb(argb & 0xFFFFFF);
    }

    /** Selects one of the 12 railway swatches and switches out of {@link Tool#ERASER} to {@link Tool#BRUSH}. */
    public void selectSwatch(int index) {
        if (index < 0 || index >= RAILWAY_SWATCHES.length) return;
        this.currentColorRgb = RAILWAY_SWATCHES[index];
        recordRecentColor(this.currentColorRgb);
        if (this.tool == Tool.ERASER) {
            endStroke();
            this.tool = Tool.BRUSH;
        }
    }

    public List<Integer> recentColors() {
        return List.copyOf(recentColors);
    }

    public void setBrushSize(int size) {
        this.brushSize = clamp(size, MIN_BRUSH_SIZE, MAX_BRUSH_SIZE);
    }

    public void setMirrorH(boolean mirrorH) {
        this.mirrorH = mirrorH;
    }

    public void toggleMirrorH() {
        this.mirrorH = !this.mirrorH;
    }

    public void setMirrorV(boolean mirrorV) {
        this.mirrorV = mirrorV;
    }

    public void toggleMirrorV() {
        this.mirrorV = !this.mirrorV;
    }

    public void setView2DMode(boolean view2DMode) {
        this.view2DMode = view2DMode;
    }

    public void toggleView2DMode() {
        this.view2DMode = !this.view2DMode;
    }

    public void setShowGrid(boolean showGrid) {
        this.showGrid = showGrid;
    }

    public void toggleShowGrid() {
        this.showGrid = !this.showGrid;
    }

    public void setPresetId(String presetId) {
        this.presetId = presetId != null ? presetId.trim() : "";
    }

    public void setPresetName(String presetName) {
        this.presetName = PaintLimits.sanitizePresetName(presetName);
    }

    public void setEdgeColorRgb(int rgb) {
        this.edgeColorRgb = rgb & 0xFFFFFF;
        revision++;
    }

    public void setThickness(float nextThickness) {
        float clamped = PaintLimits.clampThickness(nextThickness);
        float clampedOffset = clampDepthOffsetForThickness(this.depthOffset, clamped);
        if (Float.compare(clamped, this.thickness) == 0 && Float.compare(clampedOffset, this.depthOffset) == 0) {
            return;
        }
        if (Float.compare(clamped, this.thickness) != 0) {
            endStroke();
        }
        this.thickness = clamped;
        this.depthOffset = clampedOffset;
        revision++;
    }

    public void stepThickness(float delta) {
        setThickness(this.thickness + delta);
    }

    public void setDepthOffset(float nextOffset) {
        float clamped = clampDepthOffsetForThickness(nextOffset, this.thickness);
        if (Float.compare(clamped, this.depthOffset) == 0) {
            return;
        }
        this.depthOffset = clamped;
        revision++;
    }

    public void stepDepthOffset(float delta) {
        setDepthOffset(this.depthOffset + delta);
    }

    public void setBackMode(PaintBackMode mode) {
        if (mode == null || mode == this.backMode) return;
        endStroke();
        this.backMode = mode;
        dirtyFaces.add(PaintFace.BACK);
        revision++;
    }

    public PaintBackMode cycleBackMode() {
        setBackMode(this.backMode.next());
        return this.backMode;
    }

    public void setSideMode(PaintSideMode mode) {
        if (mode == null || mode == this.sideMode) return;
        endStroke();
        this.sideMode = mode;
        markAllFacesDirty();
    }

    public PaintSideMode cycleSideMode() {
        setSideMode(this.sideMode.next());
        return this.sideMode;
    }

    public StatusHint peekStatus() {
        return pendingStatus;
    }

    public StatusHint consumeStatus() {
        StatusHint out = pendingStatus;
        pendingStatus = null;
        return out;
    }

    // ---- Pixel Access & Dirty Tracking ----

    /** Returns a defensive copy of the raw stored ARGB pixels for {@code face}. */
    public int[] rawFacePixels(PaintFace face) {
        PaintFace f = face != null ? face : PaintFace.FRONT;
        return facePixels.get(f).clone();
    }

    /**
     * Returns the effective display ARGB pixels for {@code face}, applying {@link PaintBackMode}
     * ({@code MIRROR_FRONT}, {@code DEFAULT_25G_BACK}) and {@link PaintSideMode} ({@code AUTO_EDGE},
     * {@code UNIFIED_SIDE}) identically to original {@code FreePaintScreen.displayPixelsFor}.
     */
    public int[] displayPixelsFor(PaintFace face) {
        PaintFace f = face != null ? face : PaintFace.FRONT;
        int sz = resolution.size();
        if (f == PaintFace.BACK) {
            if (backMode == PaintBackMode.MIRROR_FRONT) {
                int[] front = facePixels.get(PaintFace.FRONT);
                int[] mirrored = new int[sz * sz];
                for (int y = 0; y < sz; y++) {
                    for (int x = 0; x < sz; x++) {
                        mirrored[y * sz + x] = front[y * sz + (sz - 1 - x)];
                    }
                }
                return mirrored;
            }
            if (backMode == PaintBackMode.DEFAULT_25G_BACK) {
                return PaintImageCodec.generateDefault25GBackPixels(sz);
            }
            return facePixels.get(PaintFace.BACK).clone();
        }
        if (f.isSide()) {
            if (sideMode == PaintSideMode.AUTO_EDGE) {
                int sampled = PaintImageCodec.sampleEdgeColorRgb(sz, facePixels.get(PaintFace.FRONT));
                int[] solid = new int[sz * sz];
                Arrays.fill(solid, 0xFF000000 | sampled);
                return solid;
            }
            return facePixels.get(storageFace(f)).clone();
        }
        return facePixels.get(PaintFace.FRONT).clone();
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
        dirtyFaces.addAll(Arrays.asList(PaintFace.values()));
        revision++;
    }

    // ---- 2D Flat Canvas Layout & Hit-Test ----

    /** Computes the canonical 2D canvas rectangle matching original {@code FreePaintScreen} proportions. */
    public Canvas2DRect compute2DCanvasRect(int viewX, int viewY, int viewW, int viewH) {
        return compute2DCanvasRect(viewX, viewY, viewW, viewH, 12, 22, 14);
    }

    public Canvas2DRect compute2DCanvasRect(int viewX, int viewY, int viewW, int viewH,
                                            int padW, int padH, int bottomReserved) {
        int sz = resolution.size();
        int effW = activeFace.effectiveWidth(sz, thickness);
        int effH = activeFace.effectiveHeight(sz, thickness);
        int cell = Math.max(4, Math.min((viewW - padW) / effW, (viewH - padH) / effH));
        int cw = effW * cell;
        int ch = effH * cell;
        int cx = viewX + (viewW - cw) / 2;
        int cy = viewY + (viewH - bottomReserved - ch) / 2;
        return new Canvas2DRect(cx, cy, cw, ch, cell, effW, effH);
    }

    /** Picks a clamped 2D pixel coordinate {@code {px, py}} inside {@code rect}, or {@code null} if outside. */
    public int[] pick2DPixel(double localX, double localY, Canvas2DRect rect) {
        if (rect == null || !Double.isFinite(localX) || !Double.isFinite(localY)
                || rect.cellSize() <= 0 || rect.width() <= 0 || rect.height() <= 0
                || rect.effW() <= 0 || rect.effH() <= 0) {
            return null;
        }
        if (!(localX >= rect.x() && localX < rect.x() + rect.width()
                && localY >= rect.y() && localY < rect.y() + rect.height())) {
            return null;
        }
        int px = clamp((int) ((localX - rect.x()) / rect.cellSize()), 0, rect.effW() - 1);
        int py = clamp((int) ((localY - rect.y()) / rect.cellSize()), 0, rect.effH() - 1);
        return new int[]{px, py};
    }

    // ---- Undo / Redo (48-step) ----

    public boolean canUndo() { return !undoStack.isEmpty(); }
    public boolean canRedo() { return !redoStack.isEmpty(); }
    public int undoCount() { return undoStack.size(); }
    public int redoCount() { return redoStack.size(); }

    public boolean undo() {
        if (undoStack.isEmpty()) return false;
        endStroke();
        UndoEntry entry = undoStack.pop();
        Map<PaintFace, int[]> redoBuffers = new EnumMap<>(PaintFace.class);
        for (PaintFace f : entry.changedBuffers().keySet()) {
            redoBuffers.put(f, facePixels.get(f).clone());
        }
        redoStack.push(new UndoEntry(activeFace, sideMode, redoBuffers, copyCustomized()));
        for (Map.Entry<PaintFace, int[]> e : entry.changedBuffers().entrySet()) {
            facePixels.put(e.getKey(), e.getValue().clone());
        }
        customizedFaces.clear();
        customizedFaces.addAll(entry.customizedSnapshot());
        sideMode = entry.sideMode();
        activeFace = entry.activeFace();
        markAllFacesDirty();
        return true;
    }

    public boolean redo() {
        if (redoStack.isEmpty()) return false;
        endStroke();
        UndoEntry entry = redoStack.pop();
        Map<PaintFace, int[]> undoBuffers = new EnumMap<>(PaintFace.class);
        for (PaintFace f : entry.changedBuffers().keySet()) {
            undoBuffers.put(f, facePixels.get(f).clone());
        }
        undoStack.push(new UndoEntry(activeFace, sideMode, undoBuffers, copyCustomized()));
        for (Map.Entry<PaintFace, int[]> e : entry.changedBuffers().entrySet()) {
            facePixels.put(e.getKey(), e.getValue().clone());
        }
        customizedFaces.clear();
        customizedFaces.addAll(entry.customizedSnapshot());
        sideMode = entry.sideMode();
        activeFace = entry.activeFace();
        markAllFacesDirty();
        return true;
    }

    // ---- Interactive 2D / 3D Painting & Tools ----

    /**
     * Primes a manual stroke undo checkpoint for {@link #activeFace()} so subsequent {@link #paintAt}
     * calls belong to a single undo step until {@link #endStroke()}.
     */
    public boolean beginStroke() {
        return beginStroke(activeFace);
    }

    public boolean beginStroke(PaintFace face) {
        endStroke();
        if (face == null) return false;
        if (tool != Tool.BRUSH && tool != Tool.ERASER) {
            return false;
        }
        if (!prepareAndPushUndo(face)) {
            return false;
        }
        strokeFace = face;
        lastPaintX = -1;
        lastPaintY = -1;
        strokeActive = true;
        externalUndoArmed = true;
        return true;
    }

    /**
     * Begins an interactive 2D or 3D paint stroke at {@code (face, px, py)}, handling all 6 tools
     * including live {@code LINE}/{@code RECT} preview snapshots, {@code FILL}, and {@code EYEDROPPER}.
     */
    public boolean beginStroke(PaintFace face, int px, int py) {
        endStroke();
        if (face == null) return false;
        int sz = resolution.size();
        int effW = face.effectiveWidth(sz, thickness);
        int effH = face.effectiveHeight(sz, thickness);
        if (px < 0 || py < 0 || px >= effW || py >= effH) return false;

        if (tool == Tool.EYEDROPPER) {
            activeFace = face;
            pickColor(face, px, py, true);
            endStroke();
            return true;
        }
        if (tool == Tool.FILL) {
            return floodFill(face, px, py);
        }
        if (!prepareAndPushUndo(face)) {
            return false;
        }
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
            if (tool == Tool.LINE) {
                applyLinePreview(face, px, py, px, py);
            } else {
                applyRectPreview(face, px, py, px, py);
            }
        } else {
            strokeActive = (tool == Tool.BRUSH || tool == Tool.ERASER);
            applyDabNoUndo(face, px, py, tool == Tool.ERASER ? 0x00000000 : currentColorArgb());
        }
        return true;
    }

    /**
     * Continues an interactive 2D or 3D stroke drag. Supports Bresenham interpolation on the same face,
     * seamless 3D cross-face brush/eraser transitions onto adjacent faces, and live {@code LINE}/{@code RECT}
     * shape previews locked to {@link #strokeFace()}.
     */
    public boolean continueStroke(PaintFace face, int px, int py) {
        if (!strokeActive || face == null) return false;
        int sz = resolution.size();
        int effW = face.effectiveWidth(sz, thickness);
        int effH = face.effectiveHeight(sz, thickness);
        if (px < 0 || py < 0 || px >= effW || py >= effH) return false;

        if (tool == Tool.LINE || tool == Tool.RECT) {
            if (face == strokeFace && (px != shapeHoverX || py != shapeHoverY)) {
                shapeHoverX = px;
                shapeHoverY = py;
                if (tool == Tool.LINE) {
                    applyLinePreview(strokeFace, shapeStartX, shapeStartY, px, py);
                } else {
                    applyRectPreview(strokeFace, shapeStartX, shapeStartY, px, py);
                }
                return true;
            }
            return false;
        }

        if (tool != Tool.BRUSH && tool != Tool.ERASER) {
            return false;
        }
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
        // Crossed onto another face during a 3D direct-paint drag
        if (!prepareAndPushUndo(face)) {
            return false;
        }
        strokeFace = face;
        lastPaintX = px;
        lastPaintY = py;
        applyDabNoUndo(face, px, py, argb);
        return true;
    }

    /** Ends the active interactive stroke and releases temporary shape snapshots. */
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

    /**
     * Applies the current tool at {@code (face, px, py)}. If {@link #beginStroke()} was called first
     * on the same face, coalesces into that undo step; otherwise pushes an undo snapshot automatically.
     */
    public boolean paintAt(PaintFace face, int px, int py) {
        if (face == null) return false;
        int sz = resolution.size();
        int effW = face.effectiveWidth(sz, thickness);
        int effH = face.effectiveHeight(sz, thickness);
        if (px < 0 || py < 0 || px >= effW || py >= effH) return false;

        if (tool == Tool.EYEDROPPER) {
            activeFace = face;
            return pickColor(face, px, py, true);
        }
        if (tool == Tool.FILL) {
            return floodFill(face, px, py);
        }
        if (tool == Tool.LINE || tool == Tool.RECT) {
            return commitShape(face, tool, px, py, px, py);
        }

        int argb = tool == Tool.ERASER ? 0x00000000 : currentColorArgb();
        if (externalUndoArmed && strokeActive && strokeFace == face) {
            if (lastPaintX >= 0 && lastPaintY >= 0) {
                paintInterpolatedStrokeNoUndo(face, lastPaintX, lastPaintY, px, py, argb);
            } else {
                applyDabNoUndo(face, px, py, argb);
            }
            lastPaintX = px;
            lastPaintY = py;
            return true;
        }

        if (!externalUndoArmed && strokeActive) {
            endStroke();
        }
        if (!prepareAndPushUndo(face)) {
            return false;
        }
        if (externalUndoArmed && strokeActive) {
            strokeFace = face;
            lastPaintX = px;
            lastPaintY = py;
        }
        applyDabNoUndo(face, px, py, argb);
        return true;
    }

    /** Commits a {@link Tool#LINE} or {@link Tool#RECT} on {@link #activeFace()}. */
    public boolean commitShape(Tool shapeTool, int x0, int y0, int x1, int y1) {
        return commitShape(activeFace, shapeTool, x0, y0, x1, y1);
    }

    /** Commits a {@link Tool#LINE} or {@link Tool#RECT} on {@code face} as a single undo step. */
    public boolean commitShape(PaintFace face, Tool shapeTool, int x0, int y0, int x1, int y1) {
        endStroke();
        if (face == null || (shapeTool != Tool.LINE && shapeTool != Tool.RECT)) {
            return false;
        }
        int sz = resolution.size();
        int effW = face.effectiveWidth(sz, thickness);
        int effH = face.effectiveHeight(sz, thickness);
        if (x0 < 0 || x0 >= effW || y0 < 0 || y0 >= effH
                || x1 < 0 || x1 >= effW || y1 < 0 || y1 >= effH) {
            return false;
        }
        if (!prepareAndPushUndo(face)) {
            return false;
        }
        PaintFace slot = storageFace(face);
        int[] dst = facePixels.get(slot).clone();
        int col = currentColorArgb();
        if (shapeTool == Tool.LINE) {
            drawLineWithSymmetry(dst, sz, effW, effH, x0, y0, x1, y1, col);
        } else {
            drawRectWithSymmetry(dst, sz, effW, effH, x0, y0, x1, y1, col);
        }
        facePixels.put(slot, dst);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
        return true;
    }

    /** 4-connected BFS flood fill clamped strictly to {@code face}'s effective dimensions {@code effW x effH}. */
    public boolean floodFill(PaintFace face, int px, int py) {
        endStroke();
        if (face == null) return false;
        int sz = resolution.size();
        int effW = face.effectiveWidth(sz, thickness);
        int effH = face.effectiveHeight(sz, thickness);
        if (px < 0 || py < 0 || px >= effW || py >= effH) return false;

        int replacement = currentColorArgb();
        if (isFaceReadOnly(face)) {
            setStatus("gui.hexie.free_paint.back_readonly", "");
            return false;
        }
        // Check no-op before mutating sideMode or undo stack when face is already editable
        if (!(face.isSide() && sideMode == PaintSideMode.AUTO_EDGE)) {
            int[] current = facePixels.get(storageFace(face));
            if (current[py * sz + px] == replacement) {
                activeFace = face;
                return false;
            }
        }
        if (!prepareAndPushUndo(face)) {
            return false;
        }
        PaintFace slot = storageFace(face);
        int[] pixels = facePixels.get(slot);
        floodFillPixels(pixels, sz, effW, effH, px, py, replacement);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
        return true;
    }

    /** Samples an opaque color from {@code displayPixelsFor(face)} without changing the active tool. */
    public boolean pickColor(PaintFace face, int px, int py) {
        return pickColor(face, px, py, false);
    }

    public boolean pickColor(PaintFace face, int px, int py, boolean switchToBrush) {
        if (face == null) return false;
        int sz = resolution.size();
        int effW = face.effectiveWidth(sz, thickness);
        int effH = face.effectiveHeight(sz, thickness);
        if (px < 0 || py < 0 || px >= effW || py >= effH) return false;

        int sampled = displayPixelsFor(face)[py * sz + px];
        if (((sampled >>> 24) & 0xFF) == 0) {
            return false;
        }
        this.currentColorRgb = sampled & 0xFFFFFF;
        recordRecentColor(this.currentColorRgb);
        if (switchToBrush && this.tool != Tool.BRUSH) {
            endStroke();
            this.tool = Tool.BRUSH;
        }
        return true;
    }

    // ---- Transforms, Clear/Reset, Wrap Sides & Resolution ----

    public boolean flipHorizontal() {
        endStroke();
        if (!prepareAndPushUndo(activeFace)) return false;
        int sz = resolution.size();
        int effW = activeFace.effectiveWidth(sz, thickness);
        int effH = activeFace.effectiveHeight(sz, thickness);
        PaintFace slot = storageFace(activeFace);
        int[] src = facePixels.get(slot);
        int[] dst = src.clone();
        for (int y = 0; y < effH; y++) {
            for (int x = 0; x < effW; x++) {
                dst[y * sz + x] = src[y * sz + (effW - 1 - x)];
            }
        }
        facePixels.put(slot, dst);
        customizedFaces.add(slot);
        markAffectedFacesDirty(activeFace);
        return true;
    }

    public boolean flipVertical() {
        endStroke();
        if (!prepareAndPushUndo(activeFace)) return false;
        int sz = resolution.size();
        int effW = activeFace.effectiveWidth(sz, thickness);
        int effH = activeFace.effectiveHeight(sz, thickness);
        PaintFace slot = storageFace(activeFace);
        int[] src = facePixels.get(slot);
        int[] dst = src.clone();
        for (int y = 0; y < effH; y++) {
            for (int x = 0; x < effW; x++) {
                dst[y * sz + x] = src[(effH - 1 - y) * sz + x];
            }
        }
        facePixels.put(slot, dst);
        customizedFaces.add(slot);
        markAffectedFacesDirty(activeFace);
        return true;
    }

    /** Rotates the active face storage buffer 90° clockwise verbatim to {@code FreePaintScreen.rotate90}. */
    public boolean rotate90CW() {
        endStroke();
        if (!prepareAndPushUndo(activeFace)) return false;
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

    /** Alias for {@link #rotate90CW()}. */
    public boolean rotate90() {
        return rotate90CW();
    }

    /** Clears the active face's effective region to fully transparent ({@code 0x00000000}). */
    public boolean clearFace() {
        endStroke();
        if (!prepareAndPushUndo(activeFace)) return false;
        int sz = resolution.size();
        int effW = activeFace.effectiveWidth(sz, thickness);
        int effH = activeFace.effectiveHeight(sz, thickness);
        PaintFace slot = storageFace(activeFace);
        int[] dst = facePixels.get(slot).clone();
        for (int y = 0; y < effH; y++) {
            Arrays.fill(dst, y * sz, y * sz + effW, 0x00000000);
        }
        facePixels.put(slot, dst);
        customizedFaces.add(slot);
        markAffectedFacesDirty(activeFace);
        return true;
    }

    /** Resets the active face to its procedural 25G default (or front-sampled edge solid for sides). */
    public boolean resetActiveFaceToDefault() {
        endStroke();
        if (!prepareAndPushUndo(activeFace)) return false;
        int sz = resolution.size();
        PaintFace slot = storageFace(activeFace);
        if (slot == PaintFace.FRONT) {
            facePixels.put(slot, PaintImageCodec.generateDefault25GFrontPixels(sz));
        } else if (slot == PaintFace.BACK) {
            facePixels.put(slot, PaintImageCodec.generateDefault25GBackPixels(sz));
        } else {
            int[] solid = new int[sz * sz];
            Arrays.fill(solid, 0xFF000000 | PaintImageCodec.sampleEdgeColorRgb(sz, facePixels.get(PaintFace.FRONT)));
            facePixels.put(slot, solid);
        }
        customizedFaces.add(slot);
        markAffectedFacesDirty(activeFace);
        return true;
    }

    /**
     * Copies the outer border strips of {@code FRONT} onto {@code TOP, BOTTOM, LEFT, RIGHT}
     * for seamless livery wrap-around, promoting to {@link PaintSideMode#INDEPENDENT_SIDES}.
     */
    public void wrapFrontEdgesToSides() {
        endStroke();
        Map<PaintFace, int[]> prevSides = new EnumMap<>(PaintFace.class);
        for (PaintFace side : SIDE_FACES) {
            prevSides.put(side, facePixels.get(side).clone());
        }
        pushUndoEntry(new UndoEntry(activeFace, sideMode, prevSides, copyCustomized()));

        sideMode = PaintSideMode.INDEPENDENT_SIDES;
        int sz = resolution.size();
        int[] front = facePixels.get(PaintFace.FRONT);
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
        markAllFacesDirty();
        setStatus("gui.hexie.free_paint.wrapped_sides", "");
    }

    /** Applies a square {@code sz x sz} extracted texture onto {@link #activeFace()}. */
    public boolean applyExtractedTexture(int[] argbPixels) {
        return applyExtractedTexture(activeFace, argbPixels);
    }

    public boolean applyExtractedTexture(PaintFace targetFace, int[] argbPixels) {
        endStroke();
        if (targetFace == null || argbPixels == null) return false;
        int sz = resolution.size();
        if (argbPixels.length != sz * sz) return false;
        if (!prepareAndPushUndo(targetFace)) return false;
        PaintFace slot = storageFace(targetFace);
        facePixels.put(slot, argbPixels.clone());
        customizedFaces.add(slot);
        markAffectedFacesDirty(targetFace);
        setStatus("gui.hexie.free_paint.extracted_ok", "");
        return true;
    }

    /** Applies an {@link ImageCropResampler.CropResult} onto {@link #activeFace()}. */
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
        if (!prepareAndPushUndo(targetFace)) return false;
        int sz = resolution.size();
        int effW = targetFace.effectiveWidth(sz, thickness);
        int effH = targetFace.effectiveHeight(sz, thickness);
        int maxW = Math.min(effW, crop.width());
        int maxH = Math.min(effH, crop.height());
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

    /** Cleanly nearest-neighbor resamples all 6 face buffers between {@code 16x16} and {@code 32x32}. */
    public void changeResolution(PaintResolution nextRes) {
        if (nextRes == null || nextRes == this.resolution) return;
        endStroke();
        int oldSize = this.resolution.size();
        int newSize = nextRes.size();
        for (PaintFace f : PaintFace.values()) {
            facePixels.put(f, ImageCropResampler.resampleNearest(facePixels.get(f), oldSize, oldSize, newSize, newSize));
        }
        this.resolution = nextRes;
        undoStack.clear();
        redoStack.clear();
        markAllFacesDirty();
    }

    /** Alias for {@link #changeResolution(PaintResolution)}. */
    public void switchResolution(PaintResolution nextRes) {
        changeResolution(nextRes);
    }

    // ---- Export to PanelConfig + Content-Addressed PNG Blobs ----

    /** Encodes active/customized faces to PNG, computes SHA-256 hashes & auto edge color. */
    public ExportedPanel exportConfig() throws IOException {
        return exportConfig(null, null);
    }

    /**
     * Encodes active/customized faces to PNG verbatim to {@code FreePaintScreen.buildEncodedConfig}:
     * {@code FRONT} is always encoded; {@code BACK} iff {@code INDEPENDENT && customized};
     * {@code TOP} iff {@code UNIFIED_SIDE} or ({@code INDEPENDENT_SIDES && customized});
     * {@code BOTTOM/LEFT/RIGHT} iff {@code INDEPENDENT_SIDES && customized}.
     */
    public ExportedPanel exportConfig(Predicate<String> serverKnowsHash,
                                      BiConsumer<String, byte[]> localBlobSink) throws IOException {
        int sz = resolution.size();
        Map<String, byte[]> allEncoded = new LinkedHashMap<>();

        String frontHash = encodeFaceBlob(sz, facePixels.get(PaintFace.FRONT), allEncoded, localBlobSink);

        String backHash = "";
        if (backMode == PaintBackMode.INDEPENDENT && customizedFaces.contains(PaintFace.BACK)) {
            backHash = encodeFaceBlob(sz, facePixels.get(PaintFace.BACK), allEncoded, localBlobSink);
        }

        String topHash = "";
        String bottomHash = "";
        String leftHash = "";
        String rightHash = "";
        if (sideMode == PaintSideMode.UNIFIED_SIDE) {
            topHash = encodeFaceBlob(sz, facePixels.get(PaintFace.TOP), allEncoded, localBlobSink);
        } else if (sideMode == PaintSideMode.INDEPENDENT_SIDES) {
            if (customizedFaces.contains(PaintFace.TOP)) {
                topHash = encodeFaceBlob(sz, facePixels.get(PaintFace.TOP), allEncoded, localBlobSink);
            }
            if (customizedFaces.contains(PaintFace.BOTTOM)) {
                bottomHash = encodeFaceBlob(sz, facePixels.get(PaintFace.BOTTOM), allEncoded, localBlobSink);
            }
            if (customizedFaces.contains(PaintFace.LEFT)) {
                leftHash = encodeFaceBlob(sz, facePixels.get(PaintFace.LEFT), allEncoded, localBlobSink);
            }
            if (customizedFaces.contains(PaintFace.RIGHT)) {
                rightHash = encodeFaceBlob(sz, facePixels.get(PaintFace.RIGHT), allEncoded, localBlobSink);
            }
        }

        int sampledEdge = PaintImageCodec.sampleEdgeColorRgb(sz, facePixels.get(PaintFace.FRONT));
        this.edgeColorRgb = sampledEdge;
        PanelConfig cfg = new PanelConfig(
                frontHash, backHash, resolution, backMode, sideMode,
                topHash, bottomHash, leftHash, rightHash,
                thickness, depthOffset, sampledEdge, presetId, presetName);

        Map<String, byte[]> dirtyBlobs = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> e : allEncoded.entrySet()) {
            if (serverKnowsHash == null || !serverKnowsHash.test(e.getKey())) {
                dirtyBlobs.put(e.getKey(), e.getValue());
            }
        }
        return new ExportedPanel(cfg, dirtyBlobs);
    }

    /** Prepares an {@link ExportedPanel} with assigned preset UUID and sanitized preset name. */
    public ExportedPanel exportForPresetSave(String requestedName, String fallbackDefaultName,
                                             Predicate<String> serverKnowsHash,
                                             BiConsumer<String, byte[]> localBlobSink) throws IOException {
        String trimmed = requestedName != null ? requestedName.trim() : this.presetName;
        if (trimmed.isEmpty()) {
            trimmed = (fallbackDefaultName != null && !fallbackDefaultName.isBlank())
                    ? fallbackDefaultName.trim() : "panel_preset";
        }
        String sanitized = PaintLimits.sanitizePresetName(trimmed);
        String targetId = (presetId != null && !presetId.isEmpty()
                && !presetId.endsWith(CrhPanelBinaryCodec.FILE_EXTENSION))
                ? presetId : UUID.randomUUID().toString();
        this.presetId = targetId;
        this.presetName = sanitized;
        ExportedPanel exported = exportConfig(serverKnowsHash, localBlobSink);
        return new ExportedPanel(exported.config().withPreset(targetId, sanitized), exported.dirtyPngBlobs());
    }

    // ---- .crhpanel & Share-Code Import / Export ----

    public CrhPanelBinaryCodec.PanelData toCrhPanelData(String name, String author) {
        return toCrhPanelData(name, author, DEFAULT_MOD_VERSION);
    }

    public CrhPanelBinaryCodec.PanelData toCrhPanelData(String name, String author, String modVersion) {
        int sz = resolution.size();
        Map<PaintFace, int[]> map = new EnumMap<>(PaintFace.class);
        map.put(PaintFace.FRONT, facePixels.get(PaintFace.FRONT).clone());
        if (backMode == PaintBackMode.INDEPENDENT && customizedFaces.contains(PaintFace.BACK)) {
            map.put(PaintFace.BACK, facePixels.get(PaintFace.BACK).clone());
        }
        if (sideMode == PaintSideMode.UNIFIED_SIDE) {
            map.put(PaintFace.TOP, facePixels.get(PaintFace.TOP).clone());
        } else if (sideMode == PaintSideMode.INDEPENDENT_SIDES) {
            for (PaintFace side : SIDE_FACES) {
                if (customizedFaces.contains(side)) {
                    map.put(side, facePixels.get(side).clone());
                }
            }
        }
        int sampledEdge = PaintImageCodec.sampleEdgeColorRgb(sz, facePixels.get(PaintFace.FRONT));
        String effectiveName = name != null ? name.trim() : this.presetName;
        String effectiveVer = (modVersion != null && !modVersion.isBlank()) ? modVersion.trim() : DEFAULT_MOD_VERSION;
        return new CrhPanelBinaryCodec.PanelData(
                CrhPanelType.FLAT_PANEL,
                resolution,
                thickness,
                depthOffset,
                backMode,
                sideMode,
                sampledEdge,
                map,
                effectiveName,
                author != null ? author : "",
                System.currentTimeMillis(),
                effectiveVer
        );
    }

    /** Builds a {@link CrhPanelBinaryCodec.PanelData} snapshot from a saved panel preset for quick export. */
    public static CrhPanelBinaryCodec.PanelData buildCrhPanelDataFromPreset(
            PaintPresetEntry entry, Function<String, byte[]> blobLookup, String fallbackAuthor) {
        if (entry == null || !entry.isFlatPanel()) {
            throw new IllegalArgumentException("Expected a flat-panel PaintPresetEntry");
        }
        PanelConfig cfg = entry.panelConfig();
        int sz = cfg.resolution().size();
        Map<PaintFace, int[]> map = new EnumMap<>(PaintFace.class);
        int[] front = decodeCachedPixels(cfg.frontHash(), sz, blobLookup);
        map.put(PaintFace.FRONT, front != null ? front : PaintImageCodec.generateDefault25GFrontPixels(sz));
        if (cfg.backMode() == PaintBackMode.INDEPENDENT && cfg.hasBackTexture()) {
            int[] back = decodeCachedPixels(cfg.backHash(), sz, blobLookup);
            map.put(PaintFace.BACK, back != null ? back : PaintImageCodec.generateDefault25GBackPixels(sz));
        }
        int edgeArgb = 0xFF000000 | (cfg.edgeColorRgb() & 0xFFFFFF);
        if (cfg.sideMode() == PaintSideMode.UNIFIED_SIDE && !cfg.topHash().isEmpty()) {
            int[] top = decodeCachedPixels(cfg.topHash(), sz, blobLookup);
            map.put(PaintFace.TOP, top != null ? top : solidBuffer(sz, edgeArgb));
        } else if (cfg.sideMode() == PaintSideMode.INDEPENDENT_SIDES) {
            for (PaintFace side : SIDE_FACES) {
                String h = cfg.rawHash(side);
                if (!h.isEmpty()) {
                    int[] spx = decodeCachedPixels(h, sz, blobLookup);
                    map.put(side, spx != null ? spx : solidBuffer(sz, edgeArgb));
                }
            }
        }
        String author = !entry.authorName().isEmpty() ? entry.authorName() : (fallbackAuthor != null ? fallbackAuthor : "");
        long ts = entry.updatedAtEpochMs() > 0L ? entry.updatedAtEpochMs() : System.currentTimeMillis();
        return new CrhPanelBinaryCodec.PanelData(
                CrhPanelType.FLAT_PANEL,
                cfg.resolution(),
                cfg.thickness(),
                cfg.depthOffset(),
                cfg.backMode(),
                cfg.sideMode(),
                cfg.edgeColorRgb(),
                map,
                entry.name(),
                author,
                ts,
                DEFAULT_MOD_VERSION
        );
    }

    /** Imports a decoded {@link CrhPanelBinaryCodec.PanelData} payload into this workspace verbatim. */
    public void importCrhPanelData(CrhPanelBinaryCodec.PanelData data) {
        if (data == null) return;
        endStroke();
        this.resolution = data.resolution();
        this.backMode = data.backMode();
        this.sideMode = data.sideMode();
        this.thickness = data.thickness();
        this.depthOffset = clampDepthOffsetForThickness(data.depthOffset(), this.thickness);
        this.edgeColorRgb = data.edgeColorRgb();
        this.presetId = "";
        if (!data.name().isEmpty()) {
            this.presetName = data.name();
        }

        int sz = this.resolution.size();
        customizedFaces.clear();

        int[] front = data.facePixels().get(PaintFace.FRONT);
        if (front != null && front.length == sz * sz) {
            facePixels.put(PaintFace.FRONT, front.clone());
            customizedFaces.add(PaintFace.FRONT);
        } else {
            facePixels.put(PaintFace.FRONT, PaintImageCodec.generateDefault25GFrontPixels(sz));
        }

        int[] back = data.facePixels().get(PaintFace.BACK);
        if (back != null && back.length == sz * sz) {
            facePixels.put(PaintFace.BACK, back.clone());
            customizedFaces.add(PaintFace.BACK);
        } else {
            facePixels.put(PaintFace.BACK, PaintImageCodec.generateDefault25GBackPixels(sz));
        }

        int edgeArgb = 0xFF000000 | (this.edgeColorRgb & 0xFFFFFF);
        for (PaintFace side : SIDE_FACES) {
            int[] spx = data.facePixels().get(side);
            if (spx != null && spx.length == sz * sz) {
                facePixels.put(side, spx.clone());
                customizedFaces.add(side);
            } else {
                facePixels.put(side, solidBuffer(sz, edgeArgb));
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
        CrhPanelBinaryCodec.PanelData data = toCrhPanelData(name, author);
        String requested = (name != null && !name.isBlank()) ? name : this.presetName;
        return library.savePanelToLibrary(libraryDir, data, requested);
    }

    public String exportShareCode(String name, String author) throws IOException {
        return CrhPanelBinaryCodec.encodeShareCode(CrhPanelBinaryCodec.encode(toCrhPanelData(name, author)).bytes());
    }

    public CrhPanelBinaryCodec.DecodeResult importFromFile(
            CrhPanelLibraryService library, Path file) throws IOException {
        if (library == null) throw new IllegalArgumentException("library is null");
        CrhPanelBinaryCodec.DecodeResult decoded = library.loadPanelFromFile(file);
        importCrhPanelData(decoded.panel());
        return decoded;
    }

    public CrhPanelBinaryCodec.DecodeResult importFromShareCode(String rawShareCode) throws IOException {
        CrhPanelBinaryCodec.DecodeResult decoded = CrhPanelBinaryCodec.decodeShareCode(rawShareCode);
        importCrhPanelData(decoded.panel());
        return decoded;
    }

    // ---- Internal Helpers ----

    /**
     * Checks writability, auto-promotes {@code AUTO_EDGE -> INDEPENDENT_SIDES} when painting a side face,
     * and records a lossless undo entry capturing pre-promotion state if promotion occurred.
     */
    private boolean prepareAndPushUndo(PaintFace face) {
        if (face == PaintFace.BACK && backMode != PaintBackMode.INDEPENDENT) {
            setStatus("gui.hexie.free_paint.back_readonly", "");
            return false;
        }
        if (face.isSide() && sideMode == PaintSideMode.AUTO_EDGE) {
            Map<PaintFace, int[]> prevSides = new EnumMap<>(PaintFace.class);
            for (PaintFace s : SIDE_FACES) {
                prevSides.put(s, facePixels.get(s).clone());
            }
            pushUndoEntry(new UndoEntry(activeFace, PaintSideMode.AUTO_EDGE, prevSides, copyCustomized()));

            int sz = resolution.size();
            int sampled = 0xFF000000 | PaintImageCodec.sampleEdgeColorRgb(sz, facePixels.get(PaintFace.FRONT));
            for (PaintFace s : SIDE_FACES) {
                if (!customizedFaces.contains(s)) {
                    facePixels.put(s, solidBuffer(sz, sampled));
                }
            }
            sideMode = PaintSideMode.INDEPENDENT_SIDES;
            activeFace = face;
            markAllFacesDirty();
            setStatus("gui.hexie.free_paint.side_auto_enabled", "");
            return true;
        }
        PaintFace slot = storageFace(face);
        Map<PaintFace, int[]> prev = new EnumMap<>(PaintFace.class);
        prev.put(slot, facePixels.get(slot).clone());
        pushUndoEntry(new UndoEntry(activeFace, sideMode, prev, copyCustomized()));
        activeFace = face;
        return true;
    }

    private void pushUndoEntry(UndoEntry entry) {
        if (undoStack.size() >= MAX_UNDO) {
            undoStack.removeLast();
        }
        undoStack.push(entry);
        redoStack.clear();
    }

    private Set<PaintFace> copyCustomized() {
        return customizedFaces.isEmpty() ? EnumSet.noneOf(PaintFace.class) : EnumSet.copyOf(customizedFaces);
    }

    private void markAffectedFacesDirty(PaintFace editedFace) {
        if (editedFace == PaintFace.FRONT) {
            dirtyFaces.add(PaintFace.FRONT);
            if (backMode == PaintBackMode.MIRROR_FRONT) {
                dirtyFaces.add(PaintFace.BACK);
            }
            if (sideMode == PaintSideMode.AUTO_EDGE) {
                dirtyFaces.add(PaintFace.TOP);
                dirtyFaces.add(PaintFace.BOTTOM);
                dirtyFaces.add(PaintFace.LEFT);
                dirtyFaces.add(PaintFace.RIGHT);
            }
        } else if (editedFace == PaintFace.BACK) {
            dirtyFaces.add(PaintFace.BACK);
        } else if (sideMode == PaintSideMode.UNIFIED_SIDE) {
            dirtyFaces.add(PaintFace.TOP);
            dirtyFaces.add(PaintFace.BOTTOM);
            dirtyFaces.add(PaintFace.LEFT);
            dirtyFaces.add(PaintFace.RIGHT);
        } else {
            dirtyFaces.add(editedFace);
        }
        revision++;
    }

    private void applyDabNoUndo(PaintFace face, int px, int py, int argb) {
        int sz = resolution.size();
        int effW = face.effectiveWidth(sz, thickness);
        int effH = face.effectiveHeight(sz, thickness);
        PaintFace slot = storageFace(face);
        int[] pixels = facePixels.get(slot);
        stampWithSymmetry(pixels, sz, effW, effH, px, py, argb);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
    }

    private void paintInterpolatedStrokeNoUndo(PaintFace face, int x0, int y0, int x1, int y1, int argb) {
        int sz = resolution.size();
        int effW = face.effectiveWidth(sz, thickness);
        int effH = face.effectiveHeight(sz, thickness);
        PaintFace slot = storageFace(face);
        int[] pixels = facePixels.get(slot);
        drawLineWithSymmetry(pixels, sz, effW, effH, x0, y0, x1, y1, argb);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
    }

    private void applyLinePreview(PaintFace face, int x0, int y0, int x1, int y1) {
        if (shapeBaseSnapshot == null) return;
        int sz = resolution.size();
        int effW = face.effectiveWidth(sz, thickness);
        int effH = face.effectiveHeight(sz, thickness);
        int[] dst = shapeBaseSnapshot.clone();
        drawLineWithSymmetry(dst, sz, effW, effH, x0, y0, x1, y1, currentColorArgb());
        PaintFace slot = storageFace(face);
        facePixels.put(slot, dst);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
    }

    private void applyRectPreview(PaintFace face, int x0, int y0, int x1, int y1) {
        if (shapeBaseSnapshot == null) return;
        int sz = resolution.size();
        int effW = face.effectiveWidth(sz, thickness);
        int effH = face.effectiveHeight(sz, thickness);
        int[] dst = shapeBaseSnapshot.clone();
        drawRectWithSymmetry(dst, sz, effW, effH, x0, y0, x1, y1, currentColorArgb());
        PaintFace slot = storageFace(face);
        facePixels.put(slot, dst);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
    }

    private void stampWithSymmetry(int[] pixels, int stride, int effW, int effH, int cx, int cy, int argb) {
        stampBrush(pixels, stride, effW, effH, cx, cy, argb);
        if (mirrorH) {
            stampBrush(pixels, stride, effW, effH, effW - 1 - cx, cy, argb);
        }
        if (mirrorV) {
            stampBrush(pixels, stride, effW, effH, cx, effH - 1 - cy, argb);
        }
        if (mirrorH && mirrorV) {
            stampBrush(pixels, stride, effW, effH, effW - 1 - cx, effH - 1 - cy, argb);
        }
    }

    private void stampBrush(int[] pixels, int stride, int effW, int effH, int cx, int cy, int argb) {
        if (brushSize <= 1) {
            if (cx >= 0 && cy >= 0 && cx < effW && cy < effH) {
                pixels[cy * stride + cx] = argb;
            }
            return;
        }
        int start = -(brushSize - 1) / 2;
        int end = start + brushSize - 1;
        for (int dy = start; dy <= end; dy++) {
            int y = cy + dy;
            if (y < 0 || y >= effH) continue;
            for (int dx = start; dx <= end; dx++) {
                int x = cx + dx;
                if (x >= 0 && x < effW) {
                    pixels[y * stride + x] = argb;
                }
            }
        }
    }

    private void drawLineWithSymmetry(int[] dst, int stride, int effW, int effH,
                                      int x0, int y0, int x1, int y1, int argb) {
        int dx = Math.abs(x1 - x0);
        int dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1;
        int sy = y0 < y1 ? 1 : -1;
        int err = dx - dy;
        int cx = x0;
        int cy = y0;
        while (true) {
            stampWithSymmetry(dst, stride, effW, effH, cx, cy, argb);
            if (cx == x1 && cy == y1) break;
            int e2 = 2 * err;
            if (e2 > -dy) {
                err -= dy;
                cx += sx;
            }
            if (e2 < dx) {
                err += dx;
                cy += sy;
            }
        }
    }

    private void drawRectWithSymmetry(int[] dst, int stride, int effW, int effH,
                                      int x0, int y0, int x1, int y1, int argb) {
        fillRect(dst, stride, effW, effH, x0, y0, x1, y1, argb);
        if (mirrorH) {
            fillRect(dst, stride, effW, effH, effW - 1 - x0, y0, effW - 1 - x1, y1, argb);
        }
        if (mirrorV) {
            fillRect(dst, stride, effW, effH, x0, effH - 1 - y0, x1, effH - 1 - y1, argb);
        }
        if (mirrorH && mirrorV) {
            fillRect(dst, stride, effW, effH, effW - 1 - x0, effH - 1 - y0, effW - 1 - x1, effH - 1 - y1, argb);
        }
    }

    private static void fillRect(int[] dst, int stride, int effW, int effH,
                                 int x0, int y0, int x1, int y1, int argb) {
        int minX = Math.max(0, Math.min(x0, x1));
        int maxX = Math.min(effW - 1, Math.max(x0, x1));
        int minY = Math.max(0, Math.min(y0, y1));
        int maxY = Math.min(effH - 1, Math.max(y0, y1));
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                dst[y * stride + x] = argb;
            }
        }
    }

    private static void floodFillPixels(int[] px, int stride, int effW, int effH,
                                        int sx, int sy, int replacement) {
        int target = px[sy * stride + sx];
        if (target == replacement) return;
        boolean[] visited = new boolean[stride * stride];
        Deque<Integer> q = new ArrayDeque<>();
        int startIdx = sy * stride + sx;
        visited[startIdx] = true;
        q.add(startIdx);
        while (!q.isEmpty()) {
            int idx = q.poll();
            if (px[idx] != target) continue;
            px[idx] = replacement;
            int x = idx % stride;
            int y = idx / stride;
            if (x > 0 && !visited[idx - 1] && px[idx - 1] == target) {
                visited[idx - 1] = true;
                q.add(idx - 1);
            }
            if (x + 1 < effW && !visited[idx + 1] && px[idx + 1] == target) {
                visited[idx + 1] = true;
                q.add(idx + 1);
            }
            if (y > 0 && !visited[idx - stride] && px[idx - stride] == target) {
                visited[idx - stride] = true;
                q.add(idx - stride);
            }
            if (y + 1 < effH && !visited[idx + stride] && px[idx + stride] == target) {
                visited[idx + stride] = true;
                q.add(idx + stride);
            }
        }
    }

    private void recordRecentColor(int rgb) {
        int masked = rgb & 0xFFFFFF;
        recentColors.remove(masked);
        recentColors.addFirst(masked);
        while (recentColors.size() > MAX_RECENT_COLORS) {
            recentColors.removeLast();
        }
    }

    private void setStatus(String langKey, String arg) {
        this.pendingStatus = new StatusHint(langKey, arg != null ? arg : "");
    }

    private static String encodeFaceBlob(int sz, int[] pixels, Map<String, byte[]> out,
                                         BiConsumer<String, byte[]> localBlobSink) throws IOException {
        byte[] png = PaintImageCodec.encodeArgbToPng(sz, pixels);
        String hash = PaintLimits.sha256Hex(png);
        if (localBlobSink != null) {
            localBlobSink.accept(hash, png);
        }
        out.putIfAbsent(hash, png);
        return hash;
    }

    private static int[] decodeCachedPixels(String hash, int targetSize, Function<String, byte[]> blobLookup) {
        if (blobLookup == null || hash == null || hash.isEmpty()) {
            return null;
        }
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

    private static int[] solidBuffer(int size, int argb) {
        int[] solid = new int[size * size];
        Arrays.fill(solid, argb);
        return solid;
    }

    public static float clampDepthOffsetForThickness(float offset, float thickness) {
        float maxAllowed = Math.max(0.0f, 16.0f - thickness);
        return PaintLimits.quantizeTenth(Math.max(PaintLimits.MIN_DEPTH_OFFSET, Math.min(maxAllowed, offset)));
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
