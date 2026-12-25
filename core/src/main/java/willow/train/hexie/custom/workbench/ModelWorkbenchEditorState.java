package willow.train.hexie.custom.workbench;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.UnaryOperator;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.workbench.WorkbenchModels.AnchorOrientation;
import willow.train.hexie.custom.workbench.WorkbenchModels.AnchorProperty;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.CouplerSpec;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorDirection;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorMotionType;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorPreset;
import willow.train.hexie.custom.workbench.WorkbenchModels.Keyframe;
import willow.train.hexie.custom.workbench.WorkbenchModels.LampMode;
import willow.train.hexie.custom.workbench.WorkbenchModels.LampSpec;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.NodeType;
import willow.train.hexie.custom.workbench.WorkbenchModels.RenderLayer;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;

/**
 * Platform-independent scene, selection, camera and editing commands for the Model Workbench.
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

    public enum TransformSpace {
        LOCAL("自身轴"),
        WORLD("世界轴");

        private final String label;
        TransformSpace(String label) { this.label = label; }
        public String label() { return label; }
        public TransformSpace toggle() { return this == LOCAL ? WORLD : LOCAL; }
    }

    public enum CouplerHandleKind { NONE, PIVOT, CONTACT }

    public enum DragKind {
        NONE, ORBIT, PAN, BALL_ORBIT, GIZMO, SCRUB_FIELD, DOOR_SLIDER, OPACITY_SLIDER,
        GLASS_OPACITY_SLIDER, LAMP_INTENSITY_SLIDER, OUTLINER_SCROLLBAR, SIDEBAR_RESIZE, OUTLINER_DRAG
    }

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
            boolean isDoorInteractBox,
            boolean isDoorHinge,
            RenderLayer renderLayer,
            boolean isCouplerPivot,
            boolean isCouplerContact,
            LampMode lampMode
    ) {
        public OutlinerRow {
            renderLayer = renderLayer != null ? renderLayer : RenderLayer.AUTO;
            lampMode = lampMode != null ? lampMode : LampMode.OFF;
        }

        public OutlinerRow(
                String id, String ownerRootId, String label, int depth,
                boolean isGroup, boolean isCube, boolean isCollisionBox, boolean isTopLevel,
                NodeType topType, boolean visible, boolean locked, boolean hasChildren) {
            this(id, ownerRootId, label, depth, isGroup, isCube, isCollisionBox, isTopLevel,
                    topType, visible, locked, hasChildren, false, false, RenderLayer.AUTO, false, false, LampMode.OFF);
        }

        public OutlinerRow(
                String id, String ownerRootId, String label, int depth,
                boolean isGroup, boolean isCube, boolean isCollisionBox, boolean isTopLevel,
                NodeType topType, boolean visible, boolean locked, boolean hasChildren,
                boolean isDoorInteractBox) {
            this(id, ownerRootId, label, depth, isGroup, isCube, isCollisionBox, isTopLevel,
                    topType, visible, locked, hasChildren, isDoorInteractBox, false, RenderLayer.AUTO, false, false, LampMode.OFF);
        }

        public OutlinerRow(
                String id, String ownerRootId, String label, int depth,
                boolean isGroup, boolean isCube, boolean isCollisionBox, boolean isTopLevel,
                NodeType topType, boolean visible, boolean locked, boolean hasChildren,
                boolean isDoorInteractBox, boolean isDoorHinge) {
            this(id, ownerRootId, label, depth, isGroup, isCube, isCollisionBox, isTopLevel,
                    topType, visible, locked, hasChildren, isDoorInteractBox, isDoorHinge, RenderLayer.AUTO, false, false, LampMode.OFF);
        }

        public OutlinerRow(
                String id, String ownerRootId, String label, int depth,
                boolean isGroup, boolean isCube, boolean isCollisionBox, boolean isTopLevel,
                NodeType topType, boolean visible, boolean locked, boolean hasChildren,
                boolean isDoorInteractBox, boolean isDoorHinge, RenderLayer renderLayer) {
            this(id, ownerRootId, label, depth, isGroup, isCube, isCollisionBox, isTopLevel,
                    topType, visible, locked, hasChildren, isDoorInteractBox, isDoorHinge, renderLayer, false, false, LampMode.OFF);
        }

        public boolean isVirtualHandle() {
            return isDoorHinge || isCouplerPivot || isCouplerContact;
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
    public static final int FIELD_GLASS_OPACITY = 17;
    public static final int FIELD_LAMP_INTENSITY = 18;
    public static final int FIELD_COUPLER_MAX_EXT = 19;

    // Drag snapping steps (#6)
    public static final float SNAP_DEFAULT = 1.0f / 16.0f;
    public static final float SNAP_CTRL = 0.1f;
    public static final float SNAP_SHIFT = 0.01f;
    public static final float ROT_SNAP_DEFAULT_DEG = 15.0f;
    public static final float ROT_SNAP_CTRL_DEG = 5.0f;
    public static final float ROT_SNAP_SHIFT_DEG = 1.0f;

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

    private final SceneConfig initialDraft;
    private final AnchorOrientation initialOrientation;
    private AnchorOrientation sourceOrientation;
    private SceneConfig draft;
    private long draftRevision = 1L;
    private WorkbenchTree.Index nodeIndex;
    private boolean closeConfirmOpen = false;
    private final Deque<HistoryStep> undoStack = new ArrayDeque<>();
    private final Deque<HistoryStep> redoStack = new ArrayDeque<>();

    // Selection state
    private String selectedNodeId = null;
    private final LinkedHashSet<String> selectedNodeIds = new LinkedHashSet<>();
    private String selectionAnchorNodeId = null;
    private String selectedCollisionBoxId = null;
    private String selectedCollisionOwnerRootId = null;
    private String selectedDoorHingeRootId = null;
    private String selectedCouplerHandleRootId = null;
    private CouplerHandleKind selectedCouplerHandleKind = CouplerHandleKind.NONE;
    private int selectedKeyframeIndex = -1;
    private final Set<String> collapsedGroups = new HashSet<>();

    // Tool & view options
    private ToolMode toolMode = ToolMode.MOVE;
    private TransformSpace transformSpace = TransformSpace.LOCAL;
    private boolean showGrid = true;
    private boolean orthoLikeFov = false;
    private float unselectedOpacity = 1.0f;
    private int opacitySliderX = 0;
    private int opacitySliderW = 60;
    private int glassOpacitySliderX = 0;
    private int glassOpacitySliderW = 60;
    private int lampIntensitySliderX = 0;
    private int lampIntensitySliderW = 60;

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
    private WorkbenchGizmoDrag gizmoDrag;
    private double dragStartX;
    private double dragStartY;
    private double lastMouseX;
    private double lastMouseY;
    private boolean draggedEnough = false;
    private HistoryStep dragStart;

    // Outliner scrollbar drag state (#7)
    private int outlinerScrollbarTrackTopY = 0;
    private int outlinerScrollbarTrackH = 1;
    private double outlinerScrollbarGrabOffset = 0.0;

    // Numeric field editing / scrubbing
    private int activeFieldId = -1;
    private String fieldText = "";
    private String initialFieldText = "";
    private int scrubFieldId = -1;
    private float scrubStartVal = 0.0f;

    // Inline renaming
    private String renamingId = null;
    private boolean renamingIsBox = false;
    private String renamingOwnerRootId = null;
    private String renameText = "";
    private long lastClickMs = 0L;
    private OutlinerRow lastClickedRow;
    private int lastClickOutlinerTop;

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
    private boolean pendingRowClick;
    private OutlinerDropTarget outlinerDropTarget = null;
    private double outlinerDragMouseX = 0.0;
    private double outlinerDragMouseY = 0.0;
    private long lastDividerClickMs = 0L;

    // Outliner right-click context menu state
    private String outlinerContextMenuNodeId = null;
    private double outlinerContextMenuX = 0.0;
    private double outlinerContextMenuY = 0.0;

    private List<OutlinerRow> cachedRows = List.of();
    private long cachedRowsDraftRevision = Long.MIN_VALUE;
    private long cachedRowsCollapseVersion = Long.MIN_VALUE;
    private long collapseVersion = 1L;

    public ModelWorkbenchEditorState(Cell anchorPos, SceneConfig initial) {
        this(anchorPos, initial, AnchorOrientation.DEFAULT);
    }

    public ModelWorkbenchEditorState(Cell anchorPos, SceneConfig initial, AnchorOrientation source) {
        this(anchorPos, initial, source, System::currentTimeMillis, System::nanoTime);
    }

    public ModelWorkbenchEditorState(Cell anchorPos, SceneConfig initial, LongSupplier clockMs, LongSupplier nanoClock) {
        this(anchorPos, initial, AnchorOrientation.DEFAULT, clockMs, nanoClock);
    }

    private ModelWorkbenchEditorState(Cell anchorPos, SceneConfig initial, AnchorOrientation source,
                                      LongSupplier clockMs, LongSupplier nanoClock) {
        this.anchorPos = Objects.requireNonNull(anchorPos, "anchorPos");
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
        this.initialOrientation = Objects.requireNonNull(source, "source");
        this.sourceOrientation = source;
        this.initialDraft = initial == null ? SceneConfig.EMPTY : initial;
        this.draft = this.initialDraft;
        this.lastFrameNanos = nanoClock.getAsLong();
        this.focusX = anchorPos.x() + 0.5;
        this.focusY = anchorPos.y() + 0.5;
        this.focusZ = anchorPos.z() + 0.5;
        if (!this.draft.roots().isEmpty()) {
            setSingleNodeSelection(this.draft.roots().get(0).id());
        }
        updateLayoutMetrics(screenWidth, screenHeight);
    }

    // ==================== Basic Accessors ====================

    public Cell anchorPos() { return anchorPos; }
    public SceneConfig currentDraft() { return draft; }
    public AnchorOrientation sourceOrientation() { return sourceOrientation; }
    public AnchorOrientation sourceOrientationChange() {
        return sourceOrientation.equals(initialOrientation) ? null : sourceOrientation;
    }
    public long draftRevision() { return draftRevision; }
    public boolean hasUnsavedChanges() { return sourceOrientationChange() != null || !Objects.equals(draft, initialDraft); }
    public boolean isCloseConfirmOpen() { return closeConfirmOpen; }

    public void openCloseConfirm() {
        if (isEditingDrag()) {
            finishEditingDrag();
        } else if (dragKind == DragKind.OUTLINER_DRAG) {
            clearOutlinerDrag();
        }
        dragKind = DragKind.NONE;
        draggedEnough = false;
        dismissOutlinerContextMenu();
        closeConfirmOpen = true;
    }

    public void dismissCloseConfirm() {
        closeConfirmOpen = false;
    }

    // ==================== Outliner Right-Click Context Menu ====================

    public boolean isOutlinerContextMenuOpen() {
        return outlinerContextMenuNodeId != null && findNode(outlinerContextMenuNodeId) != null;
    }

    public String outlinerContextMenuNodeId() {
        return isOutlinerContextMenuOpen() ? outlinerContextMenuNodeId : null;
    }

    public double outlinerContextMenuX() {
        return outlinerContextMenuX;
    }

    public double outlinerContextMenuY() {
        return outlinerContextMenuY;
    }

    public void openOutlinerContextMenu(String nodeId, double mx, double my) {
        if (nodeId == null || findNode(nodeId) == null) {
            dismissOutlinerContextMenu();
            return;
        }
        cancelRename();
        cancelActiveField();
        dragKind = DragKind.NONE;
        draggedEnough = false;
        clearOutlinerDrag();
        if (!isNodeSelected(nodeId)) {
            selectNode(nodeId, isTopRoot(nodeId));
        }
        this.outlinerContextMenuNodeId = nodeId;
        this.outlinerContextMenuX = Double.isFinite(mx) ? mx : 0.0;
        this.outlinerContextMenuY = Double.isFinite(my) ? my : 0.0;
    }

    public void dismissOutlinerContextMenu() {
        this.outlinerContextMenuNodeId = null;
    }

    private List<Node> resolveContextMenuTargets() {
        if (!isOutlinerContextMenuOpen()) return List.of();
        if (isNodeSelected(outlinerContextMenuNodeId) && !selectedNodeIds.isEmpty()) {
            List<Node> eff = effectiveSelectedTopNodes();
            if (!eff.isEmpty()) return eff;
        }
        Node n = findNode(outlinerContextMenuNodeId);
        return n != null ? List.of(n) : List.of();
    }

    /** Returns {@code true} if at least one context-menu target node is nested inside a group (not already at root). */
    public boolean canMoveContextTargetToRoot() {
        for (Node n : resolveContextMenuTargets()) {
            if (findParentId(n.id()) != null) {
                return true;
            }
        }
        return false;
    }

    /** Moves all nested context-menu target nodes (single or multi-selected) to top-level root preserving world transforms. */
    public boolean moveContextTargetToRoot() {
        List<Node> nested = new ArrayList<>();
        for (Node n : resolveContextMenuTargets()) {
            if (findParentId(n.id()) != null) {
                nested.add(n);
            }
        }
        if (nested.isEmpty()) {
            dismissOutlinerContextMenu();
            return false;
        }
        int count = nested.size();
        boolean moved = (count == 1)
                ? moveNodeToParent(nested.get(0).id(), null, draft.roots().size())
                : moveNodesToParentBatch(nested, null, draft.roots().size());
        dismissOutlinerContextMenu();
        if (moved) {
            revealInOutliner(nested.get(nested.size() - 1).id(), null);
            showToast(count == 1 ? "已移动到根目录组" : "已将 " + count + " 项移动到根目录组");
        }
        return moved;
    }
    public ToolMode toolMode() { return toolMode; }
    /** Effective 3D gizmo style: forces {@link ToolMode#MOVE} while positioning a folding door hinge or coupler handle. */
    public ToolMode activeGizmoToolMode() {
        if (isEditingDoorHinge() || isEditingCouplerHandle()) return ToolMode.MOVE;
        if (selectedCollisionBoxId != null && toolMode == ToolMode.ROTATE) return ToolMode.MOVE;
        if (selectedKeyframeIndex >= 0 && toolMode == ToolMode.SCALE) return ToolMode.MOVE;
        return toolMode;
    }

    public void setToolMode(ToolMode mode) {
        ToolMode next = mode != null ? mode : ToolMode.MOVE;
        if (toolMode != next) finishGizmo();
        this.toolMode = next;
    }
    public TransformSpace transformSpace() { return transformSpace; }
    public void setTransformSpace(TransformSpace space) { this.transformSpace = space != null ? space : TransformSpace.LOCAL; }
    public void toggleTransformSpace() { this.transformSpace = this.transformSpace.toggle(); }
    public boolean showGrid() { return showGrid; }
    public void setShowGrid(boolean showGrid) { this.showGrid = showGrid; }
    public void toggleShowGrid() { this.showGrid = !this.showGrid; }
    public boolean isOrthoLikeFov() { return orthoLikeFov; }
    public void setOrthoLikeFov(boolean orthoLikeFov) { this.orthoLikeFov = orthoLikeFov; }
    public void toggleOrthoLikeFov() { this.orthoLikeFov = !this.orthoLikeFov; }
    public double cameraFov() { return orthoLikeFov ? ORTHO_LIKE_FOV_DEG : PERSPECTIVE_FOV_DEG; }
    public double effectiveCamDistance() { return orthoLikeFov ? camDistance * ORTHO_DISTANCE_MULTIPLIER : camDistance; }

    public String selectedNodeId() { return selectedNodeId; }
    public String selectionAnchorNodeId() { return selectionAnchorNodeId; }

    /** Ordered set of all currently selected node IDs (always synced with {@link #selectedNodeId()}). */
    public Set<String> selectedNodeIds() {
        if (selectedNodeIds.isEmpty()) return Set.of();
        LinkedHashSet<String> valid = new LinkedHashSet<>(selectedNodeIds.size());
        for (String id : selectedNodeIds) {
            if (findNode(id) != null) valid.add(id);
        }
        return valid.isEmpty() ? Set.of() : Collections.unmodifiableSet(valid);
    }

    public boolean isNodeSelected(String nodeId) {
        return nodeId != null
                && selectedCollisionBoxId == null
                && !isEditingDoorHinge()
                && !isEditingCouplerHandle()
                && selectedNodeIds.contains(nodeId);
    }

    public boolean isOutlinerRowSelected(OutlinerRow row) {
        if (row.isDoorHinge()) return row.ownerRootId().equals(selectedDoorHingeRootId());
        if (row.isCouplerPivot()) return isEditingCouplerPivot()
                && row.ownerRootId().equals(selectedCouplerHandleRootId());
        if (row.isCouplerContact()) return isEditingCouplerContact()
                && row.ownerRootId().equals(selectedCouplerHandleRootId());
        if (row.isCollisionBox()) return row.id().equals(selectedCollisionBoxId)
                && row.ownerRootId().equals(selectedCollisionOwnerRootId);
        return isNodeSelected(row.id());
    }

    public int selectedNodeCount() {
        if (selectedCollisionBoxId != null || isEditingDoorHinge() || isEditingCouplerHandle()) return 0;
        int count = 0;
        for (String id : selectedNodeIds) {
            if (findNode(id) != null) count++;
        }
        return count;
    }

    /**
     * Returns all selected nodes whose ancestor is NOT also selected, preventing double-transforms,
     * double-deletes, or double-duplicates when both a parent group and its child are selected.
     */
    public List<Node> effectiveSelectedTopNodes() {
        return effectiveSelectedTopNodesIn(draft);
    }

    private List<Node> effectiveSelectedTopNodesIn(SceneConfig scene) {
        if (scene == null || selectedNodeIds.isEmpty()) return List.of();
        if (scene == draft && selectedNodeIds.size() == 1) {
            Node single = findNode(selectedNodeIds.iterator().next());
            return single == null ? List.of() : List.of(single);
        }
        return WorkbenchTree.selectedRoots(scene.roots(), selectedNodeIds);
    }

    private void setSingleNodeSelection(String nodeId) {
        selectedNodeIds.clear();
        if (nodeId != null) {
            selectedNodeIds.add(nodeId);
        }
        selectedNodeId = nodeId;
        selectionAnchorNodeId = nodeId;
    }

    private void pruneMissingSelections() {
        selectedNodeIds.removeIf(id -> findNode(id) == null);
        if (selectedNodeId != null && findNode(selectedNodeId) == null) {
            selectedNodeId = lastOf(selectedNodeIds);
        }
        if (selectedNodeId != null && !selectedNodeIds.contains(selectedNodeId)) {
            selectedNodeIds.add(selectedNodeId);
        }
        if (selectionAnchorNodeId != null && findNode(selectionAnchorNodeId) == null) {
            selectionAnchorNodeId = selectedNodeId;
        }
    }

    private static String lastOf(LinkedHashSet<String> set) {
        String last = null;
        for (String s : set) last = s;
        return last;
    }
    public String selectedCollisionBoxId() { return selectedCollisionBoxId; }
    public String selectedCollisionOwnerRootId() { return selectedCollisionOwnerRootId; }
    public String selectedCollisionOwnerNodeId() { return selectedCollisionOwnerRootId; }
    /** Returns the folding-door root ID whose hinge axis is currently being edited, or {@code null}. */
    public String selectedDoorHingeRootId() { return isEditingDoorHinge() ? selectedDoorHingeRootId : null; }
    /** Returns {@code true} when currently editing a {@link DoorMotionType#FOLDING} door root's hinge axis. */
    public boolean isEditingDoorHinge() {
        if (selectedDoorHingeRootId == null) return false;
        Node top = findTopRoot(selectedDoorHingeRootId);
        return top != null && top.nodeType() == NodeType.DOOR
                && top.doorPreset().motionType() == DoorMotionType.FOLDING;
    }
    /** Returns the {@link NodeType#COUPLER} root ID whose handle is currently being edited, or {@code null}. */
    public String selectedCouplerHandleRootId() { return isEditingCouplerHandle() ? selectedCouplerHandleRootId : null; }
    /** Returns which coupler handle ({@link CouplerHandleKind#PIVOT} / {@link CouplerHandleKind#CONTACT}) is active. */
    public CouplerHandleKind selectedCouplerHandleKind() {
        if (selectedCouplerHandleRootId == null || selectedCouplerHandleKind == CouplerHandleKind.NONE) {
            return CouplerHandleKind.NONE;
        }
        Node top = findTopRoot(selectedCouplerHandleRootId);
        return (top != null && top.nodeType() == NodeType.COUPLER)
                ? selectedCouplerHandleKind
                : CouplerHandleKind.NONE;
    }
    public boolean isEditingCouplerHandle() { return selectedCouplerHandleKind() != CouplerHandleKind.NONE; }
    public boolean isEditingCouplerPivot() { return selectedCouplerHandleKind() == CouplerHandleKind.PIVOT; }
    public boolean isEditingCouplerContact() { return selectedCouplerHandleKind() == CouplerHandleKind.CONTACT; }
    /** Returns {@code true} if the selected collision box belongs to a {@link NodeType#DOOR} root subtree. */
    public boolean isSelectedBoxDoorInteract() {
        if (selectedCollisionBoxId == null || selectedCollisionOwnerRootId == null) return false;
        Node owner = findTopRoot(selectedCollisionOwnerRootId);
        return owner != null && owner.nodeType() == NodeType.DOOR;
    }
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

    public void setGlassOpacitySliderBounds(int x, int w) {
        this.glassOpacitySliderX = x;
        this.glassOpacitySliderW = Math.max(16, w);
    }
    public void updateGlassOpacitySliderFromMouse(double mx) {
        if (glassOpacitySliderW <= 0 || !Double.isFinite(mx) || selectedNodeId == null) return;
        float t = clamp01((float) ((mx - glassOpacitySliderX) / glassOpacitySliderW));
        float opacity = Node.MIN_GLASS_OPACITY + t * (Node.MAX_GLASS_OPACITY - Node.MIN_GLASS_OPACITY);
        setNodeGlassOpacity(selectedNodeId, snapValue(opacity, 0.01f), false);
    }
    public void beginGlassOpacitySliderDrag(double mx, double my) {
        if (selectedNodeId == null) return;
        beginPointerAt(mx, my);
        this.dragStart = checkpoint(draft);
        this.dragKind = DragKind.GLASS_OPACITY_SLIDER;
        updateGlassOpacitySliderFromMouse(mx);
    }

    public void setLampIntensitySliderBounds(int x, int w) {
        this.lampIntensitySliderX = x;
        this.lampIntensitySliderW = Math.max(16, w);
    }
    public void updateLampIntensitySliderFromMouse(double mx) {
        if (lampIntensitySliderW <= 0 || !Double.isFinite(mx) || selectedNodeId == null) return;
        float t = clamp01((float) ((mx - lampIntensitySliderX) / lampIntensitySliderW));
        float intensity = LampSpec.MIN_INTENSITY + t * (LampSpec.MAX_INTENSITY - LampSpec.MIN_INTENSITY);
        setNodeLampIntensity(selectedNodeId, snapValue(intensity, 0.05f), false);
    }
    public void beginLampIntensitySliderDrag(double mx, double my) {
        if (selectedNodeId == null) return;
        beginPointerAt(mx, my);
        this.dragStart = checkpoint(draft);
        this.dragKind = DragKind.LAMP_INTENSITY_SLIDER;
        updateLampIntensitySliderFromMouse(mx);
    }

    public static float linearSnapStep(boolean ctrlDown, boolean shiftDown) {
        if (shiftDown) return SNAP_SHIFT;
        if (ctrlDown) return SNAP_CTRL;
        return SNAP_DEFAULT;
    }

    public static float rotationSnapStep(boolean ctrlDown, boolean shiftDown) {
        if (shiftDown) return ROT_SNAP_SHIFT_DEG;
        if (ctrlDown) return ROT_SNAP_CTRL_DEG;
        return ROT_SNAP_DEFAULT_DEG;
    }

    public static float snapValue(float value, float step) {
        if (!Float.isFinite(value) || !Float.isFinite(step) || step <= 0f) return value;
        float snapped = Math.round(value / step) * step;
        return Math.abs(snapped) < 1e-6f ? 0f : snapped;
    }

    /** Returns all selected node IDs (and descendants of selected groups) for unselected-opacity dimming. */
    public Set<String> selectedNodeSubtreeIds() {
        if (selectedCollisionBoxId != null) {
            Node target = findNode(selectedCollisionOwnerRootId);
            if (target == null) return Set.of();
            Set<String> out = new HashSet<>();
            collectSubtreeIds(target, out);
            return out;
        }
        Set<String> out = new HashSet<>();
        if (!selectedNodeIds.isEmpty()) {
            for (String id : selectedNodeIds) {
                Node target = findNode(id);
                if (target != null) collectSubtreeIds(target, out);
            }
        } else if (selectedNodeId != null) {
            Node target = findNode(selectedNodeId);
            if (target != null) collectSubtreeIds(target, out);
        }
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
    public int activeGizmoAxis() { return gizmoDrag != null ? gizmoDrag.axis : ModelWorkbenchGizmoEngine.AXIS_NONE; }
    public boolean isDraggedEnough() { return draggedEnough; }

    public int activeFieldId() { return activeFieldId; }
    public String fieldText() { return fieldText; }
    public int scrubFieldId() { return scrubFieldId; }

    public boolean isRenaming() { return renamingId != null; }
    public String renamingId() { return renamingId; }
    public boolean isRenamingBox() { return renamingIsBox; }
    public String renameText() { return renameText; }

    public int outlinerScroll() { return outlinerScroll; }
    public void setOutlinerScroll(int scroll) {
        outlinerScroll = outlinerPage().clamp(scroll);
    }

    public void scrollOutliner(double scrollY) {
        if (Double.isFinite(scrollY)) setOutlinerScroll(outlinerScroll - (int) Math.signum(scrollY) * 2);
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
        if (outlinerTopY == topY && outlinerBottomY == bottomY) return;
        outlinerTopY = topY;
        outlinerBottomY = bottomY;
        clampOutlinerScroll();
        refreshOutlinerDropTarget();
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

    private record OutlinerPage(int rows, int visible) {
        int limit() {
            return Math.max(0, rows - visible);
        }

        int clamp(int scroll) {
            return Math.max(0, Math.min(limit(), scroll));
        }

        int thumbHeight(int height) {
            return Math.min(height, Math.max(16, (int) ((long) height * visible / rows)));
        }
    }

    private OutlinerPage outlinerPage() {
        return new OutlinerPage(outlinerRows().size(), Math.max(1, (outlinerBottomY - outlinerTopY) / ROW_H));
    }

    public int clampOutlinerScroll() {
        var page = outlinerPage();
        outlinerScroll = page.clamp(outlinerScroll);
        return page.limit();
    }

    /**
     * Computes Outliner scrollbar thumb geometry {@code {thumbY, thumbH, maxScroll}} matching
     * {@code AquaTheme.drawVerticalScrollbar}, or {@code null} when no scrolling is needed.
     */
    public int[] computeOutlinerScrollbarThumb(int trackTopY, int trackH) {
        var page = outlinerPage();
        if (page.limit() == 0 || trackH <= 0) return null;
        int thumb = page.thumbHeight(trackH);
        int offset = (int) Math.round((double) (trackH - thumb) * page.clamp(outlinerScroll) / page.limit());
        return new int[]{trackTopY + offset, thumb, page.limit()};
    }

    /** Starts dragging the Outliner vertical scrollbar; preserves grab offset on thumb and jumps on track click. */
    public boolean beginOutlinerScrollbarDrag(double my, int trackTopY, int trackH) {
        if (!Double.isFinite(my) || trackH <= 0) return false;
        int[] thumb = computeOutlinerScrollbarThumb(trackTopY, trackH);
        if (thumb == null) return false;
        int thumbY = thumb[0];
        int thumbH = thumb[1];
        this.outlinerScrollbarTrackTopY = trackTopY;
        this.outlinerScrollbarTrackH = trackH;
        if (my >= thumbY && my <= thumbY + thumbH) {
            this.outlinerScrollbarGrabOffset = my - thumbY;
        } else {
            this.outlinerScrollbarGrabOffset = thumbH * 0.5;
            updateOutlinerScrollbarFromMouse(my);
        }
        this.dragKind = DragKind.OUTLINER_SCROLLBAR;
        return true;
    }

    public void updateOutlinerScrollbarFromMouse(double my) {
        if (!Double.isFinite(my) || outlinerScrollbarTrackH <= 0) return;
        var page = outlinerPage();
        if (page.limit() == 0) {
            outlinerScroll = 0;
            return;
        }
        int travel = outlinerScrollbarTrackH - page.thumbHeight(outlinerScrollbarTrackH);
        if (travel <= 0) return;
        double top = my - outlinerScrollbarGrabOffset - outlinerScrollbarTrackTopY;
        double fraction = Math.max(0, Math.min(1, top / travel));
        outlinerScroll = (int) Math.round(fraction * page.limit());
    }

    /**
     * Expands all collapsed ancestor groups of {@code rowId} / {@code ownerNodeId} and scrolls the Outliner
     * so the target row is visible (centered when previously off-screen).
     */
    public boolean revealInOutliner(String rowId, String ownerNodeId) {
        if (rowId == null && ownerNodeId == null) return false;
        if (ownerNodeId != null) {
            uncollapseGroup(ownerNodeId);
            String cur = findParentId(ownerNodeId);
            int guard = 0;
            while (cur != null && guard++ <= Node.MAX_DEPTH + 1) {
                uncollapseGroup(cur);
                cur = findParentId(cur);
            }
        }
        if (rowId != null) {
            String cur = findParentId(rowId);
            int guard = 0;
            while (cur != null && guard++ <= Node.MAX_DEPTH + 1) {
                uncollapseGroup(cur);
                cur = findParentId(cur);
            }
        }
        List<OutlinerRow> rows = outlinerRows();
        int idx = -1;
        if (rowId != null) {
            for (int i = 0; i < rows.size(); i++) {
                if (rowId.equals(rows.get(i).id())) {
                    idx = i;
                    break;
                }
            }
        }
        if (idx < 0 && ownerNodeId != null) {
            for (int i = 0; i < rows.size(); i++) {
                if (ownerNodeId.equals(rows.get(i).id())) {
                    idx = i;
                    break;
                }
            }
        }
        if (idx < 0) return false;
        var page = outlinerPage();
        boolean outside = idx < outlinerScroll || idx >= outlinerScroll + page.visible();
        outlinerScroll = page.clamp(outside ? idx - page.visible() / 2 : outlinerScroll);
        return true;
    }

    // ==================== Camera & Orientation Ball ====================

    private record CameraBasis(double fx, double fy, double fz, double rx, double rz, double ux, double uy, double uz) {}
    private record OrientationBall(float yaw, float pitch, int x, int y, int radius, List<OrientationBallAxis> axes) {}
    private OrientationBall cachedBall;

    private CameraBasis cameraBasis() {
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
        return new CameraBasis(fx, fy, fz, rx, rz, ux, uy, uz);
    }

    public CameraState computeCameraState() {
        double effDist = effectiveCamDistance();
        CameraBasis basis = cameraBasis();
        double shiftFrac = screenWidth > 0 ? ((double) sidebarW / screenWidth) * 0.95 : 0.30;
        double aspect = screenHeight > 0 ? (double) screenWidth / screenHeight : 1.777;
        double fov = cameraFov();
        double halfViewW = effDist * Math.tan(Math.toRadians(fov * 0.5)) * aspect;
        double rightShift = halfViewW * shiftFrac;
        double cx = focusX - basis.fx() * effDist + basis.rx() * rightShift;
        double cy = focusY - basis.fy() * effDist;
        double cz = focusZ - basis.fz() * effDist + basis.rz() * rightShift;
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
        CameraBasis basis = cameraBasis();
        double scale = camDistance * PAN_SCALE_PER_DIST;
        double nextX = focusX - (basis.rx() * moveX - basis.ux() * moveY) * scale;
        double nextY = focusY - (-basis.uy() * moveY) * scale;
        double nextZ = focusZ - (basis.rz() * moveX - basis.uz() * moveY) * scale;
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
        if (cachedBall != null && cachedBall.yaw() == camYawDeg && cachedBall.pitch() == camPitchDeg
                && cachedBall.x() == ballCx && cachedBall.y() == ballCy && cachedBall.radius() == ballRadius) {
            return cachedBall.axes();
        }
        CameraBasis basis = cameraBasis();
        float[][] snapAngles = {
                {90f, 0f}, {270f, 0f},
                {camYawDeg, 89f}, {camYawDeg, -89f},
                {180f, 0f}, {0f, 0f}
        };
        int arm = ballRadius - ORIENTATION_BALL_ARM_INSET;
        List<OrientationBallAxis> items = new ArrayList<>(6);
        for (int i = 0; i < 6; i++) {
            double vx = BALL_DIRS[i][0], vy = BALL_DIRS[i][1], vz = BALL_DIRS[i][2];
            float sx = (float) (ballCx + (vx * basis.rx() + vz * basis.rz()) * arm);
            float sy = (float) (ballCy - (vx * basis.ux() + vy * basis.uy() + vz * basis.uz()) * arm);
            float depth = (float) (vx * basis.fx() + vy * basis.fy() + vz * basis.fz());
            items.add(new OrientationBallAxis(
                    BALL_LABELS[i], BALL_COLORS[i], (i % 2 == 0),
                    sx, sy, depth, snapAngles[i][0], snapAngles[i][1]));
        }
        items.sort((a, b) -> Float.compare(b.depth(), a.depth()));
        cachedBall = new OrientationBall(camYawDeg, camPitchDeg, ballCx, ballCy, ballRadius, List.copyOf(items));
        return cachedBall.axes();
    }

    /** Prefer the closest disc centre. At equal distance the last-painted disc is on top. */
    public OrientationBallAxis orientationBallAxisAt(double mx, double my) {
        double best = ORIENTATION_BALL_AXIS_HIT_RADIUS;
        OrientationBallAxis hit = null;
        for (var axis : computeOrientationBallAxes()) {
            double distance = Math.hypot(mx - axis.sx(), my - axis.sy());
            if (distance <= best) {
                hit = axis;
                best = distance;
            }
        }
        return hit;
    }

    /** Snaps camera to an orthogonal axis if mouse {@code (mx, my)} hits one of the 6 orientation ball discs. */
    public boolean tryClickOrientationBallAxis(double mx, double my) {
        OrientationBallAxis hit = orientationBallAxisAt(mx, my);
        if (hit == null) return false;
        camYawDeg = hit.snapYawDeg();
        camPitchDeg = hit.snapPitchDeg();
        return true;
    }

    public void focusOnSelected(Function<String, WorkbenchMeshData> meshLookup) {
        float[] b = selectedLocalBounds(meshLookup);
        Vec center = b == null ? anchorCenter() : anchorCenter().add(WorkbenchBounds.center(b));
        focusX = center.x();
        focusY = center.y();
        focusZ = center.z();
        if (b != null) {
            double dx = b[3] - b[0], dy = b[4] - b[1], dz = b[5] - b[2];
            double diag = Math.sqrt(dx * dx + dy * dy + dz * dz);
            camDistance = Math.max(MIN_FOCUS_DISTANCE, Math.min(MAX_FOCUS_DISTANCE, diag * 1.25));
        } else {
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
        finishGizmo();
        this.doorPreviewPlaying = !this.doorPreviewPlaying;
        this.selectedKeyframeIndex = -1;
        this.lastFrameNanos = nanoClock.getAsLong();
    }

    public void setDoorPreviewPlaying(boolean playing) {
        finishGizmo();
        this.doorPreviewPlaying = playing;
        if (playing) {
            this.selectedKeyframeIndex = -1;
            this.lastFrameNanos = nanoClock.getAsLong();
        }
    }

    public void setDoorPreviewProgress(float progress) {
        finishGizmo();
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
        if (isEditingDrag()) finishEditingDrag();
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
        beginGizmoDrag(mx, my, axis, null);
    }

    public void beginGizmoDrag(double mx, double my, int axis, Function<String, WorkbenchMeshData> meshLookup) {
        if (!Double.isFinite(mx) || !Double.isFinite(my)
                || axis < ModelWorkbenchGizmoEngine.AXIS_X || axis > ModelWorkbenchGizmoEngine.AXIS_Z) return;
        beginPointerAt(mx, my);
        ToolMode mode = activeGizmoToolMode();
        WorkbenchField handle = gizmoHandle(mode, axis);
        gizmoDrag = new WorkbenchGizmoDrag(mode, axis, activeGizmoBasis(), activeGizmoLocalOrigin(meshLookup), handle);
        dragStart = checkpoint(draft);
        dragKind = DragKind.GIZMO;
    }

    /** Resolve the same coordinate as the sidebar, once against the gesture's starting scene. */
    private WorkbenchField gizmoHandle(ToolMode mode, int axis) {
        if (selectedCollisionBoxId == null && !isEditingDoorHinge()
                && !isEditingCouplerHandle() && selectedKeyframeIndex < 0) return null;
        int first = switch (mode) {
            case MOVE -> FIELD_POS_X;
            case ROTATE -> FIELD_ROT_X;
            case SCALE -> FIELD_SCALE_X;
        };
        int field = first + axis - ModelWorkbenchGizmoEngine.AXIS_X;
        if (selectedCollisionBoxId != null && mode == ToolMode.MOVE) return boxField(field, true);
        return numericField(field);
    }

    public void beginDoorSliderDrag(double mx, double my) {
        beginPointerAt(mx, my);
        this.doorPreviewPlaying = false;
        this.selectedKeyframeIndex = -1;
        this.dragKind = DragKind.DOOR_SLIDER;
        updateDoorSliderFromMouse(mx);
    }

    private boolean isEditingDrag() {
        return switch (dragKind) {
            case GIZMO, SCRUB_FIELD, GLASS_OPACITY_SLIDER, LAMP_INTENSITY_SLIDER -> true;
            default -> false;
        };
    }

    private void finishEditingDrag() {
        if (dragStart != null && !dragStart.scene().equals(draft)) remember(dragStart);
        dragStart = null;
        scrubFieldId = -1;
        gizmoDrag = null;
        dragKind = DragKind.NONE;
    }

    private void finishGizmo() {
        if (gizmoDrag != null) finishEditingDrag();
    }

    public void beginScrubField(int fieldId, float currentVal) {
        if (isEditingDrag()) finishEditingDrag();
        this.scrubFieldId = fieldId;
        this.scrubStartVal = Float.isFinite(currentVal) ? currentVal : 0.0f;
        this.dragStart = checkpoint(draft);
        this.dragKind = DragKind.SCRUB_FIELD;
    }

    public void beginSidebarResizeDrag(double mx, double my) {
        beginPointerAt(mx, my);
        this.dragKind = DragKind.SIDEBAR_RESIZE;
    }

    /** Keep the selection intact for a possible drag. A click removes the row on release. */
    public void pressOutlinerRow(OutlinerRow row, double mx, double my, boolean ctrl, boolean shift) {
        if (row == null || !Double.isFinite(mx) || !Double.isFinite(my)) return;
        if (ctrl || shift || row.isVirtualHandle()) {
            clickOutlinerRow(row, ctrl, shift);
            return;
        }
        boolean defer = isOutlinerRowSelected(row);
        if (!defer && clickOutlinerRow(row)) return;
        beginOutlinerDrag(row, mx, my);
        pendingRowClick = defer;
    }

    private void clearOutlinerDrag() {
        draggedOutlinerRow = null;
        outlinerDragActive = false;
        outlinerDropTarget = null;
        pendingRowClick = false;
    }

    public void beginOutlinerDrag(OutlinerRow row, double mx, double my) {
        if (row == null || row.isVirtualHandle() || !Double.isFinite(mx) || !Double.isFinite(my)) return;
        beginPointerAt(mx, my);
        pendingRowClick = false;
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
        return handleMouseDragged(mx, my, false, shiftDown, gizmoEngine, null, vpX, vpY, vpW, vpH, worldCoords);
    }

    public boolean handleMouseDragged(double mx, double my, boolean ctrlDown, boolean shiftDown,
                                      ModelWorkbenchGizmoEngine gizmoEngine,
                                      int vpX, int vpY, int vpW, int vpH, boolean worldCoords) {
        return handleMouseDragged(mx, my, ctrlDown, shiftDown, gizmoEngine, null, vpX, vpY, vpW, vpH, worldCoords);
    }

    public boolean handleMouseDragged(double mx, double my, boolean ctrlDown, boolean shiftDown,
                                      ModelWorkbenchGizmoEngine gizmoEngine,
                                      Function<String, WorkbenchMeshData> meshLookup,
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
                applyGizmoDrag(mx, my, moveX, moveY, ctrlDown, shiftDown, gizmoEngine, meshLookup, vpX, vpY, vpW, vpH, worldCoords);
                yield true;
            }
            case SCRUB_FIELD -> {
                if (draggedEnough && scrubFieldId >= 0) {
                    boolean isIntField = scrubFieldId == FIELD_DOOR_DURATION
                            || (scrubFieldId >= FIELD_ANCHOR_X && scrubFieldId <= FIELD_ANCHOR_Z);
                    float nextVal;
                    if (isIntField) {
                        nextVal = Math.round(scrubStartVal + (float) (mx - dragStartX) * 0.12f);
                    } else if (scrubFieldId >= FIELD_ROT_X && scrubFieldId <= FIELD_ROT_Z) {
                        float step = rotationSnapStep(ctrlDown, shiftDown);
                        float rate = shiftDown ? 0.25f : (ctrlDown ? 0.5f : 1.0f);
                        nextVal = scrubStartVal + snapValue((float) (mx - dragStartX) * rate, step);
                    } else if (scrubFieldId == FIELD_KEYFRAME_TIME || scrubFieldId == FIELD_GLASS_OPACITY) {
                        float step = shiftDown ? 0.01f : 0.05f;
                        float rate = shiftDown ? 0.002f : 0.005f;
                        nextVal = scrubStartVal + snapValue((float) (mx - dragStartX) * rate, step);
                    } else if (scrubFieldId == FIELD_LAMP_INTENSITY) {
                        float step = shiftDown ? 0.01f : 0.05f;
                        float rate = shiftDown ? 0.004f : 0.008f;
                        nextVal = scrubStartVal + snapValue((float) (mx - dragStartX) * rate, step);
                    } else {
                        float step = linearSnapStep(ctrlDown, shiftDown);
                        float rate = shiftDown ? 0.003f : (ctrlDown ? 0.010f : 0.015f);
                        nextVal = scrubStartVal + snapValue((float) (mx - dragStartX) * rate, step);
                    }
                    applyFieldValue(scrubFieldId, nextVal, false);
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
            case GLASS_OPACITY_SLIDER -> {
                updateGlassOpacitySliderFromMouse(mx);
                yield true;
            }
            case LAMP_INTENSITY_SLIDER -> {
                updateLampIntensitySliderFromMouse(mx);
                yield true;
            }
            case OUTLINER_SCROLLBAR -> {
                updateOutlinerScrollbarFromMouse(my);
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
                    lastClickedRow = null;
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
        handleMouseReleased(mx, my, button, false, false, gizmoEngine, meshLookup, vpX, vpY, vpW, vpH, worldCoords);
    }

    public void handleMouseReleased(double mx, double my, int button,
                                    boolean ctrlDown, boolean shiftDown,
                                    ModelWorkbenchGizmoEngine gizmoEngine,
                                    Function<String, WorkbenchMeshData> meshLookup,
                                    int vpX, int vpY, int vpW, int vpH, boolean worldCoords) {
        if (isEditingDrag()) {
            if (dragKind == DragKind.SCRUB_FIELD && !draggedEnough && scrubFieldId >= 0) {
                activeFieldId = scrubFieldId;
                initialFieldText = fieldText = formatNum(scrubStartVal);
            }
            finishEditingDrag();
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
            if (button != 0) return;
            if (outlinerDragActive) {
                // The last motion event can precede a wheel tick, layout change or the final pointer position.
                commitOutlinerDrop(draggedOutlinerRow, computeOutlinerDropTarget(mx, my));
            } else if (pendingRowClick) {
                clickOutlinerRow(draggedOutlinerRow);
            }
            clearOutlinerDrag();
        } else if (dragKind == DragKind.ORBIT && !draggedEnough && button == 0 && mx < sidebarX && gizmoEngine != null) {
            double[][] ray = worldCoords
                    ? gizmoEngine.screenRay(mx, my, vpW, vpH)
                    : gizmoEngine.viewportRay(mx, my, vpX, vpY, vpW, vpH);
            if (ray != null) {
                pickObjectByRay(ray[0], ray[1], worldCoords, ctrlDown, shiftDown, meshLookup);
            }
        }
        dragKind = DragKind.NONE;
    }

    public void applyGizmoDrag(double dx, double dy, boolean shiftDown,
                               ModelWorkbenchGizmoEngine gizmoEngine,
                               int vpX, int vpY, int vpW, int vpH, boolean worldCoords) {
        applyGizmoDrag(lastMouseX, lastMouseY, dx, dy, false, shiftDown, gizmoEngine, null, vpX, vpY, vpW, vpH, worldCoords);
    }

    public void applyGizmoDrag(double mx, double my, double dx, double dy,
                               boolean ctrlDown, boolean shiftDown,
                               ModelWorkbenchGizmoEngine gizmoEngine,
                               Function<String, WorkbenchMeshData> meshLookup,
                               int vpX, int vpY, int vpW, int vpH, boolean worldCoords) {
        if (gizmoEngine == null || gizmoDrag == null) return;
        Vec local = gizmoDrag.origin != null ? gizmoDrag.origin : activeGizmoLocalOrigin(meshLookup);
        if (local == null) return;
        Vec origin = worldCoords
                ? new Vec(anchorPos.x() + 0.5 + local.x(), anchorPos.y() + local.y(), anchorPos.z() + 0.5 + local.z())
                : local;
        Vec axisDir = gizmoDrag.direction;
        if (gizmoDrag.mode == ToolMode.ROTATE) {
            float rawDeg = worldCoords
                    ? gizmoEngine.dragAngleAroundAxis(mx, my, dx, dy, vpW, vpH, origin, axisDir)
                    : gizmoEngine.dragAngleAroundAxisInViewport(mx, my, dx, dy, vpX, vpY, vpW, vpH, origin, axisDir);
            applyGizmoDragDelta(0.0f, rawDeg, ctrlDown, shiftDown);
        } else {
            float delta = worldCoords
                    ? gizmoEngine.dragDeltaAlongAxis(dx, dy, vpW, vpH, origin, axisDir)
                    : gizmoEngine.dragDeltaAlongAxisInViewport(dx, dy, vpX, vpY, vpW, vpH, origin, axisDir);
            applyGizmoDragDelta(delta, 0.0f, ctrlDown, shiftDown);
        }
    }

    /** Direct pure-Java gizmo drag step given precomputed axis {@code delta} and horizontal screen {@code dx}. */
    public void applyGizmoDragDelta(float rawAxisDelta, double dx, boolean shiftDown) {
        applyGizmoDragDelta(rawAxisDelta, (float) (dx * 0.75), false, shiftDown);
    }

    /** Direct pure-Java cumulative snapped gizmo drag step from {@link #dragStart}. */
    public void applyGizmoDragDelta(float rawAxisDelta, float rawAngleDegDelta, boolean ctrlDown, boolean shiftDown) {
        if (gizmoDrag == null || !gizmoDrag.advance(rawAxisDelta, rawAngleDegDelta, ctrlDown, shiftDown)) return;
        SceneConfig start = dragStart.scene();
        if (gizmoDrag.atStart()) {
            if (start != draft) setDraft(start);
        } else if (gizmoDrag.handle != null) {
            gizmoDrag.editHandle();
        } else if (!selectedNodeIds.isEmpty()) {
            var roots = dragSelection(start.roots(), null);
            if (roots != start.roots()) setDraft(start.withRoots(roots));
        }
    }

    /** Visit each branch once. Moving a selected group also moves its selected children. */
    private List<Node> dragSelection(List<Node> nodes, Mat4 parent) {
        return WorkbenchTree.mapSiblings(nodes, node -> {
            if (selectedNodeIds.contains(node.id())) {
                if (node.locked()) return node;
                return gizmoDrag.transform(node, parent != null ? parent : rootBaseLocalMatrix(node));
            }
            if (node.children().isEmpty()) return node;
            Mat4 base = parent != null ? parent : rootBaseLocalMatrix(node);
            var children = dragSelection(node.children(), base.mul(node.localMatrix()));
            return children == node.children() ? node : node.withChildren(children);
        });
    }

    // ==================== Floating Toolbar & Outliner 7 Actions ====================

    public void executeFloatingTool(FloatingToolAction action) {
        if (action == null) return;
        switch (action) {
            case MOVE -> setToolMode(ToolMode.MOVE);
            case ROTATE -> setToolMode(ToolMode.ROTATE);
            case SCALE -> setToolMode(ToolMode.SCALE);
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
        return insertNode(Node.createGroup("新建组_" + (draft.roots().size() + 1)), nestWhenGroupSelected);
    }

    public Node addCube() {
        return insertNode(Node.createCube("立方体"), true);
    }

    private Node selectedGroup() {
        Node selected = selectedCollisionBoxId == null ? findNode(selectedNodeId) : null;
        return selected != null && selected.group() ? selected : null;
    }

    private boolean hasRoom(Node parent, int extra, boolean warn) {
        boolean full = parent == null ? draft.roots().size() + extra > SceneConfig.MAX_ROOTS
                : parent.children().size() + extra > Node.MAX_CHILDREN;
        if (full && warn) showToast(parent == null ? "顶层部件已满，请移入组后重试" : "该组没有足够的空位");
        return !full;
    }

    private boolean fitsAtDepth(Node node, int depth, boolean warn) {
        if (depth + node.subtreeDepth() <= Node.MAX_DEPTH) return true;
        if (warn) showToast("层级过深，请选择更上层的目录");
        return false;
    }

    private boolean canInsert(Node node, Node parent) {
        return node != null && hasRoom(parent, 1, true)
                && fitsAtDepth(node, parent == null ? 0 : nodeDepth(parent.id()) + 1, true);
    }

    private Node insertNode(Node node, boolean nest) {
        Node parent = nest ? selectedGroup() : null;
        if (!canInsert(node, parent)) return null;
        pushUndoSnapshot(draft);
        var siblings = new ArrayList<>(parent == null ? draft.roots() : parent.children());
        siblings.add(node);
        if (parent == null) {
            setDraft(draft.withRoots(siblings));
        } else {
            replaceNode(parent.id(), parent.withChildren(siblings));
            uncollapseGroup(parent.id());
        }
        selectNode(node.id(), false);
        revealInOutliner(node.id(), parent == null ? null : parent.id());
        return node;
    }

    public CollisionBox addCollisionBox(boolean autoFit, Function<String, WorkbenchMeshData> meshLookup) {
        List<Node> multiTargets = (selectedCollisionBoxId == null && selectedNodeIds.size() > 1)
                ? effectiveSelectedTopNodes()
                : List.of();
        Node target = findNode(selectedCollisionBoxId != null ? selectedCollisionOwnerRootId : selectedNodeId);
        if (target == null && !multiTargets.isEmpty()) {
            target = multiTargets.get(0);
        }
        if (target == null) {
            showToast("请先选中一个组或模型");
            return null;
        }
        Node owner = collisionOwner(target, multiTargets);
        if (owner.collisionBoxes().size() >= Node.MAX_COLLISION_BOXES) {
            showToast("当前组碰撞箱数量已达上限");
            return null;
        }
        pushUndoSnapshot(draft);
        CollisionBox box;
        List<Node> fitList = multiTargets.size() > 1 ? multiTargets : List.of(target);
        float[] acc = WorkbenchBounds.empty();
        Mat4 offset = autoFit ? Mat4.translation(0.5, 0.0, 0.5) : Mat4.IDENTITY;
        for (Node fitNode : fitList) {
            Mat4 parent = bindParentLocalMatrixOfNode(fitNode.id());
            if (parent == null) parent = Mat4.IDENTITY;
            WorkbenchBounds.accumulate(fitNode, offset.mul(parent), acc, meshLookup, false);
        }
        String defaultName = "碰撞箱_" + (owner.collisionBoxes().size() + 1);
        if (!Float.isFinite(acc[0])) {
            box = CollisionBox.createDefault(defaultName);
        } else if (autoFit) {
            String boxName = (multiTargets.size() > 1 ? owner.name() : target.name()) + "_碰撞箱";
            box = new CollisionBox("", boxName, acc[0], acc[1], acc[2], acc[3], acc[4], acc[5], true);
        } else {
            Vec center = WorkbenchBounds.center(acc);
            box = CollisionBox.fromCenterSize("", defaultName, (float) center.x() + 0.5f,
                    (float) center.y(), (float) center.z() + 0.5f, 1.0f, 1.0f, 1.0f, true);
        }
        List<CollisionBox> boxes = new ArrayList<>(owner.collisionBoxes());
        boxes.add(box);
        replaceNode(owner.id(), owner.withCollisionBoxes(boxes));
        selectNode(owner.id(), false);
        selectedCollisionBoxId = box.id();
        selectedCollisionOwnerRootId = owner.id();
        revealInOutliner(box.id(), owner.id());
        showToast(autoFit ? "已按选中对象包围盒自动生成碰撞箱" : "已添加碰撞箱（可用移动/缩放轴调整）");
        return box;
    }

    private Node collisionOwner(Node target, List<Node> selected) {
        if (selected.size() > 1) {
            String parent = findParentId(selected.get(0).id());
            if (parent != null && selected.stream().allMatch(node -> parent.equals(findParentId(node.id())))) {
                Node common = findNode(parent);
                if (common != null && common.group()) return common;
            }
        }
        if (target.group()) return target;
        Node parent = findNode(findParentId(target.id()));
        return parent != null && parent.group() ? parent : target;
    }

    public boolean reparentSelectedIntoGroup() {
        if (selectedCollisionBoxId != null || isEditingDoorHinge() || isEditingCouplerHandle() || selectedNodeId == null) {
            return false;
        }
        List<Node> targets = effectiveSelectedTopNodes();
        if (targets.isEmpty()) return false;
        for (Node target : targets) {
            if (!isTopRoot(target.id())) return moveNodesToParentBatch(targets, null, draft.roots().size());
        }
        for (Node group : draft.roots()) {
            if (group.group() && !selectedNodeIds.contains(group.id())) {
                return moveNodesToParentBatch(targets, group.id(), group.children().size());
            }
        }
        showToast("请先新建一个组，再将选中对象移入组");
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
        if (outlinerBottomY <= outlinerTopY) return null;
        List<OutlinerRow> rows = outlinerRows();
        clampOutlinerScroll();
        int row = outlinerScroll + (int) Math.floor((my - outlinerTopY) / ROW_H);
        if (dragged.isCollisionBox()) {
            if (my < outlinerTopY || row < 0 || row >= rows.size()) return null;
            return collisionDrop(dragged, rows, row);
        }

        Node node = findNode(dragged.id());
        if (node == null) return null;
        List<Node> moving = selectionFor(node);
        if (my < outlinerTopY) {
            String first = rows.isEmpty() ? null : rows.get(0).id();
            return validateNodeDropTarget(moving, new OutlinerDropTarget(
                    OutlinerDropPlacement.BEFORE_ROW, null, first, 0, 0, 0, false));
        }
        if (row >= rows.size()) {
            return validateNodeDropTarget(moving, new OutlinerDropTarget(OutlinerDropPlacement.TO_ROOT_END,
                    null, null, rows.size(), draft.roots().size(), 0, false));
        }

        OutlinerRow hover = rows.get(row);
        double fraction = (my - outlinerTopY - (row - outlinerScroll) * (double) ROW_H) / ROW_H;
        if (hover.isGroup()) {
            boolean expanded = hover.hasChildren() && !isGroupCollapsed(hover.id());
            if (fraction >= 0.22 && (expanded || fraction <= 0.78)) {
                return validateNodeDropTarget(moving, intoGroup(hover.id(), row));
            }
            return validateNodeDropTarget(moving, beside(hover.id(), hover, row, fraction > 0.78));
        }
        if (hover.isCollisionBox() || hover.isVirtualHandle()) {
            Node owner = findNode(hover.ownerRootId());
            if (owner == null) return null;
            if (owner.group() && fraction < 0.65) {
                return validateNodeDropTarget(moving, intoGroup(owner.id(), ownerRow(rows, row, owner.id())));
            }
            return validateNodeDropTarget(moving, beside(owner.id(), hover, row, true));
        }

        // A leftward drop below the last child promotes the selection by one level.
        boolean after = fraction >= 0.5;
        String parent = findParentId(hover.id());
        if (after && parent != null && mx < sidebarX + 24.0 && isLastVisibleChildOfParent(rows, row, hover.depth())) {
            var promote = validateNodeDropTarget(moving, beside(parent, hover, row, true));
            if (promote != null) return promote;
        }
        return validateNodeDropTarget(moving, beside(hover.id(), hover, row, after));
    }

    private OutlinerDropTarget collisionDrop(OutlinerRow dragged, List<OutlinerRow> rows, int row) {
        OutlinerRow hover = rows.get(row);
        String owner = hover.isCollisionBox() || hover.isVirtualHandle() ? hover.ownerRootId() : hover.id();
        if (owner.equals(dragged.ownerRootId())) return null;
        Node node = findNode(owner);
        if (node == null || node.collisionBoxes().size() >= Node.MAX_COLLISION_BOXES) return null;
        return new OutlinerDropTarget(OutlinerDropPlacement.INTO_GROUP, owner, owner,
                ownerRow(rows, row, owner), -1, hover.depth(), true);
    }

    private static int ownerRow(List<OutlinerRow> rows, int row, String owner) {
        for (int i = row; i >= 0; i--) {
            var r = rows.get(i);
            if (!r.isCollisionBox() && !r.isVirtualHandle() && r.id().equals(owner)) return i;
        }
        return row;
    }

    private OutlinerDropTarget intoGroup(String id, int row) {
        Node group = findNode(id);
        return new OutlinerDropTarget(OutlinerDropPlacement.INTO_GROUP, id, id, row,
                group.children().size(), nodeDepth(id) + 1, false);
    }

    private OutlinerDropTarget beside(String sibling, OutlinerRow hover, int row, boolean after) {
        var location = path(sibling);
        return new OutlinerDropTarget(after ? OutlinerDropPlacement.AFTER_ROW : OutlinerDropPlacement.BEFORE_ROW,
                location.parentId(), hover.id(), row, location.slot() + (after ? 1 : 0), location.depth(), false);
    }

    private OutlinerDropTarget validateNodeDropTarget(List<Node> moving, OutlinerDropTarget candidate) {
        String parent = candidate.targetParentId();
        if (!canMove(moving, parent, false)) return null;
        // Only suppress a no-op if the whole batch already occupies the proposed span in the same order.
        int start = path(moving.get(0).id()).slot();
        boolean contiguous = true;
        for (int i = 0; i < moving.size(); i++) {
            var location = path(moving.get(i).id());
            if (!Objects.equals(parent, location.parentId())) return candidate;
            if (location.slot() != start + i) contiguous = false;
        }
        if (candidate.placement() == OutlinerDropPlacement.INTO_GROUP) return null;
        int insert = candidate.insertIndex();
        return contiguous && insert >= start && insert <= start + moving.size() ? null : candidate;
    }

    private boolean commitOutlinerDrop(OutlinerRow dragged, OutlinerDropTarget target) {
        if (dragged == null || target == null || target.placement() == OutlinerDropPlacement.NONE) return false;
        if (target.collisionBoxMove()) {
            return moveCollisionBoxToNode(dragged.ownerRootId(), dragged.id(), target.targetParentId());
        }
        Node node = findNode(dragged.id());
        return node != null && moveNodesToParentBatch(selectionFor(node), target.targetParentId(), target.insertIndex());
    }

    private List<Node> selectionFor(Node dragged) {
        return selectedCollisionBoxId == null && selectedNodeIds.size() > 1 && selectedNodeIds.contains(dragged.id())
                ? effectiveSelectedTopNodes() : List.of(dragged);
    }

    private boolean canMove(List<Node> targets, String parentId, boolean warn) {
        if (targets.isEmpty()) return false;
        Node parent = findNode(parentId);
        if (parentId != null && (parent == null || !parent.group())) return false;
        int depth = parent == null ? 0 : nodeDepth(parentId) + 1;
        int extra = 0;
        for (Node node : targets) {
            if (parent != null && (parentId.equals(node.id()) || isDescendantOf(parentId, node.id()))) return false;
            if (!fitsAtDepth(node, depth, warn)) return false;
            if (!Objects.equals(parentId, findParentId(node.id()))) extra++;
        }
        return hasRoom(parent, extra, warn);
    }

    /** Moves multiple selected nodes together into {@code targetParentId} in a single undo step, preserving each node's world transform. */
    private boolean moveNodesToParentBatch(List<Node> targets, String targetParentId, int rawInsertIndex) {
        if (!canMove(targets, targetParentId, true)) return false;
        var moved = new ArrayList<Node>(targets.size());
        int insertAt = rawInsertIndex;
        boolean parentChanged = false;
        for (Node node : targets) {
            String oldParent = findParentId(node.id());
            if (Objects.equals(oldParent, targetParentId)) {
                int oldIndex = siblingIndex(oldParent, node.id());
                if (oldIndex >= 0 && oldIndex < rawInsertIndex) insertAt--;
                moved.add(node);
            } else {
                moved.add(reparentNodePreservingWorldTransform(node, targetParentId));
                parentChanged = true;
            }
        }
        var roots = WorkbenchTree.move(draft.roots(), moved, targetParentId, insertAt);
        if (!parentChanged && roots.equals(draft.roots())) return false;
        pushUndoSnapshot(draft);
        setDraft(draft.withRoots(roots));
        if (targetParentId != null) uncollapseGroup(targetParentId);
        if (moved.size() == 1) setSingleNodeSelection(moved.get(0).id());
        clearHandleSelection();
        if (targetParentId != null) selectedKeyframeIndex = -1;
        if (parentChanged) {
            String what = moved.size() == 1 ? moved.get(0).name() : moved.size() + " 个选中项";
            showToast(targetParentId == null ? "已将 " + what + " 移到顶层" :
                    "已将 " + what + " 移入 " + findNode(targetParentId).name());
        }
        return true;
    }

    /** Moves a node into {@code targetParentId} (or top-level when {@code null}) at {@code rawInsertIndex}, preserving world transform when parent changes. */
    public boolean moveNodeToParent(String nodeId, String targetParentId, int rawInsertIndex) {
        Node dragged = findNode(nodeId);
        return dragged != null && moveNodesToParentBatch(List.of(dragged), targetParentId, rawInsertIndex);
    }

    /** Moves a collision box from any owner node/group to another node/group. */
    public boolean moveCollisionBoxToNode(String fromOwnerId, String boxId, String toOwnerId) {
        if (fromOwnerId == null || boxId == null || toOwnerId == null || fromOwnerId.equals(toOwnerId)) return false;
        Node src = findNode(fromOwnerId);
        Node dst = findNode(toOwnerId);
        if (src == null || dst == null) return false;
        CollisionBox cb = findCollisionBox(fromOwnerId, boxId);
        if (cb == null || dst.collisionBoxes().size() >= Node.MAX_COLLISION_BOXES) return false;

        pushUndoSnapshot(draft);
        List<CollisionBox> nextSrc = new ArrayList<>(src.collisionBoxes());
        nextSrc.removeIf(b -> b.id().equals(boxId));
        List<CollisionBox> nextDst = new ArrayList<>(dst.collisionBoxes());
        nextDst.add(cb);

        SceneConfig step1 = replaceNodeInScene(draft, fromOwnerId, src.withCollisionBoxes(nextSrc));
        Node freshDst = findNodeInList(step1.roots(), toOwnerId);
        if (freshDst == null) return false;
        setDraft(replaceNodeInScene(step1, toOwnerId, freshDst.withCollisionBoxes(nextDst)));
        selectCollisionBox(toOwnerId, cb.id());
        revealInOutliner(cb.id(), toOwnerId);
        showToast("已移动碰撞箱到: " + dst.name());
        return true;
    }

    /** Moves a collision box from one root/node to another (delegates to {@link #moveCollisionBoxToNode}). */
    public boolean moveCollisionBoxToRoot(String fromRootId, String boxId, String toRootId) {
        return moveCollisionBoxToNode(fromRootId, boxId, toRootId);
    }

    private static boolean isLastVisibleChildOfParent(List<OutlinerRow> rows, int rowIdx, int depth) {
        if (rowIdx + 1 >= rows.size()) return true;
        return rows.get(rowIdx + 1).depth() < depth;
    }

    public boolean duplicateSelected() {
        if (isEditingDoorHinge() || isEditingCouplerHandle()) {
            return false;
        }
        if (selectedCollisionBoxId != null) {
            Node owner = findNode(selectedCollisionOwnerRootId);
            CollisionBox cb = findCollisionBox(selectedCollisionOwnerRootId, selectedCollisionBoxId);
            if (owner != null && cb != null) {
                if (owner.collisionBoxes().size() >= Node.MAX_COLLISION_BOXES) {
                    showToast("当前组碰撞箱数量已达上限");
                    return false;
                }
                pushUndoSnapshot(draft);
                CollisionBox dup = cb.duplicate();
                List<CollisionBox> list = new ArrayList<>(owner.collisionBoxes());
                list.add(dup);
                replaceNode(owner.id(), owner.withCollisionBoxes(list));
                selectedCollisionBoxId = dup.id();
                return true;
            }
            return false;
        }
        var targets = effectiveSelectedTopNodes();
        if (targets.isEmpty()) return false;
        var additions = new HashMap<String, Integer>();
        for (Node node : targets) {
            String parent = findParentId(node.id());
            int extra = additions.merge(parent, 1, Integer::sum);
            if (!hasRoom(findNode(parent), extra, true)) return false;
        }
        var copies = new HashMap<String, Node>();
        var ids = new LinkedHashSet<String>();
        for (Node node : targets) {
            Node copy = node.duplicateWithNewIds();
            copies.put(node.id(), copy);
            ids.add(copy.id());
        }
        pushUndoSnapshot(draft);
        setDraft(draft.withRoots(WorkbenchTree.duplicate(draft.roots(), copies)));
        selectedNodeIds.clear();
        selectedNodeIds.addAll(ids);
        selectedNodeId = selectionAnchorNodeId = lastOf(ids);
        return true;
    }

    public boolean deleteSelected() {
        dismissOutlinerContextMenu();
        if (isEditingDoorHinge()) {
            showToast("门轴随折页门自动存在，无法单独删除");
            return false;
        }
        if (isEditingCouplerHandle()) {
            showToast("车钩轴与接触面随车钩组自动存在，无法单独删除");
            return false;
        }
        if (selectedCollisionBoxId != null) {
            Node owner = findNode(selectedCollisionOwnerRootId);
            if (owner != null) {
                pushUndoSnapshot(draft);
                List<CollisionBox> next = new ArrayList<>(owner.collisionBoxes());
                next.removeIf(b -> b.id().equals(selectedCollisionBoxId));
                replaceNode(owner.id(), owner.withCollisionBoxes(next));
                selectedCollisionBoxId = null;
                selectedCollisionOwnerRootId = null;
                return true;
            }
            return false;
        }
        var roots = WorkbenchTree.edit(draft.roots(), n -> selectedNodeIds.contains(n.id()) ? null : n);
        if (roots == draft.roots()) return false;
        pushUndoSnapshot(draft);
        setDraft(draft.withRoots(roots));
        selectNode(roots.isEmpty() ? null : roots.get(0).id(), false);
        return true;
    }

    // ==================== External Import & Texture Override ====================

    /** Validate the destination before the client stores any external assets. */
    public boolean checkImportTarget(ExternalModelImporter.ImportResult res) {
        return canInsert(res.rootNode(), selectedGroup());
    }

    /** Inserts an imported external model tree into the selected group or top-level roots and focuses the camera. */
    public Node applyImportedModel(ExternalModelImporter.ImportResult res,
                                   Function<String, WorkbenchMeshData> meshLookup) {
        Objects.requireNonNull(res, "res");
        Node imported = insertNode(res.rootNode(), true);
        if (imported == null) return null;
        focusOnSelected(meshLookup);
        showToast("已导入 " + imported.name() + " (" + res.meshCount() + "部件, " + res.textureCount() + "贴图)");
        return imported;
    }

    /** Recursively applies a texture hash override to a target node (or all multi-selected nodes). */
    public boolean applyTextureToNode(String targetNodeId, String texHash) {
        Node target = findNode(targetNodeId);
        if (target == null) return false;
        var targets = selectionFor(target);
        if (targets.isEmpty()) return false;
        var ids = new HashSet<String>();
        for (Node node : targets) ids.add(node.id());
        var roots = WorkbenchTree.edit(draft.roots(), n -> ids.contains(n.id()) ? applyTextureRecursive(n, texHash) : n);
        pushUndoSnapshot(draft);
        setDraft(draft.withRoots(roots));
        showToast(targets.size() > 1 ? "已为 " + targets.size() + " 个选中项替换贴图" : "已替换贴图 " + target.name());
        return true;
    }

    private static Node applyTextureRecursive(Node node, String texHash) {
        if (!node.group()) return node.withTextureHash(texHash);
        List<Node> next = new ArrayList<>(node.children().size());
        for (Node ch : node.children()) next.add(applyTextureRecursive(ch, texHash));
        return node.withChildren(next);
    }

    // ==================== Top-Level Type & Door Keyframe Editing ====================

    private boolean editProperty(String id, boolean undo, UnaryOperator<Node> edit) {
        if (id == null) return false;
        Set<String> ids = selectedCollisionBoxId == null && selectedNodeIds.contains(id) ? selectedNodeIds : Set.of(id);
        var roots = WorkbenchTree.edit(draft.roots(), n -> ids.contains(n.id()) ? edit.apply(n) : n);
        if (roots == draft.roots()) return false;
        if (undo) pushUndoSnapshot(draft);
        setDraft(draft.withRoots(roots));
        return true;
    }

    /** Sets the face rendering pass tag ({@link RenderLayer}) on the target node (or all multi-selected nodes). */
    public void setNodeRenderLayer(String nodeId, RenderLayer nextLayer) {
        if (nextLayer == null) return;
        if (!editProperty(nodeId, true, n -> n.renderLayer() == nextLayer ? n : n.withRenderLayer(nextLayer))) return;
        String msg = switch (nextLayer) {
            case AUTO -> "已恢复默认材质层";
            case OPAQUE -> "已设为不透明渲染";
            case CUTOUT -> "已设为透明（镂空渲染）";
            case GLASS -> "已设为玻璃（半透明渲染）";
        };
        showToast(msg);
    }

    /** Sets glass translucency opacity ({@code 0.05..1.0}) on a node/group (or all multi-selected nodes). */
    public void setNodeGlassOpacity(String nodeId, float opacity) {
        setNodeGlassOpacity(nodeId, opacity, true);
    }

    public void setNodeGlassOpacity(String nodeId, float opacity, boolean pushUndo) {
        if (!Float.isFinite(opacity)) return;
        float clamped = Math.max(Node.MIN_GLASS_OPACITY, Math.min(Node.MAX_GLASS_OPACITY, opacity));
        editProperty(nodeId, pushUndo, n -> Math.abs(n.glassOpacity() - clamped) < 1e-4f ? n : n.withGlassOpacity(clamped));
    }

    /** Sets the emissive lamp mode ({@link LampMode}) on the target node (or all multi-selected nodes). */
    public void setNodeLampMode(String nodeId, LampMode nextMode) {
        if (nextMode == null) return;
        if (!editProperty(nodeId, true, n -> n.lampSpec().mode() == nextMode ? n
                : n.withLampSpec(n.lampSpec().withMode(nextMode)))) return;
        String msg = switch (nextMode) {
            case OFF -> "已关闭车灯自发光";
            case ALWAYS -> "已设为常亮车灯（Hexie HDR 自发光）";
            case HEADLIGHT -> "已设为前照灯（行进方向亮起）";
            case TAILLIGHT -> "已设为尾灯（尾部方向亮起）";
        };
        showToast(msg);
    }

    /** Sets the emissive HDR bloom intensity ({@code 1.0..2.5}) on the target node (or all multi-selected nodes). */
    public void setNodeLampIntensity(String nodeId, float intensity) {
        setNodeLampIntensity(nodeId, intensity, true);
    }

    public void setNodeLampIntensity(String nodeId, float intensity, boolean pushUndo) {
        if (!Float.isFinite(intensity)) return;
        float clamped = Math.max(LampSpec.MIN_INTENSITY, Math.min(LampSpec.MAX_INTENSITY, intensity));
        editProperty(nodeId, pushUndo, n -> Math.abs(n.lampSpec().intensity() - clamped) < 1e-4f ? n
                : n.withLampSpec(n.lampSpec().withIntensity(clamped)));
    }

    public void setTopRootType(String rootId, NodeType nextType) {
        setTopRootType(rootId, nextType, null);
    }

    /**
     * Switches a top-level root between {@link NodeType#STATIC}, {@link NodeType#DOOR}, and {@link NodeType#COUPLER}.
     * When switching to {@link NodeType#COUPLER} with a default {@link CouplerSpec}, places {@code 车钩轴} (pivot) and
     * {@code 接触面} (contact) directly on the component's local AABB with inferred outward {@link Face}.
     */
    public void setTopRootType(String rootId, NodeType nextType, Function<String, WorkbenchMeshData> meshLookup) {
        Node r = findNode(rootId);
        if (r == null || nextType == null || r.nodeType() == nextType) return;
        Node switched = r.withNodeType(nextType);
        if (nextType == NodeType.COUPLER
                && switched.couplerSpec() != null
                && switched.couplerSpec().equals(CouplerSpec.DEFAULT)) {
            float[] b = localBoundsOfNode(r, meshLookup);
            if (b != null) {
                float cx = (b[0] + b[3]) * 0.5f;
                float cy = (b[1] + b[4]) * 0.5f;
                float cz = (b[2] + b[5]) * 0.5f;
                Face facing;
                if (Math.abs(cz) >= Math.abs(cx)) {
                    facing = cz <= 0f ? Face.NORTH : Face.SOUTH;
                } else {
                    facing = cx >= 0f ? Face.EAST : Face.WEST;
                }
                float px, py = cy, pz;
                float ktx, kty = cy, ktz;
                switch (facing) {
                    case SOUTH -> {
                        px = cx; pz = b[2];
                        ktx = cx; ktz = (b[5] - b[2] < 0.1f) ? (pz + 0.5f) : b[5];
                    }
                    case EAST -> {
                        px = b[0]; pz = cz;
                        ktx = (b[3] - b[0] < 0.1f) ? (px + 0.5f) : b[3]; ktz = cz;
                    }
                    case WEST -> {
                        px = b[3]; pz = cz;
                        ktx = (b[3] - b[0] < 0.1f) ? (px - 0.5f) : b[0]; ktz = cz;
                    }
                    default -> { // NORTH
                        px = cx; pz = b[5];
                        ktx = cx; ktz = (b[5] - b[2] < 0.1f) ? (pz - 0.5f) : b[2];
                    }
                }
                CouplerSpec cur = switched.couplerSpec();
                switched = switched.withCouplerSpec(new CouplerSpec(
                        cur.couplerModelId(), facing, px, py, pz, ktx, kty, ktz, cur.maxExtension()));
            }
        }
        pushUndoSnapshot(draft);
        replaceNode(rootId, switched);
        if (nextType != NodeType.DOOR) {
            selectedKeyframeIndex = -1;
            if (rootId != null && rootId.equals(selectedDoorHingeRootId)) {
                selectedDoorHingeRootId = null;
            }
        }
        if (nextType == NodeType.COUPLER) {
            uncollapseGroup(rootId);
            showToast("已切换为车钩组（已生成车钩轴与接触面，可拖拽调整）");
        } else if (rootId != null && rootId.equals(selectedCouplerHandleRootId)) {
            selectedCouplerHandleRootId = null;
            selectedCouplerHandleKind = CouplerHandleKind.NONE;
        }
    }

    public CouplerSpec couplerSpec(String rootId) {
        Node top = findTopRoot(rootId);
        if (top != null && top.nodeType() == NodeType.COUPLER && top.couplerSpec() != null) {
            CouplerSpec cs = top.couplerSpec();
            Face eff = cs.effectiveFacing();
            return cs.facing() == eff ? cs : cs.withFacing(eff);
        }
        return CouplerSpec.DEFAULT;
    }

    public void setCouplerModelId(String rootId, String modelId) {
        Node top = findTopRoot(rootId);
        if (top == null || top.nodeType() != NodeType.COUPLER) return;
        CouplerSpec cur = top.couplerSpec() != null ? top.couplerSpec() : CouplerSpec.DEFAULT;
        CouplerSpec next = cur.withCouplerModelId(modelId);
        if (cur.couplerModelId().equals(next.couplerModelId())) return;
        pushUndoSnapshot(draft);
        replaceNode(top.id(), top.withCouplerSpec(next));
        CouplerTypeDirectory.registerCustomType(next.couplerModelId(), next.couplerModelId());
        showToast("已切换车钩类型: " + CouplerTypeDirectory.displayNameOf(next.couplerModelId()));
    }

    public void cycleCouplerModelId(String rootId) {
        Node top = findTopRoot(rootId);
        if (top == null || top.nodeType() != NodeType.COUPLER) return;
        CouplerSpec cur = top.couplerSpec() != null ? top.couplerSpec() : CouplerSpec.DEFAULT;
        setCouplerModelId(top.id(), CouplerTypeDirectory.nextModelId(cur.couplerModelId()));
    }

    public void setCouplerFacing(String rootId, Face facing) {
        Node top = findTopRoot(rootId);
        if (top == null || top.nodeType() != NodeType.COUPLER || facing == null) return;
        CouplerSpec cur = top.couplerSpec() != null ? top.couplerSpec() : CouplerSpec.DEFAULT;
        CouplerSpec next = cur.withAlignedFacing(facing);
        if (cur.equals(next)) return;
        pushUndoSnapshot(draft);
        replaceNode(top.id(), top.withCouplerSpec(next));
    }

    public void cycleCouplerFacing(String rootId) {
        Node top = findTopRoot(rootId);
        if (top == null || top.nodeType() != NodeType.COUPLER) return;
        CouplerSpec cur = top.couplerSpec() != null ? top.couplerSpec() : CouplerSpec.DEFAULT;
        pushUndoSnapshot(draft);
        replaceNode(top.id(), top.withCouplerSpec(cur.nextFacing()));
    }

    public void setCouplerMaxExtension(String rootId, float maxExt, boolean pushUndo) {
        Node top = findTopRoot(rootId);
        if (top == null || top.nodeType() != NodeType.COUPLER || !Float.isFinite(maxExt)) return;
        CouplerSpec cur = top.couplerSpec() != null ? top.couplerSpec() : CouplerSpec.DEFAULT;
        CouplerSpec next = cur.withMaxExtension(maxExt);
        if (Math.abs(cur.maxExtension() - next.maxExtension()) < 1e-4f) return;
        if (pushUndo) pushUndoSnapshot(draft);
        replaceNode(top.id(), top.withCouplerSpec(next));
    }

    public void selectCouplerPivot(String rootId) {
        selectCouplerHandle(rootId, CouplerHandleKind.PIVOT);
    }

    public void selectCouplerContact(String rootId) {
        selectCouplerHandle(rootId, CouplerHandleKind.CONTACT);
    }

    private void selectCouplerHandle(String rootId, CouplerHandleKind kind) {
        Node top = findTopRoot(rootId);
        if (top == null || top.nodeType() != NodeType.COUPLER) return;
        selectNode(top.id(), false);
        selectedCouplerHandleRootId = top.id();
        selectedCouplerHandleKind = kind;
        doorPreviewPlaying = false;
        uncollapseGroup(top.id());
    }

    public void exitCouplerHandleEdit() {
        finishGizmo();
        this.selectedCouplerHandleRootId = null;
        this.selectedCouplerHandleKind = CouplerHandleKind.NONE;
    }

    /**
     * Compatibility forwarding helper: adds a unified collision/interaction box onto a
     * {@link NodeType#DOOR} root group's {@code collisionBoxes}.
     */
    public CollisionBox addDoorInteractBox(String rootId) {
        Node top = findTopRoot(rootId);
        if (top == null || top.nodeType() != NodeType.DOOR) {
            showToast("请先将顶层分组设为运动车门");
            return null;
        }
        if (top.collisionBoxes().size() >= Node.MAX_COLLISION_BOXES) {
            showToast("碰撞箱数量已达上限");
            return null;
        }
        pushUndoSnapshot(draft);
        CollisionBox box = CollisionBox.createDefault("碰撞箱_" + (top.collisionBoxes().size() + 1));
        List<CollisionBox> next = new ArrayList<>(top.collisionBoxes());
        next.add(box);
        replaceNode(top.id(), top.withCollisionBoxes(next));
        uncollapseGroup(top.id());
        selectCollisionBox(top.id(), box.id());
        return box;
    }

    /** The active selected group owns the split controls. Selecting only leaves or handles edits the block. */
    public Node selectedAnchorRoot() {
        if (!isNodeSelected(selectedNodeId)) return null;
        Node group = null;
        for (String id : selectedNodeIds) {
            Node node = findNode(id);
            if (node != null && node.group()) {
                group = node;
                if (id.equals(selectedNodeId)) break;
            }
        }
        Node root = group == null ? null : findTopRoot(group.id());
        return root != null && root.group() ? root : null;
    }

    /** Toggles the root-group anchor block tag ("基准块标签") on a top-level group. */
    public void toggleRootAnchorTag(String rootId) {
        Node r = findTopRoot(rootId);
        if (r == null || !r.group()) return;
        pushUndoSnapshot(draft);
        var cur = r.anchorTag();
        replaceNode(r.id(), r.withAnchorTag(cur.withEnabled(!cur.enabled())));
    }

    public void setRootAnchorOffset(String rootId, int ox, int oy, int oz, boolean pushUndo) {
        Node r = findTopRoot(rootId);
        if (r == null || !r.group() || !r.anchorTag().enabled()) return;
        var tag = r.anchorTag().withOffset(ox, oy, oz);
        if (r.anchorTag().equals(tag)) return;
        if (pushUndo) pushUndoSnapshot(draft);
        replaceNode(r.id(), r.withAnchorTag(tag));
    }

    public void nudgeRootAnchorOffset(String rootId, int dx, int dy, int dz) {
        Node r = findTopRoot(rootId);
        if (r == null || !r.group() || !r.anchorTag().enabled()) return;
        WorkbenchModels.AnchorTag cur = r.anchorTag();
        setRootAnchorOffset(r.id(), cur.offsetX() + dx, cur.offsetY() + dy, cur.offsetZ() + dz, true);
    }

    public void toggleAnchorProperty(String rootId, AnchorProperty property) {
        editOrientation(rootId, orientation -> orientation.toggle(property));
    }

    public void cycleAnchorProperty(String rootId, AnchorProperty property) {
        editOrientation(rootId, orientation -> orientation.cycle(property));
    }

    /** A null root identifies the actual block, independent of any group scheduled for splitting. */
    private void editOrientation(String rootId, UnaryOperator<AnchorOrientation> edit) {
        Node root = rootId == null ? null : findTopRoot(rootId);
        if (rootId != null && (root == null || !root.group() || !root.anchorTag().enabled())) return;
        AnchorOrientation current = root == null ? sourceOrientation : root.anchorTag().orientation();
        AnchorOrientation next = edit.apply(current);
        if (next.equals(current)) return;
        pushUndoSnapshot(draft);
        if (root == null) sourceOrientation = next;
        else replaceNode(root.id(), root.withAnchorTag(root.anchorTag().withOrientation(next)));
    }

    public DoorPreset doorPreset(String rootId) {
        Node top = findTopRoot(rootId);
        return (top != null && top.nodeType() == NodeType.DOOR) ? top.doorPreset() : DoorPreset.DEFAULT;
    }

    /** Switches a {@link NodeType#DOOR} root between 塞拉门 (PLUG), 滑动门 (SLIDING), and 折页门 (FOLDING). */
    public void setDoorMotionType(String rootId, DoorMotionType nextType) {
        setDoorMotionType(rootId, nextType, null);
    }

    /**
     * Switches a {@link NodeType#DOOR} root between 塞拉门 (PLUG), 滑动门 (SLIDING), and 折页门 (FOLDING).
     * When switching to {@link DoorMotionType#FOLDING}, auto-positions the folding hinge on the door's edge
     * (keeping the closed door mesh strictly stationary) if the current hinge sits at origin or outside bounds.
     */
    public void setDoorMotionType(String rootId, DoorMotionType nextType, Function<String, WorkbenchMeshData> meshLookup) {
        Node top = findTopRoot(rootId);
        if (top == null || top.nodeType() != NodeType.DOOR || nextType == null) return;
        DoorPreset curPreset = top.doorPreset();
        if (curPreset.motionType() == nextType) return;
        float[] doorBounds = (nextType == DoorMotionType.FOLDING) ? localBoundsOfNode(top, meshLookup) : null;
        DoorPreset nextPreset = curPreset.withMotionType(nextType);
        applyDoorPreset(top, nextPreset);
        if (nextType == DoorMotionType.FOLDING) {
            if (doorBounds != null) {
                Node fresh = findTopRoot(top.id());
                if (fresh != null) {
                    float[] h = fresh.doorHingeLocalPos();
                    boolean atOrigin = (h[0] * h[0] + h[1] * h[1] + h[2] * h[2]) < 1e-8f;
                    boolean outsideBounds = h[0] < doorBounds[0] - 0.5f || h[0] > doorBounds[3] + 0.5f
                            || h[1] < doorBounds[1] - 0.5f || h[1] > doorBounds[4] + 0.5f
                            || h[2] < doorBounds[2] - 0.5f || h[2] > doorBounds[5] + 0.5f;
                    if (atOrigin || outsideBounds) {
                        float cx = (doorBounds[0] + doorBounds[3]) * 0.5f;
                        float cy = doorBounds[1];
                        float cz = (doorBounds[2] + doorBounds[5]) * 0.5f;
                        int axis = fresh.doorPreset().moveDirection().axisIndex();
                        float hx, hz;
                        if (axis == 1) {
                            if ((doorBounds[3] - doorBounds[0]) >= (doorBounds[5] - doorBounds[2])) {
                                hx = doorBounds[0];
                                hz = cz;
                            } else {
                                hx = cx;
                                hz = doorBounds[2];
                            }
                        } else {
                            hx = cx;
                            hz = cz;
                        }
                        replaceNode(fresh.id(), fresh.withMovedDoorHinge(hx, cy, hz));
                    }
                }
            }
            uncollapseGroup(top.id());
        } else if (top.id().equals(selectedDoorHingeRootId)) {
            selectedDoorHingeRootId = null;
        }
        String msg = switch (nextType) {
            case PLUG -> "已切换为塞拉门（外移 1 像素后平移）";
            case SLIDING -> "已切换为滑动门（直线平移）";
            case FOLDING -> "已切换为折页门（已生成门轴，可拖拽/编辑位置）";
        };
        showToast(msg);
    }

    /** Sets the primary slide / fold-rotation direction for a {@link NodeType#DOOR} root. */
    public void setDoorMoveDirection(String rootId, DoorDirection nextDir) {
        Node top = findTopRoot(rootId);
        if (top == null || top.nodeType() != NodeType.DOOR || nextDir == null) return;
        DoorPreset nextPreset = top.doorPreset().withMoveDirection(nextDir);
        applyDoorPreset(top, nextPreset);
    }

    /** Sets the 1-pixel outward unplug direction for a {@link DoorMotionType#PLUG} (塞拉门) root. */
    public void setDoorOutwardDirection(String rootId, DoorDirection nextOutward) {
        Node top = findTopRoot(rootId);
        if (top == null || top.nodeType() != NodeType.DOOR || nextOutward == null) return;
        DoorPreset nextPreset = top.doorPreset().withOutwardDirection(nextOutward);
        applyDoorPreset(top, nextPreset);
    }

    private void applyDoorPreset(Node top, DoorPreset nextPreset) {
        pushUndoSnapshot(draft);
        List<Keyframe> oldKfs = top.doorKeyframes();
        boolean wasEditingStart = selectedKeyframeIndex == 0 && top.id().equals(findTopRootId(selectedNodeId));
        boolean wasEditingEnd = !oldKfs.isEmpty() && selectedKeyframeIndex == oldKfs.size() - 1
                && top.id().equals(findTopRootId(selectedNodeId));

        Node updated = top.applyDoorPreset(nextPreset);
        replaceNode(top.id(), updated);

        if (wasEditingStart) {
            selectedKeyframeIndex = 0;
            doorPreviewProgress = updated.doorKeyframes().get(0).time();
        } else if (wasEditingEnd) {
            selectedKeyframeIndex = updated.doorKeyframes().size() - 1;
            doorPreviewProgress = updated.doorKeyframes().get(selectedKeyframeIndex).time();
        } else if (selectedKeyframeIndex >= updated.doorKeyframes().size()) {
            selectedKeyframeIndex = -1;
        }
    }

    private String findTopRootId(String nodeId) {
        Node top = findTopRoot(nodeId);
        return top != null ? top.id() : null;
    }

    public void selectStartKeyframe(String rootId) {
        Node top = findTopRoot(rootId);
        if (top == null || top.nodeType() != NodeType.DOOR || top.doorKeyframes().isEmpty()) return;
        selectKeyframe(top.id(), 0);
    }

    public void selectEndKeyframe(String rootId) {
        Node top = findTopRoot(rootId);
        if (top == null || top.nodeType() != NodeType.DOOR || top.doorKeyframes().isEmpty()) return;
        selectKeyframe(top.id(), top.doorKeyframes().size() - 1);
    }

    /** Toggles door-hinge editing for a {@link DoorMotionType#FOLDING} door root. */
    public void selectDoorHinge(String rootId) {
        Node top = findTopRoot(rootId);
        if (top == null || top.nodeType() != NodeType.DOOR
                || top.doorPreset().motionType() != DoorMotionType.FOLDING) {
            return;
        }
        if (top.id().equals(this.selectedDoorHingeRootId)) {
            exitDoorHingeEdit();
        } else {
            editDoorHinge(top.id());
        }
    }

    /** Enters door-hinge editing for a {@link DoorMotionType#FOLDING} door root without toggling off. */
    public void editDoorHinge(String rootId) {
        Node top = findTopRoot(rootId);
        if (top == null || top.nodeType() != NodeType.DOOR
                || top.doorPreset().motionType() != DoorMotionType.FOLDING) {
            return;
        }
        selectNode(top.id(), false);
        this.selectedDoorHingeRootId = top.id();
        this.doorPreviewPlaying = false;
        uncollapseGroup(top.id());
    }

    public void exitDoorHingeEdit() {
        finishGizmo();
        this.selectedDoorHingeRootId = null;
    }

    /** Selects a specific keyframe for editing without toggling off if already selected. */
    public void editKeyframe(String rootId, int index) {
        focusKeyframe(findTopRoot(rootId), index, false);
    }

    public void selectKeyframe(String rootId, int index) {
        focusKeyframe(findNode(rootId), index, true);
    }

    private void focusKeyframe(Node top, int index, boolean toggle) {
        if (top == null || top.nodeType() != NodeType.DOOR) return;
        var frames = top.doorKeyframes();
        if (index < 0 || index >= frames.size()) return;
        boolean deselect = toggle && top.id().equals(selectedNodeId) && selectedKeyframeIndex == index;
        selectNode(top.id(), false);
        selectedKeyframeIndex = deselect ? -1 : index;
        doorPreviewPlaying = false;
        doorPreviewProgress = frames.get(index).time();
    }

    public void exitKeyframeEdit() {
        finishGizmo();
        selectedKeyframeIndex = -1;
    }

    public void addDoorKeyframe(String rootId) {
        Node r = findNode(rootId);
        if (r == null || r.nodeType() != NodeType.DOOR) return;
        if (r.doorKeyframes().size() >= Node.MAX_KEYFRAMES) {
            showToast("每扇车门最多可设 " + Node.MAX_KEYFRAMES + " 个关键帧");
            return;
        }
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
        Keyframe inserted = Keyframe.sample(list, t).withTime(t);
        list.add(inserted);
        Node updated = r.withDoorKeyframes(list);
        replaceNode(rootId, updated);
        selectNode(rootId, false);
        selectedKeyframeIndex = frameIndex(updated, inserted);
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
        Node updated = r.withUpdatedDoorKeyframe(idx, nextKf);
        replaceNode(rootId, updated);
        if (selectedKeyframeIndex == idx && rootId.equals(selectedNodeId)) {
            selectedKeyframeIndex = frameIndex(updated, nextKf);
        }
    }

    private static int frameIndex(Node door, Keyframe target) {
        // A stable sort keeps equal keyframes distinct. Select the one that was actually edited.
        var frames = door.doorKeyframes();
        for (int i = 0; i < frames.size(); i++) {
            if (frames.get(i) == target) return i;
        }
        return -1;
    }

    // ==================== Visibility, Lock, Collapse & Outliner Selection ====================

    public void toggleRowVisibility(OutlinerRow row) {
        if (row == null || row.isVirtualHandle()) return;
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

    /** Selection can move the whole list. Resolve a second press before hit-testing the new sidebar. */
    public boolean tryOutlinerRenameAt(double mx, double my, boolean plainLeftClick) {
        if (lastClickedRow == null) return false;
        long now = clockMs.getAsLong();
        if (!plainLeftClick || !withinRenameWindow(now)
                || Math.hypot(mx - dragStartX, my - dragStartY) > OUTLINER_DRAG_THRESHOLD_PX) {
            lastClickedRow = null;
            return false;
        }
        return lastClickOutlinerTop != outlinerTopY
                && outlinerRows().contains(lastClickedRow)
                && clickOutlinerRow(lastClickedRow, now);
    }

    private boolean withinRenameWindow(long nowMs) {
        long elapsed = nowMs - lastClickMs;
        return elapsed >= 0 && elapsed < DOUBLE_CLICK_RENAME_MS;
    }

    /** @return true if this click initiated inline renaming. */
    public boolean clickOutlinerRow(OutlinerRow row) {
        return clickOutlinerRow(row, false, false, clockMs.getAsLong());
    }

    public boolean clickOutlinerRow(OutlinerRow row, long nowMs) {
        return clickOutlinerRow(row, false, false, nowMs);
    }

    /** Two-mode multi-select outliner click: Ctrl toggles membership, Shift selects contiguous range. */
    public boolean clickOutlinerRow(OutlinerRow row, boolean ctrlDown, boolean shiftDown) {
        return clickOutlinerRow(row, ctrlDown, shiftDown, clockMs.getAsLong());
    }

    public boolean clickOutlinerRow(OutlinerRow row, boolean ctrlDown, boolean shiftDown, long nowMs) {
        if (row == null) return false;
        boolean plain = !ctrlDown && !shiftDown;
        boolean rename = plain && row.equals(lastClickedRow) && withinRenameWindow(nowMs);
        boolean deselect = plain && !rename && isOutlinerRowSelected(row);
        lastClickedRow = null;
        if (deselect && (row.isCollisionBox() || row.isVirtualHandle())) {
            selectNode(null, false);
        } else if (row.isDoorHinge()) {
            editDoorHinge(row.ownerRootId());
        } else if (row.isCouplerPivot()) {
            selectCouplerPivot(row.ownerRootId());
        } else if (row.isCouplerContact()) {
            selectCouplerContact(row.ownerRootId());
        } else if (!row.isCollisionBox() && (ctrlDown || shiftDown || deselect)) {
            clearHandleSelection();
            selectedKeyframeIndex = -1;
            if (shiftDown) selectOutlinerRangeTo(row.id(), ctrlDown);
            else toggleNodeInSelection(row.id());
        } else {
            if (row.isCollisionBox()) selectCollisionBox(row.ownerRootId(), row.id());
            else selectNode(row.id(), row.isTopLevel());
            if (rename) {
                beginRename(row.id(), row.isCollisionBox(), row.ownerRootId(), row.label());
                return true;
            }
        }
        if (plain && !row.isVirtualHandle()) {
            lastClickMs = nowMs;
            lastClickedRow = row;
            lastClickOutlinerTop = outlinerTopY;
        }
        return false;
    }

    private void toggleNodeInSelection(String nodeId) {
        if (nodeId == null) return;
        if (selectedNodeIds.contains(nodeId)) {
            selectedNodeIds.remove(nodeId);
            String remaining = lastOf(selectedNodeIds);
            selectedNodeId = remaining;
            selectionAnchorNodeId = remaining;
        } else {
            selectedNodeIds.add(nodeId);
            selectedNodeId = nodeId;
            selectionAnchorNodeId = nodeId;
        }
    }

    private void addNodeToSelection(String nodeId) {
        if (nodeId == null) return;
        selectedNodeIds.add(nodeId);
        selectedNodeId = nodeId;
        if (selectionAnchorNodeId == null) {
            selectionAnchorNodeId = nodeId;
        }
    }

    private void selectOutlinerRangeTo(String targetRowId, boolean additive) {
        String anchorId = selectionAnchorNodeId != null ? selectionAnchorNodeId : selectedNodeId;
        List<OutlinerRow> rows = outlinerRows();
        int anchorIdx = -1;
        int targetIdx = -1;
        for (int i = 0; i < rows.size(); i++) {
            OutlinerRow r = rows.get(i);
            if (r.isCollisionBox() || r.isVirtualHandle()) continue;
            if (anchorId != null && anchorId.equals(r.id())) anchorIdx = i;
            if (targetRowId.equals(r.id())) targetIdx = i;
        }
        if (targetIdx < 0) return;
        if (anchorIdx < 0) {
            setSingleNodeSelection(targetRowId);
            return;
        }
        int lo = Math.min(anchorIdx, targetIdx);
        int hi = Math.max(anchorIdx, targetIdx);
        if (!additive) {
            selectedNodeIds.clear();
        }
        for (int i = lo; i <= hi; i++) {
            OutlinerRow r = rows.get(i);
            if (!r.isCollisionBox() && !r.isVirtualHandle()) {
                selectedNodeIds.add(r.id());
            }
        }
        selectedNodeId = targetRowId;
        selectionAnchorNodeId = anchorId;
    }

    public void selectNode(String nodeId) {
        selectNode(nodeId, isTopRoot(nodeId));
    }

    private void clearHandleSelection() {
        finishGizmo();
        this.selectedCollisionBoxId = null;
        this.selectedCollisionOwnerRootId = null;
        this.selectedDoorHingeRootId = null;
        this.selectedCouplerHandleRootId = null;
        this.selectedCouplerHandleKind = CouplerHandleKind.NONE;
    }

    public void selectNode(String nodeId, boolean isTopLevel) {
        if (!Objects.equals(nodeId, selectedNodeId)) selectedKeyframeIndex = -1;
        clearHandleSelection();
        setSingleNodeSelection(nodeId);
        if (!isTopLevel) {
            this.selectedKeyframeIndex = -1;
        }
    }

    public void selectCollisionBox(String ownerRootId, String boxId) {
        selectNode(ownerRootId, false);
        selectedCollisionBoxId = boxId;
        selectedCollisionOwnerRootId = ownerRootId;
        this.doorPreviewPlaying = false;
    }

    public void selectDoorInteractBox(String ownerRootId, String boxId) {
        selectCollisionBox(ownerRootId, boxId);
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
        if (fid < 0 || fieldText.equals(initialFieldText)) return;
        try {
            applyFieldValue(fid, Float.parseFloat(fieldText.trim()), true);
        } catch (NumberFormatException ignored) {
            // Ignore malformed numeric text, restoring previous value verbatim to ModelWorkbenchScreen
        }
    }

    public float readFieldValue(int fid) {
        return numericField(fid).value();
    }

    public void applyFieldValue(int fid, float val, boolean pushUndo) {
        if (!Float.isFinite(val)) return;
        if (pushUndo) finishGizmo();
        WorkbenchField field = numericField(fid);
        // For a multi-selection the other nodes can still differ from the active one.
        if (field.value() == val && fid != FIELD_GLASS_OPACITY && fid != FIELD_LAMP_INTENSITY) return;
        HistoryStep before = pushUndo ? checkpoint(draft) : null;
        field.setter().set(val);
        if (before != null && draft != before.scene()) remember(before);
    }

    private WorkbenchField numericField(int id) {
        if (id == FIELD_GLASS_OPACITY || id == FIELD_LAMP_INTENSITY) {
            Node n = findNode(selectedNodeId);
            if (id == FIELD_GLASS_OPACITY) {
                return new WorkbenchField(n == null ? Node.DEFAULT_GLASS_OPACITY : n.glassOpacity(),
                        v -> setNodeGlassOpacity(selectedNodeId, v, false));
            }
            return new WorkbenchField(n == null ? LampSpec.DEFAULT_INTENSITY : n.lampSpec().intensity(),
                    v -> setNodeLampIntensity(selectedNodeId, v, false));
        }
        if (id >= FIELD_ANCHOR_X && id <= FIELD_ANCHOR_Z) return rootField(id, selectedAnchorRoot());
        if (id == FIELD_DOOR_DURATION || id == FIELD_COUPLER_MAX_EXT) {
            return rootField(id, findTopRoot(selectedCollisionBoxId != null ? selectedCollisionOwnerRootId : selectedNodeId));
        }
        if (selectedCollisionBoxId != null) return boxField(id, false);
        if (isEditingDoorHinge()) return hingeField(id);
        if (isEditingCouplerHandle()) return couplerField(id);
        if (selectedKeyframeIndex >= 0) return frameField(id);
        Node n = findNode(selectedNodeId);
        return n == null ? WorkbenchField.NONE : WorkbenchField.transform(id, n, next -> applyTransform(n, next));
    }

    private WorkbenchField boxField(int id, boolean translate) {
        Node owner = findNode(selectedCollisionOwnerRootId);
        CollisionBox box = findCollisionBoxIn(owner, selectedCollisionBoxId);
        if (box == null) return WorkbenchField.NONE;
        Consumer<CollisionBox> edit = next -> {
            if (!owner.locked() && !next.equals(findCollisionBox(owner.id(), box.id()))) {
                updateCollisionBox(owner.id(), next);
            }
        };
        // For relative motion, translate the original endpoints without rounding through centre and size.
        if (translate) return WorkbenchField.axis(id - FIELD_POS_X, 0, 0, 0,
                (x, y, z) -> edit.accept(box.translated(x, y, z)));
        return WorkbenchField.box(id, box, edit);
    }

    private WorkbenchField rootField(int id, Node root) {
        if (id == FIELD_DOOR_DURATION) {
            if (root == null) return WorkbenchField.readOnly(20f);
            return new WorkbenchField(root.doorDurationTicks(), v -> {
                Node next = root.withDoorDurationTicks(Math.round(v));
                if (next.doorDurationTicks() != root.doorDurationTicks()) replaceNode(root.id(), next);
            });
        }
        if (id == FIELD_COUPLER_MAX_EXT) {
            if (root == null || root.couplerSpec() == null) return WorkbenchField.readOnly(CouplerSpec.DEFAULT_MAX_EXTENSION);
            return new WorkbenchField(root.couplerSpec().maxExtension(), v -> setCouplerMaxExtension(root.id(), v, false));
        }
        if (root == null) return WorkbenchField.NONE;
        var tag = root.anchorTag();
        return WorkbenchField.axis(id - FIELD_ANCHOR_X, tag.offsetX(), tag.offsetY(), tag.offsetZ(),
                (x, y, z) -> setRootAnchorOffset(root.id(), Math.round(x), Math.round(y), Math.round(z), false));
    }

    private WorkbenchField hingeField(int id) {
        Node root = findTopRoot(selectedDoorHingeRootId);
        float[] h = root.doorHingeLocalPos();
        return WorkbenchField.axis(id - FIELD_POS_X, h[0], h[1], h[2],
                (x, y, z) -> applyTransform(root, root.withMovedDoorHinge(x, y, z)));
    }

    private WorkbenchField couplerField(int id) {
        int axis = id - FIELD_POS_X;
        Node root = findTopRoot(selectedCouplerHandleRootId);
        CouplerSpec spec = root.couplerSpec();
        if (selectedCouplerHandleKind == CouplerHandleKind.PIVOT) {
            return WorkbenchField.axis(axis, spec.pivotX(), spec.pivotY(), spec.pivotZ(),
                    (x, y, z) -> applyTransform(root, root.withCouplerSpec(spec.withPivot(x, y, z))));
        }
        return WorkbenchField.axis(axis, spec.contactX(), spec.contactY(), spec.contactZ(),
                (x, y, z) -> applyTransform(root, root.withCouplerSpec(spec.withContact(x, y, z))));
    }

    private void applyTransform(Node original, Node changed) {
        if (!original.locked() && !changed.equals(findNode(original.id()))) replaceNode(original.id(), changed);
    }

    private WorkbenchField frameField(int id) {
        Node root = findTopRoot(selectedNodeId);
        int index = selectedKeyframeIndex;
        if (root == null || index >= root.doorKeyframes().size()) return WorkbenchField.NONE;
        Keyframe frame = root.doorKeyframes().get(index);
        return WorkbenchField.keyframe(id, frame, next -> {
            if (root.locked() || frame.equals(next)) return;
            replaceDoorKeyframe(root.id(), index, next);
            if (id == FIELD_KEYFRAME_TIME) doorPreviewProgress = next.time();
        });
    }

    // ==================== 64-Step Undo / Redo ====================

    // A timing edit can move a key across its neighbours. Restore the cursor only while
    // the same door is being edited, so undo never reopens an unrelated selection.
    private record HistoryStep(SceneConfig scene, AnchorOrientation orientation, String nodeId, int keyframe) {}

    private HistoryStep checkpoint(SceneConfig scene) {
        return new HistoryStep(scene, sourceOrientation, selectedNodeId, selectedKeyframeIndex);
    }

    public void pushUndoSnapshot(SceneConfig snapshot) {
        if (isEditingDrag()) finishEditingDrag();
        if (snapshot != null) remember(checkpoint(snapshot));
    }

    private void remember(HistoryStep step) {
        undoStack.push(step);
        if (undoStack.size() > MAX_UNDO_STEPS) undoStack.removeLast();
        redoStack.clear();
    }

    public boolean undo() {
        return restore(undoStack, redoStack);
    }

    public boolean redo() {
        return restore(redoStack, undoStack);
    }

    private boolean restore(Deque<HistoryStep> source, Deque<HistoryStep> destination) {
        dismissOutlinerContextMenu();
        if (isEditingDrag()) finishEditingDrag();
        if (source.isEmpty()) return false;
        cancelActiveField();
        destination.push(checkpoint(draft));
        HistoryStep step = source.pop();
        sourceOrientation = step.orientation();
        setDraft(step.scene());
        pruneMissingSelections();
        if (selectedCollisionBoxId != null && findCollisionBox(selectedCollisionOwnerRootId, selectedCollisionBoxId) == null) {
            clearHandleSelection();
        }
        if (!isEditingDoorHinge()) selectedDoorHingeRootId = null;
        if (!isEditingCouplerHandle()) {
            selectedCouplerHandleRootId = null;
            selectedCouplerHandleKind = CouplerHandleKind.NONE;
        }
        if (selectedKeyframeIndex >= 0) {
            Node door = findTopRoot(selectedNodeId);
            if (Objects.equals(step.nodeId(), selectedNodeId)) selectedKeyframeIndex = step.keyframe();
            if (door == null || !door.isDoor() || selectedKeyframeIndex >= door.doorKeyframes().size()) {
                selectedKeyframeIndex = -1;
            }
            if (selectedKeyframeIndex >= 0) doorPreviewProgress = door.doorKeyframes().get(selectedKeyframeIndex).time();
        }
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
        return pickObjectByRay(rayOrig, rayDir, worldCoords, false, false, meshLookup);
    }

    /**
     * Picks the nearest visible mesh node, enabled collision box, folding hinge, or coupler handle.
     * Supports two-mode 3D multi-select: Ctrl toggles hit node in/out of selection; Shift adds hit node.
     */
    public boolean pickObjectByRay(double[] rayOrig, double[] rayDir, boolean worldCoords,
                                   boolean ctrlDown, boolean shiftDown,
                                   Function<String, WorkbenchMeshData> meshLookup) {
        WorkbenchPick.Hit hit = WorkbenchPick.nearest(draft, doorPreviewProgress(),
                worldCoords ? anchorCenter() : Vec.ZERO, rayOrig, rayDir, meshLookup);
        if (hit == null) return false;
        String id = hit.nodeId();
        switch (hit.kind()) {
            case PIVOT -> {
                selectCouplerPivot(id);
                revealInOutliner("coupler_pivot:" + id, id);
            }
            case CONTACT -> {
                selectCouplerContact(id);
                revealInOutliner("coupler_contact:" + id, id);
            }
            case HINGE -> {
                editDoorHinge(id);
                revealInOutliner("hinge:" + id, id);
            }
            case BOX -> {
                selectCollisionBox(id, hit.boxId());
                revealInOutliner(hit.boxId(), id);
            }
            case MESH -> selectPickedNode(id, ctrlDown, shiftDown);
        }
        return true;
    }

    private void selectPickedNode(String id, boolean ctrlDown, boolean shiftDown) {
        if (ctrlDown || shiftDown) {
            clearHandleSelection();
            selectedKeyframeIndex = -1;
            if (shiftDown) addNodeToSelection(id);
            else toggleNodeInSelection(id);
        } else {
            selectNode(id);
        }
        if (selectedNodeIds.contains(id)) revealInOutliner(id, findParentId(id));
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
            boolean isFoldingDoor = root.nodeType() == NodeType.DOOR
                    && root.doorPreset().motionType() == DoorMotionType.FOLDING;
            boolean isCoupler = root.nodeType() == NodeType.COUPLER;
            boolean hasKids = !root.children().isEmpty() || !root.collisionBoxes().isEmpty() || isFoldingDoor || isCoupler;
            boolean isCube = !root.group() && Node.BUILTIN_CUBE_HASH.equals(root.meshHash());
            out.add(new OutlinerRow(root.id(), root.id(), root.name(), 0,
                    root.group(), isCube, false, true, root.nodeType(), root.visible(), root.locked(),
                    hasKids, false, false, root.renderLayer(), false, false, root.lampSpec().mode()));
            if (!collapsedGroups.contains(root.id())) {
                if (isFoldingDoor) {
                    out.add(new OutlinerRow("hinge:" + root.id(), root.id(), "门轴", 1,
                            false, false, false, false, root.nodeType(), true, false, false, false, true,
                            RenderLayer.AUTO, false, false, LampMode.OFF));
                }
                if (isCoupler) {
                    out.add(new OutlinerRow("coupler_pivot:" + root.id(), root.id(), "车钩轴", 1,
                            false, false, false, false, root.nodeType(), true, false, false, false, false,
                            RenderLayer.AUTO, true, false, LampMode.OFF));
                    out.add(new OutlinerRow("coupler_contact:" + root.id(), root.id(), "接触面", 1,
                            false, false, false, false, root.nodeType(), true, false, false, false, false,
                            RenderLayer.AUTO, false, true, LampMode.OFF));
                }
                for (Node ch : root.children()) {
                    appendOutlinerChildRows(ch, root.id(), root.nodeType(), 1, out);
                }
                for (CollisionBox cb : root.collisionBoxes()) {
                    out.add(new OutlinerRow(cb.id(), root.id(), cb.name(), 1,
                            false, false, true, false, root.nodeType(), cb.enabled(), false, false, false, false,
                            RenderLayer.AUTO, false, false, LampMode.OFF));
                }
            }
        }
        return List.copyOf(out);
    }

    private void appendOutlinerChildRows(Node node, String topRootId, NodeType topType, int depth, List<OutlinerRow> out) {
        boolean hasKids = !node.children().isEmpty() || !node.collisionBoxes().isEmpty();
        boolean isCube = !node.group() && Node.BUILTIN_CUBE_HASH.equals(node.meshHash());
        out.add(new OutlinerRow(node.id(), topRootId, node.name(), depth,
                node.group(), isCube, false, false, NodeType.STATIC, node.visible(), node.locked(),
                hasKids, false, false, node.renderLayer(), false, false, node.lampSpec().mode()));
        if (hasKids && !collapsedGroups.contains(node.id())) {
            for (Node ch : node.children()) {
                appendOutlinerChildRows(ch, topRootId, topType, depth + 1, out);
            }
            for (CollisionBox cb : node.collisionBoxes()) {
                out.add(new OutlinerRow(cb.id(), node.id(), cb.name(), depth + 1,
                        false, false, true, false, topType, cb.enabled(), false, false, false, false,
                        RenderLayer.AUTO, false, false, LampMode.OFF));
            }
        }
    }

    private WorkbenchTree.Path path(String id) {
        if (id == null) return null;
        if (nodeIndex == null) nodeIndex = new WorkbenchTree.Index(draft.roots());
        return nodeIndex.path(id);
    }

    public Node findNode(String id) {
        var location = path(id);
        return location == null ? null : location.resolve(draft.roots());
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
        var location = path(nodeId);
        return location == null ? null : draft.roots().get(location.rootSlot());
    }

    public boolean isTopRoot(String nodeId) {
        var location = path(nodeId);
        return location != null && location.parent() == null;
    }

    /** Returns the immediate parent node ID of {@code nodeId}, or {@code null} if top-level or not found. */
    public String findParentId(String nodeId) {
        var location = path(nodeId);
        return location == null ? null : location.parentId();
    }

    /** Returns {@code true} if {@code candidateId} is strictly inside the subtree of {@code ancestorId}. */
    public boolean isDescendantOf(String candidateId, String ancestorId) {
        var location = path(candidateId);
        return location != null && !candidateId.equals(ancestorId) && location.below(ancestorId);
    }

    /** Returns depth of {@code nodeId} (0 for top-level roots, -1 if not found). */
    public int nodeDepth(String nodeId) {
        var location = path(nodeId);
        return location == null ? -1 : location.depth();
    }

    /** Returns the index of {@code nodeId} inside {@code parentId}'s children (or {@code draft.roots()} if null). */
    public int siblingIndex(String parentId, String nodeId) {
        var location = path(nodeId);
        return location != null && Objects.equals(location.parentId(), parentId) ? location.slot() : -1;
    }

    public CollisionBox findCollisionBox(String rootId, String boxId) {
        return findCollisionBoxIn(findNode(rootId), boxId);
    }

    // ==================== World / Local Matrices, Gizmo Origin & Bounds ====================

    public Vec activeGizmoWorldOrigin() {
        return activeGizmoWorldOrigin(null);
    }

    /**
     * Returns the 3D gizmo anchor point in world coordinates:
     * collision box center, folding door hinge, coupler pivot/contact, or selected node/group visual AABB center
     * (falling back to transformed pivot when a group has no mesh bounds).
     */
    public Vec activeGizmoWorldOrigin(Function<String, WorkbenchMeshData> meshLookup) {
        Vec local = activeGizmoLocalOrigin(meshLookup);
        return local == null ? null : anchorCenter().add(local);
    }

    Vec anchorCenter() {
        return new Vec(anchorPos.x() + 0.5, anchorPos.y(), anchorPos.z() + 0.5);
    }

    public Vec activeGizmoLocalOrigin() {
        return activeGizmoLocalOrigin(null);
    }

    public Vec activeGizmoLocalOrigin(Function<String, WorkbenchMeshData> meshLookup) {
        return gizmoOriginForSelection(selectedLocalBounds(meshLookup));
    }

    Vec gizmoOriginForSelection(float[] localBounds) {
        if (selectedCollisionBoxId != null) {
            CollisionBox cb = findCollisionBox(selectedCollisionOwnerRootId, selectedCollisionBoxId);
            if (cb != null) {
                Node top = findTopRoot(selectedCollisionOwnerRootId);
                CollisionBox placed = (top != null && top.nodeType() == NodeType.DOOR)
                        ? cb.transformedByRootAnim(top.doorAnimationMatrix(doorPreviewProgress()))
                        : cb;
                return new Vec(placed.centerX() - 0.5, placed.centerY(), placed.centerZ() - 0.5);
            }
        }
        if (isEditingDoorHinge()) {
            Node top = findTopRoot(selectedDoorHingeRootId);
            if (top != null) {
                float[] h = top.doorHingeLocalPos();
                return new Vec(h[0], h[1], h[2]);
            }
        }
        if (isEditingCouplerHandle()) {
            Node top = findTopRoot(selectedCouplerHandleRootId);
            if (top != null && top.nodeType() == NodeType.COUPLER && top.couplerSpec() != null) {
                CouplerSpec cs = top.couplerSpec();
                return selectedCouplerHandleKind == CouplerHandleKind.PIVOT
                        ? new Vec(cs.pivotX(), cs.pivotY(), cs.pivotZ())
                        : new Vec(cs.contactX(), cs.contactY(), cs.contactZ());
            }
        }
        if (localBounds != null) return WorkbenchBounds.center(localBounds);
        if (selectedNodeIds.isEmpty() && selectedNodeId == null) return null;
        return selectedPivot();
    }

    private Vec selectedPivot() {
        List<Node> tops = effectiveSelectedTopNodes();
        if (tops.size() > 1) {
            double sx = 0.0, sy = 0.0, sz = 0.0;
            int cnt = 0;
            for (Node n : tops) {
                Mat4 m = localMatrixOfNode(n.id());
                if (m != null) {
                    Vec p = m.transformPosition(new Vec(n.pivotX(), n.pivotY(), n.pivotZ()));
                    sx += p.x(); sy += p.y(); sz += p.z();
                    cnt++;
                }
            }
            if (cnt > 0) return new Vec(sx / cnt, sy / cnt, sz / cnt);
        }
        if (selectedNodeId == null) return null;
        Mat4 m = localMatrixOfNode(selectedNodeId);
        if (m == null) return null;
        Node n = findNode(selectedNodeId);
        if (n == null) return null;
        return m.transformPosition(new Vec(n.pivotX(), n.pivotY(), n.pivotZ()));
    }

    /**
     * Returns the 3×3 orthonormal orientation basis for the active 3D Gizmo:
     * {@link Mat4#IDENTITY} in {@link TransformSpace#WORLD} mode (and for collision boxes, hinges, coupler handles,
     * or door keyframes), or the selected node's orthonormalized world rotation in {@link TransformSpace#LOCAL} mode.
     */
    public Mat4 activeGizmoBasis() {
        if (transformSpace == TransformSpace.WORLD
                || selectedCollisionBoxId != null
                || isEditingDoorHinge()
                || isEditingCouplerHandle()
                || selectedKeyframeIndex >= 0
                || selectedNodeId == null) {
            return Mat4.IDENTITY;
        }
        Mat4 m = localMatrixOfNode(selectedNodeId);
        return m != null ? Node.orthonormalLinear(m) : Mat4.IDENTITY;
    }

    /** Bind-pose local matrix of {@code targetId} (ignores door preview animation). */
    public Mat4 bindLocalMatrixOfNode(String targetId) {
        return nodeMatrix(targetId, Frame.BIND, false);
    }

    /** Bind-pose parent local matrix of {@code targetId} (ignores door preview animation). */
    public Mat4 bindParentLocalMatrixOfNode(String targetId) {
        return nodeMatrix(targetId, Frame.BIND, true);
    }

    /**
     * Computes the tight bind-pose anchor-center local AABB {@code [minX, minY, minZ, maxX, maxY, maxZ]}
     * of {@code target} (including all descendants), or {@code null} when the subtree contains no mesh geometry.
     */
    public float[] localBoundsOfNode(Node target, Function<String, WorkbenchMeshData> meshLookup) {
        if (target == null) return null;
        Mat4 parentBind = bindParentLocalMatrixOfNode(target.id());
        if (parentBind == null) parentBind = Mat4.IDENTITY;
        float[] acc = WorkbenchBounds.empty();
        WorkbenchBounds.accumulate(target, parentBind, acc, meshLookup, false);
        return Float.isFinite(acc[0]) ? acc : null;
    }

    private Node reparentNodePreservingWorldTransform(Node dragged, String targetParentId) {
        if (dragged == null) return null;
        Mat4 mWorld = bindLocalMatrixOfNode(dragged.id());
        if (mWorld == null) return dragged;
        Mat4 mNewParent = targetParentId == null ? Mat4.IDENTITY : bindLocalMatrixOfNode(targetParentId);
        if (mNewParent == null) mNewParent = Mat4.IDENTITY;
        Mat4 mLocalNext = Node.safeInvertAffine(mNewParent).mul(mWorld);
        float[] trs = Node.decomposeLocalTransform(mLocalNext, dragged.pivotX(), dragged.pivotY(), dragged.pivotZ());
        return dragged.withTrs(trs[0], trs[1], trs[2], trs[3], trs[4], trs[5], trs[6], trs[7], trs[8]);
    }

    private static CollisionBox findCollisionBoxIn(Node owner, String boxId) {
        if (owner == null || boxId == null) return null;
        for (CollisionBox cb : owner.collisionBoxes()) {
            if (cb.id().equals(boxId)) return cb;
        }
        return null;
    }

    private static SceneConfig replaceNodeInScene(SceneConfig scene, String id, Node replacement) {
        return scene.withRoots(replaceInList(scene.roots(), id, replacement));
    }

    public float[] selectedWorldBounds(Function<String, WorkbenchMeshData> meshLookup) {
        return selectionBounds(meshLookup, Frame.WORLD);
    }

    public float[] selectedLocalBounds(Function<String, WorkbenchMeshData> meshLookup) {
        return selectionBounds(meshLookup, Frame.LOCAL);
    }

    private float[] selectionBounds(Function<String, WorkbenchMeshData> meshLookup, Frame frame) {
        if (selectedCollisionBoxId != null || isEditingDoorHinge() || isEditingCouplerHandle()) return null;
        List<Node> targets = effectiveSelectedTopNodes();
        if (targets.isEmpty() && selectedNodeId != null) {
            Node single = findNode(selectedNodeId);
            if (single != null) targets = List.of(single);
        }
        if (targets.isEmpty()) return null;
        float[] acc = WorkbenchBounds.empty();
        for (Node node : targets) {
            Mat4 parent = nodeMatrix(node.id(), frame, true);
            if (parent != null) WorkbenchBounds.accumulate(node, parent, acc, meshLookup, false);
        }
        return Float.isFinite(acc[0]) ? acc : null;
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
        return nodeMatrix(targetId, Frame.WORLD, false);
    }

    public Mat4 parentWorldMatrixOfNode(String targetId) {
        return nodeMatrix(targetId, Frame.WORLD, true);
    }

    public Mat4 localMatrixOfNode(String targetId) {
        return nodeMatrix(targetId, Frame.LOCAL, false);
    }

    public Mat4 parentLocalMatrixOfNode(String targetId) {
        return nodeMatrix(targetId, Frame.LOCAL, true);
    }

    private enum Frame { BIND, LOCAL, WORLD }

    private Mat4 nodeMatrix(String id, Frame frame, boolean parent) {
        WorkbenchTree.Path target = path(id);
        if (target == null) return null;
        List<Node> roots = draft.roots();
        Node root = roots.get(target.rootSlot());
        Mat4 base = switch (frame) {
            case BIND -> Mat4.IDENTITY;
            case LOCAL -> rootBaseLocalMatrix(root);
            case WORLD -> rootBaseWorldMatrix(root);
        };
        WorkbenchTree.Path route = parent ? target.parent() : target;
        return route == null ? base : route.matrix(roots, base);
    }

    public static float[] transformedMeshBounds(Node node, Mat4 mat, Function<String, WorkbenchMeshData> meshLookup) {
        return WorkbenchBounds.mesh(node, mat, meshLookup);
    }

    // ==================== Internal Mutation Helpers ====================

    private void setDraft(SceneConfig next) {
        if (next == null) next = SceneConfig.EMPTY;
        if (nodeIndex != null && !WorkbenchTree.samePaths(draft.roots(), next.roots())) nodeIndex = null;
        this.draft = next;
        this.draftRevision++;
    }

    private void updateCollisionBox(String rootId, CollisionBox updated) {
        Node r = findNode(rootId);
        if (r == null) return;
        List<CollisionBox> next = new ArrayList<>(r.collisionBoxes().size());
        for (CollisionBox cb : r.collisionBoxes()) {
            next.add(cb.id().equals(updated.id()) ? updated : cb);
        }
        replaceNode(rootId, r.withCollisionBoxes(next));
    }

    private void replaceNode(String id, Node replacement) {
        setDraft(replaceNodeInScene(draft, id, replacement));
    }

    private static List<Node> replaceInList(List<Node> list, String id, Node rep) {
        return WorkbenchTree.edit(list, node -> node.id().equals(id) ? rep : node);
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
