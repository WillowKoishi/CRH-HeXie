package willow.train.hexie.custom.workbench;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.workbench.ModelWorkbenchEditorState.ToolMode;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.NodeType;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.GizmoOverlaySubmission.GizmoPrimitive;
import willow.train.hexie.render.RenderPose;

/**
 * Pure-Java 17 API-6 Channel E gizmo/overlay builder and projective screen-to-world picking engine
 * for the Model Workbench ("忘了") editor.
 *
 * <p>Migrates {@code ModelWorkbenchOverlayRenderer.java} verbatim into {@code :core} with ZERO
 * Minecraft, NeoForge, JOML, LWJGL, {@code BufferBuilder}, or {@code VertexConsumer} dependencies:</p>
 * <ul>
 *   <li>Emits the Blockbench 13x13 reference grid ({@code half = 6}), golden 1x1 anchor footprint,
 *       Red X / Blue Z axes, cross-block static/door/selected collision boxes (filled + wireframe),
 *       selected node bounding box wireframe, and X-ray RGB 3D Move/Rotate/Scale Gizmo
 *       ({@value #ROTATE_RING_RENDER_SEGMENTS}-segment rings, pivot crosshair, tip handles) via API-6
 *       Channel E ({@link GizmoOverlaySubmission}).</li>
 *   <li>Provides pixel-accurate projective world/viewport projection, 3D gizmo axis picking
 *       ({@value #ROTATE_RING_PICK_SEGMENTS}-segment rings, {@value #PICK_THRESHOLD_PX} px threshold),
 *       camera-angle-aware axis drag delta computation, unprojection rays, and slab ray-AABB intersection.</li>
 * </ul>
 */
public final class ModelWorkbenchGizmoEngine {

    public static final String CHANNEL_ID = "hexie:workbench_gizmo";

    public static final int AXIS_NONE = 0;
    public static final int AXIS_X = 1;
    public static final int AXIS_Y = 2;
    public static final int AXIS_Z = 3;

    // Exact verbatim geometry & picking constants from ModelWorkbenchOverlayRenderer.java
    public static final int GRID_HALF_EXTENT = 6;
    public static final int ROTATE_RING_RENDER_SEGMENTS = 48;
    public static final int ROTATE_RING_PICK_SEGMENTS = 36;
    public static final float PICK_THRESHOLD_PX = 14.0f;
    public static final float MIN_GIZMO_SCALE = 0.28f;
    public static final float GIZMO_DISTANCE_SCALE = 0.16f;
    public static final float AXIS_PICK_TIP_FACTOR = 1.15f;
    public static final float PIVOT_CROSS_FACTOR = 0.10f;
    public static final float TIP_HALF_WIDTH_FACTOR = 0.085f;
    public static final float MOVE_TIP_LENGTH_MULT = 2.2f;
    public static final float SCALE_TIP_LENGTH_MULT = 1.4f;

    // Exact verbatim ARGB colors derived from ModelWorkbenchOverlayRenderer.java float RGBA constants
    public static final int COLOR_GRID_EVEN = packArgb(0.36f, 0.72f, 0.76f, 0.82f);
    public static final int COLOR_GRID_ODD = packArgb(0.20f, 0.72f, 0.76f, 0.82f);
    public static final int COLOR_ANCHOR_FOOTPRINT = packArgb(0.85f, 1.0f, 0.85f, 0.35f);
    public static final int COLOR_GRID_AXIS_X = packArgb(0.85f, 0.95f, 0.28f, 0.32f);
    public static final int COLOR_GRID_AXIS_Z = packArgb(0.85f, 0.28f, 0.58f, 0.98f);

    public static final int COLOR_BOX_SEL_FILL = packArgb(0.24f, 1.0f, 0.62f, 0.12f);
    public static final int COLOR_BOX_DOOR_FILL = packArgb(0.12f, 0.20f, 0.85f, 0.95f);
    public static final int COLOR_BOX_STATIC_FILL = packArgb(0.12f, 0.98f, 0.72f, 0.18f);
    public static final int COLOR_BOX_SEL_WIRE = packArgb(1.0f, 1.0f, 0.74f, 0.14f);
    public static final int COLOR_BOX_DOOR_WIRE = packArgb(0.78f, 0.22f, 0.92f, 1.0f);
    public static final int COLOR_BOX_STATIC_WIRE = packArgb(0.78f, 1.0f, 0.76f, 0.22f);

    public static final int COLOR_SELECTED_BOUNDS = packArgb(0.95f, 0.24f, 0.58f, 1.0f);
    public static final int COLOR_PIVOT_CROSS = packArgb(0.95f, 1.0f, 1.0f, 1.0f);

    private double[] lastVp;
    private double[] lastInvVp;
    private Vec lastCameraPos = Vec.ZERO;
    private boolean cameraRelativeMatrices = true;
    private boolean hasValidMatrices = false;

    public ModelWorkbenchGizmoEngine() {}

    // ==================== Camera Matrix Capture ====================

    /**
     * Captures camera-relative {@code modelView} and {@code projection} column-major 4x4 matrices
     * (exact parity with {@code ModelWorkbenchOverlayRenderer.render} where world positions are
     * shifted by {@code -cameraWorldPos} prior to multiplying by {@code projection * modelView}).
     */
    public synchronized void updateCameraRelativeMatrices(float[] modelView16, float[] projection16, Vec cameraWorldPos) {
        updateMatricesInternal(toDouble16(modelView16), toDouble16(projection16), cameraWorldPos, true);
    }

    public synchronized void updateCameraRelativeMatrices(double[] modelView16, double[] projection16, Vec cameraWorldPos) {
        updateMatricesInternal(modelView16, projection16, cameraWorldPos, true);
    }

    /**
     * Captures absolute {@code view} and {@code projection} column-major 4x4 matrices where coordinates
     * are projected directly without subtracting {@code cameraPos} (e.g. {@link #lookAtMatrix} or
     * standalone GUI {@link #orbitViewMatrix} studio viewports).
     */
    public synchronized void updateAbsoluteMatrices(double[] view16, double[] projection16, Vec cameraPos) {
        updateMatricesInternal(view16, projection16, cameraPos, false);
    }

    public synchronized void updateAbsoluteMatrices(float[] view16, float[] projection16, Vec cameraPos) {
        updateMatricesInternal(toDouble16(view16), toDouble16(projection16), cameraPos, false);
    }

