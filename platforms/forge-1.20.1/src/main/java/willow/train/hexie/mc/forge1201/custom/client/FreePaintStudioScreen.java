package willow.train.hexie.mc.forge1201.custom.client;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.paint.CrhPanelBinaryCodec;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.PaintImageCodec;
import willow.train.hexie.custom.paint.PaintTypes.CrhPanelType;
import willow.train.hexie.custom.paint.PaintTypes.PaintBackMode;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;
import willow.train.hexie.custom.paint.PaintTypes.PaintSideMode;
import willow.train.hexie.mc.forge1201.base.client.AquaColorPicker;
import willow.train.hexie.mc.forge1201.base.client.AquaTheme;
import willow.train.hexie.mc.forge1201.custom.CustomNetworkHandlers;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.Viewport3DRequest;

/**
 * Authentic Mac OS X Aqua 3D+2D Free Paint (随心涂·面板) Pixel Studio Screen:
 * <ul>
 *   <li>Full 6 pixel tools (Brush, Eraser, Flood Fill, Line, Rect, Eyedropper) + 48-step Undo/Redo + grid toggle.</li>
 *   <li>All 6 faces (FRONT, BACK, TOP, BOTTOM, LEFT, RIGHT), 16x16/32x32 resolution, thickness 1..16, depthOffset,
 *       backMode (INDEPENDENT/MIRROR_FRONT/DEFAULT_25G_BACK), and sideMode (AUTO_EDGE/UNIFIED_SIDE/INDEPENDENT_SIDES).</li>
 *   <li>12 authentic railway color swatches + interactive floating HSV {@link AquaColorPicker}.</li>
 *   <li>{@code .crhpanel} ({@code CRHP1:...}) clipboard share-code export &amp; import via {@link CrhPanelBinaryCodec}.</li>
 *   <li>Live interactive 3D turntable rendered strictly through API-6 Channel D ({@link Viewport3DRequest}).</li>
 * </ul>
 */
public final class FreePaintStudioScreen extends Screen {
    private enum Tool {
        BRUSH("画笔"), ERASER("橡皮"), FILL("填充"), LINE("直线"), RECT("矩形"), EYEDROPPER("吸管");
        final String label;
        Tool(String label) { this.label = label; }
    }

    private record UndoEntry(PaintFace face, PaintSideMode sideMode, int[] pixels) {}

    private static final int WIN_W = 508;
    private static final int WIN_H = 304;
    private static final int SIDEBAR_W = 100;
    private static final int HEADER_H = 22;
    private static final int FOOTER_H = 26;
    private static final int CANVAS_SIZE = 160;
    private static final int MAX_UNDO = 48;

    private static final int[] RAILWAY_SWATCHES = {
            0x1E5631, 0xE6C229, 0xB82424, 0x1D4E89, 0xECEAE2, 0xD6D2C4,
            0xC83E2B, 0x2B303A, 0x6E7887, 0x1A1D22, 0xFFFFFF, 0x2C8C99
    };

    private final Consumer<PanelConfig> onApply;
    private final Map<PaintFace, int[]> facePixels = new EnumMap<>(PaintFace.class);
    private final Set<PaintFace> customizedFaces = EnumSet.noneOf(PaintFace.class);
    private final Deque<UndoEntry> undoStack = new ArrayDeque<>();
    private final Deque<UndoEntry> redoStack = new ArrayDeque<>();

    private PaintResolution resolution;
    private PaintBackMode backMode;
    private PaintSideMode sideMode;
    private int thickness;
    private int depthOffset;
    private int edgeColorRgb;
    private String presetId, presetName;

    private PaintFace activeFace = PaintFace.FRONT;
    private Tool tool = Tool.BRUSH;
    private int currentColorRgb = 0x1E5631;
    private boolean showGrid = true;
    private boolean showColorPicker = false;
    private AquaColorPicker colorPicker;

    private double previewYaw = 28.0;
    private double previewPitch = 14.0;
    private boolean draggingPreview = false;
    private boolean paintingCanvas = false;
    private int shapeStartX = -1, shapeStartY = -1;
    private int[] shapeSnapshot = null;
    private long previewRev = 1L;
    private String statusToast = "";

