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
import willow.train.hexie.core.paint.FreePaintOmniConfig;
import willow.train.hexie.core.paint.FreePaintOmniGeometry;
import willow.train.hexie.core.paint.PaintFace;

/**
 * Interactive 3D pixel-painting viewport for Free Paint Omni Block (随心涂·万象方块).
 * Pure Mojang/JOML/OpenGL UI component (Rule A5 compliant).
 * Renders the custom-size/custom-offset 6-face cuboid, a 1x1x1 unit block wireframe,
 * an RGB 3-axis gizmo at the block origin, active-face highlight, and exact ray-triangle pixel picking.
 */
final class FreePaintOmni3DViewport implements AutoCloseable {
    record PickHit(PaintFace face, int px, int py, double u, double v) {}

    private static final float MIN_ZOOM = 0.42f;
    private static final float MAX_ZOOM = 6.0f;
    private static final double SNAP_DURATION_MS = 260.0;

    private static final class FaceGpuTex {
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

    private final Map<PaintFace, FaceGpuTex> textures = new EnumMap<>(PaintFace.class);

    private float yaw = -32.0f;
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

    FreePaintOmni3DViewport() {
        for (PaintFace f : PaintFace.values()) {
            textures.put(f, new FaceGpuTex());
        }
    }

    void markFaceDirty(PaintFace face) {
        if (face == null) return;
        FaceGpuTex gpu = textures.get(face);
        if (gpu != null) gpu.dirty = true;
    }

    void markAllDirty() {
        for (FaceGpuTex gpu : textures.values()) gpu.dirty = true;
    }

    boolean isShadingEnabled() {
        return shadingEnabled;
    }

    void toggleShading() {
        shadingEnabled = !shadingEnabled;
    }

    float yaw() { return yaw; }
    float pitch() { return pitch; }
    boolean hasValidTarget() { return hasValidTarget; }
    float lastTargetScreenX() { return lastTargetScreenX; }
    float lastTargetScreenY() { return lastTargetScreenY; }
    float lastTargetScreenScale() { return lastTargetScreenScale; }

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

    @Nullable
    ResourceLocation faceTextureLocation(PaintFace face) {
        FaceGpuTex gpu = textures.get(face);
        return gpu != null ? gpu.location : null;
    }

    static float faceShade(PaintFace face) {
        return switch (face) {
            case TOP -> 1.00f;
            case FRONT -> 0.96f;
            case LEFT, RIGHT -> 0.86f;
            case BACK -> 0.82f;
            case BOTTOM -> 0.72f;
        };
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
        startSnap(-32.0f, 22.0f, 0.92f, 0.0f, 0.0f);
    }