    /** Convenience helper synthesizing absolute perspective + lookAt matrices from camera parameters. */
    public synchronized void updateFromPerspectiveLookAt(double fovDeg, int vpW, int vpH, double camDist,
                                                         Vec eye, Vec target) {
        Objects.requireNonNull(eye, "eye");
        Objects.requireNonNull(target, "target");
        if (!isFiniteVec(eye) || !isFiniteVec(target)) {
            this.hasValidMatrices = false;
            return;
        }
        double aspect = vpH > 0 ? (double) vpW / (double) vpH : 1.0;
        double safeDist = (Double.isFinite(camDist) && camDist > 0.0) ? camDist : 4.2;
        double far = Math.max(128.0, safeDist * 12.0);
        double[] proj = perspectiveMatrix(fovDeg, aspect, 0.05, far);
        double[] view = lookAtMatrix(eye, target, new Vec(0.0, 1.0, 0.0));
        updateMatricesInternal(view, proj, eye, false);
    }

    /** Convenience helper synthesizing absolute perspective + orbit view matrices matching studio viewports. */
    public synchronized void updateFromOrbitViewport(double fovDeg, int vpW, int vpH, double camDist,
                                                     double yawDeg, double pitchDeg, Vec lookAt) {
        Objects.requireNonNull(lookAt, "lookAt");
        if (!Double.isFinite(yawDeg) || !Double.isFinite(pitchDeg) || !isFiniteVec(lookAt)) {
            this.hasValidMatrices = false;
            return;
        }
        double aspect = vpH > 0 ? (double) vpW / (double) vpH : 1.0;
        double safeDist = (Double.isFinite(camDist) && camDist > 0.0) ? camDist : 4.2;
        double far = Math.max(128.0, safeDist * 12.0);
        double[] proj = perspectiveMatrix(fovDeg, aspect, 0.05, far);
        double[] view = orbitViewMatrix(safeDist, yawDeg, pitchDeg, lookAt);
        Vec eye = cameraEyeFromView(view);
        updateMatricesInternal(view, proj, eye, false);
    }

    private void updateMatricesInternal(double[] view16, double[] proj16, Vec camPos, boolean camRelative) {
        if (!allFinite16(view16) || !allFinite16(proj16) || !isFiniteVec(camPos)) {
            this.hasValidMatrices = false;
            return;
        }
        double[] vp = mul4x4(proj16, view16);
        if (!allFinite16(vp)) {
            this.hasValidMatrices = false;
            return;
        }
        double[] invVp = invert4x4(vp);
        if (invVp == null) {
            this.hasValidMatrices = false;
            return;
        }
        this.lastVp = vp;
        this.lastInvVp = invVp;
        this.lastCameraPos = camPos;
        this.cameraRelativeMatrices = camRelative;
        this.hasValidMatrices = true;
    }

    public synchronized void clearMatrices() {
        this.lastVp = null;
        this.lastInvVp = null;
        this.hasValidMatrices = false;
    }

    public synchronized boolean hasValidMatrices() {
        return hasValidMatrices;
    }

    public synchronized Vec cameraPos() {
        return lastCameraPos;
    }

    // ==================== API-6 Channel E Gizmo Overlay Submission ====================

    /** Returns an empty submission on {@value #CHANNEL_ID} to clear active workbench gizmos on screen close. */
    public static GizmoOverlaySubmission buildEmptyOverlay() {
        return buildEmptyOverlay(CHANNEL_ID);
    }

    public static GizmoOverlaySubmission buildEmptyOverlay(String channelId) {
        String id = (channelId == null || channelId.isBlank()) ? CHANNEL_ID : channelId;
        return new GizmoOverlaySubmission(id, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of());
    }

    /** Builds the complete world-space API-6 Channel E overlay directly from a live {@link ModelWorkbenchEditorState}. */
    public static GizmoOverlaySubmission buildWorldOverlay(
            ModelWorkbenchEditorState state,
            Vec cameraWorldPos,
            Function<String, WorkbenchMeshData> meshLookup
    ) {
        Objects.requireNonNull(state, "state");
        return buildWorldOverlay(
                CHANNEL_ID,
                state.anchorPos(),
                state.currentDraft(),
                state.showGrid(),
                state.selectedCollisionBoxId(),
                state.selectedWorldBounds(meshLookup),
                state.activeGizmoWorldOrigin(),
                cameraWorldPos,
                state.toolMode(),
                state.hoveredGizmoAxis(),
                state.activeGizmoAxis());
    }

    /** Builds the complete world-space API-6 Channel E overlay (grid, collision boxes, selection box, RGB gizmo). */
    public static GizmoOverlaySubmission buildWorldOverlay(
            String channelId,
            Cell anchor,
            SceneConfig draft,
            boolean showGrid,
            String selectedCollisionBoxId,
            float[] selectedWorldBounds,
            Vec gizmoWorldOrigin,
            Vec cameraWorldPos,
            ToolMode mode,
            int hoveredAxis,
            int activeAxis
    ) {
        Objects.requireNonNull(anchor, "anchor");
        String id = (channelId == null || channelId.isBlank()) ? CHANNEL_ID : channelId;
        List<GizmoPrimitive> prims = new ArrayList<>(192);

        double ox = anchor.x() + 0.5;
        double oy = anchor.y();
        double oz = anchor.z() + 0.5;

        if (showGrid) {
            appendReferenceGrid(prims, ox, oy, oz);
        }
        if (draft != null) {
            appendCollisionBoxes(prims, draft, anchor.x(), anchor.y(), anchor.z(), selectedCollisionBoxId);
            appendAnchorTags(prims, draft, anchor.x(), anchor.y(), anchor.z());
        }
        if (selectedWorldBounds != null && selectedWorldBounds.length >= 6) {
            appendSelectionBounds(prims, selectedWorldBounds);
        }
        if (gizmoWorldOrigin != null && cameraWorldPos != null) {
            appendGizmo(prims, gizmoWorldOrigin, cameraWorldPos, mode, hoveredAxis, activeAxis);
        }

        return new GizmoOverlaySubmission(id, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, prims);
    }

    /** Builds the complete scene-local API-6 Channel E overlay (anchor floor center at {@code (0, 0, 0)}) for studio viewports. */
    public static GizmoOverlaySubmission buildLocalOverlay(
            ModelWorkbenchEditorState state,
            Vec cameraLocalPos,
            Function<String, WorkbenchMeshData> meshLookup
    ) {
        Objects.requireNonNull(state, "state");
        return buildLocalOverlay(
                CHANNEL_ID,
                state.currentDraft(),
                state.showGrid(),
                state.selectedCollisionBoxId(),
                state.selectedLocalBounds(meshLookup),
                state.activeGizmoLocalOrigin(),
                cameraLocalPos,
                state.toolMode(),
                state.hoveredGizmoAxis(),
                state.activeGizmoAxis());
    }

