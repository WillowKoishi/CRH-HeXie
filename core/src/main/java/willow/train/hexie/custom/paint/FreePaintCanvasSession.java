package willow.train.hexie.custom.paint;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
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
public final class FreePaintCanvasSession extends FacePaintCanvas<PanelConfig, PaintSideMode> {
    /** Existing editor API. All three editors use the same tool names and translations. */
    public enum Tool {
        BRUSH, ERASER, FILL, LINE, RECT, EYEDROPPER;

        private final ToolKind kind = ToolKind.valueOf(name());

        public String langKey() { return kind.langKey(); }
    }

    /** Exported content-addressed panel configuration plus PNG blobs not yet known to the server. */
    public record ExportedPanel(PanelConfig config, Map<String, byte[]> dirtyPngBlobs) implements Export<PanelConfig> {
        public ExportedPanel {
            config = config != null ? config : PanelConfig.DEFAULT;
            dirtyPngBlobs = dirtyPngBlobs == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(dirtyPngBlobs));
        }
    }

    /** Computed 2D flat-canvas rectangle inside a viewport stage box. */
    public record Canvas2DRect(int x, int y, int width, int height, int cellSize, int effW, int effH) implements PixelGrid {
        public int columns() { return effW; }
        public int rows() { return effH; }
    }

    /** Pure-Java status hint emitted by session state transitions (e.g. read-only back, side auto-enable). */
    public record StatusHint(String langKey, String arg) implements Hint {}

    @Override
    protected PaintSideMode currentMode() {
        return sideMode;
    }

    @Override
    protected void restoreMode(PaintSideMode mode) {
        sideMode = mode;
    }

    private static final PaintFace[] SIDE_FACES = {
            PaintFace.TOP, PaintFace.BOTTOM, PaintFace.LEFT, PaintFace.RIGHT
    };

    private PaintBackMode backMode = PaintBackMode.INDEPENDENT;
    private PaintSideMode sideMode = PaintSideMode.AUTO_EDGE;
    private float thickness = PaintLimits.DEFAULT_THICKNESS;
    private float depthOffset = PaintLimits.DEFAULT_DEPTH_OFFSET;

    private StatusHint pendingStatus = null;

    public FreePaintCanvasSession() {
        this(PanelConfig.DEFAULT, null);
    }

    public FreePaintCanvasSession(PanelConfig initialConfig, Function<String, byte[]> blobLookup) {
        loadConfig(initialConfig != null ? initialConfig : PanelConfig.DEFAULT, blobLookup);
    }

    // ---- Swatches ----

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
        clearHistory();
        markAllFacesDirty();
    }

    /** Loads a server-synced flat-panel preset entry into this workspace. */
    @Override
    public boolean loadPreset(PaintPresetEntry preset, Function<String, byte[]> blobLookup) {
        if (preset == null || !preset.isFlatPanel()) {
            return false;
        }
        loadConfig(preset.panelConfig().withPreset(preset.id(), preset.name()), blobLookup);
        setStatus("gui.hexie.free_paint.preset_loaded", preset.name());
        return true;
    }

    // ---- State Getters & Setters ----

    public PaintBackMode backMode() { return backMode; }
    public PaintSideMode sideMode() { return sideMode; }
    public float thickness() { return thickness; }
    public float depthOffset() { return depthOffset; }
    public Tool tool() { return Tool.valueOf(tool.name()); }

    @Override
    public int effectiveWidth(PaintFace face) {
        PaintFace f = face != null ? face : activeFace;
        return f.effectiveWidth(resolution.size(), thickness);
    }

    @Override
    public int effectiveHeight(PaintFace face) {
        PaintFace f = face != null ? face : activeFace;
        return f.effectiveHeight(resolution.size(), thickness);
    }

    @Override
    public boolean isFaceReadOnly(PaintFace face) {
        return face == PaintFace.BACK && backMode != PaintBackMode.INDEPENDENT;
    }

    @Override
    protected boolean isGeneratedFace(PaintFace face) {
        return face.isSide() && sideMode == PaintSideMode.AUTO_EDGE;
    }

    /** Storage slot backing {@code face} (in {@code UNIFIED_SIDE} mode all 4 sides share {@code TOP}). */
    public PaintFace storageFace(PaintFace face) {
        PaintFace f = face != null ? face : PaintFace.FRONT;
        if (f.isSide() && sideMode == PaintSideMode.UNIFIED_SIDE) {
            return PaintFace.TOP;
        }
        return f;
    }

    public void setTool(Tool tool) {
        if (tool != null) selectTool(tool.kind);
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

    @Override
    public StatusHint consumeStatus() {
        StatusHint out = pendingStatus;
        pendingStatus = null;
        return out;
    }

    // ---- Pixel Access & Dirty Tracking ----

    /**
     * Returns the effective display ARGB pixels for {@code face}, applying {@link PaintBackMode}
     * ({@code MIRROR_FRONT}, {@code DEFAULT_25G_BACK}) and {@link PaintSideMode} ({@code AUTO_EDGE},
     * {@code UNIFIED_SIDE}) identically to original {@code FreePaintScreen.displayPixelsFor}.
     */
    @Override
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
        return rect == null ? null : rect.pick(localX, localY);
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
        if (tool != ToolKind.BRUSH && tool != ToolKind.ERASER) {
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
     * Applies the current tool at {@code (face, px, py)}. If {@link #beginStroke()} was called first
     * on the same face, coalesces into that undo step; otherwise pushes an undo snapshot automatically.
     */
    public boolean paintAt(PaintFace face, int px, int py) {
        if (face == null) return false;
        int sz = resolution.size();
        int effW = face.effectiveWidth(sz, thickness);
        int effH = face.effectiveHeight(sz, thickness);
        if (px < 0 || py < 0 || px >= effW || py >= effH) return false;

        if (tool == ToolKind.EYEDROPPER) {
            activeFace = face;
            return pickColor(face, px, py, true);
        }
        if (tool == ToolKind.FILL) {
            return floodFill(face, px, py);
        }
        if (tool == ToolKind.LINE || tool == ToolKind.RECT) {
            return commitShape(face, tool(), px, py, px, py);
        }

        int argb = tool == ToolKind.ERASER ? 0x00000000 : currentColorArgb();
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

    /** Samples an opaque color from {@code displayPixelsFor(face)} without changing the active tool. */
    public boolean pickColor(PaintFace face, int px, int py) {
        return pickColor(face, px, py, false);
    }

    // ---- Transforms, Clear/Reset, Wrap Sides & Resolution ----

    /** Alias for {@link #rotate90CW()}. */
    public boolean rotate90() {
        return rotate90CW();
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
        pushUndoEntry(new UndoEntry<>(activeFace, sideMode, prevSides, copyCustomized()));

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
    @Override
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
    @Override
    public ExportedPanel exportForPresetSave(String requestedName, String fallbackDefaultName,
                                             Predicate<String> serverKnowsHash,
                                             BiConsumer<String, byte[]> localBlobSink) throws IOException {
        preparePreset(requestedName, fallbackDefaultName, "panel_preset");
        return exportConfig(serverKnowsHash, localBlobSink);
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

        clearHistory();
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
    @Override
    protected boolean prepareAndPushUndo(PaintFace face) {
        if (isFaceReadOnly(face)) {
            setStatus("gui.hexie.free_paint.back_readonly", "");
            return false;
        }
        if (isGeneratedFace(face)) {
            Map<PaintFace, int[]> prevSides = new EnumMap<>(PaintFace.class);
            for (PaintFace s : SIDE_FACES) {
                prevSides.put(s, facePixels.get(s).clone());
            }
            pushUndoEntry(new UndoEntry<>(activeFace, PaintSideMode.AUTO_EDGE, prevSides, copyCustomized()));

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
        return super.prepareAndPushUndo(face);
    }

    @Override
    protected void markAffectedFacesDirty(PaintFace editedFace) {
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

    @Override
    protected void setStatus(String langKey, String arg) {
        this.pendingStatus = new StatusHint(langKey, arg != null ? arg : "");
    }

    static int[] decodeCachedPixels(String hash, int targetSize, Function<String, byte[]> blobLookup) {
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

}
