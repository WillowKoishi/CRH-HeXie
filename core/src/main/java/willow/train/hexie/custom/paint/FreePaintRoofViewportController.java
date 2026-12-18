package willow.train.hexie.custom.paint;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.paint.FreePaintConfigs.RoofConfig;
import willow.train.hexie.custom.paint.PaintTypes.RoofPaintSlot;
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
 * Pure-Java 17 interactive 3D direct-paint viewport controller for Free Paint Roof (随心涂·车棚).
 *
 * <p>Faithful 1:1 port of original {@code FreePaintRoof3DViewport}: 360° orbit, pan, zoom, 7 smooth
 * 260ms cubic ease-out zone camera presets, AC-cutout preview, soft studio key+fill shading toggle,
 * 1×1×1 reference wireframe, zone accent outlines, hovered 3D pixel highlight box, and exact
 * Möller-Trumbore ray-triangle picking across all 9 split surface slots using pure {@code :core}
 * {@link Mat4} and emitting API-6 Channel D ({@link Viewport3DRequest}) + Channel E
 * ({@link GizmoOverlaySubmission}) + Channel B ({@link DynamicTextureSpec}).</p>
 */
public final class FreePaintRoofViewportController extends PaintViewport {
    /** Exact 3D ray-pick hit on one of the 9 roof paint slots. */
    public record PickHit(RoofPaintSlot slot, int px, int py, double u, double v) {}

    public static final float MIN_ZOOM = 0.55f;
    public static final float PIVOT_X = 0.5f;
    public static final float PIVOT_Z = 0.22f;

    public static final float DEFAULT_YAW = 34.0f;
    public static final float DEFAULT_PITCH = 22.0f;
    public static final float DEFAULT_ZOOM = 0.92f;

    public static final long GROUP_ROOF = 0x46505246_00000001L;
    public static final String DEFAULT_VIEWPORT_REQUEST_ID = "fp_roof_vp";
    public static final String ROOF_GEOMETRY_ID = "fp_roof_studio_3d";
    public static final String GIZMO_CHANNEL_ID = "fp_roof_studio_3d_gizmo";
    public static final String TEXTURE_SOURCE_ID = "free_paint_roof_studio_tex";

    public static final int STUDIO_BG_TOP = 0xFF1D2430;
    public static final int STUDIO_BG_BOTTOM = 0xFF12161E;
    public static final int STUDIO_OUTLINE_COLOR = 0xFF4A5568;
    public static final int UNIT_CUBE_WIREFRAME_COLOR = 0x4E87B9EB;
    public static final int ZONE_WALL_COLOR = 0x73F55C56;
    public static final int ZONE_EAVE_COLOR = 0x73F5B93E;
    public static final int ZONE_CROWN_COLOR = 0x7348A8FF;
    public static final int HOVER_PIXEL_BOX_COLOR = 0xEBFFFFFF;

    public FreePaintRoofViewportController() {
        super(DEFAULT_YAW, DEFAULT_PITCH, DEFAULT_ZOOM, MIN_ZOOM);
    }

    public static String roofPreviewHash(RoofPaintSlot slot) {
        return String.format(
                "00000000000000000000000000000000000000000000000000000000000001%02x",
                slot.ordinal() + 1);
    }

    public static String roofPreviewMaterialId(RoofPaintSlot slot) {
        return "paint:" + roofPreviewHash(slot);
    }

    public static float pivotY(RoofConfig cfg) {
        if (cfg == null) cfg = RoofConfig.DEFAULT;
        return 0.52f + ((cfg.wallHeight() - 5.0f) * 0.5f + cfg.verticalOffset()) / 16.0f;
    }

    public static float computeShade(float nx, float ny, float nz, boolean shaded) {
        if (!shaded) return 1.0f;
        // Soft studio key + fill light (verbatim from original FreePaintRoof3DViewport)
        float l1 = Math.max(0.0f, nx * 0.35f + ny * 0.78f + nz * 0.52f);
        float l2 = Math.max(0.0f, -nx * 0.45f - ny * 0.35f - nz * 0.45f);
        return clamp(0.68f + l1 * 0.32f + l2 * 0.14f, 0.62f, 1.0f);
    }