    /** Builds a scene-local API-6 Channel E overlay centered at {@code (0, 0, 0)} (collision boxes offset by {@code -0.5} in X/Z). */
    public static GizmoOverlaySubmission buildLocalOverlay(
            String channelId,
            SceneConfig draft,
            boolean showGrid,
            String selectedCollisionBoxId,
            float[] selectedLocalBounds,
            Vec gizmoLocalOrigin,
            Vec cameraLocalPos,
            ToolMode mode,
            int hoveredAxis,
            int activeAxis
    ) {
        String id = (channelId == null || channelId.isBlank()) ? CHANNEL_ID : channelId;
        List<GizmoPrimitive> prims = new ArrayList<>(192);

        if (showGrid) {
            appendReferenceGrid(prims, 0.0, 0.0, 0.0);
        }
        if (draft != null) {
            appendCollisionBoxes(prims, draft, -0.5, 0.0, -0.5, selectedCollisionBoxId);
            appendAnchorTags(prims, draft, -0.5, 0.0, -0.5);
        }
        if (selectedLocalBounds != null && selectedLocalBounds.length >= 6) {
            appendSelectionBounds(prims, selectedLocalBounds);
        }
        if (gizmoLocalOrigin != null && cameraLocalPos != null) {
            appendGizmo(prims, gizmoLocalOrigin, cameraLocalPos, mode, hoveredAxis, activeAxis);
        }

        return new GizmoOverlaySubmission(id, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, prims);
    }

    private static void appendReferenceGrid(List<GizmoPrimitive> out, double ox, double oy, double oz) {
        double y = oy + 0.002;
        int half = GRID_HALF_EXTENT;
        for (int i = -half; i <= half; i++) {
            if (i == 0) continue;
            int col = (i % 2 == 0) ? COLOR_GRID_EVEN : COLOR_GRID_ODD;
            out.add(GizmoPrimitive.line(new Vec(ox + i, y, oz - half), new Vec(ox + i, y, oz + half), col, 1.0f, true));
            out.add(GizmoPrimitive.line(new Vec(ox - half, y, oz + i), new Vec(ox + half, y, oz + i), col, 1.0f, true));
        }

        // Highlight anchor 1x1 block footprint
        double bx0 = ox - 0.5, bx1 = ox + 0.5, bz0 = oz - 0.5, bz1 = oz + 0.5;
        double by = oy + 0.004;
        out.add(GizmoPrimitive.line(new Vec(bx0, by, bz0), new Vec(bx1, by, bz0), COLOR_ANCHOR_FOOTPRINT, 1.5f, true));
        out.add(GizmoPrimitive.line(new Vec(bx1, by, bz0), new Vec(bx1, by, bz1), COLOR_ANCHOR_FOOTPRINT, 1.5f, true));
        out.add(GizmoPrimitive.line(new Vec(bx1, by, bz1), new Vec(bx0, by, bz1), COLOR_ANCHOR_FOOTPRINT, 1.5f, true));
        out.add(GizmoPrimitive.line(new Vec(bx0, by, bz1), new Vec(bx0, by, bz0), COLOR_ANCHOR_FOOTPRINT, 1.5f, true));

        // Red X and Blue Z center axes
        double ay = y + 0.003;
        out.add(GizmoPrimitive.line(new Vec(ox - half, ay, oz), new Vec(ox + half, ay, oz), COLOR_GRID_AXIS_X, 1.5f, true));
        out.add(GizmoPrimitive.line(new Vec(ox, ay, oz - half), new Vec(ox, ay, oz + half), COLOR_GRID_AXIS_Z, 1.5f, true));
    }

    private static final int COLOR_DOOR_INTERACT_FILL = 0x3622D3EE;
    private static final int COLOR_DOOR_INTERACT_WIRE = 0xEE22D3EE;
    private static final int COLOR_DOOR_INTERACT_SEL_FILL = 0x55FFD84D;
    private static final int COLOR_DOOR_INTERACT_SEL_WIRE = 0xFFFFD84D;
    private static final int COLOR_ANCHOR_TAG_WIRE = 0xFF9B5DE5;
    private static final int COLOR_ANCHOR_TAG_FACE = 0x409B5DE5;
    private static final int COLOR_ANCHOR_TAG_ARROW = 0xFFFFD166;

    private static void appendCollisionBoxes(List<GizmoPrimitive> out, SceneConfig cfg,
                                             double baseX, double baseY, double baseZ,
                                             String selectedBoxId) {
        List<CollisionBoxEntryRef> boxes = new ArrayList<>();
        for (Node root : cfg.roots()) {
            collectCollisionBoxRefs(root, false, 0, boxes);
        }
        if (boxes.isEmpty()) return;

        // Translucent filled faces
        for (CollisionBoxEntryRef ref : boxes) {
            CollisionBox cb = ref.box();
            boolean sel = cb.id().equals(selectedBoxId);
            Vec mn = new Vec(baseX + cb.minX(), baseY + cb.minY(), baseZ + cb.minZ());
            Vec mx = new Vec(baseX + cb.maxX(), baseY + cb.maxY(), baseZ + cb.maxZ());
            int fillCol;
            if (ref.doorInteract()) {
                fillCol = sel ? COLOR_DOOR_INTERACT_SEL_FILL : COLOR_DOOR_INTERACT_FILL;
            } else {
                fillCol = sel ? COLOR_BOX_SEL_FILL : (ref.door() ? COLOR_BOX_DOOR_FILL : COLOR_BOX_STATIC_FILL);
            }
            out.add(GizmoPrimitive.filledBox(mn, mx, fillCol, true));
        }

        // Crisp edges
        for (CollisionBoxEntryRef ref : boxes) {
            CollisionBox cb = ref.box();
            boolean sel = cb.id().equals(selectedBoxId);
            Vec mn = new Vec(baseX + cb.minX(), baseY + cb.minY(), baseZ + cb.minZ());
            Vec mx = new Vec(baseX + cb.maxX(), baseY + cb.maxY(), baseZ + cb.maxZ());
            int wireCol;
            if (ref.doorInteract()) {
                wireCol = sel ? COLOR_DOOR_INTERACT_SEL_WIRE : COLOR_DOOR_INTERACT_WIRE;
            } else {
                wireCol = sel ? COLOR_BOX_SEL_WIRE : (ref.door() ? COLOR_BOX_DOOR_WIRE : COLOR_BOX_STATIC_WIRE);
            }
            out.add(GizmoPrimitive.wireframeBox(mn, mx, wireCol, sel ? 2.0f : 1.2f, true));
        }
    }

