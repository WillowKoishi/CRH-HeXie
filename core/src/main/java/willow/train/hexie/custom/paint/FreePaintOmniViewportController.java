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
import willow.train.hexie.custom.paint.FreePaintConfigs.OmniConfig;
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
 * Pure-Java 17 interactive 3D direct-paint viewport controller for Free Paint Omni Block (随心涂·万象方块).
 *
 * <p>Emits API-6 Channel B ({@link DynamicTextureSpec}), Channel D ({@link Viewport3DRequest}),
 * and Channel E ({@link GizmoOverlaySubmission}) for the custom-size/custom-offset 6-face cuboid,
 * 1×1×1 unit block reference wireframe, RGB 3-axis gizmo at origin, active face outline,
 * hovered pixel box, and exact Möller-Trumbore ray-triangle pixel picking.</p>
 */
public final class FreePaintOmniViewportController {
    public record PickHit(PaintFace face, int px, int py, double u, double v) {}

    public static final float MIN_ZOOM = 0.42f;
    public static final float MAX_ZOOM = 6.0f;
    public static final double SNAP_DURATION_MS = 260.0;

    public static final float DEFAULT_YAW = -32.0f;
    public static final float DEFAULT_PITCH = 22.0f;
    public static final float DEFAULT_ZOOM = 0.92f;

    public static final long GROUP_OMNI = 0x46504F4D_00000001L;
    public static final String DEFAULT_VIEWPORT_REQUEST_ID = "fp_omni_vp";
    public static final String OMNI_GEOMETRY_ID = "fp_omni_studio_3d";
    public static final String GIZMO_CHANNEL_ID = "fp_omni_studio_3d_gizmo";
    public static final String TEXTURE_SOURCE_ID = "free_paint_omni_studio_tex";

    public static final int STUDIO_BG_TOP = 0xFF1D2430;
    public static final int STUDIO_BG_BOTTOM = 0xFF12161E;
    public static final int STUDIO_OUTLINE_COLOR = 0xFF4A5568;
    public static final int UNIT_CUBE_WIREFRAME_COLOR = 0x5287B9EB;
    public static final int AXIS_X_COLOR = 0xD8FF5A5A;
    public static final int AXIS_Y_COLOR = 0xD85AE66E;
    public static final int AXIS_Z_COLOR = 0xD85AB4FF;
    public static final int ACTIVE_FACE_OUTLINE_COLOR = 0xC348AFFF;
    public static final int HOVER_PIXEL_BOX_COLOR = 0xEBFFFFFF;

    private float yaw = DEFAULT_YAW;
    private float pitch = DEFAULT_PITCH;
    private float zoom = DEFAULT_ZOOM;
    private float panX = 0.0f;
    private float panY = 0.0f;

    private boolean snapping = false;
    private long snapStartMs = 0L;
    private float fromYaw, fromPitch, fromZoom, fromPanX, fromPanY;
    private float toYaw, toPitch, toZoom, toPanX, toPanY;

    private boolean shadingEnabled = true;

    private int lastScreenX0, lastScreenY0, lastScreenX1, lastScreenY1;
    private float lastTargetScreenX, lastTargetScreenY, lastTargetScreenScale;
    private Mat4 lastModelTransform = Mat4.IDENTITY;
    private Mat4 lastInvModelTransform = Mat4.IDENTITY;
    private boolean hasValidMatrix = false;

    private long uploadedTexRev = -1L;
    private final Set<PaintFace> dirtyFaces = EnumSet.allOf(PaintFace.class);

    public static String omniPreviewHash(PaintFace face) {
        return String.format(
                "00000000000000000000000000000000000000000000000000000000000002%02x",
                face.ordinal() + 1);
    }

    public static String omniPreviewMaterialId(PaintFace face) {
        return "paint:" + omniPreviewHash(face);
    }

    public static float faceShade(PaintFace face) {
        return FreePaintViewportController.faceShade(face);
    }