    void snapToFace(PaintFace face) {
        switch (face) {
            case FRONT -> startSnap(0.0f, 0.0f, 1.05f, 0.0f, 0.0f);
            case BACK -> startSnap(180.0f, 0.0f, 1.05f, 0.0f, 0.0f);
            case RIGHT -> startSnap(-90.0f, 0.0f, 1.05f, 0.0f, 0.0f);
            case LEFT -> startSnap(90.0f, 0.0f, 1.05f, 0.0f, 0.0f);
            case TOP -> startSnap(0.0f, 82.0f, 1.05f, 0.0f, 0.0f);
            case BOTTOM -> startSnap(0.0f, -82.0f, 1.05f, 0.0f, 0.0f);
        }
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

    private float computeAutoFitScale(int vw, int vh, FreePaintOmniConfig cfg) {
        float maxSpan = Math.max(16.0f, Math.max(cfg.sizeX(), Math.max(cfg.sizeY(), cfg.sizeZ()))) / 16.0f;
        float maxOff = Math.max(Math.abs(cfg.offsetX()), Math.max(Math.abs(cfg.offsetY()), Math.abs(cfg.offsetZ()))) / 16.0f;
        float extent = Math.max(1.0f, maxSpan * 0.65f + maxOff * 0.45f);
        return (Math.min(vw, vh - 10) * 0.50f / extent) * zoom;
    }

    void prepareTargetForEntrance(int screenWinX, int screenWinY, float uiScale,
                                  int vx, int vy, int vw, int vh,
                                  FreePaintOmniConfig cfg,
                                  Function<PaintFace, int[]> pixelProvider) {
        tickSnap();
        ensureTextures(cfg.resolution().size(), pixelProvider);
        float scale = computeAutoFitScale(vw, vh, cfg);
        float centerX = vx + vw * 0.5f + panX;
        float centerY = vy + (vh - 6) * 0.5f + panY;
        this.lastTargetScreenX = screenWinX + centerX * uiScale;
        this.lastTargetScreenY = screenWinY + centerY * uiScale;
        this.lastTargetScreenScale = scale * uiScale;
        this.hasValidTarget = true;
    }

    private void ensureTextures(int resSize, Function<PaintFace, int[]> pixelProvider) {
        var mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null) return;
        for (PaintFace face : PaintFace.values()) {
            FaceGpuTex gpu = textures.get(face);
            if (!gpu.dirty && gpu.texture != null && gpu.size == resSize) continue;
            int[] pixels = pixelProvider.apply(face);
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
                        "free_paint_omni_3d/" + face.name().toLowerCase(Locale.ROOT));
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
                FreePaintOmniConfig cfg, boolean showGrid,
                PaintFace activeFace, @Nullable PickHit hovered,
                boolean hideBody,
                Function<PaintFace, int[]> pixelProvider) {
        tickSnap();
        ensureTextures(cfg.resolution().size(), pixelProvider);

        gui.fillGradient(vx, vy, vx + vw, vy + vh, 0xFF1D2430, 0xFF12161E);
        gui.flush();

        Matrix4f outerPose = gui.pose().last().pose();
        Vector3f pMin = outerPose.transformPosition(new Vector3f(vx + 1, vy + 1, 0.0f));
        Vector3f pMax = outerPose.transformPosition(new Vector3f(vx + vw - 1, vy + vh - 1, 0.0f));
        this.lastScreenX0 = (int) Math.floor(Math.min(pMin.x, pMax.x));
        this.lastScreenY0 = (int) Math.floor(Math.min(pMin.y, pMax.y));
        this.lastScreenX1 = (int) Math.ceil(Math.max(pMin.x, pMax.x));
        this.lastScreenY1 = (int) Math.ceil(Math.max(pMin.y, pMax.y));

        float scale = computeAutoFitScale(vw, vh, cfg);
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

        Matrix4f modelMat = new Matrix4f(outerPose)
                .translate(centerX, centerY, 460.0f)
                .scale(scale, -scale, scale)
                .rotateX((float) Math.toRadians(pitch))
                .rotateY((float) Math.toRadians(yaw))
                .translate(-0.5f, -0.5f, -0.5f);

        lastModelTransform.set(modelMat);
        try {
            lastInvModelTransform.set(modelMat).invert();
            hasValidMatrix = true;
        } catch (RuntimeException ignored) {
            hasValidMatrix = false;
        }

        if (hideBody) return;

        gui.enableScissor(lastScreenX0, lastScreenY0, lastScreenX1, lastScreenY1);
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();

        List<FreePaintOmniGeometry.Quad> quads = FreePaintOmniGeometry.buildQuads(Direction.SOUTH, cfg);
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        for (var q : quads) {
            FaceGpuTex gpu = textures.get(q.face());
            if (gpu == null || gpu.location == null) continue;
            float shade = shadingEnabled ? faceShade(q.face()) : 1.0f;
            int c = Mth.clamp(Math.round(shade * 255.0f), 0, 255);
            RenderSystem.setShaderTexture(0, gpu.location);
            try (ByteBufferBuilder mem = new ByteBufferBuilder(256)) {
                BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
                bb.addVertex(modelMat, q.x0(), q.y0(), q.z0()).setUv(q.u0(), q.v0()).setColor(c, c, c, 255);
                bb.addVertex(modelMat, q.x1(), q.y1(), q.z1()).setUv(q.u1(), q.v1()).setColor(c, c, c, 255);
                bb.addVertex(modelMat, q.x2(), q.y2(), q.z2()).setUv(q.u2(), q.v2()).setColor(c, c, c, 255);
                bb.addVertex(modelMat, q.x3(), q.y3(), q.z3()).setUv(q.u3(), q.v3()).setColor(c, c, c, 255);
                var meshData = bb.build();
                if (meshData != null) BufferUploader.drawWithShader(meshData);
            }
        }

        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.depthMask(false);
        drawUnitBlockAndAxes(modelMat);
        if (activeFace != null) {
            drawActiveFaceOutline(modelMat, cfg, activeFace);
        }
        if (showGrid && hovered != null) {
            drawHoveredPixelOverlay(modelMat, quads, cfg.resolution().size(), hovered);
        }

        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableDepthTest();
        RenderSystem.disableBlend();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        gui.disableScissor();
    }

    private static void drawUnitBlockAndAxes(Matrix4f mat) {
        try (ByteBufferBuilder mem = new ByteBufferBuilder(1536)) {
            BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
            int r = 135, g = 185, b = 235, a = 82;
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

            // Subtle RGB 3-axis indicator at origin (0,0,0): +X red (W), +Y green (H), +Z blue (D)
            addLine(bb, mat, 0, 0, 0, 0.32f, 0, 0, 240, 82, 82, 220);
            addLine(bb, mat, 0, 0, 0, 0, 0.32f, 0, 82, 225, 115, 220);
            addLine(bb, mat, 0, 0, 0, 0, 0, 0.32f, 82, 165, 250, 220);
            var data = bb.build();
            if (data != null) BufferUploader.drawWithShader(data);
        }
    }