    private static void appendAnchorTags(List<GizmoPrimitive> out, SceneConfig cfg,
                                         double baseX, double baseY, double baseZ) {
        for (Node root : cfg.roots()) {
            if (!root.group()) continue;
            WorkbenchModels.AnchorTag tag = root.anchorTag();
            if (!tag.enabled()) continue;
            double x0 = baseX + tag.offsetX();
            double y0 = baseY + tag.offsetY();
            double z0 = baseZ + tag.offsetZ();
            double x1 = x0 + 1.0, y1 = y0 + 1.0, z1 = z0 + 1.0;

            // Whole-block anchor wireframe cube
            out.add(GizmoPrimitive.wireframeBox(new Vec(x0, y0, z0), new Vec(x1, y1, z1),
                    COLOR_ANCHOR_TAG_WIRE, 2.0f, true));
            // Highlight TOP or BOTTOM half slab indicator inside the anchor block
            if (tag.topHalf()) {
                out.add(GizmoPrimitive.filledBox(new Vec(x0 + 0.02, y0 + 0.85, z0 + 0.02),
                        new Vec(x1 - 0.02, y1 - 0.01, z1 - 0.02), COLOR_ANCHOR_TAG_FACE, true));
            } else {
                out.add(GizmoPrimitive.filledBox(new Vec(x0 + 0.02, y0 + 0.01, z0 + 0.02),
                        new Vec(x1 - 0.02, y0 + 0.15, z1 - 0.02), COLOR_ANCHOR_TAG_FACE, true));
            }
            // Facing arrow pointing in tag.facing() (NORTH=-Z, EAST=+X, SOUTH=+Z, WEST=-X)
            double cx = x0 + 0.5;
            double cy = tag.topHalf() ? (y0 + 0.92) : (y0 + 0.08);
            double cz = z0 + 0.5;
            double fx = 0.0, fz = 0.0;
            switch (tag.facing()) {
                case EAST -> fx = 1.0;
                case SOUTH -> fz = 1.0;
                case WEST -> fx = -1.0;
                default -> fz = -1.0; // NORTH
            }
            double rx = -fz, rz = fx;
            Vec tip = new Vec(cx + fx * 0.45, cy, cz + fz * 0.45);
            Vec base = new Vec(cx - fx * 0.20, cy, cz - fz * 0.20);
            Vec wingL = new Vec(cx + fx * 0.22 + rx * 0.18, cy, cz + fz * 0.22 + rz * 0.18);
            Vec wingR = new Vec(cx + fx * 0.22 - rx * 0.18, cy, cz + fz * 0.22 - rz * 0.18);
            out.add(GizmoPrimitive.line(base, tip, COLOR_ANCHOR_TAG_ARROW, 2.2f, false));
            out.add(GizmoPrimitive.line(tip, wingL, COLOR_ANCHOR_TAG_ARROW, 2.0f, false));
            out.add(GizmoPrimitive.line(tip, wingR, COLOR_ANCHOR_TAG_ARROW, 2.0f, false));
        }
    }

    private record CollisionBoxEntryRef(CollisionBox box, boolean door, boolean doorInteract) {}

    private static void collectCollisionBoxRefs(Node node, boolean ancestorDoor, int depth,
                                                List<CollisionBoxEntryRef> out) {
        boolean isDoor = ancestorDoor || node.nodeType() == NodeType.DOOR;
        for (CollisionBox cb : node.collisionBoxes()) {
            if (cb.enabled()) {
                out.add(new CollisionBoxEntryRef(cb, isDoor, false));
            }
        }
        if (node.nodeType() == NodeType.DOOR) {
            for (CollisionBox cb : node.doorInteractBoxes()) {
                if (cb.enabled()) {
                    out.add(new CollisionBoxEntryRef(cb, true, true));
                }
            }
        }
        if (depth >= Node.MAX_DEPTH) return;
        for (Node ch : node.children()) {
            collectCollisionBoxRefs(ch, isDoor, depth + 1, out);
        }
    }

    private static void appendSelectionBounds(List<GizmoPrimitive> out, float[] bounds6) {
        Vec mn = new Vec(bounds6[0], bounds6[1], bounds6[2]);
        Vec mx = new Vec(bounds6[3], bounds6[4], bounds6[5]);
        out.add(GizmoPrimitive.wireframeBox(mn, mx, COLOR_SELECTED_BOUNDS, 1.8f, true));
    }

