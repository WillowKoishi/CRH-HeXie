package willow.train.hexie.itrains;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.panel.ITrainsPresets;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.SignageCellData;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.BoxRay;
import willow.train.hexie.base.spatial.SpatialPicker;
import willow.train.hexie.base.spatial.SurfaceIndex;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.PartCatalog;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.LuggageRack;
import willow.train.hexie.custom.sticker.StickerChunkIndex;
import willow.train.hexie.custom.sticker.StickerData;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.render.GizmoOverlaySubmission.GizmoPrimitive;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.signage.PanelDisplayLayout;
import willow.train.hexie.signage.PanelMarkingProfile;
import willow.train.hexie.signage.PreviewSignage;

/** Camera, picking, editing and layer placement for the iTrains carriage preview. */
public final class ITrains3DStageState {

    // Exact animation, camera, drag, and outline constants verbatim from iTrainsCarriageFlowViewport
    public static final double SHELL_ANIM_SECONDS = 0.65;
    public static final double RESET_ANIM_SECONDS = 0.45;
    public static final double SWITCH_ANIM_SECONDS = 0.52;

    public static final float DEFAULT_PITCH = 28.0f;
    public static final float MIN_PITCH = -20.0f;
    public static final float MAX_PITCH = 80.0f;
    public static final float MIN_ZOOM = 0.55f;
    public static final float MAX_ZOOM = 2.8f;
    public static final double DEFAULT_YAW_ALONG_Z = 142.0;
    public static final double DEFAULT_YAW_ALONG_X = 232.0;

    public static final float STEP_COARSE_M = 0.5f;
    public static final float STEP_FINE_PX_M = 1.0f / 16.0f; // 62.5mm
    public static final double DRAG_START_SLOP_PX = 2.5;
    public static final long FINGERPRINT_POLL_MS = 450L;
    public static final double SHELL_LIFT_HEIGHT = 4.0;

    public static final int COLOR_EDIT_OUTLINE = 0xFFFFD86B;
    public static final int COLOR_DRAG_OUTLINE = 0xFF55E0FF;
    public static final int COLOR_DRAG_ACTIVE = 0xFF62FF9E;
    public static final int COLOR_PLANE_AXIS = 0xAA62FF9E;

    public static final AABB FALLBACK_PICK_BOX = new AABB(0.1, 0.1, 0.1, 0.9, 0.9, 0.9);
    public static final AABB SEAT_LOCAL_BOUNDS = FreePlaceConfig.SEAT_DEFAULT_OUTLINE;
    public static final double STICKER_DEFAULT_OUTWARD = 0.015;
    public static final double STICKER_HIT_MARGIN = 0.04;
    public static final double STICKER_PRIORITY_EPS = 0.08;
    public static final double AXIS_GIZMO_ARM = 1.6;
    public static final int MAX_ROOT_OUTLINE_SIBLINGS = 24;

    public static final String HUD_HINT = "gui.hexie.itrains.overview.carriage_flow.hint";
    public static final String HUD_HINT_DRAG = "gui.hexie.itrains.overview.carriage_flow.hint_drag";
    public static final String HUD_STEP_COARSE = "gui.hexie.itrains.overview.carriage_flow.step_coarse";
    public static final String HUD_STEP_FINE = "gui.hexie.itrains.overview.carriage_flow.step_fine";
    public static final String HINT_STICKER_WINDOW = "gui.hexie.itrains.overview.carriage_flow.sticker_window_hint";
    public static final String HINT_STICKER_DECAL = "gui.hexie.itrains.overview.carriage_flow.sticker_decal_hint";
    public static final String HINT_FREE_PLACE = "gui.hexie.itrains.overview.carriage_flow.freeplace_hint";
    public static final String HINT_HIDE_SHELL = "gui.hexie.itrains.overview.carriage_flow.hide_shell";
    public static final String HINT_SHOW_SHELL = "gui.hexie.itrains.overview.carriage_flow.show_shell";
    public static final String HINT_RESET_VIEW = "gui.hexie.itrains.overview.carriage_flow.reset_view";
    public static final String HINT_EDITABLE_PART = "gui.hexie.itrains.overview.carriage_flow.part_hint";

    private static final long GROUP_CUR_INTERIOR = 0x69545233_00000010L;
    private static final long GROUP_CUR_SHELL = 0x69545233_00000011L;
    // As in FlowPlacement the tread lies RAIL_SURFACE_HEIGHT below the mount cell center.
    // The model lift is already part of each bogey mesh transform.
    private static final double RAIL_DEPTH_BELOW_BOGEY_CELL = BogeyTuning.RAIL_SURFACE_HEIGHT - 0.5;
    private static final double RAY_NEAR_OFFSET = 200.0;
    private static final float GIZMO_LINE_WIDTH = 2.0f;

    // ---- Public Contract Records ----

    /** Exterior vehicle marking panel surface geometry (real facing, bounds, slots, depth, and optional curved profile). */
    public record VehicleMarkingGeometry(
            AABB bounds,
            int slots,
            double depth,
            double harmonyOffsetY,
            Face facing,
            PanelMarkingProfile profile
    ) implements PreviewSignage.PanelGeometry {
        public static final AABB DEFAULT_BOUNDS = new AABB(0.0, 0.0, 0.0, 1.0, 1.0, 1.0);

        public VehicleMarkingGeometry(AABB bounds, int slots, double depth, double harmonyOffsetY, Face facing) {
            this(bounds, slots, depth, harmonyOffsetY, facing, null);
        }

        public VehicleMarkingGeometry {
            bounds = bounds == null ? DEFAULT_BOUNDS : bounds;
            slots = Math.max(1, Math.min(2, slots));
            depth = Double.isFinite(depth) ? depth : (1.0 / 16.0);
            harmonyOffsetY = Double.isFinite(harmonyOffsetY) ? harmonyOffsetY : 0.0;
            facing = facing == null ? Face.NORTH : facing;
        }

        @Override
        public PreviewSignage.MarkingSurface markings(PanelMarkingProfile inferred) {
            if (profile != null) return PreviewSignage.MarkingSurface.of(profile);
            // An editor-supplied plane can override the stock curvature of the underlying model.
            if (inferred.isCurved() && Math.abs(depth - inferred.markingDepth()) < 1e-4
                    && Math.abs(harmonyOffsetY - inferred.harmonyOffsetY()) < 1e-4) {
                return PreviewSignage.MarkingSurface.of(inferred);
            }
            return new PreviewSignage.MarkingSurface(null, depth, harmonyOffsetY);
        }
    }

    /** Immutable representation of one block cell inside the 3D overview stage scene. */
    public record StageCell(
            Cell localCell,
            BlockId blockId,
            Map<String, String> properties,
            Cell rootCell,
            CellPayload payload,
            boolean shell,
            List<AABB> localShapeBoxes,
            List<ITrainsCategory> editableCategories,
            String displayName,
            VehicleMarkingGeometry markingGeo,
            PartCatalog.Extension extension
    ) {
        public StageCell(Cell localCell, BlockId blockId, Map<String, String> properties, Cell rootCell,
                         CellPayload payload, boolean shell, List<AABB> localShapeBoxes,
                         List<ITrainsCategory> editableCategories, String displayName, VehicleMarkingGeometry markingGeo) {
            this(localCell, blockId, properties, rootCell, payload, shell, localShapeBoxes, editableCategories,
                    displayName, markingGeo, PartCatalog.Extension.NONE);
        }
        public StageCell {
            Objects.requireNonNull(localCell, "localCell");
            Objects.requireNonNull(blockId, "blockId");
            properties = copyProperties(properties);
            rootCell = rootCell == null ? localCell : rootCell;
            localShapeBoxes = copyBoxes(localShapeBoxes);
            editableCategories = filterEditableCategories(editableCategories, payload, markingGeo);
            displayName = displayName == null ? blockId.toString() : displayName;
        }

        public boolean editable() {
            return !editableCategories.isEmpty();
        }

        public boolean isFreePlace() {
            return payload instanceof FreePlaceCellData || isFreePlaceBlockPath(blockId.path());
        }

        public boolean isBogey() {
            if (payload instanceof BogeyCellData) return true;
            if (payload instanceof HeadCellData.Crh2Head crh2 && crh2.bogeyEnabled()) return true;
            // A member can inherit a bogey editor without being another physical mount.
            return isStandaloneBogeyPath(blockId.path());
        }

        public StageCell withPayload(CellPayload nextPayload) {
            return new StageCell(localCell, blockId, properties, rootCell, nextPayload,
                    shell, localShapeBoxes, editableCategories, displayName, markingGeo, extension);
        }
    }

    /** Immutable representation of a stage sticker covering BOTH {@link StickerMode#WINDOW} and {@link StickerMode#DECAL}. */
    public record StageSticker(
            StickerEntry entry,
            boolean fromRunningAttachment
    ) {
        public StageSticker {
            Objects.requireNonNull(entry, "entry");
        }

        public StageSticker withOffset(float nextU, float nextV) {
            StickerEntry updated = entry.mode() == StickerMode.WINDOW
                    ? entry.withWindow(entry.window().withOffset(nextU, nextV))
                    : entry.withDecal(entry.decal().withOffset(nextU, nextV));
            return new StageSticker(updated, fromRunningAttachment);
        }
    }

    /** Complete immutable 3D stage scene with unified {@code (centerX, centerY, centerZ)} centering. */
    public record StageScene(
            ITrainsSnapshot.CarriageSnapshot snapshot,
            double centerX,
            double centerY,
            double centerZ,
            boolean alongX,
            boolean reversed,
            List<StageCell> cells,
            List<StageSticker> stickers,
            List<BogeyAttachmentPayload> attachedBogeys
    ) {
        public StageScene(
                ITrainsSnapshot.CarriageSnapshot snapshot,
                double centerX,
                double centerY,
                double centerZ,
                boolean alongX,
                List<StageCell> cells,
                List<StageSticker> stickers) {
            this(snapshot, centerX, centerY, centerZ, alongX, false, cells, stickers, List.of());
        }

        public StageScene(
                ITrainsSnapshot.CarriageSnapshot snapshot,
                double centerX,
                double centerY,
                double centerZ,
                boolean alongX,
                boolean reversed,
                List<StageCell> cells,
                List<StageSticker> stickers) {
            this(snapshot, centerX, centerY, centerZ, alongX, reversed, cells, stickers, List.of());
        }

        public StageScene {
            snapshot = snapshot == null ? ITrainsSnapshot.CarriageSnapshot.EMPTY : snapshot;
            cells = cells == null || cells.isEmpty() ? List.of() : List.copyOf(cells);
            stickers = stickers == null || stickers.isEmpty() ? List.of() : List.copyOf(stickers);
            attachedBogeys = attachedBogeys == null || attachedBogeys.isEmpty() ? List.of() : List.copyOf(attachedBogeys);
            if (!Double.isFinite(centerX) || !Double.isFinite(centerY) || !Double.isFinite(centerZ)) {
                SceneBounds bounds = SceneBounds.of(cells, stickers, attachedBogeys);
                if (!Double.isFinite(centerX)) centerX = bounds.centerX();
                if (!Double.isFinite(centerY)) centerY = bounds.centerY();
                if (!Double.isFinite(centerZ)) centerZ = bounds.centerZ();
            }
        }

        /**
         * Builds a {@link StageScene} with automatic unified {@code (centerX, centerY, centerZ)}
         * centering and axis detection ({@code alongX} from bogey axis votes, falling back to
         * horizontal span comparison or {@code snapshot.alongX()}).
         */
        public static StageScene of(
                ITrainsSnapshot.CarriageSnapshot snapshot,
                List<StageCell> cells,
                List<StageSticker> stickers) {
            return of(snapshot, cells, stickers, null, false, List.of());
        }

        /** Builds a {@link StageScene} with automatic unified centering and optional explicit {@code alongX} override. */
        public static StageScene of(
                ITrainsSnapshot.CarriageSnapshot snapshot,
                List<StageCell> cells,
                List<StageSticker> stickers,
                Boolean explicitAlongX) {
            return of(snapshot, cells, stickers, explicitAlongX, false, List.of());
        }

        /** Builds a {@link StageScene} with automatic unified centering, optional {@code alongX} override, and 180-degree reversal flag. */
        public static StageScene of(
                ITrainsSnapshot.CarriageSnapshot snapshot,
                List<StageCell> cells,
                List<StageSticker> stickers,
                Boolean explicitAlongX,
                boolean reversed) {
            return of(snapshot, cells, stickers, explicitAlongX, reversed, List.of());
        }

        /** Builds a {@link StageScene} including attached bogeys ({@link BogeyAttachmentPayload}). */
        public static StageScene of(
                ITrainsSnapshot.CarriageSnapshot snapshot,
                List<StageCell> cells,
                List<StageSticker> stickers,
                Boolean explicitAlongX,
                boolean reversed,
                List<BogeyAttachmentPayload> attachedBogeys) {
            ITrainsSnapshot.CarriageSnapshot safeSnap = snapshot == null
                    ? ITrainsSnapshot.CarriageSnapshot.EMPTY : snapshot;
            List<StageCell> safeCells = cells == null || cells.isEmpty() ? List.of() : List.copyOf(cells);
            List<StageSticker> safeStickers = stickers == null || stickers.isEmpty() ? List.of() : List.copyOf(stickers);
            List<BogeyAttachmentPayload> safeAttached = attachedBogeys == null || attachedBogeys.isEmpty()
                    ? List.of() : List.copyOf(attachedBogeys);
            SceneBounds bounds = SceneBounds.of(safeCells, safeStickers, safeAttached);
            boolean axisX = explicitAlongX != null ? explicitAlongX : bounds.alongX(safeSnap.alongX());
            return new StageScene(safeSnap, bounds.centerX(), bounds.centerY(), bounds.centerZ(), axisX, reversed,
                    safeCells, safeStickers, safeAttached);
        }

        public boolean isEmpty() {
            return cells.isEmpty() && stickers.isEmpty() && attachedBogeys.isEmpty();
        }

        public StageScene withUpdatedSticker(UUID stickerId, float nextU, float nextV) {
            if (stickerId == null || stickers.isEmpty()) return this;
            List<StageSticker> next = new ArrayList<>(stickers.size());
            boolean changed = false;
            for (StageSticker s : stickers) {
                if (stickerId.equals(s.entry().id())) {
                    next.add(s.withOffset(nextU, nextV));
                    changed = true;
                } else {
                    next.add(s);
                }
            }
            return changed
                    ? new StageScene(snapshot, centerX, centerY, centerZ, alongX, reversed, cells, next, attachedBogeys)
                    : this;
        }

        public StageScene withUpdatedFreePlace(Cell targetCell, float nextOx, float nextOy, float nextOz) {
            if (targetCell == null || cells.isEmpty()) return this;
            List<StageCell> next = new ArrayList<>(cells.size());
            boolean changed = false;
            for (StageCell c : cells) {
                if (targetCell.equals(c.localCell()) && c.payload() instanceof FreePlaceCellData fp) {
                    next.add(c.withPayload(fp.withOffset(nextOx, nextOy, nextOz)));
                    changed = true;
                } else {
                    next.add(c);
                }
            }
            return changed
                    ? new StageScene(snapshot, centerX, centerY, centerZ, alongX, reversed, next, stickers, attachedBogeys)
                    : this;
        }
    }

