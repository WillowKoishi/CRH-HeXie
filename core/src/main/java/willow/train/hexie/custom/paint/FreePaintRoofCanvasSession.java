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
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintTypes.CrhPanelType;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;

/**
 * Pure-Java 17 stateful canvas session for the 3-zone / 9-slot Free Paint Roof Studio
 * ({@code FreePaintRoofStudioScreen}).
 *
 * <p>Preserves verbatim all original {@code FreePaintRoofScreen} behavior without any Minecraft,
 * Swing/AWT, OpenGL, or JOML dependency:</p>
 * <ul>
 *   <li>All 9 roof texture slots ({@link RoofPaintSlot}) organized into 6 logical {@link SurfaceGroup}s
 *       where wide surfaces ({@code CEILING}, {@code AC_DECK}, {@code CROWN}) transparently stitch
 *       {@code SIDE + MID} slots for seamless cross-region brush, eraser, line, rect, flood-fill,
 *       flip, and 3×3 cropped image import.</li>
 *   <li>All 6 tools ({@code BRUSH, ERASER, FILL, LINE, RECT, EYEDROPPER}), 12 authentic railway roof
 *       swatches, recent color history, configurable brush size ({@code 1..4}), and H/V symmetry toggles.</li>
 *   <li>36-step full-roof undo/redo stack (restoring both slot pixel buffers and customized-slot flags),
 *       16↔32 nearest-neighbor resolution resampling, 25G default slot reset ({@link RoofDefaultTextures}),
 *       and full parametric geometry state ({@code wallHeight 0..16}, {@code verticalOffset -8..+8},
 *       {@code gutterEnabled/gutterColorRgb}, {@code edgeColorRgb}, {@code previewAcCutout}).</li>
 *   <li>Dirty PNG + SHA-256 export to {@link RoofConfig} (encoding only customized slots) and lossless
 *       {@code .crhpanel} roof / {@code CRHP1:} share-code import/export via {@link CrhPanelBinaryCodec}
 *       and {@link CrhPanelLibraryService}.</li>
 * </ul>
 */
public final class FreePaintRoofCanvasSession {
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

    /** Logical editable roof surfaces; paired wide surfaces seamlessly stitch {@code SIDE + MID} slots. */
    public enum SurfaceGroup {
        WALL_OUTER(RoofPaintSlot.Zone.WALL, RoofPaintSlot.WALL_OUTER, null,
                "gui.hexie.free_paint_roof.surf.wall_outer"),
        WALL_INNER(RoofPaintSlot.Zone.WALL, RoofPaintSlot.WALL_INNER, null,
                "gui.hexie.free_paint_roof.surf.wall_inner"),
        EAVE_OUTER(RoofPaintSlot.Zone.EAVE, RoofPaintSlot.EAVE_OUTER, null,
                "gui.hexie.free_paint_roof.surf.eave_outer"),
        CEILING(RoofPaintSlot.Zone.EAVE, RoofPaintSlot.CEILING_SIDE, RoofPaintSlot.CEILING_MID,
                "gui.hexie.free_paint_roof.surf.ceiling"),
        AC_DECK(RoofPaintSlot.Zone.EAVE, RoofPaintSlot.AC_DECK_SIDE, RoofPaintSlot.AC_DECK_MID,
                "gui.hexie.free_paint_roof.surf.ac_deck"),
        CROWN(RoofPaintSlot.Zone.CROWN, RoofPaintSlot.CROWN_SIDE, RoofPaintSlot.CROWN_MID,
                "gui.hexie.free_paint_roof.surf.crown");

        private final RoofPaintSlot.Zone zone;
        private final RoofPaintSlot primary;
        private final RoofPaintSlot secondary;
        private final String langKey;

        SurfaceGroup(RoofPaintSlot.Zone zone, RoofPaintSlot primary, RoofPaintSlot secondary, String langKey) {
            this.zone = zone;
            this.primary = primary;
            this.secondary = secondary;
            this.langKey = langKey;
        }

        public RoofPaintSlot.Zone zone() { return zone; }
        public RoofPaintSlot primary() { return primary; }
        public RoofPaintSlot secondary() { return secondary; }
        public String langKey() { return langKey; }
        public boolean isStitched() { return secondary != null; }

        public static SurfaceGroup ofSlot(RoofPaintSlot slot) {
            if (slot == null) return CROWN;
            for (SurfaceGroup g : values()) {
                if (g.primary == slot || g.secondary == slot) {
                    return g;
                }
            }
            return CROWN;
        }

        /** Alias for {@link #ofSlot(RoofPaintSlot)}. */
        public static SurfaceGroup forSlot(RoofPaintSlot slot) {
            return ofSlot(slot);
        }
    }

