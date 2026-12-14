package willow.train.hexie.custom.paint;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.paint.FreePaintConfigs.PanelConfig;
import willow.train.hexie.custom.paint.PaintTypes.PaintFace;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.DynamicTextureSpec;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.RenderSubmission;
import willow.train.hexie.render.Viewport3DRequest;

/**
 * Pure-Java 17 interactive 3D direct-paint viewport controller for Free Paint Panel (随心涂·面板).
 *
 * <p>Faithful 1:1 port of original {@code FreePaint3DViewport}: 360° orbit, pan, zoom, 260ms cubic
 * ease-out face/isometric camera snapping, directional face shading toggle, 1×1×1 unit block reference
 * wireframe + front marker arrow, 3D thickness-aware pixel grid, active face outline, hovered 3D pixel
 * highlight box, and exact orthographic ray-AABB slab picking across all 6 faces using pure {@code :core}
 * {@link Mat4} and emitting API-6 Channel D ({@link Viewport3DRequest}) + Channel E
 * ({@link GizmoOverlaySubmission}) + Channel B ({@link DynamicTextureSpec}).</p>
 */
public final class FreePaintViewportController {
    /** Exact 3D ray-pick hit on one of the 6 panel faces. */
    public record PickHit(PaintFace face, int px, int py, double u, double v) {}

    public static final float MIN_ZOOM = 0.65f;
    public static final float MAX_ZOOM = 6.0f;
    public static final double SNAP_DURATION_MS = 260.0;

    public static final float DEFAULT_YAW = 24.0f;
    public static final float DEFAULT_PITCH = 18.0f;
    public static final float DEFAULT_ZOOM = 1.15f;

    public static final long GROUP_PANEL = 0x46505354_00000001L;
    public static final String DEFAULT_VIEWPORT_REQUEST_ID = "fp_studio_vp";
    public static final String PANEL_GEOMETRY_ID = "fp_studio_3d_panel";
    public static final String GIZMO_CHANNEL_ID = "fp_studio_3d_gizmo";
    public static final String TEXTURE_SOURCE_ID = "free_paint_panel_studio_tex";

    public static final int STUDIO_BG_TOP = 0xFF1F2633;
    public static final int STUDIO_BG_BOTTOM = 0xFF141821;
    public static final int STUDIO_OUTLINE_COLOR = 0xFF4A5568;
    public static final int UNIT_CUBE_WIREFRAME_COLOR = 0x669BB4D0;
    public static final int FRONT_ARROW_COLOR = 0xCCE6C229;
    public static final int PIXEL_GRID_COLOR = 0x3C000000;
    public static final int ACTIVE_FACE_OUTLINE_COLOR = 0xDD58B9FF;
    public static final int HOVER_PIXEL_BOX_COLOR = 0xFFFFFFFF;

    // Camera orbit state (canonical panel faces SOUTH = +Z, centered at (0.5, 0.5, 0.5))
    private float yaw = DEFAULT_YAW;
    private float pitch = DEFAULT_PITCH;
    private float zoom = DEFAULT_ZOOM;
    private float panX = 0.0f;
    private float panY = 0.0f;

    // Smooth camera snap animation
    private boolean snapping = false;
    private long snapStartMs = 0L;
    private float fromYaw, fromPitch, fromZoom, fromPanX, fromPanY;
    private float toYaw, toPitch, toZoom, toPanX, toPanY;

    private boolean shadingEnabled = true;

    // Last evaluated GUI-space model transform and screen-space bounds for exact orthographic ray-picking
    private int lastScreenX0, lastScreenY0, lastScreenX1, lastScreenY1;
    private float lastTargetScreenX, lastTargetScreenY, lastTargetScreenScale;
    private Mat4 lastModelTransform = Mat4.IDENTITY;
    private Mat4 lastInvModelTransform = Mat4.IDENTITY;
    private boolean hasValidMatrix = false;

    // Dirty tracking for preview face textures
    private long uploadedTexRev = -1L;
    private final Set<PaintFace> dirtyFaces = EnumSet.allOf(PaintFace.class);

    public static String previewHash(PaintFace face) {
        return String.format(
                "00000000000000000000000000000000000000000000000000000000000000%02x",
                face.ordinal() + 1);
    }

    public static String previewMaterialId(PaintFace face) {
        return "paint:" + previewHash(face);
    }

    public static float faceShade(PaintFace face) {
        return switch (face) {
            case FRONT -> 1.00f;
            case BACK -> 0.88f;
            case TOP -> 0.96f;
            case BOTTOM -> 0.72f;
            case LEFT, RIGHT -> 0.84f;
        };
    }

    public void markFaceDirty(PaintFace face) {
        if (face != null) {
            dirtyFaces.add(face);
        }
    }

    public void markAllDirty() {
        dirtyFaces.addAll(EnumSet.allOf(PaintFace.class));
        uploadedTexRev = -1L;
    }

