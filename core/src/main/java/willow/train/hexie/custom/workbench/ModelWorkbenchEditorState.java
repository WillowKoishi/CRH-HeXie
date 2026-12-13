package willow.train.hexie.custom.workbench;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.LongSupplier;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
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
    private SceneConfig draft;
    private long draftRevision = 1L;
    private boolean closeConfirmOpen = false;
    private final Deque<SceneConfig> undoStack = new ArrayDeque<>();
    private final Deque<SceneConfig> redoStack = new ArrayDeque<>();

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
    private int activeGizmoAxis = ModelWorkbenchGizmoEngine.AXIS_NONE;
    private double dragStartX;
    private double dragStartY;
    private double lastMouseX;
    private double lastMouseY;
    private boolean draggedEnough = false;
    private SceneConfig dragStartDraft = null;
    private float gizmoDragAccum = 0.0f;
    private Vec gizmoDragStartLocalOrigin = null;
    private Mat4 gizmoDragStartBasis = null;

    // Outliner scrollbar drag state (#7)
    private int outlinerScrollbarTrackTopY = 0;
    private int outlinerScrollbarTrackH = 1;
    private double outlinerScrollbarGrabOffset = 0.0;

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

    // Outliner right-click context menu state
    private String outlinerContextMenuNodeId = null;
    private double outlinerContextMenuX = 0.0;
    private double outlinerContextMenuY = 0.0;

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
    public long draftRevision() { return draftRevision; }
    public boolean hasUnsavedChanges() { return !Objects.equals(draft, initialDraft); }
    public boolean isCloseConfirmOpen() { return closeConfirmOpen; }

    public void openCloseConfirm() {
        if (dragKind == DragKind.GIZMO || dragKind == DragKind.SCRUB_FIELD
                || dragKind == DragKind.GLASS_OPACITY_SLIDER || dragKind == DragKind.LAMP_INTENSITY_SLIDER) {
            if (dragStartDraft != null && dragStartDraft != draft) {
                pushUndoSnapshot(dragStartDraft);
            }
            activeGizmoAxis = ModelWorkbenchGizmoEngine.AXIS_NONE;
            scrubFieldId = -1;
            dragStartDraft = null;
            gizmoDragAccum = 0.0f;
            gizmoDragStartLocalOrigin = null;
            gizmoDragStartBasis = null;
        } else if (dragKind == DragKind.OUTLINER_DRAG) {
            draggedOutlinerRow = null;
            outlinerDragActive = false;
            outlinerDropTarget = null;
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
        draggedOutlinerRow = null;
        outlinerDragActive = false;
        outlinerDropTarget = null;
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
        return (isEditingDoorHinge() || isEditingCouplerHandle()) ? ToolMode.MOVE : toolMode;
    }
    public void setToolMode(ToolMode mode) { this.toolMode = mode != null ? mode : ToolMode.MOVE; }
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
        List<Node> out = new ArrayList<>(selectedNodeIds.size());
        for (String id : selectedNodeIds) {
            Node n = findNodeInList(scene.roots(), id);
            if (n == null) continue;
            boolean ancestorSelected = false;
            String cur = findParentIdInList(scene.roots(), null, id);
            int guard = 0;
            while (cur != null && guard++ <= Node.MAX_DEPTH + 1) {
                if (selectedNodeIds.contains(cur)) {
                    ancestorSelected = true;
                    break;
                }
                cur = findParentIdInList(scene.roots(), null, cur);
            }
            if (!ancestorSelected) {
                out.add(n);
            }
        }
        return out;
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
        this.dragStartDraft = this.draft;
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
        this.dragStartDraft = this.draft;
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

    /**
     * Computes Outliner scrollbar thumb geometry {@code {thumbY, thumbH, maxScroll}} matching
     * {@code AquaTheme.drawVerticalScrollbar}, or {@code null} when no scrolling is needed.
     */
    public int[] computeOutlinerScrollbarThumb(int trackTopY, int trackH) {
        List<OutlinerRow> rows = outlinerRows();
        int visibleRows = Math.max(1, (outlinerBottomY - outlinerTopY) / ROW_H);
        int maxScroll = Math.max(0, rows.size() - visibleRows);
        if (maxScroll <= 0 || trackH <= 0 || rows.isEmpty()) return null;
        int clampedScroll = Math.max(0, Math.min(maxScroll, outlinerScroll));
        int thumbH = Math.max(16, Math.min(trackH, (trackH * visibleRows) / rows.size()));
        int usableH = Math.max(0, trackH - thumbH);
        int thumbOff = (int) Math.round((double) usableH * clampedScroll / maxScroll);
        return new int[]{trackTopY + thumbOff, thumbH, maxScroll};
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
        List<OutlinerRow> rows = outlinerRows();
        int visibleRows = Math.max(1, (outlinerBottomY - outlinerTopY) / ROW_H);
        int maxScroll = Math.max(0, rows.size() - visibleRows);
        if (maxScroll <= 0 || rows.isEmpty()) {
            this.outlinerScroll = 0;
            return;
        }
        int thumbH = Math.max(16, Math.min(outlinerScrollbarTrackH, (outlinerScrollbarTrackH * visibleRows) / rows.size()));
        int usableH = Math.max(1, outlinerScrollbarTrackH - thumbH);
        double thumbTop = my - outlinerScrollbarGrabOffset;
        double frac = clamp01((float) ((thumbTop - outlinerScrollbarTrackTopY) / usableH));
        this.outlinerScroll = Math.max(0, Math.min(maxScroll, (int) Math.round(frac * maxScroll)));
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
        int visibleRows = Math.max(1, (outlinerBottomY - outlinerTopY) / ROW_H);
        int maxScroll = Math.max(0, rows.size() - visibleRows);
        if (idx < outlinerScroll || idx >= outlinerScroll + visibleRows) {
            outlinerScroll = Math.max(0, Math.min(maxScroll, idx - visibleRows / 2));
        } else {
            outlinerScroll = Math.max(0, Math.min(maxScroll, outlinerScroll));
        }
        return true;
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
        beginGizmoDrag(mx, my, axis, null);
    }

    public void beginGizmoDrag(double mx, double my, int axis, Function<String, WorkbenchMeshData> meshLookup) {
        beginPointerAt(mx, my);
        this.activeGizmoAxis = axis;
        this.dragStartDraft = this.draft;
        this.gizmoDragAccum = 0.0f;
        this.gizmoDragStartLocalOrigin = activeGizmoLocalOrigin(meshLookup);
        this.gizmoDragStartBasis = activeGizmoBasis();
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
        if (row == null || row.isVirtualHandle()) return;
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
        if (dragKind == DragKind.GIZMO) {
            if (dragStartDraft != null && dragStartDraft != draft) {
                pushUndoSnapshot(dragStartDraft);
            }
            activeGizmoAxis = ModelWorkbenchGizmoEngine.AXIS_NONE;
            dragStartDraft = null;
            gizmoDragAccum = 0.0f;
            gizmoDragStartLocalOrigin = null;
            gizmoDragStartBasis = null;
        } else if (dragKind == DragKind.SCRUB_FIELD) {
            if (!draggedEnough && scrubFieldId >= 0) {
                activeFieldId = scrubFieldId;
                fieldText = formatNum(scrubStartVal);
            } else if (dragStartDraft != null && dragStartDraft != draft) {
                pushUndoSnapshot(dragStartDraft);
            }
            scrubFieldId = -1;
            dragStartDraft = null;
        } else if (dragKind == DragKind.GLASS_OPACITY_SLIDER || dragKind == DragKind.LAMP_INTENSITY_SLIDER) {
            if (dragStartDraft != null && dragStartDraft != draft) {
                pushUndoSnapshot(dragStartDraft);
            }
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
        if (gizmoEngine == null || activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_NONE) return;
        if (gizmoDragStartLocalOrigin == null) {
            gizmoDragStartLocalOrigin = activeGizmoLocalOrigin(meshLookup);
        }
        if (gizmoDragStartBasis == null) {
            gizmoDragStartBasis = activeGizmoBasis();
        }
        if (gizmoDragStartLocalOrigin == null) return;
        Vec origin = worldCoords
                ? new Vec(anchorPos.x() + 0.5 + gizmoDragStartLocalOrigin.x(),
                        anchorPos.y() + gizmoDragStartLocalOrigin.y(),
                        anchorPos.z() + 0.5 + gizmoDragStartLocalOrigin.z())
                : gizmoDragStartLocalOrigin;
        Vec axisDir = gizmoAxisDir(gizmoDragStartBasis, activeGizmoAxis);
        ToolMode effectiveMode = activeGizmoToolMode();
        if (effectiveMode == ToolMode.ROTATE && selectedCollisionBoxId == null
                && !isEditingDoorHinge() && !isEditingCouplerHandle()) {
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

    /** Direct pure-Java cumulative snapped gizmo drag step from {@link #dragStartDraft}. */
    public void applyGizmoDragDelta(float rawAxisDelta, float rawAngleDegDelta, boolean ctrlDown, boolean shiftDown) {
        if (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_NONE) return;
        if (!Float.isFinite(rawAxisDelta) || !Float.isFinite(rawAngleDegDelta)) return;

        SceneConfig baseDraft = dragStartDraft != null ? dragStartDraft : draft;
        if (gizmoDragStartBasis == null) {
            gizmoDragStartBasis = activeGizmoBasis();
        }
        if (gizmoDragStartLocalOrigin == null) {
            gizmoDragStartLocalOrigin = activeGizmoLocalOrigin(null);
        }

        ToolMode effectiveMode = activeGizmoToolMode();
        boolean isRotateDrag = effectiveMode == ToolMode.ROTATE
                && selectedCollisionBoxId == null
                && !isEditingDoorHinge()
                && !isEditingCouplerHandle();

        if (isRotateDrag) {
            gizmoDragAccum += rawAngleDegDelta;
        } else {
            gizmoDragAccum += rawAxisDelta;
        }

        if (isEditingDoorHinge()) {
            Node top = findTopRootIn(baseDraft, selectedDoorHingeRootId);
            if (top != null && !top.locked()) {
                float snapped = snapValue(gizmoDragAccum, linearSnapStep(ctrlDown, shiftDown));
                float[] h = top.doorHingeLocalPos();
                float nx = h[0] + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_X ? snapped : 0f);
                float ny = h[1] + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Y ? snapped : 0f);
                float nz = h[2] + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Z ? snapped : 0f);
                setDraft(replaceNodeInScene(baseDraft, top.id(), top.withMovedDoorHinge(nx, ny, nz)));
            }
            return;
        }

        if (isEditingCouplerHandle()) {
            Node top = findTopRootIn(baseDraft, selectedCouplerHandleRootId);
            if (top != null && !top.locked() && top.nodeType() == NodeType.COUPLER && top.couplerSpec() != null) {
                float snapped = snapValue(gizmoDragAccum, linearSnapStep(ctrlDown, shiftDown));
                CouplerSpec cs = top.couplerSpec();
                float dx = activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_X ? snapped : 0f;
                float dy = activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Y ? snapped : 0f;
                float dz = activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Z ? snapped : 0f;
                CouplerSpec nextCs = (selectedCouplerHandleKind == CouplerHandleKind.PIVOT)
                        ? cs.withPivot(cs.pivotX() + dx, cs.pivotY() + dy, cs.pivotZ() + dz)
                        : cs.withContact(cs.contactX() + dx, cs.contactY() + dy, cs.contactZ() + dz);
                setDraft(replaceNodeInScene(baseDraft, top.id(), top.withCouplerSpec(nextCs)));
            }
            return;
        }

        if (selectedCollisionBoxId != null) {
            Node owner = findNodeInList(baseDraft.roots(), selectedCollisionOwnerRootId);
            CollisionBox cb = findCollisionBoxIn(owner, selectedCollisionBoxId);
            if (owner == null || cb == null) return;
            float snapped = snapValue(gizmoDragAccum, linearSnapStep(ctrlDown, shiftDown));
            CollisionBox nextCb;
            if (toolMode == ToolMode.SCALE) {
                float sx = cb.sizeX() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_X ? snapped * 2f : 0f);
                float sy = cb.sizeY() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Y ? snapped * 2f : 0f);
                float sz = cb.sizeZ() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Z ? snapped * 2f : 0f);
                nextCb = cb.withSize(
                        Math.max(MIN_COLLISION_BOX_EDIT_SIZE, sx),
                        Math.max(MIN_COLLISION_BOX_EDIT_SIZE, sy),
                        Math.max(MIN_COLLISION_BOX_EDIT_SIZE, sz));
            } else {
                nextCb = cb.translated(
                        activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_X ? snapped : 0f,
                        activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Y ? snapped : 0f,
                        activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Z ? snapped : 0f);
            }
            List<CollisionBox> nextBoxes = new ArrayList<>(owner.collisionBoxes().size());
            for (CollisionBox b : owner.collisionBoxes()) {
                nextBoxes.add(b.id().equals(nextCb.id()) ? nextCb : b);
            }
            setDraft(replaceNodeInScene(baseDraft, owner.id(), owner.withCollisionBoxes(nextBoxes)));
            return;
        }

        if (selectedKeyframeIndex >= 0) {
            Node top = findTopRootIn(baseDraft, selectedNodeId);
            if (top != null && top.nodeType() == NodeType.DOOR
                    && selectedKeyframeIndex < top.doorKeyframes().size()) {
                Keyframe kf = top.doorKeyframes().get(selectedKeyframeIndex);
                Keyframe next;
                if (toolMode == ToolMode.ROTATE) {
                    float snappedDeg = snapValue(gizmoDragAccum, rotationSnapStep(ctrlDown, shiftDown));
                    next = kf.withRot(
                            kf.rotX() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_X ? snappedDeg : 0f),
                            kf.rotY() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Y ? snappedDeg : 0f),
                            kf.rotZ() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Z ? snappedDeg : 0f));
                } else {
                    float snapped = snapValue(gizmoDragAccum, linearSnapStep(ctrlDown, shiftDown));
                    next = kf.withPos(
                            kf.posX() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_X ? snapped : 0f),
                            kf.posY() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Y ? snapped : 0f),
                            kf.posZ() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Z ? snapped : 0f));
                }
                Node updated = top.withUpdatedDoorKeyframe(selectedKeyframeIndex, next);
                setDraft(replaceNodeInScene(baseDraft, top.id(), updated));
                int newIdx = updated.doorKeyframes().indexOf(next);
                if (newIdx >= 0) selectedKeyframeIndex = newIdx;
            }
            return;
        }

        List<Node> targets = effectiveSelectedTopNodesIn(baseDraft);
        if (targets.isEmpty() && selectedNodeId != null) {
            Node single = findNodeInList(baseDraft.roots(), selectedNodeId);
            if (single != null) targets = List.of(single);
        }
        if (targets.isEmpty()) return;

        Vec axisDir = gizmoAxisDir(gizmoDragStartBasis, activeGizmoAxis);
        float snappedLinear = snapValue(gizmoDragAccum, linearSnapStep(ctrlDown, shiftDown));
        float snappedDeg = snapValue(gizmoDragAccum, rotationSnapStep(ctrlDown, shiftDown));
        float[] axis3 = {(float) axisDir.x(), (float) axisDir.y(), (float) axisDir.z()};

        SceneConfig working = baseDraft;
        boolean changed = false;
        for (Node n : targets) {
            if (n.locked()) continue;
            Mat4 startParentLocal = parentLocalMatrixOfNodeIn(baseDraft, n.id());
            if (startParentLocal == null) startParentLocal = Mat4.IDENTITY;
            Node next = switch (toolMode) {
                case MOVE -> {
                    Vec worldMove = new Vec(axisDir.x() * snappedLinear, axisDir.y() * snappedLinear, axisDir.z() * snappedLinear);
                    Vec localMove = safeInvertAffine(startParentLocal).transformDirection(worldMove);
                    yield n.withPos(
                            n.posX() + (float) localMove.x(),
                            n.posY() + (float) localMove.y(),
                            n.posZ() + (float) localMove.z());
                }
                case SCALE -> n.withScale(
                        n.scaleX() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_X ? snappedLinear : 0f),
                        n.scaleY() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Y ? snappedLinear : 0f),
                        n.scaleZ() + (activeGizmoAxis == ModelWorkbenchGizmoEngine.AXIS_Z ? snappedLinear : 0f));
                case ROTATE -> {
                    Vec centerLocal = gizmoDragStartLocalOrigin != null
                            ? gizmoDragStartLocalOrigin
                            : startParentLocal.mul(n.localMatrix()).transformPosition(new Vec(n.pivotX(), n.pivotY(), n.pivotZ()));
                    float[] center3 = {(float) centerLocal.x(), (float) centerLocal.y(), (float) centerLocal.z()};
                    yield n.rotateAroundWorldCenter(startParentLocal, center3, axis3, snappedDeg);
                }
            };
            working = replaceNodeInScene(working, n.id(), next);
            changed = true;
        }
        if (changed) {
            setDraft(working);
        }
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
        setSingleNodeSelection(grp.id());
        selectedCollisionBoxId = null;
        selectedCollisionOwnerRootId = null;
        selectedDoorHingeRootId = null;
        selectedCouplerHandleRootId = null;
        selectedCouplerHandleKind = CouplerHandleKind.NONE;
        selectedKeyframeIndex = -1;
        revealInOutliner(grp.id(), findParentId(grp.id()));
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
        setSingleNodeSelection(cube.id());
        selectedCollisionBoxId = null;
        selectedCollisionOwnerRootId = null;
        selectedDoorHingeRootId = null;
        selectedCouplerHandleRootId = null;
        selectedCouplerHandleKind = CouplerHandleKind.NONE;
        selectedKeyframeIndex = -1;
        revealInOutliner(cube.id(), findParentId(cube.id()));
        return cube;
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
        Node owner;
        if (multiTargets.size() > 1) {
            String commonParentId = findParentId(multiTargets.get(0).id());
            boolean allSameParent = commonParentId != null;
            if (allSameParent) {
                for (int i = 1; i < multiTargets.size(); i++) {
                    if (!Objects.equals(commonParentId, findParentId(multiTargets.get(i).id()))) {
                        allSameParent = false;
                        break;
                    }
                }
            }
            Node commonParent = allSameParent ? findNode(commonParentId) : null;
            if (commonParent != null && commonParent.group()) {
                owner = commonParent;
            } else if (target.group()) {
                owner = target;
            } else {
                String parentId = findParentId(target.id());
                Node parent = parentId != null ? findNode(parentId) : null;
                owner = (parent != null && parent.group()) ? parent : target;
            }
        } else if (target.group()) {
            owner = target;
        } else {
            String parentId = findParentId(target.id());
            Node parent = parentId != null ? findNode(parentId) : null;
            owner = (parent != null && parent.group()) ? parent : target;
        }
        if (owner.collisionBoxes().size() >= Node.MAX_COLLISION_BOXES) {
            showToast("当前组碰撞箱数量已达上限");
            return null;
        }
        pushUndoSnapshot(draft);
        CollisionBox box;
        List<Node> fitList = multiTargets.size() > 1 ? multiTargets : List.of(target);
        if (autoFit) {
            float[] acc = new float[]{
                    Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
                    Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY
            };
            for (Node fitNode : fitList) {
                Mat4 parentBind = bindParentLocalMatrixOfNode(fitNode.id());
                if (parentBind == null) parentBind = Mat4.IDENTITY;
                accumulateBounds(fitNode, Mat4.translation(0.5, 0.0, 0.5).mul(parentBind), acc, meshLookup);
            }
            String boxName = (multiTargets.size() > 1 ? owner.name() : target.name()) + "_碰撞箱";
            box = Float.isFinite(acc[0])
                    ? new CollisionBox("", boxName, acc[0], acc[1], acc[2], acc[3], acc[4], acc[5], true)
                    : CollisionBox.createDefault("碰撞箱_" + (owner.collisionBoxes().size() + 1));
        } else {
            float[] acc = new float[]{
                    Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
                    Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY
            };
            for (Node fitNode : fitList) {
                float[] nb = localBoundsOfNode(fitNode, meshLookup);
                if (nb != null) {
                    for (int i = 0; i < 3; i++) {
                        if (nb[i] < acc[i]) acc[i] = nb[i];
                        if (nb[i + 3] > acc[i + 3]) acc[i + 3] = nb[i + 3];
                    }
                }
            }
            String boxName = "碰撞箱_" + (owner.collisionBoxes().size() + 1);
            if (Float.isFinite(acc[0])) {
                float cx = (acc[0] + acc[3]) * 0.5f;
                float cy = (acc[1] + acc[4]) * 0.5f;
                float cz = (acc[2] + acc[5]) * 0.5f;
                box = CollisionBox.fromCenterSize("", boxName, cx + 0.5f, cy, cz + 0.5f, 1.0f, 1.0f, 1.0f, true);
            } else {
                box = CollisionBox.createDefault(boxName);
            }
        }
        List<CollisionBox> boxes = new ArrayList<>(owner.collisionBoxes());
        boxes.add(box);
        replaceNode(owner.id(), owner.withCollisionBoxes(boxes));
        setSingleNodeSelection(owner.id());
        selectedCollisionBoxId = box.id();
        selectedCollisionOwnerRootId = owner.id();
        selectedDoorHingeRootId = null;
        selectedCouplerHandleRootId = null;
        selectedCouplerHandleKind = CouplerHandleKind.NONE;
        selectedKeyframeIndex = -1;
        revealInOutliner(box.id(), owner.id());
        showToast(autoFit ? "已按选中对象包围盒自动生成碰撞箱" : "已添加碰撞箱（可用移动/缩放轴调整）");
        return box;
    }

    public boolean reparentSelectedIntoGroup() {
        if (selectedCollisionBoxId != null || isEditingDoorHinge() || isEditingCouplerHandle() || selectedNodeId == null) {
            return false;
        }
        List<Node> targets = effectiveSelectedTopNodes();
        if (targets.size() > 1) {
            boolean anyNested = false;
            for (Node t : targets) {
                if (!isTopRoot(t.id())) {
                    anyNested = true;
                    break;
                }
            }
            if (anyNested) {
                return moveNodesToParentBatch(targets, null, draft.roots().size());
            }
            Node targetGroup = null;
            for (Node r : draft.roots()) {
                if (!r.group()) continue;
                boolean blocked = false;
                for (Node t : targets) {
                    if (r.id().equals(t.id()) || isDescendantOf(r.id(), t.id())) {
                        blocked = true;
                        break;
                    }
                }
                if (!blocked) {
                    targetGroup = r;
                    break;
                }
            }
            if (targetGroup == null) {
                showToast("请先新建一个组，再将选中对象移入组");
                return false;
            }
            return moveNodesToParentBatch(targets, targetGroup.id(), targetGroup.children().size());
        }
        Node sel = findNode(selectedNodeId);
        if (sel == null) return false;
        if (!isTopRoot(sel.id())) {
            Node preserved = reparentNodePreservingWorldTransform(sel, null);
            pushUndoSnapshot(draft);
            SceneConfig withoutSel = draft.withRoots(removeNodeFromList(draft.roots(), sel.id()));
            List<Node> nextRoots = new ArrayList<>(withoutSel.roots());
            nextRoots.add(preserved);
            setDraft(withoutSel.withRoots(nextRoots));
            showToast("已移出到顶层目录: " + preserved.name());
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
        Node preserved = reparentNodePreservingWorldTransform(sel, targetGroup.id());
        pushUndoSnapshot(draft);
        setDraft(draft.withRoots(removeNodeFromList(draft.roots(), sel.id())));
        Node freshGrp = findNode(targetGroup.id());
        if (freshGrp != null) {
            List<Node> kids = new ArrayList<>(freshGrp.children());
            kids.add(preserved);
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

        // Collision box drag: allow reassigning to any group or node
        if (dragged.isCollisionBox()) {
            if (my < this.outlinerTopY || rows.isEmpty()) return null;
            int rowIdx = this.outlinerScroll + (int) Math.floor((my - this.outlinerTopY) / rowH);
            if (rowIdx < 0 || rowIdx >= rows.size()) return null;
            OutlinerRow hover = rows.get(rowIdx);
            String targetOwnerId = (hover.isCollisionBox() || hover.isVirtualHandle())
                    ? hover.ownerRootId()
                    : hover.id();
            if (targetOwnerId == null || targetOwnerId.equals(dragged.ownerRootId())) return null;
            int visualIdx = rowIdx;
            for (int i = 0; i < rows.size(); i++) {
                if (!rows.get(i).isCollisionBox() && !rows.get(i).isVirtualHandle()
                        && rows.get(i).id().equals(targetOwnerId)) {
                    visualIdx = i;
                    break;
                }
            }
            return new OutlinerDropTarget(
                    OutlinerDropPlacement.INTO_GROUP, targetOwnerId, targetOwnerId, visualIdx, -1, hover.depth(), true);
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

        if (hover.isCollisionBox() || hover.isVirtualHandle()) {
            Node owner = findNode(hover.ownerRootId());
            if (owner != null && owner.group() && frac < 0.65) {
                int ownerVisualIdx = rowIdx;
                for (int i = 0; i < rows.size(); i++) {
                    if (!rows.get(i).isCollisionBox() && !rows.get(i).isVirtualHandle()
                            && rows.get(i).id().equals(owner.id())) {
                        ownerVisualIdx = i;
                        break;
                    }
                }
                int ownerDepth = Math.max(0, nodeDepth(owner.id()));
                OutlinerDropTarget cand = new OutlinerDropTarget(
                        OutlinerDropPlacement.INTO_GROUP, owner.id(), owner.id(),
                        ownerVisualIdx, owner.children().size(), ownerDepth + 1, false);
                return validateNodeDropTarget(draggedNode, cand);
            }
            String ownerParent = findParentId(hover.ownerRootId());
            int ownerSibIdx = siblingIndex(ownerParent, hover.ownerRootId());
            int outDepth = ownerParent == null ? 0 : Math.max(0, nodeDepth(hover.ownerRootId()));
            OutlinerDropTarget cand = new OutlinerDropTarget(
                    OutlinerDropPlacement.AFTER_ROW, ownerParent, hover.id(),
                    rowIdx, ownerSibIdx >= 0 ? ownerSibIdx + 1 : draft.roots().size(), outDepth, false);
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
            return moveCollisionBoxToNode(dragged.ownerRootId(), dragged.id(), target.targetParentId());
        }
        if (selectedCollisionBoxId == null && selectedNodeIds.size() > 1 && selectedNodeIds.contains(dragged.id())) {
            List<Node> batch = effectiveSelectedTopNodes();
            if (batch.size() > 1) {
                return moveNodesToParentBatch(batch, target.targetParentId(), target.insertIndex());
            }
        }
        return moveNodeToParent(dragged.id(), target.targetParentId(), target.insertIndex());
    }

    /** Moves multiple selected nodes together into {@code targetParentId} in a single undo step, preserving each node's world transform. */
    private boolean moveNodesToParentBatch(List<Node> targets, String targetParentId, int rawInsertIndex) {
        if (targets == null || targets.isEmpty()) return false;
        if (targetParentId != null) {
            Node targetParent = findNode(targetParentId);
            if (targetParent == null || !targetParent.group()) return false;
        }
        int parentDepth = targetParentId != null ? nodeDepth(targetParentId) : -1;

        List<Node> validMoved = new ArrayList<>(targets.size());
        int removedBeforeInsert = 0;
        for (Node n : targets) {
            if (targetParentId != null) {
                if (targetParentId.equals(n.id()) || isDescendantOf(targetParentId, n.id())) continue;
                if (parentDepth + 1 + n.subtreeDepth() > Node.MAX_DEPTH) continue;
            }
            String oldParent = findParentId(n.id());
            boolean parentChanged = !Objects.equals(oldParent, targetParentId);
            if (!parentChanged) {
                int oldIdx = siblingIndex(oldParent, n.id());
                if (oldIdx >= 0 && oldIdx < rawInsertIndex) removedBeforeInsert++;
            }
            validMoved.add(parentChanged ? reparentNodePreservingWorldTransform(n, targetParentId) : n);
        }
        if (validMoved.isEmpty()) return false;

        pushUndoSnapshot(draft);
        List<Node> working = draft.roots();
        for (Node m : validMoved) {
            working = removeNodeFromList(working, m.id());
        }
        int insertAt = Math.max(0, rawInsertIndex - removedBeforeInsert);
        if (targetParentId == null) {
            List<Node> nextRoots = new ArrayList<>(working);
            int clamped = Math.max(0, Math.min(nextRoots.size(), insertAt));
            for (int i = 0; i < validMoved.size(); i++) {
                nextRoots.add(clamped + i, validMoved.get(i));
            }
            setDraft(draft.withRoots(nextRoots));
        } else {
            for (int i = 0; i < validMoved.size(); i++) {
                working = insertChildAt(working, targetParentId, insertAt + i, validMoved.get(i));
            }
            setDraft(draft.withRoots(working));
            uncollapseGroup(targetParentId);
        }
        selectedCollisionBoxId = null;
        selectedCollisionOwnerRootId = null;
        selectedCouplerHandleRootId = null;
        selectedCouplerHandleKind = CouplerHandleKind.NONE;
        if (targetParentId != null) selectedKeyframeIndex = -1;
        if (targetParentId == null) {
            showToast("已将 " + validMoved.size() + " 个选中项移出到顶层");
        } else {
            Node grp = findNode(targetParentId);
            showToast("已将 " + validMoved.size() + " 个选中项移入: " + (grp != null ? grp.name() : ""));
        }
        return true;
    }

    /** Moves a node into {@code targetParentId} (or top-level when {@code null}) at {@code rawInsertIndex}, preserving world transform when parent changes. */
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
        boolean parentChanged = !Objects.equals(oldParentId, targetParentId);
        int adjustedIdx = (!parentChanged && oldIdx >= 0 && rawInsertIndex > oldIdx)
                ? rawInsertIndex - 1 : rawInsertIndex;
        if (!parentChanged && oldIdx >= 0 && adjustedIdx == oldIdx) {
            return false;
        }

        Node movedNode = parentChanged
                ? reparentNodePreservingWorldTransform(dragged, targetParentId)
                : dragged;

        pushUndoSnapshot(draft);
        List<Node> without = removeNodeFromList(draft.roots(), nodeId);
        if (targetParentId == null) {
            List<Node> nextRoots = new ArrayList<>(without);
            int clamped = Math.max(0, Math.min(nextRoots.size(), adjustedIdx));
            nextRoots.add(clamped, movedNode);
            setDraft(draft.withRoots(nextRoots));
        } else {
            List<Node> updated = insertChildAt(without, targetParentId, adjustedIdx, movedNode);
            setDraft(draft.withRoots(updated));
            uncollapseGroup(targetParentId);
        }

        setSingleNodeSelection(movedNode.id());
        this.selectedCollisionBoxId = null;
        this.selectedCollisionOwnerRootId = null;
        this.selectedCouplerHandleRootId = null;
        this.selectedCouplerHandleKind = CouplerHandleKind.NONE;
        if (targetParentId != null) {
            this.selectedKeyframeIndex = -1;
        }

        if (parentChanged) {
            if (targetParentId == null) {
                showToast("已移出到顶层: " + movedNode.name());
            } else {
                Node grp = findNode(targetParentId);
                showToast("已移入文件夹: " + (grp != null ? grp.name() : ""));
            }
        }
        return true;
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
        if (selectedNodeIds.size() > 1) {
            List<Node> targets = effectiveSelectedTopNodes();
            if (!targets.isEmpty()) {
                pushUndoSnapshot(draft);
                List<Node> working = draft.roots();
                LinkedHashSet<String> newIds = new LinkedHashSet<>(targets.size());
                String lastId = null;
                for (Node t : targets) {
                    Node dup = t.duplicateWithNewIds();
                    working = insertSibling(working, t.id(), dup);
                    newIds.add(dup.id());
                    lastId = dup.id();
                }
                setDraft(draft.withRoots(working));
                selectedNodeIds.clear();
                selectedNodeIds.addAll(newIds);
                selectedNodeId = lastId;
                selectionAnchorNodeId = lastId;
                return true;
            }
        }
        Node sel = findNode(selectedNodeId);
        if (sel == null) return false;
        pushUndoSnapshot(draft);
        Node dup = sel.duplicateWithNewIds();
        setDraft(draft.withRoots(insertSibling(draft.roots(), sel.id(), dup)));
        setSingleNodeSelection(dup.id());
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
        if (selectedNodeIds.size() > 1) {
            List<Node> targets = effectiveSelectedTopNodes();
            if (!targets.isEmpty()) {
                pushUndoSnapshot(draft);
                List<Node> working = draft.roots();
                for (Node t : targets) {
                    working = removeNodeFromList(working, t.id());
                }
                setDraft(draft.withRoots(working));
                setSingleNodeSelection(draft.roots().isEmpty() ? null : draft.roots().get(0).id());
                selectedDoorHingeRootId = null;
                selectedCouplerHandleRootId = null;
                selectedCouplerHandleKind = CouplerHandleKind.NONE;
                selectedKeyframeIndex = -1;
                return true;
            }
        }
        if (selectedNodeId == null) return false;
        pushUndoSnapshot(draft);
        setDraft(draft.withRoots(removeNodeFromList(draft.roots(), selectedNodeId)));
        setSingleNodeSelection(draft.roots().isEmpty() ? null : draft.roots().get(0).id());
        selectedDoorHingeRootId = null;
        selectedCouplerHandleRootId = null;
        selectedCouplerHandleKind = CouplerHandleKind.NONE;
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
        setSingleNodeSelection(imported.id());
        selectedCollisionBoxId = null;
        selectedCollisionOwnerRootId = null;
        selectedDoorHingeRootId = null;
        selectedCouplerHandleRootId = null;
        selectedCouplerHandleKind = CouplerHandleKind.NONE;
        selectedKeyframeIndex = -1;
        revealInOutliner(imported.id(), findParentId(imported.id()));
        focusOnSelected(meshLookup);
        showToast("已导入 " + imported.name() + " (" + res.meshCount() + "部件, " + res.textureCount() + "贴图)");
        return imported;
    }

    /** Recursively applies a texture hash override to a target node (or all multi-selected nodes). */
    public boolean applyTextureToNode(String targetNodeId, String texHash) {
        if (selectedCollisionBoxId == null && selectedNodeIds.size() > 1 && selectedNodeIds.contains(targetNodeId)) {
            List<Node> targets = effectiveSelectedTopNodes();
            if (!targets.isEmpty()) {
                pushUndoSnapshot(draft);
                SceneConfig working = draft;
                for (Node t : targets) {
                    working = replaceNodeInScene(working, t.id(), applyTextureRecursive(t, texHash));
                }
                setDraft(working);
                showToast("已为 " + targets.size() + " 个选中项替换贴图");
                return true;
            }
        }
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

    /** Sets the face rendering pass tag ({@link RenderLayer}) on the target node (or all multi-selected nodes). */
    public void setNodeRenderLayer(String nodeId, RenderLayer nextLayer) {
        if (nextLayer == null) return;
        if (selectedCollisionBoxId == null && selectedNodeIds.size() > 1 && selectedNodeIds.contains(nodeId)) {
            SceneConfig working = draft;
            boolean changed = false;
            for (String id : selectedNodeIds) {
                Node n = findNodeInList(working.roots(), id);
                if (n != null && n.renderLayer() != nextLayer) {
                    working = replaceNodeInScene(working, id, n.withRenderLayer(nextLayer));
                    changed = true;
                }
            }
            if (!changed) return;
            pushUndoSnapshot(draft);
            setDraft(working);
        } else {
            Node n = findNode(nodeId);
            if (n == null || n.renderLayer() == nextLayer) return;
            pushUndoSnapshot(draft);
            replaceNode(n.id(), n.withRenderLayer(nextLayer));
        }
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
        if (selectedCollisionBoxId == null && selectedNodeIds.size() > 1 && selectedNodeIds.contains(nodeId)) {
            SceneConfig working = draft;
            boolean changed = false;
            for (String id : selectedNodeIds) {
                Node n = findNodeInList(working.roots(), id);
                if (n != null && Math.abs(n.glassOpacity() - clamped) >= 1e-4f) {
                    working = replaceNodeInScene(working, id, n.withGlassOpacity(clamped));
                    changed = true;
                }
            }
            if (!changed) return;
            if (pushUndo) pushUndoSnapshot(draft);
            setDraft(working);
            return;
        }
        Node n = findNode(nodeId);
        if (n == null) return;
        if (Math.abs(n.glassOpacity() - clamped) < 1e-4f) return;
        if (pushUndo) pushUndoSnapshot(draft);
        replaceNode(n.id(), n.withGlassOpacity(clamped));
    }

    /** Sets the emissive lamp mode ({@link LampMode}) on the target node (or all multi-selected nodes). */
    public void setNodeLampMode(String nodeId, LampMode nextMode) {
        if (nextMode == null) return;
        if (selectedCollisionBoxId == null && selectedNodeIds.size() > 1 && selectedNodeIds.contains(nodeId)) {
            SceneConfig working = draft;
            boolean changed = false;
            for (String id : selectedNodeIds) {
                Node n = findNodeInList(working.roots(), id);
                if (n != null && n.lampSpec().mode() != nextMode) {
                    working = replaceNodeInScene(working, id, n.withLampSpec(n.lampSpec().withMode(nextMode)));
                    changed = true;
                }
            }
            if (!changed) return;
            pushUndoSnapshot(draft);
            setDraft(working);
        } else {
            Node n = findNode(nodeId);
            if (n == null || n.lampSpec().mode() == nextMode) return;
            pushUndoSnapshot(draft);
            replaceNode(n.id(), n.withLampSpec(n.lampSpec().withMode(nextMode)));
        }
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
        if (selectedCollisionBoxId == null && selectedNodeIds.size() > 1 && selectedNodeIds.contains(nodeId)) {
            SceneConfig working = draft;
            boolean changed = false;
            for (String id : selectedNodeIds) {
                Node n = findNodeInList(working.roots(), id);
                if (n != null && Math.abs(n.lampSpec().intensity() - clamped) >= 1e-4f) {
                    working = replaceNodeInScene(working, id, n.withLampSpec(n.lampSpec().withIntensity(clamped)));
                    changed = true;
                }
            }
            if (!changed) return;
            if (pushUndo) pushUndoSnapshot(draft);
            setDraft(working);
            return;
        }
        Node n = findNode(nodeId);
        if (n == null) return;
        if (Math.abs(n.lampSpec().intensity() - clamped) < 1e-4f) return;
        if (pushUndo) pushUndoSnapshot(draft);
        replaceNode(n.id(), n.withLampSpec(n.lampSpec().withIntensity(clamped)));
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
        Node top = findTopRoot(rootId);
        if (top == null || top.nodeType() != NodeType.COUPLER) return;
        this.selectedCollisionBoxId = null;
        this.selectedCollisionOwnerRootId = null;
        this.selectedDoorHingeRootId = null;
        this.selectedKeyframeIndex = -1;
        setSingleNodeSelection(top.id());
        this.selectedCouplerHandleRootId = top.id();
        this.selectedCouplerHandleKind = CouplerHandleKind.PIVOT;
        this.doorPreviewPlaying = false;
        uncollapseGroup(top.id());
    }

    public void selectCouplerContact(String rootId) {
        Node top = findTopRoot(rootId);
        if (top == null || top.nodeType() != NodeType.COUPLER) return;
        this.selectedCollisionBoxId = null;
        this.selectedCollisionOwnerRootId = null;
        this.selectedDoorHingeRootId = null;
        this.selectedKeyframeIndex = -1;
        setSingleNodeSelection(top.id());
        this.selectedCouplerHandleRootId = top.id();
        this.selectedCouplerHandleKind = CouplerHandleKind.CONTACT;
        this.doorPreviewPlaying = false;
        uncollapseGroup(top.id());
    }

    public void exitCouplerHandleEdit() {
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
        this.selectedCollisionBoxId = null;
        this.selectedCollisionOwnerRootId = null;
        this.selectedCouplerHandleRootId = null;
        this.selectedCouplerHandleKind = CouplerHandleKind.NONE;
        this.selectedKeyframeIndex = -1;
        setSingleNodeSelection(top.id());
        this.selectedDoorHingeRootId = top.id();
        this.doorPreviewPlaying = false;
        uncollapseGroup(top.id());
    }

    public void exitDoorHingeEdit() {
        this.selectedDoorHingeRootId = null;
    }

    /** Selects a specific keyframe for editing without toggling off if already selected. */
    public void editKeyframe(String rootId, int index) {
        Node top = findTopRoot(rootId);
        if (top == null || top.nodeType() != NodeType.DOOR) return;
        List<Keyframe> kfs = top.doorKeyframes();
        if (index < 0 || index >= kfs.size()) return;
        selectedCollisionBoxId = null;
        selectedCollisionOwnerRootId = null;
        selectedDoorHingeRootId = null;
        selectedCouplerHandleRootId = null;
        selectedCouplerHandleKind = CouplerHandleKind.NONE;
        setSingleNodeSelection(top.id());
        selectedKeyframeIndex = index;
        doorPreviewPlaying = false;
        doorPreviewProgress = kfs.get(index).time();
    }

    public void selectKeyframe(String rootId, int index) {
        Node top = findNode(rootId);
        if (top == null || top.nodeType() != NodeType.DOOR) return;
        List<Keyframe> kfs = top.doorKeyframes();
        if (index < 0 || index >= kfs.size()) return;
        selectedCollisionBoxId = null;
        selectedCollisionOwnerRootId = null;
        selectedDoorHingeRootId = null;
        selectedCouplerHandleRootId = null;
        selectedCouplerHandleKind = CouplerHandleKind.NONE;
        setSingleNodeSelection(top.id());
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
        selectedDoorHingeRootId = null;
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
        if (selectedKeyframeIndex == idx) {
            int newIdx = updated.doorKeyframes().indexOf(nextKf);
            if (newIdx >= 0) selectedKeyframeIndex = newIdx;
        }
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

    /**
     * Handles clicking an outliner row with exact {@value #DOUBLE_CLICK_RENAME_MS} ms double-click inline rename
     * detection matching {@code ModelWorkbenchScreen.java:1095-1114}.
     *
     * @return {@code true} if the click initiated inline renaming, {@code false} if it updated selection
     */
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
        if (row.isDoorHinge()) {
            editDoorHinge(row.ownerRootId());
            lastClickMs = nowMs;
            lastClickedRowId = row.id();
            return false;
        }
        if (row.isCouplerPivot()) {
            selectCouplerPivot(row.ownerRootId());
            lastClickMs = nowMs;
            lastClickedRowId = row.id();
            return false;
        }
        if (row.isCouplerContact()) {
            selectCouplerContact(row.ownerRootId());
            lastClickMs = nowMs;
            lastClickedRowId = row.id();
            return false;
        }
        if (!row.isCollisionBox() && (ctrlDown || shiftDown)) {
            this.selectedCollisionBoxId = null;
            this.selectedCollisionOwnerRootId = null;
            this.selectedDoorHingeRootId = null;
            this.selectedCouplerHandleRootId = null;
            this.selectedCouplerHandleKind = CouplerHandleKind.NONE;
            this.selectedKeyframeIndex = -1;
            if (shiftDown) {
                selectOutlinerRangeTo(row.id(), ctrlDown);
            } else {
                toggleNodeInSelection(row.id());
            }
            lastClickMs = nowMs;
            lastClickedRowId = row.id();
            return false;
        }
        boolean startedRename = false;
        if (row.id().equals(lastClickedRowId) && (nowMs - lastClickMs) < DOUBLE_CLICK_RENAME_MS) {
            beginRename(row.id(), row.isCollisionBox(), row.ownerRootId(), row.label());
            startedRename = true;
        } else {
            if (row.isCollisionBox()) {
                selectCollisionBox(row.ownerRootId(), row.id());
            } else {
                selectNode(row.id(), row.isTopLevel());
            }
        }
        lastClickMs = nowMs;
        lastClickedRowId = row.id();
        return startedRename;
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

    public void selectNode(String nodeId, boolean isTopLevel) {
        this.selectedCollisionBoxId = null;
        this.selectedCollisionOwnerRootId = null;
        this.selectedDoorHingeRootId = null;
        this.selectedCouplerHandleRootId = null;
        this.selectedCouplerHandleKind = CouplerHandleKind.NONE;
        setSingleNodeSelection(nodeId);
        if (!isTopLevel) {
            this.selectedKeyframeIndex = -1;
        }
    }

    public void selectCollisionBox(String ownerRootId, String boxId) {
        this.selectedCollisionBoxId = boxId;
        this.selectedCollisionOwnerRootId = ownerRootId;
        this.selectedDoorHingeRootId = null;
        this.selectedCouplerHandleRootId = null;
        this.selectedCouplerHandleKind = CouplerHandleKind.NONE;
        setSingleNodeSelection(ownerRootId);
        this.selectedKeyframeIndex = -1;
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
        if (fid == FIELD_GLASS_OPACITY) {
            Node n = findNode(selectedNodeId);
            return n != null ? n.glassOpacity() : Node.DEFAULT_GLASS_OPACITY;
        }
        if (fid == FIELD_LAMP_INTENSITY) {
            Node n = findNode(selectedNodeId);
            return n != null ? n.lampSpec().intensity() : LampSpec.DEFAULT_INTENSITY;
        }
        if (fid == FIELD_COUPLER_MAX_EXT) {
            Node top = findTopRoot(selectedCollisionBoxId != null ? selectedCollisionOwnerRootId : selectedNodeId);
            return (top != null && top.nodeType() == NodeType.COUPLER && top.couplerSpec() != null)
                    ? top.couplerSpec().maxExtension()
                    : CouplerSpec.DEFAULT_MAX_EXTENSION;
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
        if (isEditingDoorHinge()) {
            Node top = findTopRoot(selectedDoorHingeRootId);
            if (top == null) return 0f;
            float[] h = top.doorHingeLocalPos();
            return switch (fid) {
                case FIELD_POS_X -> h[0];
                case FIELD_POS_Y -> h[1];
                case FIELD_POS_Z -> h[2];
                default -> 0f;
            };
        }
        if (isEditingCouplerHandle()) {
            Node top = findTopRoot(selectedCouplerHandleRootId);
            if (top == null || top.couplerSpec() == null) return 0f;
            CouplerSpec cs = top.couplerSpec();
            if (selectedCouplerHandleKind == CouplerHandleKind.PIVOT) {
                return switch (fid) {
                    case FIELD_POS_X -> cs.pivotX();
                    case FIELD_POS_Y -> cs.pivotY();
                    case FIELD_POS_Z -> cs.pivotZ();
                    default -> 0f;
                };
            }
            return switch (fid) {
                case FIELD_POS_X -> cs.contactX();
                case FIELD_POS_Y -> cs.contactY();
                case FIELD_POS_Z -> cs.contactZ();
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
        if (fid == FIELD_GLASS_OPACITY) {
            setNodeGlassOpacity(selectedNodeId, val, pushUndo);
            return;
        }
        if (fid == FIELD_LAMP_INTENSITY) {
            setNodeLampIntensity(selectedNodeId, val, pushUndo);
            return;
        }
        if (fid == FIELD_COUPLER_MAX_EXT) {
            setCouplerMaxExtension(selectedCollisionBoxId != null ? selectedCollisionOwnerRootId : selectedNodeId, val, pushUndo);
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
        if (isEditingDoorHinge()) {
            Node top = findTopRoot(selectedDoorHingeRootId);
            if (top == null || top.locked()) return;
            if (fid != FIELD_POS_X && fid != FIELD_POS_Y && fid != FIELD_POS_Z) return;
            if (pushUndo) pushUndoSnapshot(draft);
            float[] h = top.doorHingeLocalPos();
            float nx = fid == FIELD_POS_X ? val : h[0];
            float ny = fid == FIELD_POS_Y ? val : h[1];
            float nz = fid == FIELD_POS_Z ? val : h[2];
            replaceNode(top.id(), top.withMovedDoorHinge(nx, ny, nz));
            return;
        }
        if (isEditingCouplerHandle()) {
            Node top = findTopRoot(selectedCouplerHandleRootId);
            if (top == null || top.locked() || top.nodeType() != NodeType.COUPLER || top.couplerSpec() == null) return;
            if (fid != FIELD_POS_X && fid != FIELD_POS_Y && fid != FIELD_POS_Z) return;
            if (pushUndo) pushUndoSnapshot(draft);
            CouplerSpec cs = top.couplerSpec();
            CouplerSpec nextCs;
            if (selectedCouplerHandleKind == CouplerHandleKind.PIVOT) {
                nextCs = cs.withPivot(
                        fid == FIELD_POS_X ? val : cs.pivotX(),
                        fid == FIELD_POS_Y ? val : cs.pivotY(),
                        fid == FIELD_POS_Z ? val : cs.pivotZ());
            } else {
                nextCs = cs.withContact(
                        fid == FIELD_POS_X ? val : cs.contactX(),
                        fid == FIELD_POS_Y ? val : cs.contactY(),
                        fid == FIELD_POS_Z ? val : cs.contactZ());
            }
            replaceNode(top.id(), top.withCouplerSpec(nextCs));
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
        dismissOutlinerContextMenu();
        if (undoStack.isEmpty()) return false;
        redoStack.push(draft);
        setDraft(undoStack.pop());
        pruneMissingSelections();
        return true;
    }

    public boolean redo() {
        dismissOutlinerContextMenu();
        if (redoStack.isEmpty()) return false;
        undoStack.push(draft);
        setDraft(redoStack.pop());
        pruneMissingSelections();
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
        if (rayOrig == null || rayDir == null || rayOrig.length < 3 || rayDir.length < 3) return false;
        String[] hitNode = {null};
        double[] hitT = {Double.POSITIVE_INFINITY};
        for (Node root : draft.roots()) {
            Mat4 base = worldCoords ? rootBaseWorldMatrix(root) : rootBaseLocalMatrix(root);
            pickNodeRecursive(root, base, rayOrig, rayDir, hitT, hitNode, meshLookup);
        }
        double[] bestT = {hitT[0]};
        String[] bestNode = {hitNode[0]};
        String[] bestBox = {null};
        String[] bestBoxOwner = {null};
        String bestHingeRootId = null;
        String bestCouplerRootId = null;
        CouplerHandleKind bestCouplerKind = CouplerHandleKind.NONE;

        double boxOx = worldCoords ? anchorPos.x() : -0.5;
        double boxOy = worldCoords ? anchorPos.y() : 0.0;
        double boxOz = worldCoords ? anchorPos.z() : -0.5;
        double handleOx = worldCoords ? (anchorPos.x() + 0.5) : 0.0;
        double handleOy = worldCoords ? anchorPos.y() : 0.0;
        double handleOz = worldCoords ? (anchorPos.z() + 0.5) : 0.0;
        float previewProgress = doorPreviewProgress();

        for (Node root : draft.roots()) {
            boolean isDoorRoot = root.nodeType() == NodeType.DOOR;
            Mat4 doorAnim = isDoorRoot ? root.doorAnimationMatrix(previewProgress) : Mat4.IDENTITY;
            pickCollisionBoxesRecursive(root, isDoorRoot, doorAnim, boxOx, boxOy, boxOz,
                    rayOrig, rayDir, bestT, bestBox, bestBoxOwner, bestNode, 0);

            if (root.visible() && isDoorRoot
                    && root.doorPreset().motionType() == DoorMotionType.FOLDING) {
                float[] hingeBox = ModelWorkbenchGizmoEngine.computeFoldingDoorHingePickBox(
                        root, handleOx, handleOy, handleOz, meshLookup);
                double t = ModelWorkbenchGizmoEngine.intersectRayAabb(rayOrig, rayDir, hingeBox);
                if (t >= 0.0 && t <= bestT[0] + 0.02) {
                    bestT[0] = t;
                    bestHingeRootId = root.id();
                    bestCouplerRootId = null;
                    bestCouplerKind = CouplerHandleKind.NONE;
                    bestBox[0] = null;
                    bestBoxOwner[0] = null;
                    bestNode[0] = null;
                }
            }
            if (root.visible() && root.nodeType() == NodeType.COUPLER && root.couplerSpec() != null) {
                float[] pivotBox = ModelWorkbenchGizmoEngine.computeCouplerPivotPickBox(
                        root, handleOx, handleOy, handleOz);
                double tPivot = ModelWorkbenchGizmoEngine.intersectRayAabb(rayOrig, rayDir, pivotBox);
                if (tPivot >= 0.0 && tPivot <= bestT[0] + 0.02) {
                    bestT[0] = tPivot;
                    bestCouplerRootId = root.id();
                    bestCouplerKind = CouplerHandleKind.PIVOT;
                    bestHingeRootId = null;
                    bestBox[0] = null;
                    bestBoxOwner[0] = null;
                    bestNode[0] = null;
                }
                float[] contactBox = ModelWorkbenchGizmoEngine.computeCouplerContactPickBox(
                        root, handleOx, handleOy, handleOz);
                double tContact = ModelWorkbenchGizmoEngine.intersectRayAabb(rayOrig, rayDir, contactBox);
                if (tContact >= 0.0 && tContact <= bestT[0] + 0.02) {
                    bestT[0] = tContact;
                    bestCouplerRootId = root.id();
                    bestCouplerKind = CouplerHandleKind.CONTACT;
                    bestHingeRootId = null;
                    bestBox[0] = null;
                    bestBoxOwner[0] = null;
                    bestNode[0] = null;
                }
            }
        }

        if (bestCouplerRootId != null && bestCouplerKind != CouplerHandleKind.NONE) {
            if (bestCouplerKind == CouplerHandleKind.PIVOT) {
                selectCouplerPivot(bestCouplerRootId);
                revealInOutliner("coupler_pivot:" + bestCouplerRootId, bestCouplerRootId);
            } else {
                selectCouplerContact(bestCouplerRootId);
                revealInOutliner("coupler_contact:" + bestCouplerRootId, bestCouplerRootId);
            }
            return true;
        }
        if (bestHingeRootId != null) {
            editDoorHinge(bestHingeRootId);
            revealInOutliner("hinge:" + bestHingeRootId, bestHingeRootId);
            return true;
        }
        if (bestBox[0] != null) {
            selectCollisionBox(bestBoxOwner[0], bestBox[0]);
            revealInOutliner(bestBox[0], bestBoxOwner[0]);
            return true;
        }
        if (bestNode[0] != null) {
            if (ctrlDown || shiftDown) {
                this.selectedCollisionBoxId = null;
                this.selectedCollisionOwnerRootId = null;
                this.selectedDoorHingeRootId = null;
                this.selectedCouplerHandleRootId = null;
                this.selectedCouplerHandleKind = CouplerHandleKind.NONE;
                this.selectedKeyframeIndex = -1;
                if (ctrlDown && !shiftDown) {
                    toggleNodeInSelection(bestNode[0]);
                    if (selectedNodeIds.contains(bestNode[0])) {
                        revealInOutliner(bestNode[0], findParentId(bestNode[0]));
                    }
                } else {
                    addNodeToSelection(bestNode[0]);
                    revealInOutliner(bestNode[0], findParentId(bestNode[0]));
                }
            } else {
                selectNode(bestNode[0], isTopRoot(bestNode[0]));
                revealInOutliner(bestNode[0], findParentId(bestNode[0]));
            }
            return true;
        }
        return false;
    }

    private static void pickCollisionBoxesRecursive(Node node, boolean isDoorSubtree, Mat4 doorAnim,
                                                    double boxOx, double boxOy, double boxOz,
                                                    double[] rayOrig, double[] rayDir,
                                                    double[] bestT, String[] bestBox, String[] bestBoxOwner,
                                                    String[] bestNode, int depth) {
        if (node == null || depth > Node.MAX_DEPTH) return;
        for (CollisionBox cb : node.collisionBoxes()) {
            if (!cb.enabled()) continue;
            CollisionBox placed = isDoorSubtree ? cb.transformedByRootAnim(doorAnim) : cb;
            float[] box = {
                    (float) (boxOx + placed.minX()), (float) (boxOy + placed.minY()), (float) (boxOz + placed.minZ()),
                    (float) (boxOx + placed.maxX()), (float) (boxOy + placed.maxY()), (float) (boxOz + placed.maxZ())
            };
            double t = ModelWorkbenchGizmoEngine.intersectRayAabb(rayOrig, rayDir, box);
            if (t >= 0.0 && t < bestT[0]) {
                bestT[0] = t;
                bestBox[0] = cb.id();
                bestBoxOwner[0] = node.id();
                bestNode[0] = null;
            }
        }
        for (Node ch : node.children()) {
            pickCollisionBoxesRecursive(ch, isDoorSubtree, doorAnim, boxOx, boxOy, boxOz,
                    rayOrig, rayDir, bestT, bestBox, bestBoxOwner, bestNode, depth + 1);
        }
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
        return null;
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
        if (selectedCollisionBoxId != null) {
            CollisionBox cb = findCollisionBox(selectedCollisionOwnerRootId, selectedCollisionBoxId);
            if (cb != null) {
                Node top = findTopRoot(selectedCollisionOwnerRootId);
                CollisionBox placed = (top != null && top.nodeType() == NodeType.DOOR)
                        ? cb.transformedByRootAnim(top.doorAnimationMatrix(doorPreviewProgress()))
                        : cb;
                return new Vec(
                        anchorPos.x() + placed.centerX(),
                        anchorPos.y() + placed.centerY(),
                        anchorPos.z() + placed.centerZ());
            }
        }
        if (isEditingDoorHinge()) {
            Node top = findTopRoot(selectedDoorHingeRootId);
            if (top != null) {
                float[] h = top.doorHingeLocalPos();
                return new Vec(
                        anchorPos.x() + 0.5 + h[0],
                        anchorPos.y() + h[1],
                        anchorPos.z() + 0.5 + h[2]);
            }
        }
        if (isEditingCouplerHandle()) {
            Node top = findTopRoot(selectedCouplerHandleRootId);
            if (top != null && top.nodeType() == NodeType.COUPLER && top.couplerSpec() != null) {
                CouplerSpec cs = top.couplerSpec();
                if (selectedCouplerHandleKind == CouplerHandleKind.PIVOT) {
                    return new Vec(
                            anchorPos.x() + 0.5 + cs.pivotX(),
                            anchorPos.y() + cs.pivotY(),
                            anchorPos.z() + 0.5 + cs.pivotZ());
                }
                return new Vec(
                        anchorPos.x() + 0.5 + cs.contactX(),
                        anchorPos.y() + cs.contactY(),
                        anchorPos.z() + 0.5 + cs.contactZ());
            }
        }
        if (selectedNodeIds.isEmpty() && selectedNodeId == null) return null;
        float[] wb = selectedWorldBounds(meshLookup);
        if (wb != null) {
            return new Vec(
                    (wb[0] + wb[3]) * 0.5,
                    (wb[1] + wb[4]) * 0.5,
                    (wb[2] + wb[5]) * 0.5);
        }
        List<Node> tops = effectiveSelectedTopNodes();
        if (tops.size() > 1) {
            double sx = 0.0, sy = 0.0, sz = 0.0;
            int cnt = 0;
            for (Node n : tops) {
                Mat4 m = worldMatrixOfNode(n.id());
                if (m != null) {
                    Vec p = m.transformPosition(new Vec(n.pivotX(), n.pivotY(), n.pivotZ()));
                    sx += p.x(); sy += p.y(); sz += p.z();
                    cnt++;
                }
            }
            if (cnt > 0) return new Vec(sx / cnt, sy / cnt, sz / cnt);
        }
        if (selectedNodeId == null) return null;
        Mat4 m = worldMatrixOfNode(selectedNodeId);
        if (m == null) return null;
        Node n = findNode(selectedNodeId);
        if (n == null) return null;
        return m.transformPosition(new Vec(n.pivotX(), n.pivotY(), n.pivotZ()));
    }

    public Vec activeGizmoLocalOrigin() {
        return activeGizmoLocalOrigin(null);
    }

    public Vec activeGizmoLocalOrigin(Function<String, WorkbenchMeshData> meshLookup) {
        Vec w = activeGizmoWorldOrigin(meshLookup);
        if (w == null) return null;
        return new Vec(w.x() - (anchorPos.x() + 0.5), w.y() - anchorPos.y(), w.z() - (anchorPos.z() + 0.5));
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

    private static Vec gizmoAxisDir(Mat4 basis, int axis) {
        Mat4 b = basis != null ? basis : Mat4.IDENTITY;
        int col = switch (axis) {
            case ModelWorkbenchGizmoEngine.AXIS_X -> 0;
            case ModelWorkbenchGizmoEngine.AXIS_Y -> 1;
            default -> 2;
        };
        double x = b.get(0, col), y = b.get(1, col), z = b.get(2, col);
        double len = Math.hypot(Math.hypot(x, y), z);
        if (len < 1e-9) {
            return col == 0 ? new Vec(1.0, 0.0, 0.0) : (col == 1 ? new Vec(0.0, 1.0, 0.0) : new Vec(0.0, 0.0, 1.0));
        }
        return new Vec(x / len, y / len, z / len);
    }

    /** Bind-pose local matrix of {@code targetId} (ignores door preview animation). */
    public Mat4 bindLocalMatrixOfNode(String targetId) {
        if (targetId == null) return null;
        for (Node r : draft.roots()) {
            Mat4 res = findNodeMatrix(r, Mat4.IDENTITY, targetId, false);
            if (res != null) return res;
        }
        return null;
    }

    /** Bind-pose parent local matrix of {@code targetId} (ignores door preview animation). */
    public Mat4 bindParentLocalMatrixOfNode(String targetId) {
        if (targetId == null) return null;
        for (Node r : draft.roots()) {
            Mat4 res = findNodeMatrix(r, Mat4.IDENTITY, targetId, true);
            if (res != null) return res;
        }
        return null;
    }

    /**
     * Computes the tight bind-pose anchor-center local AABB {@code [minX, minY, minZ, maxX, maxY, maxZ]}
     * of {@code target} (including all descendants), or {@code null} when the subtree contains no mesh geometry.
     */
    public float[] localBoundsOfNode(Node target, Function<String, WorkbenchMeshData> meshLookup) {
        if (target == null) return null;
        Mat4 parentBind = bindParentLocalMatrixOfNode(target.id());
        if (parentBind == null) parentBind = Mat4.IDENTITY;
        float[] acc = new float[]{
                Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY
        };
        accumulateBounds(target, parentBind, acc, meshLookup);
        return Float.isFinite(acc[0]) ? acc : null;
    }

    private Node reparentNodePreservingWorldTransform(Node dragged, String targetParentId) {
        if (dragged == null) return null;
        Mat4 mWorld = bindLocalMatrixOfNode(dragged.id());
        if (mWorld == null) return dragged;
        Mat4 mNewParent = targetParentId == null ? Mat4.IDENTITY : bindLocalMatrixOfNode(targetParentId);
        if (mNewParent == null) mNewParent = Mat4.IDENTITY;
        Mat4 mLocalNext = safeInvertAffine(mNewParent).mul(mWorld);
        float[] trs = Node.decomposeLocalTransform(mLocalNext, dragged.pivotX(), dragged.pivotY(), dragged.pivotZ());
        return dragged.withTrs(trs[0], trs[1], trs[2], trs[3], trs[4], trs[5], trs[6], trs[7], trs[8]);
    }

    private static Mat4 safeInvertAffine(Mat4 m) {
        if (m == null || m == Mat4.IDENTITY) return Mat4.IDENTITY;
        try {
            return m.invertAffine();
        } catch (IllegalStateException singular) {
            return Mat4.IDENTITY;
        }
    }

    private static Node findTopRootIn(SceneConfig scene, String nodeId) {
        if (scene == null || nodeId == null) return null;
        for (Node r : scene.roots()) {
            if (r.id().equals(nodeId) || findNodeInList(r.children(), nodeId) != null) return r;
        }
        return null;
    }

    private static CollisionBox findCollisionBoxIn(Node owner, String boxId) {
        if (owner == null || boxId == null) return null;
        for (CollisionBox cb : owner.collisionBoxes()) {
            if (cb.id().equals(boxId)) return cb;
        }
        return null;
    }

    private Mat4 parentLocalMatrixOfNodeIn(SceneConfig scene, String targetId) {
        if (scene == null || targetId == null) return null;
        for (Node r : scene.roots()) {
            Mat4 res = findNodeMatrix(r, rootBaseLocalMatrix(r), targetId, true);
            if (res != null) return res;
        }
        return null;
    }

    private static SceneConfig replaceNodeInScene(SceneConfig scene, String id, Node replacement) {
        return scene.withRoots(replaceInList(scene.roots(), id, replacement));
    }

    public float[] selectedWorldBounds(Function<String, WorkbenchMeshData> meshLookup) {
        if (selectedCollisionBoxId != null || isEditingDoorHinge() || isEditingCouplerHandle()) return null;
        List<Node> targets = effectiveSelectedTopNodes();
        if (targets.isEmpty() && selectedNodeId != null) {
            Node single = findNode(selectedNodeId);
            if (single != null) targets = List.of(single);
        }
        if (targets.isEmpty()) return null;
        float[] acc = new float[]{
                Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY
        };
        for (Node node : targets) {
            Mat4 parentMat = parentWorldMatrixOfNode(node.id());
            if (parentMat != null) {
                accumulateBounds(node, parentMat, acc, meshLookup);
            }
        }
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
