package willow.train.hexie.custom.workbench;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.LongSupplier;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.Keyframe;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.NodeType;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;

/**
 * Pure-Java 17 editor state machine for the Model Workbench ("忘了") Blockbench Light-Theme 3D editor.
 *
 * <p>Preserves verbatim every behavior, constant, formula, and interaction invariant from original
 * {@code ModelWorkbenchScreen.java} with ZERO Minecraft, NeoForge, JOML, LWJGL, AWT, or Gson dependencies:</p>
 * <ul>
 *   <li>Recursive outliner model with collapse arrows, visibility &amp; lock toggles, and all 7 outliner actions
 *       (add group with Shift nesting, add cube, add collision box, auto-fit collision box, reparent, duplicate, delete).</li>
 *   <li>Double-click inline rename ({@value #DOUBLE_CLICK_RENAME_MS} ms window, max {@value #MAX_RENAME_LENGTH} chars).</li>
 *   <li>{@value #MAX_UNDO_STEPS}-step undo/redo history stack.</li>
 *   <li>Top-level {@link NodeType#STATIC} / {@link NodeType#DOOR} toggle, door duration ticks ({@code 2..200}),
 *       keyframe add/delete/select/edit, timeline scrub slider, and ping-pong open/close door preview playback.</li>
 *   <li>{@link ToolMode#MOVE} / {@link ToolMode#ROTATE} / {@link ToolMode#SCALE}, {@code showGrid},
 *       {@code orthoLikeFov} ({@value #PERSPECTIVE_FOV_DEG}° / {@value #ORTHO_LIKE_FOV_DEG}°, {@value #ORTHO_DISTANCE_MULTIPLIER}x distance),
 *       and 3D Orientation Ball ({@code r = 26}) projection &amp; axis snapping.</li>
 *   <li>Blockbench Vec3 numeric field direct entry + horizontal drag scrubbing and RGB Gizmo axis dragging.</li>
 * </ul>
 */
public final class ModelWorkbenchEditorState {

    public enum ToolMode { MOVE, ROTATE, SCALE }

    public enum DragKind { NONE, ORBIT, PAN, BALL_ORBIT, GIZMO, SCRUB_FIELD, DOOR_SLIDER, OPACITY_SLIDER, SIDEBAR_RESIZE, OUTLINER_DRAG }

    public enum OutlinerDropPlacement { NONE, INTO_GROUP, BEFORE_ROW, AFTER_ROW, TO_ROOT_END }

    public record OutlinerDropTarget(
            OutlinerDropPlacement placement,
            String targetParentId,
            String anchorRowId,
            int visualRowIndex,
            int insertIndex,
            int targetDepth,
            boolean collisionBoxMove
    ) {}

    public enum FloatingToolAction {
        MOVE("移动工具 (V)"),
        ROTATE("旋转工具 (R)"),
        SCALE("缩放工具 (S)"),
        UNDO("撤销 (Ctrl+Z)"),
        REDO("重做 (Ctrl+Y)"),
        TOGGLE_GRID("显示/隐藏参考网格");

        private final String tooltip;
        FloatingToolAction(String tooltip) { this.tooltip = tooltip; }
        public String tooltip() { return tooltip; }
    }

    public enum OutlinerAction {
        ADD_GROUP("新建组 (Shift+点击嵌套子组)"),
        ADD_CUBE("添加基础立方体"),
        ADD_COLLISION_BOX("为当前顶层组添加跨格碰撞箱"),
        AUTO_FIT_COLLISION_BOX("按模型包围盒自动贴合生成碰撞箱"),
        REPARENT_INTO_GROUP("移入组 / 移出到顶层"),
        DUPLICATE("复制选中项 (Ctrl+D)"),
        DELETE("删除选中项 (Delete)");

        private final String tooltip;
        OutlinerAction(String tooltip) { this.tooltip = tooltip; }
        public String tooltip() { return tooltip; }
    }

    public record OutlinerRow(
            String id,
            String ownerRootId,
            String label,
            int depth,
            boolean isGroup,
            boolean isCube,
            boolean isCollisionBox,
            boolean isTopLevel,
            NodeType topType,
            boolean visible,
            boolean locked,
            boolean hasChildren,
            boolean isDoorInteractBox
    ) {
        public OutlinerRow(
                String id, String ownerRootId, String label, int depth,
                boolean isGroup, boolean isCube, boolean isCollisionBox, boolean isTopLevel,
                NodeType topType, boolean visible, boolean locked, boolean hasChildren) {
            this(id, ownerRootId, label, depth, isGroup, isCube, isCollisionBox, isTopLevel,
                    topType, visible, locked, hasChildren, false);
        }
    }

    public record CameraState(
            double x,
            double y,
            double z,
            float yawDeg,
            float pitchDeg,
            double fovDeg
    ) {
        public void fill(double[] out6) {
            if (out6 == null || out6.length < 6) return;
            out6[0] = x;
            out6[1] = y;
            out6[2] = z;
            out6[3] = yawDeg;
            out6[4] = pitchDeg;
            out6[5] = fovDeg;
        }
    }

    public record OrientationBallAxis(
            String label,
            int colorArgb,
            boolean positive,
            float sx,
            float sy,
            float depth,
            float snapYawDeg,
            float snapPitchDeg
    ) {}

    public record LayoutMetrics(
            int screenWidth,
            int screenHeight,
            int sidebarW,
            int sidebarX,
            int ballCx,
            int ballCy,
            int ballRadius,
            int outlinerTopY,
            int outlinerBottomY,
            int doorSliderX,
            int doorSliderY,
            int doorSliderW
    ) {}

    // ---- Verbatim constants from original ModelWorkbenchScreen.java ----
    public static final int MAX_UNDO_STEPS = 64;
    public static final long DOUBLE_CLICK_RENAME_MS = 350L;
    public static final int MAX_RENAME_LENGTH = 48;
    public static final int MAX_FIELD_TEXT_LENGTH = 16;
    public static final long TOAST_DURATION_MS = 4000L;

    public static final double PERSPECTIVE_FOV_DEG = 52.0;
    public static final double ORTHO_LIKE_FOV_DEG = 18.0;
    public static final double ORTHO_DISTANCE_MULTIPLIER = 2.8;

    public static final int DEFAULT_BALL_RADIUS = 22;
    public static final double ORIENTATION_BALL_HIT_MARGIN = 5.0;
    public static final double ORIENTATION_BALL_AXIS_HIT_RADIUS = 8.0;
    public static final int ORIENTATION_BALL_ARM_INSET = 6;

    public static final float DEFAULT_CAM_YAW_DEG = 225.0f;
    public static final float DEFAULT_CAM_PITCH_DEG = 24.0f;
    public static final double DEFAULT_CAM_DISTANCE = 4.2;
    public static final double MIN_CAM_DISTANCE = 0.6;
    public static final double MAX_CAM_DISTANCE = 64.0;
    public static final double MIN_FOCUS_DISTANCE = 1.8;
    public static final double MAX_FOCUS_DISTANCE = 48.0;
    public static final double SCROLL_ZOOM_IN_FACTOR = 0.86;
    public static final double SCROLL_ZOOM_OUT_FACTOR = 1.16;
    public static final float ORBIT_DEG_PER_PX = 0.45f;
    public static final double PAN_SCALE_PER_DIST = 0.0022;
    public static final double DRAG_THRESHOLD_PX = 3.0;
    public static final double OUTLINER_DRAG_THRESHOLD_PX = 4.0;
    public static final float MIN_COLLISION_BOX_EDIT_SIZE = 0.0625f;

    public static final int SIDEBAR_MAX_W = 420;
    public static final int SIDEBAR_MIN_W = 148;
    public static final int SIDEBAR_DEFAULT_MIN_W = 154;
    public static final int SIDEBAR_DEFAULT_MAX_W = 200;
    public static final float SIDEBAR_DEFAULT_FRACTION = 0.27f;
    public static final int SIDEBAR_MIN_VIEWPORT_W = 110;
    public static final int SIDEBAR_RESIZE_HIT_HALF_W = 4;
    public static final int ROW_H = 15;

    // Exact Blockbench Light Theme axis colors (themes/light.bbtheme)
    public static final int BB_AXIS_X = 0xFFE84545;
    public static final int BB_AXIS_X_NEG = 0xCCEA8B8B;
    public static final int BB_AXIS_Y = 0xFF47C45A;
    public static final int BB_AXIS_Y_NEG = 0xCC8AD896;
    public static final int BB_AXIS_Z = 0xFF3E90FF;
    public static final int BB_AXIS_Z_NEG = 0xCC8BB8FA;

    // Exact verbatim numeric field IDs (ModelWorkbenchScreen.java:463-486, 822-823, 1648-1701)
    public static final int FIELD_POS_X = 0;
    public static final int FIELD_POS_Y = 1;
    public static final int FIELD_POS_Z = 2;
    public static final int FIELD_SCALE_X = 3;
    public static final int FIELD_SCALE_Y = 4;
    public static final int FIELD_SCALE_Z = 5;
    public static final int FIELD_PIVOT_X = 6;
    public static final int FIELD_PIVOT_Y = 7;
    public static final int FIELD_PIVOT_Z = 8;
    public static final int FIELD_ROT_X = 9;
    public static final int FIELD_ROT_Y = 10;
    public static final int FIELD_ROT_Z = 11;
    public static final int FIELD_DOOR_DURATION = 12;
    public static final int FIELD_KEYFRAME_TIME = 13;
    public static final int FIELD_ANCHOR_X = 14;
    public static final int FIELD_ANCHOR_Y = 15;
    public static final int FIELD_ANCHOR_Z = 16;

    private static final double[][] BALL_DIRS = {
            {1, 0, 0}, {-1, 0, 0},
            {0, 1, 0}, {0, -1, 0},
            {0, 0, 1}, {0, 0, -1}
    };
    private static final String[] BALL_LABELS = {"X", "-X", "Y", "-Y", "Z", "-Z"};
    private static final int[] BALL_COLORS = {
            BB_AXIS_X, BB_AXIS_X_NEG,
            BB_AXIS_Y, BB_AXIS_Y_NEG,
            BB_AXIS_Z, BB_AXIS_Z_NEG
    };

    private final Cell anchorPos;
    private final LongSupplier clockMs;
    private final LongSupplier nanoClock;

    private SceneConfig draft;
    private long draftRevision = 1L;
    private final Deque<SceneConfig> undoStack = new ArrayDeque<>();
    private final Deque<SceneConfig> redoStack = new ArrayDeque<>();

    // Selection state
    private String selectedNodeId = null;
    private String selectedCollisionBoxId = null;
    private String selectedCollisionOwnerRootId = null;
    private boolean selectedBoxIsDoorInteract = false;
    private int selectedKeyframeIndex = -1;
    private final Set<String> collapsedGroups = new HashSet<>();

    // Tool & view options
    private ToolMode toolMode = ToolMode.MOVE;
    private boolean showGrid = true;
    private boolean orthoLikeFov = false;
    private float unselectedOpacity = 1.0f;
    private int opacitySliderX = 0;
    private int opacitySliderW = 60;

    // Door preview animation
    private float doorPreviewProgress = 0.0f;
    private boolean doorPreviewPlaying = false;
    private boolean doorPreviewDirectionOpen = true;
    private long lastFrameNanos;

    // Orbit camera state (in world coordinates anchored around anchorPos)
    private double focusX;
    private double focusY;
    private double focusZ;
    private float camYawDeg = DEFAULT_CAM_YAW_DEG;
    private float camPitchDeg = DEFAULT_CAM_PITCH_DEG;
    private double camDistance = DEFAULT_CAM_DISTANCE;

    // Drag & gizmo interaction state
    private DragKind dragKind = DragKind.NONE;
    private int hoveredGizmoAxis = ModelWorkbenchGizmoEngine.AXIS_NONE;
    private int activeGizmoAxis = ModelWorkbenchGizmoEngine.AXIS_NONE;
    private double dragStartX;
    private double dragStartY;
    private double lastMouseX;
    private double lastMouseY;
    private boolean draggedEnough = false;
    private SceneConfig dragStartDraft = null;

    // Numeric field editing / scrubbing
    private int activeFieldId = -1;
    private String fieldText = "";
    private int scrubFieldId = -1;
    private float scrubStartVal = 0.0f;

    // Inline renaming
    private String renamingId = null;
    private boolean renamingIsBox = false;
    private String renamingOwnerRootId = null;
    private String renameText = "";
    private long lastClickMs = 0L;
    private String lastClickedRowId = null;

    // Scroll & status toast
    private int outlinerScroll = 0;
    private String statusMessage = "";
    private long statusExpireMs = 0L;

    // Layout metrics
    private int screenWidth = 854;
    private int screenHeight = 480;
    private int customSidebarW = -1;
    private int sidebarW = 184;
    private int sidebarX = 854 - 184;
    private int outlinerTopY = 0;
    private int outlinerBottomY = 480 - 42;
    private int ballCx = 854 - 184 - 32;
    private int ballCy = 480 - 40;
    private int ballRadius = DEFAULT_BALL_RADIUS;
    private int doorSliderX = 0;
    private int doorSliderY = 0;
    private int doorSliderW = 48;

    // Outliner drag & drop state
    private OutlinerRow draggedOutlinerRow = null;
    private boolean outlinerDragActive = false;
    private OutlinerDropTarget outlinerDropTarget = null;
    private double outlinerDragMouseX = 0.0;
    private double outlinerDragMouseY = 0.0;
    private long lastDividerClickMs = 0L;

    private List<OutlinerRow> cachedRows = List.of();
    private long cachedRowsDraftRevision = Long.MIN_VALUE;
    private long cachedRowsCollapseVersion = Long.MIN_VALUE;
    private long collapseVersion = 1L;

    public ModelWorkbenchEditorState(Cell anchorPos, SceneConfig initial) {
        this(anchorPos, initial, System::currentTimeMillis, System::nanoTime);
    }