    public boolean isShadingEnabled() { return shadingEnabled; }
    public void toggleShading() { shadingEnabled = !shadingEnabled; }
    public void setShadingEnabled(boolean enabled) { shadingEnabled = enabled; }

    public float yaw() { return yaw; }
    public float pitch() { return pitch; }
    public float zoom() { return zoom; }
    public float panX() { return panX; }
    public float panY() { return panY; }
    public boolean isSnapping() { return snapping; }

    public boolean hasValidTarget() { return hasValidMatrix && lastTargetScreenScale > 1.0f; }
    public float lastTargetScreenX() { return lastTargetScreenX; }
    public float lastTargetScreenY() { return lastTargetScreenY; }
    public float lastTargetScreenScale() { return lastTargetScreenScale; }
    public int lastScreenX0() { return lastScreenX0; }
    public int lastScreenY0() { return lastScreenY0; }
    public int lastScreenX1() { return lastScreenX1; }
    public int lastScreenY1() { return lastScreenY1; }
    public Mat4 lastModelTransform() { return lastModelTransform; }
    public Mat4 lastInvModelTransform() { return lastInvModelTransform; }

    static float[] projectAxisScreenDir(Mat4 model, boolean valid, float ax, float ay, float az) {
        if (!valid) return new float[]{ax, -ay};
        Vec p0 = model.transformPosition(new Vec(0.5, 0.5, 0.5));
        Vec p1 = model.transformPosition(new Vec(0.5 + ax, 0.5 + ay, 0.5 + az));
        float sx = (float) (p1.x() - p0.x());
        float sy = (float) (p1.y() - p0.y());
        float len = (float) Math.hypot(sx, sy);
        if (len < 1e-4f) return new float[]{0.0f, 0.0f};
        return new float[]{sx / len, sy / len};
    }

    /** Projects a model-space unit axis vector {@code (ax, ay, az)} into normalized 2D GUI screen direction. */
    public float[] projectAxisScreenDir(float ax, float ay, float az) {
        return projectAxisScreenDir(lastModelTransform, hasValidMatrix, ax, ay, az);
    }