    public void markFaceDirty(PaintFace face) {
        if (face != null) dirtyFaces.add(face);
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

    /** Projects a model-space unit axis vector {@code (ax, ay, az)} into normalized 2D GUI screen direction. */
    public float[] projectAxisScreenDir(float ax, float ay, float az) {
        if (!hasValidMatrix) return new float[]{ax, -ay};
        Vec p0 = lastModelTransform.transformPosition(new Vec(0.5, 0.5, 0.5));
        Vec p1 = lastModelTransform.transformPosition(new Vec(0.5 + ax, 0.5 + ay, 0.5 + az));
        float sx = (float) (p1.x() - p0.x());
        float sy = (float) (p1.y() - p0.y());
        float len = (float) Math.hypot(sx, sy);
        if (len < 1e-4f) return new float[]{0.0f, 0.0f};
        return new float[]{sx / len, sy / len};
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

    public void snapIsoReset() { snapIsoReset(System.currentTimeMillis()); }
    public void snapIsoReset(long nowMs) { startSnap(DEFAULT_YAW, DEFAULT_PITCH, DEFAULT_ZOOM, 0.0f, 0.0f, nowMs); }

    public void snapToFace(PaintFace face) { snapToFace(face, System.currentTimeMillis()); }

    public void snapToFace(PaintFace face, long nowMs) {
        if (face == null) return;
        switch (face) {
            case FRONT -> startSnap(0.0f, 0.0f, 1.05f, 0.0f, 0.0f, nowMs);
            case BACK -> startSnap(180.0f, 0.0f, 1.05f, 0.0f, 0.0f, nowMs);
            case LEFT -> startSnap(90.0f, 0.0f, 1.05f, 0.0f, 0.0f, nowMs);
            case RIGHT -> startSnap(-90.0f, 0.0f, 1.05f, 0.0f, 0.0f, nowMs);
            case TOP -> startSnap(0.0f, 82.0f, 1.05f, 0.0f, 0.0f, nowMs);
            case BOTTOM -> startSnap(0.0f, -82.0f, 1.05f, 0.0f, 0.0f, nowMs);
        }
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

    public void tickSnap() { tickSnap(System.currentTimeMillis()); }

    public void tickSnap(long nowMs) {
        if (!snapping) return;
        double t = (nowMs - snapStartMs) / SNAP_DURATION_MS;
        if (t <= 0.0) {
            yaw = wrapDeg(fromYaw); pitch = fromPitch; zoom = fromZoom; panX = fromPanX; panY = fromPanY;
            return;
        }
        if (t >= 1.0) {
            yaw = wrapDeg(toYaw); pitch = toPitch; zoom = toZoom; panX = toPanX; panY = toPanY;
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

    public static List<DynamicTextureSpec> buildFaceTextureSpecs(long rev, int resSize,
                                                                 Function<PaintFace, int[]> pixelProvider) {
        if (pixelProvider == null || resSize <= 0) return List.of();
        List<DynamicTextureSpec> specs = new ArrayList<>(6);
        for (PaintFace pf : PaintFace.values()) {
            int[] px = pixelProvider.apply(pf);
            if (px == null || px.length < resSize * resSize) continue;
            specs.add(DynamicTextureSpec.tightTopDown(
                    omniPreviewMaterialId(pf), rev, resSize, resSize,
                    FreePaintViewportController.argbToPreviewRgba(px, resSize)));
        }
        return List.copyOf(specs);
    }

    public RenderSubmission buildTextureSubmissionIfDirty(long rev, int resSize,
                                                          Function<PaintFace, int[]> pixelProvider) {
        if (uploadedTexRev == rev && dirtyFaces.isEmpty()) return null;
        List<DynamicTextureSpec> specs = buildFaceTextureSpecs(rev, resSize, pixelProvider);
        if (specs.isEmpty()) return null;
        uploadedTexRev = rev;
        dirtyFaces.clear();
        RenderSubmission.Builder b = RenderSubmission.builder(TEXTURE_SOURCE_ID, rev, 0.0f);
        for (DynamicTextureSpec spec : specs) b.addDynamicTexture(spec);
        return b.build();
    }

    public float computeAutoFitScale(int vw, int vh, OmniConfig cfg) {
        OmniConfig safe = cfg != null ? cfg : OmniConfig.DEFAULT;
        float maxSpan = Math.max(16.0f, Math.max(safe.sizeX(), Math.max(safe.sizeY(), safe.sizeZ()))) / 16.0f;
        float maxOff = Math.max(Math.abs(safe.offsetX()), Math.max(Math.abs(safe.offsetY()), Math.abs(safe.offsetZ()))) / 16.0f;
        float extent = Math.max(1.0f, maxSpan * 0.65f + maxOff * 0.45f);
        return Math.max(1.0f, (Math.min(vw, vh - 10) * 0.50f / extent) * zoom);
    }

    public void prepareTargetForEntrance(int screenWinX, int screenWinY, float uiScale,
                                         int vx, int vy, int vw, int vh, OmniConfig cfg) {
        prepareTargetForEntrance(screenWinX, screenWinY, uiScale, vx, vy, vw, vh, cfg, System.currentTimeMillis());
    }

    public void prepareTargetForEntrance(int screenWinX, int screenWinY, float uiScale,
                                         int vx, int vy, int vw, int vh, OmniConfig cfg, long nowMs) {
        tickSnap(nowMs);
        updateTransformCache(screenWinX, screenWinY, uiScale, vx, vy, vw, vh, cfg);
    }

    public void updateTransformCache(int screenWinX, int screenWinY, float uiScale,
                                     int vx, int vy, int vw, int vh, OmniConfig cfg) {
        if (vw <= 0 || vh <= 0) {
            this.lastScreenX0 = this.lastScreenY0 = this.lastScreenX1 = this.lastScreenY1 = 0;
            this.lastTargetScreenX = this.lastTargetScreenY = this.lastTargetScreenScale = 0.0f;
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

        float scale = computeAutoFitScale(vw, vh, cfg);
        float centerX = vx + vw * 0.5f + panX;
        float centerY = vy + (vh - 6) * 0.5f + panY;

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

    public Viewport3DRequest buildViewportRequest(int screenWinX, int screenWinY, float uiScale,
                                                  int vx, int vy, int vw, int vh,
                                                  long rev, OmniConfig cfg, boolean showGrid,
                                                  PaintFace activeFace, PickHit hovered, boolean hideBody) {
        return buildViewportRequest(DEFAULT_VIEWPORT_REQUEST_ID, screenWinX, screenWinY, uiScale,
                vx, vy, vw, vh, rev, cfg, showGrid, activeFace, hovered, hideBody, System.currentTimeMillis());
    }

    public Viewport3DRequest buildViewportRequest(String requestId, int screenWinX, int screenWinY, float uiScale,
                                                  int vx, int vy, int vw, int vh,
                                                  long rev, OmniConfig cfg, boolean showGrid,
                                                  PaintFace activeFace, PickHit hovered, boolean hideBody,
                                                  long nowMs) {
        tickSnap(nowMs);
        OmniConfig safeCfg = cfg != null ? cfg : OmniConfig.DEFAULT;
        int resSize = safeCfg.resolution().size();
        updateTransformCache(screenWinX, screenWinY, uiScale, vx, vy, vw, vh, safeCfg);

        List<FreePaintOmniGeometry.Quad> quads = FreePaintOmniGeometry.buildQuads(Face.SOUTH, safeCfg);

        List<ProceduralMeshSpec> meshes = List.of();
        List<ActionGroupFrame> groups = List.of();
        if (!hideBody) {
            ProceduralMeshSpec omniMesh = buildOmniMesh(OMNI_GEOMETRY_ID, rev, quads, shadingEnabled);
            meshes = List.of(omniMesh);
            groups = List.of(new ActionGroupFrame(
                    GROUP_OMNI, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                    rev, RenderPose.IDENTITY, Optional.empty(),
                    List.of(ModelPartRef.of(OMNI_GEOMETRY_ID, "solid")), InstanceParams.DEFAULT));
        }

        GizmoOverlaySubmission gizmo = buildOmniGizmos(safeCfg, quads, resSize, showGrid, activeFace, hovered, hideBody);

        int safeW = Math.max(1, vw);
        int safeH = Math.max(1, vh);
        float localScale = computeAutoFitScale(safeW, safeH, safeCfg);
        Vec lookAt = FreePaintViewportController.computeOrthoLookAt(
                0.5, 0.5, 0.5, yaw, pitch,
                panX / (double) localScale, (panY - 3.0f) / (double) localScale);
        double orthoHalfH = (safeH * 0.5) / localScale;

        return new Viewport3DRequest(
                (requestId == null || requestId.isBlank()) ? DEFAULT_VIEWPORT_REQUEST_ID : requestId,
                Viewport3DRequest.Target.GUI_VIEWPORT, safeW, safeH,
                4.5, yaw, pitch, 38.0, lookAt,
                Viewport3DRequest.LightingPreset.FLAT_UI,
                groups, List.of(), meshes, List.of(), List.of(gizmo), orthoHalfH);
    }

    public static ProceduralMeshSpec buildOmniMesh(String geomId, long rev,
                                                   List<FreePaintOmniGeometry.Quad> quads, boolean shaded) {
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(quads.size() * 2);
        int fid = 0;
        for (var q : quads) {
            float shade = shaded ? faceShade(q.face()) : 1.0f;
            int cVal = clampInt(Math.round(shade * 255.0f), 0, 255);
            int argb = 0xFF000000 | (cVal << 16) | (cVal << 8) | cVal;
            String mat = omniPreviewMaterialId(q.face());
            tris.add(new ProceduralMeshSpec.Tri(fid,
                    q.x0(), q.y0(), q.z0(), q.nx(), q.ny(), q.nz(), q.u0(), q.v0(),
                    q.x1(), q.y1(), q.z1(), q.nx(), q.ny(), q.nz(), q.u1(), q.v1(),
                    q.x2(), q.y2(), q.z2(), q.nx(), q.ny(), q.nz(), q.u2(), q.v2(),
                    mat, argb, false));
            tris.add(new ProceduralMeshSpec.Tri(fid++,
                    q.x0(), q.y0(), q.z0(), q.nx(), q.ny(), q.nz(), q.u0(), q.v0(),
                    q.x2(), q.y2(), q.z2(), q.nx(), q.ny(), q.nz(), q.u2(), q.v2(),
                    q.x3(), q.y3(), q.z3(), q.nx(), q.ny(), q.nz(), q.u3(), q.v3(),
                    mat, argb, false));
        }
        return new ProceduralMeshSpec(geomId, rev, tris);
    }

    public static GizmoOverlaySubmission buildOmniGizmos(OmniConfig cfg, List<FreePaintOmniGeometry.Quad> quads,
                                                         int resSize, boolean showGrid,
                                                         PaintFace activeFace, PickHit hovered, boolean hideBody) {
        List<GizmoOverlaySubmission.GizmoPrimitive> prims = new ArrayList<>(64);
        // 1x1x1 unit block reference wireframe
        prims.add(GizmoOverlaySubmission.GizmoPrimitive.wireframeBox(
                new Vec(0, 0, 0), new Vec(1, 1, 1), UNIT_CUBE_WIREFRAME_COLOR, 1.0f, true));
        // RGB 3-axis gizmo at origin
        prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(new Vec(0, 0, 0), new Vec(0.32, 0, 0), AXIS_X_COLOR, 1.6f, true));
        prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(new Vec(0, 0, 0), new Vec(0, 0.32, 0), AXIS_Y_COLOR, 1.6f, true));
        prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(new Vec(0, 0, 0), new Vec(0, 0, 0.32), AXIS_Z_COLOR, 1.6f, true));
        if (!hideBody) {
            if (activeFace != null) {
                appendActiveFaceOutline(prims, cfg, activeFace);
            }
            if (showGrid && hovered != null) {
                appendHoveredPixelOverlay(prims, quads, resSize, hovered);
            }
        }
        return new GizmoOverlaySubmission(GIZMO_CHANNEL_ID, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, prims);
    }

    private static void appendActiveFaceOutline(List<GizmoOverlaySubmission.GizmoPrimitive> out,
                                                OmniConfig cfg, PaintFace face) {
        double[] c = FreePaintOmniGeometry.faceCorners(Face.SOUTH, face, cfg);
        Face wf = PaintFaceMath.worldFace(Face.SOUTH, face);
        double eps = 0.0028;
        double nx = wf.dx() * eps, ny = wf.dy() * eps, nz = wf.dz() * eps;
        Vec p0 = new Vec(c[0] + nx, c[1] + ny, c[2] + nz);
        Vec p1 = new Vec(c[3] + nx, c[4] + ny, c[5] + nz);
        Vec p2 = new Vec(c[6] + nx, c[7] + ny, c[8] + nz);
        Vec p3 = new Vec(c[9] + nx, c[10] + ny, c[11] + nz);
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p0, p1, ACTIVE_FACE_OUTLINE_COLOR, 1.5f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p1, p2, ACTIVE_FACE_OUTLINE_COLOR, 1.5f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p2, p3, ACTIVE_FACE_OUTLINE_COLOR, 1.5f, true));
        out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p3, p0, ACTIVE_FACE_OUTLINE_COLOR, 1.5f, true));
    }