    private int winX, winY;

    public FreePaintStudioScreen(PanelConfig initial, Consumer<PanelConfig> onApply) {
        super(Component.literal("随心涂 · 面板工坊"));
        PanelConfig cfg = initial != null ? initial : PanelConfig.DEFAULT;
        this.onApply = onApply;
        this.resolution = cfg.resolution();
        this.backMode = cfg.backMode();
        this.sideMode = cfg.sideMode();
        this.thickness = cfg.thickness();
        this.depthOffset = cfg.depthOffset();
        this.edgeColorRgb = cfg.edgeColorRgb();
        this.presetId = cfg.presetId();
        this.presetName = cfg.presetName();
        loadInitialPixels(cfg);
    }

    private void loadInitialPixels(PanelConfig cfg) {
        int s = resolution.size();
        for (PaintFace face : PaintFace.values()) {
            String h = cfg.effectiveHash(face);
            int[] px = decodePixelsFromCache(h, s);
            if (px != null) {
                facePixels.put(face, px);
                customizedFaces.add(face);
            } else if (face == PaintFace.FRONT) {
                facePixels.put(face, PaintImageCodec.generateDefault25GFrontPixels(s));
            } else if (face == PaintFace.BACK) {
                facePixels.put(face, PaintImageCodec.generateDefault25GBackPixels(s));
            } else {
                int[] fill = new int[s * s];
                Arrays.fill(fill, 0xFF000000 | edgeColorRgb);
                facePixels.put(face, fill);
            }
        }
    }

    private static int[] decodePixelsFromCache(String hash, int targetSize) {
        if (hash == null || hash.isEmpty()) return null;
        byte[] raw = CustomClientAssetCache.getRawBlob(hash);
        if (raw == null) return null;
        PaintImageCodec.DecodedPaint dec = PaintImageCodec.decodeAndValidate(raw);
        if (dec == null) return null;
        if (dec.width() == targetSize && dec.height() == targetSize) return dec.argbPixels().clone();
        return resample(dec.argbPixels(), dec.width(), targetSize);
    }

    private static int[] resample(int[] src, int oldS, int newS) {
        int[] dst = new int[newS * newS];
        for (int y = 0; y < newS; y++) {
            int sy = Math.min(oldS - 1, y * oldS / newS);
            for (int x = 0; x < newS; x++) {
                int sx = Math.min(oldS - 1, x * oldS / newS);
                dst[y * newS + x] = src[sy * oldS + sx];
            }
        }
        return dst;
    }

