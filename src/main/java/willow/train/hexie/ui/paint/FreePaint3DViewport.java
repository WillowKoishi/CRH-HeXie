package willow.train.hexie.ui.paint;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.EnumMap;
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
import willow.train.hexie.core.paint.FreePaintConfig;
import willow.train.hexie.core.paint.PaintFace;
import willow.train.hexie.core.paint.PaintFaceMath;

/**
 * Interactive 3D pixel-painting viewport for Free Paint (随心画 / 随心涂).
 * Pure Mojang/JOML/OpenGL UI component (strictly confined to {@code ui/paint/}, zero {@code dev.hexie.renderer.*}).
 *
 * <p>Uses Minecraft's native GUI orthographic projection + {@code gui.pose()} model matrix and
 * {@code gui.enableScissor(...)} (matching {@code iTrainsCarriageFlowViewport}) so rendering is 100%
 * compatible with {@code iTrainsGenieEffect}'s offscreen FBO capture, HiDPI scaling, and vanilla GUI state.</p>
 */
final class FreePaint3DViewport implements AutoCloseable {
    record PickHit(PaintFace face, int px, int py, double u, double v) {}

    private static final float MIN_ZOOM = 0.65f;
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

    // Camera orbit state (canonical panel faces SOUTH = +Z, centered at (0.5, 0.5, 0.5))
    private float yaw = 24.0f;
    private float pitch = 18.0f;
    private float zoom = 1.15f;
    private float panX = 0.0f;
    private float panY = 0.0f;

    // Smooth camera snap animation
    private boolean snapping = false;
    private long snapStartMs = 0L;
    private float fromYaw, fromPitch, fromZoom, fromPanX, fromPanY;
    private float toYaw, toPitch, toZoom, toPanX, toPanY;

    private boolean shadingEnabled = true;

    // Last rendered GUI-space model transform and screen-space bounds for exact orthographic ray-picking
    private int lastScreenX0, lastScreenY0, lastScreenX1, lastScreenY1;
    private float lastTargetScreenX, lastTargetScreenY, lastTargetScreenScale;
    private final Matrix4f lastModelTransform = new Matrix4f();
    private final Matrix4f lastInvModelTransform = new Matrix4f();
    private boolean hasValidMatrix = false;

    FreePaint3DViewport() {
        for (PaintFace f : PaintFace.values()) {
            textures.put(f, new FaceGpuTex());
        }
    }

    void markFaceDirty(PaintFace face) {
        if (face == null) return;
        FaceGpuTex tex = textures.get(face);
        if (tex != null) tex.dirty = true;
    }

    void markAllDirty() {
        for (FaceGpuTex tex : textures.values()) {
            tex.dirty = true;
        }
    }

    boolean isShadingEnabled() {
        return shadingEnabled;
    }

    void toggleShading() {
        shadingEnabled = !shadingEnabled;
    }

    float yaw() { return yaw; }
    float pitch() { return pitch; }
    boolean hasValidTarget() { return hasValidMatrix && lastTargetScreenScale > 1.0f; }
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

    void snapToFace(PaintFace face) {
        float targetYaw;
        float targetPitch;
        float targetZoom = face.isSide() ? 1.55f : 1.18f;
        switch (face) {
            case FRONT -> { targetYaw = 0.0f; targetPitch = 0.0f; }
            case BACK -> { targetYaw = 180.0f; targetPitch = 0.0f; }
            case TOP -> { targetYaw = 0.0f; targetPitch = 88.0f; }
            case BOTTOM -> { targetYaw = 0.0f; targetPitch = -88.0f; }
            case LEFT -> { targetYaw = 90.0f; targetPitch = 0.0f; }
            default -> { targetYaw = -90.0f; targetPitch = 0.0f; } // RIGHT
        }
        startSnap(targetYaw, targetPitch, targetZoom, 0.0f, 0.0f);
    }