    private static void appendGizmo(List<GizmoPrimitive> out, Vec gizmoOrigin, Vec camPos,
                                    ToolMode mode, int hoveredAxis, int activeAxis) {
        ToolMode effectiveMode = mode != null ? mode : ToolMode.MOVE;
        float scale = gizmoScale(gizmoOrigin, camPos);
        int hi = activeAxis != AXIS_NONE ? activeAxis : hoveredAxis;

        float xr = (hi == AXIS_X) ? 1.0f : 0.95f;
        float xg = (hi == AXIS_X) ? 0.92f : 0.24f;
        float xb = (hi == AXIS_X) ? 0.25f : 0.28f;
        float yr = (hi == AXIS_Y) ? 1.0f : 0.26f;
        float yg = (hi == AXIS_Y) ? 0.95f : 0.88f;
        float yb = (hi == AXIS_Y) ? 0.25f : 0.34f;
        float zr = (hi == AXIS_Z) ? 1.0f : 0.26f;
        float zg = (hi == AXIS_Z) ? 0.92f : 0.56f;
        float zb = (hi == AXIS_Z) ? 0.25f : 0.98f;

        double gx = gizmoOrigin.x(), gy = gizmoOrigin.y(), gz = gizmoOrigin.z();

        if (effectiveMode == ToolMode.ROTATE) {
            appendCircle(out, gx, gy, gz, scale, 0, packArgb(0.98f, xr, xg, xb)); // X ring (YZ plane)
            appendCircle(out, gx, gy, gz, scale, 1, packArgb(0.98f, yr, yg, yb)); // Y ring (XZ plane)
            appendCircle(out, gx, gy, gz, scale, 2, packArgb(0.98f, zr, zg, zb)); // Z ring (XY plane)
        } else {
            out.add(GizmoPrimitive.line(gizmoOrigin, new Vec(gx + scale, gy, gz), packArgb(1.0f, xr, xg, xb), 2.2f, false));
            out.add(GizmoPrimitive.line(gizmoOrigin, new Vec(gx, gy + scale, gz), packArgb(1.0f, yr, yg, yb), 2.2f, false));
            out.add(GizmoPrimitive.line(gizmoOrigin, new Vec(gx, gy, gz + scale), packArgb(1.0f, zr, zg, zb), 2.2f, false));

            double h = scale * TIP_HALF_WIDTH_FACTOR;
            double tipLen = (effectiveMode == ToolMode.MOVE) ? h * MOVE_TIP_LENGTH_MULT : h * SCALE_TIP_LENGTH_MULT;
            out.add(GizmoPrimitive.filledBox(
                    new Vec(gx + scale - h, gy - h, gz - h),
                    new Vec(gx + scale + tipLen, gy + h, gz + h),
                    packArgb(0.95f, xr, xg, xb), false));
            out.add(GizmoPrimitive.filledBox(
                    new Vec(gx - h, gy + scale - h, gz - h),
                    new Vec(gx + h, gy + scale + tipLen, gz + h),
                    packArgb(0.95f, yr, yg, yb), false));
            out.add(GizmoPrimitive.filledBox(
                    new Vec(gx - h, gy - h, gz + scale - h),
                    new Vec(gx + h, gy + h, gz + scale + tipLen),
                    packArgb(0.95f, zr, zg, zb), false));
        }

        // White center pivot cross
        double p = scale * PIVOT_CROSS_FACTOR;
        out.add(GizmoPrimitive.line(new Vec(gx - p, gy, gz), new Vec(gx + p, gy, gz), COLOR_PIVOT_CROSS, 1.6f, false));
        out.add(GizmoPrimitive.line(new Vec(gx, gy - p, gz), new Vec(gx, gy + p, gz), COLOR_PIVOT_CROSS, 1.6f, false));
        out.add(GizmoPrimitive.line(new Vec(gx, gy, gz - p), new Vec(gx, gy, gz + p), COLOR_PIVOT_CROSS, 1.6f, false));
    }

    private static void appendCircle(List<GizmoPrimitive> out, double cx, double cy, double cz,
                                     double radius, int axis, int argb) {
        int segs = ROTATE_RING_RENDER_SEGMENTS;
        Vec prev = null;
        for (int i = 0; i <= segs; i++) {
            double ang = (Math.PI * 2.0 * i) / segs;
            double c = Math.cos(ang) * radius;
            double s = Math.sin(ang) * radius;
            Vec cur = switch (axis) {
                case 0 -> new Vec(cx, cy + c, cz + s);
                case 1 -> new Vec(cx + c, cy, cz + s);
                default -> new Vec(cx + c, cy + s, cz);
            };
            if (prev != null) {
                out.add(GizmoPrimitive.line(prev, cur, argb, 2.0f, false));
            }
            prev = cur;
        }
    }

    // ==================== Projection, Picking & Drag Math ====================

    /** Computes screen-consistent gizmo world radius: {@code max(0.28, dist * 0.16)}. */
    public static float gizmoScale(Vec gizmoPos, Vec camPos) {
        if (!isFiniteVec(gizmoPos) || !isFiniteVec(camPos)) return MIN_GIZMO_SCALE;
        double dx = gizmoPos.x() - camPos.x();
        double dy = gizmoPos.y() - camPos.y();
        double dz = gizmoPos.z() - camPos.z();
        double dist = Math.hypot(Math.hypot(dx, dy), dz);
        if (!Double.isFinite(dist)) return MIN_GIZMO_SCALE;
        float scaled = (float) (dist * GIZMO_DISTANCE_SCALE);
        return Float.isFinite(scaled) ? Math.max(MIN_GIZMO_SCALE, scaled) : MIN_GIZMO_SCALE;
    }

    /** Projects a world position into full-screen GUI coordinates {@code [sx, sy, ndcZ]}, or {@code null} if behind camera. */
    public synchronized float[] projectWorldToGui(double wx, double wy, double wz, int screenW, int screenH) {
        return projectToViewport(wx, wy, wz, 0, 0, screenW, screenH);
    }

    /** Projects a position into viewport GUI coordinates {@code [sx, sy, ndcZ]}, or {@code null} if behind camera. */
    public synchronized float[] projectToViewport(double wx, double wy, double wz,
                                                  int vpX, int vpY, int vpW, int vpH) {
        if (!hasValidMatrices || lastVp == null || vpW <= 0 || vpH <= 0
                || !Double.isFinite(wx) || !Double.isFinite(wy) || !Double.isFinite(wz)) {
            return null;
        }
        double px = cameraRelativeMatrices ? (wx - lastCameraPos.x()) : wx;
        double py = cameraRelativeMatrices ? (wy - lastCameraPos.y()) : wy;
        double pz = cameraRelativeMatrices ? (wz - lastCameraPos.z()) : wz;
        double[] v = transformVec4(lastVp, px, py, pz, 1.0);
        if (!Double.isFinite(v[3]) || v[3] <= 1e-4) return null;
        float nx = (float) (v[0] / v[3]);
        float ny = (float) (v[1] / v[3]);
        float nz = (float) (v[2] / v[3]);
        float sx = vpX + (nx * 0.5f + 0.5f) * vpW;
        float sy = vpY + (0.5f - ny * 0.5f) * vpH;
        if (!Float.isFinite(sx) || !Float.isFinite(sy) || !Float.isFinite(nz)) return null;
        return new float[]{sx, sy, nz};
    }

    /** Picks which Gizmo axis ({@code AXIS_X/Y/Z} or {@code AXIS_NONE}) is under full-screen GUI mouse {@code (mx, my)}. */
    public synchronized int pickGizmoAxis(double mx, double my, int screenW, int screenH,
                                          Vec gizmoWorld, ToolMode mode) {
        return pickGizmoAxisInViewport(mx, my, 0, 0, screenW, screenH, gizmoWorld, mode);
    }