    @Override
    protected void init() {
        clearWidgets();
        winX = Math.max(4, (width - WIN_W) / 2);
        winY = Math.max(4, (height - WIN_H) / 2);
        if (colorPicker == null) {
            colorPicker = new AquaColorPicker(winX + WIN_W - AquaColorPicker.WIDTH - 8, winY + 46,
                    currentColorRgb, rgb -> currentColorRgb = rgb);
        } else {
            colorPicker.setPosition(winX + WIN_W - AquaColorPicker.WIDTH - 8, winY + 46);
        }

        // Left sidebar: 6 faces + tool buttons
        int fy = winY + HEADER_H + 16;
        for (PaintFace pf : PaintFace.values()) {
            boolean act = pf == activeFace;
            addRenderableWidget(Button.builder(Component.literal((act ? "▶ " : "") + pf.name()), b -> {
                activeFace = pf;
                rebuildWidgets();
            }).bounds(winX + 6, fy, SIDEBAR_W - 12, 16).build());
            fy += 18;
        }

        int ty = fy + 10;
        for (int i = 0; i < Tool.values().length; i++) {
            Tool t = Tool.values()[i];
            int col = i % 2;
            int row = i / 2;
            addRenderableWidget(Button.builder(Component.literal((t == tool ? "[" + t.label + "]" : t.label)), b -> {
                tool = t;
                rebuildWidgets();
            }).bounds(winX + 6 + col * 45, ty + row * 18, 43, 16).build());
        }

        // Right column: Geometry & modes
        int rx = winX + SIDEBAR_W + CANVAS_SIZE + 20;
        int rw = WIN_W - SIDEBAR_W - CANVAS_SIZE - 26;
        int ry = winY + HEADER_H + 108;

        addRenderableWidget(Button.builder(Component.literal("分辨率: " + resolution.size() + "px"), b -> {
            switchResolution(resolution == PaintResolution.RES_16 ? PaintResolution.RES_32 : PaintResolution.RES_16);
        }).bounds(rx, ry, rw, 16).build()); ry += 18;

        addRenderableWidget(Button.builder(Component.literal("厚:" + thickness + " -"), b -> {
            thickness = PaintLimits.clampThickness(thickness - 1);
            previewRev++; rebuildWidgets();
        }).bounds(rx, ry, rw / 2 - 2, 16).build());
        addRenderableWidget(Button.builder(Component.literal("+ 偏:" + depthOffset), b -> {
            thickness = PaintLimits.clampThickness(thickness + 1);
            previewRev++; rebuildWidgets();
        }).bounds(rx + rw / 2 + 2, ry, rw / 2 - 2, 16).build()); ry += 18;

        addRenderableWidget(Button.builder(Component.literal("深度-"), b -> {
            depthOffset = PaintLimits.clampDepthOffset(depthOffset - 1);
            previewRev++; rebuildWidgets();
        }).bounds(rx, ry, rw / 2 - 2, 16).build());
        addRenderableWidget(Button.builder(Component.literal("深度+"), b -> {
            depthOffset = PaintLimits.clampDepthOffset(depthOffset + 1);
            previewRev++; rebuildWidgets();
        }).bounds(rx + rw / 2 + 2, ry, rw / 2 - 2, 16).build()); ry += 18;

        addRenderableWidget(Button.builder(Component.literal("背面: " + backMode.name()), b -> {
            PaintBackMode[] vals = PaintBackMode.values();
            backMode = vals[(backMode.ordinal() + 1) % vals.length];
            previewRev++; rebuildWidgets();
        }).bounds(rx, ry, rw, 16).build()); ry += 18;

        addRenderableWidget(Button.builder(Component.literal("侧面: " + sideMode.name()), b -> {
            PaintSideMode[] vals = PaintSideMode.values();
            sideMode = vals[(sideMode.ordinal() + 1) % vals.length];
            previewRev++; rebuildWidgets();
        }).bounds(rx, ry, rw, 16).build()); ry += 18;

        addRenderableWidget(Button.builder(Component.literal(showColorPicker ? "关闭调色板" : "HSV 调色板"), b -> {
            showColorPicker = !showColorPicker;
            if (showColorPicker) colorPicker.setRgb(currentColorRgb);
            rebuildWidgets();
        }).bounds(rx, ry, rw, 16).build()); ry += 18;

        // Share code & grid
        addRenderableWidget(Button.builder(Component.literal("复制码"), b -> exportShareCode())
                .bounds(rx, ry, rw / 2 - 2, 16).build());
        addRenderableWidget(Button.builder(Component.literal("导入码"), b -> importShareCode())
                .bounds(rx + rw / 2 + 2, ry, rw / 2 - 2, 16).build());

        // Footer bar: Undo, Redo, Grid, Cancel, Apply
        int by = winY + WIN_H - FOOTER_H + 5;
        addRenderableWidget(Button.builder(Component.literal("撤销(" + undoStack.size() + ")"), b -> undo())
                .bounds(winX + 8, by, 62, 16).build());
        addRenderableWidget(Button.builder(Component.literal("重做(" + redoStack.size() + ")"), b -> redo())
                .bounds(winX + 74, by, 62, 16).build());
        addRenderableWidget(Button.builder(Component.literal(showGrid ? "网格:开" : "网格:关"), b -> {
            showGrid = !showGrid; rebuildWidgets();
        }).bounds(winX + 140, by, 54, 16).build());

        addRenderableWidget(Button.builder(Component.literal("取消"), b -> onClose())
                .bounds(winX + WIN_W - 134, by, 58, 16).build());
        addRenderableWidget(Button.builder(Component.literal("保存应用"), b -> saveAndApply())
                .bounds(winX + WIN_W - 72, by, 64, 16).build());
    }