    void snapIsoReset() {
        startSnap(24.0f, 18.0f, 1.15f, 0.0f, 0.0f);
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

    private void ensureFaceTextures(int resSize, Function<PaintFace, int[]> pixelProvider) {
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
                        "free_paint_3d_preview/" + face.name().toLowerCase(java.util.Locale.ROOT));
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

    /**
     * Pre-computes target screen coordinates & ensures GPU face textures are ready even before the window
     * itself starts rendering (used during the pre-genie phase of the 3D panel entrance animation).
     */
    void prepareTargetForEntrance(int screenWinX, int screenWinY, float uiScale,
                                  int vx, int vy, int vw, int vh,
                                  int resSize, Function<PaintFace, int[]> pixelProvider) {
        ensureFaceTextures(resSize, pixelProvider);
        float baseScale = Math.min(vw, vh - 12) * 0.54f;
        float scale = baseScale * zoom;
        float centerX = vx + vw * 0.5f + panX;
        float centerY = vy + (vh - 10) * 0.5f + panY;
        this.lastTargetScreenX = screenWinX + centerX * uiScale;
        this.lastTargetScreenY = screenWinY + centerY * uiScale;
        this.lastTargetScreenScale = scale * uiScale;
        this.hasValidMatrix = true;
    }

    void render(GuiGraphics gui, int vx, int vy, int vw, int vh,
                int resSize, float thickness, float depthOffset,
                boolean showGrid, PaintFace activeFace, @Nullable PickHit hovered,
                boolean hidePanelBody, Function<PaintFace, int[]> pixelProvider) {
        tickSnap();
        ensureFaceTextures(resSize, pixelProvider);

        // Dark studio backdrop inside the 3D viewport
        gui.fillGradient(vx, vy, vx + vw, vy + vh, 0xFF1F2633, 0xFF141821);
        gui.flush();

        // Compute screen-space scissor bounds respecting any outer gui.pose() translation/scaling
        Matrix4f outerPose = gui.pose().last().pose();
        Vector3f pMin = outerPose.transformPosition(new Vector3f(vx + 1, vy + 1, 0.0f));
        Vector3f pMax = outerPose.transformPosition(new Vector3f(vx + vw - 1, vy + vh - 1, 0.0f));
        this.lastScreenX0 = (int) Math.floor(Math.min(pMin.x, pMax.x));
        this.lastScreenY0 = (int) Math.floor(Math.min(pMin.y, pMax.y));
        this.lastScreenX1 = (int) Math.ceil(Math.max(pMin.x, pMax.x));
        this.lastScreenY1 = (int) Math.ceil(Math.max(pMin.y, pMax.y));

        // Build GUI-space 3D model transform (same convention as iTrainsCarriageFlowViewport:
        // scale(s, -s, s) maps +Y up in model space to -Y up on screen, +Z towards viewer)
        float baseScale = Math.min(vw, vh - 12) * 0.54f;
        float scale = baseScale * zoom;
        float centerX = vx + vw * 0.5f + panX;
        float centerY = vy + (vh - 10) * 0.5f + panY;

        Vector3f screenCenter = outerPose.transformPosition(new Vector3f(centerX, centerY, 0.0f));
        Vector3f screenUnit = outerPose.transformDirection(new Vector3f(1.0f, 0.0f, 0.0f));
        this.lastTargetScreenX = screenCenter.x;
        this.lastTargetScreenY = screenCenter.y;
        this.lastTargetScreenScale = scale * Math.max(0.01f, screenUnit.length());

        // Match exact same Z-center & orthographic depth convention as FreePaintEntranceAnimator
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

        // IMPORTANT: In Minecraft 1.21.1, GuiGraphics.enableScissor(x0, y0, x1, y1) uses raw screen coordinates
        // (it does NOT apply gui.pose() translation/scale!). Therefore we pass the transformed screen-space bounds
        // (lastScreenX0..lastScreenX1, lastScreenY0..lastScreenY1) directly so the 3D viewport is never clipped wrong
        // when FreePaintScreen scales down or shifts for smaller game windows!
        gui.enableScissor(lastScreenX0, lastScreenY0, lastScreenX1, lastScreenY1);
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(true);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        FreePaintConfig geomCfg = FreePaintConfig.DEFAULT.withGeometry(thickness, depthOffset);
        double minN = geomCfg.minAlongNormal();
        double maxN = geomCfg.maxAlongNormal();

        // 1. Subtle 1x1x1 full block reference wireframe so player sees exact thickness & depthOffset
        drawUnitCubeWireframe(modelMat);

        if (!hidePanelBody) {
            // 2. Render all 6 textured faces of the panel slab (canonical facing = SOUTH = +Z)
            for (PaintFace face : PaintFace.values()) {
                FaceGpuTex gpu = textures.get(face);
                if (gpu == null || gpu.location == null) continue;
                float shade = shadingEnabled ? faceShade(face) : 1.0f;
                float u1 = face.maxU(thickness);
                float v1 = face.maxV(thickness);
                double[] c = PaintFaceMath.localQuadCorners(Direction.SOUTH, face, minN, maxN);
                drawTexturedQuad(modelMat, gpu.location, c, 0.0f, 0.0f, u1, v1, shade);
            }

            // 3. Optional 3D pixel grid lines on faces + active face outline
            if (showGrid) {
                drawPanelPixelGrid(modelMat, minN, maxN, resSize, thickness);
            }
            drawFaceOutline(modelMat, activeFace, minN, maxN, 0xDD58B9FF);

            // 4. Hovered 3D pixel highlight box
            if (hovered != null) {
                drawHoveredPixelBox(modelMat, hovered, minN, maxN, resSize, thickness);
            }
        }

        RenderSystem.enableCull();
        RenderSystem.disableBlend();
        RenderSystem.disableDepthTest();
        gui.flush();
        gui.disableScissor();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);

        gui.renderOutline(vx, vy, vw, vh, 0xFF4A5568);
    }