    /** Picks which Gizmo axis ({@code AXIS_X/Y/Z} or {@code AXIS_NONE}) is under GUI mouse {@code (mx, my)} inside viewport. */
    public synchronized int pickGizmoAxisInViewport(double mx, double my, int vpX, int vpY, int vpW, int vpH,
                                                    Vec gizmoOrigin, ToolMode mode) {
        if (!hasValidMatrices || !Double.isFinite(mx) || !Double.isFinite(my) || !isFiniteVec(gizmoOrigin)) {
            return AXIS_NONE;
        }
        ToolMode effectiveMode = mode != null ? mode : ToolMode.MOVE;
        float scale = gizmoScale(gizmoOrigin, lastCameraPos);

        float bestDist = PICK_THRESHOLD_PX;
        int bestAxis = AXIS_NONE;

        if (effectiveMode == ToolMode.ROTATE) {
            int segs = ROTATE_RING_PICK_SEGMENTS;
            for (int axis = AXIS_X; axis <= AXIS_Z; axis++) {
                float[] prev = null;
                for (int i = 0; i <= segs; i++) {
                    double ang = (Math.PI * 2.0 * i) / segs;
                    double c = Math.cos(ang) * scale;
                    double s = Math.sin(ang) * scale;
                    double wx = gizmoOrigin.x(), wy = gizmoOrigin.y(), wz = gizmoOrigin.z();
                    if (axis == AXIS_X) { wy += c; wz += s; }
                    else if (axis == AXIS_Y) { wx += c; wz += s; }
                    else { wx += c; wy += s; }
                    float[] cur = projectToViewport(wx, wy, wz, vpX, vpY, vpW, vpH);
                    if (prev != null && cur != null) {
                        float d = distPointToSeg2D((float) mx, (float) my, prev[0], prev[1], cur[0], cur[1]);
                        if (d < bestDist) {
                            bestDist = d;
                            bestAxis = axis;
                        }
                    }
                    prev = cur;
                }
            }
        } else {
            float[] o = projectToViewport(gizmoOrigin.x(), gizmoOrigin.y(), gizmoOrigin.z(), vpX, vpY, vpW, vpH);
            if (o == null) return AXIS_NONE;
            double reach = scale * AXIS_PICK_TIP_FACTOR;
            double[][] tips = {
                    {gizmoOrigin.x() + reach, gizmoOrigin.y(), gizmoOrigin.z()},
                    {gizmoOrigin.x(), gizmoOrigin.y() + reach, gizmoOrigin.z()},
                    {gizmoOrigin.x(), gizmoOrigin.y(), gizmoOrigin.z() + reach}
            };
            for (int a = 0; a < 3; a++) {
                float[] tip = projectToViewport(tips[a][0], tips[a][1], tips[a][2], vpX, vpY, vpW, vpH);
                if (tip == null) continue;
                float d = distPointToSeg2D((float) mx, (float) my, o[0], o[1], tip[0], tip[1]);
                if (d < bestDist) {
                    bestDist = d;
                    bestAxis = a + 1;
                }
            }
        }
        return bestAxis;
    }

    /**
     * Converts a 2D mouse delta {@code (dx, dy)} in GUI pixels into a signed world-unit scalar along
     * {@code axisDir} at {@code gizmoWorld} (verbatim to {@code ModelWorkbenchOverlayRenderer.dragDeltaAlongAxis}).
     */
    public synchronized float dragDeltaAlongAxis(double dx, double dy, int screenW, int screenH,
                                                 Vec gizmoWorld, Vec axisDir) {
        return dragDeltaAlongAxisInViewport(dx, dy, 0, 0, screenW, screenH, gizmoWorld, axisDir);
    }

    public synchronized float dragDeltaAlongAxisInViewport(double dx, double dy,
                                                           int vpX, int vpY, int vpW, int vpH,
                                                           Vec gizmoOrigin, Vec axisDir) {
        if (!hasValidMatrices || !Double.isFinite(dx) || !Double.isFinite(dy)
                || !isFiniteVec(gizmoOrigin) || !isFiniteVec(axisDir)) {
            return 0.0f;
        }
        float[] p0 = projectToViewport(gizmoOrigin.x(), gizmoOrigin.y(), gizmoOrigin.z(), vpX, vpY, vpW, vpH);
        float[] p1 = projectToViewport(
                gizmoOrigin.x() + axisDir.x(),
                gizmoOrigin.y() + axisDir.y(),
                gizmoOrigin.z() + axisDir.z(),
                vpX, vpY, vpW, vpH);
        if (p0 == null || p1 == null) return 0.0f;
        float sx = p1[0] - p0[0];
        float sy = p1[1] - p0[1];
        float lenSq = sx * sx + sy * sy;
        if (!Float.isFinite(lenSq) || lenSq < 4.0f) return 0.0f;
        float result = (float) ((dx * sx + dy * sy) / lenSq);
        return Float.isFinite(result) ? result : 0.0f;
    }

    /** Builds a world/scene ray {@code {{ox, oy, oz}, {dx, dy, dz}}} through full-screen GUI coordinate {@code (mx, my)}. */
    public synchronized double[][] screenRay(double mx, double my, int screenW, int screenH) {
        return viewportRay(mx, my, 0, 0, screenW, screenH);
    }

    /** Builds a world/scene ray {@code {{ox, oy, oz}, {dx, dy, dz}}} through viewport GUI coordinate {@code (mx, my)}. */
    public synchronized double[][] viewportRay(double mx, double my, int vpX, int vpY, int vpW, int vpH) {
        if (!hasValidMatrices || lastInvVp == null || vpW <= 0 || vpH <= 0
                || !Double.isFinite(mx) || !Double.isFinite(my)) {
            return null;
        }
        double nx = ((mx - vpX) / vpW) * 2.0 - 1.0;
        double ny = 1.0 - ((my - vpY) / vpH) * 2.0;
        double[] near = transformVec4(lastInvVp, nx, ny, -1.0, 1.0);
        double[] far = transformVec4(lastInvVp, nx, ny, 1.0, 1.0);
        if (!Double.isFinite(near[3]) || !Double.isFinite(far[3])
                || Math.abs(near[3]) < 1e-6 || Math.abs(far[3]) < 1e-6) {
            return null;
        }
        double nearX = near[0] / near[3], nearY = near[1] / near[3], nearZ = near[2] / near[3];
        double farX = far[0] / far[3], farY = far[1] / far[3], farZ = far[2] / far[3];
        double dx = farX - nearX, dy = farY - nearY, dz = farZ - nearZ;
        double lenSq = dx * dx + dy * dy + dz * dz;
        if (!Double.isFinite(lenSq) || lenSq < 1e-10) return null;
        double invLen = 1.0 / Math.sqrt(lenSq);
        double ox = cameraRelativeMatrices ? (lastCameraPos.x() + nearX) : nearX;
        double oy = cameraRelativeMatrices ? (lastCameraPos.y() + nearY) : nearY;
        double oz = cameraRelativeMatrices ? (lastCameraPos.z() + nearZ) : nearZ;
        double rdx = dx * invLen, rdy = dy * invLen, rdz = dz * invLen;
        if (!Double.isFinite(ox) || !Double.isFinite(oy) || !Double.isFinite(oz)
                || !Double.isFinite(rdx) || !Double.isFinite(rdy) || !Double.isFinite(rdz)) {
            return null;
        }
        return new double[][]{
                {ox, oy, oz},
                {rdx, rdy, rdz}
        };
    }