    public void markSlotDirty(RoofPaintSlot slot) {
        if (slot != null) markAllDirty();
    }

    public float quadShade(float nx, float ny, float nz) {
        return computeShade(nx, ny, nz, isShadingEnabled());
    }

    public void snapToWallOuter() { snapToWallOuter(System.currentTimeMillis()); }
    public void snapToWallInner() { snapToWallInner(System.currentTimeMillis()); }
    public void snapToEaveOuter() { snapToEaveOuter(System.currentTimeMillis()); }
    public void snapToCeilingInner() { snapToCeilingInner(System.currentTimeMillis()); }
    public void snapToAcDeck() { snapToAcDeck(System.currentTimeMillis()); }
    public void snapToCrown() { snapToCrown(System.currentTimeMillis()); }

    public void snapToWallOuter(long nowMs) { startSnap(8.0f, 6.0f, 1.25f, 0.0f, 12.0f, nowMs); }
    public void snapToWallInner(long nowMs) { startSnap(172.0f, -6.0f, 1.25f, 0.0f, 10.0f, nowMs); }
    public void snapToEaveOuter(long nowMs) { startSnap(18.0f, 26.0f, 1.25f, 0.0f, 2.0f, nowMs); }
    public void snapToCeilingInner(long nowMs) { startSnap(158.0f, -42.0f, 0.96f, 0.0f, -4.0f, nowMs); }
    public void snapToAcDeck(long nowMs) { startSnap(18.0f, 68.0f, 0.95f, 0.0f, -2.0f, nowMs); }
    public void snapToCrown(long nowMs) { startSnap(24.0f, 54.0f, 0.96f, 0.0f, -6.0f, nowMs); }

    /**
     * Builds Channel B {@link DynamicTextureSpec} descriptors for all 9 roof slots,
     * compositing transparent pixels over the studio checkerboard verbatim.
     */
    public static List<DynamicTextureSpec> buildSlotTextureSpecs(long rev, int resSize,
                                                                 Function<RoofPaintSlot, int[]> pixelProvider) {
        return previewTextures(rev, resSize, pixelProvider, RoofPaintSlot.values(),
                FreePaintRoofViewportController::roofPreviewMaterialId);
    }

    /**
     * Returns a Channel B {@link RenderSubmission} uploading preview slot textures whenever
     * {@code rev} changes or any slot was marked dirty, or {@code null} when already up to date.
     */
    public RenderSubmission buildTextureSubmissionIfDirty(long rev, int resSize,
                                                          Function<RoofPaintSlot, int[]> pixelProvider) {
        return uploadTextures(rev, TEXTURE_SOURCE_ID, () -> buildSlotTextureSpecs(rev, resSize, pixelProvider));
    }

    public void prepareTargetForEntrance(int vx, int vy, int vw, int vh, RoofConfig cfg) {
        prepareTargetForEntrance(0, 0, 1.0f, vx, vy, vw, vh, cfg, System.currentTimeMillis());
    }

    public void prepareTargetForEntrance(int screenWinX, int screenWinY, float uiScale,
                                         int vx, int vy, int vw, int vh, RoofConfig cfg) {
        prepareTargetForEntrance(screenWinX, screenWinY, uiScale, vx, vy, vw, vh, cfg, System.currentTimeMillis());
    }

    public void prepareTargetForEntrance(int screenWinX, int screenWinY, float uiScale,
                                         int vx, int vy, int vw, int vh, RoofConfig cfg, long nowMs) {
        tickSnap(nowMs);
        updateTransformCache(screenWinX, screenWinY, uiScale, vx, vy, vw, vh, cfg);
    }

    public void updateTransformCache(int vx, int vy, int vw, int vh, RoofConfig cfg) {
        updateTransformCache(0, 0, 1.0f, vx, vy, vw, vh, cfg);
    }

    public void updateTransformCache(int screenWinX, int screenWinY, float uiScale,
                                     int vx, int vy, int vw, int vh, RoofConfig cfg) {
        float scale = Math.max(1.0f, Math.min(vw, vh - 10) * 0.44f * zoom());
        updateProjection(screenWinX, screenWinY, uiScale, vx, vy, vw, vh, scale, 6, PIVOT_X, pivotY(cfg), PIVOT_Z);
    }