    public ModelWorkbenchEditorState(Cell anchorPos, SceneConfig initial, LongSupplier clockMs, LongSupplier nanoClock) {
        this.anchorPos = Objects.requireNonNull(anchorPos, "anchorPos");
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
        this.draft = initial == null ? SceneConfig.EMPTY : initial;
        this.lastFrameNanos = nanoClock.getAsLong();
        this.focusX = anchorPos.x() + 0.5;
        this.focusY = anchorPos.y() + 0.5;
        this.focusZ = anchorPos.z() + 0.5;
        if (!this.draft.roots().isEmpty()) {
            this.selectedNodeId = this.draft.roots().get(0).id();
        }
        updateLayoutMetrics(screenWidth, screenHeight);
    }

    // ==================== Basic Accessors ====================

    public Cell anchorPos() { return anchorPos; }
    public SceneConfig currentDraft() { return draft; }
    public long draftRevision() { return draftRevision; }
    public ToolMode toolMode() { return toolMode; }
    public void setToolMode(ToolMode mode) { this.toolMode = mode != null ? mode : ToolMode.MOVE; }
    public boolean showGrid() { return showGrid; }
    public void setShowGrid(boolean showGrid) { this.showGrid = showGrid; }
    public void toggleShowGrid() { this.showGrid = !this.showGrid; }
    public boolean isOrthoLikeFov() { return orthoLikeFov; }
    public void setOrthoLikeFov(boolean orthoLikeFov) { this.orthoLikeFov = orthoLikeFov; }
    public void toggleOrthoLikeFov() { this.orthoLikeFov = !this.orthoLikeFov; }
    public double cameraFov() { return orthoLikeFov ? ORTHO_LIKE_FOV_DEG : PERSPECTIVE_FOV_DEG; }
    public double effectiveCamDistance() { return orthoLikeFov ? camDistance * ORTHO_DISTANCE_MULTIPLIER : camDistance; }

    public String selectedNodeId() { return selectedNodeId; }
    public String selectedCollisionBoxId() { return selectedCollisionBoxId; }
    public String selectedCollisionOwnerRootId() { return selectedCollisionOwnerRootId; }
    public boolean isSelectedBoxDoorInteract() { return selectedCollisionBoxId != null && selectedBoxIsDoorInteract; }
    public int selectedKeyframeIndex() { return selectedKeyframeIndex; }

    public float unselectedOpacity() { return unselectedOpacity; }
    public void setUnselectedOpacity(float opacity) { this.unselectedOpacity = clamp01(opacity); }
    public void setOpacitySliderBounds(int x, int w) {
        this.opacitySliderX = x;
        this.opacitySliderW = Math.max(16, w);
    }
    public void updateOpacitySliderFromMouse(double mx) {
        if (opacitySliderW <= 0 || !Double.isFinite(mx)) return;
        this.unselectedOpacity = clamp01((float) ((mx - opacitySliderX) / opacitySliderW));
    }
    public void beginOpacitySliderDrag(double mx, double my) {
        beginPointerAt(mx, my);
        this.dragKind = DragKind.OPACITY_SLIDER;
        updateOpacitySliderFromMouse(mx);
    }

    /** Returns the selected node ID (and descendants if a group is selected) for unselected-opacity dimming. */
    public Set<String> selectedNodeSubtreeIds() {
        String targetId = selectedCollisionBoxId != null ? selectedCollisionOwnerRootId : selectedNodeId;
        if (targetId == null) return Set.of();
        Node target = findNode(targetId);
        if (target == null) return Set.of();
        Set<String> out = new HashSet<>();
        collectSubtreeIds(target, out);
        return out;
    }

    private static void collectSubtreeIds(Node node, Set<String> out) {
        if (node == null) return;
        out.add(node.id());
        for (Node ch : node.children()) {
            collectSubtreeIds(ch, out);
        }
    }

    public DragKind dragKind() { return dragKind; }
    public int hoveredGizmoAxis() { return hoveredGizmoAxis; }
    public void setHoveredGizmoAxis(int axis) { this.hoveredGizmoAxis = axis; }
    public int activeGizmoAxis() { return activeGizmoAxis; }
    public boolean isDraggedEnough() { return draggedEnough; }

    public int activeFieldId() { return activeFieldId; }
    public String fieldText() { return fieldText; }
    public int scrubFieldId() { return scrubFieldId; }

    public boolean isRenaming() { return renamingId != null; }
    public String renamingId() { return renamingId; }
    public boolean isRenamingBox() { return renamingIsBox; }
    public String renameText() { return renameText; }

    public int outlinerScroll() { return outlinerScroll; }
    public void setOutlinerScroll(int scroll) { this.outlinerScroll = Math.max(0, scroll); }
    public void scrollOutliner(double scrollY) {
        if (!Double.isFinite(scrollY)) return;
        this.outlinerScroll = Math.max(0, this.outlinerScroll - (int) Math.signum(scrollY) * 2);
    }

    public boolean isDoorPreviewPlaying() { return doorPreviewPlaying; }
    public boolean isDoorPreviewDirectionOpen() { return doorPreviewDirectionOpen; }

    public double focusX() { return focusX; }
    public double focusY() { return focusY; }
    public double focusZ() { return focusZ; }
    public Vec focusWorld() { return new Vec(focusX, focusY, focusZ); }
    public Vec focusLocal() { return new Vec(focusX - (anchorPos.x() + 0.5), focusY - anchorPos.y(), focusZ - (anchorPos.z() + 0.5)); }
    public float camYawDeg() { return camYawDeg; }
    public float camPitchDeg() { return camPitchDeg; }
    public double camDistance() { return camDistance; }

    public void setCameraPose(double focusX, double focusY, double focusZ, float yawDeg, float pitchDeg, double distance) {
        if (Double.isFinite(focusX)) this.focusX = focusX;
        if (Double.isFinite(focusY)) this.focusY = focusY;
        if (Double.isFinite(focusZ)) this.focusZ = focusZ;
        if (Float.isFinite(yawDeg)) this.camYawDeg = wrapYaw(yawDeg);
        if (Float.isFinite(pitchDeg)) this.camPitchDeg = clampPitch(pitchDeg);
        if (Double.isFinite(distance)) {
            this.camDistance = Math.max(MIN_CAM_DISTANCE, Math.min(MAX_CAM_DISTANCE, distance));
        }
    }

    public String statusMessage() {
        return (!statusMessage.isEmpty() && clockMs.getAsLong() < statusExpireMs) ? statusMessage : "";
    }

    public void showToast(String msg) {
        this.statusMessage = msg == null ? "" : msg;
        this.statusExpireMs = clockMs.getAsLong() + TOAST_DURATION_MS;
    }

    // ==================== Layout Metrics & Sidebar Resize ====================

    public int customSidebarWidth() {
        return customSidebarW;
    }

    public int maxSidebarWidth() {
        int byViewport = Math.max(SIDEBAR_MIN_W, this.screenWidth - SIDEBAR_MIN_VIEWPORT_W);
        return Math.min(SIDEBAR_MAX_W, byViewport);
    }

    public void setCustomSidebarWidth(int widthPx) {
        if (widthPx <= 0) {
            this.customSidebarW = -1;
        } else {
            int maxW = maxSidebarWidth();
            int minW = Math.min(SIDEBAR_MIN_W, maxW);
            this.customSidebarW = Math.max(minW, Math.min(maxW, widthPx));
        }
        updateLayoutMetrics(this.screenWidth, this.screenHeight);
    }

    public void resetSidebarWidth() {
        setCustomSidebarWidth(-1);
    }

    public boolean isOnSidebarResizeHandle(double mx, double my) {
        return Double.isFinite(mx) && Double.isFinite(my)
                && Math.abs(mx - this.sidebarX) <= SIDEBAR_RESIZE_HIT_HALF_W
                && my >= 0.0 && my <= this.screenHeight;
    }

    public boolean isOutlinerDragActive() {
        return dragKind == DragKind.OUTLINER_DRAG && outlinerDragActive && draggedOutlinerRow != null;
    }

    public OutlinerRow draggedOutlinerRow() {
        return draggedOutlinerRow;
    }

    public OutlinerDropTarget outlinerDropTarget() {
        return outlinerDropTarget;
    }

    public double outlinerDragMouseX() {
        return outlinerDragMouseX;
    }

    public double outlinerDragMouseY() {
        return outlinerDragMouseY;
    }

    public LayoutMetrics updateLayoutMetrics(int screenW, int screenH) {
        this.screenWidth = Math.max(1, screenW);
        this.screenHeight = Math.max(1, screenH);
        int maxW = maxSidebarWidth();
        int minW = Math.min(SIDEBAR_MIN_W, maxW);
        int targetW = (this.customSidebarW > 0)
                ? this.customSidebarW
                : Math.min(SIDEBAR_DEFAULT_MAX_W, Math.max(SIDEBAR_DEFAULT_MIN_W,
                        Math.round(this.screenWidth * SIDEBAR_DEFAULT_FRACTION)));
        this.sidebarW = Math.min(maxW, Math.max(minW, targetW));
        this.sidebarX = this.screenWidth - this.sidebarW;
        this.ballRadius = DEFAULT_BALL_RADIUS;
        this.ballCx = this.sidebarX - (this.ballRadius + 10);
        this.ballCy = this.screenHeight - (this.ballRadius + 18);
        return layoutMetrics();
    }

    public void setOutlinerBounds(int topY, int bottomY) {
        this.outlinerTopY = topY;
        this.outlinerBottomY = bottomY;
    }

    public void setDoorSliderBounds(int sliderX, int sliderY, int sliderW) {
        this.doorSliderX = sliderX;
        this.doorSliderY = sliderY;
        this.doorSliderW = Math.max(1, sliderW);
    }

    public LayoutMetrics layoutMetrics() {
        return new LayoutMetrics(
                screenWidth, screenHeight, sidebarW, sidebarX,
                ballCx, ballCy, ballRadius,
                outlinerTopY, outlinerBottomY,
                doorSliderX, doorSliderY, doorSliderW);
    }

    public int clampOutlinerScroll() {
        List<OutlinerRow> rows = outlinerRows();
        int visibleRows = Math.max(1, (outlinerBottomY - outlinerTopY) / ROW_H);
        int maxScroll = Math.max(0, rows.size() - visibleRows);
        this.outlinerScroll = Math.max(0, Math.min(maxScroll, this.outlinerScroll));
        return maxScroll;
    }

    // ==================== Camera & Orientation Ball ====================

    public CameraState computeCameraState() {
        double effDist = effectiveCamDistance();
        double yawRad = Math.toRadians(camYawDeg);
        double pitchRad = Math.toRadians(camPitchDeg);
        double fx = -Math.sin(yawRad) * Math.cos(pitchRad);
        double fy = -Math.sin(pitchRad);
        double fz = Math.cos(yawRad) * Math.cos(pitchRad);
        // Shift camera slightly right so focus sits centered inside the visible viewport [0..sidebarX]
        double rx = -fz, rz = fx;
        double rLen = Math.hypot(rx, rz);
        if (rLen > 1e-6) { rx /= rLen; rz /= rLen; } else { rx = -1.0; rz = 0.0; }
        double shiftFrac = screenWidth > 0 ? ((double) sidebarW / screenWidth) * 0.95 : 0.30;
        double aspect = screenHeight > 0 ? (double) screenWidth / screenHeight : 1.777;
        double fov = cameraFov();
        double halfViewW = effDist * Math.tan(Math.toRadians(fov * 0.5)) * aspect;
        double rightShift = halfViewW * shiftFrac;
        double cx = focusX - fx * effDist + rx * rightShift;
        double cy = focusY - fy * effDist;
        double cz = focusZ - fz * effDist + rz * rightShift;
        return new CameraState(cx, cy, cz, camYawDeg, camPitchDeg, fov);
    }

    public void fillCameraState(double[] out6) {
        computeCameraState().fill(out6);
    }