    /** Ray-AABB slab intersection returning hit distance {@code >= 0} or {@code -1.0} on miss. */
    public static double intersectRayAabb(double[] orig, double[] dir, float[] box6) {
        if (orig == null || dir == null || box6 == null || orig.length < 3 || dir.length < 3 || box6.length < 6) {
            return -1.0;
        }
        double tMin = 0.0, tMax = 1e9;
        for (int i = 0; i < 3; i++) {
            double d = dir[i];
            double o = orig[i];
            double mn = box6[i];
            double mx = box6[i + 3];
            if (Math.abs(d) < 1e-9) {
                if (o < mn || o > mx) return -1.0;
            } else {
                double inv = 1.0 / d;
                double t1 = (mn - o) * inv;
                double t2 = (mx - o) * inv;
                if (t1 > t2) { double tmp = t1; t1 = t2; t2 = tmp; }
                tMin = Math.max(tMin, t1);
                tMax = Math.min(tMax, t2);
                if (tMin > tMax) return -1.0;
            }
        }
        return tMin >= 0.0 ? tMin : -1.0;
    }

    /** 2D Euclidean distance from point {@code (px, py)} to line segment {@code (ax, ay)-(bx, by)}. */
    public static float distPointToSeg2D(float px, float py, float ax, float ay, float bx, float by) {
        float vx = bx - ax, vy = by - ay;
        float wx = px - ax, wy = py - ay;
        float c1 = vx * wx + vy * wy;
        if (c1 <= 0.0f) return (float) Math.hypot(px - ax, py - ay);
        float c2 = vx * vx + vy * vy;
        if (c2 <= c1) return (float) Math.hypot(px - bx, py - by);
        float t = c1 / c2;
        return (float) Math.hypot(px - (ax + t * vx), py - (ay + t * vy));
    }

    // ==================== Pure-Java 4x4 Projective Matrix Math (Zero JOML) ====================

    /** Standard right-handed OpenGL perspective projection matrix (column-major {@code double[16]}). */
    public static double[] perspectiveMatrix(double fovDeg, double aspect, double near, double far) {
        double safeAspect = (Double.isFinite(aspect) && aspect > 1e-6) ? aspect : 1.0;
        double safeFov = (Double.isFinite(fovDeg) && fovDeg > 0.1 && fovDeg < 179.0) ? fovDeg : 52.0;
        double safeNear = (Double.isFinite(near) && near > 0.0) ? near : 0.05;
        double safeFar = (Double.isFinite(far) && far > safeNear) ? far : Math.max(128.0, safeNear * 2.0);
        if (!Double.isFinite(safeFar) || safeFar <= safeNear) {
            safeNear = 0.05;
            safeFar = 128.0;
        }
        double f = 1.0 / Math.tan(Math.toRadians(safeFov) * 0.5);
        double denom = safeNear - safeFar;
        double[] m = new double[16];
        m[0] = f / safeAspect;
        m[5] = f;
        m[10] = (safeFar + safeNear) / denom;
        m[11] = -1.0;
        m[14] = (2.0 * safeFar / denom) * safeNear;
        m[15] = 0.0;
        return m;
    }

    /** Standard right-handed lookAt view matrix (column-major {@code double[16]}). */
    public static double[] lookAtMatrix(Vec eye, Vec target, Vec up) {
        double fx = target.x() - eye.x();
        double fy = target.y() - eye.y();
        double fz = target.z() - eye.z();
        double fLen = Math.hypot(Math.hypot(fx, fy), fz);
        if (fLen < 1e-12) return Mat4.IDENTITY.toColumnMajor();
        fx /= fLen; fy /= fLen; fz /= fLen;

        // s = normalize(f x up)
        double sx = fy * up.z() - fz * up.y();
        double sy = fz * up.x() - fx * up.z();
        double sz = fx * up.y() - fy * up.x();
        double sLen = Math.hypot(Math.hypot(sx, sy), sz);
        if (sLen < 1e-12) {
            // Eye looking straight up/down along up axis; choose fallback horizontal side axis
            sx = 1.0; sy = 0.0; sz = 0.0;
        } else {
            sx /= sLen; sy /= sLen; sz /= sLen;
        }

        // u = s x f
        double ux = sy * fz - sz * fy;
        double uy = sz * fx - sx * fz;
        double uz = sx * fy - sy * fx;

        return new double[]{
                sx, ux, -fx, 0.0,
                sy, uy, -fy, 0.0,
                sz, uz, -fz, 0.0,
                -(sx * eye.x() + sy * eye.y() + sz * eye.z()),
                -(ux * eye.x() + uy * eye.y() + uz * eye.z()),
                (fx * eye.x() + fy * eye.y() + fz * eye.z()),
                1.0
        };
    }

    /** Studio orbit view matrix matching {@code Viewport3DRenderer}: {@code T(0,0,-d) * Rx(pitch) * Ry(yaw) * T(-lookAt)}. */
    public static double[] orbitViewMatrix(double camDist, double yawDeg, double pitchDeg, Vec lookAt) {
        Mat4 view = Mat4.translation(0.0, 0.0, -camDist)
                .mul(Mat4.rotationX(Math.toRadians(pitchDeg)))
                .mul(Mat4.rotationY(Math.toRadians(yawDeg)))
                .mul(Mat4.translation(-lookAt.x(), -lookAt.y(), -lookAt.z()));
        return view.toColumnMajor();
    }

    /** Extracts camera eye position in scene coordinates from a column-major 4x4 view matrix. */
    public static Vec cameraEyeFromView(double[] view16) {
        double[] inv = invert4x4(view16);
        if (inv == null) return Vec.ZERO;
        double[] o = transformVec4(inv, 0.0, 0.0, 0.0, 1.0);
        if (Math.abs(o[3]) < 1e-12) return Vec.ZERO;
        return new Vec(o[0] / o[3], o[1] / o[3], o[2] / o[3]);
    }

