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
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintImageCodec;
import willow.train.hexie.custom.paint.PaintTypes.CrhPanelType;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;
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
 * Authentic Mac OS X Aqua 3D+2D Free Paint Roof (随心涂·车棚) 9-Slot Parametric Studio Screen:
 * supports all 9 {@link RoofPaintSlot}s, wallHeight 0..16, verticalOffset -8..+8, rain gutter toggle/color,
 * 6 pixel tools, undo/redo, HSV picker, {@code .crhpanel} roof share codes, and API-6 Channel D 3D preview.
 */
public final class FreePaintRoofStudioScreen extends Screen {
    private enum Tool {
        BRUSH("画笔"), ERASER("橡皮"), FILL("填充"), LINE("直线"), RECT("矩形"), EYEDROPPER("吸管");
        final String label;
        Tool(String label) { this.label = label; }
    }

    private record UndoEntry(RoofPaintSlot slot, int[] pixels) {}

    private static final int WIN_W = 524;
    private static final int WIN_H = 316;
    private static final int SIDEBAR_W = 112;
    private static final int HEADER_H = 22;
    private static final int FOOTER_H = 26;
    private static final int CANVAS_SIZE = 160;
    private static final int MAX_UNDO = 36;

    private static final int[] ROOF_SWATCHES = {
            0x1E5631, 0xE6C229, 0xB82424, 0xE27920, 0x1D4E89, 0xECEAE2,
            0xEBE7DC, 0x7B808A, 0x4C5057, 0xB8BDC4, 0x1A1D22, 0xFFFFFF
    };

    private final Consumer<RoofConfig> onApply;
    private final Map<RoofPaintSlot, int[]> slotPixels = new EnumMap<>(RoofPaintSlot.class);
    private final Set<RoofPaintSlot> customizedSlots = EnumSet.noneOf(RoofPaintSlot.class);
    private final Deque<UndoEntry> undoStack = new ArrayDeque<>();
    private final Deque<UndoEntry> redoStack = new ArrayDeque<>();

    private PaintResolution resolution;
    private int wallHeight;
    private int verticalOffset;
    private boolean gutterEnabled;
    private int gutterColorRgb;
    private int edgeColorRgb;
    private String presetId, presetName;

    private RoofPaintSlot activeSlot = RoofPaintSlot.CROWN_SIDE;
    private Tool tool = Tool.BRUSH;
    private int currentColorRgb = 0x7B808A;
    private boolean acOpenPreview = false;
    private boolean showGrid = true;
    private boolean showColorPicker = false;
    private AquaColorPicker colorPicker;

    private double previewYaw = 34.0;
    private double previewPitch = 22.0;
    private boolean draggingPreview = false;
    private boolean paintingCanvas = false;
    private int shapeStartX = -1, shapeStartY = -1;
    private int[] shapeSnapshot = null;
    private long previewRev = 1L;
    private String statusToast = "";

    private int winX, winY;

    public FreePaintRoofStudioScreen(RoofConfig initial, Consumer<RoofConfig> onApply) {
        super(Component.literal("随心涂 · 车棚工坊 (9槽)"));
        RoofConfig cfg = initial != null ? initial : RoofConfig.DEFAULT;
        this.onApply = onApply;
        this.resolution = cfg.resolution();
        this.wallHeight = cfg.wallHeight();
        this.verticalOffset = cfg.verticalOffset();
        this.gutterEnabled = cfg.gutterEnabled();
        this.gutterColorRgb = cfg.gutterColorRgb();
        this.edgeColorRgb = cfg.edgeColorRgb();
        this.presetId = cfg.presetId();
        this.presetName = cfg.presetName();
        loadInitialPixels(cfg);
    }

