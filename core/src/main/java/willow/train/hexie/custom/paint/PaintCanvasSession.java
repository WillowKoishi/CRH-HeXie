package willow.train.hexie.custom.paint;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;

/** Shared studio controls and bounded undo/redo. Each canvas supplies its own snapshot format. */
public abstract class PaintCanvasSession<C extends PaintConfig, S> {
    public interface Hint {
        String langKey();
        String arg();
    }

    public interface Export<C extends PaintConfig> {
        C config();
        Map<String, byte[]> dirtyPngBlobs();
    }

    public abstract Hint consumeStatus();
    public abstract boolean loadPreset(PaintPresetEntry preset, Function<String, byte[]> blobLookup);
    public abstract boolean consumeTextureChanges();
    public abstract Export<C> exportConfig(Predicate<String> serverKnowsHash,
                                           BiConsumer<String, byte[]> localBlobSink) throws IOException;
    public abstract Export<C> exportForPresetSave(String requestedName, String fallbackDefaultName,
                                                 Predicate<String> serverKnowsHash,
                                                 BiConsumer<String, byte[]> localBlobSink) throws IOException;

    /** Grid used for both the on-screen pixels and mouse picking. Limits are half-open. */
    public interface PixelGrid {
        int x();
        int y();
        int width();
        int height();
        int cellSize();
        int columns();
        int rows();

        default int[] pick(double localX, double localY) {
            if (cellSize() <= 0 || columns() <= 0 || rows() <= 0 || width() <= 0 || height() <= 0
                    || !(localX >= x() && localX < x() + width() && localY >= y() && localY < y() + height())) {
                return null;
            }
            int px = clamp((int) ((localX - x()) / cellSize()), 0, columns() - 1);
            int py = clamp((int) ((localY - y()) / cellSize()), 0, rows() - 1);
            return new int[]{px, py};
        }
    }

    public enum ToolKind {
        BRUSH("gui.hexie.free_paint.tool_brush"),
        ERASER("gui.hexie.free_paint.tool_eraser"),
        FILL("gui.hexie.free_paint.tool_fill"),
        LINE("gui.hexie.free_paint.tool_line"),
        RECT("gui.hexie.free_paint.tool_rect"),
        EYEDROPPER("gui.hexie.free_paint.tool_pick");

        private final String langKey;

        ToolKind(String langKey) {
            this.langKey = langKey;
        }

        public String langKey() {
            return langKey;
        }
    }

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

    protected ToolKind tool = ToolKind.BRUSH;

    public final ToolKind selectedTool() { return tool; }

    public final void selectTool(ToolKind next) {
        if (next != null && next != tool) {
            endStroke();
            tool = next;
        }
    }

    public static int swatchCount() { return RAILWAY_SWATCHES.length; }
    public static int[] railwaySwatches() { return RAILWAY_SWATCHES.clone(); }

    public void selectSwatch(int index) {
        if (index < 0 || index >= swatchCount()) return;
        currentColorRgb = RAILWAY_SWATCHES[index];
        recordRecentColor(currentColorRgb);
        if (tool == ToolKind.ERASER) selectTool(ToolKind.BRUSH);
    }

    protected static int swatchOrDefault(int index, int fallback) {
        return index >= 0 && index < swatchCount() ? RAILWAY_SWATCHES[index] : fallback;
    }

    public static final int MIN_BRUSH_SIZE = 1;
    public static final int MAX_BRUSH_SIZE = 4;
    public static final int MAX_RECENT_COLORS = 12;
    public static final String DEFAULT_MOD_VERSION = "1.1.4";
    protected PaintResolution resolution = PaintResolution.RES_16;
    protected String presetId = "";
    protected String presetName = "";
    protected int currentColorRgb;
    protected int brushSize = 1;
    protected boolean mirrorH = false;
    protected boolean mirrorV = false;
    protected boolean view2DMode = false;
    protected boolean showGrid = true;
    private final Deque<Integer> recentColors = new ArrayDeque<>();
    protected boolean strokeActive = false;
    protected boolean externalUndoArmed = false;
    protected int lastPaintX = -1;
    protected int lastPaintY = -1;
    protected int shapeStartX = -1;
    protected int shapeStartY = -1;
    protected int shapeHoverX = -1;
    protected int shapeHoverY = -1;
    protected long revision = 1L;