    /** Draggable planar Sticker (WINDOW or DECAL) or FreePlace target in centered viewport world coordinates. */
    public record DragTarget(
            boolean isSticker,
            UUID stickerId,
            Cell cell,
            String label,
            Vec planeOrigin,
            Vec planeNormal,
            Vec axisU,
            Vec axisV,
            Vec currentCenter,
            StickerEntry sticker,
            FreePlaceConfig freePlace
    ) {
        public DragTarget {
            Objects.requireNonNull(cell, "cell");
            label = label == null ? "" : label;
            Objects.requireNonNull(planeOrigin, "planeOrigin");
            Objects.requireNonNull(planeNormal, "planeNormal");
            Objects.requireNonNull(axisU, "axisU");
            Objects.requireNonNull(axisV, "axisV");
            Objects.requireNonNull(currentCenter, "currentCenter");
        }

        public boolean isWindowSticker() {
            return isSticker && sticker != null && sticker.mode() == StickerMode.WINDOW;
        }

        public boolean isDecalSticker() {
            return isSticker && sticker != null && sticker.mode() == StickerMode.DECAL;
        }
    }

    /** Result of ray picking against drag handles and exact non-hidden block shapes. */
    public record PickResult(int dragTargetIndex, StageCell hoveredCell) {
        public static final PickResult NONE = new PickResult(-1, null);

        public boolean isEmpty() {
            return dragTargetIndex < 0 && hoveredCell == null;
        }

        public boolean isDragTarget() {
            return dragTargetIndex >= 0;
        }

        public boolean isEditableCell() {
            return dragTargetIndex < 0 && hoveredCell != null;
        }
    }

    /** Committed strong-typed drag operation dispatched on mouse release (ZERO SNBT!). */
    public record DragCommit(ITrainsDragOp op) {
        public DragCommit {
            Objects.requireNonNull(op, "op");
        }
    }

    /** Pure localization tooltip descriptor (lang key + arguments). */
    public record TooltipSpec(String langKey, Object[] args) {
        public TooltipSpec {
            Objects.requireNonNull(langKey, "langKey");
            args = args == null ? new Object[0] : args.clone();
        }

        public static TooltipSpec of(String langKey, Object... args) {
            return new TooltipSpec(langKey, args);
        }
    }

    /** 3D pick ray in centered viewport world coordinates. */
    public record Ray(Vec origin, Vec dir) {
        public Ray {
            Objects.requireNonNull(origin, "origin");
            Objects.requireNonNull(dir, "dir");
        }
    }

    /** Poses take carriage coordinates into the centered space used for picking. */
    public record CarriagePose(RenderPose transform, float opacity, float shellVisibility) {}

    public record StageFrame(
            double scale, Vec lookAt, CarriagePose current, CarriagePose exiting,
            List<GizmoPrimitive> guides, String hudKey, boolean dragging, float deltaU, float deltaV
    ) {}

    // ---- Internal Precomputed Scene Metrics & Active Drag State ----

    private record SceneMetrics(
            int spanX, int spanY, int spanZ,
            boolean hasShell,
            boolean hasBogeys,
            double railTopYInSceneSpace,
            double railCenterX,
            double railCenterZ,
            Map<Cell, StageCell> cellsByPos,
            Map<Cell, List<StageCell>> cellsByRoot,
            Map<UUID, Boolean> stickerShellById,
            Map<UUID, Double> stickerSurfaceOutById
    ) {
        static final SceneMetrics EMPTY = new SceneMetrics(
                1, 1, 1,
                false, false, -RAIL_DEPTH_BELOW_BOGEY_CELL, 0.5, 0.5,
                Map.of(), Map.of(), Map.of(), Map.of());

        int longSpan(boolean alongX) {
            return alongX ? spanX : spanZ;
        }
    }

    private static final class ActiveDrag {
        final int targetIndex;
        final DragTarget target;
        final double startHitU;
        final double startHitV;
        final float origU;
        final float origV;
        final float origOx;
        final float origOy;
        final float origOz;
        float curU;
        float curV;
        float curOx;
        float curOy;
        float curOz;
        float lastDeltaU;
        float lastDeltaV;
        boolean fineMode;

        ActiveDrag(int targetIndex, DragTarget target, StickerPlaneMath.UV hit) {
            this.targetIndex = targetIndex;
            this.target = target;
            startHitU = hit.u();
            startHitV = hit.v();
            origU = curU = target.isSticker() ? offsetU(target.sticker()) : 0;
            origV = curV = target.isSticker() ? offsetV(target.sticker()) : 0;
            origOx = curOx = target.isSticker() ? 0 : target.freePlace().offsetX();
            origOy = curOy = target.isSticker() ? 0 : target.freePlace().offsetY();
            origOz = curOz = target.isSticker() ? 0 : target.freePlace().offsetZ();
        }

        boolean changed() {
            if (target.isSticker()) {
                return Math.abs(curU - origU) > 1e-4f || Math.abs(curV - origV) > 1e-4f;
            }
            return Math.abs(curOx - origOx) > 1e-4f
                    || Math.abs(curOy - origOy) > 1e-4f
                    || Math.abs(curOz - origOz) > 1e-4f;
        }
    }

    // ---- Mutable Stage State ----

    private StageScene currentScene;
    private SceneMetrics currentMetrics = SceneMetrics.EMPTY;
    private StageScene exitingScene;
    private SceneMetrics exitingMetrics = SceneMetrics.EMPTY;

    private List<DragTarget> dragTargets = List.of();
    private List<StickerShape> stickerShapes = List.of();
    private List<PickBox> pickBoxes = List.of();
    private SurfaceIndex.PartBounds pickBounds;

    private long sceneRevision = 1L;
    private long dynamicRevision = 1L;
    private int visibleCategoryMask = ITrainsCategory.ALL_MASK;

    // Carriage switch animation state
    private double switchStartedAt = Double.NEGATIVE_INFINITY;
    private double switchProgress = 1.0;
    private int switchStepDir = 0;
    private double switchSlideDist = 16.0;
    private float exitingShellVisibility = 1.0f;
    private float switchFromBaseScale = 0.0f;
    private float lastComputedBaseScale = 0.0f;

    // Orbit / zoom / track pan camera state
    private double yaw = DEFAULT_YAW_ALONG_Z;
    private double pitch = DEFAULT_PITCH;
    private double zoom = 1.0;
    private double panTrack = 0.0;
    private boolean cameraInitialized = false;

    // Smooth camera reset state
    private boolean resettingView = false;
    private double resetFromYaw;
    private double resetFromPitch;
    private double resetFromZoom;
    private double resetFromPan;
    private double resetTargetYaw;
    private double resetTargetPitch;
    private double resetTargetZoom;
    private double resetTargetPan;
    private Vec focusOffset = Vec.ZERO;
    private Vec resetFromFocus = Vec.ZERO;
    private Vec resetTargetFocus = Vec.ZERO;
    private double resetStartedAt = Double.NEGATIVE_INFINITY;

    // Shell wall+roof cutaway animation state
    private float shellVisibility = 1.0f;
    private final ITrainsCutaway cutaway = new ITrainsCutaway();
    private float fromShell = 1.0f;
    private float targetShell = 1.0f;
    private double shellStartedAt = Double.NEGATIVE_INFINITY;

    // Hover & planar drag state
    private PickResult hoveredPick = PickResult.NONE;
    private ActiveDrag activeDrag = null;
    private double lastAnimatedNowSec = Double.NaN;
    private int lastVpW = 320;
    private int lastVpH = 180;

    // ---- Configuration & Lifecycle ----
    /** Updates the active category bitmask used to filter editable block picking. */
    public void setVisibleCategoryMask(int mask) {
        if (this.visibleCategoryMask != mask) clearHover();
        this.visibleCategoryMask = mask;
    }

    /**
     * Loads {@code next} as the active carriage scene. When {@code switchDir != 0} and a previous
     * scene is present, preserves the previous scene as {@code exitingScene} for a simultaneous
     * {@value #SWITCH_ANIM_SECONDS}s along-track slide transition.
     */
    public void setScene(StageScene next, int switchDir, double nowSec) {
        if (next == null) {
            clear();
            return;
        }
        SceneMetrics nextMetrics = analyzeScene(next);
        boolean isCarriageSwitch = switchDir != 0 && currentScene != null && !currentScene.isEmpty() && !next.isEmpty();

        if (isCarriageSwitch) {
            this.exitingScene = this.currentScene;
            this.exitingMetrics = this.currentMetrics;
            this.exitingShellVisibility = this.shellVisibility;
            this.switchStepDir = Integer.compare(switchDir, 0);
            int oldSpan = exitingMetrics.longSpan(exitingScene.alongX());
            int newSpan = nextMetrics.longSpan(next.alongX());
            this.switchSlideDist = Math.max(8.0, ((double) oldSpan + newSpan) * 0.5 + 3.0);
            this.switchFromBaseScale = lastComputedBaseScale;
            this.switchStartedAt = Double.isFinite(nowSec) ? nowSec : 0.0;
            this.switchProgress = 0.0;
            this.panTrack = 0.0;
            this.focusOffset = Vec.ZERO;
            this.resettingView = false;
            // Preserve the user's orbit relative to the track, including the return trip.
            this.yaw += axisTurn(exitingScene.alongX(), next.alongX());
        } else {
            this.exitingScene = null;
            this.exitingMetrics = SceneMetrics.EMPTY;
            this.switchStartedAt = Double.NEGATIVE_INFINITY;
            this.switchProgress = 1.0;
            this.switchStepDir = 0;
            this.lastComputedBaseScale = 0.0f;
        }

        this.currentScene = next;
        this.currentMetrics = nextMetrics;
        cutaway.load(next, nextMetrics.cellsByPos());
        int snapMask = next.snapshot().visibleCategoryMask();
        this.visibleCategoryMask = snapMask != 0 ? snapMask : ITrainsCategory.ALL_MASK;

        this.activeDrag = null;
        this.hoveredPick = PickResult.NONE;
        this.sceneRevision++;
        this.dynamicRevision++;
        rebuildTargets(true);

        if (!isCarriageSwitch && !cameraInitialized) {
            resetCameraImmediate();
        }
        this.panTrack = MathClamp.clamp(this.panTrack, -maxTrackPan(), maxTrackPan());
        cutaway.orbit(yaw, pitch);
    }

