package willow.train.hexie.custom.paint;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import willow.train.hexie.custom.paint.FreePaintConfigs.PaintConfig;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.custom.paint.PaintTypes.PaintLimits;
import willow.train.hexie.custom.paint.PaintTypes.PaintResolution;

/** Six-face paint tools shared by flat panels and omnidirectional blocks. */
public abstract class FacePaintCanvas<C extends PaintConfig, M>
        extends PaintCanvasSession<C, FacePaintCanvas.UndoEntry<M>> {
    protected record UndoEntry<M>(PaintFace activeFace, M mode, Map<PaintFace, int[]> changedBuffers,
                                  Set<PaintFace> customizedSnapshot) {}

    public static final int MAX_UNDO = 48;
    public static final int DEFAULT_COLOR_RGB = 0x1E5631;
    protected final Map<PaintFace, int[]> facePixels = new EnumMap<>(PaintFace.class);
    protected final Set<PaintFace> customizedFaces = EnumSet.noneOf(PaintFace.class);
    protected final Set<PaintFace> dirtyFaces = EnumSet.allOf(PaintFace.class);
    protected PaintFace activeFace = PaintFace.FRONT;
    protected PaintFace strokeFace = null;
    protected int[] shapeBaseSnapshot = null;

    protected FacePaintCanvas() {
        super(DEFAULT_COLOR_RGB, MAX_UNDO);
    }

    public abstract PaintFace storageFace(PaintFace face);
    protected abstract void markAffectedFacesDirty(PaintFace face);
    protected abstract M currentMode();
    protected abstract void restoreMode(M mode);

    // Panels override the visible dimensions of thin edges. Pixel buffers remain square.
    public int effectiveWidth(PaintFace face) { return resolutionSize(); }
    public int effectiveHeight(PaintFace face) { return resolutionSize(); }

    @Override
    public void endStroke() {
        super.endStroke();
        strokeFace = null;
        shapeBaseSnapshot = null;
    }

    @Override
    protected UndoEntry<M> swapSnapshot(UndoEntry<M> entry) {
        Map<PaintFace, int[]> inverse = new EnumMap<>(PaintFace.class);
        for (var change : entry.changedBuffers().entrySet()) {
            // The popped entry owns its arrays and will never be reused.
            inverse.put(change.getKey(), facePixels.put(change.getKey(), change.getValue()));
        }
        UndoEntry<M> previous = new UndoEntry<>(activeFace, currentMode(), inverse, copyCustomized());
        customizedFaces.clear();
        customizedFaces.addAll(entry.customizedSnapshot());
        restoreMode(entry.mode());
        activeFace = entry.activeFace();
        markAllFacesDirty();
        return previous;
    }

    protected final void applyDabNoUndo(PaintFace face, int px, int py, int argb) {
        PaintFace slot = storageFace(face);
        stampWithSymmetry(facePixels.get(slot), resolutionSize(), effectiveWidth(face), effectiveHeight(face),
                px, py, argb);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
    }

    protected final void paintInterpolatedStrokeNoUndo(PaintFace face, int x0, int y0, int x1, int y1, int argb) {
        PaintFace slot = storageFace(face);
        drawLineWithSymmetry(facePixels.get(slot), resolutionSize(), effectiveWidth(face), effectiveHeight(face),
                x0, y0, x1, y1, argb);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
    }

    public static int swatchRgb(int index) {
        return swatchOrDefault(index, DEFAULT_COLOR_RGB);
    }

    public abstract int[] displayPixelsFor(PaintFace face);
    protected abstract void setStatus(String langKey, String arg);

    public boolean isFaceReadOnly(PaintFace face) { return false; }
    protected boolean isGeneratedFace(PaintFace face) { return false; }

    protected boolean prepareAndPushUndo(PaintFace face) {
        PaintFace slot = storageFace(face);
        var before = Map.of(slot, facePixels.get(slot).clone());
        pushUndoEntry(new UndoEntry<>(activeFace, currentMode(), before, copyCustomized()));
        activeFace = face;
        return true;
    }

    private boolean containsPixel(PaintFace face, int x, int y) {
        return face != null && x >= 0 && y >= 0 && x < effectiveWidth(face) && y < effectiveHeight(face);
    }

    public void setActiveFace(PaintFace face) {
        if (face != null) this.activeFace = face;
    }

    public boolean beginStroke(PaintFace face, int px, int py) {
        endStroke();
        if (!containsPixel(face, px, py)) return false;
        if (tool == ToolKind.EYEDROPPER) {
            activeFace = face;
            pickColor(face, px, py, true);
            return true;
        }
        if (tool == ToolKind.FILL) return floodFill(face, px, py);
        if (!prepareAndPushUndo(face)) return false;
        strokeFace = face;
        lastPaintX = px;
        lastPaintY = py;
        strokeActive = true;
        if (tool == ToolKind.LINE || tool == ToolKind.RECT) {
            shapeBaseSnapshot = facePixels.get(storageFace(face)).clone();
            shapeStartX = shapeHoverX = px;
            shapeStartY = shapeHoverY = py;
            previewShape(face, px, py, px, py, tool == ToolKind.RECT);
        } else {
            applyDabNoUndo(face, px, py, strokeColor());
        }
        return true;
    }

    private int strokeColor() {
        return tool == ToolKind.ERASER ? 0 : currentColorArgb();
    }

    public boolean continueStroke(PaintFace face, int px, int py) {
        if (!strokeActive || !containsPixel(face, px, py)) return false;
        if (tool == ToolKind.LINE || tool == ToolKind.RECT) {
            if (face != strokeFace || (px == shapeHoverX && py == shapeHoverY)) return false;
            shapeHoverX = px;
            shapeHoverY = py;
            previewShape(face, shapeStartX, shapeStartY, px, py, tool == ToolKind.RECT);
            return true;
        }
        if (tool != ToolKind.BRUSH && tool != ToolKind.ERASER) return false;
        if (face != strokeFace) {
            // Each face crossed by a 3D drag starts an independently reversible stroke.
            if (!prepareAndPushUndo(face)) return false;
            strokeFace = face;
            applyDabNoUndo(face, px, py, strokeColor());
        } else if (lastPaintX < 0 || lastPaintY < 0) {
            applyDabNoUndo(face, px, py, strokeColor());
        } else {
            paintInterpolatedStrokeNoUndo(face, lastPaintX, lastPaintY, px, py, strokeColor());
        }
        lastPaintX = px;
        lastPaintY = py;
        return true;
    }

    public boolean floodFill(PaintFace face, int px, int py) {
        endStroke();
        if (!containsPixel(face, px, py)) return false;
        int replacement = currentColorArgb();
        // A generated side becomes a separately editable buffer on its first write.
        if (!isFaceReadOnly(face) && !isGeneratedFace(face)
                && facePixels.get(storageFace(face))[py * resolutionSize() + px] == replacement) {
            activeFace = face;
            return false;
        }
        if (!prepareAndPushUndo(face)) return false;
        PaintFace slot = storageFace(face);
        floodFillPixels(facePixels.get(slot), resolutionSize(), effectiveWidth(face), effectiveHeight(face),
                px, py, replacement);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
        return true;
    }

    public boolean pickColor(PaintFace face, int px, int py, boolean switchToBrush) {
        if (!containsPixel(face, px, py)) return false;
        int sampled = displayPixelsFor(face)[py * resolutionSize() + px];
        if ((sampled >>> 24) == 0) return false;
        currentColorRgb = sampled & 0xFFFFFF;
        recordRecentColor(currentColorRgb);
        if (switchToBrush) selectTool(ToolKind.BRUSH);
        return true;
    }

    public boolean flipHorizontal() { return flip(true); }
    public boolean flipVertical() { return flip(false); }

    private boolean flip(boolean horizontal) {
        endStroke();
        if (!prepareAndPushUndo(activeFace)) return false;
        int stride = resolutionSize();
        int width = effectiveWidth(activeFace);
        int height = effectiveHeight(activeFace);
        int[] src = facePixels.get(storageFace(activeFace));
        int[] dst = src.clone();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int srcX = horizontal ? width - 1 - x : x;
                int srcY = horizontal ? y : height - 1 - y;
                dst[y * stride + x] = src[srcY * stride + srcX];
            }
        }
        replacePixels(activeFace, dst);
        return true;
    }

    private void replacePixels(PaintFace face, int[] next) {
        PaintFace slot = storageFace(face);
        facePixels.put(slot, next);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
    }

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
        replacePixels(activeFace, dst);
        return true;
    }

    public boolean clearFace() {
        endStroke();
        if (!prepareAndPushUndo(activeFace)) return false;
        int sz = resolution.size();
        int effW = effectiveWidth(activeFace);
        int effH = effectiveHeight(activeFace);
        PaintFace slot = storageFace(activeFace);
        int[] dst = facePixels.get(slot).clone();
        for (int y = 0; y < effH; y++) {
            Arrays.fill(dst, y * sz, y * sz + effW, 0x00000000);
        }
        replacePixels(activeFace, dst);
        return true;
    }

    public boolean applyExtractedTexture(int[] argbPixels) {
        return applyExtractedTexture(activeFace, argbPixels);
    }

    public boolean applyExtractedTexture(PaintFace targetFace, int[] argbPixels) {
        endStroke();
        if (targetFace == null || argbPixels == null) return false;
        int sz = resolution.size();
        if (argbPixels.length != sz * sz) return false;
        if (!prepareAndPushUndo(targetFace)) return false;
        replacePixels(targetFace, argbPixels.clone());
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
        if (!prepareAndPushUndo(targetFace)) return false;
        int sz = resolution.size();
        int effW = effectiveWidth(targetFace);
        int effH = effectiveHeight(targetFace);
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
        replacePixels(targetFace, dst);
        setStatus("gui.hexie.free_paint.imported_ok", "");
        return true;
    }

    public void changeResolution(PaintResolution nextRes) {
        if (nextRes == null || nextRes == this.resolution) return;
        endStroke();
        int oldSize = this.resolution.size();
        int newSize = nextRes.size();
        for (PaintFace f : PaintFace.values()) {
            facePixels.put(f, ImageCropResampler.resampleNearest(facePixels.get(f), oldSize, oldSize, newSize, newSize));
        }
        this.resolution = nextRes;
        clearHistory();
        markAllFacesDirty();
    }

    protected static String encodeFaceBlob(int sz, int[] pixels, Map<String, byte[]> out,
                                         BiConsumer<String, byte[]> localBlobSink) throws IOException {
        byte[] png = PaintImageCodec.encodeArgbToPng(sz, pixels);
        String hash = PaintLimits.sha256Hex(png);
        if (localBlobSink != null) {
            localBlobSink.accept(hash, png);
        }
        out.putIfAbsent(hash, png);
        return hash;
    }

    private void previewShape(PaintFace face, int x0, int y0, int x1, int y1, boolean rectangle) {
        if (shapeBaseSnapshot == null) return;
        int[] dst = shapeBaseSnapshot.clone();
        int width = effectiveWidth(face);
        int height = effectiveHeight(face);
        if (rectangle) {
            drawRectWithSymmetry(dst, resolutionSize(), width, height, x0, y0, x1, y1, currentColorArgb());
        } else {
            drawLineWithSymmetry(dst, resolutionSize(), width, height, x0, y0, x1, y1, currentColorArgb());
        }
        PaintFace slot = storageFace(face);
        facePixels.put(slot, dst);
        customizedFaces.add(slot);
        markAffectedFacesDirty(face);
    }

    public PaintFace activeFace() { return activeFace; }

    public PaintFace strokeFace() { return strokeFace; }

    public boolean isFaceCustomized(PaintFace face) {
        return face != null && customizedFaces.contains(face);
    }

    public Set<PaintFace> customizedFaces() {
        return Collections.unmodifiableSet(EnumSet.copyOf(customizedFaces));
    }

    public int[] rawFacePixels(PaintFace face) {
        PaintFace f = face != null ? face : PaintFace.FRONT;
        return facePixels.get(f).clone();
    }

    public Set<PaintFace> peekDirtyFaces() {
        return dirtyFaces.isEmpty() ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(dirtyFaces));
    }

    @Override
    public final boolean consumeTextureChanges() {
        if (dirtyFaces.isEmpty()) return false;
        dirtyFaces.clear();
        return true;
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

    protected final Set<PaintFace> copyCustomized() {
        return customizedFaces.isEmpty() ? EnumSet.noneOf(PaintFace.class) : EnumSet.copyOf(customizedFaces);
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

    protected final void drawLineWithSymmetry(int[] dst, int stride, int effW, int effH,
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

    protected final void drawRectWithSymmetry(int[] dst, int stride, int effW, int effH,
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

    protected static void floodFillPixels(int[] pixels, int stride, int width, int height,
                                          int sx, int sy, int replacement) {
        int start = sy * stride + sx;
        int target = pixels[start];
        if (target == replacement) return;
        // Recolor on enqueue so each pixel visits the primitive queue at most once.
        int[] queue = new int[width * height];
        queue[0] = start;
        pixels[start] = replacement;
        int end = 1;
        for (int head = 0; head < end; head++) {
            int index = queue[head];
            int x = index % stride;
            int y = index / stride;
            if (x > 0 && pixels[index - 1] == target) {
                pixels[index - 1] = replacement;
                queue[end++] = index - 1;
            }
            if (x + 1 < width && pixels[index + 1] == target) {
                pixels[index + 1] = replacement;
                queue[end++] = index + 1;
            }
            if (y > 0 && pixels[index - stride] == target) {
                pixels[index - stride] = replacement;
                queue[end++] = index - stride;
            }
            if (y + 1 < height && pixels[index + stride] == target) {
                pixels[index + stride] = replacement;
                queue[end++] = index + stride;
            }
        }
    }
}
