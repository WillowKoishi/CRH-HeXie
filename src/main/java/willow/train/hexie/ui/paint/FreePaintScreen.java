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
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.paint.CrhPanelBinaryCodec;
import willow.train.hexie.core.paint.CrhPanelType;
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.PaintBackMode;
import willow.train.hexie.core.paint.PaintFace;
import willow.train.hexie.core.paint.PaintImageCodec;
import willow.train.hexie.core.paint.PaintLimits;
import willow.train.hexie.core.paint.PaintPresetEntry;
import willow.train.hexie.core.paint.PaintResolution;
import willow.train.hexie.core.paint.PaintSideMode;
import willow.train.hexie.ui.screens.itrains.aqua.AquaColorPicker;
import willow.train.hexie.ui.screens.itrains.aqua.AquaEditBox;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;
import willow.train.hexie.ui.screens.itrains.aqua.iTrainsGenieEffect;

/**
 * Mac OS X Aqua-styled 3D Free Paint (随心画 / 随心涂) Pixel Studio Screen:
 * - Responsive auto-scaling to fit small game windows without clipping any controls.
 * - Clean shadow-free Aqua Heiti typography ({@link AquaTheme#drawText} / {@link AquaTheme#drawTextCentered}).
 * - Default interactive 3D viewport ({@link FreePaint3DViewport}): left-click/drag paints directly on all 6 faces
 *   (FRONT, BACK, TOP, BOTTOM, LEFT, RIGHT); right-drag orbits 360°; scroll zooms up to 6x for thin side edges;
 *   middle-drag or Shift+right-drag pans; quick-snap buttons & 1..6/R keys jump to any face.
 * - Optional 1-click toggle to flat 2D editing of the currently selected face (including rectangular thickness sides).
 * - Side faces support AUTO_EDGE (solid color), UNIFIED_SIDE (4 sides share 1 texture), and INDEPENDENT_SIDES
 *   (each of the 4 sides painted independently). Painting any side in AUTO_EDGE auto-switches to INDEPENDENT_SIDES.
 */
public final class FreePaintScreen extends Screen {
    private enum Tool {
        BRUSH, ERASER, FILL, LINE, RECT, EYEDROPPER
    }

    private record UndoEntry(PaintFace face, PaintSideMode sideMode, int[] pixels) {}

    // Logical window design dimensions — Mac OS X 10.4 Tiger (Apple Preview / Keynote) Graphics Studio layout
    private static final int WIN_W = 528;
    private static final int WIN_H = 324;
    private static final int HEADER_H = 20;
    private static final int TOP_AREA_H = 56;
    private static final int LEFT_W = 108;
    private static final int RIGHT_X = 332;
    private static final int FOOTER_H = 26;
    private static final int VIEW_X = 114;
    private static final int VIEW_Y = 62;
    private static final int VIEW_W = 212;
    private static final int VIEW_H = 178;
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

    private final FreePaintConfig initialConfig;
    private final String titleSuffix;
    private final Consumer<FreePaintConfig> onApply;

    private final iTrainsGenieEffect genieEffect = new iTrainsGenieEffect();
    private final FreePaint3DViewport viewport3D = new FreePaint3DViewport();
    private final FreePaintEntranceAnimator entranceAnimator = new FreePaintEntranceAnimator();
    private final FreePaintEntranceAnimator.WorldAnchor worldAnchor;
    private boolean entranceStarted = false;
    private boolean genieOpenTriggered = false;

    // Screen-space origin and scale factor for responsive fit
    private int screenWinX, screenWinY;
    private int scaledWinW = WIN_W, scaledWinH = WIN_H;
    private float uiScale = 1.0f;

    private PaintResolution resolution;
    private PaintBackMode backMode;
    private PaintSideMode sideMode;
    private float thickness;
    private float depthOffset;
    private int edgeColorRgb;
    private String presetId;

    private final Map<PaintFace, int[]> facePixels = new EnumMap<>(PaintFace.class);
    private final Set<PaintFace> customizedFaces = EnumSet.noneOf(PaintFace.class);
    private PaintFace activeFace = PaintFace.FRONT;
    private boolean view2DMode = false;

    private Tool tool = Tool.BRUSH;
    private int currentColorRgb = 0x1E5631;
    private boolean showGrid = true;

    private final Deque<UndoEntry> undoStack = new ArrayDeque<>();
    private final Deque<UndoEntry> redoStack = new ArrayDeque<>();

    private boolean paintingStroke = false;
    private boolean orbiting3D = false;
    private boolean panning3D = false;
    private boolean draggingThicknessSlider = false;
    private boolean draggingOffsetSlider = false;
    private boolean sliderFineMode = false;
    private double sliderFineAccum = 0.0;
    private int viewportCtrlDragMode = 0; // 0=none, 1=Ctrl+Left offset, 2=Ctrl+Right thickness
    private double viewportCtrlAccum = 0.0;
    private static final double SLIDER_FINE_PX_PER_TENTH = 4.0;
    private static final double VIEWPORT_FINE_PX_PER_TENTH = 3.0;
    private PaintFace strokeFace = null;
    private int lastPaintX = -1, lastPaintY = -1;
    private int shapeStartX = -1, shapeStartY = -1;
    private int shapeHoverX = -1, shapeHoverY = -1;
    private int[] shapeBaseSnapshot = null;
    private FreePaint3DViewport.PickHit lastHoverHit = null;

    private int presetScroll = 0;
    private String statusMsg = "";
    private long statusUntilMs = 0L;

    private AquaEditBox presetNameBox;
    private AquaColorPicker colorPicker;
    private CarriageTexturePickerPopup texturePicker;
    private ImageImportCropOverlay cropOverlay;
    private CrhPanelSharePopup sharePopup;

    public FreePaintScreen(FreePaintConfig initialConfig, String titleSuffix, Consumer<FreePaintConfig> onApply) {
        this(initialConfig, titleSuffix, FreePaintEntranceAnimator.WorldAnchor.NONE, onApply);
    }

    public FreePaintScreen(FreePaintConfig initialConfig, String titleSuffix,
                           FreePaintEntranceAnimator.WorldAnchor worldAnchor,
                           Consumer<FreePaintConfig> onApply) {
        super(Component.translatable("gui.hexie.free_paint.title"));
        this.initialConfig = initialConfig != null ? initialConfig : FreePaintConfig.DEFAULT;
        this.titleSuffix = titleSuffix != null ? titleSuffix : "";
        this.worldAnchor = worldAnchor != null ? worldAnchor : FreePaintEntranceAnimator.WorldAnchor.NONE;
        this.onApply = onApply;

        loadConfigIntoWorkspace(this.initialConfig, false);
    }

    private void loadConfigIntoWorkspace(FreePaintConfig cfg, boolean updateNameBox) {
        this.resolution = cfg.resolution();
        this.backMode = cfg.backMode();
        this.sideMode = cfg.sideMode();
        this.thickness = cfg.thickness();
        this.depthOffset = cfg.depthOffset();
        this.edgeColorRgb = cfg.edgeColorRgb();
        this.presetId = cfg.presetId();
        if (updateNameBox && presetNameBox != null) {
            presetNameBox.setValue(cfg.presetName());
        }

        int sz = this.resolution.size();
        customizedFaces.clear();

        int[] front = loadPixelsOrDefault(cfg.frontHash(), sz, PaintFace.FRONT, cfg.edgeColorRgb());
        facePixels.put(PaintFace.FRONT, front);
        if (cfg.hasFrontTexture()) customizedFaces.add(PaintFace.FRONT);

        if (cfg.hasBackTexture()) {
            facePixels.put(PaintFace.BACK, loadPixelsOrDefault(cfg.backHash(), sz, PaintFace.BACK, cfg.edgeColorRgb()));
            customizedFaces.add(PaintFace.BACK);
        } else {
            facePixels.put(PaintFace.BACK, PaintImageCodec.generateDefault25GBackPixels(sz));
        }

        int edgeArgb = 0xFF000000 | (cfg.edgeColorRgb() & 0xFFFFFF);
        for (PaintFace side : new PaintFace[]{PaintFace.TOP, PaintFace.BOTTOM, PaintFace.LEFT, PaintFace.RIGHT}) {
            String h = cfg.rawHash(side);
            if (!h.isEmpty()) {
                facePixels.put(side, loadPixelsOrDefault(h, sz, side, cfg.edgeColorRgb()));
                customizedFaces.add(side);
            } else {
                int[] solid = new int[sz * sz];
                Arrays.fill(solid, edgeArgb);
                facePixels.put(side, solid);
            }
        }
        undoStack.clear();
        redoStack.clear();
        viewport3D.markAllDirty();
    }