    /** Clears all scenes, animations, overrides, hover, and drag state. */
    public void clear() {
        cutaway.load(null, Map.of());
        cutaway.set(false, ITrainsCutaway.Layers.ALL);
        this.currentScene = null;
        this.currentMetrics = SceneMetrics.EMPTY;
        this.exitingScene = null;
        this.exitingMetrics = SceneMetrics.EMPTY;
        this.dragTargets = List.of();
        this.stickerShapes = List.of();
        this.pickBoxes = List.of();
        this.pickBounds = null;
        this.switchStartedAt = Double.NEGATIVE_INFINITY;
        this.switchProgress = 1.0;
        this.switchStepDir = 0;
        this.activeDrag = null;
        this.hoveredPick = PickResult.NONE;
        this.resettingView = false;
        this.cameraInitialized = false;
        this.shellStartedAt = Double.NEGATIVE_INFINITY;
        this.fromShell = this.shellVisibility = this.targetShell = 1.0f;
        this.lastAnimatedNowSec = Double.NaN;
        this.lastComputedBaseScale = 0.0f;
    }

    // ---- Camera & Cutaway Controls ----

    public ITrainsCutaway cutaway() { return cutaway; }

    public void setCutaway(boolean near, ITrainsCutaway.Layers layers) {
        if (near == cutaway.near() && layers.equals(cutaway.layers())) return;
        var previous = cutaway.layers();
        if (layers.windows() != previous.windows() || layers.images() != previous.images()
                || layers.cargo() != previous.cargo()) dynamicRevision++;
        cutaway.set(near, layers);
        cutaway.orbit(yaw, pitch);
        cancelDrag();
        clearHover();
    }

    public boolean visible(ITrainsCutaway.Part part) {
        return (!part.exterior() || shellVisibility > .5f) && cutaway.enabled(part);
    }

    public boolean visible(StickerEntry entry) {
        return cutaway.showSticker(entry) && visible(cutaway.sticker(entry));
    }

    /** Smoothly toggles wall/roof shell cutaway over {@value #SHELL_ANIM_SECONDS}s (cancels active drag/hover). */
    public void toggleShellCutaway(double nowSec) {
        if (Double.isFinite(nowSec)) {
            animate(nowSec);
        }
        this.fromShell = this.shellVisibility;
        this.targetShell = this.targetShell > 0.5f ? 0.0f : 1.0f;
        this.shellStartedAt = Double.isFinite(nowSec) ? nowSec : 0.0;
        cancelDrag();
        this.hoveredPick = PickResult.NONE;
    }

    /** Starts a smooth {@value #RESET_ANIM_SECONDS}s shortest-arc camera reset to default yaw/pitch/zoom/pan. */
    public void startResetCamera(double nowSec) {
        startCamera(nowSec, defaultYaw(), DEFAULT_PITCH, 1, null);
    }

    public void reverseCamera(double nowSec) {
        startCamera(nowSec, yaw + 180, pitch > 78 ? DEFAULT_PITCH : pitch, zoom, null);
        resetTargetPan = panTrack;
        resetTargetFocus = focusOffset;
    }

    /** Frame a point in the original carriage coordinates, keeping track panning independent of focus. */
    public void startCamera(double nowSec, double targetYaw, double targetPitch, double targetZoom, Vec focus) {
        if (Double.isFinite(nowSec)) {
            animate(nowSec);
        }
        this.resetFromYaw = this.yaw;
        this.resetFromPitch = this.pitch;
        this.resetFromZoom = this.zoom;
        this.resetFromPan = this.panTrack;
        double diff = wrapDegrees(targetYaw - this.yaw);
        this.resetTargetYaw = this.yaw + diff;
        this.resetTargetPitch = MathClamp.clamp(targetPitch, MIN_PITCH, 90);
        this.resetTargetZoom = MathClamp.clamp(targetZoom, MIN_ZOOM, MAX_ZOOM);
        this.resetFromFocus = focusOffset;
        this.resetTargetFocus = Vec.ZERO;
        this.resetTargetPan = 0;
        if (focus != null && currentScene != null) {
            Vec p = toCentered(focus);
            boolean x = currentScene.alongX();
            resetTargetPan = MathClamp.clamp(-(x ? p.x() : p.z()), -maxTrackPan(), maxTrackPan());
            resetTargetFocus = new Vec(x ? 0 : p.x(), p.y() + (hasBogeys() ? .25 : 0), x ? p.z() : 0);
        }
        this.resetStartedAt = Double.isFinite(nowSec) ? nowSec : 0.0;
        this.resettingView = true;
    }

    /** Immediately snaps the camera to its default orientation for the current carriage axis. */
    public void resetCameraImmediate() {
        this.yaw = defaultYaw();
        this.pitch = DEFAULT_PITCH;
        this.zoom = 1.0;
        this.panTrack = 0.0;
        this.focusOffset = Vec.ZERO;
        this.resettingView = false;
        this.cameraInitialized = true;
        cutaway.orbit(yaw, pitch);
    }

