package willow.train.hexie.custom.paint;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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
public final class FreePaintOmniViewportController extends PaintViewport {
    public record PickHit(PaintFace face, int px, int py, double u, double v) {}

    public static final float MIN_ZOOM = 0.42f;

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

    public FreePaintOmniViewportController() {
        super(DEFAULT_YAW, DEFAULT_PITCH, DEFAULT_ZOOM, MIN_ZOOM);
    }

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
        if (face != null) markAllDirty();
    }

    public void snapToFace(PaintFace face) { snapToFace(face, System.currentTimeMillis()); }

    public void snapToFace(PaintFace face, long nowMs) {
        snapFace(face, 82.0f, 1.05f, nowMs);
    }

    public static List<DynamicTextureSpec> buildFaceTextureSpecs(long rev, int resSize,
                                                                 Function<PaintFace, int[]> pixelProvider) {
        return previewTextures(rev, resSize, pixelProvider, PaintFace.values(),
                FreePaintOmniViewportController::omniPreviewMaterialId);
    }

    public RenderSubmission buildTextureSubmissionIfDirty(long rev, int resSize,
                                                          Function<PaintFace, int[]> pixelProvider) {
        return uploadTextures(rev, TEXTURE_SOURCE_ID, () -> buildFaceTextureSpecs(rev, resSize, pixelProvider));
    }

    public float computeAutoFitScale(int vw, int vh, OmniConfig cfg) {
        OmniConfig safe = cfg != null ? cfg : OmniConfig.DEFAULT;
        float maxSpan = Math.max(16.0f, Math.max(safe.sizeX(), Math.max(safe.sizeY(), safe.sizeZ()))) / 16.0f;
        float maxOff = Math.max(Math.abs(safe.offsetX()), Math.max(Math.abs(safe.offsetY()), Math.abs(safe.offsetZ()))) / 16.0f;
        float extent = Math.max(1.0f, maxSpan * 0.65f + maxOff * 0.45f);
        return Math.max(1.0f, (Math.min(vw, vh - 10) * 0.50f / extent) * zoom());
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
        float scale = computeAutoFitScale(vw, vh, cfg);
        updateProjection(screenWinX, screenWinY, uiScale, vx, vy, vw, vh, scale, 6, 0.5f, 0.5f, 0.5f);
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
            ProceduralMeshSpec omniMesh = buildOmniMesh(OMNI_GEOMETRY_ID, rev, quads, isShadingEnabled());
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
        Vec lookAt = computeOrthoLookAt(
                0.5, 0.5, 0.5, yaw(), pitch(),
                panX() / (double) localScale, (panY() - 3.0f) / (double) localScale);
        double orthoHalfH = (safeH * 0.5) / localScale;

        return new Viewport3DRequest(
                (requestId == null || requestId.isBlank()) ? DEFAULT_VIEWPORT_REQUEST_ID : requestId,
                Viewport3DRequest.Target.GUI_VIEWPORT, safeW, safeH,
                4.5, yaw(), pitch(), 38.0, lookAt,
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
        return ProceduralMeshSpec.temporary(geomId, rev, tris);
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

            Vec p0 = q.point(fu0, fv0, 0.003f);
            Vec p1 = q.point(fu0, fv1, 0.003f);
            Vec p2 = q.point(fu1, fv1, 0.003f);
            Vec p3 = q.point(fu1, fv0, 0.003f);
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p0, p1, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p1, p2, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p2, p3, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(p3, p0, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
        }
    }

    public PickHit pick(double screenMouseX, double screenMouseY, OmniConfig cfg) {
        if (!canPick(screenMouseX, screenMouseY, true)) return null;
        return pickWithInvMatrix(lastInvModelTransform(), screenMouseX, screenMouseY, cfg);
    }

    public Optional<PickHit> rayPick(double screenMouseX, double screenMouseY, OmniConfig cfg) {
        return Optional.ofNullable(pick(screenMouseX, screenMouseY, cfg));
    }

    public static PickHit pickWithInvMatrix(Mat4 invModelTransform,
                                            double screenMouseX, double screenMouseY,
                                            OmniConfig cfg) {
        OmniConfig safeCfg = cfg != null ? cfg : OmniConfig.DEFAULT;
        var hit = pickQuad(invModelTransform, screenMouseX, screenMouseY,
                () -> FreePaintOmniGeometry.buildQuads(Face.SOUTH, safeCfg));
        return hit == null ? null : toPickHit(hit.quad().face(), safeCfg.resolution().size(), hit.u(), hit.v());
    }

    private static PickHit toPickHit(PaintFace face, int resSize, double u, double v) {
        if (face == null || resSize <= 0 || !Double.isFinite(u) || !Double.isFinite(v)) return null;
        double wu = u - Math.floor(u);
        double wv = v - Math.floor(v);
        int px = clampInt((int) Math.floor(wu * resSize), 0, resSize - 1);
        int py = clampInt((int) Math.floor(wv * resSize), 0, resSize - 1);
        return new PickHit(face, px, py, wu, wv);
    }
}
