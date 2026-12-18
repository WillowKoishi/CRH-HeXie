package willow.train.hexie.custom.paint;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintPresetEntry;
import willow.train.hexie.custom.paint.PaintTypes.CrhPanelType;
import willow.train.hexie.custom.paint.PaintTypes.OmniFaceMode;
import willow.train.hexie.custom.paint.PaintTypes.OmniUvMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;

/**
 * Pure-Java 17 stateful canvas session for the 6-face Free Paint Omni Block Studio (随心涂·万象方块).
 *
 * <p>Zero Minecraft/Swing/OpenGL/JOML dependency; mirrors {@link FreePaintCanvasSession} with
 * arbitrary 3-axis size ({@code 1..32} sixteenths, 0.1 fine steps), 3-axis offset ({@code -16..+16}
 * sixteenths, 0.1 fine steps), {@link OmniUvMode}, {@link OmniFaceMode}, {@code noCollision},
 * shape presets, alignment shortcuts, 48-step undo/redo, and {@code .crhpanel} / {@code CRHP1:} I/O.</p>
 */
public final class FreePaintOmniCanvasSession extends FacePaintCanvas<OmniConfig, OmniFaceMode> {
    /** Existing editor API. All three editors use the same tool names and translations. */
    public enum Tool {
        BRUSH, ERASER, FILL, LINE, RECT, EYEDROPPER;

        private final ToolKind kind = ToolKind.valueOf(name());

        public String langKey() { return kind.langKey(); }
    }

    public record ExportedOmni(OmniConfig config, Map<String, byte[]> dirtyPngBlobs) implements Export<OmniConfig> {
        public ExportedOmni {
            config = config != null ? config : OmniConfig.DEFAULT;
            dirtyPngBlobs = dirtyPngBlobs == null
                    ? Map.of()
                    : Collections.unmodifiableMap(new LinkedHashMap<>(dirtyPngBlobs));
        }
    }

    public record Canvas2DRect(int x, int y, int width, int height, int cellSize, int resSize) implements PixelGrid {
        public int columns() { return resSize; }
        public int rows() { return resSize; }
    }

    public record StatusHint(String langKey, String arg) implements Hint {}

    @Override
    protected OmniFaceMode currentMode() {
        return faceMode;
    }

    @Override
    protected void restoreMode(OmniFaceMode mode) {
        faceMode = mode;
    }

    private static final PaintFace[] ALL_FACES = PaintFace.values();
    private static final PaintFace[] HORIZONTAL_FACES = {
            PaintFace.FRONT, PaintFace.BACK, PaintFace.LEFT, PaintFace.RIGHT
    };

    private float sizeX = OmniConfig.DEFAULT_SIZE;
    private float sizeY = OmniConfig.DEFAULT_SIZE;
    private float sizeZ = OmniConfig.DEFAULT_SIZE;
    private float offsetX = OmniConfig.DEFAULT_OFFSET;
    private float offsetY = OmniConfig.DEFAULT_OFFSET;
    private float offsetZ = OmniConfig.DEFAULT_OFFSET;
    private OmniUvMode uvMode = OmniUvMode.PIXEL_LOCK;
    private OmniFaceMode faceMode = OmniFaceMode.INDEPENDENT_6;
    private boolean noCollision = false;

    private StatusHint pendingStatus = null;

    public FreePaintOmniCanvasSession() {
        this(OmniConfig.DEFAULT, null);
    }

    public FreePaintOmniCanvasSession(OmniConfig initialConfig, Function<String, byte[]> blobLookup) {
        loadConfig(initialConfig != null ? initialConfig : OmniConfig.DEFAULT, blobLookup);
    }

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
            int[] decoded = FreePaintCanvasSession.decodeCachedPixels(safe.rawHash(f), sz, blobLookup);
            if (decoded != null) {
                facePixels.put(f, decoded);
                customizedFaces.add(f);
            } else {
                facePixels.put(f, OmniConfig.generateDefaultPixels(f, sz));
            }
        }
        endStroke();
        clearHistory();
        markAllFacesDirty();
    }

    @Override
    public boolean loadPreset(PaintPresetEntry preset, Function<String, byte[]> blobLookup) {
        if (preset == null || !preset.isOmni() || preset.omniConfig() == null) {
            return false;
        }
        loadConfig(preset.omniConfig().withPreset(preset.id(), preset.name()), blobLookup);
        setStatus("gui.hexie.free_paint.preset_loaded", preset.name());
        return true;
    }

    // ---- Getters & Mutators ----

    public float sizeX() { return sizeX; }
    public float sizeY() { return sizeY; }
    public float sizeZ() { return sizeZ; }
    public float offsetX() { return offsetX; }
    public float offsetY() { return offsetY; }
    public float offsetZ() { return offsetZ; }
    public OmniUvMode uvMode() { return uvMode; }
    public OmniFaceMode faceMode() { return faceMode; }
    public boolean isNoCollision() { return noCollision; }
    public Tool tool() { return Tool.valueOf(tool.name()); }

    public PaintFace storageFace(PaintFace face) {
        return faceMode.storageFace(face != null ? face : PaintFace.FRONT);
    }

    public void setTool(Tool tool) {
        if (tool != null) selectTool(tool.kind);
    }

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
    @Override
    public StatusHint consumeStatus() { StatusHint out = pendingStatus; pendingStatus = null; return out; }

    public OmniConfig livePreviewConfig() {
        return new OmniConfig(
                "", "", "", "", "", "",
                resolution, sizeX, sizeY, sizeZ, offsetX, offsetY, offsetZ,
                uvMode, faceMode, noCollision, edgeColorRgb, presetId, presetName);
    }

    // ---- Pixels & Dirty Tracking ----

    @Override
    public int[] displayPixelsFor(PaintFace face) {
        PaintFace slot = storageFace(face);
        return facePixels.get(slot).clone();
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
        return rect == null ? null : rect.pick(localX, localY);
    }

    // ---- Interactive 2D / 3D Strokes ----

    // ---- Transforms, Reset, Wrap, Extract, Crop, Resolution ----

    public boolean resetActiveFaceToDefault() {
        endStroke();
        prepareAndPushUndo(activeFace);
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
        pushUndoEntry(new UndoEntry<>(activeFace, faceMode, prev, copyCustomized()));
        int[] src = displayPixelsFor(activeFace);
        for (PaintFace f : ALL_FACES) {
            facePixels.put(f, src.clone());
            customizedFaces.add(f);
        }
        markAllFacesDirty();
        setStatus("gui.hexie.free_paint.wrapped_sides", "");
    }

    // ---- Export to OmniConfig + Content-Addressed PNG Blobs ----

    public ExportedOmni exportConfig() throws IOException {
        return exportConfig(null, null);
    }

    @Override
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

    @Override
    public ExportedOmni exportForPresetSave(String requestedName, String fallbackDefaultName,
                                            Predicate<String> serverKnowsHash,
                                            BiConsumer<String, byte[]> localBlobSink) throws IOException {
        preparePreset(requestedName, fallbackDefaultName, "omni_preset");
        return exportConfig(serverKnowsHash, localBlobSink);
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
            int[] decoded = FreePaintCanvasSession.decodeCachedPixels(cfg.rawHash(f), sz, blobLookup);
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
        clearHistory();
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

    @Override
    protected void markAffectedFacesDirty(PaintFace editedFace) {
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

    @Override
    protected void setStatus(String langKey, String arg) {
        this.pendingStatus = new StatusHint(langKey, arg != null ? arg : "");
    }

}