    static float faceShade(PaintFace face) {
        return switch (face) {
            case FRONT -> 1.00f;
            case BACK -> 0.88f;
            case TOP -> 0.96f;
            case BOTTOM -> 0.72f;
            case LEFT, RIGHT -> 0.84f;
        };
    }

    private static void drawTexturedQuad(Matrix4f mat, ResourceLocation tex, double[] c,
                                         float u0, float v0, float u1, float v1, float shade) {
        // Ensure clean GL texture & color state after any Genie FBO / mipmap / shader transitions
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, tex);
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        int cr = Math.round(shade * 255.0f);
        try (ByteBufferBuilder mem = new ByteBufferBuilder(256)) {
            BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
            bb.addVertex(mat, (float) c[0], (float) c[1], (float) c[2]).setUv(u0, v0).setColor(cr, cr, cr, 255);
            bb.addVertex(mat, (float) c[3], (float) c[4], (float) c[5]).setUv(u0, v1).setColor(cr, cr, cr, 255);
            bb.addVertex(mat, (float) c[6], (float) c[7], (float) c[8]).setUv(u1, v1).setColor(cr, cr, cr, 255);
            bb.addVertex(mat, (float) c[9], (float) c[10], (float) c[11]).setUv(u1, v0).setColor(cr, cr, cr, 255);
            var mesh = bb.build();
            if (mesh != null) BufferUploader.drawWithShader(mesh);
        }
    }

    private static void drawUnitCubeWireframe(Matrix4f mat) {
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        try (ByteBufferBuilder mem = new ByteBufferBuilder(1024)) {
            BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
            int col = 0x669BB4D0;
            // Bottom square y=0
            line(bb, mat, 0, 0, 0, 1, 0, 0, col);
            line(bb, mat, 1, 0, 0, 1, 0, 1, col);
            line(bb, mat, 1, 0, 1, 0, 0, 1, col);
            line(bb, mat, 0, 0, 1, 0, 0, 0, col);
            // Top square y=1
            line(bb, mat, 0, 1, 0, 1, 1, 0, col);
            line(bb, mat, 1, 1, 0, 1, 1, 1, col);
            line(bb, mat, 1, 1, 1, 0, 1, 1, col);
            line(bb, mat, 0, 1, 1, 0, 1, 0, col);
            // Vertical edges
            line(bb, mat, 0, 0, 0, 0, 1, 0, col);
            line(bb, mat, 1, 0, 0, 1, 1, 0, col);
            line(bb, mat, 1, 0, 1, 1, 1, 1, col);
            line(bb, mat, 0, 0, 1, 0, 1, 1, col);
            // Front-facing marker arrow on +Z bottom edge
            int frontCol = 0xCCE6C229;
            line(bb, mat, 0.35f, 0.0f, 1.04f, 0.65f, 0.0f, 1.04f, frontCol);
            line(bb, mat, 0.50f, 0.0f, 1.04f, 0.50f, 0.0f, 1.15f, frontCol);
            var mesh = bb.build();
            if (mesh != null) BufferUploader.drawWithShader(mesh);
        }
    }

    private static void drawPanelPixelGrid(Matrix4f mat, double minN, double maxN, int resSize, float thickness) {
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        int col = 0x3C000000;
        float eps = 0.0022f;
        try (ByteBufferBuilder mem = new ByteBufferBuilder(16384)) {
            BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
            for (PaintFace face : PaintFace.values()) {
                double[] c = PaintFaceMath.localQuadCorners(Direction.SOUTH, face, minN, maxN);
                Direction nDir = PaintFaceMath.worldDirection(Direction.SOUTH, face);
                float nx = nDir.getStepX() * eps;
                float ny = nDir.getStepY() * eps;
                float nz = nDir.getStepZ() * eps;

                int cols = face.effectiveWidth(resSize, thickness);
                int rows = face.effectiveHeight(resSize, thickness);
                for (int i = 0; i <= cols; i++) {
                    float t = (float) i / cols;
                    float ax = (float) Mth.lerp(t, c[0], c[9]) + nx;
                    float ay = (float) Mth.lerp(t, c[1], c[10]) + ny;
                    float az = (float) Mth.lerp(t, c[2], c[11]) + nz;
                    float bx = (float) Mth.lerp(t, c[3], c[6]) + nx;
                    float by = (float) Mth.lerp(t, c[4], c[7]) + ny;
                    float bz = (float) Mth.lerp(t, c[5], c[8]) + nz;
                    line(bb, mat, ax, ay, az, bx, by, bz, col);
                }
                for (int j = 0; j <= rows; j++) {
                    float t = (float) j / rows;
                    float ax = (float) Mth.lerp(t, c[0], c[3]) + nx;
                    float ay = (float) Mth.lerp(t, c[1], c[4]) + ny;
                    float az = (float) Mth.lerp(t, c[2], c[5]) + nz;
                    float bx = (float) Mth.lerp(t, c[9], c[6]) + nx;
                    float by = (float) Mth.lerp(t, c[10], c[7]) + ny;
                    float bz = (float) Mth.lerp(t, c[11], c[8]) + nz;
                    line(bb, mat, ax, ay, az, bx, by, bz, col);
                }
            }
            var mesh = bb.build();
            if (mesh != null) BufferUploader.drawWithShader(mesh);
        }
    }

    private static void drawFaceOutline(Matrix4f mat, PaintFace face, double minN, double maxN, int argb) {
        if (face == null) return;
        double[] c = PaintFaceMath.localQuadCorners(Direction.SOUTH, face, minN, maxN);
        Direction nDir = PaintFaceMath.worldDirection(Direction.SOUTH, face);
        float eps = 0.0032f;
        float nx = nDir.getStepX() * eps, ny = nDir.getStepY() * eps, nz = nDir.getStepZ() * eps;
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        try (ByteBufferBuilder mem = new ByteBufferBuilder(512)) {
            BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
            line(bb, mat, (float) c[0] + nx, (float) c[1] + ny, (float) c[2] + nz,
                    (float) c[3] + nx, (float) c[4] + ny, (float) c[5] + nz, argb);
            line(bb, mat, (float) c[3] + nx, (float) c[4] + ny, (float) c[5] + nz,
                    (float) c[6] + nx, (float) c[7] + ny, (float) c[8] + nz, argb);
            line(bb, mat, (float) c[6] + nx, (float) c[7] + ny, (float) c[8] + nz,
                    (float) c[9] + nx, (float) c[10] + ny, (float) c[11] + nz, argb);
            line(bb, mat, (float) c[9] + nx, (float) c[10] + ny, (float) c[11] + nz,
                    (float) c[0] + nx, (float) c[1] + ny, (float) c[2] + nz, argb);
            var mesh = bb.build();
            if (mesh != null) BufferUploader.drawWithShader(mesh);
        }
    }

    private static void drawHoveredPixelBox(Matrix4f mat, PickHit hit, double minN, double maxN, int resSize, float thickness) {
        PaintFace face = hit.face();
        double[] c = PaintFaceMath.localQuadCorners(Direction.SOUTH, face, minN, maxN);
        Direction nDir = PaintFaceMath.worldDirection(Direction.SOUTH, face);
        float eps = 0.0046f;
        float nx = nDir.getStepX() * eps, ny = nDir.getStepY() * eps, nz = nDir.getStepZ() * eps;

        int cols = face.effectiveWidth(resSize, thickness);
        int rows = face.effectiveHeight(resSize, thickness);
        float u0 = (float) hit.px() / cols;
        float u1 = (float) (hit.px() + 1) / cols;
        float v0 = (float) hit.py() / rows;
        float v1 = (float) (hit.py() + 1) / rows;

        float[] p00 = bilerp(c, u0, v0, nx, ny, nz);
        float[] p01 = bilerp(c, u0, v1, nx, ny, nz);
        float[] p11 = bilerp(c, u1, v1, nx, ny, nz);
        float[] p10 = bilerp(c, u1, v0, nx, ny, nz);

        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        try (ByteBufferBuilder mem = new ByteBufferBuilder(512)) {
            BufferBuilder bb = new BufferBuilder(mem, VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
            int col = 0xFFFFFFFF;
            line(bb, mat, p00[0], p00[1], p00[2], p01[0], p01[1], p01[2], col);
            line(bb, mat, p01[0], p01[1], p01[2], p11[0], p11[1], p11[2], col);
            line(bb, mat, p11[0], p11[1], p11[2], p10[0], p10[1], p10[2], col);
            line(bb, mat, p10[0], p10[1], p10[2], p00[0], p00[1], p00[2], col);
            var mesh = bb.build();
            if (mesh != null) BufferUploader.drawWithShader(mesh);
        }
    }

    private static float[] bilerp(double[] c, float u, float v, float nx, float ny, float nz) {
        // c: 0=TL, 3=BL, 6=BR, 9=TR
        double topX = Mth.lerp(u, c[0], c[9]);
        double topY = Mth.lerp(u, c[1], c[10]);
        double topZ = Mth.lerp(u, c[2], c[11]);
        double botX = Mth.lerp(u, c[3], c[6]);
        double botY = Mth.lerp(u, c[4], c[7]);
        double botZ = Mth.lerp(u, c[5], c[8]);
        return new float[]{
                (float) Mth.lerp(v, topX, botX) + nx,
                (float) Mth.lerp(v, topY, botY) + ny,
                (float) Mth.lerp(v, topZ, botZ) + nz
        };
    }

    private static void line(BufferBuilder bb, Matrix4f mat, float x0, float y0, float z0,
                             float x1, float y1, float z1, int argb) {
        int a = (argb >>> 24) & 0xFF;
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        bb.addVertex(mat, x0, y0, z0).setColor(r, g, b, a);
        bb.addVertex(mat, x1, y1, z1).setColor(r, g, b, a);
    }

    /**
     * Casts an orthographic GUI ray (from near Z=+2000 towards far Z=-2000 in GUI space, matching
     * {@code iTrainsCarriageFlowPreview.pick}) into the canonical SOUTH-facing panel AABB
     * ({@code [0..1] x [0..1] x [minN..maxN]}) and returns the exact hit {@link PaintFace} and pixel {@code (px, py)}.
     */
    @Nullable
    PickHit pick(double screenMouseX, double screenMouseY, int resSize, float thickness, float depthOffset) {
        if (!hasValidMatrix || lastScreenX1 <= lastScreenX0 || lastScreenY1 <= lastScreenY0) return null;
        if (screenMouseX < lastScreenX0 || screenMouseX >= lastScreenX1
                || screenMouseY < lastScreenY0 || screenMouseY >= lastScreenY1) {
            return null;
        }

        Vector3f start = lastInvModelTransform.transformPosition(new Vector3f((float) screenMouseX, (float) screenMouseY, 2000.0f));
        Vector3f end = lastInvModelTransform.transformPosition(new Vector3f((float) screenMouseX, (float) screenMouseY, -2000.0f));
        Vector3f rd = new Vector3f(end).sub(start);
        if (rd.lengthSquared() < 1e-10f) return null;
        rd.normalize();

        FreePaintConfig geomCfg = FreePaintConfig.DEFAULT.withGeometry(thickness, depthOffset);
        double minZ = geomCfg.minAlongNormal();
        double maxZ = geomCfg.maxAlongNormal();

        // Slab intersection against [0..1] x [0..1] x [minZ..maxZ]
        double tMin = Double.NEGATIVE_INFINITY;
        double tMax = Double.POSITIVE_INFINITY;
        PaintFace enterFace = null;

        // X slab [0..1]
        if (Math.abs(rd.x) < 1e-8) {
            if (start.x < 0.0 || start.x > 1.0) return null;
        } else {
            double t1 = (0.0 - start.x) / rd.x;
            double t2 = (1.0 - start.x) / rd.x;
            PaintFace f1 = PaintFace.LEFT;
            if (t1 > t2) {
                double tmp = t1; t1 = t2; t2 = tmp;
                f1 = PaintFace.RIGHT;
            }
            if (t1 > tMin) { tMin = t1; enterFace = f1; }
            if (t2 < tMax) tMax = t2;
            if (tMin > tMax) return null;
        }

        // Y slab [0..1]
        if (Math.abs(rd.y) < 1e-8) {
            if (start.y < 0.0 || start.y > 1.0) return null;
        } else {
            double t1 = (0.0 - start.y) / rd.y;
            double t2 = (1.0 - start.y) / rd.y;
            PaintFace f1 = PaintFace.BOTTOM;
            if (t1 > t2) {
                double tmp = t1; t1 = t2; t2 = tmp;
                f1 = PaintFace.TOP;
            }
            if (t1 > tMin) { tMin = t1; enterFace = f1; }
            if (t2 < tMax) tMax = t2;
            if (tMin > tMax) return null;
        }

        // Z slab [minZ..maxZ]
        if (Math.abs(rd.z) < 1e-8) {
            if (start.z < minZ || start.z > maxZ) return null;
        } else {
            double t1 = (minZ - start.z) / rd.z;
            double t2 = (maxZ - start.z) / rd.z;
            PaintFace f1 = PaintFace.BACK;
            if (t1 > t2) {
                double tmp = t1; t1 = t2; t2 = tmp;
                f1 = PaintFace.FRONT;
            }
            if (t1 > tMin) { tMin = t1; enterFace = f1; }
            if (t2 < tMax) tMax = t2;
            if (tMin > tMax) return null;
        }

        if (tMax < 0.0 || enterFace == null) return null;
        double tHit = tMin >= 0.0 ? tMin : tMax;
        double hx = start.x + rd.x * tHit;
        double hy = start.y + rd.y * tHit;
        double hz = start.z + rd.z * tHit;
        double zSpan = Math.max(1e-6, maxZ - minZ);

        // Compute normalized face-local (u, v) in [0..1]^2 matching PaintFaceMath.localQuadCorners(SOUTH, enterFace)
        double u, v;
        switch (enterFace) {
            case FRONT -> { u = hx; v = 1.0 - hy; }
            case BACK -> { u = 1.0 - hx; v = 1.0 - hy; }
            case TOP -> { u = hx; v = (hz - minZ) / zSpan; }
            case BOTTOM -> { u = hx; v = (maxZ - hz) / zSpan; }
            case LEFT -> { u = (hz - minZ) / zSpan; v = 1.0 - hy; }
            default -> { u = (maxZ - hz) / zSpan; v = 1.0 - hy; } // RIGHT
        }
        u = Mth.clamp(u, 0.0, 0.999999);
        v = Mth.clamp(v, 0.0, 0.999999);

        int cols = enterFace.effectiveWidth(resSize, thickness);
        int rows = enterFace.effectiveHeight(resSize, thickness);
        int px = Mth.clamp((int) Math.floor(u * cols), 0, cols - 1);
        int py = Mth.clamp((int) Math.floor(v * rows), 0, rows - 1);
        return new PickHit(enterFace, px, py, u, v);
    }

    @Override
    public void close() {
        for (FaceGpuTex tex : textures.values()) {
            tex.close();
        }
    }
}
