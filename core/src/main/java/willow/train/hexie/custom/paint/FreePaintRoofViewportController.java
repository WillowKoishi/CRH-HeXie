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
public final class FreePaintRoofViewportController {
    /** Exact 3D ray-pick hit on one of the 9 roof paint slots. */
    public record PickHit(RoofPaintSlot slot, int px, int py, double u, double v) {}

    public static final float MIN_ZOOM = 0.55f;
    public static final float MAX_ZOOM = 6.0f;
    public static final double SNAP_DURATION_MS = 260.0;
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

    // Camera orbit state (canonical roof uses Face.SOUTH: outer wall faces +Z, extends inward to -Z)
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
    private final Set<RoofPaintSlot> dirtySlots = EnumSet.allOf(RoofPaintSlot.class);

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
        if (slot != null) {
            dirtySlots.add(slot);
        }
    }

    public void markAllDirty() {
        dirtySlots.addAll(EnumSet.allOf(RoofPaintSlot.class));
        uploadedTexRev = -1L;
    }

    public boolean isShadingEnabled() { return shadingEnabled; }
    public void toggleShading() { shadingEnabled = !shadingEnabled; }
    public void setShadingEnabled(boolean enabled) { shadingEnabled = enabled; }

    public float quadShade(float nx, float ny, float nz) {
        return computeShade(nx, ny, nz, shadingEnabled);
    }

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
    public void snapToWallOuter() { snapToWallOuter(System.currentTimeMillis()); }
    public void snapToWallInner() { snapToWallInner(System.currentTimeMillis()); }
    public void snapToEaveOuter() { snapToEaveOuter(System.currentTimeMillis()); }
    public void snapToCeilingInner() { snapToCeilingInner(System.currentTimeMillis()); }
    public void snapToAcDeck() { snapToAcDeck(System.currentTimeMillis()); }
    public void snapToCrown() { snapToCrown(System.currentTimeMillis()); }

    public void snapIsoReset(long nowMs) { startSnap(34.0f, 22.0f, 0.92f, 0.0f, 0.0f, nowMs); }
    public void snapToWallOuter(long nowMs) { startSnap(8.0f, 6.0f, 1.25f, 0.0f, 12.0f, nowMs); }
    public void snapToWallInner(long nowMs) { startSnap(172.0f, -6.0f, 1.25f, 0.0f, 10.0f, nowMs); }
    public void snapToEaveOuter(long nowMs) { startSnap(18.0f, 26.0f, 1.25f, 0.0f, 2.0f, nowMs); }
    public void snapToCeilingInner(long nowMs) { startSnap(158.0f, -42.0f, 0.96f, 0.0f, -4.0f, nowMs); }
    public void snapToAcDeck(long nowMs) { startSnap(18.0f, 68.0f, 0.95f, 0.0f, -2.0f, nowMs); }
    public void snapToCrown(long nowMs) { startSnap(24.0f, 54.0f, 0.96f, 0.0f, -6.0f, nowMs); }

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
     * Builds Channel B {@link DynamicTextureSpec} descriptors for all 9 roof slots,
     * compositing transparent pixels over the studio checkerboard verbatim.
     */
    public static List<DynamicTextureSpec> buildSlotTextureSpecs(long rev, int resSize,
                                                                 Function<RoofPaintSlot, int[]> pixelProvider) {
        if (pixelProvider == null || resSize <= 0) return List.of();
        List<DynamicTextureSpec> specs = new ArrayList<>(RoofPaintSlot.values().length);
        for (RoofPaintSlot slot : RoofPaintSlot.values()) {
            int[] px = pixelProvider.apply(slot);
            if (px == null || px.length < resSize * resSize) continue;
            specs.add(DynamicTextureSpec.tightTopDown(
                    roofPreviewMaterialId(slot), rev, resSize, resSize,
                    FreePaintViewportController.argbToPreviewRgba(px, resSize)));
        }
        return List.copyOf(specs);
    }

    /**
     * Returns a Channel B {@link RenderSubmission} uploading preview slot textures whenever
     * {@code rev} changes or any slot was marked dirty, or {@code null} when already up to date.
     */
    public RenderSubmission buildTextureSubmissionIfDirty(long rev, int resSize,
                                                          Function<RoofPaintSlot, int[]> pixelProvider) {
        if (uploadedTexRev == rev && dirtySlots.isEmpty()) return null;
        List<DynamicTextureSpec> specs = buildSlotTextureSpecs(rev, resSize, pixelProvider);
        if (specs.isEmpty()) return null;
        uploadedTexRev = rev;
        dirtySlots.clear();
        RenderSubmission.Builder b = RenderSubmission.builder(TEXTURE_SOURCE_ID, rev, 0.0f);
        for (DynamicTextureSpec spec : specs) {
            b.addDynamicTexture(spec);
        }
        return b.build();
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

        float baseScale = Math.min(vw, vh - 10) * 0.44f;
        float scale = Math.max(1.0f, baseScale * zoom);
        float centerX = vx + vw * 0.5f + panX;
        float centerY = vy + (vh - 6) * 0.5f + panY;

        this.lastTargetScreenX = screenWinX + centerX * safeUiScale;
        this.lastTargetScreenY = screenWinY + centerY * safeUiScale;
        this.lastTargetScreenScale = scale * safeUiScale;

        float pY = pivotY(cfg);
        try {
            Mat4 localModel = Mat4.translation(centerX, centerY, 460.0)
                    .mul(Mat4.scale(scale, -scale, scale))
                    .mul(Mat4.rotationX(Math.toRadians(pitch)))
                    .mul(Mat4.rotationY(Math.toRadians(yaw)))
                    .mul(Mat4.translation(-PIVOT_X, -pY, -PIVOT_Z));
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
            ProceduralMeshSpec roofMesh = buildRoofMesh(ROOF_GEOMETRY_ID, rev, quads, safeCfg, shadingEnabled);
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
        float localScale = Math.max(1.0f, baseScale * zoom);
        Vec lookAt = FreePaintViewportController.computeOrthoLookAt(
                PIVOT_X, pivotY(safeCfg), PIVOT_Z, yaw, pitch,
                panX / (double) localScale, (panY - 3.0f) / (double) localScale);
        double orthoHalfH = (safeH * 0.5) / localScale;

        return new Viewport3DRequest(
                (requestId == null || requestId.isBlank()) ? DEFAULT_VIEWPORT_REQUEST_ID : requestId,
                Viewport3DRequest.Target.GUI_VIEWPORT, safeW, safeH,
                4.5, yaw, pitch, 38.0, lookAt,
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
        return new ProceduralMeshSpec(geomId, rev, tris);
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

            Vec a = bilerp(q, su0, sv0, 0.004f);
            Vec b = bilerp(q, su0, sv1, 0.004f);
            Vec c = bilerp(q, su1, sv1, 0.004f);
            Vec d = bilerp(q, su1, sv0, 0.004f);
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(a, b, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(b, c, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(c, d, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
            out.add(GizmoOverlaySubmission.GizmoPrimitive.line(d, a, HOVER_PIXEL_BOX_COLOR, 2.0f, true));
            break;
        }
    }

    private static Vec bilerp(FreePaintRoofGeometry.Quad q, double su, double sv, float normalBias) {
        float x0 = lerp((float) su, q.x0(), q.x3());
        float y0 = lerp((float) su, q.y0(), q.y3());
        float z0 = lerp((float) su, q.z0(), q.z3());
        float x1 = lerp((float) su, q.x1(), q.x2());
        float y1 = lerp((float) su, q.y1(), q.y2());
        float z1 = lerp((float) su, q.z1(), q.z2());
        return new Vec(
                lerp((float) sv, x0, x1) + q.nx() * normalBias,
                lerp((float) sv, y0, y1) + q.ny() * normalBias,
                lerp((float) sv, z0, z1) + q.nz() * normalBias);
    }

    /**
     * Exact Möller-Trumbore ray-triangle picking matching original {@code FreePaintRoof3DViewport.pick} verbatim.
     */
    public PickHit pick(double screenX, double screenY, RoofConfig cfg, boolean previewAcCutout) {
        if (!hasValidMatrix || lastScreenX1 <= lastScreenX0 || lastScreenY1 <= lastScreenY0) return null;
        if (!Double.isFinite(screenX) || !Double.isFinite(screenY)) return null;
        if (screenX < lastScreenX0 || screenX > lastScreenX1
                || screenY < lastScreenY0 || screenY > lastScreenY1) {
            return null;
        }
        return pickWithInvMatrix(lastInvModelTransform, screenX, screenY, cfg, previewAcCutout);
    }

    public Optional<PickHit> rayPick(double screenX, double screenY, RoofConfig cfg, boolean previewAcCutout) {
        return Optional.ofNullable(pick(screenX, screenY, cfg, previewAcCutout));
    }

    /** Pure-Java testable Möller-Trumbore raycast entrypoint using {@code :core} {@link Mat4}. */
    public static PickHit pickWithInvMatrix(Mat4 invModelTransform,
                                            double screenX, double screenY,
                                            RoofConfig cfg, boolean previewAcCutout) {
        if (invModelTransform == null || !Double.isFinite(screenX) || !Double.isFinite(screenY)) return null;
        RoofConfig safeCfg = cfg != null ? cfg : RoofConfig.DEFAULT;
        Vec origin = invModelTransform.transformPosition(new Vec(screenX, screenY, 1500.0));
        Vec target = invModelTransform.transformPosition(new Vec(screenX, screenY, -500.0));
        if (!Double.isFinite(origin.x()) || !Double.isFinite(origin.y()) || !Double.isFinite(origin.z())
                || !Double.isFinite(target.x()) || !Double.isFinite(target.y()) || !Double.isFinite(target.z())) {
            return null;
        }
        Vec rawDir = target.sub(origin);
        double len = rawDir.length();
        if (!Double.isFinite(len) || len < 1e-6) return null;
        float ox = (float) origin.x(), oy = (float) origin.y(), oz = (float) origin.z();
        float dx = (float) (rawDir.x() / len), dy = (float) (rawDir.y() / len), dz = (float) (rawDir.z() / len);

        List<FreePaintRoofGeometry.Quad> quads = FreePaintRoofGeometry.buildQuads(Face.SOUTH, safeCfg, previewAcCutout);
        int resSize = safeCfg.resolution().size();

        float bestT = Float.MAX_VALUE;
        PickHit bestHit = null;

        for (var q : quads) {
            // Test both triangles of every quad (including solid caps so occluded back surfaces cannot be painted through!)
            float[] hitA = intersectTri(ox, oy, oz, dx, dy, dz,
                    q.x0(), q.y0(), q.z0(), q.x1(), q.y1(), q.z1(), q.x2(), q.y2(), q.z2());
            if (hitA != null && hitA[0] < bestT) {
                bestT = hitA[0];
                bestHit = toPickHit(q, resSize,
                        (1.0f - hitA[1] - hitA[2]) * q.u0() + hitA[1] * q.u1() + hitA[2] * q.u2(),
                        (1.0f - hitA[1] - hitA[2]) * q.v0() + hitA[1] * q.v1() + hitA[2] * q.v2());
            }
            float[] hitB = intersectTri(ox, oy, oz, dx, dy, dz,
                    q.x0(), q.y0(), q.z0(), q.x2(), q.y2(), q.z2(), q.x3(), q.y3(), q.z3());
            if (hitB != null && hitB[0] < bestT) {
                bestT = hitB[0];
                bestHit = toPickHit(q, resSize,
                        (1.0f - hitB[1] - hitB[2]) * q.u0() + hitB[1] * q.u2() + hitB[2] * q.u3(),
                        (1.0f - hitB[1] - hitB[2]) * q.v0() + hitB[1] * q.v2() + hitB[2] * q.v3());
            }
        }
        return bestHit;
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

    /** Möller-Trumbore ray-triangle intersection returning {@code {t, b1, b2}} or {@code null}. */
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

    private static float wrapDeg(float deg) {
        return FreePaintViewportController.wrapDeg(deg);
    }

    private static float clamp(float val, float min, float max) {
        return Math.max(min, Math.min(max, val));
    }

    private static double clampDouble(double val, double min, double max) {
        return Math.max(min, Math.min(max, val));
    }

    private static int clampInt(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }

    private static float lerp(float t, float a, float b) {
        return a + (b - a) * t;
    }
}