    /**
     * Emits the complete API-6 Channel D {@link Viewport3DRequest} (with inline Channel C roof mesh
     * and Channel E unit block wireframe, zone accent outline, and hovered pixel box).
     */
    public Viewport3DRequest buildViewportRequest(int vx, int vy, int vw, int vh,
                                                  long rev, RoofConfig cfg, boolean previewAcCutout,
                                                  boolean showGrid, RoofPaintSlot.Zone highlightZone,
                                                  PickHit hovered, boolean hideBody) {
        return buildViewportRequest(DEFAULT_VIEWPORT_REQUEST_ID, 0, 0, 1.0f, vx, vy, vw, vh, rev, cfg,
                previewAcCutout, showGrid, highlightZone, hovered, hideBody, System.currentTimeMillis());
    }

    public Viewport3DRequest buildViewportRequest(String requestId, int vx, int vy, int vw, int vh,
                                                  long rev, RoofConfig cfg, boolean previewAcCutout,
                                                  boolean showGrid, RoofPaintSlot.Zone highlightZone,
                                                  PickHit hovered, boolean hideBody, long nowMs) {
        return buildViewportRequest(requestId, 0, 0, 1.0f, vx, vy, vw, vh, rev, cfg,
                previewAcCutout, showGrid, highlightZone, hovered, hideBody, nowMs);
    }

    public Viewport3DRequest buildViewportRequest(int screenWinX, int screenWinY, float uiScale,
                                                  int vx, int vy, int vw, int vh,
                                                  long rev, RoofConfig cfg, boolean previewAcCutout,
                                                  boolean showGrid, RoofPaintSlot.Zone highlightZone,
                                                  PickHit hovered, boolean hideBody) {
        return buildViewportRequest(DEFAULT_VIEWPORT_REQUEST_ID, screenWinX, screenWinY, uiScale,
                vx, vy, vw, vh, rev, cfg, previewAcCutout, showGrid, highlightZone, hovered,
                hideBody, System.currentTimeMillis());
    }

    public Viewport3DRequest buildViewportRequest(String requestId, int screenWinX, int screenWinY, float uiScale,
                                                  int vx, int vy, int vw, int vh,
                                                  long rev, RoofConfig cfg, boolean previewAcCutout,
                                                  boolean showGrid, RoofPaintSlot.Zone highlightZone,
                                                  PickHit hovered, boolean hideBody, long nowMs) {
        tickSnap(nowMs);
        RoofConfig safeCfg = cfg != null ? cfg : RoofConfig.DEFAULT;
        int resSize = safeCfg.resolution().size();
        updateTransformCache(screenWinX, screenWinY, uiScale, vx, vy, vw, vh, safeCfg);

        List<FreePaintRoofGeometry.Quad> quads = FreePaintRoofGeometry.buildQuads(Face.SOUTH, safeCfg, previewAcCutout);

        List<ProceduralMeshSpec> meshes = List.of();
        List<ActionGroupFrame> groups = List.of();
        if (!hideBody) {
            ProceduralMeshSpec roofMesh = buildRoofMesh(ROOF_GEOMETRY_ID, rev, quads, safeCfg, isShadingEnabled());
            meshes = List.of(roofMesh);
            groups = List.of(new ActionGroupFrame(
                    GROUP_ROOF, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                    rev, RenderPose.IDENTITY, Optional.empty(),
                    List.of(ModelPartRef.of(ROOF_GEOMETRY_ID, "solid")), InstanceParams.DEFAULT));
        }

        GizmoOverlaySubmission gizmo = buildRoofGizmos(quads, resSize, showGrid, highlightZone, hovered, hideBody);

        int safeW = Math.max(1, vw);
        int safeH = Math.max(1, vh);
        float baseScale = Math.min(safeW, safeH - 10) * 0.44f;
        float localScale = Math.max(1.0f, baseScale * zoom());
        Vec lookAt = computeOrthoLookAt(
                PIVOT_X, pivotY(safeCfg), PIVOT_Z, yaw(), pitch(),
                panX() / (double) localScale, (panY() - 3.0f) / (double) localScale);
        double orthoHalfH = (safeH * 0.5) / localScale;

        return new Viewport3DRequest(
                (requestId == null || requestId.isBlank()) ? DEFAULT_VIEWPORT_REQUEST_ID : requestId,
                Viewport3DRequest.Target.GUI_VIEWPORT, safeW, safeH,
                4.5, yaw(), pitch(), 38.0, lookAt,
                Viewport3DRequest.LightingPreset.FLAT_UI,
                groups, List.of(), meshes, List.of(), List.of(gizmo), orthoHalfH);
    }