    /** Right-drag free orbit rotation (exact {@code 0.65} yaw / {@code 0.55} pitch sensitivity, clamped pitch). */
    public void orbit(double dx, double dy) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy)) return;
        this.resettingView = false;
        this.yaw += dx * 0.65;
        this.pitch = MathClamp.clamp(this.pitch + dy * 0.55, MIN_PITCH, Math.max(MAX_PITCH, this.pitch));
        cutaway.orbit(yaw, pitch);
        this.hoveredPick = PickResult.NONE;
    }

    /** Middle-drag horizontal track panning clamped along {@code alongX ? X : Z}. */
    public void panAlongTrack(double dx) {
        panAlongTrack(dx, 0.0);
    }

    /** Middle-drag 2D screen-space track panning projected onto the carriage's real axis ({@code alongX ? X : Z}). */
    public void panAlongTrack(double dx, double dy) {
        if (currentScene == null || !Double.isFinite(dx) || !Double.isFinite(dy)) return;
        this.resettingView = false;
        double scale = effectiveScale(lastVpW, lastVpH);
        Vec trackAxis = currentScene.alongX() ? new Vec(1.0, 0.0, 0.0) : new Vec(0.0, 0.0, 1.0);
        Vec eyeTrack = cameraViewRotation().transformDirection(trackAxis);
        double sx = eyeTrack.x() * scale;
        double sy = -eyeTrack.y() * scale;
        double lenSq = sx * sx + sy * sy;
        if (lenSq > 1e-6) {
            double deltaBlocks = (dx * sx + dy * sy) / lenSq;
            double limit = maxTrackPan();
            this.panTrack = MathClamp.clamp(this.panTrack + deltaBlocks, -limit, limit);
        }
        this.hoveredPick = PickResult.NONE;
    }

    /** Scroll wheel zoom with exact {@code 1.12} multiplicative step clamped to {@code [MIN_ZOOM, MAX_ZOOM]}. */
    public void zoom(double scrollY) {
        if (!Double.isFinite(scrollY) || scrollY == 0.0) return;
        this.resettingView = false;
        double factor = scrollY > 0.0 ? 1.12 : (1.0 / 1.12);
        this.zoom = MathClamp.clamp(this.zoom * factor, MIN_ZOOM, MAX_ZOOM);
        clearHover();
    }

    /** Inverts the orthographic transform used by the native carriage preview. */
    public Ray screenToRay(double localMouseX, double localMouseY, int vpW, int vpH) {
        int safeW = Math.max(1, vpW);
        int safeH = Math.max(1, vpH);
        double scale = effectiveScale(safeW, safeH);
        double halfH = safeH / (2.0 * scale);
        double halfW = halfH * ((double) safeW / (double) safeH);

        double ndcX = (2.0 * localMouseX / safeW) - 1.0;
        double ndcY = 1.0 - (2.0 * localMouseY / safeH);
        double ex = ndcX * halfW;
        double ey = ndcY * halfH;

        Mat4 invRot = Mat4.rotationY(Math.toRadians(-yaw))
                .mul(Mat4.rotationX(Math.toRadians(-pitch)));
        Vec lookAt = currentLookAt();
        Vec origin = lookAt.add(invRot.transformDirection(new Vec(ex, ey, RAY_NEAR_OFFSET)));
        Vec dir = normalize(invRot.transformDirection(new Vec(0.0, 0.0, -1.0)));
        return new Ray(origin, dir);
    }

    // ---- Exact-Shape Hover & Ray Picking ----

    public record SurfaceHit(StageCell cell, Face face, Vec point, double distance) {}

    /** Raw stage coordinates can be either physical world coordinates or assembled carriage coordinates. */
    public Ray sceneRay(double x, double y, int w, int h) {
        Ray ray = screenToRay(x, y, w, h);
        Vec center = new Vec(currentScene.centerX(), currentScene.centerY(), currentScene.centerZ());
        return new Ray(center.add(toCenteredDir(ray.origin())), toCenteredDir(ray.dir()));
    }

    /** Project a raw carriage point to the top-left-relative editor viewport. */
    public Vec screenPoint(Vec point, int w, int h) {
        Vec eye = cameraViewRotation().transformDirection(toCentered(point).subtract(currentLookAt()));
        double scale = effectiveScale(w, h);
        return new Vec(w * 0.5 + scale * eye.x(), h * 0.5 - scale * eye.y(), eye.z());
    }

    /** Includes unlabelled walls and floors. Only the frontmost, visible shape accepts placement. */
    public SurfaceHit surfaceHit(Ray centeredRay) {
        if (currentScene == null || isSwitching() || !isShellSettled() || pickBounds == null) return null;
        BoxRay ray = new BoxRay(centeredRay.origin(), centeredRay.dir());
        var hit = firstShape(ray);
        if (hit == null) return null;
        PickBox box = pickBoxes.get(hit.part());
        var plane = ray.intersect(visibleBox(box), Double.POSITIVE_INFINITY);
        if (plane == null) return null;
        Face face = plane.face();
        if (currentScene.reversed() && face.dy() == 0) face = face.opposite();
        Vec center = new Vec(currentScene.centerX(), currentScene.centerY(), currentScene.centerZ());
        return new SurfaceHit(box.cell(), face, center.add(toCenteredDir(ray.point(plane.t()))), plane.t());
    }

    /** Updates hover pick against draggable Sticker/FreePlace handles and exact {@code localShapeBoxes}. */
    public PickResult updateHover(Vec rayOrigin, Vec rayDir) {
        return updateHover(rayOrigin, rayDir, this.visibleCategoryMask);
    }

    /** Updates hover pick filtered by an explicit editable-category bitmask. */
    public PickResult updateHover(Vec rayOrigin, Vec rayDir, int categoryMask) {
        if (activeDrag != null) {
            this.hoveredPick = PickResult.NONE;
            return PickResult.NONE;
        }
        this.hoveredPick = pickInternal(rayOrigin, rayDir, categoryMask);
        return this.hoveredPick;
    }

    public void clearHover() {
        this.hoveredPick = PickResult.NONE;
    }

    // ---- Planar Sticker & FreePlace Drag Lifecycle ----

    /** Begins planar dragging if the ray hits a Sticker ({@code WINDOW} or {@code DECAL}) or FreePlace handle. */
    public boolean beginDrag(Vec rayOrigin, Vec rayDir) {
        if (activeDrag != null) return false;
        if (currentScene == null || isSwitching() || !isShellSettled()) {
            return false;
        }
        PickResult hit = pickInternal(rayOrigin, rayDir, this.visibleCategoryMask);
        if (!hit.isDragTarget()) {
            return false;
        }
        int idx = hit.dragTargetIndex();
        DragTarget target = dragTargets.get(idx);
        Vec unitDir = normalizeIfValid(rayDir);
        if (unitDir == null || !isFiniteVec(rayOrigin)) {
            return false;
        }
        StickerPlaneMath.UV startUv = intersectRayPlane(
                rayOrigin, unitDir, target.planeOrigin(), target.planeNormal(), target.axisU(), target.axisV());
        if (startUv == null) {
            return false;
        }

        activeDrag = new ActiveDrag(idx, target, startUv);
        this.hoveredPick = PickResult.NONE;
        return true;
    }

    /**
     * Updates the active planar drag using {@code fineMode ? 1/16m (62.5mm) : 0.5m} grid snapping,
     * clamping Sticker offsets to {@code [-StickerData.MAX_OFFSET, +MAX_OFFSET]} and FreePlace
     * offsets to {@code [-FreePlaceConfig.MAX_OFFSET, +MAX_OFFSET]}, and live-rebaking immediately.
     */
    public boolean updateDrag(Vec rayOrigin, Vec rayDir, boolean fineMode) {
        if (activeDrag == null || currentScene == null) {
            return false;
        }
        Vec unitDir = normalizeIfValid(rayDir);
        if (unitDir == null || !isFiniteVec(rayOrigin)) {
            return false;
        }
        DragTarget target = activeDrag.target;
        StickerPlaneMath.UV curUv = intersectRayPlane(
                rayOrigin, unitDir, target.planeOrigin(), target.planeNormal(), target.axisU(), target.axisV());
        if (curUv == null) {
            return false;
        }

        float step = fineMode ? STEP_FINE_PX_M : STEP_COARSE_M;
        float rawDu = (float) (curUv.u() - activeDrag.startHitU);
        float rawDv = (float) (curUv.v() - activeDrag.startHitV);
        float snapDu = Math.round(rawDu / step) * step;
        float snapDv = Math.round(rawDv / step) * step;
        activeDrag.fineMode = fineMode;

        if (target.isSticker()) {
            float maxOff = StickerData.MAX_OFFSET;
            float nextU = MathClamp.clamp(activeDrag.origU + snapDu, -maxOff, maxOff);
            float nextV = MathClamp.clamp(activeDrag.origV + snapDv, -maxOff, maxOff);
            activeDrag.lastDeltaU = nextU - activeDrag.origU;
            activeDrag.lastDeltaV = nextV - activeDrag.origV;
            if (Math.abs(nextU - activeDrag.curU) > 1e-4f || Math.abs(nextV - activeDrag.curV) > 1e-4f) {
                activeDrag.curU = nextU;
                activeDrag.curV = nextV;
                dynamicRevision++;
            }
        } else {
            Vec delta3d = target.axisU().scale(snapDu).add(target.axisV().scale(snapDv));
            Vec localDelta = toCenteredDir(delta3d);
            float maxOff = FreePlaceConfig.MAX_OFFSET;
            float nextOx = MathClamp.clamp((float) (activeDrag.origOx + localDelta.x()), -maxOff, maxOff);
            float nextOy = MathClamp.clamp((float) (activeDrag.origOy + localDelta.y()), -maxOff, maxOff);
            float nextOz = MathClamp.clamp((float) (activeDrag.origOz + localDelta.z()), -maxOff, maxOff);
            Vec actualDelta = toCenteredDir(new Vec(
                    nextOx - activeDrag.origOx, nextOy - activeDrag.origOy, nextOz - activeDrag.origOz));
            activeDrag.lastDeltaU = (float) actualDelta.dot(target.axisU());
            activeDrag.lastDeltaV = (float) actualDelta.dot(target.axisV());
            if (Math.abs(nextOx - activeDrag.curOx) > 1e-4f
                    || Math.abs(nextOy - activeDrag.curOy) > 1e-4f
                    || Math.abs(nextOz - activeDrag.curOz) > 1e-4f) {
                activeDrag.curOx = nextOx;
                activeDrag.curOy = nextOy;
                activeDrag.curOz = nextOz;
                dynamicRevision++;
            }
        }
        return true;
    }

    /**
     * Completes an active planar drag, immediately persists the new Sticker or FreePlace pose into
     * {@code currentScene} (preventing any post-release flicker or ghosting), and returns a
     * strong-typed {@link DragCommit} wrapping {@link ITrainsDragOp}.
     */
    public Optional<DragCommit> endDrag() {
        if (activeDrag == null) {
            return Optional.empty();
        }
        ActiveDrag finished = activeDrag;
        activeDrag = null;
        if (!finished.changed() || currentScene == null) {
            return Optional.empty();
        }

        ITrainsSnapshot.CarriageSnapshot snap = currentScene.snapshot();
        ITrainsDragOp op;
        if (finished.target.isSticker()) {
            UUID sid = finished.target.stickerId();
            this.currentScene = currentScene.withUpdatedSticker(sid, finished.curU, finished.curV);
            op = snap.running()
                    ? ITrainsDragOp.MoveSticker.forRunning(snap.carriageId(), sid, finished.curU, finished.curV).clamped()
                    : ITrainsDragOp.MoveSticker.forStatic(snap.staticOrigin(), sid, finished.curU, finished.curV).clamped();
        } else {
            Cell targetCell = finished.target.cell();
            this.currentScene = currentScene.withUpdatedFreePlace(
                    targetCell, finished.curOx, finished.curOy, finished.curOz);
            op = snap.running()
                    ? ITrainsDragOp.MoveFreePlace.forRunning(
                            snap.carriageId(), targetCell, finished.curOx, finished.curOy, finished.curOz).clamped()
                    : ITrainsDragOp.MoveFreePlace.forStatic(
                            snap.staticOrigin(), targetCell, finished.curOx, finished.curOy, finished.curOz).clamped();
        }

        this.currentMetrics = analyzeScene(this.currentScene);
        cutaway.load(currentScene, currentMetrics.cellsByPos());
        this.sceneRevision++;
        this.dynamicRevision++;
        rebuildTargets(!finished.target.isSticker());
        return Optional.of(new DragCommit(op));
    }

    /** Cancels an active drag and immediately restores the item's original pre-drag position. */
    public boolean cancelDrag() {
        if (activeDrag == null) {
            return false;
        }
        activeDrag = null;
        dynamicRevision++;
        return true;
    }

    /** Advances the camera and carriage transitions without rebuilding any model geometry. */
    public StageFrame buildFrame(double nowSec, int vpW, int vpH) {
        int safeW = Math.max(1, vpW);
        int safeH = Math.max(1, vpH);
        this.lastVpW = safeW;
        this.lastVpH = safeH;
        if (Double.isFinite(nowSec)) {
            animate(nowSec);
        }

        if (currentScene == null) throw new IllegalStateException("No carriage preview loaded");

        boolean switching = isSwitching();
        this.lastComputedBaseScale = baseScale(safeW, safeH);
        double scale = Math.max(0.5, lastComputedBaseScale * zoom);
        CarriagePose current;
        CarriagePose exiting = null;
        if (switching && exitingScene != null) {
            Vec trackVec = currentScene.alongX() ? new Vec(1.0, 0.0, 0.0) : new Vec(0.0, 0.0, 1.0);
            Vec rotTrack = cameraViewRotation().transformDirection(trackVec);
            double rightTrackDir = rotTrack.x() >= 0.0 ? 1.0 : -1.0;
            double enterStart = switchStepDir * rightTrackDir * switchSlideDist;
            double newOffset = enterStart * (1.0 - switchProgress);
            double oldOffset = -enterStart * switchProgress;
            float newOpacity = MathClamp.clamp((float) (switchProgress * 1.5), 0.0f, 1.0f);
            float oldOpacity = MathClamp.clamp((float) ((1.0 - switchProgress) * 1.4), 0.0f, 1.0f);

            exiting = new CarriagePose(buildExitingAlignedPose(oldOffset), oldOpacity, exitingShellVisibility);
            current = new CarriagePose(buildCurrentBasePose(newOffset), newOpacity, shellVisibility);
        } else {
            current = new CarriagePose(buildCurrentBasePose(0.0), 1.0f, shellVisibility);
        }

        boolean dragging = activeDrag != null;
        String hudKey = dragging ? (activeDrag.fineMode ? HUD_STEP_FINE : HUD_STEP_COARSE)
                : (hasDraggableItems() ? HUD_HINT_DRAG : HUD_HINT);
        return new StageFrame(scale, currentLookAt(), current, exiting, buildGizmos(switching),
                hudKey, dragging, dragging ? activeDrag.lastDeltaU : 0f, dragging ? activeDrag.lastDeltaV : 0f);
    }

    /** Computes the localized tooltip descriptor for the currently hovered pick target, if any. */
    public Optional<TooltipSpec> hoverTooltip() {
        if (activeDrag != null || hoveredPick == null || hoveredPick.isEmpty() || currentScene == null) {
            return Optional.empty();
        }
        if (hoveredPick.isDragTarget()) {
            DragTarget target = dragTargets.get(hoveredPick.dragTargetIndex());
            if (target.isWindowSticker()) {
                return Optional.of(TooltipSpec.of(HINT_STICKER_WINDOW));
            }
            if (target.isDecalSticker()) {
                return Optional.of(TooltipSpec.of(HINT_STICKER_DECAL));
            }
            return Optional.of(TooltipSpec.of(HINT_FREE_PLACE));
        }
        StageCell cell = hoveredPick.hoveredCell();
        if (cell != null) {
            List<ITrainsCategory> cats = visibleEditableCategories(cell);
            if (!cats.isEmpty()) {
                return Optional.of(TooltipSpec.of(HINT_EDITABLE_PART, cell.displayName(), cats.size()));
            }
        }
        return Optional.empty();
    }

    // ---- Pure-Java Discovery & Classification Helpers ----

    /**
     * Collects ALL static world stickers ({@link StickerMode#WINDOW} AND {@link StickerMode#DECAL})
     * overlapping {@code [minCell, maxCell]} from {@link StickerChunkIndex}.
     */
    public static List<StageSticker> collectStaticStickers(StickerChunkIndex index, Cell minCell, Cell maxCell) {
        if (index == null || minCell == null || maxCell == null) {
            return List.of();
        }
        List<StickerEntry> raw = index.entriesInRegion(minCell, maxCell);
        if (raw.isEmpty()) {
            return List.of();
        }
        List<StageSticker> out = new ArrayList<>(raw.size());
        for (StickerEntry entry : raw) {
            out.add(new StageSticker(entry, false));
        }
        return List.copyOf(out);
    }

    /**
     * Collects ALL running-carriage attachment stickers ({@link StickerMode#WINDOW} AND {@link StickerMode#DECAL})
     * from {@link TypedCellSnapshot#stickers()}, deduplicated by sticker UUID.
     */
    public static List<StageSticker> collectRunningStickers(Collection<TypedCellSnapshot> cells) {
        if (cells == null || cells.isEmpty()) {
            return List.of();
        }
        Map<UUID, StageSticker> byId = new LinkedHashMap<>();
        for (TypedCellSnapshot cell : cells) {
            if (cell == null) continue;
            for (StickerAttachmentPayload sap : cell.stickers()) {
                StickerEntry entry = StickerEntry.fromAttachmentPayload(sap);
                byId.putIfAbsent(entry.id(), new StageSticker(entry, true));
            }
        }
        return byId.isEmpty() ? List.of() : List.copyOf(byId.values());
    }

    /**
     * Resolves editable {@link ITrainsCategory} list for a discovered cell verbatim to original
     * {@code CreateiTrainsCarriageFlowExtractor}: strictly skips blank {@link SignageCellData.VehicleMarkingPanel}
     * cells when deciding {@link ITrainsCategory#MODERN_MARKING} and {@link ITrainsCategory#PANEL_TEXT}.
     */
    public static List<ITrainsCategory> resolveEditableCategories(TypedCellSnapshot cell, int markingSlots) {
        Objects.requireNonNull(cell, "cell");
        return resolveEditableCategories(
                cell.blockId(), cell.properties(), cell.payloadOrNull(),
                cell.markingSurface(), cell.passengerDisplay(), markingSlots);
    }

    /**
     * Resolves editable {@link ITrainsCategory} list from typed cell data with exact non-blank marking filtering.
     */
    public static List<ITrainsCategory> resolveEditableCategories(
            BlockId blockId,
            Map<String, String> properties,
            CellPayload payload,
            boolean markingSurface,
            boolean passengerDisplay,
            int markingSlots) {
        Objects.requireNonNull(blockId, "blockId");
        Map<String, String> props = properties == null ? Map.of() : properties;
        EnumSet<ITrainsCategory> cats = EnumSet.noneOf(ITrainsCategory.class);

        if (payload instanceof SignageCellData.CarriageTypeSign) {
            cats.add(ITrainsCategory.CARRIAGE_TYPE);
        } else if (payload instanceof SignageCellData.LacqueredBoard) {
            cats.add(ITrainsCategory.LACQUERED_BOARD);
        } else if (payload instanceof SignageCellData.CarriageNoSign) {
            cats.add(ITrainsCategory.CARRIAGE_NO);
        } else if (payload instanceof SignageCellData.TrainSpeedSign) {
            cats.add(ITrainsCategory.TRAIN_SPEED);
        } else if (payload instanceof HeadCellData.Crh2Head crh2) {
            cats.add(ITrainsCategory.HEAD_NUMBER);
            if (crh2.bogeyEnabled()) {
                cats.add(ITrainsCategory.BOGEY);
            }
        } else if (payload instanceof HeadCellData.Ss7dHead) {
            cats.add(ITrainsCategory.HEAD_NUMBER);
        } else if (markingSurface && payload instanceof SignageCellData.VehicleMarkingPanel vmp) {
            if (vmp.hasAnyMarkingText()) {
                cats.add(ITrainsCategory.MODERN_MARKING);
            }
            int slots = Math.min(2, markingSlots);
            for (int s = 0; s < slots; s++) {
                if (!vmp.label(s).text().isBlank()) {
                    cats.add(ITrainsCategory.PANEL_TEXT);
                    break;
                }
            }
        } else if (payload instanceof BogeyCellData) {
            cats.add(ITrainsCategory.BOGEY);
        }

        if (ITrainsPresets.ENDFACE_25G_ID.equals(blockId)
                || (payload instanceof CouplerCellData coupler && coupler.endFace25g().isPresent())) {
            cats.add(ITrainsCategory.ENDFACE_25G);
        }

        if (passengerDisplay && PanelDisplayLayout.numberLayout(blockId, props).hasNumber()) {
            cats.add(ITrainsCategory.ELECTRONIC_NUMBER);
        }

        if (ITrainsCarriageFacets.isAppearanceBlock(blockId)) {
            cats.add(ITrainsCategory.APPEARANCE);
        }

        if (isStandaloneBogeyPath(blockId.path())) {
            cats.add(ITrainsCategory.BOGEY);
        }

        return cats.isEmpty() ? List.of() : List.copyOf(cats);
    }

    /** Estimates carriage floor Y coordinate (relative to {@code minY}) matching {@code CreateiTrainsCarriageFlowExtractor}. */
    public static int estimateFloorY(Collection<StageCell> cells, Predicate<StageCell> floorPanel) {
        if (cells == null || cells.isEmpty()) return 0;
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (StageCell c : cells) {
            if (c == null) continue;
            minY = Math.min(minY, c.localCell().y());
            maxY = Math.max(maxY, c.localCell().y());
        }
        if (minY == Integer.MAX_VALUE) return 0;
        int spanY = maxY - minY + 1;
        Map<Integer, Integer> floorVotes = new HashMap<>();
        int maxBogeyY = -1;
        for (StageCell c : cells) {
            if (c == null) continue;
            int ny = c.localCell().y() - minY;
            if (c.isBogey()) {
                if (ny > maxBogeyY) maxBogeyY = ny;
                continue;
            }
            String path = c.blockId().path();
            if (floorPanel.test(c) || path.contains("floor") || path.contains("slab_")) {
                floorVotes.merge(ny, 1, Integer::sum);
            }
        }
        if (!floorVotes.isEmpty()) {
            int bestY = 0;
            int bestCount = -1;
            for (var e : floorVotes.entrySet()) {
                if (e.getValue() > bestCount || (e.getValue() == bestCount && e.getKey() < bestY)) {
                    bestCount = e.getValue();
                    bestY = e.getKey();
                }
            }
            return bestY;
        }
        if (maxBogeyY >= 0) {
            return Math.min(spanY - 1, maxBogeyY + 1);
        }
        return Math.min(spanY - 1, 1);
    }

    // Legacy and third-party blocks without panel extension metadata use path fragments.
    private static final String[] INTERIOR_PARTS = {
            "bogey", "coupler", "floor", "skirt", "seat", "bed", "berth", "table", "toilet", "boiler",
            "boiling_water", "controls", "chair", "bench", "sink", "counter", "cabinet", "battery",
            "underframe", "chassis"
    };
    private static final String[] SHELL_PARTS = {
            "carport", "roof", "ceiling", "air_condition", "ventiduct", "pantograph", "insulator",
            "lacquered_board", "carriage_type", "carriage_no", "train_speed", "display_panel",
            "side_display", "end_face", "endface"
    };
    private static final String[] WALL_PARTS = {"panel", "window", "glass", "pane", "door", "wall"};

    private static boolean containsAny(String path, String[] names) {
        for (String name : names) {
            if (path.contains(name)) return true;
        }
        return false;
    }

    /** Members inherit the root's cutaway layer. Known panel extensions override path and position. */
    public static boolean classifyShell(
            BlockId blockId,
            Cell localCell,
            int minX, int minY, int minZ,
            int spanX, int spanY, int spanZ,
            int floorY,
            boolean alongX,
            boolean isBogey,
            boolean isFreePlace,
            PartCatalog.Extension extension) {
        if (isBogey || isFreePlace) return false;
        if (extension == PartCatalog.Extension.ROOF || extension == PartCatalog.Extension.SIDE) return true;
        if (extension == PartCatalog.Extension.FLOOR || extension == PartCatalog.Extension.SKIRT) return false;

        String path = blockId == null ? "" : blockId.path();
        if (containsAny(path, INTERIOR_PARTS)) return false;
        if (containsAny(path, SHELL_PARTS)) return true;

        int y = localCell.y() - minY;
        if (y <= floorY) return false;
        boolean top = y >= spanY - 1;
        boolean edgeX = spanX >= 3 && (localCell.x() == minX || localCell.x() - minX == spanX - 1);
        boolean edgeZ = spanZ >= 3 && (localCell.z() == minZ || localCell.z() - minZ == spanZ - 1);
        boolean outerSide = alongX ? edgeZ : edgeX;
        boolean end = alongX ? edgeX : edgeZ;
        return outerSide || (top && spanY >= 3) || ((end || top) && containsAny(path, WALL_PARTS));
    }

    /** Prefer the floor for seats, then adjacent support in the direction of the offset. */
    public static Face inferFreePlacePlaneNormal(Cell pos, FreePlaceConfig cfg, Map<Cell, StageCell> cellsByPos) {
        if (ITrainsRackLayout.isRack(cfg)) return ITrainsRackLayout.front(cfg);
        if (cfg != null && cfg.model().seat()) {
            return Face.UP;
        }
        if (hasSupportCell(cellsByPos, offsetCell(pos, Face.DOWN))) {
            return Face.UP;
        }
        Face bestHoriz = null;
        double bestBias = -Double.MAX_VALUE;
        Face[] horizontals = {Face.NORTH, Face.SOUTH, Face.WEST, Face.EAST};
        for (Face dir : horizontals) {
            if (!hasSupportCell(cellsByPos, offsetCell(pos, dir))) continue;
            double bias = cfg == null ? 0.0 : (cfg.offsetX() * dir.dx() + cfg.offsetZ() * dir.dz());
            if (bias > bestBias) {
                bestBias = bias;
                bestHoriz = dir.opposite();
            }
        }
        if (bestHoriz != null) {
            return bestHoriz;
        }
        if (hasSupportCell(cellsByPos, offsetCell(pos, Face.UP))) {
            return Face.DOWN;
        }
        return Face.UP;
    }

    /** Quintic smoothstep ease ({@code 6t^5 - 15t^4 + 10t^3}) verbatim to {@code CarriageFlowLayout.ease}. */
    public static double ease(double t) {
        double c = MathClamp.clamp(t, 0.0, 1.0);
        return c * c * c * (c * (c * 6.0 - 15.0) + 10.0);
    }

    // ---- State Accessors ----

    public StageScene currentScene() { return currentScene; }
    public StageCell currentCell(Cell cell) { return currentMetrics.cellsByPos().get(cell); }
    public long dynamicRevision() { return dynamicRevision; }
    public boolean isStickerShell(UUID id) { return currentMetrics.stickerShellById().getOrDefault(id, false); }
    public boolean shellFor(StickerEntry draft) {
        return draft.fragment() != null && draft.fragment().onCarriageBody()
                || inferStickerShell(draft, currentMetrics.cellsByPos());
    }
    public double surfaceFor(StickerEntry draft) {
        return computeStickerSurfaceOutward(draft, currentMetrics.cellsByPos());
    }
    public double stickerSurfaceOut(UUID id) {
        return currentMetrics.stickerSurfaceOutById().getOrDefault(id, STICKER_DEFAULT_OUTWARD);
    }

    public Vec railCenter() {
        double x = currentMetrics.railCenterX() - currentScene.centerX();
        double z = currentMetrics.railCenterZ() - currentScene.centerZ();
        double y = currentMetrics.railTopYInSceneSpace() - currentScene.centerY();
        return currentScene.reversed() ? new Vec(-x, y, -z) : new Vec(x, y, z);
    }

    public boolean hasBogeys() { return currentMetrics.hasBogeys(); }
    public int trackSpan() { return currentMetrics.longSpan(currentScene.alongX()); }
    public StageScene exitingScene() { return exitingScene; }
    public List<DragTarget> dragTargets() { return dragTargets; }
    public PickResult hoveredPick() { return hoveredPick; }
    public boolean isDragging() { return activeDrag != null; }
    public boolean isSwitching() { return exitingScene != null && switchProgress < 1.0; }
    public boolean isShellHidden() { return targetShell < 0.5f; }
    public float shellVisibility() { return shellVisibility; }
    public float targetShell() { return targetShell; }
    public boolean isShellSettled() { return shellVisibility > 0.99f || shellVisibility < 0.01f; }
    public boolean hasShellBlocks() { return currentMetrics.hasShell(); }
    public boolean hasDraggableItems() { return !dragTargets.isEmpty(); }
    public double yaw() { return yaw; }
    public double pitch() { return pitch; }
    public double zoom() { return zoom; }
    public double panTrack() { return panTrack; }
    public double switchProgress() { return switchProgress; }
    public int visibleCategoryMask() { return visibleCategoryMask; }

    public List<ITrainsCategory> visibleEditableCategories(StageCell cell) {
        if (cell == null || cell.editableCategories().isEmpty()) return List.of();
        List<ITrainsCategory> active = new ArrayList<>(cell.editableCategories().size());
        for (ITrainsCategory cat : cell.editableCategories()) {
            if (cat.inMask(visibleCategoryMask)) {
                active.add(cat);
            }
        }
        return active.isEmpty() ? List.of() : List.copyOf(active);
    }

    // ---- Animation Engine ----

    private void animate(double nowSec) {
        if (Double.isFinite(lastAnimatedNowSec) && nowSec < lastAnimatedNowSec) {
            return;
        }
        lastAnimatedNowSec = nowSec;

        if (Double.isFinite(shellStartedAt)) {
            double raw = (nowSec - shellStartedAt) / SHELL_ANIM_SECONDS;
            double t = ease(raw);
            shellVisibility = (float) (fromShell + (targetShell - fromShell) * t);
            if (raw >= 1.0) {
                shellVisibility = targetShell;
                shellStartedAt = Double.NEGATIVE_INFINITY;
            }
        }

        if (resettingView) {
            double raw = (nowSec - resetStartedAt) / RESET_ANIM_SECONDS;
            double t = ease(raw);
            yaw = resetFromYaw + (resetTargetYaw - resetFromYaw) * t;
            pitch = resetFromPitch + (resetTargetPitch - resetFromPitch) * t;
            zoom = resetFromZoom + (resetTargetZoom - resetFromZoom) * t;
            panTrack = resetFromPan + (resetTargetPan - resetFromPan) * t;
            focusOffset = resetFromFocus.scale(1 - t).add(resetTargetFocus.scale(t));
            if (raw >= 1.0) {
                yaw = (resetTargetYaw % 360 + 360) % 360;
                pitch = resetTargetPitch;
                zoom = resetTargetZoom;
                panTrack = resetTargetPan;
                focusOffset = resetTargetFocus;
                resettingView = false;
            }
        }

        cutaway.orbit(yaw, pitch);
        if (Double.isFinite(switchStartedAt)) {
            double raw = (nowSec - switchStartedAt) / SWITCH_ANIM_SECONDS;
            switchProgress = ease(raw);
            if (raw >= 1.0) {
                switchProgress = 1.0;
                switchStartedAt = Double.NEGATIVE_INFINITY;
                exitingScene = null;
                exitingMetrics = SceneMetrics.EMPTY;
            }
        }
    }

    private double defaultYaw() {
        return currentScene != null && currentScene.alongX() ? DEFAULT_YAW_ALONG_X : DEFAULT_YAW_ALONG_Z;
    }

    private double maxTrackPan() {
        if (currentScene == null) return 6.0;
        return Math.max(3.0, currentMetrics.longSpan(currentScene.alongX()) * 0.6);
    }

    private static double axisTurn(boolean fromX, boolean toX) {
        if (fromX == toX) return 0.0;
        return toX ? 90.0 : -90.0;
    }

    private float baseScale(int width, int height) {
        float target = computeBaseScale(currentMetrics, width, height);
        return isSwitching() && switchFromBaseScale > 0.0f
                ? lerp(switchFromBaseScale, target, (float) switchProgress) : target;
    }

    private double effectiveScale(int vpW, int vpH) {
        return Math.max(0.5, (currentScene == null ? 8.0 : baseScale(vpW, vpH)) * zoom);
    }

    private Vec currentLookAt() {
        if (currentScene == null) return Vec.ZERO;
        double lx = currentScene.alongX() ? -panTrack : 0.0;
        double lz = currentScene.alongX() ? 0.0 : -panTrack;
        // Visually balances carriage + decorative rail bed slightly downward (matching iTrainsCarriageFlowViewport:459-461)
        double ly = hasBogeys() ? -0.25 : 0.0;
        return new Vec(lx, ly, lz).add(focusOffset);
    }

    private Mat4 cameraViewRotation() {
        return Mat4.rotationX(Math.toRadians(pitch)).mul(Mat4.rotationY(Math.toRadians(yaw)));
    }

    private static float computeBaseScale(SceneMetrics m, int w, int h) {
        float diagHoriz = (float) Math.hypot(m.spanX(), m.spanZ());
        float fitW = (w - 18.0f) / Math.max(4.0f, diagHoriz * 0.88f);
        float fitH = (h - 18.0f) / Math.max(3.5f, (m.spanY() + (m.hasBogeys() ? 0.8f : 0.0f)) * 1.12f + diagHoriz * 0.36f);
        return MathClamp.clamp(Math.min(fitW, fitH), 3.0f, 18.0f);
    }

    private RenderPose buildCurrentBasePose(double slideOffset) {
        double tx = currentScene.alongX() ? slideOffset : 0.0;
        double tz = currentScene.alongX() ? 0.0 : slideOffset;
        if (currentScene.reversed()) {
            Mat4 m = Mat4.translation(tx, 0.0, tz)
                    .mul(Mat4.rotationY(Math.PI))
                    .mul(Mat4.translation(-currentScene.centerX(), -currentScene.centerY(), -currentScene.centerZ()));
            return RenderPose.fromMat4(m);
        }
        return RenderPose.translated(tx - currentScene.centerX(), -currentScene.centerY(), tz - currentScene.centerZ());
    }

    /**
     * Aligns {@code exitingScene} onto {@code currentScene}'s track axis, rail height, and lateral
     * rail centerline verbatim to {@code iTrainsCarriageFlowViewport.buildAlignedTransform},
     * honoring both carriages' 180-degree reversal orientation.
     */
    private RenderPose buildExitingAlignedPose(double trackOffset) {
        boolean refAlongX = currentScene.alongX();
        boolean exitAlongX = exitingScene.alongX();

        double curRailYCentered = currentMetrics.railTopYInSceneSpace() - currentScene.centerY();
        double exitOffsetY = currentMetrics.hasBogeys() && exitingMetrics.hasBogeys()
                ? curRailYCentered - exitingMetrics.railTopYInSceneSpace()
                : -exitingScene.centerY() + (exitingMetrics.hasBogeys() ? 0.25 : 0.0) + currentLookAt().y();

        double rawRefLat = refAlongX
                ? (currentMetrics.railCenterZ() - currentScene.centerZ())
                : (currentMetrics.railCenterX() - currentScene.centerX());
        double refLat = currentScene.reversed() ? -rawRefLat : rawRefLat;
        double tx = refAlongX ? trackOffset : refLat;
        double tz = refAlongX ? refLat : trackOffset;

        Mat4 m = Mat4.translation(tx, 0.0, tz);
        // Cancel the camera turn on the outgoing carriage to avoid a half-turn at the transition.
        double rotY = Math.toRadians(axisTurn(refAlongX, exitAlongX))
                + (exitingScene.reversed() ? Math.PI : 0.0);
        if (rotY != 0.0) {
            m = m.mul(Mat4.rotationY(rotY));
        }
        double pivotX = exitAlongX ? exitingScene.centerX() : exitingMetrics.railCenterX();
        double pivotZ = exitAlongX ? exitingMetrics.railCenterZ() : exitingScene.centerZ();
        m = m.mul(Mat4.translation(-pivotX, exitOffsetY, -pivotZ));
        return RenderPose.fromMat4(m);
    }

    /** Sign artwork is baked once into each native layer alongside the block models. */
    public List<VectorTextSurface> signageSurfaces(boolean shell) {
        return signageSurfaces(cell -> cell.shell() == shell);
    }

    public List<VectorTextSurface> signageSurfaces(Predicate<StageCell> filter) {
        List<VectorTextSurface> surfaces = new ArrayList<>();
        for (StageCell cell : currentScene.cells()) {
            if (!filter.test(cell) || !PreviewSignage.hasArtwork(cell.blockId(), cell.payload())) continue;
            long group = cell.shell() ? GROUP_CUR_SHELL : GROUP_CUR_INTERIOR;
            Cell pos = cell.localCell();
            Face facing = parseFacing(cell.properties().get("facing"), Face.NORTH);
            String id = "itrains_" + pos.x() + "_" + pos.y() + "_" + pos.z();
            new PreviewSignage(id, group, sceneRevision, pos, facing)
                    .emit(cell.blockId(), cell.properties(), cell.payload(), cell.markingGeo(), surfaces);
        }
        return surfaces;
    }

    private List<GizmoPrimitive> buildGizmos(boolean switching) {
        if (currentScene == null || switching) {
            return List.of();
        }
        List<GizmoPrimitive> prims = new ArrayList<>();

        if (activeDrag != null) {
            DragTarget target = activeDrag.target;
            Vec center;
            if (target.isSticker()) {
                var shape = stickerShapes.get(activeDrag.targetIndex);
                appendLineLoop(prims, shape.outline(activeDrag.curU, activeDrag.curV), COLOR_DRAG_ACTIVE);
                Vec sceneCenter = StickerPlaneMath.unproject(
                        target.sticker().anchorCell(), target.sticker().facing(),
                        activeDrag.curU, activeDrag.curV, shape.surfaceOut + 0.008);
                center = toCentered(sceneCenter);
            } else {
                AABB box = freePlaceCenteredBox(
                        target.cell(), target.freePlace(),
                        activeDrag.curOx, activeDrag.curOy, activeDrag.curOz);
                prims.add(GizmoPrimitive.wireframeBox(box.min(), box.max(), COLOR_DRAG_ACTIVE, GIZMO_LINE_WIDTH, false));
                center = toCentered(new Vec(
                        target.cell().x() + 0.5 + activeDrag.curOx,
                        target.cell().y() + 0.5 + activeDrag.curOy,
                        target.cell().z() + 0.5 + activeDrag.curOz));
            }
            // Planar U/V drag guide axes
            Vec u0 = center.subtract(target.axisU().scale(AXIS_GIZMO_ARM));
            Vec u1 = center.add(target.axisU().scale(AXIS_GIZMO_ARM));
            Vec v0 = center.subtract(target.axisV().scale(AXIS_GIZMO_ARM));
            Vec v1 = center.add(target.axisV().scale(AXIS_GIZMO_ARM));
            prims.add(GizmoPrimitive.line(u0, u1, COLOR_PLANE_AXIS, GIZMO_LINE_WIDTH, false));
            prims.add(GizmoPrimitive.line(v0, v1, COLOR_PLANE_AXIS, GIZMO_LINE_WIDTH, false));
        } else if (hoveredPick != null && !hoveredPick.isEmpty()) {
            if (hoveredPick.isDragTarget()) {
                int idx = hoveredPick.dragTargetIndex();
                if (idx >= 0 && idx < dragTargets.size()) {
                    DragTarget target = dragTargets.get(idx);
                    if (target.isSticker()) {
                        var shape = stickerShapes.get(idx);
                        appendLineLoop(prims, shape.outline(offsetU(target.sticker()), offsetV(target.sticker())),
                                COLOR_DRAG_OUTLINE);
                    } else {
                        FreePlaceConfig cfg = target.freePlace();
                        AABB box = freePlaceCenteredBox(target.cell(), cfg, cfg.offsetX(), cfg.offsetY(), cfg.offsetZ());
                        prims.add(GizmoPrimitive.wireframeBox(box.min(), box.max(), COLOR_DRAG_OUTLINE, GIZMO_LINE_WIDTH, false));
                    }
                }
            } else if (hoveredPick.hoveredCell() != null) {
                appendRootOutlineBoxes(prims, hoveredPick.hoveredCell(), COLOR_EDIT_OUTLINE);
            }
        }

        return prims;
    }

    private void appendRootOutlineBoxes(
            List<GizmoPrimitive> prims, StageCell hitCell, int argb) {
        Cell root = hitCell.rootCell();
        List<StageCell> siblings = currentMetrics.cellsByRoot().get(root);
        if (siblings == null || siblings.size() <= 1) {
            appendCellShapeBoxes(prims, hitCell, argb);
            return;
        }
        int count = 0;
        for (StageCell sibling : siblings) {
            int before = prims.size();
            appendCellShapeBoxes(prims, sibling, argb);
            if (prims.size() > before && ++count >= MAX_ROOT_OUTLINE_SIBLINGS) break;
        }
        if (count == 0) {
            appendCellShapeBoxes(prims, hitCell, argb);
        }
    }

    private void appendCellShapeBoxes(List<GizmoPrimitive> prims, StageCell cell, int argb) {
        List<AABB> boxes = cell.localShapeBoxes().isEmpty() ? List.of(FALLBACK_PICK_BOX) : cell.localShapeBoxes();
        for (AABB local : boxes) {
            AABB worldBox = visibleBox(new PickBox(cell, shiftBoxToCentered(local, cell.localCell()), -1));
            if (worldBox == null) continue;
            prims.add(GizmoPrimitive.wireframeBox(worldBox.min(), worldBox.max(), argb, GIZMO_LINE_WIDTH, false));
        }
    }

    private static void appendLineLoop(List<GizmoPrimitive> prims, List<Vec> loop, int argb) {
        if (loop == null || loop.size() < 2) return;
        for (int i = 0; i < loop.size(); i++) {
            Vec a = loop.get(i);
            Vec b = loop.get((i + 1) % loop.size());
            prims.add(GizmoPrimitive.line(a, b, argb, GIZMO_LINE_WIDTH, false));
        }
    }

    /** The guide and hit test must agree about the decal's rotation and window dimensions. */
    private final class StickerShape {
        final DragTarget target;
        final double surfaceOut, halfWidth, halfHeight, cos, sin;

        StickerShape(DragTarget target, double surfaceOut) {
            this.target = target;
            this.surfaceOut = surfaceOut;
            StickerEntry entry = target.sticker();
            boolean window = target.isWindowSticker();
            halfWidth = (window ? entry.window().width() : entry.decal().width()) * 0.5;
            halfHeight = (window ? entry.window().height() : entry.decal().height()) * 0.5;
            double radians = window ? 0.0 : Math.toRadians(entry.decal().rotationDegrees());
            cos = Math.cos(radians);
            sin = Math.sin(radians);
        }

        List<Vec> outline(float offU, float offV) {
            StickerEntry entry = target.sticker();
            Vec center = toCentered(StickerPlaneMath.unproject(
                    entry.anchorCell(), entry.facing(), offU, offV, surfaceOut + 0.004));
            return List.of(corner(center, -halfWidth, -halfHeight), corner(center, halfWidth, -halfHeight),
                    corner(center, halfWidth, halfHeight), corner(center, -halfWidth, halfHeight));
        }

        private Vec corner(Vec center, double u, double v) {
            return center.add(target.axisU().scale(u * cos - v * sin))
                    .add(target.axisV().scale(u * sin + v * cos));
        }

        double distance(BoxRay ray, double limit, PickBox front, double hitDistance) {
            Vec normal = target.planeNormal();
            double denom = ray.direction().dot(normal);
            if (Math.abs(denom) < 1e-6) return Double.POSITIVE_INFINITY;
            double t = target.planeOrigin().subtract(ray.origin()).dot(normal) / denom;
            // A through-window can be approached from the back of a thick panel. Use its actual
            // hit face, never a larger generic priority epsilon (which would pick through seats).
            if (denom > 0 && front != null && target.isWindowSticker() && t >= limit) {
                Cell p = front.cell().localCell();
                if (target.sticker().inAnchorLayer(p.x(), p.y(), p.z())
                        && cutaway.part(p) == cutaway.sticker(target.sticker())
                        && cutaway.part(p).wall()) t = hitDistance;
            }
            if (!Double.isFinite(t) || t < 0.0 || t >= limit) return Double.POSITIVE_INFINITY;
            Vec rel = ray.point(t).subtract(target.planeOrigin());
            double du = rel.dot(target.axisU()) - offsetU(target.sticker());
            double dv = rel.dot(target.axisV()) - offsetV(target.sticker());
            double u = du * cos + dv * sin;
            double v = -du * sin + dv * cos;
            return Math.abs(u) <= halfWidth + STICKER_HIT_MARGIN && Math.abs(v) <= halfHeight + STICKER_HIT_MARGIN
                    ? t : Double.POSITIVE_INFINITY;
        }
    }

    private record PickBox(StageCell cell, AABB box, int dragIndex, boolean cargo) {
        PickBox(StageCell cell, AABB box, int dragIndex) { this(cell, box, dragIndex, false); }
    }

    private AABB visibleBox(PickBox candidate) {
        if (candidate.cargo() && !cutaway.layers().cargo()) return null;
        var part = cutaway.part(candidate.cell().localCell());
        if (part.roof() && !candidate.cell().isFreePlace()) {
            return shellVisibility <= .5f ? null : cutaway.clipRoof(candidate.box());
        }
        return visible(part) ? candidate.box() : null;
    }

    private SpatialPicker.PartHit firstShape(BoxRay ray) {
        return SpatialPicker.pickParts(pickBounds, ray, Double.POSITIVE_INFINITY, (index, limit) -> {
            PickBox candidate = pickBoxes.get(index);
            AABB box = visibleBox(candidate);
            return box == null ? Double.POSITIVE_INFINITY : ray.entry(box, limit);
        }).orElse(null);
    }

    private PickResult pickInternal(Vec rayOrigin, Vec rayDir, int categoryMask) {
        if (currentScene == null || currentScene.isEmpty() || isSwitching() || !isShellSettled()) {
            return PickResult.NONE;
        }
        if (!isFiniteVec(rayOrigin)) {
            return PickResult.NONE;
        }
        Vec rayUnit = normalizeIfValid(rayDir);
        if (rayUnit == null) {
            return PickResult.NONE;
        }
        BoxRay ray = new BoxRay(rayOrigin, rayUnit);
        var hit = firstShape(ray);

        // Decals may sit slightly behind their support surface. Occlusion by other parts still applies.
        double limit = hit == null ? Double.POSITIVE_INFINITY : hit.distance() + STICKER_PRIORITY_EPS;
        int sticker = -1;
        for (int i = 0; i < stickerShapes.size(); i++) {
            StickerShape shape = stickerShapes.get(i);
            if (!visible(shape.target.sticker())) continue;
            double t = shape.distance(ray, limit, hit == null ? null : pickBoxes.get(hit.part()),
                    hit == null ? Double.POSITIVE_INFINITY : hit.distance());
            if (t < limit) {
                sticker = i;
                limit = t;
            }
        }
        if (sticker >= 0) return new PickResult(sticker, null);
        if (hit == null) return PickResult.NONE;
        PickBox box = pickBoxes.get(hit.part());
        if (box.dragIndex() >= 0) return new PickResult(box.dragIndex(), null);
        // A closer uneditable block must occlude editable cells behind it.
        return hasCategoryInMask(box.cell(), categoryMask) ? new PickResult(-1, box.cell()) : PickResult.NONE;
    }

    private void rebuildTargets(boolean cellsChanged) {
        List<DragTarget> targets = new ArrayList<>();
        List<StickerShape> stickers = new ArrayList<>(currentScene.stickers().size());
        for (StageSticker st : currentScene.stickers()) {
            StickerEntry entry = st.entry();
            if (entry.fragment() != null) continue;
            Face facing = entry.facing();
            Vec localNormal = StickerPlaneMath.outward(facing);
            Vec normal = toCenteredDir(localNormal);
            Vec axisU = toCenteredDir(StickerPlaneMath.axisU(facing));
            Vec axisV = toCenteredDir(StickerPlaneMath.axisV(facing));
            double surfOut = currentMetrics.stickerSurfaceOutById().getOrDefault(entry.id(), STICKER_DEFAULT_OUTWARD);
            Vec planeOrigin = toCentered(StickerPlaneMath.faceCenter(entry.anchorCell(), facing).add(localNormal.scale(surfOut)));
            Vec currentCenter = toCentered(StickerPlaneMath.unproject(entry.anchorCell(), facing,
                    offsetU(entry), offsetV(entry), surfOut));
            String labelKey = entry.mode() == StickerMode.WINDOW ? HINT_STICKER_WINDOW : HINT_STICKER_DECAL;
            var target = new DragTarget(true, entry.id(), entry.anchorCell(), labelKey,
                    planeOrigin, normal, axisU, axisV, currentCenter, entry, null);
            targets.add(target);
            stickers.add(new StickerShape(target, surfOut));
        }

        if (cellsChanged) {
            rebuildBoxes(targets);
        } else {
            // Moving a sticker cannot change the body or the free-place handles that follow the stickers.
            targets.addAll(dragTargets.subList(stickerShapes.size(), dragTargets.size()));
        }
        dragTargets = List.copyOf(targets);
        stickerShapes = List.copyOf(stickers);
    }

    private void rebuildBoxes(List<DragTarget> targets) {
        // Keep declaration order on equal distances, with solid cells ahead of free-place handles.
        List<PickBox> boxes = new ArrayList<>(currentScene.cells().size());
        for (StageCell cell : currentScene.cells()) {
            if (cell.isFreePlace()) continue;
            if (cell.localShapeBoxes().isEmpty() && cell.editable()) {
                boxes.add(new PickBox(cell, shiftBoxToCentered(FALLBACK_PICK_BOX, cell.localCell()), -1));
            }
            for (AABB local : cell.localShapeBoxes()) {
                boxes.add(new PickBox(cell, shiftBoxToCentered(local, cell.localCell()), -1));
            }
        }
        for (StageCell cell : currentScene.cells()) {
            if (!(cell.payload() instanceof FreePlaceCellData fpData)) continue;
            FreePlaceConfig cfg = FreePlaceConfig.fromCellData(cell.blockId(), fpData);
            Face planeNormalDir = inferFreePlacePlaneNormal(cell.localCell(), cfg, currentMetrics.cellsByPos());
            Vec normal = toCenteredDir(StickerPlaneMath.outward(planeNormalDir));
            Vec axisU = toCenteredDir(StickerPlaneMath.axisU(planeNormalDir));
            Vec axisV = toCenteredDir(StickerPlaneMath.axisV(planeNormalDir));
            Vec center = toCentered(new Vec(
                    cell.localCell().x() + 0.5 + cfg.offsetX(),
                    cell.localCell().y() + 0.5 + cfg.offsetY(),
                    cell.localCell().z() + 0.5 + cfg.offsetZ()));
            AABB box = freePlaceCenteredBox(cell.localCell(), cfg, cfg.offsetX(), cfg.offsetY(), cfg.offsetZ());
            boxes.add(new PickBox(cell, box, targets.size()));
            if (ITrainsRackLayout.isRack(cfg) && fpData.hasCargo()) {
                if (!fpData.leftCargo().isEmpty()) boxes.add(new PickBox(cell,
                        shiftBoxToCentered(LuggageRack.itemBounds(cfg, true), cell.localCell()), targets.size(), true));
                if (!fpData.rightCargo().isEmpty()) boxes.add(new PickBox(cell,
                        shiftBoxToCentered(LuggageRack.itemBounds(cfg, false), cell.localCell()), targets.size(), true));
            }
            targets.add(new DragTarget(
                    false, null, cell.localCell(), cell.displayName(),
                    center, normal, axisU, axisV, center,
                    null, cfg));
        }
        pickBoxes = List.copyOf(boxes);
        pickBounds = new SurfaceIndex.PartBounds(boxes.stream().map(PickBox::box).toList());
    }

    // ---- Scene Metrics & Coordinate Helpers ----

    private static SceneMetrics analyzeScene(StageScene scene) {
        if (scene == null || scene.isEmpty()) {
            return SceneMetrics.EMPTY;
        }
        SceneBounds bounds = SceneBounds.of(scene.cells(), scene.stickers(), scene.attachedBogeys());
        boolean hasShell = false;
        double minBogeyRailTopY = Double.POSITIVE_INFINITY;
        int bogeyCount = 0;
        double bogeySumX = 0.0;
        double bogeySumZ = 0.0;

        Map<Cell, StageCell> cellsByPos = new HashMap<>(scene.cells().size() * 2);
        Map<Cell, List<StageCell>> cellsByRoot = new HashMap<>();

        for (StageCell cell : scene.cells()) {
            Cell p = cell.localCell();
            if (cell.shell()) hasShell = true;
            cellsByPos.put(p, cell);
            // Only multi-block roots need a sibling list for the outline.
            if (!cell.rootCell().equals(p)) cellsByRoot.computeIfAbsent(cell.rootCell(), k -> new ArrayList<>());

            if (cell.isBogey()) {
                double mountX = p.x();
                double mountY = p.y();
                double mountZ = p.z();
                double floorOffset = 0.0;
                if (cell.payload() instanceof BogeyCellData bd) {
                    floorOffset = bd.floorHeightOffset();
                } else if (cell.payload() instanceof HeadCellData.Crh2Head crh2 && crh2.bogeyEnabled()) {
                    Face headFacing = parseFacing(cell.properties().get("facing"), Face.NORTH);
                    Cell off = HeadLayoutMath.offset45(HeadLayoutMath.CRH2A_BOGEY_PART, headFacing);
                    mountX += off.x();
                    mountY += off.y();
                    mountZ += off.z();
                    floorOffset = crh2.bogey().floorHeightOffset();
                }
                double railY = mountY - RAIL_DEPTH_BELOW_BOGEY_CELL - floorOffset;
                if (railY < minBogeyRailTopY) minBogeyRailTopY = railY;
                bogeySumX += mountX + 0.5;
                bogeySumZ += mountZ + 0.5;
                bogeyCount++;
            }
        }
        if (!cellsByRoot.isEmpty()) {
            for (StageCell cell : scene.cells()) {
                var siblings = cellsByRoot.get(cell.rootCell());
                if (siblings != null) siblings.add(cell);
            }
        }
        for (BogeyAttachmentPayload bp : scene.attachedBogeys()) {
            Cell p = bp.anchorCell();
            double railY = p.y() - RAIL_DEPTH_BELOW_BOGEY_CELL - bp.bogey().floorHeightOffset();
            if (railY < minBogeyRailTopY) minBogeyRailTopY = railY;
            bogeySumX += p.x() + 0.5;
            bogeySumZ += p.z() + 0.5;
            bogeyCount++;
        }

        Map<UUID, Boolean> stickerShell = new HashMap<>(scene.stickers().size() * 2);
        Map<UUID, Double> stickerSurfOut = new HashMap<>(scene.stickers().size() * 2);
        for (StageSticker st : scene.stickers()) {
            StickerEntry e = st.entry();
            boolean sShell = e.fragment() != null && e.fragment().onCarriageBody() || inferStickerShell(e, cellsByPos);
            if (sShell) hasShell = true;
            stickerShell.put(e.id(), sShell);
            if (e.fragment() == null) stickerSurfOut.put(e.id(), computeStickerSurfaceOutward(e, cellsByPos));
        }

        return new SceneMetrics(bounds.spanX(), bounds.spanY(), bounds.spanZ(),
                hasShell, bogeyCount > 0, bogeyCount > 0 ? minBogeyRailTopY : bounds.minY - RAIL_DEPTH_BELOW_BOGEY_CELL,
                bogeyCount > 0 ? bogeySumX / bogeyCount : bounds.centerX(),
                bogeyCount > 0 ? bogeySumZ / bogeyCount : bounds.centerZ(),
                Collections.unmodifiableMap(cellsByPos),
                Collections.unmodifiableMap(cellsByRoot),
                Collections.unmodifiableMap(stickerShell),
                Collections.unmodifiableMap(stickerSurfOut));
    }

    /** Use the same bounds for centering, axis detection, camera fit and rail placement. */
    private static final class SceneBounds {
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        int axisVotes;

        static SceneBounds of(List<StageCell> cells, List<StageSticker> stickers, List<BogeyAttachmentPayload> attached) {
            SceneBounds bounds = new SceneBounds();
            for (StageCell cell : cells) {
                bounds.include(cell.localCell());
                if (!cell.isBogey()) continue;
                String axis = cell.properties().get("axis");
                if ("x".equals(axis)) bounds.axisVotes++;
                if ("z".equals(axis)) bounds.axisVotes--;
            }
            if (cells.isEmpty()) {
                for (StageSticker sticker : stickers) bounds.include(sticker.entry().anchorCell());
            }
            for (BogeyAttachmentPayload bogey : attached) {
                if (cells.isEmpty()) bounds.include(bogey.anchorCell());
                bounds.axisVotes += bogey.xAxis() ? 1 : -1;
            }
            return bounds;
        }

        private void include(Cell p) {
            minX = Math.min(minX, p.x());
            maxX = Math.max(maxX, p.x());
            minY = Math.min(minY, p.y());
            maxY = Math.max(maxY, p.y());
            minZ = Math.min(minZ, p.z());
            maxZ = Math.max(maxZ, p.z());
        }

        boolean alongX(boolean fallback) {
            if (axisVotes != 0) return axisVotes > 0;
            return spanX() == spanZ() ? fallback : spanX() > spanZ();
        }

        private static int span(int low, int high) {
            return (int) Math.min(Integer.MAX_VALUE, Math.max(1L, (long) high - low + 1));
        }

        int spanX() { return span(minX, maxX); }
        int spanY() { return span(minY, maxY); }
        int spanZ() { return span(minZ, maxZ); }
        double centerX() { return ((double) minX + maxX + 1) * 0.5; }
        double centerY() { return ((double) minY + maxY + 1) * 0.5; }
        double centerZ() { return ((double) minZ + maxZ + 1) * 0.5; }
    }

    private static boolean inferStickerShell(StickerEntry entry, Map<Cell, StageCell> cellsByPos) {
        StageCell anchor = cellsByPos.get(entry.anchorCell());
        if (anchor != null) {
            return anchor.shell();
        }
        for (Cell aff : entry.footprint()) {
            StageCell c = cellsByPos.get(aff);
            if (c != null) {
                return c.shell();
            }
        }
        return entry.facing() != Face.DOWN;
    }

    private static double computeStickerSurfaceOutward(StickerEntry entry, Map<Cell, StageCell> cellsByPos) {
        StageCell anchor = cellsByPos.get(entry.anchorCell());
        if (anchor != null && !anchor.localShapeBoxes().isEmpty()) {
            AABB b = unionBoxes(anchor.localShapeBoxes());
            double facePos = switch (entry.facing()) {
                case EAST -> b.maxX();
                case WEST -> 1.0 - b.minX();
                case UP -> b.maxY();
                case DOWN -> 1.0 - b.minY();
                case SOUTH -> b.maxZ();
                case NORTH -> 1.0 - b.minZ();
            };
            return (facePos - 1.0) + STICKER_DEFAULT_OUTWARD;
        }
        return STICKER_DEFAULT_OUTWARD;
    }

    private Vec toCentered(Vec scenePoint) {
        double dx = scenePoint.x() - currentScene.centerX();
        double dy = scenePoint.y() - currentScene.centerY();
        double dz = scenePoint.z() - currentScene.centerZ();
        return currentScene.reversed() ? new Vec(-dx, dy, -dz) : new Vec(dx, dy, dz);
    }

    private Vec toCenteredDir(Vec dir) {
        return currentScene.reversed() ? new Vec(-dir.x(), dir.y(), -dir.z()) : dir;
    }

    private AABB shiftBoxToCentered(AABB local, Cell cell) {
        double x0 = cell.x() + local.minX() - currentScene.centerX();
        double y0 = cell.y() + local.minY() - currentScene.centerY();
        double z0 = cell.z() + local.minZ() - currentScene.centerZ();
        double x1 = cell.x() + local.maxX() - currentScene.centerX();
        double y1 = cell.y() + local.maxY() - currentScene.centerY();
        double z1 = cell.z() + local.maxZ() - currentScene.centerZ();
        if (currentScene.reversed()) {
            return new AABB(-x1, y0, -z1, -x0, y1, -z0);
        }
        return new AABB(x0, y0, z0, x1, y1, z1);
    }

    private AABB freePlaceCenteredBox(Cell cell, FreePlaceConfig baseCfg, float ox, float oy, float oz) {
        FreePlaceConfig liveCfg = baseCfg.withOffset(ox, oy, oz);
        AABB localBox = liveCfg.model().seat()
                ? new AABB(
                        SEAT_LOCAL_BOUNDS.minX() + ox, SEAT_LOCAL_BOUNDS.minY() + oy, SEAT_LOCAL_BOUNDS.minZ() + oz,
                        SEAT_LOCAL_BOUNDS.maxX() + ox, SEAT_LOCAL_BOUNDS.maxY() + oy, SEAT_LOCAL_BOUNDS.maxZ() + oz)
                : liveCfg.transformedModelBounds();
        return shiftBoxToCentered(localBox, cell);
    }

    private static float offsetU(StickerEntry entry) {
        return entry.mode() == StickerMode.WINDOW ? entry.window().offsetU() : entry.decal().offsetU();
    }

    private static float offsetV(StickerEntry entry) {
        return entry.mode() == StickerMode.WINDOW ? entry.window().offsetV() : entry.decal().offsetV();
    }

    public float[] effectiveStickerOffset(StickerEntry entry) {
        if (activeDrag != null && entry.id().equals(activeDrag.target.stickerId())) {
            return new float[]{activeDrag.curU, activeDrag.curV};
        }
        return new float[]{offsetU(entry), offsetV(entry)};
    }

    public float[] effectiveFreePlaceOffset(Cell cell, FreePlaceConfig cfg) {
        if (activeDrag != null && !activeDrag.target.isSticker() && activeDrag.target.cell().equals(cell)) {
            return new float[]{activeDrag.curOx, activeDrag.curOy, activeDrag.curOz};
        }
        return new float[]{cfg.offsetX(), cfg.offsetY(), cfg.offsetZ()};
    }

    // ---- Math & Geometry Helpers ----

    private static StickerPlaneMath.UV intersectRayPlane(
            Vec rayOrigin, Vec rayDir,
            Vec planeOrigin, Vec planeNormal, Vec axisU, Vec axisV) {
        double denom = rayDir.dot(planeNormal);
        if (!Double.isFinite(denom) || Math.abs(denom) < 1e-6) {
            return null;
        }
        double t = planeOrigin.subtract(rayOrigin).dot(planeNormal) / denom;
        if (!Double.isFinite(t) || t < 0.0) {
            return null;
        }
        Vec hit = rayOrigin.add(rayDir.scale(t));
        Vec rel = hit.subtract(planeOrigin);
        double u = rel.dot(axisU);
        double v = rel.dot(axisV);
        return (Double.isFinite(u) && Double.isFinite(v)) ? new StickerPlaneMath.UV(u, v) : null;
    }

    // ---- Validation, Filtering & Misc Utilities ----

    private static List<ITrainsCategory> filterEditableCategories(
            List<ITrainsCategory> raw, CellPayload payload, VehicleMarkingGeometry geo) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<ITrainsCategory> out = new ArrayList<>(raw.size());
        for (ITrainsCategory cat : raw) {
            if (cat == null) continue;
            if (payload instanceof SignageCellData.VehicleMarkingPanel vmp) {
                if (cat == ITrainsCategory.MODERN_MARKING && !vmp.hasAnyMarkingText()) {
                    continue;
                }
                if (cat == ITrainsCategory.PANEL_TEXT) {
                    int slots = geo != null ? geo.slots() : 2;
                    boolean hasText = false;
                    for (int s = 0; s < slots; s++) {
                        if (!vmp.label(s).text().isBlank()) {
                            hasText = true;
                            break;
                        }
                    }
                    if (!hasText) continue;
                }
            }
            if (!out.contains(cat)) {
                out.add(cat);
            }
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    private static boolean hasCategoryInMask(StageCell cell, int mask) {
        if (cell == null || cell.editableCategories().isEmpty()) return false;
        for (ITrainsCategory cat : cell.editableCategories()) {
            if (cat.inMask(mask)) return true;
        }
        return false;
    }

    private static boolean isFreePlaceBlockPath(String path) {
        return path.equals("free_place") || path.startsWith("free_place_");
    }

    private static boolean isStandaloneBogeyPath(String path) {
        return path.contains("bogey");
    }

    private static boolean hasSupportCell(Map<Cell, StageCell> cellsByPos, Cell pos) {
        StageCell c = cellsByPos.get(pos);
        return c != null && !c.blockId().isAir() && !c.isFreePlace();
    }

    private static Cell offsetCell(Cell cell, Face face) {
        return new Cell(cell.x() + face.dx(), cell.y() + face.dy(), cell.z() + face.dz());
    }

    private static AABB unionBoxes(List<AABB> boxes) {
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        for (AABB b : boxes) {
            minX = Math.min(minX, b.minX());
            minY = Math.min(minY, b.minY());
            minZ = Math.min(minZ, b.minZ());
            maxX = Math.max(maxX, b.maxX());
            maxY = Math.max(maxY, b.maxY());
            maxZ = Math.max(maxZ, b.maxZ());
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    private static Face parseFacing(String raw, Face fallback) {
        if (raw == null || raw.isEmpty()) return fallback;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "north" -> Face.NORTH;
            case "south" -> Face.SOUTH;
            case "west" -> Face.WEST;
            case "east" -> Face.EAST;
            case "up" -> Face.UP;
            case "down" -> Face.DOWN;
            default -> fallback;
        };
    }

    private static Map<String, String> copyProperties(Map<String, String> raw) {
        if (raw == null || raw.isEmpty()) return Map.of();
        Map<String, String> copy = new LinkedHashMap<>(raw.size());
        for (Map.Entry<String, String> e : raw.entrySet()) {
            if (e.getKey() != null && e.getValue() != null) {
                copy.put(e.getKey(), e.getValue());
            }
        }
        return copy.isEmpty() ? Map.of() : Collections.unmodifiableMap(copy);
    }

    private static List<AABB> copyBoxes(List<AABB> raw) {
        if (raw == null || raw.isEmpty()) return List.of();
        List<AABB> out = new ArrayList<>(raw.size());
        for (AABB box : raw) {
            if (box == null) continue;
            if (!Double.isFinite(box.minX()) || !Double.isFinite(box.minY()) || !Double.isFinite(box.minZ())
                    || !Double.isFinite(box.maxX()) || !Double.isFinite(box.maxY()) || !Double.isFinite(box.maxZ())) {
                throw new IllegalArgumentException("Non-finite localShapeBox: " + box);
            }
            out.add(box);
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    private static boolean isFiniteVec(Vec v) {
        return v != null && Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }

    private static Vec normalizeIfValid(Vec v) {
        if (!isFiniteVec(v)) return null;
        double len = v.length();
        return (Double.isFinite(len) && len > 1e-9) ? v.scale(1.0 / len) : null;
    }

    private static Vec normalize(Vec v) {
        double len = v.length();
        return len > 1e-12 ? v.scale(1.0 / len) : new Vec(0.0, 0.0, -1.0);
    }

    private static double wrapDegrees(double degrees) {
        double d = degrees % 360.0;
        if (d >= 180.0) d -= 360.0;
        if (d < -180.0) d += 360.0;
        return d;
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }
}