    private static int[] loadPixelsOrDefault(String hash, int targetSize, PaintFace face, int edgeRgb) {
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
        if (face == PaintFace.FRONT) return PaintImageCodec.generateDefault25GFrontPixels(targetSize);
        if (face == PaintFace.BACK) return PaintImageCodec.generateDefault25GBackPixels(targetSize);
        int[] solid = new int[targetSize * targetSize];
        Arrays.fill(solid, 0xFF000000 | (edgeRgb & 0xFFFFFF));
        return solid;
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

    private double toLocalX(double screenX) {
        return (screenX - screenWinX) / uiScale;
    }

    private double toLocalY(double screenY) {
        return (screenY - screenWinY) / uiScale;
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

        // Authentic crisp white recessed AquaEditBox (lives in logical window coordinates inside the scaled pose stack)
        presetNameBox = new AquaEditBox(font, RIGHT_X + 6, 236, 114, 18,
                Component.translatable("gui.hexie.free_paint.preset_name"));
        presetNameBox.setMaxLength(PaintLimits.MAX_PRESET_NAME_LENGTH);
        presetNameBox.setValue(presetName);
        presetNameBox.setHint(Component.translatable("gui.hexie.free_paint.preset_name_hint"));
        addWidget(presetNameBox);

        if (!entranceStarted) {
            entranceStarted = true;
            if (!view2DMode && worldAnchor.valid()) {
                // Start the 3D fly-in first; the Genie window pop-in begins right as the panel finishes arriving (~72%).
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
        if (cropOverlay != null) {
            cropOverlay.close();
            cropOverlay = null;
        }
        if (sharePopup != null) {
            sharePopup.close();
            sharePopup = null;
        }
        if (genieEffect.isClosing()) {
            finishClosingNow();
            return;
        }
        colorPicker = null;
        texturePicker = null;
        paintingStroke = false;
        orbiting3D = false;
        panning3D = false;
        draggingThicknessSlider = false;
        draggingOffsetSlider = false;
        shapeBaseSnapshot = null;
        setDragging(false);
        clearFocus();
        if (!genieOpenTriggered) {
            // Closed before the Genie window even appeared: exit immediately without empty close animation.
            finishClosingNow();
            return;
        }
        genieEffect.startClose();
    }

    private void finishClosingNow() {
        genieEffect.finishImmediately();
        super.onClose();
    }

    @Override
    public void removed() {
        genieEffect.close();
        viewport3D.close();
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
        paintingStroke = false;
        orbiting3D = false;
        panning3D = false;
        draggingThicknessSlider = false;
        draggingOffsetSlider = false;
        shapeBaseSnapshot = null;
        super.removed();
    }

    /** Storage slot backing a given face (in UNIFIED_SIDE mode, all 4 sides map to TOP's buffer). */
    private PaintFace storageFace(PaintFace face) {
        if (face.isSide() && sideMode == PaintSideMode.UNIFIED_SIDE) {
            return PaintFace.TOP;
        }
        return face;
    }

    /** Returns the pixels rendered for {@code face} taking backMode and sideMode into account. */
    private int[] displayPixelsFor(PaintFace face) {
        int sz = resolution.size();
        if (face == PaintFace.BACK) {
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
            return facePixels.get(PaintFace.BACK);
        }
        if (face.isSide()) {
            if (sideMode == PaintSideMode.AUTO_EDGE) {
                int sampled = PaintImageCodec.sampleEdgeColorRgb(sz, facePixels.get(PaintFace.FRONT));
                int[] solid = new int[sz * sz];
                Arrays.fill(solid, 0xFF000000 | sampled);
                return solid;
            }
            return facePixels.get(storageFace(face));
        }
        return facePixels.get(PaintFace.FRONT);
    }

    private void markAffectedFacesDirty(PaintFace editedFace) {
        if (editedFace == PaintFace.FRONT) {
            viewport3D.markFaceDirty(PaintFace.FRONT);
            if (backMode == PaintBackMode.MIRROR_FRONT) viewport3D.markFaceDirty(PaintFace.BACK);
            if (sideMode == PaintSideMode.AUTO_EDGE) {
                viewport3D.markFaceDirty(PaintFace.TOP);
                viewport3D.markFaceDirty(PaintFace.BOTTOM);
                viewport3D.markFaceDirty(PaintFace.LEFT);
                viewport3D.markFaceDirty(PaintFace.RIGHT);
            }
        } else if (editedFace == PaintFace.BACK) {
            viewport3D.markFaceDirty(PaintFace.BACK);
        } else if (sideMode == PaintSideMode.UNIFIED_SIDE) {
            viewport3D.markFaceDirty(PaintFace.TOP);
            viewport3D.markFaceDirty(PaintFace.BOTTOM);
            viewport3D.markFaceDirty(PaintFace.LEFT);
            viewport3D.markFaceDirty(PaintFace.RIGHT);
        } else {
            viewport3D.markFaceDirty(editedFace);
        }
    }

    /** Ensures a face is writable (auto-promotes AUTO_EDGE -> INDEPENDENT_SIDES when painting a side). */
    private boolean prepareFaceForEdit(PaintFace face) {
        if (face == PaintFace.BACK && backMode != PaintBackMode.INDEPENDENT) {
            setStatus(tr("gui.hexie.free_paint.back_readonly"));
            return false;
        }
        if (face.isSide() && sideMode == PaintSideMode.AUTO_EDGE) {
            int sz = resolution.size();
            int sampled = 0xFF000000 | PaintImageCodec.sampleEdgeColorRgb(sz, facePixels.get(PaintFace.FRONT));
            for (PaintFace s : new PaintFace[]{PaintFace.TOP, PaintFace.BOTTOM, PaintFace.LEFT, PaintFace.RIGHT}) {
                if (!customizedFaces.contains(s)) {
                    int[] arr = new int[sz * sz];
                    Arrays.fill(arr, sampled);
                    facePixels.put(s, arr);
                }
            }
            sideMode = PaintSideMode.INDEPENDENT_SIDES;
            viewport3D.markAllDirty();
            setStatus(tr("gui.hexie.free_paint.side_auto_enabled"));
        }
        activeFace = face;
        return true;
    }

    private void pushUndoSnapshot(PaintFace face) {
        PaintFace slot = storageFace(face);
        if (undoStack.size() >= MAX_UNDO) undoStack.removeLast();
        undoStack.push(new UndoEntry(slot, sideMode, facePixels.get(slot).clone()));
        redoStack.clear();
    }

    private void undo() {
        if (undoStack.isEmpty()) return;
        UndoEntry entry = undoStack.pop();
        redoStack.push(new UndoEntry(entry.face(), sideMode, facePixels.get(entry.face()).clone()));
        facePixels.put(entry.face(), entry.pixels());
        sideMode = entry.sideMode();
        activeFace = entry.face();
        viewport3D.markAllDirty();
    }

    private void redo() {
        if (redoStack.isEmpty()) return;
        UndoEntry entry = redoStack.pop();
        undoStack.push(new UndoEntry(entry.face(), sideMode, facePixels.get(entry.face()).clone()));
        facePixels.put(entry.face(), entry.pixels());
        sideMode = entry.sideMode();
        activeFace = entry.face();
        viewport3D.markAllDirty();
    }

    private void setStatus(String msg) {
        statusMsg = msg;
        statusUntilMs = System.currentTimeMillis() + 3500L;
    }

    private void switchResolution(PaintResolution nextRes) {
        if (nextRes == resolution) return;
        int oldSize = resolution.size();
        int newSize = nextRes.size();
        for (PaintFace f : PaintFace.values()) {
            facePixels.put(f, resampleArgb(facePixels.get(f), oldSize, newSize));
        }
        resolution = nextRes;
        undoStack.clear();
        redoStack.clear();
        viewport3D.markAllDirty();
    }

    /** Copies the outer border strips of FRONT onto TOP, BOTTOM, LEFT, RIGHT for seamless livery wrap-around. */
    private void wrapFrontEdgesToSides() {
        int sz = resolution.size();
        int[] front = facePixels.get(PaintFace.FRONT);
        if (sideMode == PaintSideMode.AUTO_EDGE) {
            sideMode = PaintSideMode.INDEPENDENT_SIDES;
        }
        pushUndoSnapshot(PaintFace.TOP);
        if (sideMode == PaintSideMode.UNIFIED_SIDE) {
            sideMode = PaintSideMode.INDEPENDENT_SIDES;
        }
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
        setStatus(tr("gui.hexie.free_paint.wrapped_sides"));
    }

    private void loadPresetIntoCanvas(PaintPresetEntry preset) {
        if (preset == null) return;
        loadConfigIntoWorkspace(preset.config().withPreset(preset.id(), preset.name()), true);
        setStatus(Component.translatable("gui.hexie.free_paint.preset_loaded", preset.name()).getString());
    }

    private CrhPanelBinaryCodec.PanelData buildPanelDataFromWorkspace() {
        int sz = resolution.size();
        Map<PaintFace, int[]> map = new EnumMap<>(PaintFace.class);
        map.put(PaintFace.FRONT, facePixels.get(PaintFace.FRONT).clone());
        if (backMode == PaintBackMode.INDEPENDENT && customizedFaces.contains(PaintFace.BACK)) {
            map.put(PaintFace.BACK, facePixels.get(PaintFace.BACK).clone());
        }
        if (sideMode == PaintSideMode.UNIFIED_SIDE) {
            map.put(PaintFace.TOP, facePixels.get(PaintFace.TOP).clone());
        } else if (sideMode == PaintSideMode.INDEPENDENT_SIDES) {
            for (PaintFace side : new PaintFace[]{PaintFace.TOP, PaintFace.BOTTOM, PaintFace.LEFT, PaintFace.RIGHT}) {
                if (customizedFaces.contains(side)) {
                    map.put(side, facePixels.get(side).clone());
                }
            }
        }
        int sampledEdge = PaintImageCodec.sampleEdgeColorRgb(sz, facePixels.get(PaintFace.FRONT));
        String pname = presetNameBox != null ? presetNameBox.getValue().trim() : "";
        return new CrhPanelBinaryCodec.PanelData(
                CrhPanelType.FLAT_PANEL,
                resolution,
                thickness,
                depthOffset,
                backMode,
                sideMode,
                sampledEdge,
                map,
                pname,
                CrhPanelStorage.currentAuthorName(),
                System.currentTimeMillis(),
                "1.21.1"
        );
    }

    private CrhPanelBinaryCodec.PanelData buildPanelDataFromPreset(PaintPresetEntry entry) {
        FreePaintConfig cfg = entry.config();
        int sz = cfg.resolution().size();
        Map<PaintFace, int[]> map = new EnumMap<>(PaintFace.class);
        map.put(PaintFace.FRONT, loadPixelsOrDefault(cfg.frontHash(), sz, PaintFace.FRONT, cfg.edgeColorRgb()));
        if (cfg.backMode() == PaintBackMode.INDEPENDENT && cfg.hasBackTexture()) {
            map.put(PaintFace.BACK, loadPixelsOrDefault(cfg.backHash(), sz, PaintFace.BACK, cfg.edgeColorRgb()));
        }
        if (cfg.sideMode() == PaintSideMode.UNIFIED_SIDE && !cfg.topHash().isEmpty()) {
            map.put(PaintFace.TOP, loadPixelsOrDefault(cfg.topHash(), sz, PaintFace.TOP, cfg.edgeColorRgb()));
        } else if (cfg.sideMode() == PaintSideMode.INDEPENDENT_SIDES) {
            for (PaintFace side : new PaintFace[]{PaintFace.TOP, PaintFace.BOTTOM, PaintFace.LEFT, PaintFace.RIGHT}) {
                String h = cfg.rawHash(side);
                if (!h.isEmpty()) {
                    map.put(side, loadPixelsOrDefault(h, sz, side, cfg.edgeColorRgb()));
                }
            }
        }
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
                CrhPanelStorage.currentAuthorName(),
                System.currentTimeMillis(),
                "1.21.1"
        );
    }

    private void exportPresetQuick(PaintPresetEntry entry) {
        if (entry == null) return;
        try {
            CrhPanelBinaryCodec.PanelData data = buildPanelDataFromPreset(entry);
            CrhPanelStorage.SaveOutcome out = CrhPanelStorage.saveToLibrary(data, entry.name());
            setStatus(tr("gui.hexie.free_paint.share_exported_ok",
                    out.file().getFileName().toString(),
                    CrhPanelStorage.formatBytes(out.byteSize()),
                    CrhPanelStorage.formatCodecSummary(out.chosenCodecs())));
        } catch (Throwable ex) {
            setStatus(tr("gui.hexie.free_paint.share_export_fail", ex.getMessage()));
        }
    }

    private void applyImportedPanelData(CrhPanelBinaryCodec.PanelData data) {
        if (data == null) return;
        pushUndoSnapshot(PaintFace.FRONT);
        this.resolution = data.resolution();
        this.backMode = data.backMode();
        this.sideMode = data.sideMode();
        this.thickness = data.thickness();
        this.depthOffset = data.depthOffset();
        this.edgeColorRgb = data.edgeColorRgb();
        this.presetId = "";
        if (presetNameBox != null && !data.name().isEmpty()) {
            presetNameBox.setValue(data.name());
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
        for (PaintFace side : new PaintFace[]{PaintFace.TOP, PaintFace.BOTTOM, PaintFace.LEFT, PaintFace.RIGHT}) {
            int[] spx = data.facePixels().get(side);
            if (spx != null && spx.length == sz * sz) {
                facePixels.put(side, spx.clone());
                customizedFaces.add(side);
            } else {
                int[] solid = new int[sz * sz];
                Arrays.fill(solid, edgeArgb);
                facePixels.put(side, solid);
            }
        }

        undoStack.clear();
        redoStack.clear();
        viewport3D.markAllDirty();
        String label = data.name().isEmpty() ? tr("gui.hexie.free_paint.default_preset_name") : data.name();
        setStatus(tr("gui.hexie.free_paint.share_imported_ok", label));
    }

    private record EncodedBundle(FreePaintConfig config, Map<String, byte[]> newBlobsForServer) {}

    private EncodedBundle buildEncodedConfig() {
        try {
            int sz = resolution.size();
            var client = HexieBridges.Client.freePaintClient();
            Map<String, byte[]> allEncoded = new LinkedHashMap<>();

            String frontHash = encodeFaceBlob(sz, facePixels.get(PaintFace.FRONT), allEncoded, client);

            String backHash = "";
            if (backMode == PaintBackMode.INDEPENDENT && customizedFaces.contains(PaintFace.BACK)) {
                backHash = encodeFaceBlob(sz, facePixels.get(PaintFace.BACK), allEncoded, client);
            }

            String topHash = "", bottomHash = "", leftHash = "", rightHash = "";
            if (sideMode == PaintSideMode.UNIFIED_SIDE) {
                topHash = encodeFaceBlob(sz, facePixels.get(PaintFace.TOP), allEncoded, client);
            } else if (sideMode == PaintSideMode.INDEPENDENT_SIDES) {
                if (customizedFaces.contains(PaintFace.TOP)) {
                    topHash = encodeFaceBlob(sz, facePixels.get(PaintFace.TOP), allEncoded, client);
                }
                if (customizedFaces.contains(PaintFace.BOTTOM)) {
                    bottomHash = encodeFaceBlob(sz, facePixels.get(PaintFace.BOTTOM), allEncoded, client);
                }
                if (customizedFaces.contains(PaintFace.LEFT)) {
                    leftHash = encodeFaceBlob(sz, facePixels.get(PaintFace.LEFT), allEncoded, client);
                }
                if (customizedFaces.contains(PaintFace.RIGHT)) {
                    rightHash = encodeFaceBlob(sz, facePixels.get(PaintFace.RIGHT), allEncoded, client);
                }
            }

            int sampledEdge = PaintImageCodec.sampleEdgeColorRgb(sz, facePixels.get(PaintFace.FRONT));
            String pname = presetNameBox != null ? presetNameBox.getValue().trim() : "";
            FreePaintConfig cfg = new FreePaintConfig(
                    frontHash, backHash, resolution, backMode, sideMode,
                    topHash, bottomHash, leftHash, rightHash,
                    thickness, depthOffset, sampledEdge, presetId, pname);

            Map<String, byte[]> uploadBlobs = new LinkedHashMap<>();
            for (var e : allEncoded.entrySet()) {
                if (client == null || !client.serverKnowsHash(e.getKey())) {
                    uploadBlobs.put(e.getKey(), e.getValue());
                }
            }
            return new EncodedBundle(cfg, uploadBlobs);
        } catch (Throwable t) {
            setStatus("Encode failed: " + t.getMessage());
            return null;
        }
    }

    private static String encodeFaceBlob(int sz, int[] pixels, Map<String, byte[]> out,
                                         willow.train.hexie.bridge.paint.FreePaintClientBridge client) throws Exception {
        byte[] png = PaintImageCodec.encodeArgbToPng(sz, pixels);
        String hash = PaintLimits.sha256Hex(png);
        if (client != null) client.putLocalBlob(hash, png);
        out.putIfAbsent(hash, png);
        return hash;
    }

    private void commitApplyAndClose() {
        EncodedBundle bundle = buildEncodedConfig();
        if (bundle == null) return;
        if (onApply != null) {
            onApply.accept(bundle.config);
        }
        onClose();
    }

    private void commitSavePreset() {
        EncodedBundle bundle = buildEncodedConfig();
        if (bundle == null) return;
        String name = presetNameBox != null ? presetNameBox.getValue().trim() : "";
        if (name.isEmpty()) {
            name = Component.translatable("gui.hexie.free_paint.default_preset_name").getString();
            if (presetNameBox != null) presetNameBox.setValue(name);
        }
        String newId = (presetId == null || presetId.isEmpty()) ? UUID.randomUUID().toString() : presetId;
        presetId = newId;
        FreePaintConfig withPreset = bundle.config.withPreset(newId, name);
        HexieBridges.sync().sendFreePaintPresetSave(newId, name, withPreset, bundle.newBlobsForServer);
        var client = HexieBridges.Client.freePaintClient();
        if (client != null) client.setActiveStampConfig(withPreset);
        setStatus(Component.translatable("gui.hexie.free_paint.preset_saved", name).getString());
    }

    @Override
    public void renderBackground(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        // Rendered inside render() to preserve Mac OS X Aqua Genie animation cleanly.
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        // Sample entrance progress ONCE for this entire frame so the viewport body and the flying overlay
        // can NEVER disagree across the boundary millisecond (eliminates 1-frame empty/black blink).
        float entranceT = entranceAnimator.updateFrame();
        boolean entranceActiveThisFrame = entranceAnimator.isActive();

        // Phase 1: Wait until the 3D panel is nearly done flying in (~72%) before launching the Genie window effect!
        if (!genieOpenTriggered) {
            viewport3D.prepareTargetForEntrance(screenWinX, screenWinY, uiScale,
                    VIEW_X, VIEW_Y, VIEW_W, VIEW_H, resolution.size(), this::displayPixelsFor);
            if (!entranceActiveThisFrame || entranceT >= 0.72f) {
                genieOpenTriggered = true;
                genieEffect.startOpen();
            } else {
                entranceAnimator.renderOverlay(gui, width, height, viewport3D, thickness, depthOffset, entranceT);
                return;
            }
        }

        if (genieEffect.isAnimating()) {
            boolean wasClosing = genieEffect.isClosing();
            // Always capture the genie FBO with the panel hidden when opening, because the live 3D overlay
            // renders cleanly on top and hands off directly to the live viewport the exact frame Genie ends.
            boolean stillAnimating = genieEffect.renderFrame(
                    gui, width, height, screenWinX, screenWinY, scaledWinW, scaledWinH,
                    InteractionHand.MAIN_HAND,
                    () -> renderScaledWindow(gui, -1000, -1000, partialTick, !wasClosing));
            if (stillAnimating) {
                // Keep the arriving 3D panel smoothly floating on top while the Genie window pops open to catch it!
                if (!wasClosing && !view2DMode) {
                    if (entranceActiveThisFrame) {
                        entranceAnimator.renderOverlay(gui, width, height, viewport3D, thickness, depthOffset, entranceT);
                    } else {
                        entranceAnimator.renderLandedOverlay(gui, viewport3D, thickness, depthOffset);
                    }
                }
                return;
            }
            if (wasClosing) {
                finishClosingNow();
                return;
            }
            // Genie just finished on this frame: fall through directly into the normal live render below
            // WITHOUT drawing a duplicate overlay on top of the already-finished frame.
        }

        renderTransparentBackground(gui);
        boolean hideViewportBody = !view2DMode && entranceActiveThisFrame;
        renderScaledWindow(gui, mouseX, mouseY, partialTick, hideViewportBody);

        if (hideViewportBody) {
            entranceAnimator.renderOverlay(gui, width, height, viewport3D, thickness, depthOffset, entranceT);
        }

        // Flush & clear depth buffer before modal popups so underlying EditBox / 3D layers can never bleed through!
        if (colorPicker != null || texturePicker != null || cropOverlay != null || sharePopup != null) {
            gui.flush();
            com.mojang.blaze3d.systems.RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT,
                    net.minecraft.client.Minecraft.ON_OSX);
        }
        if (colorPicker != null) colorPicker.render(gui, font, mouseX, mouseY);
        if (texturePicker != null) texturePicker.render(gui, font, mouseX, mouseY);
        if (cropOverlay != null) cropOverlay.render(gui, font, mouseX, mouseY);
        if (sharePopup != null) sharePopup.render(gui, font, mouseX, mouseY);
    }

    private void renderScaledWindow(GuiGraphics gui, int screenMouseX, int screenMouseY, float partialTick,
                                    boolean hideViewportBody) {
        int localMouseX = (int) Math.floor(toLocalX(screenMouseX));
        int localMouseY = (int) Math.floor(toLocalY(screenMouseY));

        gui.pose().pushPose();
        gui.pose().translate(screenWinX, screenWinY, 0.0f);
        if (uiScale < 0.999f) {
            gui.pose().scale(uiScale, uiScale, 1.0f);
        }
        renderWindowLocal(gui, localMouseX, localMouseY, screenMouseX, screenMouseY, partialTick, hideViewportBody);
        gui.pose().popPose();
    }

    /**
     * Renders the entire logical [0..WIN_W] x [0..WIN_H] window in strict Mac OS X 10.4 Tiger Aqua style
     * (modeled after Apple Preview 3.0 &amp; Keynote 2.0 Graphics Studio: unified brushed-aluminum titlebar/toolbar,
     * traffic-light orbs, NSSegmentedControl capsules, NSPopUpButtons, classic pinstripe canvas with NSBox wells,
     * interactive Crystal-Orb Metrics sliders, Finder source-list Inspector drawer, and pulsing Aqua gel default button).
     */
    private void renderWindowLocal(GuiGraphics gui, int mouseX, int mouseY,
                                   int screenMouseX, int screenMouseY, float partialTick,
                                   boolean hideViewportBody) {
        boolean modalOpen = colorPicker != null || texturePicker != null || cropOverlay != null || sharePopup != null;
        int effMx = modalOpen ? -1000 : mouseX;
        int effMy = modalOpen ? -1000 : mouseY;

        // 1. Authentic rounded Mac OS X Tiger window chrome with 2px horizontal pinstripe canvas
        AquaTheme.drawWindowFrame(gui, 0, 0, WIN_W, WIN_H, HEADER_H, TOP_AREA_H, 0, FOOTER_H, true);

        // Seamless Mac OS X 10.4 Tiger Unified Titlebar + Toolbar metallic gradient (blends HEADER into TOOLBAR)
        gui.fillGradient(1, 8, WIN_W - 1, TOP_AREA_H, 0xFFE3E7EE, 0xFFC2C9D4);
        gui.hLine(8, WIN_W - 9, 1, AquaTheme.BORDER_HIGHLIGHT);
        gui.hLine(1, WIN_W - 2, TOP_AREA_H, 0xFF838C9A);
        gui.hLine(1, WIN_W - 2, TOP_AREA_H + 1, 0xAAFFFFFF);

        // Right-column Finder/Preview blue-gray Inspector Source-List backdrop + crisp vertical metallic dividers
        gui.fill(RIGHT_X, TOP_AREA_H + 1, WIN_W - 1, WIN_H - FOOTER_H, AquaTheme.SIDEBAR_BG);
        gui.vLine(LEFT_W, TOP_AREA_H + 1, WIN_H - FOOTER_H - 1, AquaTheme.BORDER_INNER);
        gui.vLine(LEFT_W + 1, TOP_AREA_H + 1, WIN_H - FOOTER_H - 1, 0x99FFFFFF);
        gui.vLine(RIGHT_X, TOP_AREA_H + 1, WIN_H - FOOTER_H - 1, AquaTheme.BORDER_INNER);

        // 2. Titlebar: Traffic-Light Stoplights (Red=Close, Yellow=3D/2D, Green=Iso Reset) + Proxy Icon + Etched Title
        boolean closeHov = hit(effMx, effMy, 8, 6, 8, 8);
        boolean minHov = hit(effMx, effMy, 20, 6, 8, 8);
        boolean zoomHov = hit(effMx, effMy, 32, 6, 8, 8);
        AquaTheme.drawTrafficLights(gui, 8, 6, closeHov, minHov, zoomHov);

        String header = titleSuffix.isEmpty() ? title.getString() : (title.getString() + " — " + titleSuffix);
        int titleW = AquaTheme.textWidth(font, header);
        int titleCx = WIN_W / 2 + 5;
        // Tiny live document proxy icon (classic Mac OS X titlebar document swatch)
        int proxyX = titleCx - titleW / 2 - 14;
        gui.fill(proxyX, 5, proxyX + 10, 15, 0xFF000000 | currentColorRgb);
        gui.fill(proxyX + 1, 6, proxyX + 9, 9, 0x38FFFFFF);
        gui.renderOutline(proxyX, 5, 10, 10, 0xFF5D6775);
        // Engraved Mac OS X titlebar typography (1px white bottom highlight + crisp dark graphite)
        AquaTheme.drawTextCentered(gui, font, header, titleCx, 6.8f, 0xB8FFFFFF);
        AquaTheme.drawTextCentered(gui, font, header, titleCx, 6.0f, AquaTheme.TEXT_PRIMARY);

        // 3. Unified Tiger Toolbar Row 1 (y = 20, h = 16): Segmented Controls + Action Capsules + NSPopUpButtons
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
        AquaTheme.drawPopupButton(gui, font, 281, r1, 118, 16, backModeLabel(),
                hit(effMx, effMy, 281, r1, 118, 16), backMode != PaintBackMode.INDEPENDENT);
        AquaTheme.drawPopupButton(gui, font, 403, r1, 117, 16, sideModeLabel(),
                hit(effMx, effMy, 403, r1, 117, 16), sideMode != PaintSideMode.AUTO_EDGE);

        // 4. Unified Tiger Toolbar Row 2 (y = 38, h = 16): 6-Face Joined Segmented Control + Studio Controls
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

        AquaTheme.drawSegmentedControl(gui, font, 244, r2, 16,
                new String[]{tr("gui.hexie.free_paint.cam_reset")}, new int[]{48}, -1, effMx, effMy);
        AquaTheme.drawSegmentedControl(gui, font, 298, r2, 16,
                new String[]{viewport3D.isShadingEnabled()
                        ? tr("gui.hexie.free_paint.lit") : tr("gui.hexie.free_paint.unlit")},
                new int[]{54}, viewport3D.isShadingEnabled() ? -1 : 0, effMx, effMy);
        AquaTheme.drawSegmentedControl(gui, font, 358, r2, 16,
                new String[]{tr("gui.hexie.free_paint.wrap_sides")}, new int[]{162}, -1, effMx, effMy);

        // 5. Left Column: Classic Aqua NSBox Tool / Transform / Color Palette
        renderLeftPanel(gui, effMx, effMy);

        // 6. Center Stage: Recessed Mac OS X Studio Viewport (3D Direct Painting or 2D Flat View)
        gui.fill(VIEW_X - 1, VIEW_Y - 1, VIEW_X + VIEW_W + 1, VIEW_Y + VIEW_H + 1, 0xFF6B7482);
        gui.hLine(VIEW_X - 1, VIEW_X + VIEW_W, VIEW_Y + VIEW_H + 1, 0xCCFFFFFF);
        if (!view2DMode) {
            lastHoverHit = (modalOpen || hideViewportBody)
                    ? null : viewport3D.pick(screenMouseX, screenMouseY, resolution.size(), thickness, depthOffset);
            viewport3D.render(gui, VIEW_X, VIEW_Y, VIEW_W, VIEW_H,
                    resolution.size(), thickness, depthOffset,
                    showGrid, activeFace, lastHoverHit, hideViewportBody, this::displayPixelsFor);
            if (!hideViewportBody && (viewportCtrlDragMode != 0
                    || ((draggingThicknessSlider || draggingOffsetSlider) && hasControlDown()))) {
                boolean isPos = viewportCtrlDragMode == 1 || (viewportCtrlDragMode == 0 && draggingOffsetSlider);
                String ctrlHud = isPos
                        ? tr("gui.hexie.free_paint.ctrl_offset_hud", PaintLimits.formatSignedTenth(depthOffset))
                        : tr("gui.hexie.free_paint.ctrl_thickness_hud", PaintLimits.formatTenth(thickness));
                gui.fill(VIEW_X + 3, VIEW_Y + 3, VIEW_X + VIEW_W - 3, VIEW_Y + 15, 0xCC164A8A);
                gui.renderOutline(VIEW_X + 3, VIEW_Y + 3, VIEW_W - 6, 12, 0xFF6AB3FF);
                AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, ctrlHud, VIEW_W - 12),
                        VIEW_X + VIEW_W / 2, VIEW_Y + 5, 0xFFFFFFFF);
            }
            String hud = hideViewportBody
                    ? tr(entranceAnimator.currentStyle().langKey)
                    : lastHoverHit != null
                            ? faceShortLabel(lastHoverHit.face()) + " (" + lastHoverHit.px() + "," + lastHoverHit.py() + ")"
                            : tr("gui.hexie.free_paint.viewport_hint");
            gui.fill(VIEW_X + 3, VIEW_Y + VIEW_H - 13, VIEW_X + VIEW_W - 3, VIEW_Y + VIEW_H - 2, 0xA8121720);
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, hud, VIEW_W - 10),
                    VIEW_X + 6, VIEW_Y + VIEW_H - 11, 0xFFE3ECF8);
        } else {
            lastHoverHit = null;
            render2DCanvas(gui, effMx, effMy, modalOpen);
        }

        // 7. Metrics Inspector NSBox beneath viewport: Interactive Aqua Crystal-Orb Sliders + Steppers
        renderGeometryControls(gui, effMx, effMy);

        // 8. Right Column: Mac OS X Tiger Source-List Preset Inspector Drawer
        renderRightPresetsPanel(gui, effMx, effMy, partialTick);

        // 9. Brushed-Silver Dialog Footer: Status Hint + Silver [Cancel] + Pulsing Blue Gel [Apply]
        int fy = WIN_H - FOOTER_H;
        if (!statusMsg.isEmpty() && System.currentTimeMillis() < statusUntilMs) {
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, statusMsg, 356), 12, fy + 9, AquaTheme.TEXT_HEADER_NAVY);
        } else {
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, tr("gui.hexie.free_paint.footer_hint_3d"), 356),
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
        // Group 1: Tools NSBox (x=6..102, y=62..130)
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

        // Group 2: Transform & History NSBox (x=6..102, y=134..182)
        AquaTheme.drawGroupBox(gui, 6, 134, 96, 48);
        int uy = 149;
        AquaTheme.drawSegmentedControl(gui, font, 10, uy - 10, 15,
                new String[]{"H↔", "V↕", "90°"}, new int[]{29, 29, 30}, -1, mouseX, mouseY);
        drawBtn(gui, 10, uy + 10, 30, 15, tr("gui.hexie.free_paint.grid"), mouseX, mouseY, showGrid);
        AquaTheme.drawSegmentedControl(gui, font, 42, uy + 10, 15,
                new String[]{"↩", "↪"}, new int[]{28, 28}, -1, mouseX, mouseY);

        // Group 3: Mac OS X Color Well & Railway Swatches NSBox (x=6..102, y=186..293)
        AquaTheme.drawGroupBox(gui, 6, 186, 96, 107);
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint.color"), 11, 189, AquaTheme.TEXT_HEADER_NAVY);
        String hex = String.format("#%06X", currentColorRgb);
        AquaTheme.drawText(gui, font, hex, 54, 189, AquaTheme.TEXT_SECONDARY);

        // Classic Mac OS X recessed Color Well (clicking opens AquaColorPicker wheel)
        AquaTheme.drawClickableSwatch(gui, 10, 201, 88, 16, currentColorRgb,
                hit(mouseX, mouseY, 10, 201, 88, 16));

        int py = 221;
        for (int i = 0; i < RAILWAY_SWATCHES.length; i++) {
            int sx = 11 + (i % 4) * 22;
            int sy = py + (i / 4) * 16;
            int rgb = RAILWAY_SWATCHES[i];
            boolean swHov = hit(mouseX, mouseY, sx, sy, 20, 14);
            AquaTheme.drawClickableSwatch(gui, sx, sy, 20, 14, rgb, swHov);
            if (rgb == currentColorRgb) {
                gui.renderOutline(sx - 1, sy - 1, 22, 16, AquaTheme.AQUA_BLUE);
            }
        }

        // Active face resolution badge at bottom of Color Well
        int effW = activeFace.effectiveWidth(resolution.size(), thickness);
        int effH = activeFace.effectiveHeight(resolution.size(), thickness);
        String faceInfo = faceShortLabel(activeFace) + " · " + effW + "×" + effH;
        gui.fill(10, 274, 98, 288, 0xFFD9E3F0);
        gui.renderOutline(10, 274, 88, 14, 0xFF9FB0C6);
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, faceInfo, 84),
                54, 277, AquaTheme.TEXT_HEADER_NAVY);
    }

    private void render2DCanvas(GuiGraphics gui, int mouseX, int mouseY, boolean modalOpen) {
        gui.fill(VIEW_X, VIEW_Y, VIEW_X + VIEW_W, VIEW_Y + VIEW_H, 0xFF20252E);
        int sz = resolution.size();
        int effW = activeFace.effectiveWidth(sz, thickness);
        int effH = activeFace.effectiveHeight(sz, thickness);
        int cell = Math.max(4, Math.min((VIEW_W - 12) / effW, (VIEW_H - 22) / effH));
        int cw = effW * cell;
        int ch = effH * cell;
        int cx = VIEW_X + (VIEW_W - cw) / 2;
        int cy = VIEW_Y + (VIEW_H - 14 - ch) / 2;

        int[] display = displayPixelsFor(activeFace);
        for (int y = 0; y < effH; y++) {
            for (int x = 0; x < effW; x++) {
                int rx = cx + x * cell;
                int ry = cy + y * cell;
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
        gui.renderOutline(cx - 1, cy - 1, cw + 2, ch + 2, AquaTheme.AQUA_BLUE);

        boolean locked = activeFace == PaintFace.BACK && backMode != PaintBackMode.INDEPENDENT;
        if (!locked && !modalOpen && mouseX >= cx && mouseX < cx + cw && mouseY >= cy && mouseY < cy + ch) {
            int px = (mouseX - cx) / cell;
            int py = (mouseY - cy) / cell;
            gui.renderOutline(cx + px * cell, cy + py * cell, cell, cell, 0xFFFFFFFF);
        }
        if (locked) {
            gui.fill(VIEW_X + 4, VIEW_Y + VIEW_H - 18, VIEW_X + VIEW_W - 4, VIEW_Y + VIEW_H - 2, 0xCC181E28);
            AquaTheme.drawTextCentered(gui, font, tr("gui.hexie.free_paint.back_readonly"),
                    VIEW_X + VIEW_W / 2, VIEW_Y + VIEW_H - 14, 0xFFE6C229);
        }
    }

    /** Keynote / Preview Metrics Inspector NSBox with interactive Aqua Crystal-Orb Sliders + fine steppers. */
    private void renderGeometryControls(GuiGraphics gui, int mouseX, int mouseY) {
        int bx = VIEW_X;
        int by = 244;
        int bw = VIEW_W;
        int bh = 49;
        AquaTheme.drawGroupBox(gui, bx, by, bw, bh);

        // Row 1: Thickness (1..16)
        int r1y = by + 4;
        boolean tFine = draggingThicknessSlider && hasControlDown();
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, tr("gui.hexie.free_paint.thickness", PaintLimits.formatTenth(thickness)), 58),
                bx + 6, r1y + 3, tFine ? AquaTheme.TEXT_HEADER_NAVY : AquaTheme.TEXT_PRIMARY);
        drawBtn(gui, bx + 64, r1y, 15, 14, "-", mouseX, mouseY, false);
        float tNorm = (thickness - PaintLimits.MIN_THICKNESS)
                / Math.max(1.0f, PaintLimits.MAX_THICKNESS - PaintLimits.MIN_THICKNESS);
        boolean tSliderHov = draggingThicknessSlider || hit(mouseX, mouseY, bx + 82, r1y, 106, 14);
        AquaTheme.drawAquaSlider(gui, bx + 82, r1y, 106, tNorm, tSliderHov);
        drawBtn(gui, bx + 191, r1y, 15, 14, "+", mouseX, mouseY, false);

        // Row 2: Depth Offset (-8 .. +(16 - thickness))
        int r2y = by + 20;
        float maxOff = Math.max(0.0f, 16.0f - thickness);
        float minOff = PaintLimits.MIN_DEPTH_OFFSET;
        boolean oFine = draggingOffsetSlider && hasControlDown();
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, tr("gui.hexie.free_paint.offset", PaintLimits.formatSignedTenth(depthOffset)), 58),
                bx + 6, r2y + 3, oFine ? AquaTheme.TEXT_HEADER_NAVY : AquaTheme.TEXT_PRIMARY);
        drawBtn(gui, bx + 64, r2y, 15, 14, "-", mouseX, mouseY, false);
        float oNorm = (depthOffset - minOff) / Math.max(1.0f, maxOff - minOff);
        boolean oSliderHov = draggingOffsetSlider || hit(mouseX, mouseY, bx + 82, r2y, 106, 14);
        AquaTheme.drawAquaSlider(gui, bx + 82, r2y, 106, oNorm, oSliderHov);
        drawBtn(gui, bx + 191, r2y, 15, 14, "+", mouseX, mouseY, false);

        // Clean muted hint below sliders
        AquaTheme.drawTextCentered(gui, font,
                AquaTheme.trimText(font, tr("gui.hexie.free_paint.geom_live_hint"), bw - 8),
                bx + bw / 2, by + 37, AquaTheme.TEXT_SECONDARY);
    }

    private void renderRightPresetsPanel(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        int rx = RIGHT_X + 6;
        int rw = WIN_W - RIGHT_X - 12;

        var client = HexieBridges.Client.freePaintClient();
        List<PaintPresetEntry> presets = client != null
                ? client.savedPresets().stream().filter(PaintPresetEntry::isFlatPanel).toList()
                : List.of();

        // Source-List header + Finder pill count badge
        AquaTheme.drawText(gui, font, Component.translatable("gui.hexie.free_paint.presets_title"),
                rx + 1, 62, AquaTheme.TEXT_HEADER_NAVY);
        String countStr = String.valueOf(presets.size());
        int cw = Math.max(16, AquaTheme.textWidth(font, countStr) + 8);
        int cx = rx + rw - cw;
        gui.fill(cx + 1, 61, cx + cw - 1, 72, 0xFF8EA1BC);
        gui.fill(cx, 62, cx + cw, 71, 0xFF8EA1BC);
        AquaTheme.drawTextCentered(gui, font, countStr, cx + cw / 2, 62.5f, 0xFFFFFFFF);

        // Recessed white Mac OS X Source-List table well (y=76..230)
        int listY = 76;
        int listH = 154;
        gui.fill(rx, listY, rx + rw, listY + listH, 0xFFFFFFFF);
        gui.renderOutline(rx, listY, rw, listH, AquaTheme.BORDER_INNER);
        gui.hLine(rx, rx + rw - 1, listY + listH, 0xAAFFFFFF);

        boolean hasScroll = presets.size() > PRESET_VISIBLE_ROWS;
        int innerW = hasScroll ? (rw - 10) : (rw - 2);
        int rowH = 25;
        for (int i = 0; i < PRESET_VISIBLE_ROWS; i++) {
            int idx = presetScroll + i;
            if (idx >= presets.size()) break;
            PaintPresetEntry entry = presets.get(idx);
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

            // Glossy beveled swatch thumbnail
            int swX = rx + 5, swY = y0 + 5;
            gui.fill(swX, swY, swX + 14, swY + 14, 0xFF000000 | entry.config().edgeColorRgb());
            gui.fill(swX + 1, swY + 1, swX + 13, swY + 5, 0x33FFFFFF);
            gui.renderOutline(swX, swY, 14, 14, selected ? 0xDDFFFFFF : 0xFF7D8796);

            String label = AquaTheme.trimText(font, entry.name(), innerW - 58);
            if (selected) {
                AquaTheme.drawText(gui, font, label, rx + 23, y0 + 4.5f, 0x550C2B5C);
                AquaTheme.drawText(gui, font, label, rx + 23, y0 + 3.5f, 0xFFFFFFFF);
            } else {
                AquaTheme.drawText(gui, font, label, rx + 23, y0 + 3.5f, AquaTheme.TEXT_PRIMARY);
            }
            String meta = entry.config().resolution().size() + "px · T:" + PaintLimits.formatTenth(entry.config().thickness());
            AquaTheme.drawText(gui, font, meta, rx + 23, y0 + 14,
                    selected ? 0xFFE3F0FF : AquaTheme.TEXT_SECONDARY);

            // Export (↑) & Delete (×) mini Aqua pills
            boolean expHov = hit(mouseX, mouseY, expX, y0 + 5, 14, 14);
            AquaTheme.drawCompactPill(gui, expX, y0 + 5, 14, 14, expHov ? 2 : 0);
            AquaTheme.drawTextCentered(gui, font, "↑", expX + 7, y0 + 8, expHov ? 0xFFFFFFFF : AquaTheme.TEXT_HEADER_NAVY);

            boolean delHov = hit(mouseX, mouseY, delX, y0 + 5, 14, 14);
            if (delHov) {
                gui.fill(delX + 1, y0 + 5, delX + 13, y0 + 19, 0xFFD94A4A);
                gui.renderOutline(delX, y0 + 5, 14, 14, 0xFFA62828);
            } else {
                AquaTheme.drawCompactPill(gui, delX, y0 + 5, 14, 14, 0);
            }
            AquaTheme.drawTextCentered(gui, font, "×", delX + 7, y0 + 8, delHov ? 0xFFFFFFFF : AquaTheme.TEXT_SECONDARY);
        }

        if (presets.isEmpty()) {
            AquaTheme.drawTextCentered(gui, font, tr("gui.hexie.free_paint.no_presets"),
                    rx + rw / 2, listY + 72, AquaTheme.TEXT_DISABLED);
        }
        if (hasScroll) {
            int maxScroll = Math.max(0, presets.size() - PRESET_VISIBLE_ROWS);
            AquaTheme.drawVerticalScrollbar(gui, rx + rw - 8, listY + 2, listH - 4,
                    presetScroll, maxScroll, PRESET_VISIBLE_ROWS, presets.size());
        }

        // Crisp white recessed AquaEditBox + Save & Share pills
        if (presetNameBox != null) {
            if (colorPicker == null && texturePicker == null && cropOverlay == null && sharePopup == null) {
                presetNameBox.render(gui, mouseX, mouseY, partialTick);
            } else {
                // Crisp recessed Aqua placeholder while a modal popup is open so text can never bleed over Z
                AquaTheme.blitNineSlice(gui, rx, 236, 114, 18, 0, 120, 64, 18, 4, 4);
                String val = presetNameBox.getValue();
                if (!val.isEmpty()) {
                    AquaTheme.drawText(gui, font, AquaTheme.trimText(font, val, 106), rx + 5, 241, AquaTheme.TEXT_PRIMARY);
                }
            }
        }
        AquaTheme.drawAquaPill(gui, font, rx + 118, 236, 64, 18,
                tr("gui.hexie.free_paint.save_preset"),
                hit(mouseX, mouseY, rx + 118, 236, 64, 18), true, false);
        AquaTheme.drawAquaPill(gui, font, rx, 260, rw, 18,
                tr("gui.hexie.free_paint.share_btn"),
                hit(mouseX, mouseY, rx, 260, rw, 18), false, false);
    }

    private void drawBtn(GuiGraphics gui, int bx, int by, int bw, int bh, String label, int mx, int my, boolean active) {
        boolean hov = hit(mx, my, bx, by, bw, bh);
        AquaTheme.drawAquaPill(gui, font, bx, by, bw, bh, label, hov, active, false);
    }

    private void applyThicknessFromSliderX(double mx) {
        double sliderX = VIEW_X + 82.0;
        double sliderW = 106.0;
        double norm = Mth.clamp((mx - sliderX - 7.0) / (sliderW - 14.0), 0.0, 1.0);
        float next = Math.round(PaintLimits.MIN_THICKNESS
                + norm * (PaintLimits.MAX_THICKNESS - PaintLimits.MIN_THICKNESS));
        thickness = PaintLimits.clampThickness(next);
        depthOffset = PaintLimits.quantizeTenth(Math.min(depthOffset, Math.max(0.0f, 16.0f - thickness)));
    }

    private void applyOffsetFromSliderX(double mx) {
        double sliderX = VIEW_X + 82.0;
        double sliderW = 106.0;
        float minOff = PaintLimits.MIN_DEPTH_OFFSET;
        float maxOff = Math.max(0.0f, 16.0f - thickness);
        double norm = Mth.clamp((mx - sliderX - 7.0) / (sliderW - 14.0), 0.0, 1.0);
        float next = Math.round(minOff + norm * (maxOff - minOff));
        depthOffset = PaintLimits.quantizeTenth(Math.max(minOff, Math.min(maxOff, next)));
    }

    private String backModeLabel() {
        return switch (backMode) {
            case INDEPENDENT -> tr("gui.hexie.free_paint.back_independent");
            case MIRROR_FRONT -> tr("gui.hexie.free_paint.back_mirror");
            case DEFAULT_25G_BACK -> tr("gui.hexie.free_paint.back_25g");
        };
    }

    private String sideModeLabel() {
        return switch (sideMode) {
            case AUTO_EDGE -> tr("gui.hexie.free_paint.side_auto");
            case UNIFIED_SIDE -> tr("gui.hexie.free_paint.side_unified");
            case INDEPENDENT_SIDES -> tr("gui.hexie.free_paint.side_independent");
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

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    private static boolean isInViewportLocal(double lx, double ly) {
        return lx >= VIEW_X && lx < VIEW_X + VIEW_W && ly >= VIEW_Y && ly < VIEW_Y + VIEW_H;
    }

    private int[] pick2DPixel(double lx, double ly) {
        int sz = resolution.size();
        int effW = activeFace.effectiveWidth(sz, thickness);
        int effH = activeFace.effectiveHeight(sz, thickness);
        int cell = Math.max(4, Math.min((VIEW_W - 12) / effW, (VIEW_H - 22) / effH));
        int cw = effW * cell;
        int ch = effH * cell;
        int cx = VIEW_X + (VIEW_W - cw) / 2;
        int cy = VIEW_Y + (VIEW_H - 14 - ch) / 2;
        if (lx < cx || lx >= cx + cw || ly < cy || ly >= cy + ch) return null;
        int px = Math.clamp((int) ((lx - cx) / cell), 0, effW - 1);
        int py = Math.clamp((int) ((ly - cy) / cell), 0, effH - 1);
        return new int[]{px, py};
    }

    private void applyToolAt(PaintFace face, int px, int py) {
        int sz = resolution.size();
        int effW = face.effectiveWidth(sz, thickness);
        int effH = face.effectiveHeight(sz, thickness);
        if (px < 0 || py < 0 || px >= effW || py >= effH) return;

        if (tool == Tool.EYEDROPPER) {
            int sampled = displayPixelsFor(face)[py * sz + px];
            if (((sampled >>> 24) & 0xFF) > 0) {
                currentColorRgb = sampled & 0xFFFFFF;
                tool = Tool.BRUSH;
            }
            return;
        }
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
        int cx = x0, cy = y0;
        while (true) {
            applyToolAt(face, cx, cy);
            if (cx == x1 && cy == y1) break;
            int e2 = 2 * err;
            if (e2 > -dy) { err -= dy; cx += sx; }
            if (e2 < dx) { err += dx; cy += sy; }
        }
    }

    private static void floodFill(int[] px, int stride, int effW, int effH, int sx, int sy, int replacement) {
        int target = px[sy * stride + sx];
        if (target == replacement) return;
        Deque<Integer> q = new ArrayDeque<>();
        q.add(sy * stride + sx);
        while (!q.isEmpty()) {
            int idx = q.poll();
            if (px[idx] != target) continue;
            px[idx] = replacement;
            int x = idx % stride;
            int y = idx / stride;
            if (x > 0 && px[idx - 1] == target) q.add(idx - 1);
            if (x + 1 < effW && px[idx + 1] == target) q.add(idx + 1);
            if (y > 0 && px[idx - stride] == target) q.add(idx - stride);
            if (y + 1 < effH && px[idx + stride] == target) q.add(idx + stride);
        }
    }

    private void applyLinePreview(PaintFace face, int x0, int y0, int x1, int y1) {
        if (shapeBaseSnapshot == null) return;
        int sz = resolution.size();
        int effW = face.effectiveWidth(sz, thickness);
        int effH = face.effectiveHeight(sz, thickness);
        int[] dst = shapeBaseSnapshot.clone();
        int col = 0xFF000000 | currentColorRgb;
        int dx = Math.abs(x1 - x0), dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1;
        int err = dx - dy;
        int cx = x0, cy = y0;
        while (true) {
            if (cx >= 0 && cy >= 0 && cx < effW && cy < effH) dst[cy * sz + cx] = col;
            if (cx == x1 && cy == y1) break;
            int e2 = 2 * err;
            if (e2 > -dy) { err -= dy; cx += sx; }
            if (e2 < dx) { err += dx; cy += sy; }
        }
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
        int col = 0xFF000000 | currentColorRgb;
        int minX = Math.max(0, Math.min(x0, x1)), maxX = Math.min(effW - 1, Math.max(x0, x1));
        int minY = Math.max(0, Math.min(y0, y1)), maxY = Math.min(effH - 1, Math.max(y0, y1));
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                dst[y * sz + x] = col;
            }
        }
        PaintFace slot = storageFace(face);
        facePixels.put(slot, dst);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
    }

    private void flipHorizontal() {
        if (!prepareFaceForEdit(activeFace)) return;
        pushUndoSnapshot(activeFace);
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
    }

    private void flipVertical() {
        if (!prepareFaceForEdit(activeFace)) return;
        pushUndoSnapshot(activeFace);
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
    }

    private void rotate90() {
        if (!prepareFaceForEdit(activeFace)) return;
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

    private void beginPaintOnFace(PaintFace face, int px, int py) {
        if (tool == Tool.EYEDROPPER) {
            activeFace = face;
            applyToolAt(face, px, py);
            return;
        }
        if (!prepareFaceForEdit(face)) return;
        PaintFace slot = storageFace(face);
        pushUndoSnapshot(face);
        strokeFace = face;
        lastPaintX = px;
        lastPaintY = py;
        if (tool == Tool.LINE || tool == Tool.RECT) {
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

        // Route to presetNameBox in logical coordinates so focus & caret work identically at any uiScale
        if (presetNameBox != null) {
            if (presetNameBox.mouseClicked(mx, my, button)) {
                setFocused(presetNameBox);
                return true;
            } else if (getFocused() == presetNameBox) {
                presetNameBox.setFocused(false);
                setFocused(null);
            }
        }

        // Viewport interactions (3D or 2D)
        if (isInViewportLocal(mx, my)) {
            if (!view2DMode) {
                if (hasControlDown() && (button == 0 || button == 1)) {
                    viewportCtrlDragMode = button == 0 ? 1 : 2;
                    viewportCtrlAccum = 0.0;
                    return true;
                }
                if (button == 1) {
                    if (hasShiftDown()) panning3D = true;
                    else orbiting3D = true;
                    return true;
                }
                if (button == 2) {
                    panning3D = true;
                    return true;
                }
                if (button == 0) {
                    var hit = viewport3D.pick(screenMx, screenMy, resolution.size(), thickness, depthOffset);
                    if (hit != null) {
                        if (hasAltDown()) {
                            int c = displayPixelsFor(hit.face())[hit.py() * resolution.size() + hit.px()];
                            if (((c >>> 24) & 0xFF) > 0) currentColorRgb = c & 0xFFFFFF;
                            activeFace = hit.face();
                        } else {
                            beginPaintOnFace(hit.face(), hit.px(), hit.py());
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

        // Titlebar Traffic Lights: Red = Close, Yellow = 3D/2D Toggle, Green = Iso Reset (Shift+Green = Replay Entrance!)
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

        // Unified Tiger Toolbar Row 1 (y = 20, h = 16)
        int r1 = 20;
        if (hit(mx, my, 8, r1, 42, 16)) { view2DMode = false; return true; }
        if (hit(mx, my, 50, r1, 42, 16)) { view2DMode = true; return true; }
        if (hit(mx, my, 97, r1, 32, 16)) { switchResolution(PaintResolution.RES_16); return true; }
        if (hit(mx, my, 129, r1, 32, 16)) { switchResolution(PaintResolution.RES_32); return true; }
        if (hit(mx, my, 166, r1, 58, 16)) {
            if (!prepareFaceForEdit(activeFace)) return true;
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
            if (!prepareFaceForEdit(activeFace)) return true;
            int sz = resolution.size();
            int effW = activeFace.effectiveWidth(sz, thickness);
            int effH = activeFace.effectiveHeight(sz, thickness);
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
                                    int dr = (d >>> 16) & 0xFF, dg = (d >>> 8) & 0xFF, db = d & 0xFF;
                                    int sr = (src >>> 16) & 0xFF, sg = (src >>> 8) & 0xFF, sb = src & 0xFF;
                                    int inv = 255 - sa;
                                    dst[idx] = 0xFF000000
                                            | (((sr * sa + dr * inv) / 255) << 16)
                                            | (((sg * sa + dg * inv) / 255) << 8)
                                            | ((sb * sa + db * inv) / 255);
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
        if (hit(mx, my, 281, r1, 118, 16)) {
            backMode = backMode.next();
            viewport3D.markFaceDirty(PaintFace.BACK);
            return true;
        }
        if (hit(mx, my, 403, r1, 117, 16)) {
            sideMode = sideMode.next();
            viewport3D.markAllDirty();
            return true;
        }

        // Unified Tiger Toolbar Row 2 (y = 38, h = 16): 6-Face Segmented Control + Studio Controls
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
        if (hit(mx, my, 244, r2, 48, 16)) {
            viewport3D.snapIsoReset();
            if (hasShiftDown() && !view2DMode) {
                entranceAnimator.startRandom(worldAnchor);
                setStatus(tr(entranceAnimator.currentStyle().langKey));
            }
            return true;
        }
        if (hit(mx, my, 298, r2, 54, 16)) {
            viewport3D.toggleShading();
            return true;
        }
        if (hit(mx, my, 358, r2, 162, 16)) {
            wrapFrontEdgesToSides();
            return true;
        }

        // Left Palette: Tools NSBox (y = 77..126)
        Tool[] tools = Tool.values();
        for (int i = 0; i < tools.length; i++) {
            int bx = 10 + (i % 2) * 45;
            int by = 77 + (i / 2) * 17;
            if (hit(mx, my, bx, by, 43, 15)) { tool = tools[i]; return true; }
        }
        // Left Palette: Transform & History NSBox (y = 139..174)
        if (hit(mx, my, 10, 139, 29, 15)) { flipHorizontal(); return true; }
        if (hit(mx, my, 39, 139, 29, 15)) { flipVertical(); return true; }
        if (hit(mx, my, 68, 139, 30, 15)) { rotate90(); return true; }
        if (hit(mx, my, 10, 159, 30, 15)) { showGrid = !showGrid; return true; }
        if (hit(mx, my, 42, 159, 28, 15)) { undo(); return true; }
        if (hit(mx, my, 70, 159, 28, 15)) { redo(); return true; }

        // Left Palette: Mac OS X Color Well & Railway Swatches (y = 201..268)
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

        // Center Metrics Inspector NSBox (y = 244..293): Interactive Aqua Sliders + Steppers
        int r1y = 248;
        float stepDelta = hasControlDown() ? 0.1f : 1.0f;
        if (hit(mx, my, VIEW_X + 64, r1y, 15, 14)) {
            thickness = PaintLimits.clampThickness(thickness - stepDelta);
            return true;
        }
        if (hit(mx, my, VIEW_X + 82, r1y, 106, 14)) {
            draggingThicknessSlider = true;
            sliderFineAccum = 0.0;
            sliderFineMode = hasControlDown();
            if (!sliderFineMode) {
                applyThicknessFromSliderX(mx);
            }
            return true;
        }
        if (hit(mx, my, VIEW_X + 191, r1y, 15, 14)) {
            thickness = PaintLimits.clampThickness(thickness + stepDelta);
            depthOffset = PaintLimits.quantizeTenth(Math.min(depthOffset, Math.max(0.0f, 16.0f - thickness)));
            return true;
        }
        int r2y = 264;
        float maxAllowedOffset = Math.max(0.0f, 16.0f - thickness);
        if (hit(mx, my, VIEW_X + 64, r2y, 15, 14)) {
            depthOffset = PaintLimits.quantizeTenth(Math.max(PaintLimits.MIN_DEPTH_OFFSET, Math.min(maxAllowedOffset, depthOffset - stepDelta)));
            return true;
        }
        if (hit(mx, my, VIEW_X + 82, r2y, 106, 14)) {
            draggingOffsetSlider = true;
            sliderFineAccum = 0.0;
            sliderFineMode = hasControlDown();
            if (!sliderFineMode) {
                applyOffsetFromSliderX(mx);
            }
            return true;
        }
        if (hit(mx, my, VIEW_X + 191, r2y, 15, 14)) {
            depthOffset = PaintLimits.quantizeTenth(Math.max(PaintLimits.MIN_DEPTH_OFFSET, Math.min(maxAllowedOffset, depthOffset + stepDelta)));
            return true;
        }

        // Right Inspector Source-List Presets (x = RIGHT_X+6, y = 76..230)
        int rx = RIGHT_X + 6;
        int rw = WIN_W - RIGHT_X - 12;
        var client = HexieBridges.Client.freePaintClient();
        List<PaintPresetEntry> presets = client != null
                ? client.savedPresets().stream().filter(PaintPresetEntry::isFlatPanel).toList()
                : List.of();
        boolean hasScroll = presets.size() > PRESET_VISIBLE_ROWS;
        int innerW = hasScroll ? (rw - 10) : (rw - 2);
        int rowH = 25;
        for (int i = 0; i < PRESET_VISIBLE_ROWS; i++) {
            int idx = presetScroll + i;
            if (idx >= presets.size()) break;
            PaintPresetEntry entry = presets.get(idx);
            int y0 = 78 + i * rowH;
            int delX = rx + innerW - 16;
            int expX = rx + innerW - 33;
            if (hit(mx, my, delX, y0 + 5, 14, 14)) {
                HexieBridges.sync().sendFreePaintPresetDelete(entry.id());
                if (entry.id().equals(presetId)) presetId = "";
                return true;
            }
            if (hit(mx, my, expX, y0 + 5, 14, 14)) {
                exportPresetQuick(entry);
                return true;
            }
            if (hit(mx, my, rx + 1, y0, innerW - 36, rowH)) {
                loadPresetIntoCanvas(entry);
                return true;
            }
        }

        if (hit(mx, my, rx + 118, 236, 64, 18)) {
            commitSavePreset();
            return true;
        }
        if (hit(mx, my, rx, 260, rw, 18)) {
            if (sharePopup != null) sharePopup.close();
            String initName = presetNameBox != null ? presetNameBox.getValue().trim() : "";
            sharePopup = new CrhPanelSharePopup(
                    width, height, initName,
                    this::buildPanelDataFromWorkspace,
                    imported -> {
                        sharePopup = null;
                        applyImportedPanelData(imported);
                    },
                    () -> sharePopup = null
            );
            return true;
        }

        // Brushed-Silver Dialog Footer: [Cancel] [Apply]
        int fy = WIN_H - FOOTER_H;
        if (hit(mx, my, WIN_W - 152, fy + 4, 68, 18)) { onClose(); return true; }
        if (hit(mx, my, WIN_W - 78, fy + 4, 70, 18)) { commitApplyAndClose(); return true; }

        return false;
    }

    @Override
    public boolean mouseDragged(double screenMx, double screenMy, int button, double dx, double dy) {
        if (genieEffect.isAnimating()) return true;
        if (sharePopup != null) return true;
        if (cropOverlay != null) return cropOverlay.mouseDragged(screenMx, screenMy, button);
        if (colorPicker != null) return colorPicker.mouseDragged(screenMx, screenMy);
        if (draggingThicknessSlider) {
            if (hasControlDown()) {
                if (!sliderFineMode) { sliderFineMode = true; sliderFineAccum = 0.0; }
                sliderFineAccum += (dx / uiScale);
                int tenths = (int) (sliderFineAccum / SLIDER_FINE_PX_PER_TENTH);
                if (tenths != 0) {
                    thickness = PaintLimits.clampThickness(thickness + tenths * 0.1f);
                    depthOffset = PaintLimits.quantizeTenth(Math.min(depthOffset, Math.max(0.0f, 16.0f - thickness)));
                    sliderFineAccum -= tenths * SLIDER_FINE_PX_PER_TENTH;
                }
            } else {
                sliderFineMode = false;
                sliderFineAccum = 0.0;
                applyThicknessFromSliderX(toLocalX(screenMx));
            }
            return true;
        }
        if (draggingOffsetSlider) {
            if (hasControlDown()) {
                if (!sliderFineMode) { sliderFineMode = true; sliderFineAccum = 0.0; }
                sliderFineAccum += (dx / uiScale);
                int tenths = (int) (sliderFineAccum / SLIDER_FINE_PX_PER_TENTH);
                if (tenths != 0) {
                    float maxOff = Math.max(0.0f, 16.0f - thickness);
                    depthOffset = PaintLimits.quantizeTenth(Mth.clamp(depthOffset + tenths * 0.1f, PaintLimits.MIN_DEPTH_OFFSET, maxOff));
                    sliderFineAccum -= tenths * SLIDER_FINE_PX_PER_TENTH;
                }
            } else {
                sliderFineMode = false;
                sliderFineAccum = 0.0;
                applyOffsetFromSliderX(toLocalX(screenMx));
            }
            return true;
        }
        if (viewportCtrlDragMode != 0) {
            float[] nDir = viewport3D.projectAxisScreenDir(0f, 0f, 1f);
            double proj = (Math.hypot(nDir[0], nDir[1]) > 0.2f)
                    ? ((dx * nDir[0] + dy * nDir[1]) / uiScale)
                    : (dx / uiScale);
            viewportCtrlAccum += proj;
            int tenths = (int) (viewportCtrlAccum / VIEWPORT_FINE_PX_PER_TENTH);
            if (tenths != 0) {
                if (viewportCtrlDragMode == 1) {
                    float maxOff = Math.max(0.0f, 16.0f - thickness);
                    depthOffset = PaintLimits.quantizeTenth(Mth.clamp(depthOffset + tenths * 0.1f, PaintLimits.MIN_DEPTH_OFFSET, maxOff));
                } else {
                    thickness = PaintLimits.clampThickness(thickness + tenths * 0.1f);
                    depthOffset = PaintLimits.quantizeTenth(Math.min(depthOffset, Math.max(0.0f, 16.0f - thickness)));
                }
                viewportCtrlAccum -= tenths * VIEWPORT_FINE_PX_PER_TENTH;
            }
            return true;
        }

        if (!view2DMode) {
            if (orbiting3D) {
                viewport3D.orbit(dx / uiScale, dy / uiScale);
                return true;
            }
            if (panning3D) {
                viewport3D.pan(dx / uiScale, dy / uiScale);
                return true;
            }
            if (paintingStroke && button == 0) {
                var hit = viewport3D.pick(screenMx, screenMy, resolution.size(), thickness, depthOffset);
                if (hit != null) {
                    if (tool == Tool.LINE || tool == Tool.RECT) {
                        if (hit.face() == strokeFace && (hit.px() != shapeHoverX || hit.py() != shapeHoverY)) {
                            shapeHoverX = hit.px();
                            shapeHoverY = hit.py();
                            if (tool == Tool.LINE) applyLinePreview(strokeFace, shapeStartX, shapeStartY, hit.px(), hit.py());
                            else applyRectPreview(strokeFace, shapeStartX, shapeStartY, hit.px(), hit.py());
                        }
                    } else if (hit.face() == strokeFace) {
                        paintInterpolatedStroke(hit.face(), lastPaintX, lastPaintY, hit.px(), hit.py());
                        lastPaintX = hit.px();
                        lastPaintY = hit.py();
                    } else if (prepareFaceForEdit(hit.face())) {
                        pushUndoSnapshot(hit.face());
                        strokeFace = hit.face();
                        lastPaintX = hit.px();
                        lastPaintY = hit.py();
                        applyToolAt(hit.face(), hit.px(), hit.py());
                    }
                }
                return true;
            }
        } else if (paintingStroke && button == 0) {
            int[] p2 = pick2DPixel(toLocalX(screenMx), toLocalY(screenMy));
            if (p2 != null && strokeFace != null) {
                if (tool == Tool.LINE) {
                    if (p2[0] != shapeHoverX || p2[1] != shapeHoverY) {
                        shapeHoverX = p2[0];
                        shapeHoverY = p2[1];
                        applyLinePreview(strokeFace, shapeStartX, shapeStartY, p2[0], p2[1]);
                    }
                } else if (tool == Tool.RECT) {
                    if (p2[0] != shapeHoverX || p2[1] != shapeHoverY) {
                        shapeHoverX = p2[0];
                        shapeHoverY = p2[1];
                        applyRectPreview(strokeFace, shapeStartX, shapeStartY, p2[0], p2[1]);
                    }
                } else {
                    paintInterpolatedStroke(strokeFace, lastPaintX, lastPaintY, p2[0], p2[1]);
                    lastPaintX = p2[0];
                    lastPaintY = p2[1];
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
        draggingThicknessSlider = false;
        draggingOffsetSlider = false;
        sliderFineMode = false;
        sliderFineAccum = 0.0;
        viewportCtrlDragMode = 0;
        viewportCtrlAccum = 0.0;
        strokeFace = null;
        shapeBaseSnapshot = null;
        return super.mouseReleased(toLocalX(screenMx), toLocalY(screenMy), button);
    }

    @Override
    public boolean mouseScrolled(double screenMx, double screenMy, double scrollX, double scrollY) {
        if (genieEffect.isAnimating()) return true;
        if (sharePopup != null) return sharePopup.mouseScrolled(scrollY);
        if (cropOverlay != null) return cropOverlay.mouseScrolled(scrollY);
        if (texturePicker != null) return texturePicker.mouseScrolled(scrollY);

        double mx = toLocalX(screenMx);
        double my = toLocalY(screenMy);
        if (!view2DMode && isInViewportLocal(mx, my)) {
            viewport3D.zoom(scrollY);
            return true;
        }
        int rx = RIGHT_X + 6, ry = 76, rw = WIN_W - RIGHT_X - 12;
        if (hit(mx, my, rx, ry, rw, 154)) {
            var client = HexieBridges.Client.freePaintClient();
            int total = client != null
                    ? (int) client.savedPresets().stream().filter(PaintPresetEntry::isFlatPanel).count()
                    : 0;
            int maxScroll = Math.max(0, total - PRESET_VISIBLE_ROWS);
            presetScroll = Math.clamp(presetScroll + (scrollY < 0 ? 1 : -1), 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mx, my, scrollX, scrollY);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (genieEffect.isAnimating()) return true;
        if (sharePopup != null) return sharePopup.charTyped(codePoint);
        if (texturePicker != null) return texturePicker.charTyped(codePoint);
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
            if (keyCode == 256) { colorPicker.cancelAndClose(); return true; }
            return true;
        }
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

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static boolean hit(double mx, double my, int bx, int by, int bw, int bh) {
        return mx >= bx && mx < bx + bw && my >= by && my < by + bh;
    }
}