    public void orbit(double dx, double dy) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy)) return;
        snapping = false;
        yaw = wrapDeg(yaw + (float) (dx * 0.72));
        pitch = clamp(pitch + (float) (dy * 0.62), -88.0f, 88.0f);
    }

    public void pan(double dx, double dy) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy)) return;
        snapping = false;
        panX = clamp(panX + (float) dx, -140.0f, 140.0f);
        panY = clamp(panY + (float) dy, -140.0f, 140.0f);
    }

    public void zoom(double delta) {
        if (!Double.isFinite(delta)) return;
        snapping = false;
        float factor = delta > 0 ? 1.16f : (1.0f / 1.16f);
        zoom = clamp(zoom * factor, MIN_ZOOM, MAX_ZOOM);
    }

    public void snapToFace(PaintFace face) {
        snapToFace(face, System.currentTimeMillis());
    }

    public void snapToFace(PaintFace face, long nowMs) {
        if (face == null) return;
        float targetYaw;
        float targetPitch;
        float targetZoom = face.isSide() ? 1.55f : 1.18f;
        switch (face) {
            case FRONT -> { targetYaw = 0.0f; targetPitch = 0.0f; }
            case BACK -> { targetYaw = 180.0f; targetPitch = 0.0f; }
            case TOP -> { targetYaw = 0.0f; targetPitch = 88.0f; }
            case BOTTOM -> { targetYaw = 0.0f; targetPitch = -88.0f; }
            case LEFT -> { targetYaw = 90.0f; targetPitch = 0.0f; }
            default -> { targetYaw = -90.0f; targetPitch = 0.0f; }
        }
        startSnap(targetYaw, targetPitch, targetZoom, 0.0f, 0.0f, nowMs);
    }

    public void snapIsoReset() {
        snapIsoReset(System.currentTimeMillis());
    }

    public void snapIsoReset(long nowMs) {
        startSnap(DEFAULT_YAW, DEFAULT_PITCH, DEFAULT_ZOOM, 0.0f, 0.0f, nowMs);
    }

    private void startSnap(float tYaw, float tPitch, float tZoom, float tPanX, float tPanY, long nowMs) {
        fromYaw = yaw;
        fromPitch = pitch;
        fromZoom = zoom;
        fromPanX = panX;
        fromPanY = panY;
        float diff = wrapDeg(tYaw - yaw);
        toYaw = yaw + diff;
        toPitch = tPitch;
        toZoom = tZoom;
        toPanX = tPanX;
        toPanY = tPanY;
        snapStartMs = nowMs;
        snapping = true;
    }

    public void tickSnap() {
        tickSnap(System.currentTimeMillis());
    }

    public void tickSnap(long nowMs) {
        if (!snapping) return;
        double t = (nowMs - snapStartMs) / SNAP_DURATION_MS;
        if (t <= 0.0) {
            yaw = wrapDeg(fromYaw);
            pitch = fromPitch;
            zoom = fromZoom;
            panX = fromPanX;
            panY = fromPanY;
            return;
        }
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
        yaw = wrapDeg(lerp(ease, fromYaw, toYaw));
        pitch = lerp(ease, fromPitch, toPitch);
        zoom = lerp(ease, fromZoom, toZoom);
        panX = lerp(ease, fromPanX, toPanX);
        panY = lerp(ease, fromPanY, toPanY);
    }

    /**
     * Builds Channel B {@link DynamicTextureSpec} descriptors for all 6 preview faces,
     * compositing erased/transparent pixels over the studio checkerboard verbatim.
     */
    public static List<DynamicTextureSpec> buildFaceTextureSpecs(long rev, int resSize,
                                                                 Function<PaintFace, int[]> pixelProvider) {
        if (pixelProvider == null || resSize <= 0) return List.of();
        List<DynamicTextureSpec> specs = new ArrayList<>(6);
        for (PaintFace pf : PaintFace.values()) {
            int[] px = pixelProvider.apply(pf);
            if (px == null || px.length < resSize * resSize) continue;
            specs.add(DynamicTextureSpec.tightTopDown(
                    previewMaterialId(pf), rev, resSize, resSize, argbToPreviewRgba(px, resSize)));
        }
        return List.copyOf(specs);
    }

    /**
     * Returns a Channel B {@link RenderSubmission} uploading preview face textures whenever
     * {@code rev} changes or any face was marked dirty, or {@code null} when already up to date.
     */
    public RenderSubmission buildTextureSubmissionIfDirty(long rev, int resSize,
                                                          Function<PaintFace, int[]> pixelProvider) {
        if (uploadedTexRev == rev && dirtyFaces.isEmpty()) return null;
        List<DynamicTextureSpec> specs = buildFaceTextureSpecs(rev, resSize, pixelProvider);
        if (specs.isEmpty()) return null;
        uploadedTexRev = rev;
        dirtyFaces.clear();
        RenderSubmission.Builder b = RenderSubmission.builder(TEXTURE_SOURCE_ID, rev, 0.0f);
        for (DynamicTextureSpec spec : specs) {
            b.addDynamicTexture(spec);
        }
        return b.build();
    }

    /**
     * Pre-computes target screen coordinates & model transform before the Genie window finishes opening
     * so {@link FreePaintEntranceEngine} lands pixel-perfectly on the 3D stage.
     */
    public void prepareTargetForEntrance(int vx, int vy, int vw, int vh) {
        prepareTargetForEntrance(0, 0, 1.0f, vx, vy, vw, vh, System.currentTimeMillis());
    }

    public void prepareTargetForEntrance(int screenWinX, int screenWinY, float uiScale,
                                         int vx, int vy, int vw, int vh) {
        prepareTargetForEntrance(screenWinX, screenWinY, uiScale, vx, vy, vw, vh, System.currentTimeMillis());
    }

    public void prepareTargetForEntrance(int screenWinX, int screenWinY, float uiScale,
                                         int vx, int vy, int vw, int vh, long nowMs) {
        tickSnap(nowMs);
        updateTransformCache(screenWinX, screenWinY, uiScale, vx, vy, vw, vh);
    }

    public void updateTransformCache(int vx, int vy, int vw, int vh) {
        updateTransformCache(0, 0, 1.0f, vx, vy, vw, vh);
    }

    public void updateTransformCache(int screenWinX, int screenWinY, float uiScale,
                                     int vx, int vy, int vw, int vh) {
        if (vw <= 0 || vh <= 0) {
            this.lastScreenX0 = 0;
            this.lastScreenY0 = 0;
            this.lastScreenX1 = 0;
            this.lastScreenY1 = 0;
            this.lastTargetScreenX = 0.0f;
            this.lastTargetScreenY = 0.0f;
            this.lastTargetScreenScale = 0.0f;
            this.lastModelTransform = Mat4.IDENTITY;
            this.lastInvModelTransform = Mat4.IDENTITY;
            this.hasValidMatrix = false;
            return;
        }
        float safeUiScale = Float.isFinite(uiScale) ? Math.max(0.01f, uiScale) : 1.0f;
        double minX = screenWinX + (vx + 1) * (double) safeUiScale;
        double minY = screenWinY + (vy + 1) * (double) safeUiScale;
        double maxX = screenWinX + (vx + vw - 1) * (double) safeUiScale;
        double maxY = screenWinY + (vy + vh - 1) * (double) safeUiScale;
        if (maxX <= minX || maxY <= minY) {
            this.lastScreenX0 = (int) Math.floor(screenWinX + vx * (double) safeUiScale);
            this.lastScreenY0 = (int) Math.floor(screenWinY + vy * (double) safeUiScale);
            this.lastScreenX1 = (int) Math.ceil(screenWinX + (vx + vw) * (double) safeUiScale);
            this.lastScreenY1 = (int) Math.ceil(screenWinY + (vy + vh) * (double) safeUiScale);
        } else {
            this.lastScreenX0 = (int) Math.floor(minX);
            this.lastScreenY0 = (int) Math.floor(minY);
            this.lastScreenX1 = (int) Math.ceil(maxX);
            this.lastScreenY1 = (int) Math.ceil(maxY);
        }

        float baseScale = Math.min(vw, vh - 12) * 0.54f;
        float scale = Math.max(1.0f, baseScale * zoom);
        float centerX = vx + vw * 0.5f + panX;
        float centerY = vy + (vh - 10) * 0.5f + panY;

        this.lastTargetScreenX = screenWinX + centerX * safeUiScale;
        this.lastTargetScreenY = screenWinY + centerY * safeUiScale;
        this.lastTargetScreenScale = scale * safeUiScale;

        try {
            Mat4 localModel = Mat4.translation(centerX, centerY, 460.0)
                    .mul(Mat4.scale(scale, -scale, scale))
                    .mul(Mat4.rotationX(Math.toRadians(pitch)))
                    .mul(Mat4.rotationY(Math.toRadians(yaw)))
                    .mul(Mat4.translation(-0.5, -0.5, -0.5));
            Mat4 modelMat = (screenWinX == 0 && screenWinY == 0 && Math.abs(safeUiScale - 1.0f) < 1e-5f)
                    ? localModel
                    : Mat4.translation(screenWinX, screenWinY, 0.0)
                            .mul(Mat4.scale(safeUiScale, safeUiScale, 1.0))
                            .mul(localModel);

            this.lastModelTransform = modelMat;
            this.lastInvModelTransform = modelMat.invertAffine();
            this.hasValidMatrix = true;
        } catch (IllegalStateException | IllegalArgumentException ignored) {
            this.hasValidMatrix = false;
        }
    }

    /**
     * Emits the complete API-6 Channel D {@link Viewport3DRequest} (with inline Channel C panel mesh
     * and Channel E unit cube wireframe, 3D pixel grid, active face outline, and hovered pixel box).
     */
    public Viewport3DRequest buildViewportRequest(int vx, int vy, int vw, int vh,
                                                  long rev, int resSize, float thickness, float depthOffset,
                                                  boolean showGrid, PaintFace activeFace,
                                                  PickHit hovered, boolean hidePanelBody) {
        return buildViewportRequest(DEFAULT_VIEWPORT_REQUEST_ID, 0, 0, 1.0f, vx, vy, vw, vh, rev, resSize,
                thickness, depthOffset, showGrid, activeFace, hovered, hidePanelBody, System.currentTimeMillis());
    }

    public Viewport3DRequest buildViewportRequest(String requestId, int vx, int vy, int vw, int vh,
                                                  long rev, int resSize, float thickness, float depthOffset,
                                                  boolean showGrid, PaintFace activeFace,
                                                  PickHit hovered, boolean hidePanelBody, long nowMs) {
        return buildViewportRequest(requestId, 0, 0, 1.0f, vx, vy, vw, vh, rev, resSize,
                thickness, depthOffset, showGrid, activeFace, hovered, hidePanelBody, nowMs);
    }

    public Viewport3DRequest buildViewportRequest(int screenWinX, int screenWinY, float uiScale,
                                                  int vx, int vy, int vw, int vh,
                                                  long rev, int resSize, float thickness, float depthOffset,
                                                  boolean showGrid, PaintFace activeFace,
                                                  PickHit hovered, boolean hidePanelBody) {
        return buildViewportRequest(DEFAULT_VIEWPORT_REQUEST_ID, screenWinX, screenWinY, uiScale,
                vx, vy, vw, vh, rev, resSize, thickness, depthOffset, showGrid, activeFace,
                hovered, hidePanelBody, System.currentTimeMillis());
    }

    public Viewport3DRequest buildViewportRequest(String requestId, int screenWinX, int screenWinY, float uiScale,
                                                  int vx, int vy, int vw, int vh,
                                                  long rev, int resSize, float thickness, float depthOffset,
                                                  boolean showGrid, PaintFace activeFace,
                                                  PickHit hovered, boolean hidePanelBody, long nowMs) {
        tickSnap(nowMs);
        updateTransformCache(screenWinX, screenWinY, uiScale, vx, vy, vw, vh);

        PanelConfig geomCfg = PanelConfig.DEFAULT.withGeometry(thickness, depthOffset);
        double minN = geomCfg.minAlongNormal();
        double maxN = geomCfg.maxAlongNormal();

        List<ProceduralMeshSpec> meshes = List.of();
        List<ActionGroupFrame> groups = List.of();
        if (!hidePanelBody) {
            ProceduralMeshSpec panelMesh = buildPanelMesh(PANEL_GEOMETRY_ID, rev, thickness, minN, maxN, shadingEnabled);
            meshes = List.of(panelMesh);
            groups = List.of(new ActionGroupFrame(
                    GROUP_PANEL, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                    rev, RenderPose.IDENTITY, Optional.empty(),
                    List.of(ModelPartRef.of(PANEL_GEOMETRY_ID, "solid")), InstanceParams.DEFAULT));
        }

        GizmoOverlaySubmission gizmo = buildPanelGizmos(
                minN, maxN, resSize, thickness, showGrid, activeFace, hovered, hidePanelBody);

        int safeW = Math.max(1, vw);
        int safeH = Math.max(1, vh);
        float baseScale = Math.min(safeW, safeH - 12) * 0.54f;
        float localScale = Math.max(1.0f, baseScale * zoom);
        Vec lookAt = computeOrthoLookAt(0.5, 0.5, 0.5, yaw, pitch,
                panX / (double) localScale, (panY - 5.0f) / (double) localScale);
        double orthoHalfH = (safeH * 0.5) / localScale;

        return new Viewport3DRequest(
                (requestId == null || requestId.isBlank()) ? DEFAULT_VIEWPORT_REQUEST_ID : requestId,
                Viewport3DRequest.Target.GUI_VIEWPORT, safeW, safeH,
                4.0, yaw, pitch, 36.0, lookAt,
                Viewport3DRequest.LightingPreset.FLAT_UI,
                groups, List.of(), meshes, List.of(), List.of(gizmo), orthoHalfH);
    }

    /**
     * Computes orthographic viewport {@code lookAt} using pure {@code :core} {@link Mat4} so that
     * {@code view * pivot = (+shiftUnitsX, -shiftUnitsY, 0)}.
     */
    public static Vec computeOrthoLookAt(double px, double py, double pz,
                                         float yawDeg, float pitchDeg,
                                         double shiftUnitsX, double shiftUnitsY) {
        Mat4 invRot = Mat4.rotationY(Math.toRadians(-yawDeg))
                .mul(Mat4.rotationX(Math.toRadians(-pitchDeg)));
        Vec v = invRot.transformDirection(new Vec(-shiftUnitsX, shiftUnitsY, 0.0));
        return new Vec(px + v.x(), py + v.y(), pz + v.z());
    }

    public static ProceduralMeshSpec buildPanelMesh(String geomId, long rev, float thickness,
                                                    double minN, double maxN, boolean shaded) {
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(12);
        int fid = 0;
        for (PaintFace pf : PaintFace.values()) {
            float shade = shaded ? faceShade(pf) : 1.0f;
            int cVal = clampInt(Math.round(shade * 255.0f), 0, 255);
            int argb = 0xFF000000 | (cVal << 16) | (cVal << 8) | cVal;
            double u1 = pf.maxU(thickness);
            double v1 = pf.maxV(thickness);
            double[] c = PaintFaceMath.localQuadCorners(Face.SOUTH, pf, minN, maxN);
            Face wf = PaintFaceMath.worldFace(Face.SOUTH, pf);
            double nx = wf.dx(), ny = wf.dy(), nz = wf.dz();
            String mat = previewMaterialId(pf);
            tris.add(new ProceduralMeshSpec.Tri(fid,
                    c[0], c[1], c[2], nx, ny, nz, 0.0, 0.0,
                    c[3], c[4], c[5], nx, ny, nz, 0.0, v1,
                    c[6], c[7], c[8], nx, ny, nz, u1, v1,
                    mat, argb, false));
            tris.add(new ProceduralMeshSpec.Tri(fid++,
                    c[0], c[1], c[2], nx, ny, nz, 0.0, 0.0,
                    c[6], c[7], c[8], nx, ny, nz, u1, v1,
                    c[9], c[10], c[11], nx, ny, nz, u1, 0.0,
                    mat, argb, false));
        }
        return ProceduralMeshSpec.temporary(geomId, rev, tris);
    }

    public static GizmoOverlaySubmission buildPanelGizmos(double minN, double maxN, int resSize, float thickness,
                                                          boolean showGrid, PaintFace activeFace,
                                                          PickHit hovered, boolean hidePanelBody) {
        List<GizmoOverlaySubmission.GizmoPrimitive> prims = new ArrayList<>(128);
        appendUnitCubeWireframe(prims);
        if (!hidePanelBody) {
            if (showGrid) {
                appendPanelPixelGrid(prims, minN, maxN, resSize, thickness);
            }
            if (activeFace != null) {
                appendFaceOutline(prims, activeFace, minN, maxN, ACTIVE_FACE_OUTLINE_COLOR);
            }
            if (hovered != null) {
                appendHoveredPixelBox(prims, hovered, minN, maxN, resSize, thickness);
            }
        }
        return new GizmoOverlaySubmission(GIZMO_CHANNEL_ID, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, prims);
    }

    private static void appendUnitCubeWireframe(List<GizmoOverlaySubmission.GizmoPrimitive> out) {
        out.add(GizmoOverlaySubmission.GizmoPrimitive.wireframeBox(
                new Vec(0, 0, 0), new Vec(1, 1, 1), UNIT_CUBE_WIREFRAME_COLOR, 1.0f, true));
        // Front-facing marker arrow on +Z bottom edge (verbatim from original FreePaint3DViewport)
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(
                new Vec(0.35, 0.0, 1.04), new Vec(0.65, 0.0, 1.04), FRONT_ARROW_COLOR, 1.5f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(
                new Vec(0.50, 0.0, 1.04), new Vec(0.50, 0.0, 1.15), FRONT_ARROW_COLOR, 1.5f, true));
    }

    private static void appendPanelPixelGrid(List<GizmoOverlaySubmission.GizmoPrimitive> out,
                                             double minN, double maxN, int resSize, float thickness) {
        if (resSize <= 0) return;
        double eps = 0.0022;
        for (PaintFace face : PaintFace.values()) {
            double[] c = PaintFaceMath.localQuadCorners(Face.SOUTH, face, minN, maxN);
            Face nDir = PaintFaceMath.worldFace(Face.SOUTH, face);
            double nx = nDir.dx() * eps, ny = nDir.dy() * eps, nz = nDir.dz() * eps;
            int cols = face.effectiveWidth(resSize, thickness);
            int rows = face.effectiveHeight(resSize, thickness);
            for (int i = 0; i <= cols; i++) {
                double t = (double) i / cols;
                Vec a = new Vec(lerp(t, c[0], c[9]) + nx, lerp(t, c[1], c[10]) + ny, lerp(t, c[2], c[11]) + nz);
                Vec b = new Vec(lerp(t, c[3], c[6]) + nx, lerp(t, c[4], c[7]) + ny, lerp(t, c[5], c[8]) + nz);
                out.add(GizmoOverlaySubmission.GizmoPrimitive.line(a, b, PIXEL_GRID_COLOR, 1.0f, true));
            }
            for (int j = 0; j <= rows; j++) {
                double t = (double) j / rows;
                Vec a = new Vec(lerp(t, c[0], c[3]) + nx, lerp(t, c[1], c[4]) + ny, lerp(t, c[2], c[5]) + nz);
                Vec b = new Vec(lerp(t, c[9], c[6]) + nx, lerp(t, c[10], c[7]) + ny, lerp(t, c[11], c[8]) + nz);
                out.add(GizmoOverlaySubmission.GizmoPrimitive.line(a, b, PIXEL_GRID_COLOR, 1.0f, true));
            }
        }
    }

    private static void appendFaceOutline(List<GizmoOverlaySubmission.GizmoPrimitive> out,
                                          PaintFace face, double minN, double maxN, int argb) {
        double[] c = PaintFaceMath.localQuadCorners(Face.SOUTH, face, minN, maxN);
        Face nDir = PaintFaceMath.worldFace(Face.SOUTH, face);
        double eps = 0.0032;
        double nx = nDir.dx() * eps, ny = nDir.dy() * eps, nz = nDir.dz() * eps;
        Vec p0 = new Vec(c[0] + nx, c[1] + ny, c[2] + nz);
        Vec p1 = new Vec(c[3] + nx, c[4] + ny, c[5] + nz);
        Vec p2 = new Vec(c[6] + nx, c[7] + ny, c[8] + nz);
        Vec p3 = new Vec(c[9] + nx, c[10] + ny, c[11] + nz);
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p0, p1, argb, 1.5f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p1, p2, argb, 1.5f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p2, p3, argb, 1.5f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p3, p0, argb, 1.5f, true));
    }

    private static void appendHoveredPixelBox(List<GizmoOverlaySubmission.GizmoPrimitive> out,
                                              PickHit hit, double minN, double maxN, int resSize, float thickness) {
        if (resSize <= 0 || hit == null || hit.face() == null) return;
        PaintFace face = hit.face();
        double[] c = PaintFaceMath.localQuadCorners(Face.SOUTH, face, minN, maxN);
        Face nDir = PaintFaceMath.worldFace(Face.SOUTH, face);
        double eps = 0.0046;
        double nx = nDir.dx() * eps, ny = nDir.dy() * eps, nz = nDir.dz() * eps;

        int cols = face.effectiveWidth(resSize, thickness);
        int rows = face.effectiveHeight(resSize, thickness);
        double u0 = (double) hit.px() / cols;
        double u1 = (double) (hit.px() + 1) / cols;
        double v0 = (double) hit.py() / rows;
        double v1 = (double) (hit.py() + 1) / rows;

        Vec p00 = bilerp(c, u0, v0, nx, ny, nz);
        Vec p01 = bilerp(c, u0, v1, nx, ny, nz);
        Vec p11 = bilerp(c, u1, v1, nx, ny, nz);
        Vec p10 = bilerp(c, u1, v0, nx, ny, nz);
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p00, p01, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p01, p11, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p11, p10, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p10, p00, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
    }

    private static Vec bilerp(double[] c, double u, double v, double nx, double ny, double nz) {
        double topX = lerp(u, c[0], c[9]), topY = lerp(u, c[1], c[10]), topZ = lerp(u, c[2], c[11]);
        double botX = lerp(u, c[3], c[6]), botY = lerp(u, c[4], c[7]), botZ = lerp(u, c[5], c[8]);
        return new Vec(lerp(v, topX, botX) + nx, lerp(v, topY, botY) + ny, lerp(v, topZ, botZ) + nz);
    }

    /**
     * Exact orthographic ray-AABB slab intersection matching original {@code FreePaint3DViewport.pick} verbatim.
     */
    public PickHit pick(double screenMouseX, double screenMouseY, int resSize, float thickness, float depthOffset) {
        if (!hasValidMatrix || lastScreenX1 <= lastScreenX0 || lastScreenY1 <= lastScreenY0) return null;
        if (!Double.isFinite(screenMouseX) || !Double.isFinite(screenMouseY)) return null;
        if (screenMouseX < lastScreenX0 || screenMouseX >= lastScreenX1
                || screenMouseY < lastScreenY0 || screenMouseY >= lastScreenY1) {
            return null;
        }
        return pickWithInvMatrix(lastInvModelTransform, screenMouseX, screenMouseY, resSize, thickness, depthOffset);
    }

    public Optional<PickHit> rayPick(double screenMouseX, double screenMouseY,
                                     int resSize, float thickness, float depthOffset) {
        return Optional.ofNullable(pick(screenMouseX, screenMouseY, resSize, thickness, depthOffset));
    }

    /** Pure-Java testable raycast entrypoint using {@code :core} {@link Mat4}. */
    public static PickHit pickWithInvMatrix(Mat4 invModelTransform,
                                            double screenMouseX, double screenMouseY,
                                            int resSize, float thickness, float depthOffset) {
        if (invModelTransform == null || resSize <= 0
                || !Double.isFinite(screenMouseX) || !Double.isFinite(screenMouseY)) {
            return null;
        }
        Vec start = invModelTransform.transformPosition(new Vec(screenMouseX, screenMouseY, 2000.0));
        Vec end = invModelTransform.transformPosition(new Vec(screenMouseX, screenMouseY, -2000.0));
        if (!Double.isFinite(start.x()) || !Double.isFinite(start.y()) || !Double.isFinite(start.z())
                || !Double.isFinite(end.x()) || !Double.isFinite(end.y()) || !Double.isFinite(end.z())) {
            return null;
        }
        Vec rawDir = end.sub(start);
        double lenSq = rawDir.lengthSquared();
        if (!Double.isFinite(lenSq) || lenSq < 1e-10) return null;
        double invLen = 1.0 / Math.sqrt(lenSq);
        double rdx = rawDir.x() * invLen;
        double rdy = rawDir.y() * invLen;
        double rdz = rawDir.z() * invLen;

        PanelConfig geomCfg = PanelConfig.DEFAULT.withGeometry(thickness, depthOffset);
        double minZ = geomCfg.minAlongNormal();
        double maxZ = geomCfg.maxAlongNormal();

        double tMin = Double.NEGATIVE_INFINITY;
        double tMax = Double.POSITIVE_INFINITY;
        PaintFace enterFace = null;

        // X slab [0..1]
        if (Math.abs(rdx) < 1e-8) {
            if (start.x() < 0.0 || start.x() > 1.0) return null;
        } else {
            double t1 = (0.0 - start.x()) / rdx;
            double t2 = (1.0 - start.x()) / rdx;
            PaintFace f1 = PaintFace.LEFT;
            if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; f1 = PaintFace.RIGHT; }
            if (t1 > tMin) { tMin = t1; enterFace = f1; }
            if (t2 < tMax) tMax = t2;
            if (tMin > tMax) return null;
        }

        // Y slab [0..1]
        if (Math.abs(rdy) < 1e-8) {
            if (start.y() < 0.0 || start.y() > 1.0) return null;
        } else {
            double t1 = (0.0 - start.y()) / rdy;
            double t2 = (1.0 - start.y()) / rdy;
            PaintFace f1 = PaintFace.BOTTOM;
            if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; f1 = PaintFace.TOP; }
            if (t1 > tMin) { tMin = t1; enterFace = f1; }
            if (t2 < tMax) tMax = t2;
            if (tMin > tMax) return null;
        }

        // Z slab [minZ..maxZ]
        if (Math.abs(rdz) < 1e-8) {
            if (start.z() < minZ || start.z() > maxZ) return null;
        } else {
            double t1 = (minZ - start.z()) / rdz;
            double t2 = (maxZ - start.z()) / rdz;
            PaintFace f1 = PaintFace.BACK;
            if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; f1 = PaintFace.FRONT; }
            if (t1 > tMin) { tMin = t1; enterFace = f1; }
            if (t2 < tMax) tMax = t2;
            if (tMin > tMax) return null;
        }

        if (tMax < 0.0 || enterFace == null) return null;
        double tHit = tMin >= 0.0 ? tMin : tMax;
        double hx = start.x() + rdx * tHit;
        double hy = start.y() + rdy * tHit;
        double hz = start.z() + rdz * tHit;
        double zSpan = Math.max(1e-6, maxZ - minZ);

        // Compute normalized face-local (u, v) in [0..1]^2 matching PaintFaceMath.localQuadCorners(SOUTH, enterFace)
        double u, v;
        switch (enterFace) {
            case FRONT -> { u = hx; v = 1.0 - hy; }
            case BACK -> { u = 1.0 - hx; v = 1.0 - hy; }
            case TOP -> { u = hx; v = (hz - minZ) / zSpan; }
            case BOTTOM -> { u = hx; v = (maxZ - hz) / zSpan; }
            case LEFT -> { u = (hz - minZ) / zSpan; v = 1.0 - hy; }
            default -> { u = (maxZ - hz) / zSpan; v = 1.0 - hy; }
        }
        u = clampDouble(u, 0.0, 0.999999);
        v = clampDouble(v, 0.0, 0.999999);

        int cols = enterFace.effectiveWidth(resSize, thickness);
        int rows = enterFace.effectiveHeight(resSize, thickness);
        int px = clampInt((int) Math.floor(u * cols), 0, cols - 1);
        int py = clampInt((int) Math.floor(v * rows), 0, rows - 1);
        return new PickHit(enterFace, px, py, u, v);
    }

    /** Composites erased/transparent pixels over the studio checkerboard (verbatim from original FreePaint3DViewport). */
    public static byte[] argbToPreviewRgba(int[] argb, int size) {
        byte[] out = new byte[size * size * 4];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int i = y * size + x;
                int c = argb[i];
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
                int o = i * 4;
                out[o] = (byte) r;
                out[o + 1] = (byte) g;
                out[o + 2] = (byte) b;
                out[o + 3] = (byte) a;
            }
        }
        return out;
    }

    static float wrapDeg(float deg) {
        float w = deg % 360.0f;
        if (w > 180.0f) w -= 360.0f;
        if (w < -180.0f) w += 360.0f;
        return w;
    }

    /** Möller-Trumbore ray-triangle intersection returning {@code {t, b1, b2}} or {@code null}. */
    static float[] intersectTri(float ox, float oy, float oz,
                                        float dx, float dy, float dz,
                                        float ax, float ay, float az,
                                        float bx, float by, float bz,
                                        float cx, float cy, float cz) {
        float e1x = bx - ax, e1y = by - ay, e1z = bz - az;
        float e2x = cx - ax, e2y = cy - ay, e2z = cz - az;
        float px = dy * e2z - dz * e2y;
        float py = dz * e2x - dx * e2z;
        float pz = dx * e2y - dy * e2x;
        float det = e1x * px + e1y * py + e1z * pz;
        if (Math.abs(det) < 1e-7f) return null;
        float invDet = 1.0f / det;
        float tx = ox - ax, ty = oy - ay, tz = oz - az;
        float u = (tx * px + ty * py + tz * pz) * invDet;
        if (u < -1e-4f || u > 1.0001f) return null;
        float qx = ty * e1z - tz * e1y;
        float qy = tz * e1x - tx * e1z;
        float qz = tx * e1y - ty * e1x;
        float v = (dx * qx + dy * qy + dz * qz) * invDet;
        if (v < -1e-4f || u + v > 1.0001f) return null;
        float t = (e2x * qx + e2y * qy + e2z * qz) * invDet;
        if (t < 0.0f) return null;
        return new float[]{t, Math.max(0.0f, u), Math.max(0.0f, v)};
    }

    static float clamp(float val, float min, float max) {
        return Math.max(min, Math.min(max, val));
    }

    static double clampDouble(double val, double min, double max) {
        return Math.max(min, Math.min(max, val));
    }

    static int clampInt(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }

    static float lerp(float t, float a, float b) {
        return a + (b - a) * t;
    }

    private static double lerp(double t, double a, double b) {
        return a + (b - a) * t;
    }
}
