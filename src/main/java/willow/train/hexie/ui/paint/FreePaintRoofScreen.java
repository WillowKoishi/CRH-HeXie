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
import org.lwjgl.opengl.GL11;
import willow.train.hexie.bridge.HexieBridges;
import willow.train.hexie.core.paint.CrhPanelBinaryCodec;
import willow.train.hexie.core.paint.CrhPanelType;
import willow.train.hexie.core.paint.FreePaintRoofConfig;
import willow.train.hexie.core.paint.PaintImageCodec;
import willow.train.hexie.core.paint.PaintLimits;
import willow.train.hexie.core.paint.PaintPresetEntry;
import willow.train.hexie.core.paint.PaintResolution;
import willow.train.hexie.core.paint.RoofDefaultTextures;
import willow.train.hexie.core.paint.RoofPaintSlot;
import willow.train.hexie.ui.screens.itrains.aqua.AquaColorPicker;
import willow.train.hexie.ui.screens.itrains.aqua.AquaEditBox;
import willow.train.hexie.ui.screens.itrains.aqua.AquaTheme;
import willow.train.hexie.ui.screens.itrains.aqua.iTrainsGenieEffect;

/**
 * Mac OS X Aqua (iTrains style) 3D Free Paint Roof (随心涂·车棚) Studio Screen:
 * <ul>
 *   <li>Strict Aqua chrome ({@link AquaTheme}) &amp; font-pack Heiti typography ({@code AquaTheme.drawText*}).</li>
 *   <li>3-zone workflow matching the carriage roof structure: Red Wall Panel (height 0..16), Yellow Eave/Ceiling/
 *       Gutter/AC Deck (plus independent overall vertical offset -8..+8), Blue Curved Crown (previewable AC cutout).</li>
 *   <li>Seamless 3D direct painting AND stitched 2D unfolded editing across the auto-split 32x32/16x16 SIDE+MID slots.</li>
 *   <li>Full Creative Mode preset management, texture extraction, 3x3 image import crop, and {@code .crhpanel} sharing.</li>
 * </ul>
 */
public final class FreePaintRoofScreen extends Screen {
    private enum Tool {
        BRUSH, ERASER, FILL, LINE, RECT, EYEDROPPER
    }

    /** Logical editable surfaces in the UI; paired wide surfaces auto-stitch SIDE + MID slots seamlessly. */
    private enum SurfaceGroup {
        WALL_OUTER(RoofPaintSlot.Zone.WALL, RoofPaintSlot.WALL_OUTER, null, "gui.hexie.free_paint_roof.surf.wall_outer"),
        WALL_INNER(RoofPaintSlot.Zone.WALL, RoofPaintSlot.WALL_INNER, null, "gui.hexie.free_paint_roof.surf.wall_inner"),
        EAVE_OUTER(RoofPaintSlot.Zone.EAVE, RoofPaintSlot.EAVE_OUTER, null, "gui.hexie.free_paint_roof.surf.eave_outer"),
        CEILING(RoofPaintSlot.Zone.EAVE, RoofPaintSlot.CEILING_SIDE, RoofPaintSlot.CEILING_MID, "gui.hexie.free_paint_roof.surf.ceiling"),
        AC_DECK(RoofPaintSlot.Zone.EAVE, RoofPaintSlot.AC_DECK_SIDE, RoofPaintSlot.AC_DECK_MID, "gui.hexie.free_paint_roof.surf.ac_deck"),
        CROWN(RoofPaintSlot.Zone.CROWN, RoofPaintSlot.CROWN_SIDE, RoofPaintSlot.CROWN_MID, "gui.hexie.free_paint_roof.surf.crown");

        final RoofPaintSlot.Zone zone;
        final RoofPaintSlot primary;
        final RoofPaintSlot secondary;
        final String langKey;

        SurfaceGroup(RoofPaintSlot.Zone zone, RoofPaintSlot primary, RoofPaintSlot secondary, String langKey) {
            this.zone = zone;
            this.primary = primary;
            this.secondary = secondary;
            this.langKey = langKey;
        }

        static SurfaceGroup ofSlot(RoofPaintSlot slot) {
            for (SurfaceGroup g : values()) {
                if (g.primary == slot || g.secondary == slot) return g;
            }
            return CROWN;
        }
    }

    private record UndoEntry(Map<RoofPaintSlot, int[]> snapshot) {}

    private static final int WIN_W = 524;
    private static final int WIN_H = 316;
    private static final int SIDEBAR_W = 104;
    private static final int HEADER_H = 24;
    private static final int FOOTER_H = 26;

    private static final int VIEW_X = 110;
    private static final int VIEW_Y = 66;
    private static final int VIEW_W = 246;
    private static final int VIEW_H = 166;

    private static final int RIGHT_X = 362;
    private static final int RIGHT_W = 154;
    private static final int MAX_UNDO = 36;
    private static final int PRESET_VISIBLE_ROWS = 6;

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

    private final FreePaintRoofConfig initialConfig;
    private final String titleSuffix;
    private final Consumer<FreePaintRoofConfig> onApply;

    private final iTrainsGenieEffect genieEffect = new iTrainsGenieEffect();
    private final FreePaintRoof3DViewport viewport3D = new FreePaintRoof3DViewport();
    private final FreePaintEntranceAnimator entranceAnimator = new FreePaintEntranceAnimator();
    private final FreePaintEntranceAnimator.WorldAnchor worldAnchor;
    private boolean entranceStarted = false;
    private boolean genieOpenTriggered = false;

    private int screenWinX, screenWinY;
    private int scaledWinW = WIN_W, scaledWinH = WIN_H;
    private float uiScale = 1.0f;

    private PaintResolution resolution;
    private float wallHeight;
    private float verticalOffset;
    private boolean gutterEnabled;
    private int gutterColorRgb;
    private int edgeColorRgb;
    private String presetId;

    private final Map<RoofPaintSlot, int[]> slotPixels = new EnumMap<>(RoofPaintSlot.class);
    private final Set<RoofPaintSlot> customizedSlots = EnumSet.noneOf(RoofPaintSlot.class);

    private SurfaceGroup activeSurface = SurfaceGroup.CROWN;
    private boolean view2DMode = false;
    private boolean previewAcCutout = false;
    private boolean showGrid = true;

    private Tool tool = Tool.BRUSH;
    private int currentColorRgb = 0x7B808A;

    private final Deque<UndoEntry> undoStack = new ArrayDeque<>();
    private final Deque<UndoEntry> redoStack = new ArrayDeque<>();

    private boolean paintingStroke = false;
    private boolean orbiting3D = false;
    private boolean panning3D = false;
    private boolean draggingWallHeightSlider = false;
    private boolean draggingVOffsetSlider = false;
    private boolean sliderFineMode = false;
    private double sliderFineAccum = 0.0;
    private int viewportCtrlDragMode = 0; // 0=none, 1=Ctrl+Left verticalOffset, 2=Ctrl+Right wallHeight
    private double viewportCtrlAccum = 0.0;
    private static final double SLIDER_FINE_PX_PER_TENTH = 4.0;
    private static final double VIEWPORT_FINE_PX_PER_TENTH = 3.0;
    private RoofPaintSlot strokeSlot = null;
    private int lastPaintX = -1, lastPaintY = -1;
    private int shapeStartX = -1, shapeStartY = -1;
    private int shapeHoverX = -1, shapeHoverY = -1;
    private int[] shapeBasePrimary = null;
    private int[] shapeBaseSecondary = null;
    private FreePaintRoof3DViewport.PickHit lastHoverHit = null;

    private int presetScroll = 0;
    private String statusMsg = "";
    private long statusUntilMs = 0L;

    private AquaEditBox presetNameBox;
    private AquaColorPicker colorPicker;
    private CarriageTexturePickerPopup texturePicker;
    private ImageImportCropOverlay cropOverlay;
    private CrhRoofSharePopup sharePopup;

    public FreePaintRoofScreen(FreePaintRoofConfig initialConfig, String titleSuffix,
                               Consumer<FreePaintRoofConfig> onApply) {
        this(initialConfig, titleSuffix, FreePaintEntranceAnimator.WorldAnchor.NONE, false, onApply);
    }

    FreePaintRoofScreen(FreePaintRoofConfig initialConfig, String titleSuffix,
                        FreePaintEntranceAnimator.WorldAnchor worldAnchor,
                        boolean initialAcCutout,
                        Consumer<FreePaintRoofConfig> onApply) {
        super(Component.translatable("gui.hexie.free_paint_roof.title"));
        this.initialConfig = initialConfig != null ? initialConfig : FreePaintRoofConfig.DEFAULT;
        this.titleSuffix = titleSuffix != null ? titleSuffix : "";
        this.worldAnchor = worldAnchor != null ? worldAnchor : FreePaintEntranceAnimator.WorldAnchor.NONE;
        this.previewAcCutout = initialAcCutout;
        this.onApply = onApply;
        loadConfigIntoWorkspace(this.initialConfig, false);
    }

