package willow.train.hexie.custom.paint;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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
public final class FreePaintViewportController extends PaintViewport {
    /** Exact 3D ray-pick hit on one of the 6 panel faces. */
    public record PickHit(PaintFace face, int px, int py, double u, double v) {}

    public static final float MIN_ZOOM = 0.65f;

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

    public FreePaintViewportController() {
        super(DEFAULT_YAW, DEFAULT_PITCH, DEFAULT_ZOOM, MIN_ZOOM);
    }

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
        if (face != null) markAllDirty();
    }

    public void snapToFace(PaintFace face) {
        snapToFace(face, System.currentTimeMillis());
    }

    public void snapToFace(PaintFace face, long nowMs) {
        snapFace(face, 88.0f, face != null && face.isSide() ? 1.55f : 1.18f, nowMs);
    }

    /**
     * Builds Channel B {@link DynamicTextureSpec} descriptors for all 6 preview faces,
     * compositing erased/transparent pixels over the studio checkerboard verbatim.
     */
    public static List<DynamicTextureSpec> buildFaceTextureSpecs(long rev, int resSize,
                                                                 Function<PaintFace, int[]> pixelProvider) {
        return previewTextures(rev, resSize, pixelProvider, PaintFace.values(),
                FreePaintViewportController::previewMaterialId);
    }

    /**
     * Returns a Channel B {@link RenderSubmission} uploading preview face textures whenever
     * {@code rev} changes or any face was marked dirty, or {@code null} when already up to date.
     */
    public RenderSubmission buildTextureSubmissionIfDirty(long rev, int resSize,
                                                          Function<PaintFace, int[]> pixelProvider) {
        return uploadTextures(rev, TEXTURE_SOURCE_ID, () -> buildFaceTextureSpecs(rev, resSize, pixelProvider));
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
        float scale = Math.max(1.0f, Math.min(vw, vh - 12) * 0.54f * zoom());
        updateProjection(screenWinX, screenWinY, uiScale, vx, vy, vw, vh, scale, 10, 0.5f, 0.5f, 0.5f);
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
            ProceduralMeshSpec panelMesh = buildPanelMesh(PANEL_GEOMETRY_ID, rev, thickness, minN, maxN, isShadingEnabled());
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
        float localScale = Math.max(1.0f, baseScale * zoom());
        Vec lookAt = computeOrthoLookAt(0.5, 0.5, 0.5, yaw(), pitch(),
                panX() / (double) localScale, (panY() - 5.0f) / (double) localScale);
        double orthoHalfH = (safeH * 0.5) / localScale;

        return new Viewport3DRequest(
                (requestId == null || requestId.isBlank()) ? DEFAULT_VIEWPORT_REQUEST_ID : requestId,
                Viewport3DRequest.Target.GUI_VIEWPORT, safeW, safeH,
                4.0, yaw(), pitch(), 36.0, lookAt,
                Viewport3DRequest.LightingPreset.FLAT_UI,
                groups, List.of(), meshes, List.of(), List.of(gizmo), orthoHalfH);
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
        if (!canPick(screenMouseX, screenMouseY, false)) return null;
        return pickWithInvMatrix(lastInvModelTransform(), screenMouseX, screenMouseY, resSize, thickness, depthOffset);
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

    private static double lerp(double t, double a, double b) {
        return a + (b - a) * t;
    }
}