    public static ProceduralMeshSpec buildRoofMesh(String geomId, long rev,
                                                   List<FreePaintRoofGeometry.Quad> quads,
                                                   RoofConfig cfg, boolean shaded) {
        RoofConfig safeCfg = cfg != null ? cfg : RoofConfig.DEFAULT;
        int edgeRgb = safeCfg.edgeColorRgb();
        int gutterRgb = safeCfg.gutterColorRgb();
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(quads.size() * 2);
        int fid = 0;
        for (var q : quads) {
            String mat;
            float cr = 1.0f, cg = 1.0f, cb = 1.0f;
            if (q.kind() == FreePaintRoofGeometry.QuadKind.SLOT_TEXTURE && q.slot() != null) {
                mat = roofPreviewMaterialId(q.slot());
            } else if (q.kind() == FreePaintRoofGeometry.QuadKind.GUTTER_SOLID) {
                mat = "solid";
                cr = ((gutterRgb >>> 16) & 0xFF) / 255.0f;
                cg = ((gutterRgb >>> 8) & 0xFF) / 255.0f;
                cb = (gutterRgb & 0xFF) / 255.0f;
            } else {
                mat = "solid";
                cr = ((edgeRgb >>> 16) & 0xFF) / 255.0f;
                cg = ((edgeRgb >>> 8) & 0xFF) / 255.0f;
                cb = (edgeRgb & 0xFF) / 255.0f;
            }
            float shade = computeShade(q.nx(), q.ny(), q.nz(), shaded);
            int r = clampInt(Math.round(cr * shade * 255.0f), 0, 255);
            int g = clampInt(Math.round(cg * shade * 255.0f), 0, 255);
            int b = clampInt(Math.round(cb * shade * 255.0f), 0, 255);
            int argb = 0xFF000000 | (r << 16) | (g << 8) | b;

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

    public static GizmoOverlaySubmission buildRoofGizmos(List<FreePaintRoofGeometry.Quad> quads,
                                                         int resSize, boolean showGrid,
                                                         RoofPaintSlot.Zone highlightZone,
                                                         PickHit hovered, boolean hideBody) {
        List<GizmoOverlaySubmission.GizmoPrimitive> prims = new ArrayList<>(64);
        prims.add(GizmoOverlaySubmission.GizmoPrimitive.wireframeBox(
                new Vec(0, 0, 0), new Vec(1, 1, 1), UNIT_CUBE_WIREFRAME_COLOR, 1.0f, true));
        if (!hideBody) {
            if (highlightZone != null) {
                appendZoneAccentOutline(prims, quads, highlightZone);
            }
            if (showGrid && hovered != null) {
                appendHoveredPixelOverlay(prims, quads, resSize, hovered);
            }
        }
        return new GizmoOverlaySubmission(GIZMO_CHANNEL_ID, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, prims);
    }

    private static void appendZoneAccentOutline(List<GizmoOverlaySubmission.GizmoPrimitive> out,
                                                List<FreePaintRoofGeometry.Quad> quads,
                                                RoofPaintSlot.Zone zone) {
        int argb = switch (zone) {
            case WALL -> ZONE_WALL_COLOR;
            case EAVE -> ZONE_EAVE_COLOR;
            case CROWN -> ZONE_CROWN_COLOR;
        };
        float eps = 0.002f;
        for (var q : quads) {
            if (q.zone() != zone || q.kind() != FreePaintRoofGeometry.QuadKind.SLOT_TEXTURE) continue;
            float ox = q.nx() * eps, oy = q.ny() * eps, oz = q.nz() * eps;
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(
                    new Vec(q.x0() + ox, q.y0() + oy, q.z0() + oz),
                    new Vec(q.x1() + ox, q.y1() + oy, q.z1() + oz), argb, 1.5f, true));
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(
                    new Vec(q.x2() + ox, q.y2() + oy, q.z2() + oz),
                    new Vec(q.x3() + ox, q.y3() + oy, q.z3() + oz), argb, 1.5f, true));
        }
    }