    private static void appendHoveredPixelOverlay(List<GizmoOverlaySubmission.GizmoPrimitive> out,
                                                  List<FreePaintOmniGeometry.Quad> quads,
                                                  int resSize, PickHit hovered) {
        if (resSize <= 0 || hovered == null || hovered.face() == null) return;
        float du = 1.0f / resSize, dv = 1.0f / resSize;
        float targetU = (hovered.px() + 0.5f) * du;
        float targetV = (hovered.py() + 0.5f) * dv;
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
            float fu0 = clamp((uMin - qU0) / spanU, 0.0f, 1.0f);
            float fu1 = clamp((uMax - qU0) / spanU, 0.0f, 1.0f);
            float fv0 = clamp((vMin - qV0) / spanV, 0.0f, 1.0f);
            float fv1 = clamp((vMax - qV0) / spanV, 0.0f, 1.0f);

            Vec p0 = bilerp(q, fu0, fv0, 0.003f);
            Vec p1 = bilerp(q, fu0, fv1, 0.003f);
            Vec p2 = bilerp(q, fu1, fv1, 0.003f);
            Vec p3 = bilerp(q, fu1, fv0, 0.003f);
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p0, p1, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p1, p2, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p2, p3, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p3, p0, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
        }
    }

    private static Vec bilerp(FreePaintOmniGeometry.Quad q, float u, float v, float bias) {
        float topX = lerp(u, q.x0(), q.x3()), topY = lerp(u, q.y0(), q.y3()), topZ = lerp(u, q.z0(), q.z3());
        float botX = lerp(u, q.x1(), q.x2()), botY = lerp(u, q.y1(), q.y2()), botZ = lerp(u, q.z1(), q.z2());
        return new Vec(
                lerp(v, topX, botX) + q.nx() * bias,
                lerp(v, topY, botY) + q.ny() * bias,
                lerp(v, topZ, botZ) + q.nz() * bias);
    }

    public PickHit pick(double screenMouseX, double screenMouseY, OmniConfig cfg) {
        if (!hasValidMatrix || lastScreenX1 <= lastScreenX0 || lastScreenY1 <= lastScreenY0) return null;
        if (!Double.isFinite(screenMouseX) || !Double.isFinite(screenMouseY)) return null;
        if (screenMouseX < lastScreenX0 || screenMouseX > lastScreenX1
                || screenMouseY < lastScreenY0 || screenMouseY > lastScreenY1) {
            return null;
        }
        return pickWithInvMatrix(lastInvModelTransform, screenMouseX, screenMouseY, cfg);
    }

    public Optional<PickHit> rayPick(double screenMouseX, double screenMouseY, OmniConfig cfg) {
        return Optional.ofNullable(pick(screenMouseX, screenMouseY, cfg));
    }

    public static PickHit pickWithInvMatrix(Mat4 invModelTransform,
                                            double screenMouseX, double screenMouseY,
                                            OmniConfig cfg) {
        if (invModelTransform == null || !Double.isFinite(screenMouseX) || !Double.isFinite(screenMouseY)) return null;
        OmniConfig safeCfg = cfg != null ? cfg : OmniConfig.DEFAULT;
        Vec origin = invModelTransform.transformPosition(new Vec(screenMouseX, screenMouseY, 1500.0));
        Vec target = invModelTransform.transformPosition(new Vec(screenMouseX, screenMouseY, -500.0));
        if (!Double.isFinite(origin.x()) || !Double.isFinite(origin.y()) || !Double.isFinite(origin.z())
                || !Double.isFinite(target.x()) || !Double.isFinite(target.y()) || !Double.isFinite(target.z())) {
            return null;
        }
        Vec rawDir = target.sub(origin);
        double len = rawDir.length();
        if (!Double.isFinite(len) || len < 1e-6) return null;
        float ox = (float) origin.x(), oy = (float) origin.y(), oz = (float) origin.z();
        float dx = (float) (rawDir.x() / len), dy = (float) (rawDir.y() / len), dz = (float) (rawDir.z() / len);

        List<FreePaintOmniGeometry.Quad> quads = FreePaintOmniGeometry.buildQuads(Face.SOUTH, safeCfg);
        int resSize = safeCfg.resolution().size();

        float bestT = Float.MAX_VALUE;
        PickHit bestHit = null;
        for (var q : quads) {
            float[] hitA = intersectTri(ox, oy, oz, dx, dy, dz,
                    q.x0(), q.y0(), q.z0(), q.x1(), q.y1(), q.z1(), q.x2(), q.y2(), q.z2());
            if (hitA != null && hitA[0] < bestT) {
                bestT = hitA[0];
                double u = (1.0 - hitA[1] - hitA[2]) * q.u0() + hitA[1] * q.u1() + hitA[2] * q.u2();
                double v = (1.0 - hitA[1] - hitA[2]) * q.v0() + hitA[1] * q.v1() + hitA[2] * q.v2();
                bestHit = toPickHit(q.face(), resSize, u, v);
            }
            float[] hitB = intersectTri(ox, oy, oz, dx, dy, dz,
                    q.x0(), q.y0(), q.z0(), q.x2(), q.y2(), q.z2(), q.x3(), q.y3(), q.z3());
            if (hitB != null && hitB[0] < bestT) {
                bestT = hitB[0];
                double u = (1.0 - hitB[1] - hitB[2]) * q.u0() + hitB[1] * q.u2() + hitB[2] * q.u3();
                double v = (1.0 - hitB[1] - hitB[2]) * q.v0() + hitB[1] * q.v2() + hitB[2] * q.v3();
                bestHit = toPickHit(q.face(), resSize, u, v);
            }
        }
        return bestHit;
    }

    private static PickHit toPickHit(PaintFace face, int resSize, double u, double v) {
        if (face == null || resSize <= 0 || !Double.isFinite(u) || !Double.isFinite(v)) return null;
        double wu = u - Math.floor(u);
        double wv = v - Math.floor(v);
        int px = clampInt((int) Math.floor(wu * resSize), 0, resSize - 1);
        int py = clampInt((int) Math.floor(wv * resSize), 0, resSize - 1);
        return new PickHit(face, px, py, wu, wv);
    }

    private static float[] intersectTri(float ox, float oy, float oz,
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

    private static float wrapDeg(float deg) { return FreePaintViewportController.wrapDeg(deg); }
    private static float clamp(float val, float min, float max) { return Math.max(min, Math.min(max, val)); }
    private static int clampInt(int val, int min, int max) { return Math.max(min, Math.min(max, val)); }
    private static float lerp(float t, float a, float b) { return a + (b - a) * t; }
}
