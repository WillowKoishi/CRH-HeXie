package willow.train.hexie.ui.paint;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import willow.train.hexie.core.paint.FreePaintRoofConfig;
import willow.train.hexie.core.paint.FreePaintRoofGeometry;
import willow.train.hexie.core.paint.RoofPaintSlot;

/**
 * Interactive 3D pixel-painting viewport for Free Paint Roof (随心涂·车棚).
 * Pure Mojang/JOML/OpenGL UI component (strictly Rule A5 compliant, zero {@code dev.hexie.renderer.*}).
 * Supports 360° orbit, pan, zoom, smooth camera zone presets, AC-cutout preview, 1x1x1 block wireframe,
 * and exact orthographic ray-triangle picking across all 9 split surface slots.
 */
final class FreePaintRoof3DViewport implements AutoCloseable {
    record PickHit(RoofPaintSlot slot, int px, int py, double u, double v) {}

    private static final float MIN_ZOOM = 0.55f;
    private static final float MAX_ZOOM = 6.0f;
    private static final double SNAP_DURATION_MS = 260.0;
    static final float PIVOT_X = 0.5f;
    static final float PIVOT_Z = 0.22f;

    private static final class SlotGpuTex {
        int size;
        DynamicTexture texture;
        ResourceLocation location;
        boolean dirty = true;

        void close() {
            var mc = Minecraft.getInstance();
            var tm = mc != null ? mc.getTextureManager() : null;
            if (tm != null && location != null) {
                tm.release(location);
            } else if (texture != null) {
                texture.close();
            }
            texture = null;
            location = null;
            size = 0;
            dirty = true;
        }
    }

    private final Map<RoofPaintSlot, SlotGpuTex> textures = new EnumMap<>(RoofPaintSlot.class);
    private DynamicTexture solidWhiteTex;
    private ResourceLocation solidWhiteLoc;

    // Camera orbit state (canonical roof uses Direction.SOUTH: outer wall faces +Z, extends inward to -Z)
    private float yaw = 34.0f;
    private float pitch = 22.0f;
    private float zoom = 0.92f;
    private float panX = 0.0f;
    private float panY = 0.0f;

    private boolean snapping = false;
    private long snapStartMs = 0L;
    private float fromYaw, fromPitch, fromZoom, fromPanX, fromPanY;
    private float toYaw, toPitch, toZoom, toPanX, toPanY;

    private boolean shadingEnabled = true;

    private int lastScreenX0, lastScreenY0, lastScreenX1, lastScreenY1;
    private float lastTargetScreenX, lastTargetScreenY, lastTargetScreenScale;
    private boolean hasValidTarget = false;
    private final Matrix4f lastModelTransform = new Matrix4f();
    private final Matrix4f lastInvModelTransform = new Matrix4f();
    private boolean hasValidMatrix = false;