    /** Column-major 4x4 matrix product {@code a * b}. */
    public static double[] mul4x4(double[] a, double[] b) {
        double[] out = new double[16];
        for (int col = 0; col < 4; col++) {
            for (int row = 0; row < 4; row++) {
                out[col * 4 + row] =
                        a[0 * 4 + row] * b[col * 4 + 0]
                                + a[1 * 4 + row] * b[col * 4 + 1]
                                + a[2 * 4 + row] * b[col * 4 + 2]
                                + a[3 * 4 + row] * b[col * 4 + 3];
            }
        }
        return out;
    }

    /** Multiplies column-major 4x4 matrix {@code m} by column vector {@code (x, y, z, w)}. */
    public static double[] transformVec4(double[] m, double x, double y, double z, double w) {
        return new double[]{
                m[0] * x + m[4] * y + m[8] * z + m[12] * w,
                m[1] * x + m[5] * y + m[9] * z + m[13] * w,
                m[2] * x + m[6] * y + m[10] * z + m[14] * w,
                m[3] * x + m[7] * y + m[11] * z + m[15] * w
        };
    }

    /** General 4x4 projective matrix inversion (column-major {@code double[16]}), returning {@code null} if singular. */
    public static double[] invert4x4(double[] m) {
        if (!allFinite16(m)) return null;
        double[] inv = new double[16];

        inv[0] = m[5] * m[10] * m[15] - m[5] * m[11] * m[14]
                - m[9] * m[6] * m[15] + m[9] * m[7] * m[14]
                + m[13] * m[6] * m[11] - m[13] * m[7] * m[10];

        inv[4] = -m[4] * m[10] * m[15] + m[4] * m[11] * m[14]
                + m[8] * m[6] * m[15] - m[8] * m[7] * m[14]
                - m[12] * m[6] * m[11] + m[12] * m[7] * m[10];

        inv[8] = m[4] * m[9] * m[15] - m[4] * m[11] * m[13]
                - m[8] * m[5] * m[15] + m[8] * m[7] * m[13]
                + m[12] * m[5] * m[11] - m[12] * m[7] * m[9];

        inv[12] = -m[4] * m[9] * m[14] + m[4] * m[10] * m[13]
                + m[8] * m[5] * m[14] - m[8] * m[6] * m[13]
                - m[12] * m[5] * m[10] + m[12] * m[6] * m[9];

        inv[1] = -m[1] * m[10] * m[15] + m[1] * m[11] * m[14]
                + m[9] * m[2] * m[15] - m[9] * m[3] * m[14]
                - m[13] * m[2] * m[11] + m[13] * m[3] * m[10];

        inv[5] = m[0] * m[10] * m[15] - m[0] * m[11] * m[14]
                - m[8] * m[2] * m[15] + m[8] * m[3] * m[14]
                + m[12] * m[2] * m[11] - m[12] * m[3] * m[10];

        inv[9] = -m[0] * m[9] * m[15] + m[0] * m[11] * m[13]
                + m[8] * m[1] * m[15] - m[8] * m[3] * m[13]
                - m[12] * m[1] * m[11] + m[12] * m[3] * m[9];

        inv[13] = m[0] * m[9] * m[14] - m[0] * m[10] * m[13]
                - m[8] * m[1] * m[14] + m[8] * m[2] * m[13]
                + m[12] * m[1] * m[10] - m[12] * m[2] * m[9];

        inv[2] = m[1] * m[6] * m[15] - m[1] * m[7] * m[14]
                - m[5] * m[2] * m[15] + m[5] * m[3] * m[14]
                + m[13] * m[2] * m[7] - m[13] * m[3] * m[6];

        inv[6] = -m[0] * m[6] * m[15] + m[0] * m[7] * m[14]
                + m[4] * m[2] * m[15] - m[4] * m[3] * m[14]
                - m[12] * m[2] * m[7] + m[12] * m[3] * m[6];

        inv[10] = m[0] * m[5] * m[15] - m[0] * m[7] * m[13]
                - m[4] * m[1] * m[15] + m[4] * m[3] * m[13]
                + m[12] * m[1] * m[7] - m[12] * m[3] * m[5];

        inv[14] = -m[0] * m[5] * m[14] + m[0] * m[6] * m[13]
                + m[4] * m[1] * m[14] - m[4] * m[2] * m[13]
                - m[12] * m[1] * m[6] + m[12] * m[2] * m[5];

        inv[3] = -m[1] * m[6] * m[11] + m[1] * m[7] * m[10]
                + m[5] * m[2] * m[11] - m[5] * m[3] * m[10]
                - m[9] * m[2] * m[7] + m[9] * m[3] * m[6];

        inv[7] = m[0] * m[6] * m[11] - m[0] * m[7] * m[10]
                - m[4] * m[2] * m[11] + m[4] * m[3] * m[10]
                + m[8] * m[2] * m[7] - m[8] * m[3] * m[6];

        inv[11] = -m[0] * m[5] * m[11] + m[0] * m[7] * m[9]
                + m[4] * m[1] * m[11] - m[4] * m[3] * m[9]
                - m[8] * m[1] * m[7] + m[8] * m[3] * m[5];

        inv[15] = m[0] * m[5] * m[10] - m[0] * m[6] * m[9]
                - m[4] * m[1] * m[10] + m[4] * m[2] * m[9]
                + m[8] * m[1] * m[6] - m[8] * m[2] * m[5];

        double det = m[0] * inv[0] + m[1] * inv[4] + m[2] * inv[8] + m[3] * inv[12];
        if (!Double.isFinite(det) || Math.abs(det) < 1e-12) return null;
        double invDet = 1.0 / det;
        for (int i = 0; i < 16; i++) {
            inv[i] *= invDet;
            if (!Double.isFinite(inv[i])) return null;
        }
        return inv;
    }

    private static boolean allFinite16(double[] m) {
        if (m == null || m.length < 16) return false;
        for (int i = 0; i < 16; i++) {
            if (!Double.isFinite(m[i])) return false;
        }
        return true;
    }

    private static boolean isFiniteVec(Vec v) {
        return v != null && Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }

    public static double[] toDouble16(float[] m) {
        if (m == null || m.length < 16) return null;
        double[] out = new double[16];
        for (int i = 0; i < 16; i++) out[i] = m[i];
        return out;
    }

    public static int packArgb(float a, float r, float g, float b) {
        int ia = Math.max(0, Math.min(255, Math.round(a * 255.0f)));
        int ir = Math.max(0, Math.min(255, Math.round(r * 255.0f)));
        int ig = Math.max(0, Math.min(255, Math.round(g * 255.0f)));
        int ib = Math.max(0, Math.min(255, Math.round(b * 255.0f)));
        return (ia << 24) | (ir << 16) | (ig << 8) | ib;
    }
}