    private static void appendHoveredPixelOverlay(List<GizmoOverlaySubmission.GizmoPrimitive> out,
                                                  List<FreePaintRoofGeometry.Quad> quads,
                                                  int resSize, PickHit hit) {
        if (resSize <= 0) return;
        double uMin = hit.px() / (double) resSize;
        double uMax = (hit.px() + 1) / (double) resSize;
        double vMin = hit.py() / (double) resSize;
        double vMax = (hit.py() + 1) / (double) resSize;

        for (var q : quads) {
            if (q.slot() != hit.slot()) continue;
            float qVMin = Math.min(q.v0(), q.v1());
            float qVMax = Math.max(q.v0(), q.v1());
            if (hit.v() < qVMin - 1e-4 || hit.v() > qVMax + 1e-4) continue;
            double vDen = q.v1() - q.v0();
            double uDen = q.u3() - q.u0();
            if (Math.abs(vDen) < 1e-6 || Math.abs(uDen) < 1e-6) continue;
            double sv0 = clampDouble((vMin - q.v0()) / vDen, 0.0, 1.0);
            double sv1 = clampDouble((vMax - q.v0()) / vDen, 0.0, 1.0);
            double su0 = clampDouble((uMin - q.u0()) / uDen, 0.0, 1.0);
            double su1 = clampDouble((uMax - q.u0()) / uDen, 0.0, 1.0);

            Vec a = q.point((float) su0, (float) sv0, 0.004f);
            Vec b = q.point((float) su0, (float) sv1, 0.004f);
            Vec c = q.point((float) su1, (float) sv1, 0.004f);
            Vec d = q.point((float) su1, (float) sv0, 0.004f);
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(a, b, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(b, c, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c, d, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(d, a, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
            break;
        }
    }

    /**
     * Exact Möller-Trumbore ray-triangle picking matching original {@code FreePaintRoof3DViewport.pick} verbatim.
     */
    public PickHit pick(double screenX, double screenY, RoofConfig cfg, boolean previewAcCutout) {
        if (!canPick(screenX, screenY, true)) return null;
        return pickWithInvMatrix(lastInvModelTransform(), screenX, screenY, cfg, previewAcCutout);
    }

    public Optional<PickHit> rayPick(double screenX, double screenY, RoofConfig cfg, boolean previewAcCutout) {
        return Optional.ofNullable(pick(screenX, screenY, cfg, previewAcCutout));
    }

    /** Pure-Java testable Möller-Trumbore raycast entrypoint using {@code :core} {@link Mat4}. */
    public static PickHit pickWithInvMatrix(Mat4 invModelTransform,
                                            double screenX, double screenY,
                                            RoofConfig cfg, boolean previewAcCutout) {
        RoofConfig safeCfg = cfg != null ? cfg : RoofConfig.DEFAULT;
        var hit = pickQuad(invModelTransform, screenX, screenY,
                () -> FreePaintRoofGeometry.buildQuads(Face.SOUTH, safeCfg, previewAcCutout));
        return hit == null ? null : toPickHit(hit.quad(), safeCfg.resolution().size(), hit.u(), hit.v());
    }

    private static PickHit toPickHit(FreePaintRoofGeometry.Quad q, int resSize, double u, double v) {
        if (q.kind() != FreePaintRoofGeometry.QuadKind.SLOT_TEXTURE || q.slot() == null
                || resSize <= 0 || !Double.isFinite(u) || !Double.isFinite(v)) {
            return null;
        }
        int px = clampInt((int) Math.floor(u * resSize), 0, resSize - 1);
        int py = clampInt((int) Math.floor(v * resSize), 0, resSize - 1);
        return new PickHit(q.slot(), px, py, u, v);
    }
}