    private void switchResolution(PaintResolution next) {
        if (next == resolution) return;
        int oldS = resolution.size();
        int newS = next.size();
        for (PaintFace pf : PaintFace.values()) {
            facePixels.put(pf, resample(facePixels.get(pf), oldS, newS));
        }
        resolution = next;
        undoStack.clear();
        redoStack.clear();
        previewRev++;
        rebuildWidgets();
    }

    private void exportShareCode() {
        try {
            var data = new CrhPanelBinaryCodec.PanelData(
                    CrhPanelType.FLAT_PANEL, resolution, thickness, depthOffset, backMode, sideMode,
                    edgeColorRgb, facePixels, presetName, "player", System.currentTimeMillis(), "3.0.0");
            var enc = CrhPanelBinaryCodec.encode(data);
            String code = CrhPanelBinaryCodec.encodeShareCode(enc.bytes());
            if (minecraft != null) minecraft.keyboardHandler.setClipboard(code);
            statusToast = "已复制分享码 (" + code.length() + " chars)";
        } catch (IOException ex) {
            statusToast = "导出失败: " + ex.getMessage();
        }
    }

    private void importShareCode() {
        if (minecraft == null) return;
        String clip = minecraft.keyboardHandler.getClipboard();
        try {
            var dec = CrhPanelBinaryCodec.decodeShareCode(clip);
            var p = dec.panel();
            resolution = p.resolution();
            thickness = p.thickness();
            depthOffset = p.depthOffset();
            backMode = p.backMode();
            sideMode = p.sideMode();
            edgeColorRgb = p.edgeColorRgb();
            for (var e : p.facePixels().entrySet()) {
                facePixels.put(e.getKey(), e.getValue().clone());
                customizedFaces.add(e.getKey());
            }
            previewRev++;
            statusToast = "已导入分享码 (" + p.resolution().size() + "px)";
            rebuildWidgets();
        } catch (IOException ex) {
            statusToast = "导入失败: " + ex.getMessage();
        }
    }

    private void saveAndApply() {
        int s = resolution.size();
        Map<PaintFace, String> hashes = new EnumMap<>(PaintFace.class);
        for (PaintFace pf : PaintFace.values()) {
            if (!customizedFaces.contains(pf) && pf != PaintFace.FRONT) {
                hashes.put(pf, "");
                continue;
            }
            try {
                byte[] png = PaintImageCodec.encodeArgbToPng(s, facePixels.get(pf));
                String h = PaintLimits.sha256Hex(png);
                CustomClientAssetCache.putLocalBlob(h, png);
                CustomNetworkHandlers.sendAssetUpload(AssetKind.PAINT_PNG, h, png);
                hashes.put(pf, h);
            } catch (IOException ex) {
                statusToast = "PNG 编码失败: " + ex.getMessage();
                return;
            }
        }
        int sampledEdge = PaintImageCodec.sampleEdgeColorRgb(s, facePixels.get(PaintFace.FRONT));
        PanelConfig result = new PanelConfig(
                hashes.getOrDefault(PaintFace.FRONT, ""),
                hashes.getOrDefault(PaintFace.BACK, ""),
                resolution, backMode, sideMode,
                hashes.getOrDefault(PaintFace.TOP, ""),
                hashes.getOrDefault(PaintFace.BOTTOM, ""),
                hashes.getOrDefault(PaintFace.LEFT, ""),
                hashes.getOrDefault(PaintFace.RIGHT, ""),
                thickness, depthOffset, sampledEdge, presetId, presetName);
        if (onApply != null) onApply.accept(result);
        onClose();
    }

    private void pushUndo(PaintFace face) {
        if (undoStack.size() >= MAX_UNDO) undoStack.removeLast();
        undoStack.push(new UndoEntry(face, sideMode, facePixels.get(face).clone()));
        redoStack.clear();
    }

    private void undo() {
        if (undoStack.isEmpty()) return;
        UndoEntry e = undoStack.pop();
        redoStack.push(new UndoEntry(e.face(), sideMode, facePixels.get(e.face()).clone()));
        facePixels.put(e.face(), e.pixels());
        sideMode = e.sideMode();
        previewRev++;
        rebuildWidgets();
    }