    private static void drawActiveFaceOutline(Matrix4f mat, FreePaintOmniConfig cfg, PaintFace face) {
        double[] c = FreePaintOmniGeometry.faceCorners(Direction.SOUTH, face, cfg);
        try (ByteBufferBuilder mem = new ByteBufferBuilder(512)) {
            BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
            int r = 72, g = 175, b = 255, a = 195;
            addLine(bb, mat, (float) c[0], (float) c[1], (float) c[2], (float) c[3], (float) c[4], (float) c[5], r, g, b, a);
            addLine(bb, mat, (float) c[3], (float) c[4], (float) c[5], (float) c[6], (float) c[7], (float) c[8], r, g, b, a);
            addLine(bb, mat, (float) c[6], (float) c[7], (float) c[8], (float) c[9], (float) c[10], (float) c[11], r, g, b, a);
            addLine(bb, mat, (float) c[9], (float) c[10], (float) c[11], (float) c[0], (float) c[1], (float) c[2], r, g, b, a);
            var data = bb.build();
            if (data != null) BufferUploader.drawWithShader(data);
        }
    }

    private static void drawHoveredPixelOverlay(Matrix4f mat, List<FreePaintOmniGeometry.Quad> quads,
                                                int resSize, PickHit hovered) {
        float targetU = (hovered.px() + 0.5f) / resSize;
        float targetV = (hovered.py() + 0.5f) / resSize;
        float du = 1.0f / resSize;
        float dv = 1.0f / resSize;
        float uMin = hovered.px() * du, uMax = uMin + du;
        float vMin = hovered.py() * dv, vMax = vMin + dv;

        for (var q : quads) {
            if (q.face() != hovered.face()) continue;
            float qU0 = Math.min(q.u0(), q.u2()), qU1 = Math.max(q.u0(), q.u2());
            float qV0 = Math.min(q.v0(), q.v2()), qV1 = Math.max(q.v0(), q.v2());
            if (targetU < qU0 - 1e-4f || targetU > qU1 + 1e-4f || targetV < qV0 - 1e-4f || targetV > qV1 + 1e-4f) {
                continue;
            }
            float spanU = Math.max(1e-5f, qU1 - qU0);
            float spanV = Math.max(1e-5f, qV1 - qV0);
            float fu0 = Mth.clamp((uMin - qU0) / spanU, 0.0f, 1.0f);
            float fu1 = Mth.clamp((uMax - qU0) / spanU, 0.0f, 1.0f);
            float fv0 = Mth.clamp((vMin - qV0) / spanV, 0.0f, 1.0f);
            float fv1 = Mth.clamp((vMax - qV0) / spanV, 0.0f, 1.0f);

            float[] p0 = bilerpQuad(q, fu0, fv0);
            float[] p1 = bilerpQuad(q, fu0, fv1);
            float[] p2 = bilerpQuad(q, fu1, fv1);
            float[] p3 = bilerpQuad(q, fu1, fv0);
            float eps = 0.002f;
            for (float[] p : new float[][]{p0, p1, p2, p3}) {
                p[0] += q.nx() * eps;
                p[1] += q.ny() * eps;
                p[2] += q.nz() * eps;
            }

            try (ByteBufferBuilder mem = new ByteBufferBuilder(256)) {
                BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
                addLine(bb, mat, p0[0], p0[1], p0[2], p1[0], p1[1], p1[2], 255, 255, 255, 235);
                addLine(bb, mat, p1[0], p1[1], p1[2], p2[0], p2[1], p2[2], 255, 255, 255, 235);
                addLine(bb, mat, p2[0], p2[1], p2[2], p3[0], p3[1], p3[2], 255, 255, 255, 235);
                addLine(bb, mat, p3[0], p3[1], p3[2], p0[0], p0[1], p0[2], 255, 255, 255, 235);
                var data = bb.build();
                if (data != null) BufferUploader.drawWithShader(data);
            }
        }
    }

    private static float[] bilerpQuad(FreePaintOmniGeometry.Quad q, float u, float v) {
        float topX = Mth.lerp(u, q.x0(), q.x3());
        float topY = Mth.lerp(u, q.y0(), q.y3());
        float topZ = Mth.lerp(u, q.z0(), q.z3());
        float botX = Mth.lerp(u, q.x1(), q.x2());
        float botY = Mth.lerp(u, q.y1(), q.y2());
        float botZ = Mth.lerp(u, q.z1(), q.z2());
        return new float[]{Mth.lerp(v, topX, botX), Mth.lerp(v, topY, botY), Mth.lerp(v, topZ, botZ)};
    }