    private void loadInitialPixels(RoofConfig cfg) {
        int s = resolution.size();
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            String h = cfg.hash(slot);
            int[] px = decodeCached(h, s);
            if (px != null) {
                slotPixels.put(slot, px);
                customizedSlots.add(slot);
            } else {
                int[] fill = new int[s * s];
                Arrays.fill(fill, 0xFF000000 | edgeColorRgb);
                slotPixels.put(slot, fill);
            }
        }
    }

    private static int[] decodeCached(String hash, int targetSize) {
        if (hash == null || hash.isEmpty()) return null;
        byte[] raw = CustomClientAssetCache.getRawBlob(hash);
        if (raw == null) return null;
        PaintImageCodec.DecodedPaint dec = PaintImageCodec.decodeAndValidate(raw);
        if (dec == null) return null;
        if (dec.width() == targetSize && dec.height() == targetSize) return dec.argbPixels().clone();
        int[] dst = new int[targetSize * targetSize];
        for (int y = 0; y < targetSize; y++) {
            int sy = Math.min(dec.height() - 1, y * dec.height() / targetSize);
            for (int x = 0; x < targetSize; x++) {
                int sx = Math.min(dec.width() - 1, x * dec.width() / targetSize);
                dst[y * targetSize + x] = dec.argbPixels()[sy * dec.width() + sx];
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

        // Left sidebar: 9 RoofPaintSlots + 6 tools
        int sy = winY + HEADER_H + 14;
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            boolean act = slot == activeSlot;
            addRenderableWidget(Button.builder(Component.literal((act ? "▶" : "") + slot.name()), b -> {
                activeSlot = slot;
                rebuildWidgets();
            }).bounds(winX + 5, sy, SIDEBAR_W - 10, 15).build());
            sy += 16;
        }
        int ty = sy + 6;
        for (int i = 0; i < Tool.values().length; i++) {
            Tool t = Tool.values()[i];
            int col = i % 2, row = i / 2;
            addRenderableWidget(Button.builder(Component.literal(t == tool ? "[" + t.label + "]" : t.label), b -> {
                tool = t;
                rebuildWidgets();
            }).bounds(winX + 5 + col * 51, ty + row * 17, 49, 15).build());
        }

        // Right controls: parametric roof geometry & share codes
        int rx = winX + SIDEBAR_W + CANVAS_SIZE + 18;
        int rw = WIN_W - SIDEBAR_W - CANVAS_SIZE - 24;
        int ry = winY + HEADER_H + 112;

        addRenderableWidget(Button.builder(Component.literal("墙高:" + wallHeight + " -"), b -> {
            wallHeight = RoofConfig.clampWallHeight(wallHeight - 1);
            previewRev++; rebuildWidgets();
        }).bounds(rx, ry, rw / 2 - 2, 16).build());
        addRenderableWidget(Button.builder(Component.literal("墙高 +"), b -> {
            wallHeight = RoofConfig.clampWallHeight(wallHeight + 1);
            previewRev++; rebuildWidgets();
        }).bounds(rx + rw / 2 + 2, ry, rw / 2 - 2, 16).build()); ry += 18;

        addRenderableWidget(Button.builder(Component.literal("纵偏:" + verticalOffset + " -"), b -> {
            verticalOffset = RoofConfig.clampVerticalOffset(verticalOffset - 1);
            previewRev++; rebuildWidgets();
        }).bounds(rx, ry, rw / 2 - 2, 16).build());
        addRenderableWidget(Button.builder(Component.literal("纵偏 +"), b -> {
            verticalOffset = RoofConfig.clampVerticalOffset(verticalOffset + 1);
            previewRev++; rebuildWidgets();
        }).bounds(rx + rw / 2 + 2, ry, rw / 2 - 2, 16).build()); ry += 18;

        addRenderableWidget(Button.builder(Component.literal("雨檐: " + (gutterEnabled ? "开" : "关")), b -> {
            gutterEnabled = !gutterEnabled;
            previewRev++; rebuildWidgets();
        }).bounds(rx, ry, rw / 2 - 2, 16).build());
        addRenderableWidget(Button.builder(Component.literal("雨檐设当前色"), b -> {
            gutterColorRgb = currentColorRgb;
            previewRev++; rebuildWidgets();
        }).bounds(rx + rw / 2 + 2, ry, rw / 2 - 2, 16).build()); ry += 18;

        addRenderableWidget(Button.builder(Component.literal("空调口预览: " + (acOpenPreview ? "开" : "关")), b -> {
            acOpenPreview = !acOpenPreview;
            previewRev++; rebuildWidgets();
        }).bounds(rx, ry, rw, 16).build()); ry += 18;

        addRenderableWidget(Button.builder(Component.literal(showColorPicker ? "关闭调色板" : "HSV 调色板"), b -> {
            showColorPicker = !showColorPicker;
            if (showColorPicker) colorPicker.setRgb(currentColorRgb);
            rebuildWidgets();
        }).bounds(rx, ry, rw, 16).build()); ry += 18;

        addRenderableWidget(Button.builder(Component.literal("复制车棚码"), b -> exportRoofCode())
                .bounds(rx, ry, rw / 2 - 2, 16).build());
        addRenderableWidget(Button.builder(Component.literal("导入车棚码"), b -> importRoofCode())
                .bounds(rx + rw / 2 + 2, ry, rw / 2 - 2, 16).build());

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

    private void exportRoofCode() {
        try {
            var data = new CrhPanelBinaryCodec.RoofData(
                    CrhPanelType.ROOF_PANEL, resolution, wallHeight, verticalOffset, gutterEnabled,
                    gutterColorRgb, edgeColorRgb, slotPixels, presetName, "player", System.currentTimeMillis(), "3.0.0");
            var enc = CrhPanelBinaryCodec.encodeRoof(data);
            String code = CrhPanelBinaryCodec.encodeShareCode(enc.bytes());
            if (minecraft != null) minecraft.keyboardHandler.setClipboard(code);
            statusToast = "已复制车棚码 (" + code.length() + " chars)";
        } catch (IOException ex) {
            statusToast = "导出失败: " + ex.getMessage();
        }
    }

    private void importRoofCode() {
        if (minecraft == null) return;
        try {
            var dec = CrhPanelBinaryCodec.decodeRoofShareCode(minecraft.keyboardHandler.getClipboard());
            var r = dec.roof();
            resolution = r.resolution();
            wallHeight = r.wallHeight();
            verticalOffset = r.verticalOffset();
            gutterEnabled = r.gutterEnabled();
            gutterColorRgb = r.gutterColorRgb();
            edgeColorRgb = r.edgeColorRgb();
            for (var e : r.slotPixels().entrySet()) {
                slotPixels.put(e.getKey(), e.getValue().clone());
                customizedSlots.add(e.getKey());
            }
            previewRev++;
            statusToast = "已导入车棚分享码";
            rebuildWidgets();
        } catch (IOException ex) {
            statusToast = "导入失败: " + ex.getMessage();
        }
    }

    private void saveAndApply() {
        int s = resolution.size();
        Map<RoofPaintSlot, String> hashes = new EnumMap<>(RoofPaintSlot.class);
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            if (!customizedSlots.contains(slot)) continue;
            try {
                byte[] png = PaintImageCodec.encodeArgbToPng(s, slotPixels.get(slot));
                String h = PaintLimits.sha256Hex(png);
                CustomClientAssetCache.putLocalBlob(h, png);
                CustomNetworkHandlers.sendAssetUpload(AssetKind.PAINT_PNG, h, png);
                hashes.put(slot, h);
            } catch (IOException ex) {
                statusToast = "PNG 编码失败: " + ex.getMessage();
                return;
            }
        }
        RoofConfig result = new RoofConfig(hashes, resolution, wallHeight, verticalOffset,
                gutterEnabled, gutterColorRgb, edgeColorRgb, presetId, presetName);
        if (onApply != null) onApply.accept(result);
        onClose();
    }

    private void undo() {
        if (undoStack.isEmpty()) return;
        UndoEntry e = undoStack.pop();
        redoStack.push(new UndoEntry(e.slot(), slotPixels.get(e.slot()).clone()));
        slotPixels.put(e.slot(), e.pixels());
        previewRev++;
        rebuildWidgets();
    }

    private void redo() {
        if (redoStack.isEmpty()) return;
        UndoEntry e = redoStack.pop();
        undoStack.push(new UndoEntry(e.slot(), slotPixels.get(e.slot()).clone()));
        slotPixels.put(e.slot(), e.pixels());
        previewRev++;
        rebuildWidgets();
    }

    private void applyTool(int px, int py, boolean isStart) {
        int s = resolution.size();
        if (px < 0 || py < 0 || px >= s || py >= s) return;
        int[] buf = slotPixels.get(activeSlot);
        if (tool == Tool.EYEDROPPER) {
            currentColorRgb = buf[py * s + px] & 0xFFFFFF;
            if (colorPicker != null) colorPicker.setRgb(currentColorRgb);
            return;
        }
        if (isStart) {
            if (undoStack.size() >= MAX_UNDO) undoStack.removeLast();
            undoStack.push(new UndoEntry(activeSlot, buf.clone()));
            redoStack.clear();
            customizedSlots.add(activeSlot);
        }
        int argb = tool == Tool.ERASER ? 0x00000000 : (0xFF000000 | currentColorRgb);
        switch (tool) {
            case BRUSH, ERASER -> buf[py * s + px] = argb;
            case FILL -> {
                if (isStart) {
                    int target = buf[py * s + px];
                    if (target != argb) {
                        ArrayDeque<Integer> q = new ArrayDeque<>();
                        q.add(py * s + px);
                        while (!q.isEmpty()) {
                            int idx = q.poll();
                            if (buf[idx] != target) continue;
                            buf[idx] = argb;
                            int x = idx % s, y = idx / s;
                            if (x > 0) q.add(idx - 1);
                            if (x + 1 < s) q.add(idx + 1);
                            if (y > 0) q.add(idx - s);
                            if (y + 1 < s) q.add(idx + s);
                        }
                    }
                }
            }
            case LINE -> {
                if (isStart) { shapeStartX = px; shapeStartY = py; shapeSnapshot = buf.clone(); }
                if (shapeSnapshot != null) {
                    System.arraycopy(shapeSnapshot, 0, buf, 0, buf.length);
                    int x0 = shapeStartX, y0 = shapeStartY, dx = Math.abs(px - x0), dy = Math.abs(py - y0);
                    int sx = x0 < px ? 1 : -1, sy = y0 < py ? 1 : -1, err = dx - dy;
                    while (true) {
                        if (x0 >= 0 && y0 >= 0 && x0 < s && y0 < s) buf[y0 * s + x0] = argb;
                        if (x0 == px && y0 == py) break;
                        int e2 = err * 2;
                        if (e2 > -dy) { err -= dy; x0 += sx; }
                        if (e2 < dx) { err += dx; y0 += sy; }
                    }
                }
            }
            case RECT -> {
                if (isStart) { shapeStartX = px; shapeStartY = py; shapeSnapshot = buf.clone(); }
                if (shapeSnapshot != null) {
                    System.arraycopy(shapeSnapshot, 0, buf, 0, buf.length);
                    for (int y = Math.min(shapeStartY, py); y <= Math.max(shapeStartY, py); y++) {
                        for (int x = Math.min(shapeStartX, px); x <= Math.max(shapeStartX, px); x++) {
                            buf[y * s + x] = argb;
                        }
                    }
                }
            }
            default -> {}
        }
        previewRev++;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        AquaTheme.drawWindowFrame(g, winX, winY, WIN_W, WIN_H, HEADER_H, SIDEBAR_W, FOOTER_H);
        AquaTheme.drawTextCentered(g, font, title.getString(), winX + WIN_W / 2, winY + 7, AquaTheme.TEXT_PRIMARY);
        AquaTheme.drawText(g, font, "9 槽位 / 工具", winX + 6, winY + HEADER_H + 4, AquaTheme.TEXT_HEADER_NAVY);

        int cx = winX + SIDEBAR_W + 8, cy = winY + HEADER_H + 14;
        int s = resolution.size(), cell = CANVAS_SIZE / s;
        int[] buf = slotPixels.get(activeSlot);
        g.fill(cx - 1, cy - 1, cx + CANVAS_SIZE + 1, cy + CANVAS_SIZE + 1, AquaTheme.BORDER_OUTER);
        for (int py = 0; py < s; py++) {
            for (int px = 0; px < s; px++) {
                int x0 = cx + px * cell, y0 = cy + py * cell;
                g.fill(x0, y0, x0 + cell, y0 + cell, ((px + py) & 1) == 0 ? 0xFFD8DCE2 : 0xFFC2C8D0);
                int argb = buf[py * s + px];
                if (((argb >>> 24) & 0xFF) != 0) g.fill(x0, y0, x0 + cell, y0 + cell, argb);
                if (showGrid && cell >= 4) g.renderOutline(x0, y0, cell, cell, 0x26000000);
            }
        }

        int swY0 = cy + CANVAS_SIZE + 10;
        for (int i = 0; i < ROOF_SWATCHES.length; i++) {
            int swX = cx + (i % 6) * 26, swY = swY0 + (i / 6) * 20;
            boolean hov = mouseX >= swX && mouseX <= swX + 22 && mouseY >= swY && mouseY <= swY + 16;
            AquaTheme.drawClickableSwatch(g, swX, swY, 22, 16, ROOF_SWATCHES[i], hov || ROOF_SWATCHES[i] == currentColorRgb);
        }

        // Live 3D Roof Turntable via API-6 Channel D
        int vx = winX + SIDEBAR_W + CANVAS_SIZE + 18, vy = winY + HEADER_H + 10;
        int vw = WIN_W - SIDEBAR_W - CANVAS_SIZE - 24, vh = 96;
        g.fill(vx, vy, vx + vw, vy + vh, 0xFF141821);
        g.renderOutline(vx, vy, vw, vh, AquaTheme.BORDER_INNER);

        if (lastUploadedPreviewRev != previewRev) {
            lastUploadedPreviewRev = previewRev;
            RenderSubmission.Builder texSub = RenderSubmission.builder(previewRev, 0f);
            for (RoofPaintSlot slot : RoofPaintSlot.values()) {
                texSub.addDynamicTexture(DynamicTextureSpec.tightTopDown(
                        "paint:" + roofPreviewHash(slot), previewRev, s, s, argbToRgba(slotPixels.get(slot))));
            }
            HexieCore.renderer().submit(texSub.build());
        }
        EnumMap<RoofPaintSlot, String> previewHashes = new EnumMap<>(RoofPaintSlot.class);
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            previewHashes.put(slot, roofPreviewHash(slot));
        }
        RoofConfig previewCfg = new RoofConfig(previewHashes, resolution, wallHeight, verticalOffset,
                gutterEnabled, gutterColorRgb, edgeColorRgb, "", "");
        ProceduralMeshSpec mesh = CustomSceneEmitter.buildFreePaintRoofMesh(
                "fp_roof_studio_preview", previewRev, Face.NORTH, previewCfg, acOpenPreview, h -> true);
        ActionGroupFrame frame = new ActionGroupFrame(
                0x46505246_00000001L, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                previewRev, RenderPose.translated(-0.5, -0.5, -0.5), Optional.empty(),
                List.of(ModelPartRef.of("fp_roof_studio_preview", "solid")), InstanceParams.DEFAULT);
        Viewport3DRequest vp = new Viewport3DRequest(
                "fp_roof_vp", Viewport3DRequest.Target.GUI_VIEWPORT, vw, vh,
                3.4, previewYaw, previewPitch, 38.0, new Vec(0, 0.35, 0),
                Viewport3DRequest.LightingPreset.STUDIO, List.of(frame), List.of(), List.of(mesh), List.of());
        HexieCore.renderer().renderGuiViewport(vp, vx, vy, vw, vh);

        if (!statusToast.isEmpty()) {
            AquaTheme.drawText(g, font, statusToast, winX + 202, winY + WIN_H - FOOTER_H + 9, AquaTheme.AQUA_BLUE);
        }
        super.render(g, mouseX, mouseY, partialTick);
        if (showColorPicker && colorPicker != null) colorPicker.render(g, font);
    }

    private long lastUploadedPreviewRev = -1L;

    private static String roofPreviewHash(RoofPaintSlot slot) {
        return String.format("00000000000000000000000000000000000000000000000000000000000001%02x", slot.ordinal() + 1);
    }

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

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (showColorPicker && colorPicker != null && colorPicker.mouseClicked(mouseX, mouseY, button)) return true;
        int cx = winX + SIDEBAR_W + 8, cy = winY + HEADER_H + 14;
        if (button == 0 && mouseX >= cx && mouseX < cx + CANVAS_SIZE && mouseY >= cy && mouseY < cy + CANVAS_SIZE) {
            paintingCanvas = true;
            int s = resolution.size();
            applyTool(Math.min(s - 1, (int) ((mouseX - cx) * s / CANVAS_SIZE)),
                    Math.min(s - 1, (int) ((mouseY - cy) * s / CANVAS_SIZE)), true);
            return true;
        }
        int swY0 = cy + CANVAS_SIZE + 10;
        if (button == 0) {
            for (int i = 0; i < ROOF_SWATCHES.length; i++) {
                int swX = cx + (i % 6) * 26, swY = swY0 + (i / 6) * 20;
                if (mouseX >= swX && mouseX <= swX + 22 && mouseY >= swY && mouseY <= swY + 16) {
                    currentColorRgb = ROOF_SWATCHES[i];
                    if (colorPicker != null) colorPicker.setRgb(currentColorRgb);
                    return true;
                }
            }
        }
        int vx = winX + SIDEBAR_W + CANVAS_SIZE + 18, vy = winY + HEADER_H + 10;
        int vw = WIN_W - SIDEBAR_W - CANVAS_SIZE - 24;
        if (mouseX >= vx && mouseX <= vx + vw && mouseY >= vy && mouseY <= vy + 96) {
            draggingPreview = true;
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (showColorPicker && colorPicker != null && colorPicker.mouseDragged(mouseX, mouseY)) return true;
        if (paintingCanvas) {
            int cx = winX + SIDEBAR_W + 8, cy = winY + HEADER_H + 14, s = resolution.size();
            applyTool(Math.max(0, Math.min(s - 1, (int) ((mouseX - cx) * s / CANVAS_SIZE))),
                    Math.max(0, Math.min(s - 1, (int) ((mouseY - cy) * s / CANVAS_SIZE))), false);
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
}