    /** Exported content-addressed roof configuration plus PNG blobs not yet known to the server. */
    public record ExportedRoof(RoofConfig config, Map<String, byte[]> dirtyPngBlobs) {
        public ExportedRoof {
            config = config != null ? config : RoofConfig.DEFAULT;
            dirtyPngBlobs = dirtyPngBlobs == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(dirtyPngBlobs));
        }
    }

    /** Computed 2D stitched-canvas rectangle inside a viewport stage box. */
    public record Canvas2DRect(
            int x, int y, int width, int height,
            int cellSize, int stitchedW, int stitchedH, int seamRowY
    ) {}

    /** Pure-Java status hint emitted by session state transitions. */
    public record StatusHint(String langKey, String arg) {}

    private record UndoEntry(Map<RoofPaintSlot, int[]> snapshot, Set<RoofPaintSlot> customized) {}

    public static final int MAX_UNDO = 36;
    public static final int MIN_BRUSH_SIZE = 1;
    public static final int MAX_BRUSH_SIZE = 4;
    public static final int MAX_RECENT_COLORS = 12;
    public static final int DEFAULT_COLOR_RGB = 0x7B808A;
    public static final String DEFAULT_MOD_VERSION = "1.1.4";

    private static final int[] RAILWAY_SWATCHES = {
            0x1E5631, // 25G 绿皮车绿
            0xE6C229, // 25G 黄腰带
            0xB82424, // 25G 红皮红
            0xE27920, // 25G 雨檐橙
            0x1D4E89, // 25K/25T 蓝
            0xECEAE2, // 动车白
            0xEBE7DC, // 25G 内顶米白
            0x7B808A, // 车顶铁灰
            0x4C5057, // 空调舱深灰
            0xB8BDC4, // 银灰斜肩
            0x1A1D22, // 碳黑
            0xFFFFFF  // 纯白
    };

    private PaintResolution resolution = PaintResolution.RES_16;
    private float wallHeight = RoofConfig.DEFAULT_WALL_HEIGHT;
    private float verticalOffset = RoofConfig.DEFAULT_VERTICAL_OFFSET;
    private boolean gutterEnabled = true;
    private int gutterColorRgb = RoofConfig.DEFAULT_GUTTER_COLOR;
    private int edgeColorRgb = RoofConfig.DEFAULT_EDGE_COLOR;
    private String presetId = "";
    private String presetName = "";

    private final Map<RoofPaintSlot, int[]> slotPixels = new EnumMap<>(RoofPaintSlot.class);
    private final Set<RoofPaintSlot> customizedSlots = EnumSet.noneOf(RoofPaintSlot.class);
    private final Set<RoofPaintSlot> dirtySlots = EnumSet.allOf(RoofPaintSlot.class);

    private SurfaceGroup activeSurface = SurfaceGroup.CROWN;
    private Tool tool = Tool.BRUSH;
    private int currentColorRgb = DEFAULT_COLOR_RGB;
    private int brushSize = 1;
    private boolean mirrorH = false;
    private boolean mirrorV = false;
    private boolean view2DMode = false;
    private boolean previewAcCutout = false;
    private boolean showGrid = true;

    private final Deque<Integer> recentColors = new ArrayDeque<>();
    private final Deque<UndoEntry> undoStack = new ArrayDeque<>();
    private final Deque<UndoEntry> redoStack = new ArrayDeque<>();

    // Interactive 2D/3D stroke tracking
    private boolean strokeActive = false;
    private boolean externalUndoArmed = false;
    private SurfaceGroup strokeGroup = null;
    private RoofPaintSlot strokeSlot = null;
    private int lastPaintX = -1;
    private int lastPaintY = -1;
    private int shapeStartX = -1;
    private int shapeStartY = -1;
    private int shapeHoverX = -1;
    private int shapeHoverY = -1;
    private int[] shapeBasePrimary = null;
    private int[] shapeBaseSecondary = null;
    private boolean shapeBasePrimaryCustomized = false;
    private boolean shapeBaseSecondaryCustomized = false;

    private long revision = 1L;
    private StatusHint pendingStatus = null;

    public FreePaintRoofCanvasSession() {
        this(RoofConfig.DEFAULT, false, null);
    }

    public FreePaintRoofCanvasSession(RoofConfig initialConfig, Function<String, byte[]> blobLookup) {
        this(initialConfig, false, blobLookup);
    }

    public FreePaintRoofCanvasSession(RoofConfig initialConfig, boolean initialAcCutout,
                                      Function<String, byte[]> blobLookup) {
        this.previewAcCutout = initialAcCutout;
        loadConfig(initialConfig != null ? initialConfig : RoofConfig.DEFAULT, blobLookup);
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

    // ---- Workspace Load & Preset Load ----

    public void loadConfig(RoofConfig cfg, Function<String, byte[]> blobLookup) {
        RoofConfig safe = cfg != null ? cfg : RoofConfig.DEFAULT;
        this.resolution = safe.resolution();
        this.wallHeight = safe.wallHeight();
        this.verticalOffset = safe.verticalOffset();
        this.gutterEnabled = safe.gutterEnabled();
        this.gutterColorRgb = safe.gutterColorRgb();
        this.edgeColorRgb = safe.edgeColorRgb();
        this.presetId = safe.presetId();
        this.presetName = safe.presetName();

        int sz = this.resolution.size();
        customizedSlots.clear();
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            int[] decoded = decodeCachedPixels(safe.hash(slot), sz, blobLookup);
            if (decoded != null) {
                slotPixels.put(slot, decoded);
                customizedSlots.add(slot);
            } else {
                slotPixels.put(slot, RoofDefaultTextures.generateDefaultPixels(slot, sz));
            }
        }

        endStroke();
        undoStack.clear();
        redoStack.clear();
        markAllSlotsDirty();
    }

    public boolean loadPreset(PaintPresetEntry preset, Function<String, byte[]> blobLookup) {
        if (preset == null || !preset.isRoof() || preset.roofConfig() == null) {
            return false;
        }
        loadConfig(preset.roofConfig().withPreset(preset.id(), preset.name()), blobLookup);
        setStatus("gui.hexie.free_paint.preset_loaded", preset.name());
        return true;
    }

    // ---- State Getters & Mutators ----

    public PaintResolution resolution() { return resolution; }
    public int resolutionSize() { return resolution.size(); }
    public float wallHeight() { return wallHeight; }
    public float verticalOffset() { return verticalOffset; }
    public boolean isGutterEnabled() { return gutterEnabled; }
    public int gutterColorRgb() { return gutterColorRgb; }
    public int edgeColorRgb() { return edgeColorRgb; }
    public String presetId() { return presetId; }
    public String presetName() { return presetName; }
    public SurfaceGroup activeSurface() { return activeSurface; }
    public RoofPaintSlot.Zone activeZone() { return activeSurface.zone(); }
    public Tool tool() { return tool; }
    public int currentColorRgb() { return currentColorRgb; }
    public int currentColorArgb() { return 0xFF000000 | currentColorRgb; }
    public int brushSize() { return brushSize; }
    public boolean mirrorH() { return mirrorH; }
    public boolean mirrorV() { return mirrorV; }
    public boolean isView2DMode() { return view2DMode; }
    public boolean isPreviewAcCutout() { return previewAcCutout; }
    public boolean isShowGrid() { return showGrid; }
    public boolean isStrokeActive() { return strokeActive; }
    public SurfaceGroup strokeGroup() { return strokeGroup; }
    public RoofPaintSlot strokeSlot() { return strokeSlot; }
    public long revision() { return revision; }

    public boolean isSlotCustomized(RoofPaintSlot slot) {
        return slot != null && customizedSlots.contains(slot);
    }

    public Set<RoofPaintSlot> customizedSlots() {
        return Collections.unmodifiableSet(EnumSet.copyOf(customizedSlots));
    }

    /**
     * Selects a {@link SurfaceGroup}, automatically toggling {@link #isPreviewAcCutout()} on for
     * {@link SurfaceGroup#AC_DECK} and off for {@link SurfaceGroup#CROWN} verbatim to
     * {@code FreePaintRoofScreen.selectSurface}.
     */
    public void selectSurface(SurfaceGroup group) {
        if (group == null) return;
        this.activeSurface = group;
        if (group == SurfaceGroup.AC_DECK && !previewAcCutout) {
            previewAcCutout = true;
            revision++;
        } else if (group == SurfaceGroup.CROWN && previewAcCutout) {
            previewAcCutout = false;
            revision++;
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

    public void setMirrorH(boolean mirrorH) { this.mirrorH = mirrorH; }
    public void toggleMirrorH() { this.mirrorH = !this.mirrorH; }
    public void setMirrorV(boolean mirrorV) { this.mirrorV = mirrorV; }
    public void toggleMirrorV() { this.mirrorV = !this.mirrorV; }

    public void setView2DMode(boolean view2DMode) { this.view2DMode = view2DMode; }
    public void toggleView2DMode() { this.view2DMode = !this.view2DMode; }

    public void setPreviewAcCutout(boolean open) {
        if (this.previewAcCutout == open) return;
        this.previewAcCutout = open;
        revision++;
    }

    public void togglePreviewAcCutout() {
        setPreviewAcCutout(!this.previewAcCutout);
    }

    public void setShowGrid(boolean showGrid) { this.showGrid = showGrid; }
    public void toggleShowGrid() { this.showGrid = !this.showGrid; }

    public void setWallHeight(float height) {
        float clamped = RoofConfig.clampWallHeight(height);
        if (Float.compare(clamped, this.wallHeight) == 0) return;
        endStroke();
        this.wallHeight = clamped;
        revision++;
    }

    public void stepWallHeight(float delta) {
        setWallHeight(this.wallHeight + delta);
    }

    public void setVerticalOffset(float offset) {
        float clamped = RoofConfig.clampVerticalOffset(offset);
        if (Float.compare(clamped, this.verticalOffset) == 0) return;
        this.verticalOffset = clamped;
        revision++;
    }

    public void stepVerticalOffset(float delta) {
        setVerticalOffset(this.verticalOffset + delta);
    }

    public void resetVerticalOffset() {
        setVerticalOffset(0.0f);
    }

    public void setGutterEnabled(boolean enabled) {
        if (this.gutterEnabled == enabled) return;
        this.gutterEnabled = enabled;
        revision++;
    }

    public void toggleGutterEnabled() {
        setGutterEnabled(!this.gutterEnabled);
    }

    public void setGutterColorRgb(int rgb) {
        int masked = rgb & 0xFFFFFF;
        if (masked == this.gutterColorRgb) return;
        this.gutterColorRgb = masked;
        revision++;
    }

    public void setEdgeColorRgb(int rgb) {
        int masked = rgb & 0xFFFFFF;
        if (masked == this.edgeColorRgb) return;
        this.edgeColorRgb = masked;
        revision++;
    }

    public void setPresetId(String presetId) {
        this.presetId = presetId != null ? presetId.trim() : "";
    }

    public void setPresetName(String presetName) {
        this.presetName = PaintLimits.sanitizePresetName(presetName);
    }

    public StatusHint peekStatus() {
        return pendingStatus;
    }

    public StatusHint consumeStatus() {
        StatusHint out = pendingStatus;
        pendingStatus = null;
        return out;
    }

    /** Returns a lightweight {@link RoofConfig} reflecting current live geometry/colors for 3D previewing. */
    public RoofConfig livePreviewConfig() {
        return livePreviewConfig(Map.of());
    }

    public RoofConfig livePreviewConfig(Map<RoofPaintSlot, String> previewHashes) {
        return new RoofConfig(
                previewHashes != null ? previewHashes : Map.of(),
                resolution, wallHeight, verticalOffset,
                gutterEnabled, gutterColorRgb, edgeColorRgb,
                presetId, presetName);
    }

    // ---- Slot Pixels & Stitched Coordinate Mapping ----

    /** Returns a defensive copy of the {@code sz x sz} ARGB buffer for {@code slot}. */
    public int[] slotPixels(RoofPaintSlot slot) {
        RoofPaintSlot s = slot != null ? slot : RoofPaintSlot.CROWN_SIDE;
        return slotPixels.get(s).clone();
    }

    public int stitchedWidth() {
        return resolution.size();
    }

    public int primaryEffectiveH(SurfaceGroup group) {
        SurfaceGroup g = group != null ? group : activeSurface;
        return g.primary().effectiveHeight(resolution.size(), wallHeight);
    }

    public int secondaryEffectiveH(SurfaceGroup group) {
        SurfaceGroup g = group != null ? group : activeSurface;
        return g.secondary() != null ? g.secondary().effectiveHeight(resolution.size(), wallHeight) : 0;
    }

    public int stitchedHeight(SurfaceGroup group) {
        SurfaceGroup g = group != null ? group : activeSurface;
        return Math.max(1, primaryEffectiveH(g) + secondaryEffectiveH(g));
    }

    /** Converts a 3D hit's slot-local {@code py} into its owning {@link SurfaceGroup}'s stitched Y row. */
    public int toStitchedY(RoofPaintSlot slot, int localPy) {
        SurfaceGroup group = SurfaceGroup.ofSlot(slot);
        int sy = (slot == group.secondary()) ? (primaryEffectiveH(group) + localPy) : localPy;
        return clamp(sy, 0, stitchedHeight(group) - 1);
    }

    /** Reads a stitched pixel transparently across {@code primary (SIDE)} and {@code secondary (MID)}. */
    public int getStitchedPixel(SurfaceGroup group, int sx, int sy) {
        SurfaceGroup g = group != null ? group : activeSurface;
        int sz = resolution.size();
        int h1 = primaryEffectiveH(g);
        int x = clamp(sx, 0, sz - 1);
        if (sy < h1 || g.secondary() == null) {
            int y = clamp(sy, 0, sz - 1);
            return slotPixels.get(g.primary())[y * sz + x];
        }
        int y2 = clamp(sy - h1, 0, sz - 1);
        return slotPixels.get(g.secondary())[y2 * sz + x];
    }

    /** Writes a stitched pixel transparently across {@code primary (SIDE)} and {@code secondary (MID)}. */
    public void setStitchedPixel(SurfaceGroup group, int sx, int sy, int argb) {
        SurfaceGroup g = group != null ? group : activeSurface;
        int sz = resolution.size();
        if (sx < 0 || sx >= sz) return;
        int h1 = primaryEffectiveH(g);
        if (sy >= 0 && sy < h1) {
            slotPixels.get(g.primary())[sy * sz + sx] = argb;
            customizedSlots.add(g.primary());
            markSlotDirty(g.primary());
        } else if (g.secondary() != null) {
            int y2 = sy - h1;
            int h2 = g.secondary().effectiveHeight(sz, wallHeight);
            if (y2 >= 0 && y2 < h2) {
                slotPixels.get(g.secondary())[y2 * sz + sx] = argb;
                customizedSlots.add(g.secondary());
                markSlotDirty(g.secondary());
            }
        }
    }

    public Set<RoofPaintSlot> peekDirtySlots() {
        return dirtySlots.isEmpty() ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(dirtySlots));
    }

    public Set<RoofPaintSlot> consumeDirtySlots() {
        if (dirtySlots.isEmpty()) return Set.of();
        Set<RoofPaintSlot> out = EnumSet.copyOf(dirtySlots);
        dirtySlots.clear();
        return out;
    }

    public void markSlotDirty(RoofPaintSlot slot) {
        if (slot != null) {
            dirtySlots.add(slot);
            revision++;
        }
    }

    public void markAllSlotsDirty() {
        dirtySlots.addAll(Arrays.asList(RoofPaintSlot.values()));
        revision++;
    }

    // ---- 2D Stitched Canvas Layout & Hit-Test ----

    public Canvas2DRect compute2DCanvasRect(int viewX, int viewY, int viewW, int viewH) {
        return compute2DCanvasRect(viewX, viewY, viewW, viewH, 8);
    }

    public Canvas2DRect compute2DCanvasRect(int viewX, int viewY, int viewW, int viewH, int pad) {
        int sz = resolution.size();
        int totalH = stitchedHeight(activeSurface);
        int cell = Math.max(2, Math.min((viewW - pad * 2) / sz, (viewH - pad * 2) / totalH));
        int cw = cell * sz;
        int ch = cell * totalH;
        int cx0 = viewX + (viewW - cw) / 2;
        int cy0 = viewY + (viewH - ch) / 2;
        int seamRow = activeSurface.isStitched() ? primaryEffectiveH(activeSurface) : -1;
        return new Canvas2DRect(cx0, cy0, cw, ch, cell, sz, totalH, seamRow);
    }

    public int[] pick2DStitchedPixel(double localX, double localY, Canvas2DRect rect) {
        if (rect == null || !Double.isFinite(localX) || !Double.isFinite(localY)
                || rect.cellSize() <= 0 || rect.width() <= 0 || rect.height() <= 0
                || rect.stitchedW() <= 0 || rect.stitchedH() <= 0) {
            return null;
        }
        if (!(localX >= rect.x() && localX < rect.x() + rect.width()
                && localY >= rect.y() && localY < rect.y() + rect.height())) {
            return null;
        }
        int px = clamp((int) ((localX - rect.x()) / rect.cellSize()), 0, rect.stitchedW() - 1);
        int py = clamp((int) ((localY - rect.y()) / rect.cellSize()), 0, rect.stitchedH() - 1);
        return new int[]{px, py};
    }

    // ---- Undo / Redo (36-step) ----

    public boolean canUndo() { return !undoStack.isEmpty(); }
    public boolean canRedo() { return !redoStack.isEmpty(); }
    public int undoCount() { return undoStack.size(); }
    public int redoCount() { return redoStack.size(); }

    public boolean undo() {
        if (undoStack.isEmpty()) return false;
        endStroke();
        redoStack.push(captureSnapshot());
        UndoEntry prev = undoStack.pop();
        restoreSnapshot(prev);
        return true;
    }

    public boolean redo() {
        if (redoStack.isEmpty()) return false;
        endStroke();
        undoStack.push(captureSnapshot());
        UndoEntry next = redoStack.pop();
        restoreSnapshot(next);
        return true;
    }

    // ---- Interactive Stitched 2D & 3D Painting ----

    /**
     * Primes a manual undo checkpoint for {@link Tool#BRUSH} or {@link Tool#ERASER} so subsequent
     * programmatic paint calls coalesce into one undo step until {@link #endStroke()}.
     * Returns {@code false} (no-op) for non-stroke tools ({@code FILL}, {@code LINE}, {@code RECT}, {@code EYEDROPPER}).
     */
    public boolean beginStroke() {
        return beginStroke(activeSurface);
    }

    public boolean beginStroke(SurfaceGroup group) {
        endStroke();
        if (group == null) return false;
        if (tool != Tool.BRUSH && tool != Tool.ERASER) {
            return false;
        }
        pushUndoSnapshot();
        activeSurface = group;
        strokeActive = true;
        externalUndoArmed = true;
        strokeGroup = group;
        strokeSlot = group.primary();
        lastPaintX = -1;
        lastPaintY = -1;
        return true;
    }

    /** Begins an interactive stitched 2D stroke on {@code group} at stitched coordinate {@code (sx, sy)}. */
    public boolean beginStitchedStroke(SurfaceGroup group, int sx, int sy) {
        endStroke();
        if (group == null) return false;
        int sz = resolution.size();
        int totalH = stitchedHeight(group);
        if (sx < 0 || sx >= sz || sy < 0 || sy >= totalH) return false;

        this.activeSurface = group;
        this.externalUndoArmed = false;

        if (tool == Tool.EYEDROPPER) {
            pickColorStitched(group, sx, sy, true);
            endStroke();
            return true;
        }
        if (tool == Tool.FILL) {
            return floodFillStitched(group, sx, sy);
        }

        pushUndoSnapshot();
        this.strokeGroup = group;
        this.strokeSlot = (group.isStitched() && sy >= primaryEffectiveH(group))
                ? group.secondary() : group.primary();
        int paintArgb = tool == Tool.ERASER ? 0x00000000 : currentColorArgb();

        if (tool == Tool.LINE || tool == Tool.RECT) {
            this.shapeStartX = sx;
            this.shapeStartY = sy;
            this.shapeHoverX = sx;
            this.shapeHoverY = sy;
            captureShapeBase(group);
            this.strokeActive = true;
            if (tool == Tool.LINE) {
                drawLineStitchedWithSymmetry(group, sx, sy, sx, sy, paintArgb);
            } else {
                drawRectStitchedWithSymmetry(group, sx, sy, sx, sy, paintArgb);
            }
            return true;
        }

        this.strokeActive = (tool == Tool.BRUSH || tool == Tool.ERASER);
        stampStitchedWithSymmetry(group, sx, sy, paintArgb);
        this.lastPaintX = sx;
        this.lastPaintY = sy;
        return true;
    }

    /** Continues an interactive stitched 2D stroke drag on {@code group} at stitched {@code (sx, sy)}. */
    public boolean continueStitchedStroke(SurfaceGroup group, int sx, int sy) {
        if (!strokeActive || group == null) return false;
        int sz = resolution.size();
        int totalH = stitchedHeight(group);
        if (sx < 0 || sx >= sz || sy < 0 || sy >= totalH) return false;

        int paintArgb = tool == Tool.ERASER ? 0x00000000 : currentColorArgb();

        if (tool == Tool.LINE || tool == Tool.RECT) {
            if (group != strokeGroup) {
                return false;
            }
            if (sx == shapeHoverX && sy == shapeHoverY) {
                return false;
            }
            this.shapeHoverX = sx;
            this.shapeHoverY = sy;
            restoreShapeBase(group);
            if (tool == Tool.LINE) {
                drawLineStitchedWithSymmetry(group, shapeStartX, shapeStartY, sx, sy, paintArgb);
            } else {
                drawRectStitchedWithSymmetry(group, shapeStartX, shapeStartY, sx, sy, paintArgb);
            }
            return true;
        }

        if (tool != Tool.BRUSH && tool != Tool.ERASER) {
            return false;
        }
        if (group != strokeGroup) {
            this.activeSurface = group;
            this.strokeGroup = group;
            this.lastPaintX = -1;
            this.lastPaintY = -1;
        }
        this.strokeSlot = (group.isStitched() && sy >= primaryEffectiveH(group))
                ? group.secondary() : group.primary();
        if (lastPaintX >= 0 && lastPaintY >= 0) {
            drawLineStitchedWithSymmetry(group, lastPaintX, lastPaintY, sx, sy, paintArgb);
        } else {
            stampStitchedWithSymmetry(group, sx, sy, paintArgb);
        }
        this.lastPaintX = sx;
        this.lastPaintY = sy;
        return true;
    }

    /**
     * Begins an interactive 3D direct-paint stroke on a picked {@code (slot, localPx, localPy)},
     * transparently mapping into the owning {@link SurfaceGroup}'s stitched {@code SIDE+MID} space.
     */
    public boolean begin3DStroke(RoofPaintSlot slot, int localPx, int localPy) {
        endStroke();
        if (!isValidSlotCoord(slot, localPx, localPy)) return false;
        SurfaceGroup group = SurfaceGroup.ofSlot(slot);
        int sy = toStitchedY(slot, localPy);
        boolean ok = beginStitchedStroke(group, localPx, sy);
        if (ok) {
            this.strokeSlot = slot;
        }
        return ok;
    }

    /**
     * Continues an interactive 3D direct-paint stroke on a picked {@code (slot, localPx, localPy)}.
     * Cross-seam drags between {@code SIDE} and {@code MID} of the same {@link SurfaceGroup} stay
     * continuous for ALL tools (including cross-region {@code LINE} and {@code RECT}); dragging
     * {@code BRUSH}/{@code ERASER} onto a different {@link SurfaceGroup} cleanly breaks interpolation.
     */
    public boolean continue3DStroke(RoofPaintSlot slot, int localPx, int localPy) {
        if (!strokeActive || !isValidSlotCoord(slot, localPx, localPy)) return false;
        SurfaceGroup group = SurfaceGroup.ofSlot(slot);
        int sy = toStitchedY(slot, localPy);
        boolean ok = continueStitchedStroke(group, localPx, sy);
        if (ok) {
            this.strokeSlot = slot;
        }
        return ok;
    }

    public void endStroke() {
        strokeActive = false;
        externalUndoArmed = false;
        strokeGroup = null;
        strokeSlot = null;
        lastPaintX = -1;
        lastPaintY = -1;
        shapeStartX = -1;
        shapeStartY = -1;
        shapeHoverX = -1;
        shapeHoverY = -1;
        shapeBasePrimary = null;
        shapeBaseSecondary = null;
        shapeBasePrimaryCustomized = false;
        shapeBaseSecondaryCustomized = false;
    }

    /** Programmatic / headless paint entry point on stitched coordinates. */
    public boolean paintStitchedAt(SurfaceGroup group, int sx, int sy) {
        if (group == null) return false;
        int sz = resolution.size();
        int totalH = stitchedHeight(group);
        if (sx < 0 || sx >= sz || sy < 0 || sy >= totalH) return false;

        this.activeSurface = group;
        if (tool == Tool.EYEDROPPER) {
            return pickColorStitched(group, sx, sy, true);
        }
        if (tool == Tool.FILL) {
            return floodFillStitched(group, sx, sy);
        }
        if (tool == Tool.LINE || tool == Tool.RECT) {
            return commitStitchedShape(group, tool, sx, sy, sx, sy);
        }

        int argb = tool == Tool.ERASER ? 0x00000000 : currentColorArgb();
        if (externalUndoArmed && strokeActive) {
            if (strokeGroup != group) {
                strokeGroup = group;
                lastPaintX = -1;
                lastPaintY = -1;
            }
            if (lastPaintX >= 0 && lastPaintY >= 0) {
                drawLineStitchedWithSymmetry(group, lastPaintX, lastPaintY, sx, sy, argb);
            } else {
                stampStitchedWithSymmetry(group, sx, sy, argb);
            }
            lastPaintX = sx;
            lastPaintY = sy;
            return true;
        }
        if (strokeActive) {
            endStroke();
        }
        pushUndoSnapshot();
        stampStitchedWithSymmetry(group, sx, sy, argb);
        return true;
    }

    /** Programmatic / headless paint entry point on slot-local coordinates. */
    public boolean paintSlotAt(RoofPaintSlot slot, int localPx, int localPy) {
        if (!isValidSlotCoord(slot, localPx, localPy)) return false;
        return paintStitchedAt(SurfaceGroup.ofSlot(slot), localPx, toStitchedY(slot, localPy));
    }

    /** Commits a cross-region stitched {@link Tool#LINE} or {@link Tool#RECT} on {@link #activeSurface()}. */
    public boolean commitStitchedShape(Tool shapeTool, int x0, int y0, int x1, int y1) {
        return commitStitchedShape(activeSurface, shapeTool, x0, y0, x1, y1);
    }

    /** Commits a cross-region stitched {@link Tool#LINE} or {@link Tool#RECT} on {@code group}. */
    public boolean commitStitchedShape(SurfaceGroup group, Tool shapeTool, int x0, int y0, int x1, int y1) {
        endStroke();
        if (group == null || (shapeTool != Tool.LINE && shapeTool != Tool.RECT)) {
            return false;
        }
        int sz = resolution.size();
        int totalH = stitchedHeight(group);
        if (x0 < 0 || x0 >= sz || y0 < 0 || y0 >= totalH
                || x1 < 0 || x1 >= sz || y1 < 0 || y1 >= totalH) {
            return false;
        }
        pushUndoSnapshot();
        this.activeSurface = group;
        int col = currentColorArgb();
        if (shapeTool == Tool.LINE) {
            drawLineStitchedWithSymmetry(group, x0, y0, x1, y1, col);
        } else {
            drawRectStitchedWithSymmetry(group, x0, y0, x1, y1, col);
        }
        return true;
    }

    /**
     * 4-connected BFS flood fill across the entire stitched {@code SIDE+MID} region of {@code group},
     * seamlessly crossing the seam between {@code primary} and {@code secondary}.
     */
    public boolean floodFillStitched(SurfaceGroup group, int startX, int startY) {
        endStroke();
        if (group == null) return false;
        int sz = resolution.size();
        int totalH = stitchedHeight(group);
        if (startX < 0 || startX >= sz || startY < 0 || startY >= totalH) return false;

        int replacement = currentColorArgb();
        int target = getStitchedPixel(group, startX, startY);
        if (target == replacement) {
            this.activeSurface = group;
            return false;
        }
        pushUndoSnapshot();
        this.activeSurface = group;
        boolean[][] visited = new boolean[totalH][sz];
        Deque<int[]> q = new ArrayDeque<>();
        q.add(new int[]{startX, startY});
        visited[startY][startX] = true;
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!q.isEmpty()) {
            int[] p = q.poll();
            int x = p[0];
            int y = p[1];
            setStitchedPixel(group, x, y, replacement);
            for (int[] d : dirs) {
                int nx = x + d[0];
                int ny = y + d[1];
                if (nx >= 0 && nx < sz && ny >= 0 && ny < totalH && !visited[ny][nx]
                        && getStitchedPixel(group, nx, ny) == target) {
                    visited[ny][nx] = true;
                    q.add(new int[]{nx, ny});
                }
            }
        }
        return true;
    }

    public boolean floodFillSlot(RoofPaintSlot slot, int localPx, int localPy) {
        endStroke();
        if (!isValidSlotCoord(slot, localPx, localPy)) return false;
        return floodFillStitched(SurfaceGroup.ofSlot(slot), localPx, toStitchedY(slot, localPy));
    }

    public boolean pickColorStitched(SurfaceGroup group, int sx, int sy) {
        return pickColorStitched(group, sx, sy, false);
    }

    public boolean pickColorStitched(SurfaceGroup group, int sx, int sy, boolean switchToBrush) {
        if (group == null) return false;
        int sz = resolution.size();
        int totalH = stitchedHeight(group);
        if (sx < 0 || sx >= sz || sy < 0 || sy >= totalH) return false;
        int c = getStitchedPixel(group, sx, sy);
        if (((c >>> 24) & 0xFF) == 0) {
            return false;
        }
        this.currentColorRgb = c & 0xFFFFFF;
        recordRecentColor(this.currentColorRgb);
        if (switchToBrush && this.tool != Tool.BRUSH) {
            endStroke();
            this.tool = Tool.BRUSH;
        }
        return true;
    }

    public boolean pickColorSlot(RoofPaintSlot slot, int localPx, int localPy) {
        return pickColorSlot(slot, localPx, localPy, false);
    }

    public boolean pickColorSlot(RoofPaintSlot slot, int localPx, int localPy, boolean switchToBrush) {
        if (!isValidSlotCoord(slot, localPx, localPy)) return false;
        return pickColorStitched(SurfaceGroup.ofSlot(slot), localPx, toStitchedY(slot, localPy), switchToBrush);
    }

    // ---- Transforms, Reset, Texture Extract, Crop Import & Resolution ----

    /** Horizontally flips the active {@link SurfaceGroup}'s entire stitched {@code SIDE+MID} canvas. */
    public void flipHorizontal() {
        endStroke();
        pushUndoSnapshot();
        int w = resolution.size();
        int h = stitchedHeight(activeSurface);
        int[] snap = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                snap[y * w + x] = getStitchedPixel(activeSurface, x, y);
            }
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                setStitchedPixel(activeSurface, x, y, snap[y * w + (w - 1 - x)]);
            }
        }
    }

    /** Vertically flips the active {@link SurfaceGroup}'s entire stitched {@code SIDE+MID} canvas across the seam. */
    public void flipVertical() {
        endStroke();
        pushUndoSnapshot();
        int w = resolution.size();
        int h = stitchedHeight(activeSurface);
        int[] snap = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                snap[y * w + x] = getStitchedPixel(activeSurface, x, y);
            }
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                setStitchedPixel(activeSurface, x, y, snap[(h - 1 - y) * w + x]);
            }
        }
    }

    /** Rotates the active {@link SurfaceGroup}'s primary (and optional secondary) slot buffer 90° clockwise. */
    public void rotate90CW() {
        endStroke();
        pushUndoSnapshot();
        rotateSlot90CW(activeSurface.primary());
        if (activeSurface.secondary() != null) {
            rotateSlot90CW(activeSurface.secondary());
        }
    }

    /** Alias for {@link #rotate90CW()}. */
    public void rotate90() {
        rotate90CW();
    }

    /** Clears the active {@link SurfaceGroup}'s stitched region to fully transparent ({@code 0x00000000}). */
    public void clearActiveGroup() {
        endStroke();
        pushUndoSnapshot();
        int w = resolution.size();
        int h = stitchedHeight(activeSurface);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                setStitchedPixel(activeSurface, x, y, 0x00000000);
            }
        }
    }

    /**
     * Resets the active {@link SurfaceGroup}'s slot(s) back to procedural 25G roof defaults and removes
     * them from {@link #customizedSlots()} verbatim to {@code FreePaintRoofScreen}.
     */
    public void resetActiveGroupToDefault() {
        endStroke();
        pushUndoSnapshot();
        int sz = resolution.size();
        slotPixels.put(activeSurface.primary(), RoofDefaultTextures.generateDefaultPixels(activeSurface.primary(), sz));
        customizedSlots.remove(activeSurface.primary());
        markSlotDirty(activeSurface.primary());
        if (activeSurface.secondary() != null) {
            slotPixels.put(activeSurface.secondary(),
                    RoofDefaultTextures.generateDefaultPixels(activeSurface.secondary(), sz));
            customizedSlots.remove(activeSurface.secondary());
            markSlotDirty(activeSurface.secondary());
        }
        setStatus("gui.hexie.free_paint_roof.reset_done", "");
    }

    /** Applies an extracted {@code sz x sz} carriage texture to the active {@link SurfaceGroup}'s slot(s). */
    public boolean applyExtractedTexture(int[] argbPixels) {
        return applyExtractedTexture(activeSurface, argbPixels);
    }

    public boolean applyExtractedTexture(SurfaceGroup targetGroup, int[] argbPixels) {
        endStroke();
        if (targetGroup == null || argbPixels == null) return false;
        int sz = resolution.size();
        if (argbPixels.length != sz * sz) return false;
        pushUndoSnapshot();
        slotPixels.put(targetGroup.primary(), argbPixels.clone());
        customizedSlots.add(targetGroup.primary());
        markSlotDirty(targetGroup.primary());
        if (targetGroup.secondary() != null) {
            slotPixels.put(targetGroup.secondary(), argbPixels.clone());
            customizedSlots.add(targetGroup.secondary());
            markSlotDirty(targetGroup.secondary());
        }
        setStatus("gui.hexie.free_paint.extracted_ok", "");
        return true;
    }

    /** Applies a cropped 3×3 import result seamlessly across the stitched {@code SIDE+MID} region. */
    public boolean applyImportedCrop(ImageCropResampler.CropResult crop) {
        return applyImportedCrop(activeSurface, crop);
    }

    public boolean applyImportedCrop(SurfaceGroup targetGroup, ImageCropResampler.CropResult crop) {
        endStroke();
        if (targetGroup == null || crop == null || crop.argbPixels() == null
                || crop.width() <= 0 || crop.height() <= 0
                || crop.argbPixels().length < (long) crop.width() * crop.height()) {
            return false;
        }
        pushUndoSnapshot();
        int sz = resolution.size();
        int totalH = stitchedHeight(targetGroup);
        int maxW = Math.min(sz, crop.width());
        int maxH = Math.min(totalH, crop.height());
        int[] srcPixels = crop.argbPixels();
        for (int y = 0; y < maxH; y++) {
            for (int x = 0; x < maxW; x++) {
                int src = srcPixels[y * crop.width() + x];
                int outCol = crop.compositeAlpha()
                        ? ImageCropResampler.compositeOverArgb(getStitchedPixel(targetGroup, x, y), src)
                        : src;
                setStitchedPixel(targetGroup, x, y, outCol);
            }
        }
        setStatus("gui.hexie.free_paint.imported_ok", "");
        return true;
    }

    /** Cleanly nearest-neighbor resamples all 9 slot buffers between {@code 16x16} and {@code 32x32}. */
    public void changeResolution(PaintResolution nextRes) {
        if (nextRes == null || nextRes == this.resolution) return;
        endStroke();
        int oldSz = this.resolution.size();
        int newSz = nextRes.size();
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            slotPixels.put(slot, ImageCropResampler.resampleNearest(slotPixels.get(slot), oldSz, oldSz, newSz, newSz));
        }
        this.resolution = nextRes;
        undoStack.clear();
        redoStack.clear();
        markAllSlotsDirty();
    }

    /** Alias for {@link #changeResolution(PaintResolution)}. */
    public void switchResolution(PaintResolution nextRes) {
        changeResolution(nextRes);
    }

    // ---- Export to RoofConfig + Content-Addressed PNG Blobs ----

    public ExportedRoof exportConfig() throws IOException {
        return exportConfig(null, null);
    }

    /**
     * Encodes ONLY customized roof slots to PNG verbatim to {@code FreePaintRoofScreen.buildEncodedConfig},
     * computing SHA-256 hashes and collecting blobs absent from {@code serverKnowsHash}.
     */
    public ExportedRoof exportConfig(Predicate<String> serverKnowsHash,
                                     BiConsumer<String, byte[]> localBlobSink) throws IOException {
        int sz = resolution.size();
        EnumMap<RoofPaintSlot, String> hashes = new EnumMap<>(RoofPaintSlot.class);
        Map<String, byte[]> dirtyBlobs = new LinkedHashMap<>();

        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            if (!customizedSlots.contains(slot)) continue;
            int[] px = slotPixels.get(slot);
            byte[] png = PaintImageCodec.encodeArgbToPng(sz, px);
            String hash = PaintLimits.sha256Hex(png);
            hashes.put(slot, hash);
            if (localBlobSink != null) {
                localBlobSink.accept(hash, png);
            }
            if (serverKnowsHash == null || !serverKnowsHash.test(hash)) {
                dirtyBlobs.putIfAbsent(hash, png);
            }
        }

        RoofConfig cfg = new RoofConfig(
                hashes, resolution, wallHeight, verticalOffset,
                gutterEnabled, gutterColorRgb, edgeColorRgb,
                presetId, presetName);
        return new ExportedRoof(cfg, dirtyBlobs);
    }

    public ExportedRoof exportForPresetSave(String requestedName, String fallbackDefaultName,
                                            Predicate<String> serverKnowsHash,
                                            BiConsumer<String, byte[]> localBlobSink) throws IOException {
        String trimmed = requestedName != null ? requestedName.trim() : this.presetName;
        if (trimmed.isEmpty()) {
            trimmed = (fallbackDefaultName != null && !fallbackDefaultName.isBlank())
                    ? fallbackDefaultName.trim() : "roof_preset";
        }
        String sanitized = PaintLimits.sanitizePresetName(trimmed);
        String targetId = (presetId != null && !presetId.isEmpty()
                && !presetId.endsWith(CrhPanelBinaryCodec.FILE_EXTENSION))
                ? presetId : UUID.randomUUID().toString();
        this.presetId = targetId;
        this.presetName = sanitized;
        ExportedRoof exported = exportConfig(serverKnowsHash, localBlobSink);
        return new ExportedRoof(exported.config().withPreset(targetId, sanitized), exported.dirtyPngBlobs());
    }

    // ---- .crhpanel Roof & Share-Code Import / Export ----

    public CrhPanelBinaryCodec.RoofData toCrhRoofData(String name, String author) {
        return toCrhRoofData(name, author, DEFAULT_MOD_VERSION);
    }

    public CrhPanelBinaryCodec.RoofData toCrhRoofData(String name, String author, String modVersion) {
        EnumMap<RoofPaintSlot, int[]> copy = new EnumMap<>(RoofPaintSlot.class);
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            copy.put(slot, slotPixels.get(slot).clone());
        }
        String effectiveName = (name != null && !name.isBlank()) ? name.trim() : this.presetName;
        String effectiveVer = (modVersion != null && !modVersion.isBlank()) ? modVersion.trim() : DEFAULT_MOD_VERSION;
        return new CrhPanelBinaryCodec.RoofData(
                CrhPanelType.ROOF_PANEL,
                resolution,
                wallHeight,
                verticalOffset,
                gutterEnabled,
                gutterColorRgb,
                edgeColorRgb,
                copy,
                effectiveName,
                author != null ? author : "",
                System.currentTimeMillis(),
                effectiveVer
        );
    }

    /** Builds a {@link CrhPanelBinaryCodec.RoofData} snapshot from a saved roof preset for quick export. */
    public static CrhPanelBinaryCodec.RoofData buildCrhRoofDataFromPreset(
            PaintPresetEntry entry, Function<String, byte[]> blobLookup, String fallbackAuthor) {
        if (entry == null || !entry.isRoof() || entry.roofConfig() == null) {
            throw new IllegalArgumentException("Expected a roof PaintPresetEntry");
        }
        RoofConfig rc = entry.roofConfig();
        int sz = rc.resolution().size();
        EnumMap<RoofPaintSlot, int[]> map = new EnumMap<>(RoofPaintSlot.class);
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            int[] decoded = decodeCachedPixels(rc.hash(slot), sz, blobLookup);
            map.put(slot, decoded != null ? decoded : RoofDefaultTextures.generateDefaultPixels(slot, sz));
        }
        String author = !entry.authorName().isEmpty() ? entry.authorName() : (fallbackAuthor != null ? fallbackAuthor : "");
        long ts = entry.updatedAtEpochMs() > 0L ? entry.updatedAtEpochMs() : System.currentTimeMillis();
        return new CrhPanelBinaryCodec.RoofData(
                CrhPanelType.ROOF_PANEL,
                rc.resolution(),
                rc.wallHeight(),
                rc.verticalOffset(),
                rc.gutterEnabled(),
                rc.gutterColorRgb(),
                rc.edgeColorRgb(),
                map,
                entry.name(),
                author,
                ts,
                DEFAULT_MOD_VERSION
        );
    }

    /** Imports a decoded {@link CrhPanelBinaryCodec.RoofData} payload into this workspace verbatim. */
    public void importCrhRoofData(CrhPanelBinaryCodec.RoofData roof) {
        if (roof == null) return;
        endStroke();
        this.resolution = roof.resolution();
        this.wallHeight = roof.wallHeight();
        this.verticalOffset = roof.verticalOffset();
        this.gutterEnabled = roof.gutterEnabled();
        this.gutterColorRgb = roof.gutterColorRgb();
        this.edgeColorRgb = roof.edgeColorRgb();
        this.presetId = "";
        if (!roof.name().isEmpty()) {
            this.presetName = roof.name();
        }

        int sz = this.resolution.size();
        customizedSlots.clear();
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            int[] px = roof.slotPixels().get(slot);
            if (px != null && px.length == sz * sz) {
                slotPixels.put(slot, px.clone());
                customizedSlots.add(slot);
            } else {
                slotPixels.put(slot, RoofDefaultTextures.generateDefaultPixels(slot, sz));
            }
        }

        undoStack.clear();
        redoStack.clear();
        markAllSlotsDirty();
        setStatus("gui.hexie.free_paint_roof.imported", roof.name());
    }

    public CrhPanelLibraryService.SaveOutcome exportToLibrary(
            CrhPanelLibraryService library, Path libraryDir, String name, String author) throws IOException {
        if (library == null) throw new IllegalArgumentException("library is null");
        CrhPanelBinaryCodec.RoofData data = toCrhRoofData(name, author);
        String requested = (name != null && !name.isBlank()) ? name : this.presetName;
        return library.saveRoofToLibrary(libraryDir, data, requested);
    }

    public String exportShareCode(String name, String author) throws IOException {
        return CrhPanelBinaryCodec.encodeShareCode(CrhPanelBinaryCodec.encodeRoof(toCrhRoofData(name, author)).bytes());
    }

    public CrhPanelBinaryCodec.RoofDecodeResult importFromFile(
            CrhPanelLibraryService library, Path file) throws IOException {
        if (library == null) throw new IllegalArgumentException("library is null");
        CrhPanelBinaryCodec.RoofDecodeResult decoded = library.loadRoofFromFile(file);
        importCrhRoofData(decoded.roof());
        return decoded;
    }

    public CrhPanelBinaryCodec.RoofDecodeResult importFromShareCode(String rawShareCode) throws IOException {
        CrhPanelBinaryCodec.RoofDecodeResult decoded = CrhPanelBinaryCodec.decodeRoofShareCode(rawShareCode);
        importCrhRoofData(decoded.roof());
        return decoded;
    }

    // ---- Internal Helpers ----

    private UndoEntry captureSnapshot() {
        EnumMap<RoofPaintSlot, int[]> snap = new EnumMap<>(RoofPaintSlot.class);
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            snap.put(slot, slotPixels.get(slot).clone());
        }
        Set<RoofPaintSlot> custSnap = customizedSlots.isEmpty()
                ? EnumSet.noneOf(RoofPaintSlot.class)
                : EnumSet.copyOf(customizedSlots);
        return new UndoEntry(snap, custSnap);
    }

    private void restoreSnapshot(UndoEntry entry) {
        for (Map.Entry<RoofPaintSlot, int[]> e : entry.snapshot().entrySet()) {
            slotPixels.put(e.getKey(), e.getValue().clone());
        }
        customizedSlots.clear();
        customizedSlots.addAll(entry.customized());
        markAllSlotsDirty();
    }

    private void pushUndoSnapshot() {
        if (undoStack.size() >= MAX_UNDO) {
            undoStack.removeLast();
        }
        undoStack.push(captureSnapshot());
        redoStack.clear();
    }

    private void captureShapeBase(SurfaceGroup group) {
        this.shapeBasePrimary = slotPixels.get(group.primary()).clone();
        this.shapeBasePrimaryCustomized = customizedSlots.contains(group.primary());
        if (group.secondary() != null) {
            this.shapeBaseSecondary = slotPixels.get(group.secondary()).clone();
            this.shapeBaseSecondaryCustomized = customizedSlots.contains(group.secondary());
        } else {
            this.shapeBaseSecondary = null;
            this.shapeBaseSecondaryCustomized = false;
        }
    }

    private void restoreShapeBase(SurfaceGroup group) {
        if (shapeBasePrimary != null) {
            System.arraycopy(shapeBasePrimary, 0, slotPixels.get(group.primary()), 0, shapeBasePrimary.length);
            if (shapeBasePrimaryCustomized) customizedSlots.add(group.primary());
            else customizedSlots.remove(group.primary());
            markSlotDirty(group.primary());
        }
        if (group.secondary() != null && shapeBaseSecondary != null) {
            System.arraycopy(shapeBaseSecondary, 0, slotPixels.get(group.secondary()), 0, shapeBaseSecondary.length);
            if (shapeBaseSecondaryCustomized) customizedSlots.add(group.secondary());
            else customizedSlots.remove(group.secondary());
            markSlotDirty(group.secondary());
        }
    }

    private void stampStitchedWithSymmetry(SurfaceGroup group, int cx, int cy, int argb) {
        int w = resolution.size();
        int h = stitchedHeight(group);
        stampStitchedBrush(group, cx, cy, argb);
        if (mirrorH) {
            stampStitchedBrush(group, w - 1 - cx, cy, argb);
        }
        if (mirrorV) {
            stampStitchedBrush(group, cx, h - 1 - cy, argb);
        }
        if (mirrorH && mirrorV) {
            stampStitchedBrush(group, w - 1 - cx, h - 1 - cy, argb);
        }
    }

    private void stampStitchedBrush(SurfaceGroup group, int cx, int cy, int argb) {
        if (brushSize <= 1) {
            setStitchedPixel(group, cx, cy, argb);
            return;
        }
        int start = -(brushSize - 1) / 2;
        int end = start + brushSize - 1;
        for (int dy = start; dy <= end; dy++) {
            for (int dx = start; dx <= end; dx++) {
                setStitchedPixel(group, cx + dx, cy + dy, argb);
            }
        }
    }

    private void drawLineStitchedWithSymmetry(SurfaceGroup group, int x0, int y0, int x1, int y1, int argb) {
        int dx = Math.abs(x1 - x0);
        int dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1;
        int sy = y0 < y1 ? 1 : -1;
        int err = dx - dy;
        int cx = x0;
        int cy = y0;
        while (true) {
            stampStitchedWithSymmetry(group, cx, cy, argb);
            if (cx == x1 && cy == y1) break;
            int e2 = err * 2;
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

    private void drawRectStitchedWithSymmetry(SurfaceGroup group, int x0, int y0, int x1, int y1, int argb) {
        int w = resolution.size();
        int h = stitchedHeight(group);
        fillRectStitched(group, x0, y0, x1, y1, argb);
        if (mirrorH) {
            fillRectStitched(group, w - 1 - x0, y0, w - 1 - x1, y1, argb);
        }
        if (mirrorV) {
            fillRectStitched(group, x0, h - 1 - y0, x1, h - 1 - y1, argb);
        }
        if (mirrorH && mirrorV) {
            fillRectStitched(group, w - 1 - x0, h - 1 - y0, w - 1 - x1, h - 1 - y1, argb);
        }
    }

    private boolean isValidSlotCoord(RoofPaintSlot slot, int localPx, int localPy) {
        if (slot == null) return false;
        int sz = resolution.size();
        int effH = slot.effectiveHeight(sz, wallHeight);
        return localPx >= 0 && localPx < sz && localPy >= 0 && localPy < effH;
    }

    private void fillRectStitched(SurfaceGroup group, int x0, int y0, int x1, int y1, int argb) {
        int w = resolution.size();
        int h = stitchedHeight(group);
        int minX = Math.max(0, Math.min(x0, x1));
        int maxX = Math.min(w - 1, Math.max(x0, x1));
        int minY = Math.max(0, Math.min(y0, y1));
        int maxY = Math.min(h - 1, Math.max(y0, y1));
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                setStitchedPixel(group, x, y, argb);
            }
        }
    }

    private void rotateSlot90CW(RoofPaintSlot slot) {
        int sz = resolution.size();
        int[] src = slotPixels.get(slot);
        int[] dst = new int[sz * sz];
        for (int y = 0; y < sz; y++) {
            for (int x = 0; x < sz; x++) {
                dst[x * sz + (sz - 1 - y)] = src[y * sz + x];
            }
        }
        slotPixels.put(slot, dst);
        customizedSlots.add(slot);
        markSlotDirty(slot);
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

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