    protected int edgeColorRgb;
    private final int undoLimit;
    private final Deque<S> undoStack = new ArrayDeque<>();
    private final Deque<S> redoStack = new ArrayDeque<>();

    protected PaintCanvasSession(int defaultColor, int undoLimit) {
        currentColorRgb = defaultColor;
        this.undoLimit = undoLimit;
    }

    public PaintResolution resolution() { return resolution; }
    public int resolutionSize() { return resolution.size(); }
    public int edgeColorRgb() { return edgeColorRgb; }
    public String presetId() { return presetId; }
    public String presetName() { return presetName; }
    public int currentColorRgb() { return currentColorRgb; }
    public int currentColorArgb() { return 0xFF000000 | currentColorRgb; }
    public int brushSize() { return brushSize; }
    public boolean mirrorH() { return mirrorH; }
    public boolean mirrorV() { return mirrorV; }
    public boolean isView2DMode() { return view2DMode; }
    public boolean isShowGrid() { return showGrid; }
    public boolean isStrokeActive() { return strokeActive; }
    public long revision() { return revision; }

    public void setCurrentColorRgb(int rgb) {
        this.currentColorRgb = rgb & 0xFFFFFF;
        recordRecentColor(this.currentColorRgb);
    }

    public void setCurrentColorArgb(int argb) {
        setCurrentColorRgb(argb & 0xFFFFFF);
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

    public boolean canUndo() { return !undoStack.isEmpty(); }
    public boolean canRedo() { return !redoStack.isEmpty(); }
    public int undoCount() { return undoStack.size(); }
    public int redoCount() { return redoStack.size(); }

    protected final void preparePreset(String requestedName, String fallbackName, String defaultName) {
        String name = requestedName != null ? requestedName.trim() : presetName;
        if (name.isEmpty()) {
            name = fallbackName != null && !fallbackName.isBlank() ? fallbackName.trim() : defaultName;
        }
        // Local library file names are not server-side preset identifiers.
        if (presetId == null || presetId.isEmpty() || presetId.endsWith(CrhPanelBinaryCodec.FILE_EXTENSION)) {
            presetId = UUID.randomUUID().toString();
        }
        presetName = PaintLimits.sanitizePresetName(name);
    }

    protected final void recordRecentColor(int rgb) {
        int masked = rgb & 0xFFFFFF;
        recentColors.remove(masked);
        recentColors.addFirst(masked);
        while (recentColors.size() > MAX_RECENT_COLORS) {
            recentColors.removeLast();
        }
    }

    static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    public void endStroke() {
        strokeActive = false;
        externalUndoArmed = false;
        lastPaintX = lastPaintY = -1;
        shapeStartX = shapeStartY = shapeHoverX = shapeHoverY = -1;
    }

    protected final void clearHistory() {
        undoStack.clear();
        redoStack.clear();
    }

    protected final void pushUndoEntry(S entry) {
        if (undoStack.size() >= undoLimit) undoStack.removeLast();
        undoStack.push(entry);
        redoStack.clear();
    }

    public boolean undo() {
        return transfer(undoStack, redoStack);
    }

    public boolean redo() {
        return transfer(redoStack, undoStack);
    }

    private boolean transfer(Deque<S> from, Deque<S> to) {
        if (from.isEmpty()) return false;
        endStroke();
        to.push(swapSnapshot(from.pop()));
        return true;
    }

    /** Restore an entry and return the inverse change for the other stack. */
    protected abstract S swapSnapshot(S entry);
}