    public void orbitBy(double dx, double dy) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy)) return;
        camYawDeg = wrapYaw(camYawDeg + (float) dx * ORBIT_DEG_PER_PX);
        camPitchDeg = clampPitch(camPitchDeg + (float) dy * ORBIT_DEG_PER_PX);
    }

    public void panBy(double moveX, double moveY) {
        if (!Double.isFinite(moveX) || !Double.isFinite(moveY)) return;
        double yaw = Math.toRadians(camYawDeg);
        double pitch = Math.toRadians(camPitchDeg);
        double fx = -Math.sin(yaw) * Math.cos(pitch);
        double fy = -Math.sin(pitch);
        double fz = Math.cos(yaw) * Math.cos(pitch);
        double rx = -fz, rz = fx;
        double rLen = Math.hypot(rx, rz);
        if (rLen > 1e-6) { rx /= rLen; rz /= rLen; } else { rx = -1.0; rz = 0.0; }
        double ux = -rz * fy;
        double uy = rz * fx - rx * fz;
        double uz = rx * fy;
        double scale = camDistance * PAN_SCALE_PER_DIST;
        double nextX = focusX - (rx * moveX - ux * moveY) * scale;
        double nextY = focusY - (-uy * moveY) * scale;
        double nextZ = focusZ - (rz * moveX - uz * moveY) * scale;
        if (Double.isFinite(nextX) && Double.isFinite(nextY) && Double.isFinite(nextZ)) {
            focusX = nextX;
            focusY = nextY;
            focusZ = nextZ;
        }
    }

    public void zoomByScroll(double scrollY) {
        if (!Double.isFinite(scrollY) || scrollY == 0.0) return;
        double factor = scrollY > 0 ? SCROLL_ZOOM_IN_FACTOR : SCROLL_ZOOM_OUT_FACTOR;
        camDistance = Math.max(MIN_CAM_DISTANCE, Math.min(MAX_CAM_DISTANCE, camDistance * factor));
    }

    public boolean isInOrientationBall(double mx, double my) {
        return Math.hypot(mx - ballCx, my - ballCy) <= ballRadius + ORIENTATION_BALL_HIT_MARGIN;
    }

    /** Computes all 6 depth-sorted orientation ball axis handles (back-to-front) matching {@code ModelWorkbenchScreen}. */
    public List<OrientationBallAxis> computeOrientationBallAxes() {
        double yaw = Math.toRadians(camYawDeg);
        double pitch = Math.toRadians(camPitchDeg);
        double fx = -Math.sin(yaw) * Math.cos(pitch);
        double fy = -Math.sin(pitch);
        double fz = Math.cos(yaw) * Math.cos(pitch);
        double rx = -fz, rz = fx;
        double rLen = Math.hypot(rx, rz);
        if (rLen > 1e-6) { rx /= rLen; rz /= rLen; } else { rx = -1.0; rz = 0.0; }
        double ux = -rz * fy;
        double uy = rz * fx - rx * fz;
        double uz = rx * fy;

        float[][] snapAngles = {
                {90f, 0f}, {270f, 0f},
                {camYawDeg, 89f}, {camYawDeg, -89f},
                {180f, 0f}, {0f, 0f}
        };
        int arm = ballRadius - ORIENTATION_BALL_ARM_INSET;
        List<OrientationBallAxis> items = new ArrayList<>(6);
        for (int i = 0; i < 6; i++) {
            double vx = BALL_DIRS[i][0], vy = BALL_DIRS[i][1], vz = BALL_DIRS[i][2];
            float sx = (float) (ballCx + (vx * rx + vz * rz) * arm);
            float sy = (float) (ballCy - (vx * ux + vy * uy + vz * uz) * arm);
            float depth = (float) (vx * fx + vy * fy + vz * fz);
            items.add(new OrientationBallAxis(
                    BALL_LABELS[i], BALL_COLORS[i], (i % 2 == 0),
                    sx, sy, depth, snapAngles[i][0], snapAngles[i][1]));
        }
        items.sort((a, b) -> Float.compare(b.depth(), a.depth()));
        return List.copyOf(items);
    }

    /** Snaps camera to an orthogonal axis if mouse {@code (mx, my)} hits one of the 6 orientation ball discs. */
    public boolean tryClickOrientationBallAxis(double mx, double my) {
        double yaw = Math.toRadians(camYawDeg);
        double pitch = Math.toRadians(camPitchDeg);
        double fx = -Math.sin(yaw) * Math.cos(pitch);
        double fy = -Math.sin(pitch);
        double fz = Math.cos(yaw) * Math.cos(pitch);
        double rx = -fz, rz = fx;
        double rLen = Math.hypot(rx, rz);
        if (rLen > 1e-6) { rx /= rLen; rz /= rLen; } else { rx = -1.0; rz = 0.0; }
        double ux = -rz * fy;
        double uy = rz * fx - rx * fz;
        double uz = rx * fy;

        float[][] snapAngles = {
                {90f, 0f}, {270f, 0f},
                {camYawDeg, 89f}, {camYawDeg, -89f},
                {180f, 0f}, {0f, 0f}
        };
        int arm = ballRadius - ORIENTATION_BALL_ARM_INSET;
        for (int i = 0; i < 6; i++) {
            float sx = (float) (ballCx + (BALL_DIRS[i][0] * rx + BALL_DIRS[i][2] * rz) * arm);
            float sy = (float) (ballCy - (BALL_DIRS[i][0] * ux + BALL_DIRS[i][1] * uy + BALL_DIRS[i][2] * uz) * arm);
            if (Math.hypot(mx - sx, my - sy) <= ORIENTATION_BALL_AXIS_HIT_RADIUS) {
                camYawDeg = snapAngles[i][0];
                camPitchDeg = snapAngles[i][1];
                return true;
            }
        }
        return false;
    }

    public void focusOnSelected(Function<String, WorkbenchMeshData> meshLookup) {
        float[] b = selectedWorldBounds(meshLookup);
        if (b != null) {
            focusX = (b[0] + b[3]) * 0.5;
            focusY = (b[1] + b[4]) * 0.5;
            focusZ = (b[2] + b[5]) * 0.5;
            double dx = b[3] - b[0], dy = b[4] - b[1], dz = b[5] - b[2];
            double diag = Math.sqrt(dx * dx + dy * dy + dz * dz);
            camDistance = Math.max(MIN_FOCUS_DISTANCE, Math.min(MAX_FOCUS_DISTANCE, diag * 1.25));
        } else {
            focusX = anchorPos.x() + 0.5;
            focusY = anchorPos.y() + 0.5;
            focusZ = anchorPos.z() + 0.5;
            camDistance = DEFAULT_CAM_DISTANCE;
        }
    }

    // ==================== Door Preview Timeline ====================

    public float doorPreviewProgress() {
        if (selectedKeyframeIndex >= 0) {
            Node top = findTopRoot(selectedNodeId);
            if (top != null && top.nodeType() == NodeType.DOOR
                    && selectedKeyframeIndex < top.doorKeyframes().size()) {
                return top.doorKeyframes().get(selectedKeyframeIndex).time();
            }
        }
        return doorPreviewProgress;
    }

    public void toggleDoorPreviewPlaying() {
        this.doorPreviewPlaying = !this.doorPreviewPlaying;
        this.selectedKeyframeIndex = -1;
        this.lastFrameNanos = nanoClock.getAsLong();
    }

    public void setDoorPreviewPlaying(boolean playing) {
        this.doorPreviewPlaying = playing;
        if (playing) {
            this.selectedKeyframeIndex = -1;
            this.lastFrameNanos = nanoClock.getAsLong();
        }
    }

    public void setDoorPreviewProgress(float progress) {
        this.doorPreviewProgress = clamp01(progress);
        this.doorPreviewPlaying = false;
        this.selectedKeyframeIndex = -1;
    }

    public void updateDoorSliderFromMouse(double mx) {
        if (doorSliderW <= 0 || !Double.isFinite(mx)) return;
        this.doorPreviewProgress = clamp01((float) ((mx - doorSliderX) / doorSliderW));
    }

    /** Advances live ping-pong door preview using the injected monotonic nanosecond clock. */
    public void updateDoorPreviewFrame() {
        long now = nanoClock.getAsLong();
        float dt = Math.min(0.1f, Math.max(0.0f, (now - lastFrameNanos) / 1_000_000_000.0f));
        lastFrameNanos = now;
        tickDoorPreview(dt);
    }

    /** Advances live ping-pong door preview by explicit delta seconds (clamped to {@code [0, 0.1]}). */
    public void tickDoorPreview(float dtSeconds) {
        if (!doorPreviewPlaying || !Float.isFinite(dtSeconds) || dtSeconds <= 0.0f) return;
        float dt = Math.min(0.1f, dtSeconds);
        Node top = findTopRoot(selectedNodeId);
        int durTicks = (top != null && top.nodeType() == NodeType.DOOR) ? top.doorDurationTicks() : 20;
        float speed = 20.0f / Math.max(2, durTicks);
        if (doorPreviewDirectionOpen) {
            doorPreviewProgress += dt * speed;
            if (doorPreviewProgress >= 1.0f) {
                doorPreviewProgress = 1.0f;
                doorPreviewDirectionOpen = false;
            }
        } else {
            doorPreviewProgress -= dt * speed;
            if (doorPreviewProgress <= 0.0f) {
                doorPreviewProgress = 0.0f;
                doorPreviewDirectionOpen = true;
            }
        }
    }

    // ==================== Drag Lifecycle (Orbit / Pan / Ball / Gizmo / Scrub / Slider) ====================

    public void beginPointerAt(double mx, double my) {
        if (!Double.isFinite(mx) || !Double.isFinite(my)) return;
        this.lastMouseX = mx;
        this.lastMouseY = my;
        this.dragStartX = mx;
        this.dragStartY = my;
        this.draggedEnough = false;
    }

    public void beginOrbitDrag(double mx, double my) {
        beginPointerAt(mx, my);
        this.dragKind = DragKind.ORBIT;
    }

    public void beginPanDrag(double mx, double my) {
        beginPointerAt(mx, my);
        this.dragKind = DragKind.PAN;
    }

    public void beginBallOrbitDrag(double mx, double my) {
        beginPointerAt(mx, my);
        this.dragKind = DragKind.BALL_ORBIT;
    }

    public void beginGizmoDrag(double mx, double my, int axis) {
        beginPointerAt(mx, my);
        this.activeGizmoAxis = axis;
        this.dragStartDraft = this.draft;
        this.dragKind = DragKind.GIZMO;
    }

    public void beginDoorSliderDrag(double mx, double my) {
        beginPointerAt(mx, my);
        this.doorPreviewPlaying = false;
        this.selectedKeyframeIndex = -1;
        this.dragKind = DragKind.DOOR_SLIDER;
        updateDoorSliderFromMouse(mx);
    }

    public void beginScrubField(int fieldId, float currentVal) {
        this.scrubFieldId = fieldId;
        this.scrubStartVal = Float.isFinite(currentVal) ? currentVal : 0.0f;
        this.dragStartDraft = this.draft;
        this.dragKind = DragKind.SCRUB_FIELD;
    }

    public void beginSidebarResizeDrag(double mx, double my) {
        beginPointerAt(mx, my);
        this.dragKind = DragKind.SIDEBAR_RESIZE;
    }

    public void beginOutlinerDrag(OutlinerRow row, double mx, double my) {
        if (row == null) return;
        beginPointerAt(mx, my);
        this.draggedOutlinerRow = row;
        this.outlinerDragActive = false;
        this.outlinerDropTarget = null;
        this.outlinerDragMouseX = mx;
        this.outlinerDragMouseY = my;
        this.dragKind = DragKind.OUTLINER_DRAG;
    }

    public boolean handleMouseDragged(double mx, double my, boolean shiftDown,
                                      ModelWorkbenchGizmoEngine gizmoEngine,
                                      int vpX, int vpY, int vpW, int vpH, boolean worldCoords) {
        if (!Double.isFinite(mx) || !Double.isFinite(my)) return false;
        double moveX = mx - lastMouseX;
        double moveY = my - lastMouseY;
        lastMouseX = mx;
        lastMouseY = my;
        if (!Double.isFinite(moveX) || !Double.isFinite(moveY)) return false;
        if (Math.hypot(mx - dragStartX, my - dragStartY) > DRAG_THRESHOLD_PX) {
            draggedEnough = true;
        }
        return switch (dragKind) {
            case ORBIT, BALL_ORBIT -> {
                orbitBy(moveX, moveY);
                yield true;
            }
            case PAN -> {
                panBy(moveX, moveY);
                yield true;
            }
            case GIZMO -> {
                applyGizmoDrag(moveX, moveY, shiftDown, gizmoEngine, vpX, vpY, vpW, vpH, worldCoords);
                yield true;
            }
            case SCRUB_FIELD -> {
                if (draggedEnough && scrubFieldId >= 0) {
                    boolean isIntField = scrubFieldId == FIELD_DOOR_DURATION
                            || (scrubFieldId >= FIELD_ANCHOR_X && scrubFieldId <= FIELD_ANCHOR_Z);
                    float rate = (scrubFieldId >= FIELD_ROT_X && scrubFieldId <= FIELD_ROT_Z)
                            ? (shiftDown ? 0.25f : 1.0f)
                            : (isIntField ? 0.12f : (shiftDown ? 0.005f : 0.02f));
                    applyFieldValue(scrubFieldId, scrubStartVal + (float) (mx - dragStartX) * rate, false);
                }
                yield true;
            }
            case DOOR_SLIDER -> {
                updateDoorSliderFromMouse(mx);
                yield true;
            }
            case OPACITY_SLIDER -> {
                updateOpacitySliderFromMouse(mx);
                yield true;
            }
            case SIDEBAR_RESIZE -> {
                setCustomSidebarWidth((int) Math.round(screenWidth - mx));
                yield true;
            }
            case OUTLINER_DRAG -> {
                outlinerDragMouseX = mx;
                outlinerDragMouseY = my;
                if (!outlinerDragActive && Math.hypot(mx - dragStartX, my - dragStartY) > OUTLINER_DRAG_THRESHOLD_PX) {
                    outlinerDragActive = true;
                }
                if (outlinerDragActive) {
                    outlinerDropTarget = computeOutlinerDropTarget(mx, my);
                }
                yield true;
            }
            case NONE -> false;
        };
    }

    public void handleMouseReleased(double mx, double my, int button,
                                    ModelWorkbenchGizmoEngine gizmoEngine,
                                    Function<String, WorkbenchMeshData> meshLookup,
                                    int vpX, int vpY, int vpW, int vpH, boolean worldCoords) {
        if (dragKind == DragKind.GIZMO) {
            if (dragStartDraft != null && dragStartDraft != draft) {
                pushUndoSnapshot(dragStartDraft);
            }
            activeGizmoAxis = ModelWorkbenchGizmoEngine.AXIS_NONE;
            dragStartDraft = null;
        } else if (dragKind == DragKind.SCRUB_FIELD) {
            if (!draggedEnough && scrubFieldId >= 0) {
                activeFieldId = scrubFieldId;
                fieldText = formatNum(scrubStartVal);
            } else if (dragStartDraft != null && dragStartDraft != draft) {
                pushUndoSnapshot(dragStartDraft);
            }
            scrubFieldId = -1;
            dragStartDraft = null;
        } else if (dragKind == DragKind.SIDEBAR_RESIZE) {
            if (!draggedEnough) {
                long now = clockMs.getAsLong();
                if (now - lastDividerClickMs < DOUBLE_CLICK_RENAME_MS) {
                    resetSidebarWidth();
                    lastDividerClickMs = 0L;
                } else {
                    lastDividerClickMs = now;
                }
            }
        } else if (dragKind == DragKind.OUTLINER_DRAG) {
            if (outlinerDragActive && outlinerDropTarget != null && draggedOutlinerRow != null) {
                commitOutlinerDrop(draggedOutlinerRow, outlinerDropTarget);
            }
            draggedOutlinerRow = null;
            outlinerDragActive = false;
            outlinerDropTarget = null;
        } else if (dragKind == DragKind.ORBIT && !draggedEnough && button == 0 && mx < sidebarX && gizmoEngine != null) {
            double[][] ray = worldCoords
                    ? gizmoEngine.screenRay(mx, my, vpW, vpH)
                    : gizmoEngine.viewportRay(mx, my, vpX, vpY, vpW, vpH);
            if (ray != null) {
                pickObjectByRay(ray[0], ray[1], worldCoords, meshLookup);
            }
        }
        dragKind = DragKind.NONE;
    }

    public void applyGizmoDrag(double dx, double dy, boolean shiftDown,
                               ModelWorkbenchGizmoEngine gizmoEngine,
                               int vpX, int vpY, int vpW, int vpH, boolean worldCoords) {
        if (gizmoEngine == null || activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_NONE) return;
        Vec origin = worldCoords ? activeGizmoWorldOrigin() : activeGizmoLocalOrigin();
        if (origin == null) return;
        Vec axisDir = switch (activeGizmoAxis) {
            case ModelWorkbenchGizmoEngine.AXIS_X -> new Vec(1.0, 0.0, 0.0);
            case ModelWorkbenchGizmoEngine.AXIS_Y -> new Vec(0.0, 1.0, 0.0);
            default -> new Vec(0.0, 0.0, 1.0);
        };
        float delta = worldCoords
                ? gizmoEngine.dragDeltaAlongAxis(dx, dy, vpW, vpH, origin, axisDir)
                : gizmoEngine.dragDeltaAlongAxisInViewport(dx, dy, vpX, vpY, vpW, vpH, origin, axisDir);
        applyGizmoDragDelta(delta, dx, shiftDown);
    }

    /** Direct pure-Java gizmo drag step given precomputed axis {@code delta} and horizontal screen {@code dx}. */
    public void applyGizmoDragDelta(float rawAxisDelta, double dx, boolean shiftDown) {
        if (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_NONE) return;
        if (!Float.isFinite(rawAxisDelta) || !Double.isFinite(dx)) return;
        float delta = rawAxisDelta;
        if (Math.abs(delta) < 1e-6f && toolMode != ToolMode.ROTATE) return;
        if (shiftDown) delta *= 0.25f;

        if (selectedCollisionBoxId != null) {
            CollisionBox cb = findCollisionBox(selectedCollisionOwnerRootId, selectedCollisionBoxId);
            if (cb == null) return;
            if (toolMode == ToolMode.SCALE) {
                float sx = cb.sizeX() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_X ? delta * 2f : 0f);
                float sy = cb.sizeY() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Y ? delta * 2f : 0f);
                float sz = cb.sizeZ() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Z ? delta * 2f : 0f);
                updateCollisionBox(selectedCollisionOwnerRootId, cb.withSize(
                        Math.max(MIN_COLLISION_BOX_EDIT_SIZE, sx),
                        Math.max(MIN_COLLISION_BOX_EDIT_SIZE, sy),
                        Math.max(MIN_COLLISION_BOX_EDIT_SIZE, sz)));
            } else {
                updateCollisionBox(selectedCollisionOwnerRootId, cb.translated(
                        activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_X ? delta : 0f,
                        activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Y ? delta : 0f,
                        activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Z ? delta : 0f));
            }
            return;
        }

        if (selectedKeyframeIndex >= 0) {
            Node top = findTopRoot(selectedNodeId);
            if (top != null && top.nodeType() == NodeType.DOOR
                    && selectedKeyframeIndex < top.doorKeyframes().size()) {
                Keyframe kf = top.doorKeyframes().get(selectedKeyframeIndex);
                float rotStep = (float) (dx * (shiftDown ? 0.25 : 0.75));
                Keyframe next = (toolMode == ToolMode.ROTATE)
                        ? kf.withRot(
                                kf.rotX() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_X ? rotStep : 0f),
                                kf.rotY() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Y ? rotStep : 0f),
                                kf.rotZ() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Z ? rotStep : 0f))
                        : kf.withPos(
                                kf.posX() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_X ? delta : 0f),
                                kf.posY() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Y ? delta : 0f),
                                kf.posZ() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Z ? delta : 0f));
                replaceDoorKeyframe(top.id(), selectedKeyframeIndex, next);
            }
            return;
        }

        Node n = findNode(selectedNodeId);
        if (n == null || n.locked()) return;
        Node next = switch (toolMode) {
            case MOVE -> n.withPos(
                    n.posX() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_X ? delta : 0f),
                    n.posY() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Y ? delta : 0f),
                    n.posZ() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Z ? delta : 0f));
            case SCALE -> n.withScale(
                    n.scaleX() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_X ? delta : 0f),
                    n.scaleY() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Y ? delta : 0f),
                    n.scaleZ() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Z ? delta : 0f));
            case ROTATE -> {
                float deg = (float) (dx * (shiftDown ? 0.25 : 0.75));
                yield n.withRot(
                        n.rotX() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_X ? deg : 0f),
                        n.rotY() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Y ? deg : 0f),
                        n.rotZ() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Z ? deg : 0f));
            }
        };
        replaceNode(n.id(), next);
    }

    // ==================== Floating Toolbar & Outliner 7 Actions ====================

    public void executeFloatingTool(FloatingToolAction action) {
        if (action == null) return;
        switch (action) {
            case MOVE -> toolMode = ToolMode.MOVE;
            case ROTATE -> toolMode = ToolMode.ROTATE;
            case SCALE -> toolMode = ToolMode.SCALE;
            case UNDO -> undo();
            case REDO -> redo();
            case TOGGLE_GRID -> showGrid = !showGrid;
        }
    }

    public void executeOutlinerAction(OutlinerAction action, boolean shiftDown,
                                      Function<String, WorkbenchMeshData> meshLookup) {
        if (action == null) return;
        switch (action) {
            case ADD_GROUP -> addGroup(shiftDown);
            case ADD_CUBE -> addCube();
            case ADD_COLLISION_BOX -> addCollisionBox(false, meshLookup);
            case AUTO_FIT_COLLISION_BOX -> addCollisionBox(true, meshLookup);
            case REPARENT_INTO_GROUP -> reparentSelectedIntoGroup();
            case DUPLICATE -> duplicateSelected();
            case DELETE -> deleteSelected();
        }
    }

    public Node addGroup(boolean nestWhenGroupSelected) {
        pushUndoSnapshot(draft);
        Node grp = Node.createGroup("新建组_" + (draft.roots().size() + 1));
        Node sel = findNode(selectedNodeId);
        if (sel != null && sel.group() && selectedCollisionBoxId == null && nestWhenGroupSelected) {
            List<Node> kids = new ArrayList<>(sel.children());
            kids.add(grp);
            replaceNode(sel.id(), sel.withChildren(kids));
            uncollapseGroup(sel.id());
        } else {
            List<Node> next = new ArrayList<>(draft.roots());
            next.add(grp);
            setDraft(draft.withRoots(next));
        }
        selectedNodeId = grp.id();
        selectedCollisionBoxId = null;
        selectedCollisionOwnerRootId = null;
        selectedKeyframeIndex = -1;
        return grp;
    }

    public Node addCube() {
        pushUndoSnapshot(draft);
        Node cube = Node.createCube("立方体");
        Node sel = findNode(selectedNodeId);
        if (sel != null && sel.group() && selectedCollisionBoxId == null) {
            List<Node> kids = new ArrayList<>(sel.children());
            kids.add(cube);
            replaceNode(sel.id(), sel.withChildren(kids));
            uncollapseGroup(sel.id());
        } else {
            List<Node> next = new ArrayList<>(draft.roots());
            next.add(cube);
            setDraft(draft.withRoots(next));
        }
        selectedNodeId = cube.id();
        selectedCollisionBoxId = null;
        selectedCollisionOwnerRootId = null;
        selectedKeyframeIndex = -1;
        return cube;
    }

    public CollisionBox addCollisionBox(boolean autoFit, Function<String, WorkbenchMeshData> meshLookup) {
        Node top = findTopRoot(selectedCollisionBoxId != null ? selectedCollisionOwnerRootId : selectedNodeId);
        if (top == null) {
            showToast("请先选中一个顶层组或模型");
            return null;
        }
        pushUndoSnapshot(draft);
        CollisionBox box;
        if (autoFit) {
            float[] acc = new float[]{
                    Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
                    Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY
            };
            accumulateBounds(top, Mat4.translation(0.5, 0.0, 0.5), acc, meshLookup);
            box = Float.isFinite(acc[0])
                    ? new CollisionBox("", top.name() + "_碰撞箱", acc[0], acc[1], acc[2], acc[3], acc[4], acc[5], true)
                    : CollisionBox.createDefault("碰撞箱_" + (top.collisionBoxes().size() + 1));
        } else {
            box = CollisionBox.createDefault("碰撞箱_" + (top.collisionBoxes().size() + 1));
        }
        List<CollisionBox> boxes = new ArrayList<>(top.collisionBoxes());
        boxes.add(box);
        replaceNode(top.id(), top.withCollisionBoxes(boxes));
        uncollapseGroup(top.id());
        selectedNodeId = top.id();
        selectedCollisionBoxId = box.id();
        selectedCollisionOwnerRootId = top.id();
        selectedKeyframeIndex = -1;
        showToast(autoFit ? "已按模型包围盒自动生成跨格碰撞箱" : "已添加碰撞箱（可用移动/缩放轴调整）");
        return box;
    }

    public boolean reparentSelectedIntoGroup() {
        if (selectedCollisionBoxId != null || selectedNodeId == null) return false;
        Node sel = findNode(selectedNodeId);
        if (sel == null) return false;
        if (!isTopRoot(sel.id())) {
            pushUndoSnapshot(draft);
            SceneConfig withoutSel = draft.withRoots(removeNodeFromList(draft.roots(), sel.id()));
            List<Node> nextRoots = new ArrayList<>(withoutSel.roots());
            nextRoots.add(sel);
            setDraft(withoutSel.withRoots(nextRoots));
            showToast("已移出到顶层目录: " + sel.name());
            return true;
        }
        Node targetGroup = null;
        for (Node r : draft.roots()) {
            if (r.group() && !r.id().equals(sel.id())) {
                targetGroup = r;
                break;
            }
        }
        if (targetGroup == null) {
            showToast("请先新建一个组，再将模型移入组");
            return false;
        }
        pushUndoSnapshot(draft);
        setDraft(draft.withRoots(removeNodeFromList(draft.roots(), sel.id())));
        Node freshGrp = findNode(targetGroup.id());
        if (freshGrp != null) {
            List<Node> kids = new ArrayList<>(freshGrp.children());
            kids.add(sel);
            replaceNode(freshGrp.id(), freshGrp.withChildren(kids));
            uncollapseGroup(freshGrp.id());
            showToast("已移入组: " + freshGrp.name());
            return true;
        }
        return false;
    }

    /** Refreshes the active outliner drop target (e.g. after auto-scrolling while dragging). */
    public void refreshOutlinerDropTarget() {
        if (isOutlinerDragActive()) {
            this.outlinerDropTarget = computeOutlinerDropTarget(this.outlinerDragMouseX, this.outlinerDragMouseY);
        }
    }

    /** Computes the live outliner drop target for {@link #draggedOutlinerRow} at UI cursor {@code (mx, my)}. */
    public OutlinerDropTarget computeOutlinerDropTarget(double mx, double my) {
        OutlinerRow dragged = this.draggedOutlinerRow;
        if (dragged == null || !Double.isFinite(mx) || !Double.isFinite(my)) return null;
        if (mx < this.sidebarX - 24.0 || mx > this.screenWidth + 24.0) return null;
        if (my < this.outlinerTopY - 22.0 || my > this.outlinerBottomY + 12.0) return null;

        List<OutlinerRow> rows = outlinerRows();
        int rowH = ROW_H;

        // Collision box drag: allow reassigning to another top-level root
        if (dragged.isCollisionBox()) {
            if (my < this.outlinerTopY || rows.isEmpty()) return null;
            int rowIdx = this.outlinerScroll + (int) Math.floor((my - this.outlinerTopY) / rowH);
            if (rowIdx < 0 || rowIdx >= rows.size()) return null;
            OutlinerRow hover = rows.get(rowIdx);
            String targetRootId = hover.ownerRootId();
            if (targetRootId == null || targetRootId.equals(dragged.ownerRootId())) return null;
            int visualIdx = rowIdx;
            for (int i = 0; i < rows.size(); i++) {
                if (rows.get(i).isTopLevel() && rows.get(i).id().equals(targetRootId)) {
                    visualIdx = i;
                    break;
                }
            }
            return new OutlinerDropTarget(
                    OutlinerDropPlacement.INTO_GROUP, targetRootId, targetRootId, visualIdx, -1, 0, true);
        }

        // Node drag (model, cube, or folder/group)
        Node draggedNode = findNode(dragged.id());
        if (draggedNode == null) return null;

        // Dragged onto the "大纲" header bar -> move out to top-level index 0
        if (my < this.outlinerTopY) {
            String firstId = rows.isEmpty() ? null : rows.get(0).id();
            OutlinerDropTarget cand = new OutlinerDropTarget(
                    OutlinerDropPlacement.BEFORE_ROW, null, firstId, 0, 0, 0, false);
            return validateNodeDropTarget(draggedNode, cand);
        }

        int rowIdx = this.outlinerScroll + (int) Math.floor((my - this.outlinerTopY) / rowH);
        // Dragged into empty area below last row -> move out to top-level end
        if (rows.isEmpty() || rowIdx >= rows.size()) {
            OutlinerDropTarget cand = new OutlinerDropTarget(
                    OutlinerDropPlacement.TO_ROOT_END, null, null, rows.size(), draft.roots().size(), 0, false);
            return validateNodeDropTarget(draggedNode, cand);
        }
        if (rowIdx < 0) rowIdx = 0;

        OutlinerRow hover = rows.get(rowIdx);
        double rowTop = this.outlinerTopY + (rowIdx - this.outlinerScroll) * (double) rowH;
        double frac = Math.max(0.0, Math.min(1.0, (my - rowTop) / rowH));

        if (hover.isGroup()) {
            String hoverParentId = findParentId(hover.id());
            int hoverSibIdx = siblingIndex(hoverParentId, hover.id());
            boolean expandedWithKids = hover.hasChildren() && !isGroupCollapsed(hover.id());
            if (frac < 0.22) {
                OutlinerDropTarget cand = new OutlinerDropTarget(
                        OutlinerDropPlacement.BEFORE_ROW, hoverParentId, hover.id(),
                        rowIdx, Math.max(0, hoverSibIdx), hover.depth(), false);
                return validateNodeDropTarget(draggedNode, cand);
            }
            if (frac > 0.78 && !expandedWithKids) {
                OutlinerDropTarget cand = new OutlinerDropTarget(
                        OutlinerDropPlacement.AFTER_ROW, hoverParentId, hover.id(),
                        rowIdx, Math.max(0, hoverSibIdx + 1), hover.depth(), false);
                return validateNodeDropTarget(draggedNode, cand);
            }
            Node grp = findNode(hover.id());
            int childCount = grp != null ? grp.children().size() : 0;
            OutlinerDropTarget cand = new OutlinerDropTarget(
                    OutlinerDropPlacement.INTO_GROUP, hover.id(), hover.id(),
                    rowIdx, childCount, hover.depth() + 1, false);
            return validateNodeDropTarget(draggedNode, cand);
        }

        if (hover.isCollisionBox()) {
            Node owner = findNode(hover.ownerRootId());
            if (owner != null && owner.group() && frac < 0.65) {
                int ownerVisualIdx = rowIdx;
                for (int i = 0; i < rows.size(); i++) {
                    if (rows.get(i).isTopLevel() && rows.get(i).id().equals(owner.id())) {
                        ownerVisualIdx = i;
                        break;
                    }
                }
                OutlinerDropTarget cand = new OutlinerDropTarget(
                        OutlinerDropPlacement.INTO_GROUP, owner.id(), owner.id(),
                        ownerVisualIdx, owner.children().size(), 1, false);
                return validateNodeDropTarget(draggedNode, cand);
            }
            int rootIdx = siblingIndex(null, hover.ownerRootId());
            OutlinerDropTarget cand = new OutlinerDropTarget(
                    OutlinerDropPlacement.AFTER_ROW, null, hover.id(),
                    rowIdx, rootIdx >= 0 ? rootIdx + 1 : draft.roots().size(), 0, false);
            return validateNodeDropTarget(draggedNode, cand);
        }

        // Regular non-group node (model or cube)
        String hoverParentId = findParentId(hover.id());
        int hoverSibIdx = siblingIndex(hoverParentId, hover.id());
        if (frac < 0.5) {
            OutlinerDropTarget cand = new OutlinerDropTarget(
                    OutlinerDropPlacement.BEFORE_ROW, hoverParentId, hover.id(),
                    rowIdx, Math.max(0, hoverSibIdx), hover.depth(), false);
            return validateNodeDropTarget(draggedNode, cand);
        }
        // Smart outdent: dragging left at the bottom of a folder's last visible child pops out to parent's level
        if (hoverParentId != null && mx < this.sidebarX + 24.0 && isLastVisibleChildOfParent(rows, rowIdx, hover.depth())) {
            String grandParentId = findParentId(hoverParentId);
            int parentSibIdx = siblingIndex(grandParentId, hoverParentId);
            int outDepth = Math.max(0, hover.depth() - 1);
            OutlinerDropTarget outdent = new OutlinerDropTarget(
                    OutlinerDropPlacement.AFTER_ROW, grandParentId, hover.id(),
                    rowIdx, parentSibIdx >= 0 ? parentSibIdx + 1 : draft.roots().size(), outDepth, false);
            OutlinerDropTarget valid = validateNodeDropTarget(draggedNode, outdent);
            if (valid != null) return valid;
        }
        OutlinerDropTarget cand = new OutlinerDropTarget(
                OutlinerDropPlacement.AFTER_ROW, hoverParentId, hover.id(),
                rowIdx, Math.max(0, hoverSibIdx + 1), hover.depth(), false);
        return validateNodeDropTarget(draggedNode, cand);
    }

    private OutlinerDropTarget validateNodeDropTarget(Node draggedNode, OutlinerDropTarget cand) {
        if (draggedNode == null || cand == null || cand.placement() == OutlinerDropPlacement.NONE) return null;
        String draggedId = draggedNode.id();
        String targetParentId = cand.targetParentId();

        if (targetParentId != null) {
            if (targetParentId.equals(draggedId) || isDescendantOf(targetParentId, draggedId)) {
                return null;
            }
            Node targetParent = findNode(targetParentId);
            if (targetParent == null || !targetParent.group()) {
                return null;
            }
            int parentDepth = nodeDepth(targetParentId);
            if (parentDepth < 0 || parentDepth + 1 + draggedNode.subtreeDepth() > Node.MAX_DEPTH) {
                return null;
            }
            String curParent = findParentId(draggedId);
            if (!Objects.equals(curParent, targetParentId) && targetParent.children().size() >= Node.MAX_CHILDREN) {
                return null;
            }
        } else {
            if (!isTopRoot(draggedId) && draft.roots().size() >= SceneConfig.MAX_ROOTS) {
                return null;
            }
        }

        String currentParentId = findParentId(draggedId);
        if (Objects.equals(currentParentId, targetParentId)) {
            if (cand.placement() == OutlinerDropPlacement.INTO_GROUP) {
                return null;
            }
            int oldIdx = siblingIndex(currentParentId, draggedId);
            int rawIdx = cand.insertIndex();
            int adjustedIdx = (oldIdx >= 0 && rawIdx > oldIdx) ? rawIdx - 1 : rawIdx;
            if (oldIdx >= 0 && adjustedIdx == oldIdx) {
                return null;
            }
        }
        return cand;
    }

    private boolean commitOutlinerDrop(OutlinerRow dragged, OutlinerDropTarget target) {
        if (dragged == null || target == null || target.placement() == OutlinerDropPlacement.NONE) return false;
        if (target.collisionBoxMove()) {
            return moveCollisionBoxToRoot(dragged.ownerRootId(), dragged.id(), target.targetParentId());
        }
        return moveNodeToParent(dragged.id(), target.targetParentId(), target.insertIndex());
    }

    /** Moves a node into {@code targetParentId} (or top-level when {@code null}) at {@code rawInsertIndex}. */
    public boolean moveNodeToParent(String nodeId, String targetParentId, int rawInsertIndex) {
        Node dragged = findNode(nodeId);
        if (dragged == null) return false;
        if (targetParentId != null) {
            if (targetParentId.equals(nodeId) || isDescendantOf(targetParentId, nodeId)) {
                return false;
            }
            Node targetParent = findNode(targetParentId);
            if (targetParent == null || !targetParent.group()) return false;
            int parentDepth = nodeDepth(targetParentId);
            if (parentDepth < 0 || parentDepth + 1 + dragged.subtreeDepth() > Node.MAX_DEPTH) {
                showToast("层级过深，无法移入该文件夹");
                return false;
            }
        }

        String oldParentId = findParentId(nodeId);
        int oldIdx = siblingIndex(oldParentId, nodeId);
        int adjustedIdx = (Objects.equals(oldParentId, targetParentId) && oldIdx >= 0 && rawInsertIndex > oldIdx)
                ? rawInsertIndex - 1 : rawInsertIndex;
        if (Objects.equals(oldParentId, targetParentId) && oldIdx >= 0 && adjustedIdx == oldIdx) {
            return false;
        }

        pushUndoSnapshot(draft);
        List<Node> without = removeNodeFromList(draft.roots(), nodeId);
        if (targetParentId == null) {
            List<Node> nextRoots = new ArrayList<>(without);
            int clamped = Math.max(0, Math.min(nextRoots.size(), adjustedIdx));
            nextRoots.add(clamped, dragged);
            setDraft(draft.withRoots(nextRoots));
        } else {
            List<Node> updated = insertChildAt(without, targetParentId, adjustedIdx, dragged);
            setDraft(draft.withRoots(updated));
            uncollapseGroup(targetParentId);
        }

        this.selectedNodeId = dragged.id();
        this.selectedCollisionBoxId = null;
        this.selectedCollisionOwnerRootId = null;
        if (targetParentId != null) {
            this.selectedKeyframeIndex = -1;
        }

        if (!Objects.equals(oldParentId, targetParentId)) {
            if (targetParentId == null) {
                showToast("已移出到顶层: " + dragged.name());
            } else {
                Node grp = findNode(targetParentId);
                showToast("已移入文件夹: " + (grp != null ? grp.name() : ""));
            }
        }
        return true;
    }

    /** Moves a collision box from one top-level root to another. */
    public boolean moveCollisionBoxToRoot(String fromRootId, String boxId, String toRootId) {
        if (fromRootId == null || boxId == null || toRootId == null || fromRootId.equals(toRootId)) return false;
        Node src = findNode(fromRootId);
        Node dst = findNode(toRootId);
        if (src == null || dst == null || !isTopRoot(fromRootId) || !isTopRoot(toRootId)) return false;
        CollisionBox cb = findCollisionBox(fromRootId, boxId);
        if (cb == null || dst.collisionBoxes().size() >= Node.MAX_COLLISION_BOXES) return false;

        pushUndoSnapshot(draft);
        List<CollisionBox> nextSrc = new ArrayList<>(src.collisionBoxes());
        nextSrc.removeIf(b -> b.id().equals(boxId));
        List<CollisionBox> nextDst = new ArrayList<>(dst.collisionBoxes());
        nextDst.add(cb);

        List<Node> nextRoots = new ArrayList<>(draft.roots().size());
        for (Node r : draft.roots()) {
            if (r.id().equals(fromRootId)) nextRoots.add(r.withCollisionBoxes(nextSrc));
            else if (r.id().equals(toRootId)) nextRoots.add(r.withCollisionBoxes(nextDst));
            else nextRoots.add(r);
        }
        setDraft(draft.withRoots(nextRoots));
        uncollapseGroup(toRootId);
        selectCollisionBox(toRootId, cb.id());
        showToast("已移动碰撞箱到: " + dst.name());
        return true;
    }

    private static boolean isLastVisibleChildOfParent(List<OutlinerRow> rows, int rowIdx, int depth) {
        if (rowIdx + 1 >= rows.size()) return true;
        return rows.get(rowIdx + 1).depth() < depth;
    }

    public boolean duplicateSelected() {
        if (selectedCollisionBoxId != null) {
            Node owner = findTopRoot(selectedCollisionOwnerRootId);
            CollisionBox cb = findCollisionBox(selectedCollisionOwnerRootId, selectedCollisionBoxId);
            if (owner != null && cb != null) {
                pushUndoSnapshot(draft);
                CollisionBox dup = cb.duplicate();
                if (isDoorInteractBox(owner, cb.id())) {
                    List<CollisionBox> list = new ArrayList<>(owner.doorInteractBoxes());
                    list.add(dup);
                    replaceNode(owner.id(), owner.withDoorInteractBoxes(list));
                    selectedBoxIsDoorInteract = true;
                } else {
                    List<CollisionBox> list = new ArrayList<>(owner.collisionBoxes());
                    list.add(dup);
                    replaceNode(owner.id(), owner.withCollisionBoxes(list));
                    selectedBoxIsDoorInteract = false;
                }
                selectedCollisionBoxId = dup.id();
                return true;
            }
            return false;
        }
        Node sel = findNode(selectedNodeId);
        if (sel == null) return false;
        pushUndoSnapshot(draft);
        Node dup = sel.duplicateWithNewIds();
        setDraft(draft.withRoots(insertSibling(draft.roots(), sel.id(), dup)));
        selectedNodeId = dup.id();
        return true;
    }

    public boolean deleteSelected() {
        if (selectedCollisionBoxId != null) {
            Node owner = findTopRoot(selectedCollisionOwnerRootId);
            if (owner != null) {
                pushUndoSnapshot(draft);
                if (isDoorInteractBox(owner, selectedCollisionBoxId)) {
                    List<CollisionBox> next = new ArrayList<>(owner.doorInteractBoxes());
                    next.removeIf(b -> b.id().equals(selectedCollisionBoxId));
                    replaceNode(owner.id(), owner.withDoorInteractBoxes(next));
                } else {
                    List<CollisionBox> next = new ArrayList<>(owner.collisionBoxes());
                    next.removeIf(b -> b.id().equals(selectedCollisionBoxId));
                    replaceNode(owner.id(), owner.withCollisionBoxes(next));
                }
                selectedCollisionBoxId = null;
                selectedCollisionOwnerRootId = null;
                selectedBoxIsDoorInteract = false;
                return true;
            }
            return false;
        }
        if (selectedNodeId == null) return false;
        pushUndoSnapshot(draft);
        setDraft(draft.withRoots(removeNodeFromList(draft.roots(), selectedNodeId)));
        selectedNodeId = draft.roots().isEmpty() ? null : draft.roots().get(0).id();
        selectedKeyframeIndex = -1;
        return true;
    }

    // ==================== External Import & Texture Override ====================

    /** Inserts an imported external model tree into the selected group or top-level roots and focuses the camera. */
    public Node applyImportedModel(ExternalModelImporter.ImportResult res,
                                   Function<String, WorkbenchMeshData> meshLookup) {
        Objects.requireNonNull(res, "res");
        pushUndoSnapshot(draft);
        Node imported = res.rootNode();
        Node sel = findNode(selectedNodeId);
        if (sel != null && sel.group() && selectedCollisionBoxId == null) {
            List<Node> nextKids = new ArrayList<>(sel.children());
            nextKids.add(imported);
            replaceNode(sel.id(), sel.withChildren(nextKids));
            uncollapseGroup(sel.id());
        } else {
            List<Node> nextRoots = new ArrayList<>(draft.roots());
            nextRoots.add(imported);
            setDraft(draft.withRoots(nextRoots));
        }
        selectedNodeId = imported.id();
        selectedCollisionBoxId = null;
        selectedCollisionOwnerRootId = null;
        selectedKeyframeIndex = -1;
        focusOnSelected(meshLookup);
        showToast("已导入 " + imported.name() + " (" + res.meshCount() + "部件, " + res.textureCount() + "贴图)");
        return imported;
    }

    /** Recursively applies a texture hash override to a target node or all leaf meshes within a group. */
    public boolean applyTextureToNode(String targetNodeId, String texHash) {
        Node target = findNode(targetNodeId);
        if (target == null) return false;
        pushUndoSnapshot(draft);
        replaceNode(target.id(), applyTextureRecursive(target, texHash));
        showToast("已替换贴图: " + target.name());
        return true;
    }

    private static Node applyTextureRecursive(Node node, String texHash) {
        if (!node.group()) return node.withTextureHash(texHash);
        List<Node> next = new ArrayList<>(node.children().size());
        for (Node ch : node.children()) next.add(applyTextureRecursive(ch, texHash));
        return node.withChildren(next);
    }

    // ==================== Top-Level Type & Door Keyframe Editing ====================

    public void setTopRootType(String rootId, NodeType nextType) {
        Node r = findNode(rootId);
        if (r == null || nextType == null || r.nodeType() == nextType) return;
        pushUndoSnapshot(draft);
        replaceNode(rootId, r.withNodeType(nextType));
        if (nextType == NodeType.STATIC) {
            selectedKeyframeIndex = -1;
            if (selectedBoxIsDoorInteract && rootId.equals(selectedCollisionOwnerRootId)) {
                selectedCollisionBoxId = null;
                selectedCollisionOwnerRootId = null;
                selectedBoxIsDoorInteract = false;
            }
        }
    }

    /** Adds a manual door interaction ray-pick box onto a {@link NodeType#DOOR} root group (multiple allowed). */
    public CollisionBox addDoorInteractBox(String rootId) {
        Node top = findTopRoot(rootId);
        if (top == null || top.nodeType() != NodeType.DOOR) {
            showToast("请先将顶层分组设为运动车门");
            return null;
        }
        if (top.doorInteractBoxes().size() >= Node.MAX_COLLISION_BOXES) {
            showToast("车门交互框数量已达上限");
            return null;
        }
        pushUndoSnapshot(draft);
        CollisionBox box = CollisionBox.createDefault("门交互框_" + (top.doorInteractBoxes().size() + 1));
        List<CollisionBox> next = new ArrayList<>(top.doorInteractBoxes());
        next.add(box);
        replaceNode(top.id(), top.withDoorInteractBoxes(next));
        uncollapseGroup(top.id());
        selectDoorInteractBox(top.id(), box.id());
        return box;
    }

    /** Toggles the root-group anchor block tag ("基准块标签") on a top-level group. */
    public void toggleRootAnchorTag(String rootId) {
        Node r = findTopRoot(rootId);
        if (r == null || !r.group()) return;
        pushUndoSnapshot(draft);
        WorkbenchModels.AnchorTag cur = r.anchorTag();
        WorkbenchModels.AnchorTag next = cur.enabled()
                ? cur.withEnabled(false)
                : new WorkbenchModels.AnchorTag(true, cur.offsetX(), cur.offsetY(), cur.offsetZ(), cur.facing(), cur.topHalf());
        replaceNode(r.id(), r.withAnchorTag(next));
    }

    public void setRootAnchorOffset(String rootId, int ox, int oy, int oz, boolean pushUndo) {
        Node r = findTopRoot(rootId);
        if (r == null || !r.group() || !r.anchorTag().enabled()) return;
        if (pushUndo) pushUndoSnapshot(draft);
        replaceNode(r.id(), r.withAnchorTag(r.anchorTag().withOffset(ox, oy, oz)));
    }

    public void nudgeRootAnchorOffset(String rootId, int dx, int dy, int dz) {
        Node r = findTopRoot(rootId);
        if (r == null || !r.group() || !r.anchorTag().enabled()) return;
        WorkbenchModels.AnchorTag cur = r.anchorTag();
        setRootAnchorOffset(r.id(), cur.offsetX() + dx, cur.offsetY() + dy, cur.offsetZ() + dz, true);
    }

    public void cycleRootAnchorFacing(String rootId) {
        Node r = findTopRoot(rootId);
        if (r == null || !r.group() || !r.anchorTag().enabled()) return;
        pushUndoSnapshot(draft);
        replaceNode(r.id(), r.withAnchorTag(r.anchorTag().nextFacing()));
    }

    public void toggleRootAnchorHalf(String rootId) {
        Node r = findTopRoot(rootId);
        if (r == null || !r.group() || !r.anchorTag().enabled()) return;
        pushUndoSnapshot(draft);
        WorkbenchModels.AnchorTag cur = r.anchorTag();
        replaceNode(r.id(), r.withAnchorTag(cur.withTopHalf(!cur.topHalf())));
    }

    public void selectKeyframe(String rootId, int index) {
        Node top = findNode(rootId);
        if (top == null || top.nodeType() != NodeType.DOOR) return;
        List<Keyframe> kfs = top.doorKeyframes();
        if (index < 0 || index >= kfs.size()) return;
        selectedCollisionBoxId = null;
        selectedCollisionOwnerRootId = null;
        selectedNodeId = top.id();
        selectedKeyframeIndex = (selectedKeyframeIndex == index) ? -1 : index;
        doorPreviewPlaying = false;
        doorPreviewProgress = kfs.get(index).time();
    }

    public void exitKeyframeEdit() {
        selectedKeyframeIndex = -1;
    }

    public void addDoorKeyframe(String rootId) {
        Node r = findNode(rootId);
        if (r == null || r.nodeType() != NodeType.DOOR) return;
        pushUndoSnapshot(draft);
        List<Keyframe> list = new ArrayList<>(r.doorKeyframes());
        float t = doorPreviewProgress();
        for (Keyframe k : list) {
            if (Math.abs(k.time() - t) < 0.02f) {
                t = Math.min(0.95f, Math.max(0.05f, t + 0.25f));
                if (t >= 0.95f) t = 0.5f;
                break;
            }
        }
        list.add(Keyframe.sample(list, t).withTime(t));
        Node updated = r.withDoorKeyframes(list);
        replaceNode(rootId, updated);
        for (int i = 0; i < updated.doorKeyframes().size(); i++) {
            if (Math.abs(updated.doorKeyframes().get(i).time() - t) < 1e-4f) {
                selectedKeyframeIndex = i;
                break;
            }
        }
        doorPreviewPlaying = false;
        doorPreviewProgress = t;
    }

    public void deleteSelectedDoorKeyframe(String rootId) {
        Node r = findNode(rootId);
        if (r == null || r.nodeType() != NodeType.DOOR || r.doorKeyframes().size() <= 2) {
            showToast("运动车门至少保留 2 个关键帧");
            return;
        }
        int idx = selectedKeyframeIndex >= 0 ? selectedKeyframeIndex : (r.doorKeyframes().size() - 1);
        if (idx < 0 || idx >= r.doorKeyframes().size()) return;
        pushUndoSnapshot(draft);
        List<Keyframe> list = new ArrayList<>(r.doorKeyframes());
        list.remove(idx);
        replaceNode(rootId, r.withDoorKeyframes(list));
        selectedKeyframeIndex = Math.min(selectedKeyframeIndex, list.size() - 1);
    }

    public void replaceDoorKeyframe(String rootId, int idx, Keyframe nextKf) {
        Node r = findNode(rootId);
        if (r == null || idx < 0 || idx >= r.doorKeyframes().size() || nextKf == null) return;
        List<Keyframe> list = new ArrayList<>(r.doorKeyframes());
        list.set(idx, nextKf);
        Node updated = r.withDoorKeyframes(list);
        replaceNode(rootId, updated);
        if (selectedKeyframeIndex == idx) {
            int newIdx = updated.doorKeyframes().indexOf(nextKf);
            if (newIdx >= 0) selectedKeyframeIndex = newIdx;
        }
    }

    // ==================== Visibility, Lock, Collapse & Outliner Selection ====================

    public void toggleRowVisibility(OutlinerRow row) {
        if (row == null) return;
        pushUndoSnapshot(draft);
        if (row.isCollisionBox()) {
            CollisionBox cb = findCollisionBox(row.ownerRootId(), row.id());
            if (cb != null) updateCollisionBox(row.ownerRootId(), cb.withEnabled(!cb.enabled()));
        } else {
            Node n = findNode(row.id());
            if (n != null) replaceNode(n.id(), n.withVisible(!n.visible()));
        }
    }

    public void toggleNodeLocked(String nodeId) {
        Node n = findNode(nodeId);
        if (n == null) return;
        pushUndoSnapshot(draft);
        replaceNode(n.id(), n.withLocked(!n.locked()));
    }

    public void setNodeLocked(String nodeId, boolean locked) {
        Node n = findNode(nodeId);
        if (n == null || n.locked() == locked) return;
        pushUndoSnapshot(draft);
        replaceNode(n.id(), n.withLocked(locked));
    }

    public boolean toggleGroupCollapsed(String groupId) {
        if (groupId == null) return false;
        boolean nowCollapsed;
        if (!collapsedGroups.remove(groupId)) {
            collapsedGroups.add(groupId);
            nowCollapsed = true;
        } else {
            nowCollapsed = false;
        }
        collapseVersion++;
        return nowCollapsed;
    }

    public boolean isGroupCollapsed(String groupId) {
        return groupId != null && collapsedGroups.contains(groupId);
    }

    private void uncollapseGroup(String groupId) {
        if (groupId != null && collapsedGroups.remove(groupId)) {
            collapseVersion++;
        }
    }

    /**
     * Handles clicking an outliner row with exact {@value #DOUBLE_CLICK_RENAME_MS} ms double-click inline rename
     * detection matching {@code ModelWorkbenchScreen.java:1095-1114}.
     *
     * @return {@code true} if the click initiated inline renaming, {@code false} if it updated selection
     */
    public boolean clickOutlinerRow(OutlinerRow row) {
        return clickOutlinerRow(row, clockMs.getAsLong());
    }

    public boolean clickOutlinerRow(OutlinerRow row, long nowMs) {
        if (row == null) return false;
        boolean startedRename = false;
        if (row.id().equals(lastClickedRowId) && (nowMs - lastClickMs) < DOUBLE_CLICK_RENAME_MS) {
            beginRename(row.id(), row.isCollisionBox(), row.ownerRootId(), row.label());
            startedRename = true;
        } else {
            if (row.isCollisionBox()) {
                if (row.isDoorInteractBox()) {
                    selectDoorInteractBox(row.ownerRootId(), row.id());
                } else {
                    selectCollisionBox(row.ownerRootId(), row.id());
                }
            } else {
                selectNode(row.id(), row.isTopLevel());
            }
        }
        lastClickMs = nowMs;
        lastClickedRowId = row.id();
        return startedRename;
    }

    public void selectNode(String nodeId) {
        selectNode(nodeId, isTopRoot(nodeId));
    }

    public void selectNode(String nodeId, boolean isTopLevel) {
        this.selectedCollisionBoxId = null;
        this.selectedCollisionOwnerRootId = null;
        this.selectedBoxIsDoorInteract = false;
        this.selectedNodeId = nodeId;
        if (!isTopLevel) {
            this.selectedKeyframeIndex = -1;
        }
    }

    public void selectCollisionBox(String ownerRootId, String boxId) {
        this.selectedCollisionBoxId = boxId;
        this.selectedCollisionOwnerRootId = ownerRootId;
        this.selectedBoxIsDoorInteract = false;
        this.selectedNodeId = ownerRootId;
        this.selectedKeyframeIndex = -1;
    }

    public void selectDoorInteractBox(String ownerRootId, String boxId) {
        this.selectedCollisionBoxId = boxId;
        this.selectedCollisionOwnerRootId = ownerRootId;
        this.selectedBoxIsDoorInteract = true;
        this.selectedNodeId = ownerRootId;
        this.selectedKeyframeIndex = -1;
    }

    // ==================== Inline Renaming ====================

    public void beginRename(String id, boolean isBox, String ownerRootId, String currentLabel) {
        this.renamingId = id;
        this.renamingIsBox = isBox;
        this.renamingOwnerRootId = ownerRootId;
        this.renameText = currentLabel == null ? "" : currentLabel;
    }

    public boolean appendRenameChar(char ch) {
        if (renamingId == null) return false;
        if (ch >= 32 && renameText.length() < MAX_RENAME_LENGTH) {
            renameText += ch;
        }
        return true;
    }

    public boolean backspaceRename() {
        if (renamingId == null) return false;
        if (!renameText.isEmpty()) {
            renameText = renameText.substring(0, renameText.length() - 1);
        }
        return true;
    }

    public void cancelRename() {
        this.renamingId = null;
        this.renamingOwnerRootId = null;
    }

    public void commitRename() {
        if (renamingId == null) return;
        String clean = renameText.trim();
        if (!clean.isEmpty()) {
            pushUndoSnapshot(draft);
            if (renamingIsBox) {
                String ownerId = renamingOwnerRootId != null ? renamingOwnerRootId : selectedCollisionOwnerRootId;
                CollisionBox cb = findCollisionBox(ownerId, renamingId);
                if (cb != null) updateCollisionBox(ownerId, cb.withName(clean));
            } else {
                Node n = findNode(renamingId);
                if (n != null) replaceNode(n.id(), n.withName(clean));
            }
        }
        renamingId = null;
        renamingOwnerRootId = null;
    }

    // ==================== Numeric Field Editing & Scrubbing ====================

    public boolean appendFieldChar(char ch) {
        if (activeFieldId == -1) return false;
        if ((ch >= '0' && ch <= '9') || ch == '-' || ch == '.' || ch == '+') {
            if (fieldText.length() < MAX_FIELD_TEXT_LENGTH) {
                fieldText += ch;
            }
        }
        return true;
    }

    public boolean backspaceField() {
        if (activeFieldId == -1) return false;
        if (!fieldText.isEmpty()) {
            fieldText = fieldText.substring(0, fieldText.length() - 1);
        }
        return true;
    }

    public void cancelActiveField() {
        this.activeFieldId = -1;
    }

    public void commitActiveField() {
        int fid = activeFieldId;
        activeFieldId = -1;
        if (fid < 0) return;
        try {
            applyFieldValue(fid, Float.parseFloat(fieldText.trim()), true);
        } catch (NumberFormatException ignored) {
            // Ignore malformed numeric text, restoring previous value verbatim to ModelWorkbenchScreen
        }
    }

    public float readFieldValue(int fid) {
        if (fid == FIELD_DOOR_DURATION) {
            Node top = findTopRoot(selectedCollisionBoxId != null ? selectedCollisionOwnerRootId : selectedNodeId);
            return top != null ? top.doorDurationTicks() : 20f;
        }
        if (fid >= FIELD_ANCHOR_X && fid <= FIELD_ANCHOR_Z) {
            Node top = findTopRoot(selectedCollisionBoxId != null ? selectedCollisionOwnerRootId : selectedNodeId);
            if (top == null) return 0f;
            WorkbenchModels.AnchorTag tag = top.anchorTag();
            return switch (fid) {
                case FIELD_ANCHOR_X -> tag.offsetX();
                case FIELD_ANCHOR_Y -> tag.offsetY();
                case FIELD_ANCHOR_Z -> tag.offsetZ();
                default -> 0f;
            };
        }
        if (selectedCollisionBoxId != null) {
            CollisionBox cb = findCollisionBox(selectedCollisionOwnerRootId, selectedCollisionBoxId);
            if (cb == null) return 0f;
            return switch (fid) {
                case FIELD_POS_X -> cb.centerX() - 0.5f;
                case FIELD_POS_Y -> cb.centerY();
                case FIELD_POS_Z -> cb.centerZ() - 0.5f;
                case FIELD_SCALE_X -> cb.sizeX();
                case FIELD_SCALE_Y -> cb.sizeY();
                case FIELD_SCALE_Z -> cb.sizeZ();
                default -> 0f;
            };
        }
        if (selectedKeyframeIndex >= 0) {
            Node top = findTopRoot(selectedNodeId);
            if (top == null || selectedKeyframeIndex >= top.doorKeyframes().size()) return 0f;
            Keyframe kf = top.doorKeyframes().get(selectedKeyframeIndex);
            return switch (fid) {
                case FIELD_POS_X -> kf.posX();
                case FIELD_POS_Y -> kf.posY();
                case FIELD_POS_Z -> kf.posZ();
                case FIELD_ROT_X -> kf.rotX();
                case FIELD_ROT_Y -> kf.rotY();
                case FIELD_ROT_Z -> kf.rotZ();
                case FIELD_KEYFRAME_TIME -> kf.time();
                default -> 0f;
            };
        }
        Node n = findNode(selectedNodeId);
        if (n == null) return 0f;
        return switch (fid) {
            case FIELD_POS_X -> n.posX();
            case FIELD_POS_Y -> n.posY();
            case FIELD_POS_Z -> n.posZ();
            case FIELD_SCALE_X -> n.scaleX();
            case FIELD_SCALE_Y -> n.scaleY();
            case FIELD_SCALE_Z -> n.scaleZ();
            case FIELD_PIVOT_X -> n.pivotX();
            case FIELD_PIVOT_Y -> n.pivotY();
            case FIELD_PIVOT_Z -> n.pivotZ();
            case FIELD_ROT_X -> n.rotX();
            case FIELD_ROT_Y -> n.rotY();
            case FIELD_ROT_Z -> n.rotZ();
            default -> 0f;
        };
    }

    public void applyFieldValue(int fid, float val, boolean pushUndo) {
        if (!Float.isFinite(val)) return;
        if (fid == FIELD_DOOR_DURATION) {
            Node top = findTopRoot(selectedCollisionBoxId != null ? selectedCollisionOwnerRootId : selectedNodeId);
            if (top == null) return;
            if (pushUndo) pushUndoSnapshot(draft);
            replaceNode(top.id(), top.withDoorDurationTicks(Math.round(val)));
            return;
        }
        if (fid >= FIELD_ANCHOR_X && fid <= FIELD_ANCHOR_Z) {
            Node top = findTopRoot(selectedCollisionBoxId != null ? selectedCollisionOwnerRootId : selectedNodeId);
            if (top == null || !top.group() || !top.anchorTag().enabled()) return;
            WorkbenchModels.AnchorTag tag = top.anchorTag();
            int iv = Math.round(val);
            int ox = fid == FIELD_ANCHOR_X ? iv : tag.offsetX();
            int oy = fid == FIELD_ANCHOR_Y ? iv : tag.offsetY();
            int oz = fid == FIELD_ANCHOR_Z ? iv : tag.offsetZ();
            setRootAnchorOffset(top.id(), ox, oy, oz, pushUndo);
            return;
        }
        if (selectedCollisionBoxId != null) {
            CollisionBox cb = findCollisionBox(selectedCollisionOwnerRootId, selectedCollisionBoxId);
            if (cb == null) return;
            if (pushUndo) pushUndoSnapshot(draft);
            float cx = cb.centerX() - 0.5f, cy = cb.centerY(), cz = cb.centerZ() - 0.5f;
            float sx = cb.sizeX(), sy = cb.sizeY(), sz = cb.sizeZ();
            switch (fid) {
                case FIELD_POS_X -> cx = val;
                case FIELD_POS_Y -> cy = val;
                case FIELD_POS_Z -> cz = val;
                case FIELD_SCALE_X -> sx = Math.max(MIN_COLLISION_BOX_EDIT_SIZE, val);
                case FIELD_SCALE_Y -> sy = Math.max(MIN_COLLISION_BOX_EDIT_SIZE, val);
                case FIELD_SCALE_Z -> sz = Math.max(MIN_COLLISION_BOX_EDIT_SIZE, val);
                default -> { return; }
            }
            updateCollisionBox(selectedCollisionOwnerRootId,
                    CollisionBox.fromCenterSize(cb.id(), cb.name(), cx + 0.5f, cy, cz + 0.5f, sx, sy, sz, cb.enabled()));
            return;
        }
        if (selectedKeyframeIndex >= 0) {
            Node top = findTopRoot(selectedNodeId);
            if (top == null || selectedKeyframeIndex >= top.doorKeyframes().size()) return;
            if (pushUndo) pushUndoSnapshot(draft);
            Keyframe kf = top.doorKeyframes().get(selectedKeyframeIndex);
            Keyframe next = switch (fid) {
                case FIELD_POS_X -> kf.withPos(val, kf.posY(), kf.posZ());
                case FIELD_POS_Y -> kf.withPos(kf.posX(), val, kf.posZ());
                case FIELD_POS_Z -> kf.withPos(kf.posX(), kf.posY(), val);
                case FIELD_ROT_X -> kf.withRot(val, kf.rotY(), kf.rotZ());
                case FIELD_ROT_Y -> kf.withRot(kf.rotX(), val, kf.rotZ());
                case FIELD_ROT_Z -> kf.withRot(kf.rotX(), kf.rotY(), val);
                case FIELD_KEYFRAME_TIME -> kf.withTime(val);
                default -> kf;
            };
            replaceDoorKeyframe(top.id(), selectedKeyframeIndex, next);
            if (fid == FIELD_KEYFRAME_TIME) {
                doorPreviewProgress = next.time();
            }
            return;
        }
        Node n = findNode(selectedNodeId);
        if (n == null || n.locked()) return;
        if (pushUndo) pushUndoSnapshot(draft);
        Node next = switch (fid) {
            case FIELD_POS_X -> n.withPos(val, n.posY(), n.posZ());
            case FIELD_POS_Y -> n.withPos(n.posX(), val, n.posZ());
            case FIELD_POS_Z -> n.withPos(n.posX(), n.posY(), val);
            case FIELD_SCALE_X -> n.withScale(val, n.scaleY(), n.scaleZ());
            case FIELD_SCALE_Y -> n.withScale(n.scaleX(), val, n.scaleZ());
            case FIELD_SCALE_Z -> n.withScale(n.scaleX(), n.scaleY(), val);
            case FIELD_PIVOT_X -> n.withPivot(val, n.pivotY(), n.pivotZ());
            case FIELD_PIVOT_Y -> n.withPivot(n.pivotX(), val, n.pivotZ());
            case FIELD_PIVOT_Z -> n.withPivot(n.pivotX(), n.pivotY(), val);
            case FIELD_ROT_X -> n.withRot(val, n.rotY(), n.rotZ());
            case FIELD_ROT_Y -> n.withRot(n.rotX(), val, n.rotZ());
            case FIELD_ROT_Z -> n.withRot(n.rotX(), n.rotY(), val);
            default -> n;
        };
        replaceNode(n.id(), next);
    }

    // ==================== 64-Step Undo / Redo ====================

    public void pushUndoSnapshot(SceneConfig snapshot) {
        if (snapshot == null) return;
        undoStack.push(snapshot);
        if (undoStack.size() > MAX_UNDO_STEPS) {
            undoStack.removeLast();
        }
        redoStack.clear();
    }

    public boolean undo() {
        if (undoStack.isEmpty()) return false;
        redoStack.push(draft);
        setDraft(undoStack.pop());
        return true;
    }

    public boolean redo() {
        if (redoStack.isEmpty()) return false;
        undoStack.push(draft);
        setDraft(redoStack.pop());
        return true;
    }

    public boolean canUndo() { return !undoStack.isEmpty(); }
    public boolean canRedo() { return !redoStack.isEmpty(); }
    public int undoSize() { return undoStack.size(); }
    public int redoSize() { return redoStack.size(); }

    // ==================== 3D Ray Picking ====================

    /**
     * Picks the nearest visible mesh node or enabled collision box intersected by {@code (rayOrig, rayDir)}.
     *
     * @param worldCoords {@code true} if the ray is in world coordinates (anchor at {@link #anchorPos()}),
     *                    {@code false} if in scene-local coordinates (anchor floor center at {@code (0, 0, 0)})
     * @return {@code true} if a node or collision box was hit and selected
     */
    public boolean pickObjectByRay(double[] rayOrig, double[] rayDir, boolean worldCoords,
                                   Function<String, WorkbenchMeshData> meshLookup) {
        if (rayOrig == null || rayDir == null || rayOrig.length < 3 || rayDir.length < 3) return false;
        String[] hitNode = {null};
        double[] hitT = {Double.POSITIVE_INFINITY};
        for (Node root : draft.roots()) {
            Mat4 base = worldCoords ? rootBaseWorldMatrix(root) : rootBaseLocalMatrix(root);
            pickNodeRecursive(root, base, rayOrig, rayDir, hitT, hitNode, meshLookup);
        }
        double bestT = hitT[0];
        String bestNode = hitNode[0];
        String bestBox = null;
        String bestBoxOwner = null;
        boolean bestBoxIsDoorInteract = false;

        double boxOx = worldCoords ? anchorPos.x() : -0.5;
        double boxOy = worldCoords ? anchorPos.y() : 0.0;
        double boxOz = worldCoords ? anchorPos.z() : -0.5;

        for (Node root : draft.roots()) {
            for (CollisionBox cb : root.collisionBoxes()) {
                if (!cb.enabled()) continue;
                float[] box = {
                        (float) (boxOx + cb.minX()), (float) (boxOy + cb.minY()), (float) (boxOz + cb.minZ()),
                        (float) (boxOx + cb.maxX()), (float) (boxOy + cb.maxY()), (float) (boxOz + cb.maxZ())
                };
                double t = ModelWorkbenchGizmoEngine.intersectRayAabb(rayOrig, rayDir, box);
                if (t >= 0.0 && t < bestT) {
                    bestT = t;
                    bestBox = cb.id();
                    bestBoxOwner = root.id();
                    bestBoxIsDoorInteract = false;
                    bestNode = null;
                }
            }
            if (root.nodeType() == NodeType.DOOR) {
                for (CollisionBox cb : root.doorInteractBoxes()) {
                    if (!cb.enabled()) continue;
                    float[] box = {
                            (float) (boxOx + cb.minX()), (float) (boxOy + cb.minY()), (float) (boxOz + cb.minZ()),
                            (float) (boxOx + cb.maxX()), (float) (boxOy + cb.maxY()), (float) (boxOz + cb.maxZ())
                    };
                    double t = ModelWorkbenchGizmoEngine.intersectRayAabb(rayOrig, rayDir, box);
                    if (t >= 0.0 && t < bestT) {
                        bestT = t;
                        bestBox = cb.id();
                        bestBoxOwner = root.id();
                        bestBoxIsDoorInteract = true;
                        bestNode = null;
                    }
                }
            }
        }

        if (bestBox != null) {
            if (bestBoxIsDoorInteract) {
                selectDoorInteractBox(bestBoxOwner, bestBox);
            } else {
                selectCollisionBox(bestBoxOwner, bestBox);
            }
            return true;
        }
        if (bestNode != null) {
            selectNode(bestNode, false);
            return true;
        }
        return false;
    }

    private static void pickNodeRecursive(Node node, Mat4 parentMat, double[] orig, double[] dir,
                                          double[] bestT, String[] bestId,
                                          Function<String, WorkbenchMeshData> meshLookup) {
        if (!node.visible()) return;
        Mat4 m = parentMat.mul(node.localMatrix());
        if (!node.group()) {
            float[] b = transformedMeshBounds(node, m, meshLookup);
            if (b != null) {
                double t = ModelWorkbenchGizmoEngine.intersectRayAabb(orig, dir, b);
                if (t >= 0.0 && t < bestT[0]) {
                    bestT[0] = t;
                    bestId[0] = node.id();
                }
            }
        }
        for (Node ch : node.children()) {
            pickNodeRecursive(ch, m, orig, dir, bestT, bestId, meshLookup);
        }
    }

    // ==================== Outliner Rows & Tree Queries ====================

    public List<OutlinerRow> outlinerRows() {
        if (cachedRowsDraftRevision == draftRevision && cachedRowsCollapseVersion == collapseVersion) {
            return cachedRows;
        }
        cachedRows = buildOutlinerRows();
        cachedRowsDraftRevision = draftRevision;
        cachedRowsCollapseVersion = collapseVersion;
        return cachedRows;
    }

    public List<OutlinerRow> buildOutlinerRows() {
        List<OutlinerRow> out = new ArrayList<>();
        for (Node root : draft.roots()) {
            boolean hasDoorBoxes = root.nodeType() == NodeType.DOOR && !root.doorInteractBoxes().isEmpty();
            boolean hasKids = !root.children().isEmpty() || !root.collisionBoxes().isEmpty() || hasDoorBoxes;
            boolean isCube = !root.group() && Node.BUILTIN_CUBE_HASH.equals(root.meshHash());
            out.add(new OutlinerRow(root.id(), root.id(), root.name(), 0,
                    root.group(), isCube, false, true, root.nodeType(), root.visible(), root.locked(), hasKids, false));
            if (!collapsedGroups.contains(root.id())) {
                for (Node ch : root.children()) {
                    appendOutlinerChildRows(ch, root.id(), 1, out);
                }
                for (CollisionBox cb : root.collisionBoxes()) {
                    out.add(new OutlinerRow(cb.id(), root.id(), cb.name(), 1,
                            false, false, true, false, root.nodeType(), cb.enabled(), false, false, false));
                }
                if (root.nodeType() == NodeType.DOOR) {
                    for (CollisionBox cb : root.doorInteractBoxes()) {
                        out.add(new OutlinerRow(cb.id(), root.id(), cb.name(), 1,
                                false, false, true, false, root.nodeType(), cb.enabled(), false, false, true));
                    }
                }
            }
        }
        return List.copyOf(out);
    }

    private void appendOutlinerChildRows(Node node, String ownerRootId, int depth, List<OutlinerRow> out) {
        boolean hasKids = !node.children().isEmpty();
        boolean isCube = !node.group() && Node.BUILTIN_CUBE_HASH.equals(node.meshHash());
        out.add(new OutlinerRow(node.id(), ownerRootId, node.name(), depth,
                node.group(), isCube, false, false, NodeType.STATIC, node.visible(), node.locked(), hasKids));
        if (hasKids && !collapsedGroups.contains(node.id())) {
            for (Node ch : node.children()) {
                appendOutlinerChildRows(ch, ownerRootId, depth + 1, out);
            }
        }
    }

    public Node findNode(String id) {
        return id == null ? null : findNodeInList(draft.roots(), id);
    }

    private static Node findNodeInList(List<Node> list, String id) {
        for (Node n : list) {
            if (n.id().equals(id)) return n;
            Node hit = findNodeInList(n.children(), id);
            if (hit != null) return hit;
        }
        return null;
    }

    public Node findTopRoot(String nodeId) {
        if (nodeId == null) return null;
        for (Node r : draft.roots()) {
            if (r.id().equals(nodeId) || findNodeInList(r.children(), nodeId) != null) return r;
        }
        return null;
    }

    public boolean isTopRoot(String nodeId) {
        if (nodeId == null) return false;
        for (Node r : draft.roots()) {
            if (r.id().equals(nodeId)) return true;
        }
        return false;
    }

    /** Returns the immediate parent node ID of {@code nodeId}, or {@code null} if top-level or not found. */
    public String findParentId(String nodeId) {
        if (nodeId == null) return null;
        return findParentIdInList(draft.roots(), null, nodeId);
    }

    private static String findParentIdInList(List<Node> list, String parentId, String targetId) {
        for (Node n : list) {
            if (n.id().equals(targetId)) return parentId;
            if (!n.children().isEmpty()) {
                String hit = findParentIdInList(n.children(), n.id(), targetId);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    /** Returns {@code true} if {@code candidateId} is strictly inside the subtree of {@code ancestorId}. */
    public boolean isDescendantOf(String candidateId, String ancestorId) {
        if (candidateId == null || ancestorId == null || candidateId.equals(ancestorId)) return false;
        Node ancestor = findNode(ancestorId);
        return ancestor != null && findNodeInList(ancestor.children(), candidateId) != null;
    }

    /** Returns depth of {@code nodeId} (0 for top-level roots, -1 if not found). */
    public int nodeDepth(String nodeId) {
        if (nodeId == null) return -1;
        return nodeDepthInList(draft.roots(), nodeId, 0);
    }

    private static int nodeDepthInList(List<Node> list, String targetId, int depth) {
        for (Node n : list) {
            if (n.id().equals(targetId)) return depth;
            if (!n.children().isEmpty()) {
                int hit = nodeDepthInList(n.children(), targetId, depth + 1);
                if (hit >= 0) return hit;
            }
        }
        return -1;
    }

    /** Returns the index of {@code nodeId} inside {@code parentId}'s children (or {@code draft.roots()} if null). */
    public int siblingIndex(String parentId, String nodeId) {
        if (nodeId == null) return -1;
        List<Node> list;
        if (parentId == null) {
            list = draft.roots();
        } else {
            Node p = findNode(parentId);
            if (p == null) return -1;
            list = p.children();
        }
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id().equals(nodeId)) return i;
        }
        return -1;
    }

    public CollisionBox findCollisionBox(String rootId, String boxId) {
        if (rootId == null || boxId == null) return null;
        Node r = findNode(rootId);
        if (r == null) return null;
        for (CollisionBox cb : r.collisionBoxes()) {
            if (cb.id().equals(boxId)) return cb;
        }
        for (CollisionBox cb : r.doorInteractBoxes()) {
            if (cb.id().equals(boxId)) return cb;
        }
        return null;
    }

    private static boolean isDoorInteractBox(Node root, String boxId) {
        if (root == null || boxId == null) return false;
        for (CollisionBox cb : root.doorInteractBoxes()) {
            if (cb.id().equals(boxId)) return true;
        }
        return false;
    }

    // ==================== World / Local Matrices, Gizmo Origin & Bounds ====================

    public Vec activeGizmoWorldOrigin() {
        if (selectedCollisionBoxId != null) {
            CollisionBox cb = findCollisionBox(selectedCollisionOwnerRootId, selectedCollisionBoxId);
            if (cb != null) {
                return new Vec(
                        anchorPos.x() + cb.centerX(),
                        anchorPos.y() + cb.centerY(),
                        anchorPos.z() + cb.centerZ());
            }
        }
        if (selectedNodeId == null) return null;
        Mat4 m = worldMatrixOfNode(selectedNodeId);
        if (m == null) return null;
        Node n = findNode(selectedNodeId);
        if (n == null) return null;
        return m.transformPosition(new Vec(n.pivotX(), n.pivotY(), n.pivotZ()));
    }

    public Vec activeGizmoLocalOrigin() {
        Vec w = activeGizmoWorldOrigin();
        if (w == null) return null;
        return new Vec(w.x() - (anchorPos.x() + 0.5), w.y() - anchorPos.y(), w.z() - (anchorPos.z() + 0.5));
    }

    public float[] selectedWorldBounds(Function<String, WorkbenchMeshData> meshLookup) {
        if (selectedCollisionBoxId != null || selectedNodeId == null) return null;
        Node node = findNode(selectedNodeId);
        if (node == null) return null;
        Mat4 parentMat = parentWorldMatrixOfNode(selectedNodeId);
        if (parentMat == null) return null;
        float[] acc = new float[]{
                Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY
        };
        accumulateBounds(node, parentMat, acc, meshLookup);
        return Float.isFinite(acc[0]) ? acc : null;
    }

    public float[] selectedLocalBounds(Function<String, WorkbenchMeshData> meshLookup) {
        float[] wb = selectedWorldBounds(meshLookup);
        if (wb == null) return null;
        float ox = anchorPos.x() + 0.5f;
        float oy = anchorPos.y();
        float oz = anchorPos.z() + 0.5f;
        return new float[]{wb[0] - ox, wb[1] - oy, wb[2] - oz, wb[3] - ox, wb[4] - oy, wb[5] - oz};
    }

    public Mat4 rootBaseWorldMatrix(Node root) {
        Mat4 m = Mat4.translation(anchorPos.x() + 0.5, anchorPos.y(), anchorPos.z() + 0.5);
        if (root != null && root.nodeType() == NodeType.DOOR) {
            m = m.mul(root.doorAnimationMatrix(doorPreviewProgress()));
        }
        return m;
    }

    public Mat4 rootBaseLocalMatrix(Node root) {
        if (root != null && root.nodeType() == NodeType.DOOR) {
            return root.doorAnimationMatrix(doorPreviewProgress());
        }
        return Mat4.IDENTITY;
    }

    public Mat4 worldMatrixOfNode(String targetId) {
        if (targetId == null) return null;
        for (Node r : draft.roots()) {
            Mat4 res = findNodeMatrix(r, rootBaseWorldMatrix(r), targetId, false);
            if (res != null) return res;
        }
        return null;
    }

    public Mat4 parentWorldMatrixOfNode(String targetId) {
        if (targetId == null) return null;
        for (Node r : draft.roots()) {
            Mat4 res = findNodeMatrix(r, rootBaseWorldMatrix(r), targetId, true);
            if (res != null) return res;
        }
        return null;
    }

    public Mat4 localMatrixOfNode(String targetId) {
        if (targetId == null) return null;
        for (Node r : draft.roots()) {
            Mat4 res = findNodeMatrix(r, rootBaseLocalMatrix(r), targetId, false);
            if (res != null) return res;
        }
        return null;
    }

    public Mat4 parentLocalMatrixOfNode(String targetId) {
        if (targetId == null) return null;
        for (Node r : draft.roots()) {
            Mat4 res = findNodeMatrix(r, rootBaseLocalMatrix(r), targetId, true);
            if (res != null) return res;
        }
        return null;
    }

    private static Mat4 findNodeMatrix(Node cur, Mat4 parent, String targetId, boolean wantParent) {
        Mat4 self = parent.mul(cur.localMatrix());
        if (cur.id().equals(targetId)) return wantParent ? parent : self;
        for (Node ch : cur.children()) {
            Mat4 hit = findNodeMatrix(ch, self, targetId, wantParent);
            if (hit != null) return hit;
        }
        return null;
    }

    private static void accumulateBounds(Node node, Mat4 parentMat, float[] acc,
                                         Function<String, WorkbenchMeshData> meshLookup) {
        Mat4 m = parentMat.mul(node.localMatrix());
        if (!node.group()) {
            float[] b = transformedMeshBounds(node, m, meshLookup);
            if (b != null) {
                for (int i = 0; i < 3; i++) {
                    if (b[i] < acc[i]) acc[i] = b[i];
                    if (b[i + 3] > acc[i + 3]) acc[i + 3] = b[i + 3];
                }
            }
        }
        for (Node ch : node.children()) {
            accumulateBounds(ch, m, acc, meshLookup);
        }
    }

    public static float[] transformedMeshBounds(Node node, Mat4 mat, Function<String, WorkbenchMeshData> meshLookup) {
        if (node == null || mat == null) return null;
        WorkbenchMeshData md;
        if (Node.BUILTIN_CUBE_HASH.equals(node.meshHash())) {
            md = WorkbenchMeshData.BUILTIN_CUBE;
        } else {
            md = meshLookup != null ? meshLookup.apply(node.meshHash()) : null;
        }
        if (md == null || md.isEmpty()) return null;
        float[] lb = md.bounds();
        if (lb == null) return null;
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        for (int ix = 0; ix < 2; ix++) {
            for (int iy = 0; iy < 2; iy++) {
                for (int iz = 0; iz < 2; iz++) {
                    Vec v = mat.transformPosition(new Vec(
                            ix == 0 ? lb[0] : lb[3],
                            iy == 0 ? lb[1] : lb[4],
                            iz == 0 ? lb[2] : lb[5]));
                    float vx = (float) v.x(), vy = (float) v.y(), vz = (float) v.z();
                    if (vx < minX) minX = vx; if (vx > maxX) maxX = vx;
                    if (vy < minY) minY = vy; if (vy > maxY) maxY = vy;
                    if (vz < minZ) minZ = vz; if (vz > maxZ) maxZ = vz;
                }
            }
        }
        return new float[]{minX, minY, minZ, maxX, maxY, maxZ};
    }

    // ==================== Internal Mutation Helpers ====================

    private void setDraft(SceneConfig next) {
        this.draft = next == null ? SceneConfig.EMPTY : next;
        this.draftRevision++;
    }

    private void updateCollisionBox(String rootId, CollisionBox updated) {
        Node r = findNode(rootId);
        if (r == null) return;
        if (isDoorInteractBox(r, updated.id())) {
            List<CollisionBox> next = new ArrayList<>(r.doorInteractBoxes().size());
            for (CollisionBox cb : r.doorInteractBoxes()) {
                next.add(cb.id().equals(updated.id()) ? updated : cb);
            }
            replaceNode(rootId, r.withDoorInteractBoxes(next));
            return;
        }
        List<CollisionBox> next = new ArrayList<>(r.collisionBoxes().size());
        for (CollisionBox cb : r.collisionBoxes()) {
            next.add(cb.id().equals(updated.id()) ? updated : cb);
        }
        replaceNode(rootId, r.withCollisionBoxes(next));
    }

    private void replaceNode(String id, Node replacement) {
        setDraft(draft.withRoots(replaceInList(draft.roots(), id, replacement)));
    }

    private static List<Node> replaceInList(List<Node> list, String id, Node rep) {
        List<Node> out = new ArrayList<>(list.size());
        for (Node n : list) {
            if (n.id().equals(id)) out.add(rep);
            else if (!n.children().isEmpty()) out.add(n.withChildren(replaceInList(n.children(), id, rep)));
            else out.add(n);
        }
        return out;
    }

    private static List<Node> removeNodeFromList(List<Node> list, String id) {
        List<Node> out = new ArrayList<>(list.size());
        for (Node n : list) {
            if (n.id().equals(id)) continue;
            if (!n.children().isEmpty()) out.add(n.withChildren(removeNodeFromList(n.children(), id)));
            else out.add(n);
        }
        return out;
    }

    private static List<Node> insertSibling(List<Node> list, String afterId, Node dup) {
        List<Node> out = new ArrayList<>(list.size() + 1);
        for (Node n : list) {
            out.add(n.children().isEmpty() ? n : n.withChildren(insertSibling(n.children(), afterId, dup)));
            if (n.id().equals(afterId)) out.add(dup);
        }
        return out;
    }

    private static List<Node> insertChildAt(List<Node> list, String parentId, int index, Node child) {
        List<Node> out = new ArrayList<>(list.size());
        for (Node n : list) {
            if (n.id().equals(parentId)) {
                List<Node> kids = new ArrayList<>(n.children());
                int clamped = Math.max(0, Math.min(kids.size(), index));
                kids.add(clamped, child);
                out.add(n.withChildren(kids));
            } else if (!n.children().isEmpty()) {
                out.add(n.withChildren(insertChildAt(n.children(), parentId, index, child)));
            } else {
                out.add(n);
            }
        }
        return out;
    }

    // ==================== Formatting & Math Utilities ====================

    public static String formatNum(float v) {
        if (Math.abs(v) < 1e-4f) return "0";
        String s = String.format(Locale.ROOT, "%.3f", v);
        while (s.contains(".") && (s.endsWith("0") || s.endsWith("."))) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    public static float wrapYaw(float y) {
        if (!Float.isFinite(y)) return 0.0f;
        y %= 360.0f;
        return y < 0.0f ? y + 360.0f : y;
    }

    public static float clampPitch(float p) {
        if (!Float.isFinite(p)) return 0.0f;
        return Math.max(-89.0f, Math.min(89.0f, p));
    }

    private static float clamp01(float v) {
        if (!Float.isFinite(v)) return 0.0f;
        return Math.max(0.0f, Math.min(1.0f, v));
    }
}