    private void redo() {
        if (redoStack.isEmpty()) return;
        UndoEntry e = redoStack.pop();
        undoStack.push(new UndoEntry(e.face(), sideMode, facePixels.get(e.face()).clone()));
        facePixels.put(e.face(), e.pixels());
        sideMode = e.sideMode();
        previewRev++;
        rebuildWidgets();
    }

    private void applyPixelTool(int px, int py, boolean isStart) {
        int s = resolution.size();
        if (px < 0 || py < 0 || px >= s || py >= s) return;
        int[] buf = facePixels.get(activeFace);
        if (tool == Tool.EYEDROPPER) {
            currentColorRgb = buf[py * s + px] & 0xFFFFFF;
            if (colorPicker != null) colorPicker.setRgb(currentColorRgb);
            return;
        }
        if (isStart) {
            pushUndo(activeFace);
            if (activeFace != PaintFace.FRONT && activeFace != PaintFace.BACK && sideMode == PaintSideMode.AUTO_EDGE) {
                sideMode = PaintSideMode.INDEPENDENT_SIDES;
            }
            customizedFaces.add(activeFace);
        }
        int argb = tool == Tool.ERASER ? 0x00000000 : (0xFF000000 | currentColorRgb);
        switch (tool) {
            case BRUSH, ERASER -> buf[py * s + px] = argb;
            case FILL -> { if (isStart) floodFill(buf, s, px, py, argb); }
            case LINE -> {
                if (isStart) { shapeStartX = px; shapeStartY = py; shapeSnapshot = buf.clone(); }
                if (shapeSnapshot != null) {
                    System.arraycopy(shapeSnapshot, 0, buf, 0, buf.length);
                    drawLine(buf, s, shapeStartX, shapeStartY, px, py, argb);
                }
            }
            case RECT -> {
                if (isStart) { shapeStartX = px; shapeStartY = py; shapeSnapshot = buf.clone(); }
                if (shapeSnapshot != null) {
                    System.arraycopy(shapeSnapshot, 0, buf, 0, buf.length);
                    int x0 = Math.min(shapeStartX, px), x1 = Math.max(shapeStartX, px);
                    int y0 = Math.min(shapeStartY, py), y1 = Math.max(shapeStartY, py);
                    for (int y = y0; y <= y1; y++) {
                        for (int x = x0; x <= x1; x++) buf[y * s + x] = argb;
                    }
                }
            }
            default -> {}
        }
        previewRev++;
    }

    private static void floodFill(int[] buf, int s, int sx, int sy, int replacement) {
        int target = buf[sy * s + sx];
        if (target == replacement) return;
        ArrayDeque<Integer> q = new ArrayDeque<>();
        q.add(sy * s + sx);
        while (!q.isEmpty()) {
            int idx = q.poll();
            if (buf[idx] != target) continue;
            buf[idx] = replacement;
            int x = idx % s, y = idx / s;
            if (x > 0) q.add(idx - 1);
            if (x + 1 < s) q.add(idx + 1);
            if (y > 0) q.add(idx - s);
            if (y + 1 < s) q.add(idx + s);
        }
    }