    private void loadConfigIntoWorkspace(FreePaintRoofConfig cfg, boolean updateNameBox) {
        this.resolution = cfg.resolution();
        this.wallHeight = cfg.wallHeight();
        this.verticalOffset = cfg.verticalOffset();
        this.gutterEnabled = cfg.gutterEnabled();
        this.gutterColorRgb = cfg.gutterColorRgb();
        this.edgeColorRgb = cfg.edgeColorRgb();
        this.presetId = cfg.presetId();
        if (updateNameBox && presetNameBox != null) {
            presetNameBox.setValue(cfg.presetName());
        }

        int sz = this.resolution.size();
        customizedSlots.clear();
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            String h = cfg.hash(slot);
            if (!h.isEmpty()) {
                slotPixels.put(slot, loadPixelsOrDefault(h, sz, slot));
                customizedSlots.add(slot);
            } else {
                slotPixels.put(slot, RoofDefaultTextures.generateDefaultPixels(slot, sz));
            }
        }
        undoStack.clear();
        redoStack.clear();
        viewport3D.markAllDirty();
    }

    private static int[] loadPixelsOrDefault(String hash, int targetSize, RoofPaintSlot slot) {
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
        return RoofDefaultTextures.generateDefaultPixels(slot, targetSize);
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

    private FreePaintRoofConfig livePreviewConfig() {
        return new FreePaintRoofConfig(
                Map.of(), resolution, wallHeight, verticalOffset,
                gutterEnabled, gutterColorRgb, edgeColorRgb,
                presetId, presetNameBox != null ? presetNameBox.getValue() : initialConfig.presetName()
        );
    }

    private double toLocalX(double screenX) {
        return (screenX - screenWinX) / uiScale;
    }

    private double toLocalY(double screenY) {
        return (screenY - screenWinY) / uiScale;
    }

    private boolean hasModalPopup() {
        return colorPicker != null || texturePicker != null || cropOverlay != null || sharePopup != null;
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

        presetNameBox = new AquaEditBox(font, RIGHT_X + 4, 239, 96, 18,
                Component.translatable("gui.hexie.free_paint.preset_name"));
        presetNameBox.setMaxLength(PaintLimits.MAX_PRESET_NAME_LENGTH);
        presetNameBox.setValue(presetName);
        presetNameBox.setHint(Component.translatable("gui.hexie.free_paint.preset_name_hint"));
        addWidget(presetNameBox);

        if (!entranceStarted) {
            entranceStarted = true;
            if (!view2DMode) {
                // Start the 3D fly-in first; the Aqua Genie window pops open as the roof finishes arriving (~72%).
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
        closePopups();
        entranceAnimator.finishImmediately();
        if (genieEffect.isClosing()) {
            finishClosingNow();
            return;
        }
        paintingStroke = false;
        orbiting3D = false;
        panning3D = false;
        setDragging(false);
        clearFocus();
        if (!genieOpenTriggered) {
            // Closed before the Genie window even appeared: exit immediately without empty close animation.
            finishClosingNow();
            return;
        }
        genieEffect.startClose();
    }

    private void closePopups() {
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

    private void pushUndoSnapshot() {
        if (undoStack.size() >= MAX_UNDO) undoStack.removeLast();
        EnumMap<RoofPaintSlot, int[]> snap = new EnumMap<>(RoofPaintSlot.class);
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            snap.put(slot, slotPixels.get(slot).clone());
        }
        undoStack.push(new UndoEntry(snap));
        redoStack.clear();
    }

    private void undo() {
        if (undoStack.isEmpty()) return;
        EnumMap<RoofPaintSlot, int[]> cur = new EnumMap<>(RoofPaintSlot.class);
        for (RoofPaintSlot slot : RoofPaintSlot.values()) cur.put(slot, slotPixels.get(slot).clone());
        redoStack.push(new UndoEntry(cur));
        UndoEntry prev = undoStack.pop();
        for (var e : prev.snapshot().entrySet()) {
            slotPixels.put(e.getKey(), e.getValue().clone());
            customizedSlots.add(e.getKey());
        }
        viewport3D.markAllDirty();
    }

    private void redo() {
        if (redoStack.isEmpty()) return;
        EnumMap<RoofPaintSlot, int[]> cur = new EnumMap<>(RoofPaintSlot.class);
        for (RoofPaintSlot slot : RoofPaintSlot.values()) cur.put(slot, slotPixels.get(slot).clone());
        undoStack.push(new UndoEntry(cur));
        UndoEntry next = redoStack.pop();
        for (var e : next.snapshot().entrySet()) {
            slotPixels.put(e.getKey(), e.getValue().clone());
            customizedSlots.add(e.getKey());
        }
        viewport3D.markAllDirty();
    }

    private void switchResolution(PaintResolution nextRes) {
        if (nextRes == resolution) return;
        int oldSz = resolution.size();
        int newSz = nextRes.size();
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            slotPixels.put(slot, resampleArgb(slotPixels.get(slot), oldSz, newSz));
        }
        resolution = nextRes;
        undoStack.clear();
        redoStack.clear();
        viewport3D.markAllDirty();
    }

    private void selectSurface(SurfaceGroup group) {
        activeSurface = group;
        if (group == SurfaceGroup.AC_DECK && !previewAcCutout) {
            previewAcCutout = true;
        } else if (group == SurfaceGroup.CROWN && previewAcCutout) {
            previewAcCutout = false;
        }
        switch (group) {
            case WALL_OUTER -> viewport3D.snapToWallOuter();
            case WALL_INNER -> viewport3D.snapToWallInner();
            case EAVE_OUTER -> viewport3D.snapToEaveOuter();
            case CEILING -> viewport3D.snapToCeilingInner();
            case AC_DECK -> viewport3D.snapToAcDeck();
            case CROWN -> viewport3D.snapToCrown();
        }
    }

    // ---- Stitched 2D surface coordinate helpers (auto-splits SIDE + MID transparently) ----

    private int stitchedHeight(SurfaceGroup group) {
        int sz = resolution.size();
        int h1 = group.primary.effectiveHeight(sz, wallHeight);
        int h2 = group.secondary != null ? group.secondary.effectiveHeight(sz, wallHeight) : 0;
        return Math.max(1, h1 + h2);
    }

    private int primaryEffectiveH(SurfaceGroup group) {
        return group.primary.effectiveHeight(resolution.size(), wallHeight);
    }

    private int getStitchedPixel(SurfaceGroup group, int sx, int sy) {
        int sz = resolution.size();
        int h1 = primaryEffectiveH(group);
        int x = Mth.clamp(sx, 0, sz - 1);
        if (sy < h1 || group.secondary == null) {
            int y = Mth.clamp(sy, 0, sz - 1);
            return slotPixels.get(group.primary)[y * sz + x];
        }
        int y2 = Mth.clamp(sy - h1, 0, sz - 1);
        return slotPixels.get(group.secondary)[y2 * sz + x];
    }

    private void setStitchedPixel(SurfaceGroup group, int sx, int sy, int argb) {
        int sz = resolution.size();
        if (sx < 0 || sx >= sz) return;
        int h1 = primaryEffectiveH(group);
        if (sy >= 0 && sy < h1) {
            slotPixels.get(group.primary)[sy * sz + sx] = argb;
            customizedSlots.add(group.primary);
            viewport3D.markSlotDirty(group.primary);
        } else if (group.secondary != null) {
            int y2 = sy - h1;
            int h2 = group.secondary.effectiveHeight(sz, wallHeight);
            if (y2 >= 0 && y2 < h2) {
                slotPixels.get(group.secondary)[y2 * sz + sx] = argb;
                customizedSlots.add(group.secondary);
                viewport3D.markSlotDirty(group.secondary);
            }
        }
    }

    private void applyStitchedToolAt(SurfaceGroup group, int sx, int sy, boolean beginStroke) {
        int sz = resolution.size();
        int totalH = stitchedHeight(group);
        if (sx < 0 || sx >= sz || sy < 0 || sy >= totalH) return;

        if (tool == Tool.EYEDROPPER) {
            int c = getStitchedPixel(group, sx, sy);
            if (((c >>> 24) & 0xFF) > 0) currentColorRgb = c & 0xFFFFFF;
            return;
        }
        if (beginStroke) pushUndoSnapshot();

        int paintArgb = tool == Tool.ERASER ? 0x00000000 : (0xFF000000 | (currentColorRgb & 0xFFFFFF));
        if (tool == Tool.FILL) {
            floodFillStitched(group, sx, sy, paintArgb);
            return;
        }
        if (tool == Tool.LINE || tool == Tool.RECT) {
            if (beginStroke) {
                shapeStartX = sx;
                shapeStartY = sy;
                shapeBasePrimary = slotPixels.get(group.primary).clone();
                shapeBaseSecondary = group.secondary != null ? slotPixels.get(group.secondary).clone() : null;
            }
            shapeHoverX = sx;
            shapeHoverY = sy;
            restoreShapeBase(group);
            if (tool == Tool.LINE) drawLineStitched(group, shapeStartX, shapeStartY, sx, sy, paintArgb);
            else drawRectStitched(group, shapeStartX, shapeStartY, sx, sy, paintArgb);
            return;
        }

        if (!beginStroke && lastPaintX >= 0 && lastPaintY >= 0) {
            drawLineStitched(group, lastPaintX, lastPaintY, sx, sy, paintArgb);
        } else {
            setStitchedPixel(group, sx, sy, paintArgb);
        }
        lastPaintX = sx;
        lastPaintY = sy;
    }

    private void restoreShapeBase(SurfaceGroup group) {
        if (shapeBasePrimary != null) {
            System.arraycopy(shapeBasePrimary, 0, slotPixels.get(group.primary), 0, shapeBasePrimary.length);
            viewport3D.markSlotDirty(group.primary);
        }
        if (group.secondary != null && shapeBaseSecondary != null) {
            System.arraycopy(shapeBaseSecondary, 0, slotPixels.get(group.secondary), 0, shapeBaseSecondary.length);
            viewport3D.markSlotDirty(group.secondary);
        }
    }

    private void drawLineStitched(SurfaceGroup group, int x0, int y0, int x1, int y1, int argb) {
        int dx = Math.abs(x1 - x0), dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1;
        int err = dx - dy;
        while (true) {
            setStitchedPixel(group, x0, y0, argb);
            if (x0 == x1 && y0 == y1) break;
            int e2 = err * 2;
            if (e2 > -dy) { err -= dy; x0 += sx; }
            if (e2 < dx) { err += dx; y0 += sy; }
        }
    }

    private void drawRectStitched(SurfaceGroup group, int x0, int y0, int x1, int y1, int argb) {
        int minX = Math.min(x0, x1), maxX = Math.max(x0, x1);
        int minY = Math.min(y0, y1), maxY = Math.max(y0, y1);
        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                setStitchedPixel(group, x, y, argb);
            }
        }
    }

    private void floodFillStitched(SurfaceGroup group, int startX, int startY, int replacement) {
        int sz = resolution.size();
        int totalH = stitchedHeight(group);
        int target = getStitchedPixel(group, startX, startY);
        if (target == replacement) return;
        boolean[][] visited = new boolean[totalH][sz];
        Deque<int[]> q = new ArrayDeque<>();
        q.add(new int[]{startX, startY});
        visited[startY][startX] = true;
        while (!q.isEmpty()) {
            int[] p = q.poll();
            int x = p[0], y = p[1];
            setStitchedPixel(group, x, y, replacement);
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int[] d : dirs) {
                int nx = x + d[0], ny = y + d[1];
                if (nx >= 0 && nx < sz && ny >= 0 && ny < totalH && !visited[ny][nx]
                        && getStitchedPixel(group, nx, ny) == target) {
                    visited[ny][nx] = true;
                    q.add(new int[]{nx, ny});
                }
            }
        }
    }

    /** Maps a 3D viewport hit (slot + local px/py) into its owning SurfaceGroup's stitched coordinates! */
    private void apply3DHit(FreePaintRoof3DViewport.PickHit hit, boolean beginStroke) {
        SurfaceGroup group = SurfaceGroup.ofSlot(hit.slot());
        activeSurface = group;
        int sy = hit.slot() == group.secondary ? (primaryEffectiveH(group) + hit.py()) : hit.py();
        if (!beginStroke && strokeSlot != null && SurfaceGroup.ofSlot(strokeSlot) != group) {
            lastPaintX = -1;
            lastPaintY = -1;
        }
        strokeSlot = hit.slot();
        applyStitchedToolAt(group, hit.px(), sy, beginStroke);
    }

    // ---- Encoding & persistence ----

    private record EncodedBundle(FreePaintRoofConfig config, Map<String, byte[]> newBlobsForServer) {}

    private EncodedBundle buildEncodedConfig() {
        var client = HexieBridges.Client.freePaintClient();
        int sz = resolution.size();
        EnumMap<RoofPaintSlot, String> hashes = new EnumMap<>(RoofPaintSlot.class);
        Map<String, byte[]> newBlobs = new LinkedHashMap<>();

        try {
            for (RoofPaintSlot slot : RoofPaintSlot.values()) {
                if (!customizedSlots.contains(slot)) continue;
                int[] px = slotPixels.get(slot);
                byte[] png = PaintImageCodec.encodeArgbToPng(sz, px);
                String hash = PaintLimits.sha256Hex(png);
                hashes.put(slot, hash);
                if (client != null) {
                    client.putLocalBlob(hash, png);
                    if (!client.serverKnowsHash(hash)) {
                        newBlobs.put(hash, png);
                    }
                } else {
                    newBlobs.put(hash, png);
                }
            }
        } catch (Exception e) {
            setStatus(tr("gui.hexie.free_paint.encode_failed", e.getMessage()));
            return null;
        }

        String pName = presetNameBox != null ? presetNameBox.getValue().trim() : "";
        FreePaintRoofConfig cfg = new FreePaintRoofConfig(
                hashes, resolution, wallHeight, verticalOffset,
                gutterEnabled, gutterColorRgb, edgeColorRgb,
                presetId, pName
        );
        return new EncodedBundle(cfg, newBlobs);
    }

    private void commitApply() {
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
            name = tr("gui.hexie.free_paint_roof.default_preset_name");
            if (presetNameBox != null) presetNameBox.setValue(name);
        }
        String newId = (presetId == null || presetId.isEmpty()) ? UUID.randomUUID().toString() : presetId;
        presetId = newId;
        FreePaintRoofConfig withPreset = bundle.config.withPreset(newId, name);
        HexieBridges.sync().sendFreePaintRoofPresetSave(newId, name, withPreset, bundle.newBlobsForServer);
        var client = HexieBridges.Client.freePaintClient();
        if (client != null) client.setActiveRoofStampConfig(withPreset);
        setStatus(tr("gui.hexie.free_paint.preset_saved", name));
    }

    private CrhPanelBinaryCodec.RoofData buildShareRoofData(String preferredName) {
        EnumMap<RoofPaintSlot, int[]> copy = new EnumMap<>(RoofPaintSlot.class);
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            copy.put(slot, slotPixels.get(slot).clone());
        }
        String name = preferredName != null && !preferredName.isBlank()
                ? preferredName.trim()
                : (presetNameBox != null ? presetNameBox.getValue().trim() : "");
        return new CrhPanelBinaryCodec.RoofData(
                CrhPanelType.ROOF_PANEL, resolution, wallHeight, verticalOffset,
                gutterEnabled, gutterColorRgb, edgeColorRgb, copy,
                name, CrhPanelStorage.currentAuthorName(), System.currentTimeMillis(), "1.21.1"
        );
    }

    private void loadImportedRoofData(CrhPanelBinaryCodec.RoofData roof) {
        this.resolution = roof.resolution();
        this.wallHeight = roof.wallHeight();
        this.verticalOffset = roof.verticalOffset();
        this.gutterEnabled = roof.gutterEnabled();
        this.gutterColorRgb = roof.gutterColorRgb();
        this.edgeColorRgb = roof.edgeColorRgb();
        if (presetNameBox != null && !roof.name().isEmpty()) {
            presetNameBox.setValue(roof.name());
        }
        int sz = resolution.size();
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
        viewport3D.markAllDirty();
        setStatus(tr("gui.hexie.free_paint_roof.imported"));
    }

    private List<PaintPresetEntry> roofPresets() {
        var client = HexieBridges.Client.freePaintClient();
        if (client == null) return List.of();
        return client.savedPresets().stream().filter(PaintPresetEntry::isRoof).toList();
    }

    // ---- Rendering (Strict Mac OS X Aqua + Font-Pack Heiti Typography) ----

    @Override
    public void renderBackground(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        // Rendered inside render() to preserve iTrains Aqua Genie animation cleanly.
    }

    @Override
    public void render(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
        // Sample entrance progress ONCE for this frame so viewport hiding and flying overlay never disagree.
        float entranceT = entranceAnimator.updateFrame();
        boolean entranceActiveThisFrame = entranceAnimator.isActive();
        FreePaintRoofConfig liveCfg = livePreviewConfig();

        // Phase 1: Wait until the 3D roof is nearly done flying in (~72%) before launching the Aqua Genie window!
        if (!genieOpenTriggered) {
            viewport3D.prepareTargetForEntrance(screenWinX, screenWinY, uiScale,
                    VIEW_X, VIEW_Y, VIEW_W, VIEW_H, liveCfg, slot -> slotPixels.get(slot));
            if (!entranceActiveThisFrame || entranceT >= 0.72f) {
                genieOpenTriggered = true;
                genieEffect.startOpen();
            } else {
                entranceAnimator.renderRoofOverlay(gui, width, height, viewport3D, liveCfg, previewAcCutout, entranceT);
                return;
            }
        }

        if (genieEffect.isAnimating()) {
            boolean wasClosing = genieEffect.isClosing();
            // Capture Genie FBO with roof body hidden when opening; live 3D overlay floats smoothly on top.
            boolean still = genieEffect.renderFrame(
                    gui, width, height, screenWinX, screenWinY, scaledWinW, scaledWinH,
                    InteractionHand.MAIN_HAND,
                    () -> renderScaledWindow(gui, -1000, -1000, partialTick, !wasClosing));
            if (still) {
                if (!wasClosing && !view2DMode) {
                    if (entranceActiveThisFrame) {
                        entranceAnimator.renderRoofOverlay(gui, width, height, viewport3D, liveCfg, previewAcCutout, entranceT);
                    } else {
                        entranceAnimator.renderRoofLandedOverlay(gui, viewport3D, liveCfg, previewAcCutout);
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
            entranceAnimator.renderRoofOverlay(gui, width, height, viewport3D, liveCfg, previewAcCutout, entranceT);
        }

        // Modal popup overlay with strict MC 1.21.1 depth isolation (gui.flush + depth clear + z=+600)
        if (hasModalPopup()) {
            gui.flush();
            RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            gui.pose().pushPose();
            gui.pose().translate(0.0f, 0.0f, 600.0f);
            gui.fill(0, 0, width, height, 0x66000000);
            if (colorPicker != null) {
                colorPicker.render(gui, font, mouseX, mouseY);
            } else if (texturePicker != null) {
                texturePicker.render(gui, font, mouseX, mouseY);
            } else if (cropOverlay != null) {
                cropOverlay.render(gui, font, mouseX, mouseY);
            } else if (sharePopup != null) {
                sharePopup.render(gui, font, mouseX, mouseY);
            }
            gui.pose().popPose();
        }
    }

    private void renderScaledWindow(GuiGraphics gui, int mouseX, int mouseY, float partialTick,
                                    boolean hideViewportBody) {
        int lmx = hasModalPopup() ? -1000 : (int) Math.round(toLocalX(mouseX));
        int lmy = hasModalPopup() ? -1000 : (int) Math.round(toLocalY(mouseY));

        gui.pose().pushPose();
        gui.pose().translate(screenWinX, screenWinY, 0.0f);
        gui.pose().scale(uiScale, uiScale, 1.0f);

        // Main Mac OS X Aqua brushed-silver + pinstripe + Finder blue-gray sidebar chrome
        AquaTheme.drawWindowFrame(gui, 0, 0, WIN_W, WIN_H, HEADER_H, HEADER_H, SIDEBAR_W, FOOTER_H, false);

        renderTitlebar(gui, lmx, lmy, hideViewportBody);
        renderLeftSidebar(gui, lmx, lmy);
        renderCenterStage(gui, lmx, lmy, mouseX, mouseY, hideViewportBody);
        renderGeometryBar(gui, lmx, lmy);
        renderRightSidebar(gui, lmx, lmy, partialTick);
        renderFooter(gui, lmx, lmy);

        gui.pose().popPose();
    }

    private void renderTitlebar(GuiGraphics gui, int lmx, int lmy, boolean hideViewportBody) {
        boolean closeHov = inRect(lmx, lmy, 8, 8, 8, 8);
        AquaTheme.drawCloseOrb(gui, 8, 8, closeHov);

        String title = tr("gui.hexie.free_paint_roof.title")
                + (titleSuffix.isEmpty() ? "" : " · " + titleSuffix);
        AquaTheme.drawText(gui, font, title, 22, 8, AquaTheme.TEXT_PRIMARY);

        // Classic iTunes celadon LCD status capsule
        int lcdX = 148, lcdY = 3, lcdW = 198, lcdH = 18;
        AquaTheme.drawItunesLcd(gui, lcdX, lcdY, lcdW, lcdH);
        String acState = previewAcCutout
                ? tr("gui.hexie.free_paint_roof.ac_open")
                : tr("gui.hexie.free_paint_roof.ac_closed");
        String lcdText = hideViewportBody
                ? tr(entranceAnimator.currentStyle().langKey)
                : resolution.size() + "px · "
                        + tr("gui.hexie.free_paint_roof.lcd_spec", PaintLimits.formatTenth(wallHeight), formatSigned(verticalOffset), acState);
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, lcdText, lcdW - 10),
                lcdX + lcdW / 2, lcdY + 5, AquaTheme.TEXT_LCD_TITLE);

        // Right-side titlebar pills: [3D/2D] [切顶预览] [光影] [复位]
        drawPill(gui, 352, 4, 36, 16, view2DMode ? "2D" : "3D",
                inRect(lmx, lmy, 352, 4, 36, 16), view2DMode);
        drawPill(gui, 391, 4, 52, 16, tr("gui.hexie.free_paint_roof.preview_ac"),
                inRect(lmx, lmy, 391, 4, 52, 16), previewAcCutout);
        drawPill(gui, 446, 4, 36, 16,
                viewport3D.isShadingEnabled() ? tr("gui.hexie.free_paint.lit") : tr("gui.hexie.free_paint.unlit"),
                inRect(lmx, lmy, 446, 4, 36, 16), viewport3D.isShadingEnabled());
        drawPill(gui, 485, 4, 32, 16, tr("gui.hexie.free_paint.cam_reset"),
                inRect(lmx, lmy, 485, 4, 32, 16), false);
    }

    private void renderLeftSidebar(GuiGraphics gui, int lmx, int lmy) {
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.tools"), 8, 30, AquaTheme.TEXT_HEADER_NAVY);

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
            int bx = 6 + col * 47;
            int by = 42 + row * 18;
            drawPill(gui, bx, by, 45, 16, toolLabels[i], inRect(lmx, lmy, bx, by, 45, 16), tool == tools[i]);
        }

        // Undo / Redo / Grid
        drawPill(gui, 6, 99, 30, 15, "↩", inRect(lmx, lmy, 6, 99, 30, 15), false);
        drawPill(gui, 38, 99, 30, 15, "↪", inRect(lmx, lmy, 38, 99, 30, 15), false);
        drawPill(gui, 70, 99, 28, 15, tr("gui.hexie.free_paint.grid"), inRect(lmx, lmy, 70, 99, 28, 15), showGrid);

        // Resolution toggle (16x16 / 32x32)
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.resolution"), 8, 120, AquaTheme.TEXT_HEADER_NAVY);
        drawPill(gui, 6, 131, 45, 15, "16×16", inRect(lmx, lmy, 6, 131, 45, 15), resolution == PaintResolution.RES_16);
        drawPill(gui, 53, 131, 45, 15, "32×32", inRect(lmx, lmy, 53, 131, 45, 15), resolution == PaintResolution.RES_32);

        // Active color + railway swatches
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint.color"), 8, 152, AquaTheme.TEXT_HEADER_NAVY);
        AquaTheme.drawClickableSwatch(gui, 6, 163, 28, 16, currentColorRgb, inRect(lmx, lmy, 6, 163, 28, 16));
        String hex = String.format("#%06X", currentColorRgb);
        AquaTheme.drawText(gui, font, hex, 38, 167, AquaTheme.TEXT_SECONDARY);

        for (int i = 0; i < RAILWAY_SWATCHES.length; i++) {
            int col = i % 6;
            int row = i / 6;
            int sx = 6 + col * 15;
            int sy = 183 + row * 14;
            int sw = RAILWAY_SWATCHES[i];
            AquaTheme.drawClickableSwatch(gui, sx, sy, 13, 12, sw, inRect(lmx, lmy, sx, sy, 13, 12));
            if (sw == currentColorRgb) {
                gui.renderOutline(sx - 1, sy - 1, 15, 14, AquaTheme.AQUA_BLUE);
            }
        }

        // Quick import / extract / reset buttons
        drawPill(gui, 6, 217, 92, 16, tr("gui.hexie.free_paint.extract_btn"),
                inRect(lmx, lmy, 6, 217, 92, 16), false);
        drawPill(gui, 6, 236, 92, 16, tr("gui.hexie.free_paint.import_btn"),
                inRect(lmx, lmy, 6, 236, 92, 16), false);
        drawPill(gui, 6, 255, 92, 16, tr("gui.hexie.free_paint_roof.reset_25g"),
                inRect(lmx, lmy, 6, 255, 92, 16), false);
    }

    private void renderCenterStage(GuiGraphics gui, int lmx, int lmy, int rawMouseX, int rawMouseY,
                                   boolean hideViewportBody) {
        // Row 1 (y=28): 3-Zone selector bar with color-coded dots (Red=Wall, Yellow=Eave, Blue=Crown)
        drawZoneTab(gui, 110, 28, 80, 16, 0xFFE04842, tr("gui.hexie.free_paint_roof.zone.wall"),
                inRect(lmx, lmy, 110, 28, 80, 16), activeSurface.zone == RoofPaintSlot.Zone.WALL);
        drawZoneTab(gui, 193, 28, 86, 16, 0xFFE5A424, tr("gui.hexie.free_paint_roof.zone.eave"),
                inRect(lmx, lmy, 193, 28, 86, 16), activeSurface.zone == RoofPaintSlot.Zone.EAVE);
        drawZoneTab(gui, 282, 28, 74, 16, 0xFF2882EC, tr("gui.hexie.free_paint_roof.zone.crown"),
                inRect(lmx, lmy, 282, 28, 74, 16), activeSurface.zone == RoofPaintSlot.Zone.CROWN);

        // Row 2 (y=47): Sub-surface pills for the active zone
        if (activeSurface.zone == RoofPaintSlot.Zone.WALL) {
            drawPill(gui, 110, 47, 74, 15, tr(SurfaceGroup.WALL_OUTER.langKey),
                    inRect(lmx, lmy, 110, 47, 74, 15), activeSurface == SurfaceGroup.WALL_OUTER);
            drawPill(gui, 187, 47, 74, 15, tr(SurfaceGroup.WALL_INNER.langKey),
                    inRect(lmx, lmy, 187, 47, 74, 15), activeSurface == SurfaceGroup.WALL_INNER);
        } else if (activeSurface.zone == RoofPaintSlot.Zone.EAVE) {
            drawPill(gui, 110, 47, 78, 15, tr(SurfaceGroup.EAVE_OUTER.langKey),
                    inRect(lmx, lmy, 110, 47, 78, 15), activeSurface == SurfaceGroup.EAVE_OUTER);
            drawPill(gui, 191, 47, 82, 15, tr(SurfaceGroup.CEILING.langKey),
                    inRect(lmx, lmy, 191, 47, 82, 15), activeSurface == SurfaceGroup.CEILING);
            drawPill(gui, 276, 47, 80, 15, tr(SurfaceGroup.AC_DECK.langKey),
                    inRect(lmx, lmy, 276, 47, 80, 15), activeSurface == SurfaceGroup.AC_DECK);
        } else {
            drawPill(gui, 110, 47, 118, 15, tr(SurfaceGroup.CROWN.langKey),
                    inRect(lmx, lmy, 110, 47, 118, 15), activeSurface == SurfaceGroup.CROWN);
            AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.crown_split_hint"),
                    234, 51, AquaTheme.TEXT_SECONDARY);
        }

        // Main viewport frame
        gui.renderOutline(VIEW_X - 1, VIEW_Y - 1, VIEW_W + 2, VIEW_H + 2, AquaTheme.BORDER_OUTER);

        if (view2DMode) {
            render2DStitchedCanvas(gui, lmx, lmy);
        } else {
            FreePaintRoofConfig liveCfg = livePreviewConfig();
            lastHoverHit = (hasModalPopup() || hideViewportBody)
                    ? null : viewport3D.pick(rawMouseX, rawMouseY, liveCfg, previewAcCutout);
            viewport3D.render(gui, VIEW_X, VIEW_Y, VIEW_W, VIEW_H,
                    liveCfg, previewAcCutout, showGrid, activeSurface.zone, lastHoverHit,
                    hideViewportBody, slot -> slotPixels.get(slot));
            if (!hideViewportBody && (viewportCtrlDragMode != 0
                    || ((draggingWallHeightSlider || draggingVOffsetSlider) && hasControlDown()))) {
                boolean isPos = viewportCtrlDragMode == 1 || (viewportCtrlDragMode == 0 && draggingVOffsetSlider);
                String ctrlHud = isPos
                        ? tr("gui.hexie.free_paint_roof.ctrl_offset_hud", formatSigned(verticalOffset))
                        : tr("gui.hexie.free_paint_roof.ctrl_wall_hud", PaintLimits.formatTenth(wallHeight));
                gui.fill(VIEW_X + 3, VIEW_Y + 3, VIEW_X + VIEW_W - 3, VIEW_Y + 15, 0xCC164A8A);
                gui.renderOutline(VIEW_X + 3, VIEW_Y + 3, VIEW_W - 6, 12, 0xFF6AB3FF);
                AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, ctrlHud, VIEW_W - 12),
                        VIEW_X + VIEW_W / 2, VIEW_Y + 5, 0xFFFFFFFF);
            }
            if (hideViewportBody) {
                String hud = tr(entranceAnimator.currentStyle().langKey);
                gui.fill(VIEW_X + 3, VIEW_Y + VIEW_H - 13, VIEW_X + VIEW_W - 3, VIEW_Y + VIEW_H - 2, 0x9910141C);
                AquaTheme.drawText(gui, font, AquaTheme.trimText(font, hud, VIEW_W - 10),
                        VIEW_X + 6, VIEW_Y + VIEW_H - 11, 0xFFDCE7F5);
            }
        }
    }

    private void render2DStitchedCanvas(GuiGraphics gui, int lmx, int lmy) {
        gui.fill(VIEW_X, VIEW_Y, VIEW_X + VIEW_W, VIEW_Y + VIEW_H, 0xFF1A202B);
        int sz = resolution.size();
        int totalH = stitchedHeight(activeSurface);
        int h1 = primaryEffectiveH(activeSurface);

        int pad = 8;
        int cell = Math.max(2, Math.min((VIEW_W - pad * 2) / sz, (VIEW_H - pad * 2) / totalH));
        int cw = cell * sz;
        int ch = cell * totalH;
        int cx0 = VIEW_X + (VIEW_W - cw) / 2;
        int cy0 = VIEW_Y + (VIEW_H - ch) / 2;

        for (int y = 0; y < totalH; y++) {
            for (int x = 0; x < sz; x++) {
                int argb = getStitchedPixel(activeSurface, x, y);
                int a = (argb >>> 24) & 0xFF;
                int px0 = cx0 + x * cell;
                int py0 = cy0 + y * cell;
                if (a < 255) {
                    int bg = ((x + y) & 1) == 0 ? 0xFFC4C8D0 : 0xFFA4A8B2;
                    gui.fill(px0, py0, px0 + cell, py0 + cell, bg);
                }
                if (a > 0) {
                    gui.fill(px0, py0, px0 + cell, py0 + cell, argb);
                }
            }
        }
        if (showGrid && cell >= 4) {
            for (int x = 0; x <= sz; x++) {
                gui.vLine(cx0 + x * cell, cy0, cy0 + ch, 0x33000000);
            }
            for (int y = 0; y <= totalH; y++) {
                gui.hLine(cx0, cx0 + cw, cy0 + y * cell, 0x33000000);
            }
        }
        // Subtle seam guide line between auto-split SIDE and MID textures
        if (activeSurface.secondary != null) {
            int seamY = cy0 + h1 * cell;
            gui.hLine(cx0, cx0 + cw, seamY, 0xCC58B9FF);
        }
        gui.renderOutline(cx0 - 1, cy0 - 1, cw + 2, ch + 2, 0xFFE0E6F0);

        // Hover pixel cursor
        if (inRect(lmx, lmy, cx0, cy0, cw, ch)) {
            int hx = (lmx - cx0) / cell;
            int hy = (lmy - cy0) / cell;
            gui.renderOutline(cx0 + hx * cell, cy0 + hy * cell, cell, cell, 0xFFFFFFFF);
        }
    }

    private void renderGeometryBar(GuiGraphics gui, int lmx, int lmy) {
        int gx = VIEW_X, gy = 234, gw = VIEW_W, gh = 54;
        AquaTheme.drawGroupBox(gui, gx, gy, gw, gh);

        // Row 1 (y=237): Red Wall Height (0..16) Aqua Slider + Steppers
        int ry1 = gy + 3;
        boolean wFine = draggingWallHeightSlider && hasControlDown();
        gui.fill(gx + 5, ry1 + 5, gx + 9, ry1 + 9, 0xFFE04842); // Red zone dot
        AquaTheme.drawText(gui, font,
                AquaTheme.trimText(font, tr("gui.hexie.free_paint_roof.wall_height") + " " + PaintLimits.formatTenth(wallHeight), 44),
                gx + 12, ry1 + 3, wFine ? AquaTheme.TEXT_HEADER_NAVY : AquaTheme.TEXT_PRIMARY);
        drawPill(gui, gx + 58, ry1, 14, 14, "-", inRect(lmx, lmy, gx + 58, ry1, 14, 14), false);
        float wNorm = (wallHeight - FreePaintRoofConfig.MIN_WALL_HEIGHT)
                / Math.max(1.0f, FreePaintRoofConfig.MAX_WALL_HEIGHT - FreePaintRoofConfig.MIN_WALL_HEIGHT);
        boolean wSliderHov = draggingWallHeightSlider || inRect(lmx, lmy, gx + 75, ry1, 148, 14);
        AquaTheme.drawAquaSlider(gui, gx + 75, ry1, 148, wNorm, wSliderHov);
        drawPill(gui, gx + 226, ry1, 14, 14, "+", inRect(lmx, lmy, gx + 226, ry1, 14, 14), false);

        // Row 2 (y=253): Vertical Offset (-8..+8) Aqua Slider + Steppers + Reset 0
        int ry2 = gy + 19;
        boolean oFine = draggingVOffsetSlider && hasControlDown();
        gui.fill(gx + 5, ry2 + 5, gx + 9, ry2 + 9, 0xFF30A46C); // Green vertical axis dot
        AquaTheme.drawText(gui, font,
                AquaTheme.trimText(font, tr("gui.hexie.free_paint_roof.v_offset") + " " + formatSigned(verticalOffset), 44),
                gx + 12, ry2 + 3, oFine ? AquaTheme.TEXT_HEADER_NAVY : AquaTheme.TEXT_PRIMARY);
        drawPill(gui, gx + 58, ry2, 14, 14, "-", inRect(lmx, lmy, gx + 58, ry2, 14, 14), false);
        float oNorm = (verticalOffset - FreePaintRoofConfig.MIN_VERTICAL_OFFSET)
                / Math.max(1.0f, FreePaintRoofConfig.MAX_VERTICAL_OFFSET - FreePaintRoofConfig.MIN_VERTICAL_OFFSET);
        boolean oSliderHov = draggingVOffsetSlider || inRect(lmx, lmy, gx + 75, ry2, 126, 14);
        AquaTheme.drawAquaSlider(gui, gx + 75, ry2, 126, oNorm, oSliderHov);
        drawPill(gui, gx + 204, ry2, 14, 14, "+", inRect(lmx, lmy, gx + 204, ry2, 14, 14), false);
        drawPill(gui, gx + 220, ry2, 20, 14, "0", inRect(lmx, lmy, gx + 220, ry2, 20, 14), false);

        // Row 3 (y=269): Rain Gutter toggle + color swatch + Edge Trim color swatch
        int ry3 = gy + 35;
        drawPill(gui, gx + 5, ry3, 52, 15,
                gutterEnabled ? tr("gui.hexie.free_paint_roof.gutter_on") : tr("gui.hexie.free_paint_roof.gutter_off"),
                inRect(lmx, lmy, gx + 5, ry3, 52, 15), gutterEnabled);
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.gutter_col"), gx + 62, ry3 + 4, AquaTheme.TEXT_SECONDARY);
        AquaTheme.drawClickableSwatch(gui, gx + 98, ry3 + 1, 20, 14, gutterColorRgb,
                inRect(lmx, lmy, gx + 98, ry3 + 1, 20, 14));

        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.edge_col"), gx + 128, ry3 + 4, AquaTheme.TEXT_SECONDARY);
        AquaTheme.drawClickableSwatch(gui, gx + 164, ry3 + 1, 20, 14, edgeColorRgb,
                inRect(lmx, lmy, gx + 164, ry3 + 1, 20, 14));

        // Quick tip badge
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.wrench_badge"),
                gx + 190, ry3 + 4, AquaTheme.TEXT_SECONDARY);
    }

    private void applyWallHeightFromSliderX(double mx) {
        double sliderX = VIEW_X + 75.0;
        double sliderW = 148.0;
        double norm = Mth.clamp((mx - sliderX - 7.0) / (sliderW - 14.0), 0.0, 1.0);
        float next = Math.round(FreePaintRoofConfig.MIN_WALL_HEIGHT
                + norm * (FreePaintRoofConfig.MAX_WALL_HEIGHT - FreePaintRoofConfig.MIN_WALL_HEIGHT));
        wallHeight = FreePaintRoofConfig.clampWallHeight(next);
    }

    private void applyVOffsetFromSliderX(double mx) {
        double sliderX = VIEW_X + 75.0;
        double sliderW = 126.0;
        double norm = Mth.clamp((mx - sliderX - 7.0) / (sliderW - 14.0), 0.0, 1.0);
        float next = Math.round(FreePaintRoofConfig.MIN_VERTICAL_OFFSET
                + norm * (FreePaintRoofConfig.MAX_VERTICAL_OFFSET - FreePaintRoofConfig.MIN_VERTICAL_OFFSET));
        verticalOffset = FreePaintRoofConfig.clampVerticalOffset(next);
    }

    private void renderRightSidebar(GuiGraphics gui, int lmx, int lmy, float partialTick) {
        AquaTheme.drawText(gui, font, tr("gui.hexie.free_paint_roof.presets_title"), RIGHT_X + 2, 30, AquaTheme.TEXT_HEADER_NAVY);

        List<PaintPresetEntry> presets = roofPresets();
        int lx = RIGHT_X, ly = 42, lw = RIGHT_W - 8, lh = PRESET_VISIBLE_ROWS * 31 + 4;
        gui.fill(lx, ly, lx + lw, ly + lh, 0xFFF7F9FC);
        gui.renderOutline(lx, ly, lw, lh, AquaTheme.BORDER_INNER);

        if (presets.isEmpty()) {
            AquaTheme.drawTextCentered(gui, font, tr("gui.hexie.free_paint.no_presets"),
                    lx + lw / 2, ly + lh / 2 - 4, AquaTheme.TEXT_SECONDARY);
        } else {
            int maxScroll = Math.max(0, presets.size() - PRESET_VISIBLE_ROWS);
            presetScroll = Mth.clamp(presetScroll, 0, maxScroll);
            for (int i = 0; i < PRESET_VISIBLE_ROWS; i++) {
                int idx = presetScroll + i;
                if (idx >= presets.size()) break;
                PaintPresetEntry entry = presets.get(idx);
                int ry = ly + 2 + i * 31;
                boolean hov = inRect(lmx, lmy, lx + 2, ry, lw - 4, 29);
                boolean active = entry.id().equals(presetId);
                gui.fill(lx + 2, ry, lx + lw - 2, ry + 29,
                        active ? 0xFFD5E8FC : (hov ? 0xFFE8F1FC : ((i & 1) == 0 ? 0xFFFFFFFF : 0xFFF2F5FA)));

                String trimmed = AquaTheme.trimText(font, entry.name(), lw - 44);
                AquaTheme.drawText(gui, font, trimmed, lx + 6, ry + 4, AquaTheme.TEXT_PRIMARY);
                FreePaintRoofConfig rc = entry.roofConfig();
                String sub = (rc != null ? rc.resolution().size() + "px · H" + PaintLimits.formatTenth(rc.wallHeight()) : "");
                AquaTheme.drawText(gui, font, sub, lx + 6, ry + 16, AquaTheme.TEXT_SECONDARY);

                int expX = lx + lw - 38;
                int delX = lx + lw - 20;
                drawPill(gui, expX, ry + 7, 16, 14, "^", inRect(lmx, lmy, expX, ry + 7, 16, 14), false);
                drawPill(gui, delX, ry + 7, 16, 14, "×", inRect(lmx, lmy, delX, ry + 7, 16, 14), false);
            }
            AquaTheme.drawVerticalScrollbar(gui, lx + lw + 2, ly, lh, presetScroll, maxScroll, PRESET_VISIBLE_ROWS, presets.size());
        }

        // Preset name box + Save to Creative Tab
        if (hasModalPopup()) {
            // Inert Aqua placeholder to guarantee zero EditBox text bleed over modal popups (MC 1.21.1 rule)
            AquaTheme.blitNineSlice(gui, RIGHT_X + 4, 239, 96, 18, 0, 120, 64, 18, 4, 4);
            AquaTheme.drawText(gui, font, AquaTheme.trimText(font, presetNameBox.getValue(), 88),
                    RIGHT_X + 8, 244, AquaTheme.TEXT_SECONDARY);
        } else if (presetNameBox != null) {
            presetNameBox.render(gui, lmx, lmy, partialTick);
        }
        drawPill(gui, RIGHT_X + 103, 240, 51, 16, tr("gui.hexie.free_paint.save_preset"),
                inRect(lmx, lmy, RIGHT_X + 103, 240, 51, 16), true);

        // .crhpanel Share / Import button
        AquaTheme.drawAquaPill(gui, font, RIGHT_X + 4, 261, 150, 18, tr("gui.hexie.free_paint.share_btn"),
                inRect(lmx, lmy, RIGHT_X + 4, 261, 150, 18), false, false);
    }

    private void renderFooter(GuiGraphics gui, int lmx, int lmy) {
        int fy = WIN_H - FOOTER_H;
        String footerInfo;
        if (!statusMsg.isEmpty() && System.currentTimeMillis() < statusUntilMs) {
            footerInfo = statusMsg;
        } else if (lastHoverHit != null && !view2DMode) {
            footerInfo = tr(SurfaceGroup.ofSlot(lastHoverHit.slot()).langKey)
                    + " (" + lastHoverHit.px() + ", " + lastHoverHit.py() + ") · "
                    + tr("gui.hexie.free_paint.viewport_hint");
        } else {
            footerInfo = tr("gui.hexie.free_paint_roof.footer_hint");
        }
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, footerInfo, 370), 10, fy + 9, AquaTheme.TEXT_SECONDARY);

        AquaTheme.drawAquaPill(gui, font, WIN_W - 134, fy + 4, 56, 18, tr("gui.hexie.free_paint_roof.cancel"),
                inRect(lmx, lmy, WIN_W - 134, fy + 4, 56, 18), false, false);
        AquaTheme.drawAquaPill(gui, font, WIN_W - 72, fy + 4, 64, 18, tr("gui.hexie.free_paint.apply"),
                inRect(lmx, lmy, WIN_W - 72, fy + 4, 64, 18), true, true);
    }

    private void drawPill(GuiGraphics gui, int x, int y, int w, int h, String label, boolean hovered, boolean active) {
        int state = active ? 2 : (hovered ? 1 : 0);
        AquaTheme.drawCompactPill(gui, x, y, w, h, state);
        AquaTheme.drawTextCentered(gui, font, AquaTheme.trimText(font, label, w - 6),
                x + w / 2, y + (h - 8) / 2f, active ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY);
    }

    private void drawZoneTab(GuiGraphics gui, int x, int y, int w, int h, int dotArgb,
                             String label, boolean hovered, boolean active) {
        int state = active ? 2 : (hovered ? 1 : 0);
        AquaTheme.drawCompactPill(gui, x, y, w, h, state);
        gui.fill(x + 6, y + (h - 5) / 2, x + 11, y + (h - 5) / 2 + 5, dotArgb);
        gui.renderOutline(x + 6, y + (h - 5) / 2, 5, 5, 0x55000000);
        AquaTheme.drawText(gui, font, AquaTheme.trimText(font, label, w - 16),
                x + 14, y + (h - 8) / 2f, active ? 0xFFFFFFFF : AquaTheme.TEXT_PRIMARY);
    }

    // ---- Mouse & Keyboard Input ----

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (genieEffect.isAnimating()) return true;
        if (entranceAnimator.isActive()) {
            entranceAnimator.finishImmediately();
            if (!genieOpenTriggered) {
                genieOpenTriggered = true;
                genieEffect.startOpen();
            }
            return true;
        }

        if (colorPicker != null) return colorPicker.mouseClicked(mouseX, mouseY, button);
        if (texturePicker != null) return texturePicker.mouseClicked(mouseX, mouseY, button);
        if (cropOverlay != null) return cropOverlay.mouseClicked(mouseX, mouseY, button);
        if (sharePopup != null) return sharePopup.mouseClicked(mouseX, mouseY, button);

        double lmx = toLocalX(mouseX);
        double lmy = toLocalY(mouseY);

        // EditBox focus handling
        if (presetNameBox != null) {
            if (inRect(lmx, lmy, RIGHT_X + 4, 240, 96, 16)) {
                setFocused(presetNameBox);
                presetNameBox.setFocused(true);
                return presetNameBox.mouseClicked(lmx, lmy, button);
            } else {
                presetNameBox.setFocused(false);
            }
        }

        // Viewport interactions
        if (inRect(lmx, lmy, VIEW_X, VIEW_Y, VIEW_W, VIEW_H)) {
            if (view2DMode && button == 0) {
                int[] hit2D = pick2DStitched(lmx, lmy);
                if (hit2D != null) {
                    paintingStroke = true;
                    lastPaintX = -1;
                    lastPaintY = -1;
                    if (hasAltDown()) {
                        int c = getStitchedPixel(activeSurface, hit2D[0], hit2D[1]);
                        if (((c >>> 24) & 0xFF) > 0) currentColorRgb = c & 0xFFFFFF;
                    } else {
                        applyStitchedToolAt(activeSurface, hit2D[0], hit2D[1], true);
                    }
                    return true;
                }
            } else if (!view2DMode) {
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
                    var hit = viewport3D.pick(mouseX, mouseY, livePreviewConfig(), previewAcCutout);
                    if (hit != null) {
                        if (hasAltDown()) {
                            int sz = resolution.size();
                            int c = slotPixels.get(hit.slot())[hit.py() * sz + hit.px()];
                            if (((c >>> 24) & 0xFF) > 0) currentColorRgb = c & 0xFFFFFF;
                            return true;
                        }
                        paintingStroke = true;
                        lastPaintX = -1;
                        lastPaintY = -1;
                        strokeSlot = hit.slot();
                        apply3DHit(hit, true);
                        return true;
                    } else {
                        orbiting3D = true;
                        return true;
                    }
                }
            }
        }

        if (button != 0) return super.mouseClicked(mouseX, mouseY, button);

        // Titlebar buttons
        if (inRect(lmx, lmy, 8, 8, 8, 8)) { onClose(); return true; }
        if (inRect(lmx, lmy, 352, 4, 36, 16)) { view2DMode = !view2DMode; return true; }
        if (inRect(lmx, lmy, 391, 4, 52, 16)) { previewAcCutout = !previewAcCutout; return true; }
        if (inRect(lmx, lmy, 446, 4, 36, 16)) { viewport3D.toggleShading(); return true; }
        if (inRect(lmx, lmy, 485, 4, 32, 16)) {
            viewport3D.snapIsoReset();
            if (hasShiftDown() && !view2DMode) {
                entranceAnimator.startRandom(worldAnchor);
                setStatus(tr(entranceAnimator.currentStyle().langKey));
            }
            return true;
        }

        // Left sidebar tools
        Tool[] tools = Tool.values();
        for (int i = 0; i < tools.length; i++) {
            int bx = 6 + (i % 2) * 47;
            int by = 42 + (i / 2) * 18;
            if (inRect(lmx, lmy, bx, by, 45, 16)) { tool = tools[i]; return true; }
        }
        if (inRect(lmx, lmy, 6, 99, 30, 15)) { undo(); return true; }
        if (inRect(lmx, lmy, 38, 99, 30, 15)) { redo(); return true; }
        if (inRect(lmx, lmy, 70, 99, 28, 15)) { showGrid = !showGrid; return true; }
        if (inRect(lmx, lmy, 6, 131, 45, 15)) { switchResolution(PaintResolution.RES_16); return true; }
        if (inRect(lmx, lmy, 53, 131, 45, 15)) { switchResolution(PaintResolution.RES_32); return true; }

        // Active color swatch -> AquaColorPicker
        if (inRect(lmx, lmy, 6, 163, 28, 16)) {
            colorPicker = new AquaColorPicker((int) mouseX, (int) mouseY, width, height, currentColorRgb,
                    rgb -> currentColorRgb = rgb & 0xFFFFFF, () -> colorPicker = null);
            return true;
        }
        for (int i = 0; i < RAILWAY_SWATCHES.length; i++) {
            int sx = 6 + (i % 6) * 15;
            int sy = 183 + (i / 6) * 14;
            if (inRect(lmx, lmy, sx, sy, 13, 12)) { currentColorRgb = RAILWAY_SWATCHES[i]; return true; }
        }

        // Extract carriage texture / Import local image / Reset 25G default
        if (inRect(lmx, lmy, 6, 217, 92, 16)) {
            texturePicker = new CarriageTexturePickerPopup(width, height, resolution.size(), pixels -> {
                pushUndoSnapshot();
                slotPixels.put(activeSurface.primary, pixels.clone());
                customizedSlots.add(activeSurface.primary);
                viewport3D.markSlotDirty(activeSurface.primary);
                if (activeSurface.secondary != null) {
                    slotPixels.put(activeSurface.secondary, pixels.clone());
                    customizedSlots.add(activeSurface.secondary);
                    viewport3D.markSlotDirty(activeSurface.secondary);
                }
                setStatus(tr("gui.hexie.free_paint.extracted_ok"));
            }, () -> texturePicker = null);
            return true;
        }
        if (inRect(lmx, lmy, 6, 236, 92, 16)) {
            int tw = resolution.size();
            int th = stitchedHeight(activeSurface);
            SurfaceGroup targetGroup = activeSurface;
            ImageImportCropOverlay.openFilePickerAsync(img -> {
                cropOverlay = new ImageImportCropOverlay(width, height, tw, th, img, result -> {
                    pushUndoSnapshot();
                    int sz = resolution.size();
                    for (int y = 0; y < result.height(); y++) {
                        for (int x = 0; x < result.width(); x++) {
                            int src = result.argbPixels()[y * result.width() + x];
                            int outCol = result.compositeAlpha()
                                    ? alphaOver(getStitchedPixel(targetGroup, x, y), src) : src;
                            setStitchedPixel(targetGroup, x, y, outCol);
                        }
                    }
                    if (cropOverlay != null) { cropOverlay.close(); cropOverlay = null; }
                    setStatus(tr("gui.hexie.free_paint.imported_ok"));
                }, () -> {
                    if (cropOverlay != null) { cropOverlay.close(); cropOverlay = null; }
                });
            }, this::setStatus);
            return true;
        }
        if (inRect(lmx, lmy, 6, 255, 92, 16)) {
            pushUndoSnapshot();
            int sz = resolution.size();
            slotPixels.put(activeSurface.primary, RoofDefaultTextures.generateDefaultPixels(activeSurface.primary, sz));
            customizedSlots.remove(activeSurface.primary);
            viewport3D.markSlotDirty(activeSurface.primary);
            if (activeSurface.secondary != null) {
                slotPixels.put(activeSurface.secondary, RoofDefaultTextures.generateDefaultPixels(activeSurface.secondary, sz));
                customizedSlots.remove(activeSurface.secondary);
                viewport3D.markSlotDirty(activeSurface.secondary);
            }
            setStatus(tr("gui.hexie.free_paint_roof.reset_done"));
            return true;
        }

        // 3-Zone Tabs
        if (inRect(lmx, lmy, 110, 28, 80, 16)) { selectSurface(SurfaceGroup.WALL_OUTER); return true; }
        if (inRect(lmx, lmy, 193, 28, 86, 16)) { selectSurface(SurfaceGroup.EAVE_OUTER); return true; }
        if (inRect(lmx, lmy, 282, 28, 74, 16)) { selectSurface(SurfaceGroup.CROWN); return true; }

        // Sub-surface buttons
        if (activeSurface.zone == RoofPaintSlot.Zone.WALL) {
            if (inRect(lmx, lmy, 110, 47, 74, 15)) { selectSurface(SurfaceGroup.WALL_OUTER); return true; }
            if (inRect(lmx, lmy, 187, 47, 74, 15)) { selectSurface(SurfaceGroup.WALL_INNER); return true; }
        } else if (activeSurface.zone == RoofPaintSlot.Zone.EAVE) {
            if (inRect(lmx, lmy, 110, 47, 78, 15)) { selectSurface(SurfaceGroup.EAVE_OUTER); return true; }
            if (inRect(lmx, lmy, 191, 47, 82, 15)) { selectSurface(SurfaceGroup.CEILING); return true; }
            if (inRect(lmx, lmy, 276, 47, 80, 15)) { selectSurface(SurfaceGroup.AC_DECK); return true; }
        } else {
            if (inRect(lmx, lmy, 110, 47, 118, 15)) { selectSurface(SurfaceGroup.CROWN); return true; }
        }

        // Geometry bar controls (gy = 234, rows at ry1 = 237, ry2 = 253, ry3 = 269)
        int gx = VIEW_X, gy = 234;
        int ry1 = gy + 3, ry2 = gy + 19, ry3 = gy + 35;
        float stepDelta = hasControlDown() ? 0.1f : 1.0f;
        if (inRect(lmx, lmy, gx + 58, ry1, 14, 14)) {
            wallHeight = FreePaintRoofConfig.clampWallHeight(wallHeight - stepDelta);
            return true;
        }
        if (inRect(lmx, lmy, gx + 75, ry1, 148, 14)) {
            draggingWallHeightSlider = true;
            sliderFineAccum = 0.0;
            sliderFineMode = hasControlDown();
            if (!sliderFineMode) {
                applyWallHeightFromSliderX(lmx);
            }
            return true;
        }
        if (inRect(lmx, lmy, gx + 226, ry1, 14, 14)) {
            wallHeight = FreePaintRoofConfig.clampWallHeight(wallHeight + stepDelta);
            return true;
        }
        if (inRect(lmx, lmy, gx + 58, ry2, 14, 14)) {
            verticalOffset = FreePaintRoofConfig.clampVerticalOffset(verticalOffset - stepDelta);
            return true;
        }
        if (inRect(lmx, lmy, gx + 75, ry2, 126, 14)) {
            draggingVOffsetSlider = true;
            sliderFineAccum = 0.0;
            sliderFineMode = hasControlDown();
            if (!sliderFineMode) {
                applyVOffsetFromSliderX(lmx);
            }
            return true;
        }
        if (inRect(lmx, lmy, gx + 204, ry2, 14, 14)) {
            verticalOffset = FreePaintRoofConfig.clampVerticalOffset(verticalOffset + stepDelta);
            return true;
        }
        if (inRect(lmx, lmy, gx + 220, ry2, 20, 14)) {
            verticalOffset = 0;
            return true;
        }
        if (inRect(lmx, lmy, gx + 5, ry3, 52, 15)) {
            gutterEnabled = !gutterEnabled;
            return true;
        }
        if (inRect(lmx, lmy, gx + 98, ry3 + 1, 20, 14)) {
            colorPicker = new AquaColorPicker((int) mouseX, (int) mouseY, width, height, gutterColorRgb,
                    rgb -> gutterColorRgb = rgb & 0xFFFFFF, () -> colorPicker = null);
            return true;
        }
        if (inRect(lmx, lmy, gx + 164, ry3 + 1, 20, 14)) {
            colorPicker = new AquaColorPicker((int) mouseX, (int) mouseY, width, height, edgeColorRgb,
                    rgb -> edgeColorRgb = rgb & 0xFFFFFF, () -> colorPicker = null);
            return true;
        }

        // Right sidebar presets
        List<PaintPresetEntry> presets = roofPresets();
        int lx = RIGHT_X, ly = 42, lw = RIGHT_W - 8;
        for (int i = 0; i < PRESET_VISIBLE_ROWS; i++) {
            int idx = presetScroll + i;
            if (idx >= presets.size()) break;
            PaintPresetEntry entry = presets.get(idx);
            int ry = ly + 2 + i * 31;
            int expX = lx + lw - 38;
            int delX = lx + lw - 20;
            if (inRect(lmx, lmy, expX, ry + 7, 16, 14)) {
                exportPresetToFile(entry);
                return true;
            }
            if (inRect(lmx, lmy, delX, ry + 7, 16, 14)) {
                HexieBridges.sync().sendFreePaintPresetDelete(entry.id());
                return true;
            }
            if (inRect(lmx, lmy, lx + 2, ry, lw - 4, 29) && entry.roofConfig() != null) {
                loadConfigIntoWorkspace(entry.roofConfig().withPreset(entry.id(), entry.name()), true);
                setStatus(tr("gui.hexie.free_paint.preset_loaded", entry.name()));
                return true;
            }
        }
        if (inRect(lmx, lmy, RIGHT_X + 103, 240, 51, 16)) {
            commitSavePreset();
            return true;
        }
        if (inRect(lmx, lmy, RIGHT_X + 4, 261, 150, 18)) {
            sharePopup = new CrhRoofSharePopup(width, height,
                    presetNameBox != null ? presetNameBox.getValue() : "",
                    () -> buildShareRoofData(null),
                    this::loadImportedRoofData,
                    () -> { if (sharePopup != null) { sharePopup.close(); sharePopup = null; } });
            return true;
        }

        // Footer Cancel / Apply
        int fy = WIN_H - FOOTER_H;
        if (inRect(lmx, lmy, WIN_W - 134, fy + 5, 56, 16)) { onClose(); return true; }
        if (inRect(lmx, lmy, WIN_W - 72, fy + 5, 64, 16)) { commitApply(); return true; }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    private void exportPresetToFile(PaintPresetEntry entry) {
        if (entry == null || entry.roofConfig() == null) return;
        try {
            FreePaintRoofConfig rc = entry.roofConfig();
            int sz = rc.resolution().size();
            EnumMap<RoofPaintSlot, int[]> map = new EnumMap<>(RoofPaintSlot.class);
            for (RoofPaintSlot slot : RoofPaintSlot.values()) {
                map.put(slot, loadPixelsOrDefault(rc.hash(slot), sz, slot));
            }
            var data = new CrhPanelBinaryCodec.RoofData(
                    CrhPanelType.ROOF_PANEL, rc.resolution(), rc.wallHeight(), rc.verticalOffset(),
                    rc.gutterEnabled(), rc.gutterColorRgb(), rc.edgeColorRgb(), map,
                    entry.name(), entry.authorName(), entry.updatedAtEpochMs(), "1.21.1");
            var out = CrhPanelStorage.saveRoofToLibrary(data, entry.name());
            setStatus(tr("gui.hexie.free_paint_roof.share_exported", out.file().getFileName().toString(), out.byteSize()));
        } catch (Exception e) {
            setStatus(e.getMessage());
        }
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (genieEffect.isAnimating() || entranceAnimator.isActive()) return true;
        if (colorPicker != null) return colorPicker.mouseDragged(mouseX, mouseY);
        if (cropOverlay != null) return cropOverlay.mouseDragged(mouseX, mouseY, button);
        if (hasModalPopup()) return true;

        if (draggingWallHeightSlider) {
            if (hasControlDown()) {
                if (!sliderFineMode) { sliderFineMode = true; sliderFineAccum = 0.0; }
                sliderFineAccum += (dragX / uiScale);
                int tenths = (int) (sliderFineAccum / SLIDER_FINE_PX_PER_TENTH);
                if (tenths != 0) {
                    wallHeight = FreePaintRoofConfig.clampWallHeight(wallHeight + tenths * 0.1f);
                    sliderFineAccum -= tenths * SLIDER_FINE_PX_PER_TENTH;
                }
            } else {
                sliderFineMode = false;
                sliderFineAccum = 0.0;
                applyWallHeightFromSliderX(toLocalX(mouseX));
            }
            return true;
        }
        if (draggingVOffsetSlider) {
            if (hasControlDown()) {
                if (!sliderFineMode) { sliderFineMode = true; sliderFineAccum = 0.0; }
                sliderFineAccum += (dragX / uiScale);
                int tenths = (int) (sliderFineAccum / SLIDER_FINE_PX_PER_TENTH);
                if (tenths != 0) {
                    verticalOffset = FreePaintRoofConfig.clampVerticalOffset(verticalOffset + tenths * 0.1f);
                    sliderFineAccum -= tenths * SLIDER_FINE_PX_PER_TENTH;
                }
            } else {
                sliderFineMode = false;
                sliderFineAccum = 0.0;
                applyVOffsetFromSliderX(toLocalX(mouseX));
            }
            return true;
        }
        if (viewportCtrlDragMode != 0) {
            float[] yDir = viewport3D.projectAxisScreenDir(0f, 1f, 0f);
            double proj = (Math.hypot(yDir[0], yDir[1]) > 0.2f)
                    ? ((dragX * yDir[0] + dragY * yDir[1]) / uiScale)
                    : (-dragY / uiScale);
            viewportCtrlAccum += proj;
            int tenths = (int) (viewportCtrlAccum / VIEWPORT_FINE_PX_PER_TENTH);
            if (tenths != 0) {
                if (viewportCtrlDragMode == 1) {
                    verticalOffset = FreePaintRoofConfig.clampVerticalOffset(verticalOffset + tenths * 0.1f);
                } else {
                    wallHeight = FreePaintRoofConfig.clampWallHeight(wallHeight + tenths * 0.1f);
                }
                viewportCtrlAccum -= tenths * VIEWPORT_FINE_PX_PER_TENTH;
            }
            return true;
        }

        if (orbiting3D) {
            viewport3D.orbit(dragX / uiScale, dragY / uiScale);
            return true;
        }
        if (panning3D) {
            viewport3D.pan(dragX / uiScale, dragY / uiScale);
            return true;
        }
        if (paintingStroke && button == 0) {
            if (view2DMode) {
                int[] hit2D = pick2DStitched(toLocalX(mouseX), toLocalY(mouseY));
                if (hit2D != null) {
                    applyStitchedToolAt(activeSurface, hit2D[0], hit2D[1], false);
                }
            } else {
                var hit = viewport3D.pick(mouseX, mouseY, livePreviewConfig(), previewAcCutout);
                if (hit != null) {
                    apply3DHit(hit, false);
                }
            }
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (colorPicker != null) return colorPicker.mouseReleased();
        if (cropOverlay != null) return cropOverlay.mouseReleased();
        paintingStroke = false;
        orbiting3D = false;
        panning3D = false;
        draggingWallHeightSlider = false;
        draggingVOffsetSlider = false;
        sliderFineMode = false;
        sliderFineAccum = 0.0;
        viewportCtrlDragMode = 0;
        viewportCtrlAccum = 0.0;
        strokeSlot = null;
        lastPaintX = -1;
        lastPaintY = -1;
        shapeBasePrimary = null;
        shapeBaseSecondary = null;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double deltaX, double deltaY) {
        if (genieEffect.isAnimating() || entranceAnimator.isActive()) return true;
        if (texturePicker != null) return texturePicker.mouseScrolled(deltaY);
        if (cropOverlay != null) return cropOverlay.mouseScrolled(deltaY);
        if (sharePopup != null) return sharePopup.mouseScrolled(mouseX, mouseY, deltaY);
        if (hasModalPopup()) return true;

        double lmx = toLocalX(mouseX);
        double lmy = toLocalY(mouseY);
        if (!view2DMode && inRect(lmx, lmy, VIEW_X, VIEW_Y, VIEW_W, VIEW_H)) {
            viewport3D.zoom(deltaY);
            return true;
        }
        if (inRect(lmx, lmy, RIGHT_X, 42, RIGHT_W, PRESET_VISIBLE_ROWS * 31 + 4)) {
            int maxScroll = Math.max(0, roofPresets().size() - PRESET_VISIBLE_ROWS);
            presetScroll = Mth.clamp(presetScroll + (deltaY > 0 ? -1 : 1), 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, deltaX, deltaY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 256) { // ESC
            if (hasModalPopup()) {
                closePopups();
                return true;
            }
            onClose();
            return true;
        }
        if (genieEffect.isAnimating()) return true;
        if (texturePicker != null) return texturePicker.keyPressed(keyCode);
        if (cropOverlay != null) return cropOverlay.keyPressed(keyCode);
        if (colorPicker != null) {
            if (keyCode == 256) { colorPicker.cancelAndClose(); return true; }
            return true;
        }
        if (hasModalPopup()) return true;

        if (presetNameBox != null && presetNameBox.isFocused()) {
            return presetNameBox.keyPressed(keyCode, scanCode, modifiers);
        }
        if (hasControlDown()) {
            if (keyCode == 90) { undo(); return true; } // Ctrl+Z
            if (keyCode == 89) { redo(); return true; } // Ctrl+Y
        }
        if (keyCode == 82) { viewport3D.snapIsoReset(); return true; } // R
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (texturePicker != null) return texturePicker.charTyped(codePoint);
        if (hasModalPopup()) return true;
        if (presetNameBox != null && presetNameBox.isFocused()) {
            return presetNameBox.charTyped(codePoint, modifiers);
        }
        return super.charTyped(codePoint, modifiers);
    }

    private int[] pick2DStitched(double lmx, double lmy) {
        int sz = resolution.size();
        int totalH = stitchedHeight(activeSurface);
        int pad = 8;
        int cell = Math.max(2, Math.min((VIEW_W - pad * 2) / sz, (VIEW_H - pad * 2) / totalH));
        int cw = cell * sz;
        int ch = cell * totalH;
        int cx0 = VIEW_X + (VIEW_W - cw) / 2;
        int cy0 = VIEW_Y + (VIEW_H - ch) / 2;
        if (!inRect(lmx, lmy, cx0, cy0, cw, ch)) return null;
        int px = Mth.clamp((int) ((lmx - cx0) / cell), 0, sz - 1);
        int py = Mth.clamp((int) ((lmy - cy0) / cell), 0, totalH - 1);
        return new int[]{px, py};
    }

    private static int alphaOver(int dst, int src) {
        int sa = (src >>> 24) & 0xFF;
        if (sa >= 255) return src;
        if (sa <= 0) return dst;
        int inv = 255 - sa;
        int r = (((src >>> 16) & 0xFF) * sa + ((dst >>> 16) & 0xFF) * inv) / 255;
        int g = (((src >>> 8) & 0xFF) * sa + ((dst >>> 8) & 0xFF) * inv) / 255;
        int b = ((src & 0xFF) * sa + (dst & 0xFF) * inv) / 255;
        int a = Math.min(255, sa + (((dst >>> 24) & 0xFF) * inv) / 255);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static String formatSigned(float v) {
        return PaintLimits.formatSignedTenth(v);
    }

    private static boolean inRect(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