    FreePaintRoof3DViewport() {
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            textures.put(slot, new SlotGpuTex());
        }
    }

    void markSlotDirty(RoofPaintSlot slot) {
        if (slot == null) return;
        SlotGpuTex gpu = textures.get(slot);
        if (gpu != null) gpu.dirty = true;
    }

    void markAllDirty() {
        for (SlotGpuTex gpu : textures.values()) {
            gpu.dirty = true;
        }
    }

    boolean isShadingEnabled() {
        return shadingEnabled;
    }

    void toggleShading() {
        shadingEnabled = !shadingEnabled;
    }

    float yaw() {
        return yaw;
    }

    float pitch() {
        return pitch;
    }

    boolean hasValidTarget() {
        return hasValidTarget;
    }

    float lastTargetScreenX() {
        return lastTargetScreenX;
    }

    float lastTargetScreenY() {
        return lastTargetScreenY;
    }

    float lastTargetScreenScale() {
        return lastTargetScreenScale;
    }

    /** Projects a model-space unit axis vector (ax, ay, az) into normalized 2D GUI screen direction. */
    float[] projectAxisScreenDir(float ax, float ay, float az) {
        if (!hasValidMatrix) return new float[]{ax, -ay};
        Vector3f p0 = lastModelTransform.transformPosition(new Vector3f(0.5f, 0.5f, 0.5f));
        Vector3f p1 = lastModelTransform.transformPosition(new Vector3f(0.5f + ax, 0.5f + ay, 0.5f + az));
        float sx = p1.x - p0.x;
        float sy = p1.y - p0.y;
        float len = (float) Math.hypot(sx, sy);
        if (len < 1e-4f) return new float[]{0f, 0f};
        return new float[]{sx / len, sy / len};
    }

    static float pivotY(FreePaintRoofConfig cfg) {
        if (cfg == null) cfg = FreePaintRoofConfig.DEFAULT;
        return 0.52f + ((cfg.wallHeight() - 5.0f) * 0.5f + cfg.verticalOffset()) / 16.0f;
    }

    @Nullable
    ResourceLocation slotTextureLocation(RoofPaintSlot slot) {
        if (slot == null) return solidWhiteLoc;
        SlotGpuTex gpu = textures.get(slot);
        return gpu != null && gpu.location != null ? gpu.location : solidWhiteLoc;
    }

    @Nullable
    ResourceLocation solidWhiteLocation() {
        return solidWhiteLoc;
    }

    float quadShade(float nx, float ny, float nz) {
        return computeShade(nx, ny, nz);
    }

    /**
     * Pre-computes the exact target screen coordinates and uploads all 9 GPU slot textures before
     * the Genie window effect starts, so the entrance fly-in lands pixel-perfectly on the 3D viewport.
     */
    void prepareTargetForEntrance(int screenWinX, int screenWinY, float uiScale,
                                  int vx, int vy, int vw, int vh,
                                  FreePaintRoofConfig cfg,
                                  Function<RoofPaintSlot, int[]> pixelProvider) {
        tickSnap();
        ensureTextures(cfg.resolution().size(), pixelProvider);
        float baseScale = Math.min(vw, vh - 10) * 0.44f;
        float scale = baseScale * zoom;
        float centerX = vx + vw * 0.5f + panX;
        float centerY = vy + (vh - 6) * 0.5f + panY;
        this.lastTargetScreenX = screenWinX + centerX * uiScale;
        this.lastTargetScreenY = screenWinY + centerY * uiScale;
        this.lastTargetScreenScale = scale * uiScale;
        this.hasValidTarget = true;
    }

    void orbit(double dx, double dy) {
        snapping = false;
        yaw = wrapDeg(yaw + (float) (dx * 0.72));
        pitch = Mth.clamp(pitch + (float) (dy * 0.62), -88.0f, 88.0f);
    }

    void pan(double dx, double dy) {
        snapping = false;
        panX = Mth.clamp(panX + (float) dx, -140.0f, 140.0f);
        panY = Mth.clamp(panY + (float) dy, -140.0f, 140.0f);
    }

    void zoom(double delta) {
        snapping = false;
        float factor = delta > 0 ? 1.16f : (1.0f / 1.16f);
        zoom = Mth.clamp(zoom * factor, MIN_ZOOM, MAX_ZOOM);
    }

    void snapIsoReset() {
        startSnap(34.0f, 22.0f, 0.92f, 0.0f, 0.0f);
    }

    void snapToWallOuter() {
        startSnap(8.0f, 6.0f, 1.25f, 0.0f, 12.0f);
    }

    void snapToWallInner() {
        startSnap(172.0f, -6.0f, 1.25f, 0.0f, 10.0f);
    }

    void snapToEaveOuter() {
        startSnap(18.0f, 26.0f, 1.25f, 0.0f, 2.0f);
    }

    void snapToCeilingInner() {
        startSnap(158.0f, -42.0f, 0.96f, 0.0f, -4.0f);
    }

    void snapToAcDeck() {
        startSnap(18.0f, 68.0f, 0.95f, 0.0f, -2.0f);
    }

    void snapToCrown() {
        startSnap(24.0f, 54.0f, 0.96f, 0.0f, -6.0f);
    }

    private void startSnap(float tYaw, float tPitch, float tZoom, float tPanX, float tPanY) {
        fromYaw = yaw;
        fromPitch = pitch;
        fromZoom = zoom;
        fromPanX = panX;
        fromPanY = panY;
        float diff = Mth.wrapDegrees(tYaw - yaw);
        toYaw = yaw + diff;
        toPitch = tPitch;
        toZoom = tZoom;
        toPanX = tPanX;
        toPanY = tPanY;
        snapStartMs = System.currentTimeMillis();
        snapping = true;
    }

    private void tickSnap() {
        if (!snapping) return;
        double t = (System.currentTimeMillis() - snapStartMs) / SNAP_DURATION_MS;
        if (t >= 1.0) {
            yaw = wrapDeg(toYaw);
            pitch = toPitch;
            zoom = toZoom;
            panX = toPanX;
            panY = toPanY;
            snapping = false;
            return;
        }
        float ease = (float) (1.0 - Math.pow(1.0 - t, 3.0));
        yaw = wrapDeg(Mth.lerp(ease, fromYaw, toYaw));
        pitch = Mth.lerp(ease, fromPitch, toPitch);
        zoom = Mth.lerp(ease, fromZoom, toZoom);
        panX = Mth.lerp(ease, fromPanX, toPanX);
        panY = Mth.lerp(ease, fromPanY, toPanY);
    }

    private static float wrapDeg(float deg) {
        float w = deg % 360.0f;
        if (w > 180.0f) w -= 360.0f;
        if (w < -180.0f) w += 360.0f;
        return w;
    }

    private void ensureTextures(int resSize, Function<RoofPaintSlot, int[]> pixelProvider) {
        var mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null) return;
        if (solidWhiteTex == null) {
            NativeImage wImg = new NativeImage(NativeImage.Format.RGBA, 1, 1, false);
            wImg.setPixelRGBA(0, 0, 0xFFFFFFFF);
            solidWhiteTex = new DynamicTexture(wImg);
            solidWhiteLoc = ResourceLocation.fromNamespaceAndPath("hexie", "free_paint_roof_3d/solid_white");
            mc.getTextureManager().register(solidWhiteLoc, solidWhiteTex);
        }
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            SlotGpuTex gpu = textures.get(slot);
            if (!gpu.dirty && gpu.texture != null && gpu.size == resSize) continue;
            int[] pixels = pixelProvider.apply(slot);
            if (pixels == null || pixels.length < resSize * resSize) continue;

            if (gpu.texture == null || gpu.size != resSize) {
                gpu.close();
                NativeImage img = new NativeImage(NativeImage.Format.RGBA, resSize, resSize, false);
                writeArgbToNativeImage(img, resSize, pixels);
                gpu.texture = new DynamicTexture(img);
                gpu.texture.bind();
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
                gpu.location = ResourceLocation.fromNamespaceAndPath("hexie",
                        "free_paint_roof_3d/" + slot.name().toLowerCase(Locale.ROOT));
                mc.getTextureManager().register(gpu.location, gpu.texture);
                gpu.size = resSize;
            } else {
                NativeImage img = gpu.texture.getPixels();
                if (img != null) {
                    writeArgbToNativeImage(img, resSize, pixels);
                    gpu.texture.upload();
                    gpu.texture.bind();
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                }
            }
            gpu.dirty = false;
        }
    }

    private static void writeArgbToNativeImage(NativeImage img, int size, int[] argb) {
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int c = argb[y * size + x];
                int a = (c >>> 24) & 0xFF;
                int r = (c >>> 16) & 0xFF;
                int g = (c >>> 8) & 0xFF;
                int b = c & 0xFF;
                if (a < 255) {
                    int bg = ((x + y) & 1) == 0 ? 0xC8 : 0xA2;
                    r = (r * a + bg * (255 - a)) / 255;
                    g = (g * a + bg * (255 - a)) / 255;
                    b = (b * a + bg * (255 - a)) / 255;
                    a = 255;
                }
                img.setPixelRGBA(x, y, (a << 24) | (b << 16) | (g << 8) | r);
            }
        }
    }

    void render(GuiGraphics gui, int vx, int vy, int vw, int vh,
                FreePaintRoofConfig cfg, boolean previewAcCutout,
                boolean showGrid, RoofPaintSlot.Zone highlightZone, @Nullable PickHit hovered,
                boolean hideBody,
                Function<RoofPaintSlot, int[]> pixelProvider) {
        tickSnap();
        int resSize = cfg.resolution().size();
        ensureTextures(resSize, pixelProvider);

        gui.fillGradient(vx, vy, vx + vw, vy + vh, 0xFF1D2430, 0xFF12161E);
        gui.flush();

        Matrix4f outerPose = gui.pose().last().pose();
        Vector3f pMin = outerPose.transformPosition(new Vector3f(vx + 1, vy + 1, 0.0f));
        Vector3f pMax = outerPose.transformPosition(new Vector3f(vx + vw - 1, vy + vh - 1, 0.0f));
        this.lastScreenX0 = (int) Math.floor(Math.min(pMin.x, pMax.x));
        this.lastScreenY0 = (int) Math.floor(Math.min(pMin.y, pMax.y));
        this.lastScreenX1 = (int) Math.ceil(Math.max(pMin.x, pMax.x));
        this.lastScreenY1 = (int) Math.ceil(Math.max(pMin.y, pMax.y));

        float baseScale = Math.min(vw, vh - 10) * 0.44f;
        float scale = baseScale * zoom;
        float centerX = vx + vw * 0.5f + panX;
        float centerY = vy + (vh - 6) * 0.5f + panY;

        Vector3f targetOrigin = outerPose.transformPosition(new Vector3f(centerX, centerY, 0.0f));
        Vector3f targetUnit = outerPose.transformPosition(new Vector3f(centerX + 1.0f, centerY, 0.0f));
        float outerScale = (float) Math.hypot(targetUnit.x - targetOrigin.x, targetUnit.y - targetOrigin.y);
        if (outerScale < 0.01f) outerScale = 1.0f;
        this.lastTargetScreenX = targetOrigin.x;
        this.lastTargetScreenY = targetOrigin.y;
        this.lastTargetScreenScale = scale * outerScale;
        this.hasValidTarget = true;

        float pY = pivotY(cfg);
        Matrix4f modelMat = new Matrix4f(outerPose)
                .translate(centerX, centerY, 460.0f)
                .scale(scale, -scale, scale)
                .rotateX((float) Math.toRadians(pitch))
                .rotateY((float) Math.toRadians(yaw))
                .translate(-PIVOT_X, -pY, -PIVOT_Z);

        lastModelTransform.set(modelMat);
        try {
            lastInvModelTransform.set(modelMat).invert();
            hasValidMatrix = true;
        } catch (RuntimeException ignored) {
            hasValidMatrix = false;
        }

        if (hideBody) {
            return;
        }

        gui.enableScissor(lastScreenX0, lastScreenY0, lastScreenX1, lastScreenY1);
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();

        List<FreePaintRoofGeometry.Quad> quads = FreePaintRoofGeometry.buildQuads(Direction.SOUTH, cfg, previewAcCutout);
        int edgeRgb = cfg.edgeColorRgb();
        int gutterRgb = cfg.gutterColorRgb();

        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        for (var q : quads) {
            ResourceLocation texLoc;
            float cr = 1.0f, cg = 1.0f, cb = 1.0f;
            if (q.kind() == FreePaintRoofGeometry.QuadKind.SLOT_TEXTURE && q.slot() != null) {
                SlotGpuTex gpu = textures.get(q.slot());
                texLoc = gpu != null ? gpu.location : solidWhiteLoc;
            } else if (q.kind() == FreePaintRoofGeometry.QuadKind.GUTTER_SOLID) {
                texLoc = solidWhiteLoc;
                cr = ((gutterRgb >>> 16) & 0xFF) / 255.0f;
                cg = ((gutterRgb >>> 8) & 0xFF) / 255.0f;
                cb = (gutterRgb & 0xFF) / 255.0f;
            } else {
                texLoc = solidWhiteLoc;
                cr = ((edgeRgb >>> 16) & 0xFF) / 255.0f;
                cg = ((edgeRgb >>> 8) & 0xFF) / 255.0f;
                cb = (edgeRgb & 0xFF) / 255.0f;
            }
            if (texLoc == null) continue;

            float shade = computeShade(q.nx(), q.ny(), q.nz());
            int r = Mth.clamp((int) (cr * shade * 255.0f), 0, 255);
            int g = Mth.clamp((int) (cg * shade * 255.0f), 0, 255);
            int b = Mth.clamp((int) (cb * shade * 255.0f), 0, 255);

            RenderSystem.setShaderTexture(0, texLoc);
            try (ByteBufferBuilder mem = new ByteBufferBuilder(256)) {
                BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
                bb.addVertex(modelMat, q.x0(), q.y0(), q.z0()).setUv(q.u0(), q.v0()).setColor(r, g, b, 255);
                bb.addVertex(modelMat, q.x1(), q.y1(), q.z1()).setUv(q.u1(), q.v1()).setColor(r, g, b, 255);
                bb.addVertex(modelMat, q.x2(), q.y2(), q.z2()).setUv(q.u2(), q.v2()).setColor(r, g, b, 255);
                bb.addVertex(modelMat, q.x3(), q.y3(), q.z3()).setUv(q.u3(), q.v3()).setColor(r, g, b, 255);
                var meshData = bb.build();
                if (meshData != null) BufferUploader.drawWithShader(meshData);
            }
        }

        // Draw 1x1x1 unit block reference box + hovered pixel highlight + optional zone outline
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.depthMask(false);
        drawUnitBlockWireframe(modelMat);
        if (showGrid && hovered != null) {
            drawHoveredPixelOverlay(modelMat, quads, resSize, hovered);
        }
        if (highlightZone != null) {
            drawZoneAccentOutline(modelMat, quads, highlightZone);
        }

        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableDepthTest();
        RenderSystem.disableBlend();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        gui.disableScissor();
    }

    private float computeShade(float nx, float ny, float nz) {
        if (!shadingEnabled) return 1.0f;
        // Soft studio key + fill light
        float l1 = Math.max(0.0f, nx * 0.35f + ny * 0.78f + nz * 0.52f);
        float l2 = Math.max(0.0f, -nx * 0.45f - ny * 0.35f - nz * 0.45f);
        return Mth.clamp(0.68f + l1 * 0.32f + l2 * 0.14f, 0.62f, 1.0f);
    }

    private static void drawUnitBlockWireframe(Matrix4f mat) {
        try (ByteBufferBuilder mem = new ByteBufferBuilder(1024)) {
            BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
            int r = 135, g = 185, b = 235, a = 78;
            addLine(bb, mat, 0, 0, 0, 1, 0, 0, r, g, b, a);
            addLine(bb, mat, 1, 0, 0, 1, 0, 1, r, g, b, a);
            addLine(bb, mat, 1, 0, 1, 0, 0, 1, r, g, b, a);
            addLine(bb, mat, 0, 0, 1, 0, 0, 0, r, g, b, a);

            addLine(bb, mat, 0, 1, 0, 1, 1, 0, r, g, b, a);
            addLine(bb, mat, 1, 1, 0, 1, 1, 1, r, g, b, a);
            addLine(bb, mat, 1, 1, 1, 0, 1, 1, r, g, b, a);
            addLine(bb, mat, 0, 1, 1, 0, 1, 0, r, g, b, a);

            addLine(bb, mat, 0, 0, 0, 0, 1, 0, r, g, b, a);
            addLine(bb, mat, 1, 0, 0, 1, 1, 0, r, g, b, a);
            addLine(bb, mat, 1, 0, 1, 1, 1, 1, r, g, b, a);
            addLine(bb, mat, 0, 0, 1, 0, 1, 1, r, g, b, a);
            var data = bb.build();
            if (data != null) BufferUploader.drawWithShader(data);
        }
    }

    private static void drawZoneAccentOutline(Matrix4f mat, List<FreePaintRoofGeometry.Quad> quads,
                                              RoofPaintSlot.Zone zone) {
        int r, g, b;
        switch (zone) {
            case WALL -> { r = 245; g = 92; b = 86; }
            case EAVE -> { r = 245; g = 185; b = 62; }
            default -> { r = 72; g = 168; b = 255; }
        }
        try (ByteBufferBuilder mem = new ByteBufferBuilder(2048)) {
            BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
            boolean any = false;
            for (var q : quads) {
                if (q.zone() != zone || q.kind() != FreePaintRoofGeometry.QuadKind.SLOT_TEXTURE) continue;
                float eps = 0.002f;
                float ox = q.nx() * eps, oy = q.ny() * eps, oz = q.nz() * eps;
                addLine(bb, mat, q.x0() + ox, q.y0() + oy, q.z0() + oz, q.x1() + ox, q.y1() + oy, q.z1() + oz, r, g, b, 115);
                addLine(bb, mat, q.x2() + ox, q.y2() + oy, q.z2() + oz, q.x3() + ox, q.y3() + oy, q.z3() + oz, r, g, b, 115);
                any = true;
            }
            if (any) {
                var data = bb.build();
                if (data != null) BufferUploader.drawWithShader(data);
            }
        }
    }

    private static void drawHoveredPixelOverlay(Matrix4f mat, List<FreePaintRoofGeometry.Quad> quads,
                                                int resSize, PickHit hit) {
        double uMin = hit.px() / (double) resSize;
        double uMax = (hit.px() + 1) / (double) resSize;
        double vMin = hit.py() / (double) resSize;
        double vMax = (hit.py() + 1) / (double) resSize;

        for (var q : quads) {
            if (q.slot() != hit.slot()) continue;
            float qVMin = Math.min(q.v0(), q.v1());
            float qVMax = Math.max(q.v0(), q.v1());
            if (hit.v() < qVMin - 1e-4 || hit.v() > qVMax + 1e-4) continue;
            double sv0 = Mth.clamp((vMin - q.v0()) / (q.v1() - q.v0()), 0.0, 1.0);
            double sv1 = Mth.clamp((vMax - q.v0()) / (q.v1() - q.v0()), 0.0, 1.0);
            double su0 = Mth.clamp((uMin - q.u0()) / (q.u3() - q.u0()), 0.0, 1.0);
            double su1 = Mth.clamp((uMax - q.u0()) / (q.u3() - q.u0()), 0.0, 1.0);

            float[] a = bilerp(q, su0, sv0, 0.004f);
            float[] b = bilerp(q, su0, sv1, 0.004f);
            float[] c = bilerp(q, su1, sv1, 0.004f);
            float[] d = bilerp(q, su1, sv0, 0.004f);

            try (ByteBufferBuilder mem = new ByteBufferBuilder(256)) {
                BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
                addLine(bb, mat, a[0], a[1], a[2], b[0], b[1], b[2], 255, 255, 255, 235);
                addLine(bb, mat, b[0], b[1], b[2], c[0], c[1], c[2], 255, 255, 255, 235);
                addLine(bb, mat, c[0], c[1], c[2], d[0], d[1], d[2], 255, 255, 255, 235);
                addLine(bb, mat, d[0], d[1], d[2], a[0], a[1], a[2], 255, 255, 255, 235);
                var data = bb.build();
                if (data != null) BufferUploader.drawWithShader(data);
            }
            break;
        }
    }

    private static float[] bilerp(FreePaintRoofGeometry.Quad q, double su, double sv, float normalBias) {
        float x0 = Mth.lerp((float) su, q.x0(), q.x3());
        float y0 = Mth.lerp((float) su, q.y0(), q.y3());
        float z0 = Mth.lerp((float) su, q.z0(), q.z3());
        float x1 = Mth.lerp((float) su, q.x1(), q.x2());
        float y1 = Mth.lerp((float) su, q.y1(), q.y2());
        float z1 = Mth.lerp((float) su, q.z1(), q.z2());
        return new float[]{
                Mth.lerp((float) sv, x0, x1) + q.nx() * normalBias,
                Mth.lerp((float) sv, y0, y1) + q.ny() * normalBias,
                Mth.lerp((float) sv, z0, z1) + q.nz() * normalBias
        };
    }

    private static void addLine(BufferBuilder bb, Matrix4f mat,
                                float x0, float y0, float z0,
                                float x1, float y1, float z1,
                                int r, int g, int b, int a) {
        bb.addVertex(mat, x0, y0, z0).setColor(r, g, b, a);
        bb.addVertex(mat, x1, y1, z1).setColor(r, g, b, a);
    }

    /**
     * Exact orthographic ray-triangle picking against all textured roof quads at raw screen coordinates {@code (screenX, screenY)}.
     */
    @Nullable
    PickHit pick(double screenX, double screenY, FreePaintRoofConfig cfg, boolean previewAcCutout) {
        if (!hasValidMatrix) return null;
        if (screenX < lastScreenX0 || screenX > lastScreenX1 || screenY < lastScreenY0 || screenY > lastScreenY1) {
            return null;
        }
        // In MC GUI orthographic projection, screen +Z points INTO the screen? No, near=+2000 (front), far=-2000 (back)
        // or vice versa: let's cast ray from z = +2000 toward z = -2000 (same convention as FreePaint3DViewport!)
        Vector3f origin = lastInvModelTransform.transformPosition(new Vector3f((float) screenX, (float) screenY, 1500.0f));
        Vector3f target = lastInvModelTransform.transformPosition(new Vector3f((float) screenX, (float) screenY, -500.0f));
        Vector3f dir = new Vector3f(target).sub(origin);
        float len = dir.length();
        if (len < 1e-6f) return null;
        dir.div(len);

        List<FreePaintRoofGeometry.Quad> quads = FreePaintRoofGeometry.buildQuads(Direction.SOUTH, cfg, previewAcCutout);
        int resSize = cfg.resolution().size();

        float bestT = Float.MAX_VALUE;
        PickHit bestHit = null;

        for (var q : quads) {
            // Test both triangles of every quad (including solid caps so occluded back surfaces cannot be painted through!)
            float[] hitA = intersectTri(origin, dir,
                    q.x0(), q.y0(), q.z0(),
                    q.x1(), q.y1(), q.z1(),
                    q.x2(), q.y2(), q.z2());
            if (hitA != null && hitA[0] < bestT) {
                bestT = hitA[0];
                bestHit = toPickHit(q, resSize,
                        (1.0f - hitA[1] - hitA[2]) * q.u0() + hitA[1] * q.u1() + hitA[2] * q.u2(),
                        (1.0f - hitA[1] - hitA[2]) * q.v0() + hitA[1] * q.v1() + hitA[2] * q.v2());
            }
            float[] hitB = intersectTri(origin, dir,
                    q.x0(), q.y0(), q.z0(),
                    q.x2(), q.y2(), q.z2(),
                    q.x3(), q.y3(), q.z3());
            if (hitB != null && hitB[0] < bestT) {
                bestT = hitB[0];
                bestHit = toPickHit(q, resSize,
                        (1.0f - hitB[1] - hitB[2]) * q.u0() + hitB[1] * q.u2() + hitB[2] * q.u3(),
                        (1.0f - hitB[1] - hitB[2]) * q.v0() + hitB[1] * q.v2() + hitB[2] * q.v3());
            }
        }
        return bestHit;
    }

    @Nullable
    private static PickHit toPickHit(FreePaintRoofGeometry.Quad q, int resSize, double u, double v) {
        if (q.kind() != FreePaintRoofGeometry.QuadKind.SLOT_TEXTURE || q.slot() == null) {
            return null;
        }
        int px = Mth.clamp((int) Math.floor(u * resSize), 0, resSize - 1);
        int py = Mth.clamp((int) Math.floor(v * resSize), 0, resSize - 1);
        return new PickHit(q.slot(), px, py, u, v);
    }

    /** Möller-Trumbore ray-triangle intersection returning {t, b1, b2} or null. */
    @Nullable
    private static float[] intersectTri(Vector3f orig, Vector3f dir,
                                        float ax, float ay, float az,
                                        float bx, float by, float bz,
                                        float cx, float cy, float cz) {
        float e1x = bx - ax, e1y = by - ay, e1z = bz - az;
        float e2x = cx - ax, e2y = cy - ay, e2z = cz - az;
        float px = dir.y * e2z - dir.z * e2y;
        float py = dir.z * e2x - dir.x * e2z;
        float pz = dir.x * e2y - dir.y * e2x;
        float det = e1x * px + e1y * py + e1z * pz;
        if (Math.abs(det) < 1e-7f) return null;
        float invDet = 1.0f / det;
        float tx = orig.x - ax, ty = orig.y - ay, tz = orig.z - az;
        float u = (tx * px + ty * py + tz * pz) * invDet;
        if (u < -1e-4f || u > 1.0001f) return null;
        float qx = ty * e1z - tz * e1y;
        float qy = tz * e1x - tx * e1z;
        float qz = tx * e1y - ty * e1x;
        float v = (dir.x * qx + dir.y * qy + dir.z * qz) * invDet;
        if (v < -1e-4f || u + v > 1.0001f) return null;
        float t = (e2x * qx + e2y * qy + e2z * qz) * invDet;
        if (t < 0.0f) return null;
        return new float[]{t, Math.max(0.0f, u), Math.max(0.0f, v)};
    }

    @Override
    public void close() {
        for (SlotGpuTex gpu : textures.values()) {
            gpu.close();
        }
        var mc = Minecraft.getInstance();
        var tm = mc != null ? mc.getTextureManager() : null;
        if (tm != null && solidWhiteLoc != null) {
            tm.release(solidWhiteLoc);
        } else if (solidWhiteTex != null) {
            solidWhiteTex.close();
        }
        solidWhiteTex = null;
        solidWhiteLoc = null;
    }
}