    private static void drawLine(int[] buf, int s, int x0, int y0, int x1, int y1, int argb) {
        int dx = Math.abs(x1 - x0), dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1;
        int err = dx - dy;
        while (true) {
            if (x0 >= 0 && y0 >= 0 && x0 < s && y0 < s) buf[y0 * s + x0] = argb;
            if (x0 == x1 && y0 == y1) break;
            int e2 = err * 2;
            if (e2 > -dy) { err -= dy; x0 += sx; }
            if (e2 < dx) { err += dx; y0 += sy; }
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        AquaTheme.drawWindowFrame(g, winX, winY, WIN_W, WIN_H, HEADER_H, SIDEBAR_W, FOOTER_H);
        AquaTheme.drawTextCentered(g, font, title.getString(), winX + WIN_W / 2, winY + 7, AquaTheme.TEXT_PRIMARY);
        AquaTheme.drawText(g, font, "面 / 工具", winX + 8, winY + HEADER_H + 5, AquaTheme.TEXT_HEADER_NAVY);

        // 2D Pixel Canvas (center)
        int cx = winX + SIDEBAR_W + 10;
        int cy = winY + HEADER_H + 14;
        int s = resolution.size();
        int cell = CANVAS_SIZE / s;
        int[] buf = facePixels.get(activeFace);
        g.fill(cx - 1, cy - 1, cx + CANVAS_SIZE + 1, cy + CANVAS_SIZE + 1, AquaTheme.BORDER_OUTER);
        for (int py = 0; py < s; py++) {
            for (int px = 0; px < s; px++) {
                int x0 = cx + px * cell, y0 = cy + py * cell;
                int bg = ((px + py) & 1) == 0 ? 0xFFD8DCE2 : 0xFFC2C8D0;
                g.fill(x0, y0, x0 + cell, y0 + cell, bg);
                int argb = buf[py * s + px];
                if (((argb >>> 24) & 0xFF) != 0) g.fill(x0, y0, x0 + cell, y0 + cell, argb);
                if (showGrid && cell >= 4) g.renderOutline(x0, y0, cell, cell, 0x26000000);
            }
        }

        // 12 authentic railway swatches below canvas
        int sy = cy + CANVAS_SIZE + 10;
        for (int i = 0; i < RAILWAY_SWATCHES.length; i++) {
            int swX = cx + (i % 6) * 26;
            int swY = sy + (i / 6) * 20;
            boolean hov = mouseX >= swX && mouseX <= swX + 22 && mouseY >= swY && mouseY <= swY + 16;
            AquaTheme.drawClickableSwatch(g, swX, swY, 22, 16, RAILWAY_SWATCHES[i], hov || RAILWAY_SWATCHES[i] == currentColorRgb);
        }
        AquaTheme.drawText(g, font, String.format("当前色 #%06X", currentColorRgb), cx, sy + 44, AquaTheme.TEXT_SECONDARY);

        // 3D Live Turntable Preview via API-6 Channel D (top-right)
        int vx = winX + SIDEBAR_W + CANVAS_SIZE + 20;
        int vy = winY + HEADER_H + 10;
        int vw = WIN_W - SIDEBAR_W - CANVAS_SIZE - 26;
        int vh = 90;
        g.fill(vx, vy, vx + vw, vy + vh, 0xFF141821);
        g.renderOutline(vx, vy, vw, vh, AquaTheme.BORDER_INNER);
        renderPreview3D(vx, vy, vw, vh);

        if (!statusToast.isEmpty()) {
            AquaTheme.drawText(g, font, statusToast, winX + 202, winY + WIN_H - FOOTER_H + 9, AquaTheme.AQUA_BLUE);
        }

        super.render(g, mouseX, mouseY, partialTick);
        if (showColorPicker && colorPicker != null) {
            colorPicker.render(g, font);
        }
    }

    private long lastUploadedPreviewRev = -1L;

    private static String previewHash(PaintFace face) {
        return String.format("00000000000000000000000000000000000000000000000000000000000000%02x", face.ordinal() + 1);
    }

    private void renderPreview3D(int vx, int vy, int vw, int vh) {
        int s = resolution.size();
        if (lastUploadedPreviewRev != previewRev) {
            lastUploadedPreviewRev = previewRev;
            RenderSubmission.Builder texSub = RenderSubmission.builder(previewRev, 0f);
            for (PaintFace pf : PaintFace.values()) {
                texSub.addDynamicTexture(DynamicTextureSpec.tightTopDown(
                        "paint:" + previewHash(pf), previewRev, s, s, argbToRgba(facePixels.get(pf))));
            }
            HexieCore.renderer().submit(texSub.build());
        }

        PanelConfig previewCfg = new PanelConfig(
                previewHash(PaintFace.FRONT), previewHash(PaintFace.BACK), resolution, backMode, sideMode,
                previewHash(PaintFace.TOP), previewHash(PaintFace.BOTTOM),
                previewHash(PaintFace.LEFT), previewHash(PaintFace.RIGHT),
                thickness, depthOffset,
                PaintImageCodec.sampleEdgeColorRgb(s, facePixels.get(PaintFace.FRONT)), "", "");
        ProceduralMeshSpec mesh = CustomSceneEmitter.buildFreePaintPanelMesh(
                "fp_studio_preview", previewRev, -0.5, -0.5, -0.5, Face.NORTH, previewCfg, h -> true);
        ActionGroupFrame frame = new ActionGroupFrame(
                0x46505354_00000001L, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                previewRev, RenderPose.IDENTITY, Optional.empty(),
                List.of(ModelPartRef.of("fp_studio_preview", "solid")), InstanceParams.DEFAULT);
        Viewport3DRequest vp = new Viewport3DRequest(
                "fp_studio_vp", Viewport3DRequest.Target.GUI_VIEWPORT, vw, vh,
                2.3, previewYaw, previewPitch, 36.0, new Vec(0, 0, 0),
                Viewport3DRequest.LightingPreset.STUDIO, List.of(frame), List.of(), List.of(mesh), List.of());
        HexieCore.renderer().renderGuiViewport(vp, vx, vy, vw, vh);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (showColorPicker && colorPicker != null && colorPicker.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        int cx = winX + SIDEBAR_W + 10, cy = winY + HEADER_H + 14;
        if (button == 0 && mouseX >= cx && mouseX < cx + CANVAS_SIZE && mouseY >= cy && mouseY < cy + CANVAS_SIZE) {
            paintingCanvas = true;
            int s = resolution.size();
            int px = Math.min(s - 1, (int) ((mouseX - cx) * s / CANVAS_SIZE));
            int py = Math.min(s - 1, (int) ((mouseY - cy) * s / CANVAS_SIZE));
            applyPixelTool(px, py, true);
            return true;
        }
        int sy = cy + CANVAS_SIZE + 10;
        if (button == 0) {
            for (int i = 0; i < RAILWAY_SWATCHES.length; i++) {
                int swX = cx + (i % 6) * 26, swY = sy + (i / 6) * 20;
                if (mouseX >= swX && mouseX <= swX + 22 && mouseY >= swY && mouseY <= swY + 16) {
                    currentColorRgb = RAILWAY_SWATCHES[i];
                    if (colorPicker != null) colorPicker.setRgb(currentColorRgb);
                    return true;
                }
            }
        }
        int vx = winX + SIDEBAR_W + CANVAS_SIZE + 20, vy = winY + HEADER_H + 10;
        int vw = WIN_W - SIDEBAR_W - CANVAS_SIZE - 26;
        if (mouseX >= vx && mouseX <= vx + vw && mouseY >= vy && mouseY <= vy + 90) {
            draggingPreview = true;
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (showColorPicker && colorPicker != null && colorPicker.mouseDragged(mouseX, mouseY)) return true;
        if (paintingCanvas) {
            int cx = winX + SIDEBAR_W + 10, cy = winY + HEADER_H + 14;
            int s = resolution.size();
            int px = Math.max(0, Math.min(s - 1, (int) ((mouseX - cx) * s / CANVAS_SIZE)));
            int py = Math.max(0, Math.min(s - 1, (int) ((mouseY - cy) * s / CANVAS_SIZE)));
            applyPixelTool(px, py, false);
            return true;
        }
        if (draggingPreview) {
            previewYaw = (previewYaw + dragX * 1.1) % 360.0;
            previewPitch = Math.max(-75.0, Math.min(75.0, previewPitch + dragY * 0.8));
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (colorPicker != null) colorPicker.mouseReleased();
        paintingCanvas = false;
        draggingPreview = false;
        shapeSnapshot = null;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override public void renderBackground(GuiGraphics gui) {}
    @Override public boolean isPauseScreen() { return false; }

    private static byte[] argbToRgba(int[] argb) {
        byte[] out = new byte[argb.length * 4];
        for (int i = 0; i < argb.length; i++) {
            int c = argb[i], o = i * 4;
            out[o] = (byte) ((c >>> 16) & 0xFF);
            out[o + 1] = (byte) ((c >>> 8) & 0xFF);
            out[o + 2] = (byte) (c & 0xFF);
            out[o + 3] = (byte) ((c >>> 24) & 0xFF);
        }
        return out;
    }
}