    private static void addLine(BufferBuilder bb, Matrix4f mat,
                                float x0, float y0, float z0, float x1, float y1, float z1,
                                int r, int g, int b, int a) {
        bb.addVertex(mat, x0, y0, z0).setColor(r, g, b, a);
        bb.addVertex(mat, x1, y1, z1).setColor(r, g, b, a);
    }

    @Nullable
    PickHit pick(double screenMouseX, double screenMouseY, FreePaintOmniConfig cfg) {
        if (!hasValidMatrix) return null;
        if (screenMouseX < lastScreenX0 || screenMouseX > lastScreenX1
                || screenMouseY < lastScreenY0 || screenMouseY > lastScreenY1) {
            return null;
        }
        Vector3f o = lastInvModelTransform.transformPosition(new Vector3f((float) screenMouseX, (float) screenMouseY, 1000.0f));
        Vector3f e = lastInvModelTransform.transformPosition(new Vector3f((float) screenMouseX, (float) screenMouseY, -1000.0f));
        Vector3f dir = new Vector3f(e).sub(o).normalize();

        List<FreePaintOmniGeometry.Quad> quads = FreePaintOmniGeometry.buildQuads(Direction.SOUTH, cfg);
        int resSize = cfg.resolution().size();

        double bestT = Double.POSITIVE_INFINITY;
        PickHit best = null;

        for (var q : quads) {
            double[] h1 = rayTri(o, dir,
                    q.x0(), q.y0(), q.z0(), q.u0(), q.v0(),
                    q.x1(), q.y1(), q.z1(), q.u1(), q.v1(),
                    q.x2(), q.y2(), q.z2(), q.u2(), q.v2());
            if (h1 != null && h1[0] < bestT) {
                bestT = h1[0];
                best = toPickHit(q.face(), h1[1], h1[2], resSize, cfg);
            }
            double[] h2 = rayTri(o, dir,
                    q.x0(), q.y0(), q.z0(), q.u0(), q.v0(),
                    q.x2(), q.y2(), q.z2(), q.u2(), q.v2(),
                    q.x3(), q.y3(), q.z3(), q.u3(), q.v3());
            if (h2 != null && h2[0] < bestT) {
                bestT = h2[0];
                best = toPickHit(q.face(), h2[1], h2[2], resSize, cfg);
            }
        }
        return best;
    }

    private static PickHit toPickHit(PaintFace face, double u, double v, int resSize, FreePaintOmniConfig cfg) {
        double cu = Mth.clamp(u, 0.0, 0.999999);
        double cv = Mth.clamp(v, 0.0, 0.999999);
        int effW = FreePaintOmniGeometry.effectivePixelWidth(face, cfg);
        int effH = FreePaintOmniGeometry.effectivePixelHeight(face, cfg);
        int px = Mth.clamp((int) Math.floor(cu * resSize), 0, effW - 1);
        int py = Mth.clamp((int) Math.floor(cv * resSize), 0, effH - 1);
        return new PickHit(face, px, py, cu, cv);
    }

    @Nullable
    private static double[] rayTri(Vector3f orig, Vector3f dir,
                                   float ax, float ay, float az, float au, float av,
                                   float bx, float by, float bz, float bu, float bv,
                                   float cx, float cy, float cz, float cu, float cv) {
        double e1x = bx - ax, e1y = by - ay, e1z = bz - az;
        double e2x = cx - ax, e2y = cy - ay, e2z = cz - az;
        double px = dir.y * e2z - dir.z * e2y;
        double py = dir.z * e2x - dir.x * e2z;
        double pz = dir.x * e2y - dir.y * e2x;
        double det = e1x * px + e1y * py + e1z * pz;
        if (Math.abs(det) < 1e-8) return null;
        double invDet = 1.0 / det;
        double tx = orig.x - ax, ty = orig.y - ay, tz = orig.z - az;
        double b1 = (tx * px + ty * py + tz * pz) * invDet;
        if (b1 < -1e-5 || b1 > 1.0 + 1e-5) return null;
        double qx = ty * e1z - tz * e1y;
        double qy = tz * e1x - tx * e1z;
        double qz = tx * e1y - ty * e1x;
        double b2 = (dir.x * qx + dir.y * qy + dir.z * qz) * invDet;
        if (b2 < -1e-5 || b1 + b2 > 1.0 + 1e-5) return null;
        double t = (e2x * qx + e2y * qy + e2z * qz) * invDet;
        if (t < 0.0) return null;
        double b0 = 1.0 - b1 - b2;
        return new double[]{t, b0 * au + b1 * bu + b2 * cu, b0 * av + b1 * bv + b2 * cv};
    }

    @Override
    public void close() {
        for (FaceGpuTex gpu : textures.values()) gpu.close();
        hasValidMatrix = false;
        hasValidTarget = false;
    }
}
