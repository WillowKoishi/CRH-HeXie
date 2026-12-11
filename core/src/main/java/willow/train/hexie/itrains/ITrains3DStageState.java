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
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import willow.train.hexie.animation.bogey.BogeyRenderEmitter;
import willow.train.hexie.animation.emitter.CarriageDynamicVisualEmitter;
import willow.train.hexie.animation.graph.CarriageRenderEmitter;
import willow.train.hexie.base.math.Mat4;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.panel.ITrainsPresets;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.BogeyCellData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.FreePaintOmniCellData;
import willow.train.hexie.base.space.payload.FreePaintPanelCellData;
import willow.train.hexie.base.space.payload.FreePaintRoofCellData;
import willow.train.hexie.base.space.payload.FreePlaceCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.ModelWorkbenchCellData;
import willow.train.hexie.base.space.payload.SignageCellData;
import willow.train.hexie.base.space.payload.StickerAttachmentPayload;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.PartCatalog;
import willow.train.hexie.carbody.geometry.HeadLayoutMath;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.freeplace.FreePlaceConfig;
import willow.train.hexie.custom.freeplace.FreePlaceModel;
import willow.train.hexie.custom.paint.FreePaintConfigs;
import willow.train.hexie.custom.sticker.StickerChunkIndex;
import willow.train.hexie.custom.sticker.StickerData;
import willow.train.hexie.custom.sticker.StickerData.DecalParams;
import willow.train.hexie.custom.sticker.StickerData.StickerEntry;
import willow.train.hexie.custom.sticker.StickerData.StickerMode;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.custom.workbench.WorkbenchMeshData;
import willow.train.hexie.custom.workbench.WorkbenchModels;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.GizmoOverlaySubmission.GizmoPrimitive;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.VectorTextSurface;
import willow.train.hexie.render.Viewport3DRequest;
import willow.train.hexie.running.bogey.BogeySupportResolver;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.signage.HeadPlateSurfaceEmitter;
import willow.train.hexie.signage.PanelDisplayGeometry;
import willow.train.hexie.signage.PanelDisplayLayout;
import willow.train.hexie.signage.PanelMarkingProfile;
import willow.train.hexie.signage.PanelMarkingStyle;
import willow.train.hexie.signage.SignDataModels;
import willow.train.hexie.signage.SignagePanelEnums;
import willow.train.hexie.signage.SignageSurfaceEmitter;

/**
 * Pure-Java 3D Overview Stage engine for iTrains ({@code Z9A-C08}), migrating all camera,
 * cutaway, dual-carriage track slide, exact-shape ray picking, planar Sticker/FreePlace drag,
 * live rebake, and API-6 Channel D/E/B/C emission logic from original {@code iTrainsCarriageFlowViewport},
 * {@code iTrainsCarriageFlowPreview}, and {@code LiveCarriageFlowSnapshot} into {@code :core}.
 *
 * <p>Key V3 invariants enforced here:
 * <ul>
 *   <li>Unified {@code (centerX, centerY, centerZ)} centering for BOTH running and static carriages;</li>
 *   <li>Pure procedural decorative standard-gauge rail bed aligned strictly to {@code alongX}
 *       (ZERO unauthorized track blocks);</li>
 *   <li>Simultaneous {@code exitingScene} + incoming carriage along-track slide over {@code 0.52s};</li>
 *   <li>Exact {@code localShapeBoxes} ray picking (with occlusion by non-editable solids) and strict
 *       non-blank {@link SignageCellData.VehicleMarkingPanel} filtering;</li>
 *   <li>Full support for BOTH {@link StickerMode#WINDOW} and {@link StickerMode#DECAL} stickers
 *       (static world via {@link StickerChunkIndex} and running carriage attachments);</li>
 *   <li>Live FreePlace &amp; Sticker dragging without flicker or unmoved static ghosts;</li>
 *   <li>Authentic localization HUD/tooltip keys ONLY (zero hardcoded UI strings).</li>
 * </ul>
 */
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

    public static final String REQUEST_ID = "itrains_overview_3d_stage";
    public static final String PROCEDURAL_RAIL_MESH_ID = "hexie:procedural/itrains_stage_rail_bed";
    public static final String GIZMO_CHANNEL_ID = "itrains_stage_gizmo";

    // Authentic H:\hexie localization keys (ZERO hardcoded UI strings)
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

    private static final long GROUP_RAIL = 0x69545233_00000001L;
    private static final long GROUP_CUR_INTERIOR = 0x69545233_00000010L;
    private static final long GROUP_CUR_SHELL = 0x69545233_00000011L;
    private static final long GROUP_EXIT_INTERIOR = 0x69545233_00000020L;
    private static final long GROUP_EXIT_SHELL = 0x69545233_00000021L;

    private static final double HALF_GAUGE = 1.435 * 0.5;
    private static final double RAIL_DEPTH_BELOW_BOGEY_CELL = 0.25;
    private static final double RAY_NEAR_OFFSET = 200.0;
    private static final float RAIL_OPACITY = 0.92f;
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
    ) {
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
    }

    /** Immutable representation of one block cell inside the 3D overview stage scene. */
    public record StageCell(
            Cell localCell,
            BlockId blockId,
            Map<String, String> properties,
            String geometryId,
            CellPayload payload,
            boolean shell,
            List<AABB> localShapeBoxes,
            List<ITrainsCategory> editableCategories,
            String displayName,
            VehicleMarkingGeometry markingGeo
    ) {
        public StageCell {
            Objects.requireNonNull(localCell, "localCell");
            Objects.requireNonNull(blockId, "blockId");
            properties = copyProperties(properties);
            geometryId = geometryId == null ? "" : geometryId.trim();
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
            return editableCategories.contains(ITrainsCategory.BOGEY) || isStandaloneBogeyPath(blockId.path());
        }

        /** Resolves multi-part root cell from {@code PartMemberBlock} biased {@code owner_x/y/z} properties. */
        public Cell rootCell() {
            String oxRaw = properties.get("owner_x");
            String oyRaw = properties.get("owner_y");
            String ozRaw = properties.get("owner_z");
            if (oxRaw == null || oyRaw == null || ozRaw == null) {
                return localCell;
            }
            try {
                int ox = Integer.parseInt(oxRaw);
                int oy = Integer.parseInt(oyRaw);
                int oz = Integer.parseInt(ozRaw);
                int max = BlockStateData.MAX_OWNER_PROPERTY_VALUE;
                if (ox < 0 || ox > max || oy < 0 || oy > max || oz < 0 || oz > max) {
                    return localCell;
                }
                int bias = BlockStateData.OWNER_OFFSET_BIAS;
                return new Cell(
                        localCell.x() + (ox - bias),
                        localCell.y() + (oy - bias),
                        localCell.z() + (oz - bias));
            } catch (NumberFormatException ignored) {
                return localCell;
            }
        }

        public String effectiveGeometryId() {
            if (!geometryId.isEmpty()) return geometryId;
            return blockStateGeometryId(blockId, properties);
        }

        public StageCell withPayload(CellPayload nextPayload) {
            return new StageCell(localCell, blockId, properties, geometryId, nextPayload,
                    shell, localShapeBoxes, editableCategories, displayName, markingGeo);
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
                double[] computed = computeUnifiedCenter(cells);
                if (!Double.isFinite(centerX)) centerX = computed[0];
                if (!Double.isFinite(centerY)) centerY = computed[1];
                if (!Double.isFinite(centerZ)) centerZ = computed[2];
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
            double[] center = computeUnifiedCenter(safeCells);
            boolean axisX = explicitAlongX != null ? explicitAlongX : inferAlongX(safeCells, safeSnap);
            return new StageScene(safeSnap, center[0], center[1], center[2], axisX, reversed, safeCells, safeStickers, safeAttached);
        }

        public boolean isEmpty() {
            return cells.isEmpty() && stickers.isEmpty();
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
            FreePlaceConfig freePlace,
            String geometryId
    ) {
        public DragTarget {
            Objects.requireNonNull(cell, "cell");
            label = label == null ? "" : label;
            Objects.requireNonNull(planeOrigin, "planeOrigin");
            Objects.requireNonNull(planeNormal, "planeNormal");
            Objects.requireNonNull(axisU, "axisU");
            Objects.requireNonNull(axisV, "axisV");
            Objects.requireNonNull(currentCenter, "currentCenter");
            geometryId = geometryId == null ? "" : geometryId;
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

    /** Per-frame pure-Java API-6 render bundle and localized HUD state. */
    public record StageFrame(
            Viewport3DRequest viewportRequest,
            String hudKey,
            Object[] hudArgs,
            boolean dragging,
            float deltaU,
            float deltaV,
            boolean fineMode,
            PickResult hover
    ) {
        public StageFrame {
            Objects.requireNonNull(viewportRequest, "viewportRequest");
            Objects.requireNonNull(hudKey, "hudKey");
            hudArgs = hudArgs == null ? new Object[0] : hudArgs.clone();
            hover = hover == null ? PickResult.NONE : hover;
        }
    }

    // ---- Internal Precomputed Scene Metrics & Active Drag State ----

    private record SceneMetrics(
            int minX, int maxX, int minY, int maxY, int minZ, int maxZ,
            int spanX, int spanY, int spanZ,
            boolean hasShell,
            boolean hasBogeys,
            double bogeyRailTopY,
            double railCenterX,
            double railCenterZ,
            Map<Cell, StageCell> cellsByPos,
            Map<Cell, List<StageCell>> cellsByRoot,
            Map<UUID, Boolean> stickerShellById,
            Map<UUID, Double> stickerSurfaceOutById
    ) {
        static final SceneMetrics EMPTY = new SceneMetrics(
                0, 0, 0, 0, 0, 0, 1, 1, 1,
                false, false, -RAIL_DEPTH_BELOW_BOGEY_CELL, 0.5, 0.5,
                Map.of(), Map.of(), Map.of(), Map.of());

        int longSpan(boolean alongX) {
            return alongX ? spanX : spanZ;
        }

        double railTopYInSceneSpace() {
            return hasBogeys ? bogeyRailTopY : (minY - RAIL_DEPTH_BELOW_BOGEY_CELL);
        }
    }

    private static final class ActiveDrag {
        final int targetIndex;
        final DragTarget target;
        final boolean shell;
        final double surfaceOut;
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
        boolean moved;

        ActiveDrag(int targetIndex, DragTarget target, boolean shell, double surfaceOut,
                   double startHitU, double startHitV,
                   float origU, float origV, float origOx, float origOy, float origOz) {
            this.targetIndex = targetIndex;
            this.target = target;
            this.shell = shell;
            this.surfaceOut = surfaceOut;
            this.startHitU = startHitU;
            this.startHitV = startHitV;
            this.origU = this.curU = origU;
            this.origV = this.curV = origV;
            this.origOx = this.curOx = origOx;
            this.origOy = this.curOy = origOy;
            this.origOz = this.curOz = origOz;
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
    private List<Boolean> dragTargetShell = List.of();
    private List<Double> dragTargetSurfaceOut = List.of();
    private final Map<UUID, float[]> stickerOverrides = new HashMap<>();
    private final Map<Cell, float[]> freePlaceOverrides = new HashMap<>();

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
    private double resetStartedAt = Double.NEGATIVE_INFINITY;

    // Shell wall+roof cutaway animation state
    private float shellVisibility = 1.0f;
    private float fromShell = 1.0f;
    private float targetShell = 1.0f;
    private double shellStartedAt = Double.NEGATIVE_INFINITY;

    // Hover & planar drag state
    private PickResult hoveredPick = PickResult.NONE;
    private ActiveDrag activeDrag = null;
    private double lastAnimatedNowSec = Double.NaN;
    private int lastVpW = 320;
    private int lastVpH = 180;

    // Optional pure-Java asset resolvers (overridden by platform shell for live async textures/meshes)
    private Predicate<String> textureResolver = hash -> hash != null && !hash.isBlank();
    private Function<String, WorkbenchMeshData> workbenchMeshResolver = hash -> null;

    // ---- Configuration & Lifecycle ----

    /** Installs optional client texture-availability and workbench-mesh resolvers for FreePaint, ModelWorkbench, and Decal rendering. */
    public void setAssetResolvers(
            Predicate<String> textureResolver,
            Function<String, WorkbenchMeshData> workbenchMeshResolver) {
        this.textureResolver = textureResolver != null ? textureResolver : (h -> h != null && !h.isBlank());
        this.workbenchMeshResolver = workbenchMeshResolver != null ? workbenchMeshResolver : (h -> null);
        this.dynamicRevision++;
    }

    /** Updates the active category bitmask used to filter editable block picking. */
    public void setVisibleCategoryMask(int mask) {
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
            if (this.switchStepDir == 0) this.switchStepDir = 1;
            int oldSpan = exitingMetrics.longSpan(exitingScene.alongX());
            int newSpan = nextMetrics.longSpan(next.alongX());
            this.switchSlideDist = Math.max(8.0, (oldSpan + newSpan) * 0.5 + 3.0);
            this.switchFromBaseScale = lastComputedBaseScale > 0.0f ? lastComputedBaseScale : 0.0f;
            this.switchStartedAt = Double.isFinite(nowSec) ? nowSec : 0.0;
            this.switchProgress = 0.0;
            this.panTrack = 0.0;
            this.resettingView = false;
            if (exitingScene.alongX() != next.alongX()) {
                this.yaw += 90.0;
            }
        } else {
            this.exitingScene = null;
            this.exitingMetrics = SceneMetrics.EMPTY;
            this.switchStartedAt = Double.NEGATIVE_INFINITY;
            this.switchProgress = 1.0;
            this.switchStepDir = 0;
        }

        this.currentScene = next;
        this.currentMetrics = nextMetrics;
        int snapMask = next.snapshot().visibleCategoryMask();
        this.visibleCategoryMask = snapMask != 0 ? snapMask : ITrainsCategory.ALL_MASK;

        this.stickerOverrides.clear();
        this.freePlaceOverrides.clear();
        this.activeDrag = null;
        this.hoveredPick = PickResult.NONE;
        this.sceneRevision++;
        this.dynamicRevision++;
        rebuildDragTargets();

        if (!isCarriageSwitch && !cameraInitialized) {
            resetCameraImmediate();
        }
        this.panTrack = MathClamp.clamp(this.panTrack, -maxTrackPan(), maxTrackPan());
    }

    /** Clears all scenes, animations, overrides, hover, and drag state. */
    public void clear() {
        this.currentScene = null;
        this.currentMetrics = SceneMetrics.EMPTY;
        this.exitingScene = null;
        this.exitingMetrics = SceneMetrics.EMPTY;
        this.dragTargets = List.of();
        this.dragTargetShell = List.of();
        this.dragTargetSurfaceOut = List.of();
        this.stickerOverrides.clear();
        this.freePlaceOverrides.clear();
        this.switchStartedAt = Double.NEGATIVE_INFINITY;
        this.switchProgress = 1.0;
        this.switchStepDir = 0;
        this.activeDrag = null;
        this.hoveredPick = PickResult.NONE;
        this.resettingView = false;
        this.cameraInitialized = false;
    }

    // ---- Camera & Cutaway Controls ----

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
        if (Double.isFinite(nowSec)) {
            animate(nowSec);
        }
        this.resetFromYaw = this.yaw;
        this.resetFromPitch = this.pitch;
        this.resetFromZoom = this.zoom;
        this.resetFromPan = this.panTrack;
        double targetY = defaultYaw();
        double diff = wrapDegrees(targetY - this.yaw);
        this.resetTargetYaw = this.yaw + diff;
        this.resetTargetPitch = DEFAULT_PITCH;
        this.resetTargetZoom = 1.0;
        this.resetStartedAt = Double.isFinite(nowSec) ? nowSec : 0.0;
        this.resettingView = true;
    }

    /** Immediately snaps the camera to its default orientation for the current carriage axis. */
    public void resetCameraImmediate() {
        this.yaw = defaultYaw();
        this.pitch = DEFAULT_PITCH;
        this.zoom = 1.0;
        this.panTrack = 0.0;
        this.resettingView = false;
        this.cameraInitialized = true;
    }

    /** Right-drag free orbit rotation (exact {@code 0.65} yaw / {@code 0.55} pitch sensitivity, clamped pitch). */
    public void orbit(double dx, double dy) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy)) return;
        this.resettingView = false;
        this.yaw += dx * 0.65;
        this.pitch = MathClamp.clamp(this.pitch + dy * 0.55, MIN_PITCH, MAX_PITCH);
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
    }

    // ---- Screen-to-Ray Projection (Exact Orthographic Parity with Viewport3DRenderer) ----

    /**
     * Converts viewport-local pointer coordinates {@code (localMouseX, localMouseY)} inside
     * {@code [0..vpW, 0..vpH]} into a pick {@link Ray} in centered viewport world coordinates,
     * matching {@link Viewport3DRequest}'s orthographic view/projection matrices pixel-for-pixel.
     */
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

        boolean shell = dragTargetShell.get(idx);
        double surfOut = dragTargetSurfaceOut.get(idx);
        if (target.isSticker()) {
            float[] off = effectiveStickerOffset(target.sticker());
            this.activeDrag = new ActiveDrag(
                    idx, target, shell, surfOut, startUv.u(), startUv.v(),
                    off[0], off[1], 0.0f, 0.0f, 0.0f);
        } else {
            float[] off = effectiveFreePlaceOffset(target.cell(), target.freePlace());
            this.activeDrag = new ActiveDrag(
                    idx, target, shell, 0.0, startUv.u(), startUv.v(),
                    0.0f, 0.0f, off[0], off[1], off[2]);
        }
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
                activeDrag.moved = true;
                stickerOverrides.put(target.stickerId(), new float[]{nextU, nextV});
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
                activeDrag.moved = true;
                freePlaceOverrides.put(target.cell(), new float[]{nextOx, nextOy, nextOz});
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
            if (finished.target.isSticker()) {
                this.stickerOverrides.remove(finished.target.stickerId());
            } else {
                this.freePlaceOverrides.remove(finished.target.cell());
            }
            return Optional.empty();
        }

        ITrainsSnapshot.CarriageSnapshot snap = currentScene.snapshot();
        ITrainsDragOp op;
        if (finished.target.isSticker()) {
            UUID sid = finished.target.stickerId();
            this.currentScene = currentScene.withUpdatedSticker(sid, finished.curU, finished.curV);
            this.stickerOverrides.remove(sid);
            op = snap.running()
                    ? ITrainsDragOp.MoveSticker.forRunning(snap.carriageId(), sid, finished.curU, finished.curV).clamped()
                    : ITrainsDragOp.MoveSticker.forStatic(snap.staticOrigin(), sid, finished.curU, finished.curV).clamped();
        } else {
            Cell targetCell = finished.target.cell();
            this.currentScene = currentScene.withUpdatedFreePlace(
                    targetCell, finished.curOx, finished.curOy, finished.curOz);
            this.freePlaceOverrides.remove(targetCell);
            op = snap.running()
                    ? ITrainsDragOp.MoveFreePlace.forRunning(
                            snap.carriageId(), targetCell, finished.curOx, finished.curOy, finished.curOz).clamped()
                    : ITrainsDragOp.MoveFreePlace.forStatic(
                            snap.staticOrigin(), targetCell, finished.curOx, finished.curOy, finished.curOz).clamped();
        }

        this.currentMetrics = analyzeScene(this.currentScene);
        this.sceneRevision++;
        this.dynamicRevision++;
        rebuildDragTargets();
        return Optional.of(new DragCommit(op));
    }

    /** Cancels an active drag and immediately restores the item's original pre-drag position. */
    public boolean cancelDrag() {
        if (activeDrag == null) {
            return false;
        }
        ActiveDrag cancelled = activeDrag;
        activeDrag = null;
        if (cancelled.target.isSticker()) {
            stickerOverrides.remove(cancelled.target.stickerId());
        } else {
            freePlaceOverrides.remove(cancelled.target.cell());
        }
        dynamicRevision++;
        return true;
    }

    // ---- API-6 Frame Builder ----

    /**
     * Advances animations to {@code nowSec} and emits a complete pure-Java API-6 {@link StageFrame}
     * containing:
     * <ol>
     *   <li>Decorative rail bed aligned to {@code alongX} (pure procedural standard-gauge mesh when
     *       {@code trackGeometryId} is null/blank — zero unauthorized track block);</li>
     *   <li>Simultaneous {@code exitingScene} and incoming {@code currentScene} interior + lifted/faded
     *       shell {@link ActionGroupFrame}s (blocks, bogeys, FreePlace, FreePaint, ModelWorkbench,
     *       BOTH {@code WINDOW} and {@code DECAL} stickers, and all live signage {@link VectorTextSurface}s);</li>
     *   <li>Channel E {@link GizmoOverlaySubmission} (hover highlight or active green drag frame &amp; U/V axes);</li>
     *   <li>Authentic localization HUD key + drag deltas.</li>
     * </ol>
     */
    public StageFrame buildFrame(double nowSec, int vpW, int vpH, String trackGeometryId) {
        int safeW = Math.max(1, vpW);
        int safeH = Math.max(1, vpH);
        this.lastVpW = safeW;
        this.lastVpH = safeH;
        if (Double.isFinite(nowSec)) {
            animate(nowSec);
        }

        if (currentScene == null || currentScene.isEmpty()) {
            Viewport3DRequest emptyReq = new Viewport3DRequest(
                    REQUEST_ID, Viewport3DRequest.Target.GUI_VIEWPORT,
                    safeW, safeH, 24.0, yaw, pitch, 40.0, Vec.ZERO,
                    Viewport3DRequest.LightingPreset.STUDIO,
                    List.of(), List.of(), List.of(), List.of(), List.of(), 4.0);
            return new StageFrame(emptyReq, HUD_HINT, new Object[0], false, 0.0f, 0.0f, false, PickResult.NONE);
        }

        float targetBaseScale = computeBaseScale(currentScene, currentMetrics, safeW, safeH);
        boolean switching = isSwitching();
        float effectiveBaseScale = (switching && switchFromBaseScale > 0.0f)
                ? lerp(switchFromBaseScale, targetBaseScale, (float) switchProgress)
                : targetBaseScale;
        this.lastComputedBaseScale = effectiveBaseScale;

        double scale = Math.max(0.5, effectiveBaseScale * zoom);
        double orthoHalfH = safeH / (2.0 * scale);
        double diagHoriz = Math.hypot(currentMetrics.spanX(), currentMetrics.spanZ());
        double camDist = Math.max(24.0, Math.hypot(diagHoriz, currentMetrics.spanY()) * 2.0 + 16.0);
        Vec lookAt = currentLookAt();

        List<ActionGroupFrame> groups = new ArrayList<>(6);
        List<ProceduralMeshSpec> inlineMeshes = new ArrayList<>();
        List<VectorTextSurface> inlineSurfaces = new ArrayList<>();

        // 1. Decorative rail bed aligned strictly to currentScene.alongX() (ZERO unauthorized track block!)
        appendDecorativeRailBed(groups, inlineMeshes, trackGeometryId);

        // 2. Incoming and exiting carriage scenes (interior + lifted/faded shell + custom visuals + signage)
        if (switching && exitingScene != null) {
            Vec trackVec = currentScene.alongX() ? new Vec(1.0, 0.0, 0.0) : new Vec(0.0, 0.0, 1.0);
            Vec rotTrack = cameraViewRotation().transformDirection(trackVec);
            double rightTrackDir = rotTrack.x() >= 0.0 ? 1.0 : -1.0;
            double enterStart = switchStepDir * rightTrackDir * switchSlideDist;
            double newOffset = enterStart * (1.0 - switchProgress);
            double oldOffset = -enterStart * switchProgress;
            float newOpacity = MathClamp.clamp((float) (switchProgress * 1.5), 0.0f, 1.0f);
            float oldOpacity = MathClamp.clamp((float) ((1.0 - switchProgress) * 1.4), 0.0f, 1.0f);

            RenderPose exitBasePose = buildExitingAlignedPose(oldOffset);
            emitSceneLayers("exit", exitingScene, exitingMetrics, false,
                    GROUP_EXIT_INTERIOR, GROUP_EXIT_SHELL,
                    exitBasePose, oldOpacity, exitingShellVisibility,
                    groups, inlineMeshes, inlineSurfaces);

            RenderPose enterBasePose = buildCurrentBasePose(newOffset);
            emitSceneLayers("cur", currentScene, currentMetrics, true,
                    GROUP_CUR_INTERIOR, GROUP_CUR_SHELL,
                    enterBasePose, newOpacity, shellVisibility,
                    groups, inlineMeshes, inlineSurfaces);
        } else {
            RenderPose curBasePose = buildCurrentBasePose(0.0);
            emitSceneLayers("cur", currentScene, currentMetrics, true,
                    GROUP_CUR_INTERIOR, GROUP_CUR_SHELL,
                    curBasePose, 1.0f, shellVisibility,
                    groups, inlineMeshes, inlineSurfaces);
        }

        // 3. Channel E gizmos (hover wireframes, sticker outline loops, active green drag frame & U/V axes)
        List<GizmoOverlaySubmission> gizmos = buildGizmos(switching);

        Viewport3DRequest request = new Viewport3DRequest(
                REQUEST_ID,
                Viewport3DRequest.Target.GUI_VIEWPORT,
                safeW, safeH,
                camDist,
                yaw, pitch, 40.0,
                lookAt,
                Viewport3DRequest.LightingPreset.STUDIO,
                groups,
                List.of(),
                inlineMeshes,
                inlineSurfaces,
                gizmos,
                orthoHalfH);

        // 4. Authentic localized HUD key & drag deltas (ZERO hardcoded "ESC取消" or CJK!)
        boolean dragging = activeDrag != null;
        String hudKey;
        float du = 0.0f;
        float dv = 0.0f;
        boolean fine = false;
        if (dragging) {
            fine = activeDrag.fineMode;
            hudKey = fine ? HUD_STEP_FINE : HUD_STEP_COARSE;
            du = activeDrag.lastDeltaU;
            dv = activeDrag.lastDeltaV;
        } else {
            hudKey = hasDraggableItems() ? HUD_HINT_DRAG : HUD_HINT;
        }

        return new StageFrame(request, hudKey, new Object[0], dragging, du, dv, fine,
                dragging ? PickResult.NONE : hoveredPick);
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
        } else if (payload instanceof SignageCellData.VehicleMarkingPanel vmp) {
            // Strict non-blank marking filter (P1-1.5): blank VehicleMarkingPanel is NEVER pickable
            if (vmp.hasAnyMarkingText()) {
                cats.add(ITrainsCategory.MODERN_MARKING);
            }
            int slots = Math.max(1, Math.min(2, markingSlots <= 0 ? 2 : markingSlots));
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

        PanelDisplayLayout mount = resolveDisplayMount(props);
        if ((passengerDisplay && mount.hasNumber())
                || (payload instanceof SignageCellData.PassengerPanel && (mount == PanelDisplayLayout.NONE || mount.hasNumber()))) {
            cats.add(ITrainsCategory.ELECTRONIC_NUMBER);
        }

        if (isAppearanceBlockPath(blockId.path())) {
            cats.add(ITrainsCategory.APPEARANCE);
        }

        if (isStandaloneBogeyPath(blockId.path())) {
            cats.add(ITrainsCategory.BOGEY);
        }

        return cats.isEmpty() ? List.of() : List.copyOf(cats);
    }

    /** Estimates carriage floor Y coordinate (relative to {@code minY}) matching {@code CreateiTrainsCarriageFlowExtractor}. */
    public static int estimateFloorY(Collection<StageCell> cells) {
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
            String path = c.blockId().path().toLowerCase(Locale.ROOT);
            if (path.contains("floor") || path.contains("slab_")) {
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

    /**
     * Pure-Java shell (wall + roof) cutaway classifier verbatim to {@code CreateiTrainsCarriageFlowExtractor.classifyShell}.
     */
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

        String path = blockId == null ? "" : blockId.path().toLowerCase(Locale.ROOT);
        if (path.contains("bogey") || path.contains("coupler")
                || path.contains("floor") || path.contains("skirt")
                || path.contains("seat") || path.contains("bed") || path.contains("berth")
                || path.contains("table") || path.contains("toilet") || path.contains("boiler")
                || path.contains("boiling_water") || path.contains("controls")
                || path.contains("chair") || path.contains("bench") || path.contains("sink")
                || path.contains("counter") || path.contains("cabinet") || path.contains("battery")
                || path.contains("underframe") || path.contains("chassis")) {
            return false;
        }
        if (path.contains("carport") || path.contains("roof") || path.contains("ceiling")
                || path.contains("air_condition") || path.contains("ventiduct")
                || path.contains("pantograph") || path.contains("insulator")) {
            return true;
        }
        if (path.contains("lacquered_board") || path.contains("carriage_type")
                || path.contains("carriage_no") || path.contains("train_speed")
                || path.contains("display_panel") || path.contains("side_display")
                || path.contains("end_face") || path.contains("endface")) {
            return true;
        }

        int nx = localCell.x() - minX;
        int ny = localCell.y() - minY;
        int nz = localCell.z() - minZ;
        int latMax = (alongX ? spanZ : spanX) - 1;
        int lat = alongX ? nz : nx;
        boolean outerLat = latMax >= 2 && (lat == 0 || lat == latMax);
        boolean outerLong = alongX
                ? (spanX >= 3 && (nx == 0 || nx == spanX - 1))
                : (spanZ >= 3 && (nz == 0 || nz == spanZ - 1));

        if (ny > floorY && (path.contains("panel") || path.contains("window")
                || path.contains("glass") || path.contains("pane")
                || path.contains("door") || path.contains("wall"))) {
            return outerLat || outerLong || ny >= spanY - 1;
        }
        if (spanY >= 3 && ny >= spanY - 1 && ny > floorY) {
            return true;
        }
        return ny > floorY && outerLat;
    }

    /** Infers the FreePlace planar-drag support plane normal verbatim to {@code CreateiTrainsCarriageFlowExtractor}. */
    public static Face inferFreePlacePlaneNormal(Cell pos, FreePlaceConfig cfg, Map<Cell, StageCell> cellsByPos) {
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

    /** Canonical property-preserving blockstate geometry key matching {@code CarriageRenderEmitter.blockStateGeometryId}. */
    public static String blockStateGeometryId(BlockId blockId, Map<String, String> properties) {
        if (blockId == null || blockId.isAir()) return "";
        if (properties == null || properties.isEmpty()) {
            return "block:" + blockId;
        }
        TreeMap<String, String> sorted = new TreeMap<>(properties);
        StringBuilder sb = new StringBuilder("blockstate:").append(blockId).append('[');
        boolean first = true;
        for (Map.Entry<String, String> e : sorted.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        sb.append(']');
        return sb.toString();
    }

    /** Quintic smoothstep ease ({@code 6t^5 - 15t^4 + 10t^3}) verbatim to {@code CarriageFlowLayout.ease}. */
    public static double ease(double t) {
        double c = MathClamp.clamp(t, 0.0, 1.0);
        return c * c * c * (c * (c * 6.0 - 15.0) + 10.0);
    }

    // ---- State Accessors ----

    public StageScene currentScene() { return currentScene; }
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
            panTrack = resetFromPan * (1.0 - t);
            if (raw >= 1.0) {
                yaw = defaultYaw();
                pitch = DEFAULT_PITCH;
                zoom = 1.0;
                panTrack = 0.0;
                resettingView = false;
            }
        }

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

    private double effectiveScale(int vpW, int vpH) {
        if (currentScene == null) return Math.max(0.5, 8.0 * zoom);
        float base = lastComputedBaseScale > 0.0f
                ? lastComputedBaseScale
                : computeBaseScale(currentScene, currentMetrics, vpW, vpH);
        return Math.max(0.5, base * zoom);
    }

    private Vec currentLookAt() {
        if (currentScene == null) return Vec.ZERO;
        double lx = currentScene.alongX() ? -panTrack : 0.0;
        double lz = currentScene.alongX() ? 0.0 : -panTrack;
        // Visually balances carriage + decorative rail bed slightly downward (matching iTrainsCarriageFlowViewport:459-461)
        double ly = -0.25;
        return new Vec(lx, ly, lz);
    }

    private Mat4 cameraViewRotation() {
        return Mat4.rotationX(Math.toRadians(pitch)).mul(Mat4.rotationY(Math.toRadians(yaw)));
    }

    private static float computeBaseScale(StageScene scene, SceneMetrics m, int w, int h) {
        float diagHoriz = (float) Math.hypot(m.spanX(), m.spanZ());
        float fitW = (w - 18.0f) / Math.max(4.0f, diagHoriz * 0.88f);
        float fitH = (h - 18.0f) / Math.max(3.5f, (m.spanY() + 0.8f) * 1.12f + diagHoriz * 0.36f);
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
        double exitOffsetY = curRailYCentered - exitingMetrics.railTopYInSceneSpace();

        double rawRefLat = refAlongX
                ? (currentMetrics.railCenterZ() - currentScene.centerZ())
                : (currentMetrics.railCenterX() - currentScene.centerX());
        double refLat = currentScene.reversed() ? -rawRefLat : rawRefLat;
        double tx = refAlongX ? trackOffset : refLat;
        double tz = refAlongX ? refLat : trackOffset;

        Mat4 m = Mat4.translation(tx, 0.0, tz);
        double rotY = (exitAlongX != refAlongX ? Math.PI * 0.5 : 0.0)
                + (exitingScene.reversed() ? Math.PI : 0.0);
        if (rotY != 0.0) {
            m = m.mul(Mat4.rotationY(rotY));
        }
        double pivotX = exitAlongX ? exitingScene.centerX() : exitingMetrics.railCenterX();
        double pivotZ = exitAlongX ? exitingMetrics.railCenterZ() : exitingScene.centerZ();
        m = m.mul(Mat4.translation(-pivotX, exitOffsetY, -pivotZ));
        return RenderPose.fromMat4(m);
    }

    // ---- Decorative Rail Bed (Pure Procedural Standard Gauge — Zero Unauthorized Track Block) ----

    private void appendDecorativeRailBed(
            List<ActionGroupFrame> groups,
            List<ProceduralMeshSpec> inlineMeshes,
            String trackGeometryId) {
        boolean alongX = currentScene.alongX();
        int longSpan = currentMetrics.longSpan(alongX);
        int span = longSpan + 56;
        int half = span / 2 + 1;

        double railTopY = currentMetrics.railTopYInSceneSpace() - currentScene.centerY();
        double rawLatOffset = alongX
                ? (currentMetrics.railCenterZ() - currentScene.centerZ())
                : (currentMetrics.railCenterX() - currentScene.centerX());
        double latOffset = currentScene.reversed() ? -rawLatOffset : rawLatOffset;
        int railAlpha = (Math.round(RAIL_OPACITY * 255.0f) << 24) | 0xFFFFFF;
        InstanceParams railParams = InstanceParams.DEFAULT.withTint(railAlpha);

        if (trackGeometryId != null && !trackGeometryId.isBlank() && !isForbiddenTrackBlockId(trackGeometryId)) {
            List<ModelPartRef> railParts = new ArrayList<>(half * 2 + 1);
            double tileY = railTopY - 0.75;
            Quat rot90 = Quat.rotationY(Math.PI * 0.5);
            for (int i = -half; i <= half; i++) {
                RenderPose pose = alongX
                        ? RenderPose.fromMat4(
                                Mat4.translation(i, tileY, latOffset)
                                        .mul(Mat4.fromQuat(rot90))
                                        .mul(Mat4.translation(-0.5, 0.0, -0.5)))
                        : RenderPose.translated(latOffset - 0.5, tileY, i - 0.5);
                railParts.add(new ModelPartRef(trackGeometryId, "cutout", pose, InstanceParams.DEFAULT));
            }
            groups.add(new ActionGroupFrame(
                    GROUP_RAIL, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                    sceneRevision, RenderPose.IDENTITY, Optional.empty(), railParts, railParams));
            return;
        }

        ProceduralMeshSpec railMesh = buildDecorativeRailMesh(
                alongX, half, railTopY, latOffset, Math.max(1L, sceneRevision));
        inlineMeshes.add(railMesh);
        groups.add(new ActionGroupFrame(
                GROUP_RAIL, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                sceneRevision, RenderPose.IDENTITY, Optional.empty(),
                List.of(new ModelPartRef(PROCEDURAL_RAIL_MESH_ID, "solid", RenderPose.IDENTITY, InstanceParams.DEFAULT)),
                railParams));
    }

    private static ProceduralMeshSpec buildDecorativeRailMesh(
            boolean alongX, int halfSpan, double railTopY, double latCenter, long rev) {
        List<ProceduralMeshSpec.Tri> tris = new ArrayList<>(Math.max(128, (halfSpan * 2 + 4) * 12));
        int faceId = 0;
        double railBotY = railTopY - 0.14;
        double railHalfW = 0.038;
        double endSpan = halfSpan + 0.5;
        int steelTop = 0xFF9EA6B0;
        int steelSide = 0xFF6B7178;
        int sleeperTop = 0xFF8C877E;
        int sleeperSide = 0xFF68645C;
        double sleeperTopY = railBotY + 0.01;
        double sleeperBotY = sleeperTopY - 0.14;

        // Two continuous standard-gauge (1.435m) steel rails
        for (double side : new double[]{-1.0, 1.0}) {
            double lat = latCenter + side * HALF_GAUGE;
            if (alongX) {
                faceId = appendColoredBox(tris, faceId,
                        -endSpan, railBotY, lat - railHalfW,
                        endSpan, railTopY, lat + railHalfW,
                        steelTop, steelSide);
            } else {
                faceId = appendColoredBox(tris, faceId,
                        lat - railHalfW, railBotY, -endSpan,
                        lat + railHalfW, railTopY, endSpan,
                        steelTop, steelSide);
            }
        }

        // Concrete sleepers every 1.0m along the track axis
        for (int i = -halfSpan; i <= halfSpan; i++) {
            if (alongX) {
                faceId = appendColoredBox(tris, faceId,
                        i - 0.13, sleeperBotY, latCenter - 1.25,
                        i + 0.13, sleeperTopY, latCenter + 1.25,
                        sleeperTop, sleeperSide);
            } else {
                faceId = appendColoredBox(tris, faceId,
                        latCenter - 1.25, sleeperBotY, i - 0.13,
                        latCenter + 1.25, sleeperTopY, i + 0.13,
                        sleeperTop, sleeperSide);
            }
        }

        // Crushed stone ballast bed beneath sleepers
        if (alongX) {
            appendColoredBox(tris, faceId,
                    -endSpan, sleeperBotY - 0.10, latCenter - 1.65,
                    endSpan, sleeperBotY, latCenter + 1.65,
                    0xFF56534E, 0xFF43403C);
        } else {
            appendColoredBox(tris, faceId,
                    latCenter - 1.65, sleeperBotY - 0.10, -endSpan,
                    latCenter + 1.65, sleeperBotY, endSpan,
                    0xFF56534E, 0xFF43403C);
        }

        return new ProceduralMeshSpec(PROCEDURAL_RAIL_MESH_ID, rev, tris);
    }

    // ---- Scene Layer Emission (Blocks, Bogeys, FreePlace, FreePaint, Workbench, Stickers, Signage) ----

    private void emitSceneLayers(
            String prefix,
            StageScene scene,
            SceneMetrics metrics,
            boolean applyLiveOverrides,
            long interiorGroupId,
            long shellGroupId,
            RenderPose basePose,
            float opacity,
            float shellVis,
            List<ActionGroupFrame> outGroups,
            List<ProceduralMeshSpec> outMeshes,
            List<VectorTextSurface> outSurfaces) {
        if (opacity <= 0.001f) return;

        boolean emitShell = metrics.hasShell() && (opacity * shellVis) > 0.001f;
        RenderPose shellPose = RenderPose.translated(0.0, (1.0 - shellVis) * SHELL_LIFT_HEIGHT, 0.0)
                .compose(basePose);

        List<ModelPartRef> interiorParts = new ArrayList<>();
        List<ModelPartRef> shellParts = emitShell ? new ArrayList<>() : null;

        long rev = Math.max(1L, sceneRevision * 31L + dynamicRevision);

        for (StageCell cell : scene.cells()) {
            boolean isShell = cell.shell();
            if (isShell && !emitShell) continue;
            List<ModelPartRef> targetParts = isShell ? shellParts : interiorParts;
            RenderPose layerPose = isShell ? shellPose : basePose;
            long ownerGroupId = isShell ? shellGroupId : interiorGroupId;

            emitStageCell(prefix, cell, ownerGroupId, rev, layerPose, applyLiveOverrides,
                    targetParts, outMeshes, outSurfaces);
        }

        // Attached bogeys (BogeyAttachmentPayload bound to arbitrary floor blocks)
        for (BogeyAttachmentPayload bp : scene.attachedBogeys()) {
            if (bp != null) {
                emitAttachedBogeyParts(bp, interiorParts);
            }
        }

        // Stickers: BOTH WINDOW and DECAL
        for (StageSticker st : scene.stickers()) {
            StickerEntry entry = st.entry();
            boolean isShell = metrics.stickerShellById().getOrDefault(entry.id(), Boolean.FALSE);
            if (isShell && !emitShell) continue;
            List<ModelPartRef> targetParts = isShell ? shellParts : interiorParts;
            double surfOut = metrics.stickerSurfaceOutById().getOrDefault(entry.id(), STICKER_DEFAULT_OUTWARD);
            emitStageSticker(prefix, entry, surfOut, rev, applyLiveOverrides, targetParts, outMeshes);
        }

        if (!interiorParts.isEmpty()) {
            outGroups.add(new ActionGroupFrame(
                    interiorGroupId, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                    rev, basePose, Optional.empty(), interiorParts, tintParams(opacity)));
        }
        if (emitShell && shellParts != null && !shellParts.isEmpty()) {
            outGroups.add(new ActionGroupFrame(
                    shellGroupId, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                    rev, shellPose, Optional.empty(), shellParts, tintParams(opacity * shellVis)));
        }
    }

    private void emitStageCell(
            String prefix,
            StageCell cell,
            long ownerGroupId,
            long rev,
            RenderPose layerPose,
            boolean applyLiveOverrides,
            List<ModelPartRef> outParts,
            List<ProceduralMeshSpec> outMeshes,
            List<VectorTextSurface> outSurfaces) {
        Cell pos = cell.localCell();
        CellPayload payload = cell.payload();

        // 1. FreePlace: ALWAYS rendered via posed FreePlace transform (NEVER emits unmoved static block!)
        if (payload instanceof FreePlaceCellData fpData) {
            FreePlaceConfig baseCfg = FreePlaceConfig.fromCellData(fpData);
            float[] off = applyLiveOverrides
                    ? effectiveFreePlaceOffset(pos, baseCfg)
                    : new float[]{baseCfg.offsetX(), baseCfg.offsetY(), baseCfg.offsetZ()};
            FreePlaceConfig liveCfg = baseCfg.withOffset(off[0], off[1], off[2]);
            Quat rot = liveCfg.rotationQuat();
            Vec rotCenter = rot.rotate(new Vec(-0.5, -0.5, -0.5));
            Vec t = new Vec(
                    pos.x() + 0.5 + off[0] + rotCenter.x(),
                    pos.y() + 0.5 + off[1] + rotCenter.y(),
                    pos.z() + 0.5 + off[2] + rotCenter.z());
            String fpGeomId = resolveFreePlaceGeometryId(cell, liveCfg);
            outParts.add(new ModelPartRef(fpGeomId, "cutout", RenderPose.rigid(t, rot), InstanceParams.DEFAULT));
            return;
        }

        // 2. FreePaint 6-face panel via CustomSceneEmitter
        if (payload instanceof FreePaintPanelCellData fpPanel) {
            Face facing = parseFacing(cell.properties().get("facing"), Face.NORTH);
            FreePaintConfigs.PanelConfig cfg = FreePaintConfigs.PanelConfig.fromCellData(fpPanel);
            String meshId = "itrains_" + prefix + "_fpp_" + pos.x() + "_" + pos.y() + "_" + pos.z();
            ProceduralMeshSpec mesh = CustomSceneEmitter.buildFreePaintPanelMesh(
                    meshId, rev, pos.x(), pos.y(), pos.z(), facing, cfg, textureResolver);
            if (!mesh.isEmpty()) {
                outMeshes.add(mesh);
                outParts.add(ModelPartRef.of(meshId, "cutout"));
            }
            return;
        }

        // 3. FreePaint 9-slot roof via CustomSceneEmitter
        if (payload instanceof FreePaintRoofCellData fpRoof) {
            Face facing = parseFacing(cell.properties().get("facing"), Face.NORTH);
            boolean acOpen = "true".equals(cell.properties().get("open"));
            FreePaintConfigs.RoofConfig cfg = FreePaintConfigs.RoofConfig.fromCellData(fpRoof);
            String meshId = "itrains_" + prefix + "_fpr_" + pos.x() + "_" + pos.y() + "_" + pos.z();
            ProceduralMeshSpec mesh = CustomSceneEmitter.buildFreePaintRoofMesh(
                    meshId, rev, facing, cfg, acOpen, textureResolver);
            if (!mesh.isEmpty()) {
                outMeshes.add(mesh);
                outParts.add(ModelPartRef.of(meshId, "cutout", RenderPose.translated(pos.x(), pos.y(), pos.z())));
            }
            return;
        }

        // 3b. FreePaint 6-face omni block via CustomSceneEmitter
        if (payload instanceof FreePaintOmniCellData fpOmni) {
            Face facing = parseFacing(cell.properties().get("facing"), Face.NORTH);
            FreePaintConfigs.OmniConfig cfg = FreePaintConfigs.OmniConfig.fromCellData(fpOmni);
            String meshId = "itrains_" + prefix + "_fpo_" + pos.x() + "_" + pos.y() + "_" + pos.z();
            ProceduralMeshSpec mesh = CustomSceneEmitter.buildFreePaintOmniMesh(
                    meshId, rev, facing, cfg, textureResolver);
            if (!mesh.isEmpty()) {
                outMeshes.add(mesh);
                outParts.add(ModelPartRef.of(meshId, "cutout", RenderPose.translated(pos.x(), pos.y(), pos.z())));
            }
            return;
        }

        // 4. ModelWorkbench hierarchical scene via CustomSceneEmitter
        if (payload instanceof ModelWorkbenchCellData wbData) {
            WorkbenchModels.SceneConfig sceneCfg = WorkbenchModels.fromCellData(wbData);
            float doorProg = wbData.doorOpen() ? 1.0f : 0.0f;
            String meshId = "itrains_" + prefix + "_wb_" + pos.x() + "_" + pos.y() + "_" + pos.z();
            ProceduralMeshSpec mesh = CustomSceneEmitter.buildWorkbenchMesh(
                    meshId, rev, sceneCfg, doorProg, workbenchMeshResolver, textureResolver);
            if (!mesh.isEmpty()) {
                outMeshes.add(mesh);
                outParts.add(ModelPartRef.of(meshId, "cutout", RenderPose.translated(pos.x(), pos.y(), pos.z())));
            }
            return;
        }

        // 5. Standalone Bogey: emit authentic BogeyRenderEmitter parts + bolster top blockstate
        if (payload instanceof BogeyCellData bogey) {
            emitBogeyParts(cell, bogey, false, outParts);
            return;
        }

        // 6. Standard blockstate geometry (including CRH2A/SS7D heads, panels, signs, couplers, seats, etc.)
        String geomId = cell.effectiveGeometryId();
        if (!geomId.isEmpty() && !cell.blockId().isAir()) {
            outParts.add(new ModelPartRef(geomId, "cutout", RenderPose.translated(pos.x(), pos.y(), pos.z()),
                    InstanceParams.DEFAULT));
        }

        // 6b. Integrated CRH2A head bogey when enabled
        if (payload instanceof HeadCellData.Crh2Head crh2 && crh2.bogeyEnabled()) {
            emitBogeyParts(cell, crh2.bogey(), true, outParts);
        }

        // 7. Dynamic Signage VectorTextSurfaces (all 8 signage categories)
        emitCellSignageSurfaces(prefix, cell, ownerGroupId, rev, layerPose, outSurfaces);
    }

    private void emitBogeyParts(
            StageCell cell,
            BogeyCellData bogey,
            boolean headIntegrated,
            List<ModelPartRef> outParts) {
        Cell pos = cell.localCell();
        int mountX = pos.x();
        int mountY = pos.y();
        int mountZ = pos.z();
        String bogeyId = !bogey.bogeyTypeId().isBlank() ? bogey.bogeyTypeId() : cell.blockId().toString();
        boolean xAxis;
        boolean isSouthOrEast;
        if (headIntegrated) {
            Face headFacing = parseFacing(cell.properties().get("facing"), Face.NORTH);
            Cell off = HeadLayoutMath.offset45(HeadLayoutMath.CRH2A_BOGEY_PART, headFacing);
            mountX += off.x();
            mountY += off.y();
            mountZ += off.z();
            xAxis = headFacing == Face.EAST || headFacing == Face.WEST;
            isSouthOrEast = headFacing == Face.SOUTH || headFacing == Face.EAST;
        } else {
            xAxis = "x".equals(cell.properties().get("axis"));
            String facing = cell.properties().getOrDefault("facing", "north");
            isSouthOrEast = "south".equals(facing) || "east".equals(facing);
        }

        Point3 disp = BogeyTuning.longitudinalDisplacement(xAxis, bogey.longitudinal());
        double floorOffset = bogey.floorHeightOffset();
        Mat4 bogeyBase = Mat4.translation(
                mountX + 0.5 + disp.x(),
                mountY + 0.5 + BogeyRenderEmitter.WORLD_BOGEY_MODEL_Y - floorOffset,
                mountZ + 0.5 + disp.z());
        if (xAxis) {
            bogeyBase = bogeyBase.mul(Mat4.rotationY(Math.PI * 0.5));
        }
        RenderPose bogeyBasePose = RenderPose.fromMat4(bogeyBase);
        List<ModelPartRef> parts = BogeyRenderEmitter.emitParts(
                bogeyId, 0.0, bogey.reversed(), Mat4.IDENTITY, false, 0.0, 28.0, null, isSouthOrEast);
        for (ModelPartRef part : parts) {
            outParts.add(new ModelPartRef(
                    part.geometryId(),
                    part.materialId(),
                    bogeyBasePose.compose(part.localPose()),
                    part.params()));
        }

        // Emit separate bolster and EMU floor parts (unshifted base models via #bogey_bolster / #bogey_floor)
        if (!headIntegrated) {
            String topGeom = cell.effectiveGeometryId();
            if (!topGeom.isEmpty()) {
                BogeyRenderEmitter.BogeyTopPlacement tp = BogeyRenderEmitter.computeTopPlacement(
                        bogeyId, bogey.floorHeight(), bogey.longitudinal(), bogey.headMounted(),
                        xAxis, true, bogey.reversed());
                Vec bo = tp.bolsterOffset();
                RenderPose bolsterPose;
                if (tp.mirrorAlongAxis()) {
                    bolsterPose = xAxis
                            ? RenderPose.mirrored(new Vec(pos.x() + 1.0 + bo.x(), pos.y() + bo.y(), pos.z() + bo.z()),
                                    Quat.IDENTITY, true, false, false)
                            : RenderPose.mirrored(new Vec(pos.x() + bo.x(), pos.y() + bo.y(), pos.z() + 1.0 + bo.z()),
                                    Quat.IDENTITY, false, false, true);
                } else {
                    bolsterPose = RenderPose.translated(pos.x() + bo.x(), pos.y() + bo.y(), pos.z() + bo.z());
                }
                outParts.add(ModelPartRef.of(
                        topGeom + CarriageDynamicVisualEmitter.BOGEY_BOLSTER_SUFFIX, "cutout", bolsterPose));
                if (tp.showFloor()) {
                    Vec fo = tp.floorOffset();
                    outParts.add(ModelPartRef.of(
                            topGeom + CarriageDynamicVisualEmitter.BOGEY_FLOOR_SUFFIX, "cutout",
                            RenderPose.translated(pos.x() + fo.x(), pos.y() + fo.y(), pos.z() + fo.z())));
                }
            }
        }
    }

    private void emitAttachedBogeyParts(BogeyAttachmentPayload bp, List<ModelPartRef> outParts) {
        Cell pos = bp.anchorCell();
        BogeyCellData bogey = bp.bogey();
        String bogeyId = bogey.bogeyTypeId().isBlank() ? "hexie:cw2" : bogey.bogeyTypeId();
        boolean xAxis = bp.xAxis();
        BogeyRenderEmitter.BogeyTopPlacement tp = BogeyRenderEmitter.computeTopPlacement(
                bogeyId, bogey.floorHeight(), bogey.longitudinal(), false, xAxis, true, bogey.reversed());
        Vec bo = tp.bolsterOffset();
        double floorOffset = bogey.floorHeightOffset();
        Mat4 bogeyBase = Mat4.translation(
                pos.x() + 0.5 + bo.x(),
                pos.y() + 0.5 + BogeyRenderEmitter.WORLD_BOGEY_MODEL_Y - floorOffset,
                pos.z() + 0.5 + bo.z());
        if (xAxis) {
            bogeyBase = bogeyBase.mul(Mat4.rotationY(Math.PI * 0.5));
        }
        RenderPose bogeyBasePose = RenderPose.fromMat4(bogeyBase);
        List<ModelPartRef> parts = BogeyRenderEmitter.emitParts(
                bogeyId, 0.0, bogey.reversed(), Mat4.IDENTITY, false, 0.0, 28.0, null, false);
        for (ModelPartRef part : parts) {
            outParts.add(new ModelPartRef(
                    part.geometryId(),
                    part.materialId(),
                    bogeyBasePose.compose(part.localPose()),
                    part.params()));
        }

        BlockStateData synthetic = BogeySupportResolver.effectiveAttachedBogeyState(bogey, xAxis, null);
        String baseGeom = CarriageRenderEmitter.blockStateGeometryId(synthetic);
        RenderPose bolsterPose;
        if (tp.mirrorAlongAxis()) {
            bolsterPose = xAxis
                    ? RenderPose.mirrored(new Vec(pos.x() + 1.0 + bo.x(), pos.y() + bo.y(), pos.z() + bo.z()),
                            Quat.IDENTITY, true, false, false)
                    : RenderPose.mirrored(new Vec(pos.x() + bo.x(), pos.y() + bo.y(), pos.z() + 1.0 + bo.z()),
                            Quat.IDENTITY, false, false, true);
        } else {
            bolsterPose = RenderPose.translated(pos.x() + bo.x(), pos.y() + bo.y(), pos.z() + bo.z());
        }
        outParts.add(ModelPartRef.of(
                baseGeom + CarriageDynamicVisualEmitter.BOGEY_BOLSTER_SUFFIX, "cutout", bolsterPose));
    }

    private void emitStageSticker(
            String prefix,
            StickerEntry entry,
            double surfOut,
            long rev,
            boolean applyLiveOverrides,
            List<ModelPartRef> outParts,
            List<ProceduralMeshSpec> outMeshes) {
        float[] off = applyLiveOverrides
                ? effectiveStickerOffset(entry)
                : (entry.mode() == StickerMode.WINDOW
                        ? new float[]{entry.window().offsetU(), entry.window().offsetV()}
                        : new float[]{entry.decal().offsetU(), entry.decal().offsetV()});

        String meshId = "itrains_" + prefix + "_stk_" + entry.id() + "_" + rev;

        if (entry.mode() == StickerMode.WINDOW) {
            StickerEntry effective = entry.withWindow(entry.window().withOffset(off[0], off[1]));
            ProceduralMeshSpec windowMesh = CustomSceneEmitter.buildWindowPreviewMesh(meshId, rev, effective, surfOut);
            if (!windowMesh.isEmpty()) {
                outMeshes.add(windowMesh);
                outParts.add(ModelPartRef.of(meshId, "translucent"));
            }
            return;
        }

        // DECAL mode: emit textured decal mesh via CustomSceneEmitter when texture is loaded,
        // or authentic translucent cyan placeholder quad (0xAA4FA9F5) while awaiting async download.
        DecalParams d = entry.decal().withOffset(off[0], off[1]);
        StickerEntry effective = entry.withDecal(d);
        if (d.hasImage() && textureResolver.test(d.imageHash())) {
            ProceduralMeshSpec decalMesh = CustomSceneEmitter.buildWorldDecalsMesh(
                    meshId, rev, List.of(effective), textureResolver);
            if (!decalMesh.isEmpty()) {
                outMeshes.add(decalMesh);
                Vec n = StickerPlaneMath.outward(entry.facing());
                double extraOut = surfOut - 0.004;
                outParts.add(ModelPartRef.of(meshId, "translucent",
                        RenderPose.translated(n.x() * extraOut, n.y() * extraOut, n.z() * extraOut)));
                return;
            }
        }
        ProceduralMeshSpec fallbackDecal = buildFallbackDecalQuad(meshId, rev, effective, surfOut);
        if (!fallbackDecal.isEmpty()) {
            outMeshes.add(fallbackDecal);
            outParts.add(ModelPartRef.of(meshId, "translucent"));
        }
    }

    private static ProceduralMeshSpec buildFallbackDecalQuad(
            String geometryId, long rev, StickerEntry entry, double surfOut) {
        DecalParams d = entry.decal();
        Face facing = entry.facing();
        Vec n = StickerPlaneMath.outward(facing);
        double hw = d.width() * 0.5;
        double hh = d.height() * 0.5;
        double rad = Math.toRadians(d.rotationDegrees());
        double cs = Math.cos(rad);
        double sn = Math.sin(rad);
        double[][] local = {{-hw, hh}, {-hw, -hh}, {hw, -hh}, {hw, hh}};
        Vec[] pts = new Vec[4];
        for (int i = 0; i < 4; i++) {
            double ru = local[i][0] * cs - local[i][1] * sn + d.offsetU();
            double rv = local[i][0] * sn + local[i][1] * cs + d.offsetV();
            pts[i] = StickerPlaneMath.unproject(entry.anchorCell(), facing, ru, rv, surfOut);
        }
        int tint = 0xAA4FA9F5;
        List<ProceduralMeshSpec.Tri> tris = List.of(
                new ProceduralMeshSpec.Tri(0,
                        pts[0].x(), pts[0].y(), pts[0].z(), n.x(), n.y(), n.z(), 0.0, 0.0,
                        pts[1].x(), pts[1].y(), pts[1].z(), n.x(), n.y(), n.z(), 0.0, 1.0,
                        pts[2].x(), pts[2].y(), pts[2].z(), n.x(), n.y(), n.z(), 1.0, 1.0,
                        "solid", tint, true),
                new ProceduralMeshSpec.Tri(1,
                        pts[0].x(), pts[0].y(), pts[0].z(), n.x(), n.y(), n.z(), 0.0, 0.0,
                        pts[2].x(), pts[2].y(), pts[2].z(), n.x(), n.y(), n.z(), 1.0, 1.0,
                        pts[3].x(), pts[3].y(), pts[3].z(), n.x(), n.y(), n.z(), 1.0, 0.0,
                        "solid", tint, true));
        return new ProceduralMeshSpec(geometryId, rev, tris);
    }

    private void emitCellSignageSurfaces(
            String prefix,
            StageCell cell,
            long ownerGroupId,
            long rev,
            RenderPose layerPose,
            List<VectorTextSurface> outSurfaces) {
        Cell pos = cell.localCell();
        CellPayload payload = cell.payload();
        Face facing = parseFacing(cell.properties().get("facing"), Face.NORTH);
        String idBase = "itrains_" + prefix + "_" + pos.x() + "_" + pos.y() + "_" + pos.z();

        if (payload instanceof SignageCellData.CarriageTypeSign ct) {
            boolean reversed = "true".equals(cell.properties().get("open"));
            addTransformedSurface(outSurfaces, layerPose,
                    SignageSurfaceEmitter.buildCarriageTypeSignSurface(
                            idBase + "_ct", ownerGroupId, rev, pos, facing, reversed, ct));
        } else if (payload instanceof SignageCellData.LacqueredBoard lb) {
            addTransformedSurface(outSurfaces, layerPose,
                    SignageSurfaceEmitter.buildLacqueredBoardSurface(
                            idBase + "_lb", ownerGroupId, rev, pos, facing, lb));
        } else if (payload instanceof SignageCellData.CarriageNoSign cn) {
            // Authoritative BE leftSide boolean (NEVER blockstate "open"!)
            addTransformedSurface(outSurfaces, layerPose,
                    SignageSurfaceEmitter.buildCarriageNoSignSurface(
                            idBase + "_cn", ownerGroupId, rev, pos, facing, cn));
        } else if (payload instanceof SignageCellData.TrainSpeedSign ts) {
            String slabRaw = cell.properties().getOrDefault("slab_type", cell.properties().get("type"));
            SignagePanelEnums.SlabTypes slabType = SignagePanelEnums.SlabTypes.fromName(slabRaw, SignagePanelEnums.SlabTypes.S25B);
            addTransformedSurface(outSurfaces, layerPose,
                    SignageSurfaceEmitter.buildTrainSpeedSignSurface(
                            idBase + "_ts", ownerGroupId, rev, pos, facing, slabType.usesUpperSpeedSignHeight(), ts));
        } else if (payload instanceof SignageCellData.VehicleMarkingPanel vmp) {
            VehicleMarkingGeometry geo = cell.markingGeo();
            Face geoFacing = geo != null ? geo.facing() : facing;
            AABB bounds = geo != null ? geo.bounds() : VehicleMarkingGeometry.DEFAULT_BOUNDS;
            int slots = geo != null ? geo.slots() : 1;
            RenderPose panelRootPose = SignageSurfaceEmitter.blockFacingPose(pos, geoFacing);
            if (vmp.hasMarkings()) {
                PanelMarkingProfile profile = geo != null && geo.profile() != null
                        ? geo.profile()
                        : PanelMarkingProfile.inferFromModelName(cell.blockId().path());
                boolean useCustomFlatGeo = geo != null && geo.profile() == null
                        && !(profile.isCurved()
                                && Math.abs(geo.depth() - profile.markingDepth()) < 1e-4
                                && Math.abs(geo.harmonyOffsetY() - profile.harmonyOffsetY()) < 1e-4);
                if (useCustomFlatGeo) {
                    SignageSurfaceEmitter.PanelLabelData[] labels = {
                            toPanelLabelData(vmp.label0()),
                            toPanelLabelData(vmp.label1())
                    };
                    int[] harmony = {vmp.harmony0(), vmp.harmony1()};
                    PanelMarkingStyle style =
                            vmp.markingStyle() == SignageCellData.MarkingStyle.SERIES_25
                                    ? PanelMarkingStyle.SERIES_25
                                    : PanelMarkingStyle.EMU_3;
                    addTransformedSurface(outSurfaces, layerPose,
                            SignageSurfaceEmitter.buildVehicleMarkingSurface(
                                    idBase + "_vm", ownerGroupId, rev, panelRootPose,
                                    bounds, slots, geo.depth(), geo.harmonyOffsetY(),
                                    labels, harmony, vmp.hasAnyMarkingText(), vmp.markingSlot(),
                                    style, vmp.markingColor(), vmp.descriptionLeft(),
                                    vmp.fields().toArray(new String[0]),
                                    vmp.series25Fields().toArray(new String[0])));
                } else {
                    addTransformedSurface(outSurfaces, layerPose,
                            SignageSurfaceEmitter.buildVehicleMarkingSurface(
                                    idBase + "_vm", ownerGroupId, rev, panelRootPose,
                                    bounds, slots, profile, vmp));
                }
            }
            if (!vmp.carriageNumber().isBlank()) {
                PanelDisplayLayout mount = resolveDisplayMount(cell.properties());
                if (mount.hasNumber()) {
                    emitElectronicNumberSurface(
                            idBase + "_en", ownerGroupId, rev, pos, geoFacing, bounds,
                            geo != null ? geo.depth() : (1.0 / 16.0),
                            mount, cell.properties(), vmp.carriageNumber(), layerPose, outSurfaces);
                }
            }
        } else if (payload instanceof SignageCellData.PassengerPanel pp) {
            if (!pp.carriageNumber().isBlank()) {
                PanelDisplayLayout mount = resolveDisplayMount(cell.properties());
                VehicleMarkingGeometry geo = cell.markingGeo();
                AABB bounds = geo != null ? geo.bounds() : VehicleMarkingGeometry.DEFAULT_BOUNDS;
                double depth = geo != null ? geo.depth() : (1.0 / 16.0);
                emitElectronicNumberSurface(
                        idBase + "_en", ownerGroupId, rev, pos, facing, bounds, depth,
                        mount == PanelDisplayLayout.NONE ? PanelDisplayLayout.NUMBER_LEFT : mount,
                        cell.properties(), pp.carriageNumber(), layerPose, outSurfaces);
            }
        } else if (payload instanceof HeadCellData.Crh2Head crh2) {
            if (!crh2.number().isBlank()) {
                for (VectorTextSurface s : HeadPlateSurfaceEmitter.buildCrh2aHeadNumberSurfaces(
                        idBase + "_crh2", ownerGroupId, rev, pos, facing, crh2.number())) {
                    addTransformedSurface(outSurfaces, layerPose, s);
                }
            }
        } else if (payload instanceof HeadCellData.Ss7dHead ss7d) {
            for (VectorTextSurface s : HeadPlateSurfaceEmitter.buildSs7dNumberPlateSurfaces(
                    idBase + "_ss7d", ownerGroupId, rev, pos, facing,
                    ss7d.digits(), ss7d.depotLabel(), ss7d.endLabel(),
                    ss7d.depotVisible(), ss7d.hasSidePlates())) {
                addTransformedSurface(outSurfaces, layerPose, s);
            }
        } else if (payload instanceof CouplerCellData coupler && coupler.endFace25g().isPresent()) {
            CouplerCellData.EndFace25gMarkingsData m = coupler.endFace25g().get();
            SignDataModels.EndFace25gMarkings converted = new SignDataModels.EndFace25gMarkings(
                    m.depot(), m.capacity(), m.tareWeight(), m.loadWeight(),
                    m.totalLength(), m.conversionLength(), m.endNumber(),
                    m.repairDates(), m.repairUnits(), m.emblemColor());
            for (VectorTextSurface s : HeadPlateSurfaceEmitter.buildCarriage25gEndFaceSurfaces(
                    idBase + "_ef25g", ownerGroupId, rev, pos, facing, converted)) {
                addTransformedSurface(outSurfaces, layerPose, s);
            }
        } else if (ITrainsPresets.ENDFACE_25G_ID.equals(cell.blockId())) {
            for (VectorTextSurface s : HeadPlateSurfaceEmitter.buildCarriage25gEndFaceSurfaces(
                    idBase + "_ef25g", ownerGroupId, rev, pos, facing, SignDataModels.EndFace25gMarkings.DEFAULT)) {
                addTransformedSurface(outSurfaces, layerPose, s);
            }
        }
    }

    private static void emitElectronicNumberSurface(
            String surfaceId,
            long ownerGroupId,
            long rev,
            Cell pos,
            Face facing,
            AABB bounds,
            double depth,
            PanelDisplayLayout mount,
            Map<String, String> properties,
            String carriageNumber,
            RenderPose layerPose,
            List<VectorTextSurface> outSurfaces) {
        SignagePanelEnums.PanelDisplayColumnKind col =
                SignagePanelEnums.PanelDisplayColumnKind.fromName(properties.get("display_column"));
        double handed = mount.numberLeft() ? 1.0 : -1.0;
        double localX = 0.5 + col.offset() - handed * PanelDisplayGeometry.NUMBER_OFFSET_X;
        double localY = bounds.maxY() - PanelDisplayGeometry.DISPLAY_TOP_INSET;
        double localZ = depth + PanelDisplayGeometry.SURFACE_THICKNESS + 0.002;
        RenderPose surfPose = SignageSurfaceEmitter.blockFacingPose(pos, facing)
                .compose(RenderPose.translated(localX, localY, localZ));
        SignDataModels.PassengerDisplayInfo info =
                new SignDataModels.PassengerDisplayInfo("", "", "", "", carriageNumber);
        addTransformedSurface(outSurfaces, layerPose,
                SignageSurfaceEmitter.buildPassengerDisplaySurface(
                        surfaceId, ownerGroupId, rev, surfPose, info, true, 0.0));
    }

    private static void addTransformedSurface(
            List<VectorTextSurface> out, RenderPose layerPose, VectorTextSurface surface) {
        if (surface == null) return;
        // Surface already binds to ownerGroupId (GROUP_CUR_INTERIOR / GROUP_CUR_SHELL / exiting group);
        // Viewport3D composes parent group pose + opacity style once. Never double-compose layerPose here.
        out.add(surface);
    }

    // ---- Channel E Gizmo Emission ----

    private List<GizmoOverlaySubmission> buildGizmos(boolean switching) {
        if (currentScene == null || switching) {
            return List.of();
        }
        List<GizmoPrimitive> prims = new ArrayList<>();

        if (activeDrag != null) {
            DragTarget target = activeDrag.target;
            Vec center;
            if (target.isSticker()) {
                List<Vec> loop = buildStickerOutlineLoopCentered(
                        target.sticker(), activeDrag.curU, activeDrag.curV, activeDrag.surfaceOut);
                appendLineLoop(prims, loop, COLOR_DRAG_ACTIVE);
                Vec sceneCenter = StickerPlaneMath.unproject(
                        target.sticker().anchorCell(), target.sticker().facing(),
                        activeDrag.curU, activeDrag.curV, activeDrag.surfaceOut + 0.008);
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
                        float[] off = effectiveStickerOffset(target.sticker());
                        List<Vec> loop = buildStickerOutlineLoopCentered(
                                target.sticker(), off[0], off[1], dragTargetSurfaceOut.get(idx));
                        appendLineLoop(prims, loop, COLOR_DRAG_OUTLINE);
                    } else {
                        float[] off = effectiveFreePlaceOffset(target.cell(), target.freePlace());
                        AABB box = freePlaceCenteredBox(target.cell(), target.freePlace(), off[0], off[1], off[2]);
                        prims.add(GizmoPrimitive.wireframeBox(box.min(), box.max(), COLOR_DRAG_OUTLINE, GIZMO_LINE_WIDTH, false));
                    }
                }
            } else if (hoveredPick.hoveredCell() != null) {
                boolean includeShell = shellVisibility > 0.5f;
                appendRootOutlineBoxes(prims, hoveredPick.hoveredCell(), includeShell, COLOR_EDIT_OUTLINE);
            }
        }

        if (prims.isEmpty()) {
            return List.of();
        }
        return List.of(new GizmoOverlaySubmission(GIZMO_CHANNEL_ID, GROUP_CUR_INTERIOR, RenderPose.IDENTITY, prims));
    }

    private void appendRootOutlineBoxes(
            List<GizmoPrimitive> prims, StageCell hitCell, boolean includeShell, int argb) {
        Cell root = hitCell.rootCell();
        List<StageCell> siblings = currentMetrics.cellsByRoot().get(root);
        if (siblings == null || siblings.size() <= 1) {
            appendCellShapeBoxes(prims, hitCell, argb);
            return;
        }
        int count = 0;
        for (StageCell sibling : siblings) {
            if (sibling.shell() && !includeShell) continue;
            appendCellShapeBoxes(prims, sibling, argb);
            if (++count >= MAX_ROOT_OUTLINE_SIBLINGS) break;
        }
        if (count == 0) {
            appendCellShapeBoxes(prims, hitCell, argb);
        }
    }

    private void appendCellShapeBoxes(List<GizmoPrimitive> prims, StageCell cell, int argb) {
        List<AABB> boxes = cell.localShapeBoxes().isEmpty() ? List.of(FALLBACK_PICK_BOX) : cell.localShapeBoxes();
        for (AABB local : boxes) {
            AABB worldBox = shiftBoxToCentered(local, cell.localCell());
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

    private List<Vec> buildStickerOutlineLoopCentered(StickerEntry entry, float offU, float offV, double surfOut) {
        Face facing = entry.facing();
        Vec uAxis = toCenteredDir(StickerPlaneMath.axisU(facing));
        Vec vAxis = toCenteredDir(StickerPlaneMath.axisV(facing));
        double hw;
        double hh;
        double rotDeg;
        if (entry.mode() == StickerMode.WINDOW) {
            hw = entry.window().width() * 0.5;
            hh = entry.window().height() * 0.5;
            rotDeg = 0.0;
        } else {
            hw = entry.decal().width() * 0.5;
            hh = entry.decal().height() * 0.5;
            rotDeg = entry.decal().rotationDegrees();
        }
        double rad = Math.toRadians(rotDeg);
        double cos = Math.cos(rad);
        double sin = Math.sin(rad);
        Vec center = toCentered(StickerPlaneMath.unproject(
                entry.anchorCell(), facing, offU, offV, surfOut + 0.004));
        double[][] corners = {{-hw, -hh}, {hw, -hh}, {hw, hh}, {-hw, hh}};
        List<Vec> loop = new ArrayList<>(4);
        for (double[] c : corners) {
            double rx = c[0] * cos - c[1] * sin;
            double ry = c[0] * sin + c[1] * cos;
            loop.add(center.add(uAxis.scale(rx)).add(vAxis.scale(ry)));
        }
        return loop;
    }

    // ---- Internal Exact Ray Picking ----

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
        boolean includeShell = shellVisibility > 0.5f;

        // Pass 1: Non-FreePlace cells using exact localShapeBoxes (with occlusion by non-editable solids)
        StageCell nearestCell = null;
        double nearestDist = Double.POSITIVE_INFINITY;
        for (StageCell cell : currentScene.cells()) {
            if (cell.shell() && !includeShell) continue;
            if (cell.isFreePlace()) continue;
            List<AABB> boxes = cell.localShapeBoxes();
            if (boxes.isEmpty()) {
                if (!cell.editable()) continue;
                boxes = List.of(FALLBACK_PICK_BOX);
            }
            for (AABB local : boxes) {
                AABB worldBox = shiftBoxToCentered(local, cell.localCell());
                double t = intersectRayAabb(rayOrigin, rayUnit, worldBox);
                if (t >= 0.0 && t < nearestDist) {
                    nearestDist = t;
                    nearestCell = cell;
                }
            }
        }

        // Pass 2: FreePlace drag targets
        int nearestFpIdx = -1;
        double fpDist = nearestDist;
        for (int i = 0; i < dragTargets.size(); i++) {
            DragTarget target = dragTargets.get(i);
            if (target.isSticker()) continue;
            if (dragTargetShell.get(i) && !includeShell) continue;
            float[] off = effectiveFreePlaceOffset(target.cell(), target.freePlace());
            AABB box = freePlaceCenteredBox(target.cell(), target.freePlace(), off[0], off[1], off[2]);
            double t = intersectRayAabb(rayOrigin, rayUnit, box);
            if (t >= 0.0 && t < fpDist) {
                fpDist = t;
                nearestFpIdx = i;
            }
        }

        // Pass 3: Sticker drag targets (BOTH WINDOW and DECAL) with +0.08m coplanar priority
        int nearestStickerIdx = -1;
        double stickerDist = Double.isFinite(fpDist) ? (fpDist + STICKER_PRIORITY_EPS) : Double.POSITIVE_INFINITY;
        for (int i = 0; i < dragTargets.size(); i++) {
            DragTarget target = dragTargets.get(i);
            if (!target.isSticker()) continue;
            if (dragTargetShell.get(i) && !includeShell) continue;
            StickerEntry entry = target.sticker();
            Vec n = target.planeNormal();
            double denom = rayUnit.dot(n);
            if (Math.abs(denom) < 1e-6) continue;
            double t = target.planeOrigin().subtract(rayOrigin).dot(n) / denom;
            if (!Double.isFinite(t) || t < 0.0 || t >= stickerDist) continue;
            Vec hit = rayOrigin.add(rayUnit.scale(t));
            Vec rel = hit.subtract(target.planeOrigin());
            float[] off = effectiveStickerOffset(entry);
            double du = rel.dot(target.axisU()) - off[0];
            double dv = rel.dot(target.axisV()) - off[1];
            double hw;
            double hh;
            double rotDeg;
            if (entry.mode() == StickerMode.WINDOW) {
                hw = entry.window().width() * 0.5;
                hh = entry.window().height() * 0.5;
                rotDeg = 0.0;
            } else {
                hw = entry.decal().width() * 0.5;
                hh = entry.decal().height() * 0.5;
                rotDeg = entry.decal().rotationDegrees();
            }
            double rad = Math.toRadians(rotDeg);
            double cos = Math.cos(rad);
            double sin = Math.sin(rad);
            double lu = du * cos + dv * sin;
            double lv = -du * sin + dv * cos;
            if (Math.abs(lu) <= hw + STICKER_HIT_MARGIN && Math.abs(lv) <= hh + STICKER_HIT_MARGIN) {
                stickerDist = t;
                nearestStickerIdx = i;
            }
        }

        if (nearestStickerIdx >= 0) {
            return new PickResult(nearestStickerIdx, null);
        }
        if (nearestFpIdx >= 0) {
            return new PickResult(nearestFpIdx, null);
        }
        if (nearestCell != null && hasCategoryInMask(nearestCell, categoryMask)) {
            return new PickResult(-1, nearestCell);
        }
        return PickResult.NONE;
    }

    // ---- Drag Target Construction ----

    private void rebuildDragTargets() {
        if (currentScene == null) {
            this.dragTargets = List.of();
            this.dragTargetShell = List.of();
            this.dragTargetSurfaceOut = List.of();
            return;
        }
        List<DragTarget> targets = new ArrayList<>();
        List<Boolean> shells = new ArrayList<>();
        List<Double> surfOuts = new ArrayList<>();

        // 1. All Stickers — BOTH WINDOW and DECAL
        for (StageSticker st : currentScene.stickers()) {
            StickerEntry entry = st.entry();
            Face facing = entry.facing();
            Vec localNormal = StickerPlaneMath.outward(facing);
            Vec normal = toCenteredDir(localNormal);
            Vec axisU = toCenteredDir(StickerPlaneMath.axisU(facing));
            Vec axisV = toCenteredDir(StickerPlaneMath.axisV(facing));
            double surfOut = currentMetrics.stickerSurfaceOutById().getOrDefault(entry.id(), STICKER_DEFAULT_OUTWARD);
            Vec planeOrigin = toCentered(StickerPlaneMath.faceCenter(entry.anchorCell(), facing).add(localNormal.scale(surfOut)));
            float[] off = effectiveStickerOffset(entry);
            Vec currentCenter = toCentered(StickerPlaneMath.unproject(entry.anchorCell(), facing, off[0], off[1], surfOut));
            String labelKey = entry.mode() == StickerMode.WINDOW ? HINT_STICKER_WINDOW : HINT_STICKER_DECAL;

            targets.add(new DragTarget(
                    true, entry.id(), entry.anchorCell(), labelKey,
                    planeOrigin, normal, axisU, axisV, currentCenter,
                    entry, null, ""));
            shells.add(currentMetrics.stickerShellById().getOrDefault(entry.id(), Boolean.FALSE));
            surfOuts.add(surfOut);
        }

        // 2. All FreePlace cells
        for (StageCell cell : currentScene.cells()) {
            if (!(cell.payload() instanceof FreePlaceCellData fpData)) continue;
            FreePlaceConfig cfg = FreePlaceConfig.fromCellData(fpData);
            Face planeNormalDir = inferFreePlacePlaneNormal(cell.localCell(), cfg, currentMetrics.cellsByPos());
            Vec normal = toCenteredDir(StickerPlaneMath.outward(planeNormalDir));
            Vec axisU = toCenteredDir(StickerPlaneMath.axisU(planeNormalDir));
            Vec axisV = toCenteredDir(StickerPlaneMath.axisV(planeNormalDir));
            float[] off = effectiveFreePlaceOffset(cell.localCell(), cfg);
            Vec center = toCentered(new Vec(
                    cell.localCell().x() + 0.5 + off[0],
                    cell.localCell().y() + 0.5 + off[1],
                    cell.localCell().z() + 0.5 + off[2]));
            String geomId = resolveFreePlaceGeometryId(cell, cfg);

            targets.add(new DragTarget(
                    false, null, cell.localCell(), cell.displayName(),
                    center, normal, axisU, axisV, center,
                    null, cfg, geomId));
            shells.add(cell.shell());
            surfOuts.add(0.0);
        }

        this.dragTargets = targets.isEmpty() ? List.of() : List.copyOf(targets);
        this.dragTargetShell = shells.isEmpty() ? List.of() : List.copyOf(shells);
        this.dragTargetSurfaceOut = surfOuts.isEmpty() ? List.of() : List.copyOf(surfOuts);
    }

    // ---- Scene Metrics & Coordinate Helpers ----

    private static SceneMetrics analyzeScene(StageScene scene) {
        if (scene == null || scene.isEmpty()) {
            return SceneMetrics.EMPTY;
        }
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        boolean hasShell = false;
        boolean hasBogeys = false;
        double minBogeyRailTopY = Double.POSITIVE_INFINITY;
        int bogeyCount = 0;
        double bogeySumX = 0.0;
        double bogeySumZ = 0.0;
        final double railContactFromBogeyOrigin =
                BogeyRenderEmitter.WORLD_BOGEY_MODEL_Y + BogeyTuning.RAIL_HEIGHT_INCREASE + BogeyTuning.RAIL_SURFACE_HEIGHT;

        Map<Cell, StageCell> cellsByPos = new HashMap<>(scene.cells().size() * 2);
        Map<Cell, List<StageCell>> cellsByRoot = new HashMap<>();

        for (StageCell cell : scene.cells()) {
            Cell p = cell.localCell();
            if (p.x() < minX) minX = p.x();
            if (p.x() > maxX) maxX = p.x();
            if (p.y() < minY) minY = p.y();
            if (p.y() > maxY) maxY = p.y();
            if (p.z() < minZ) minZ = p.z();
            if (p.z() > maxZ) maxZ = p.z();
            if (cell.shell()) hasShell = true;
            cellsByPos.put(p, cell);
            cellsByRoot.computeIfAbsent(cell.rootCell(), k -> new ArrayList<>()).add(cell);

            if (cell.isBogey()) {
                hasBogeys = true;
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
                double railY = mountY + 0.5 + railContactFromBogeyOrigin - floorOffset;
                if (railY < minBogeyRailTopY) minBogeyRailTopY = railY;
                bogeySumX += mountX + 0.5;
                bogeySumZ += mountZ + 0.5;
                bogeyCount++;
            }
        }
        for (BogeyAttachmentPayload bp : scene.attachedBogeys()) {
            if (bp == null) continue;
            Cell p = bp.anchorCell();
            hasBogeys = true;
            double railY = p.y() + 0.5 + railContactFromBogeyOrigin - bp.bogey().floorHeightOffset();
            if (railY < minBogeyRailTopY) minBogeyRailTopY = railY;
            bogeySumX += p.x() + 0.5;
            bogeySumZ += p.z() + 0.5;
            bogeyCount++;
        }

        if (minX == Integer.MAX_VALUE) {
            // Sticker-only scene fallback
            for (StageSticker st : scene.stickers()) {
                Cell p = st.entry().anchorCell();
                if (p.x() < minX) minX = p.x();
                if (p.x() > maxX) maxX = p.x();
                if (p.y() < minY) minY = p.y();
                if (p.y() > maxY) maxY = p.y();
                if (p.z() < minZ) minZ = p.z();
                if (p.z() > maxZ) maxZ = p.z();
            }
            if (minX == Integer.MAX_VALUE) {
                return SceneMetrics.EMPTY;
            }
        }

        int spanX = Math.max(1, maxX - minX + 1);
        int spanY = Math.max(1, maxY - minY + 1);
        int spanZ = Math.max(1, maxZ - minZ + 1);

        Map<UUID, Boolean> stickerShell = new HashMap<>(scene.stickers().size() * 2);
        Map<UUID, Double> stickerSurfOut = new HashMap<>(scene.stickers().size() * 2);
        for (StageSticker st : scene.stickers()) {
            StickerEntry e = st.entry();
            boolean sShell = inferStickerShell(e, cellsByPos);
            if (sShell) hasShell = true;
            stickerShell.put(e.id(), sShell);
            stickerSurfOut.put(e.id(), computeStickerSurfaceOutward(e, cellsByPos));
        }

        double railCenterX = bogeyCount > 0 ? (bogeySumX / bogeyCount) : ((minX + maxX + 1) * 0.5);
        double railCenterZ = bogeyCount > 0 ? (bogeySumZ / bogeyCount) : ((minZ + maxZ + 1) * 0.5);

        return new SceneMetrics(
                minX, maxX, minY, maxY, minZ, maxZ,
                spanX, spanY, spanZ,
                hasShell, hasBogeys, hasBogeys ? minBogeyRailTopY : (minY - RAIL_DEPTH_BELOW_BOGEY_CELL),
                railCenterX, railCenterZ,
                Collections.unmodifiableMap(cellsByPos),
                Collections.unmodifiableMap(cellsByRoot),
                Collections.unmodifiableMap(stickerShell),
                Collections.unmodifiableMap(stickerSurfOut));
    }

    private static double[] computeUnifiedCenter(List<StageCell> cells) {
        if (cells == null || cells.isEmpty()) {
            return new double[]{0.0, 0.0, 0.0};
        }
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (StageCell c : cells) {
            if (c == null) continue;
            Cell p = c.localCell();
            if (p.x() < minX) minX = p.x();
            if (p.x() > maxX) maxX = p.x();
            if (p.y() < minY) minY = p.y();
            if (p.y() > maxY) maxY = p.y();
            if (p.z() < minZ) minZ = p.z();
            if (p.z() > maxZ) maxZ = p.z();
        }
        if (minX == Integer.MAX_VALUE) {
            return new double[]{0.0, 0.0, 0.0};
        }
        return new double[]{
                (minX + maxX + 1) * 0.5,
                (minY + maxY + 1) * 0.5,
                (minZ + maxZ + 1) * 0.5
        };
    }

    private static boolean inferAlongX(List<StageCell> cells, ITrainsSnapshot.CarriageSnapshot snapshot) {
        int bogeyX = 0;
        int bogeyZ = 0;
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (StageCell c : cells) {
            if (c == null) continue;
            Cell p = c.localCell();
            if (p.x() < minX) minX = p.x();
            if (p.x() > maxX) maxX = p.x();
            if (p.z() < minZ) minZ = p.z();
            if (p.z() > maxZ) maxZ = p.z();
            if (c.isBogey()) {
                String axis = c.properties().get("axis");
                if ("x".equals(axis)) {
                    bogeyX++;
                } else if ("z".equals(axis)) {
                    bogeyZ++;
                }
            }
        }
        if (bogeyX != bogeyZ) {
            return bogeyX > bogeyZ;
        }
        if (minX != Integer.MAX_VALUE) {
            int spanX = maxX - minX + 1;
            int spanZ = maxZ - minZ + 1;
            if (spanX != spanZ) {
                return spanX > spanZ;
            }
        }
        return snapshot != null && snapshot.alongX();
    }

    private static boolean inferStickerShell(StickerEntry entry, Map<Cell, StageCell> cellsByPos) {
        StageCell anchor = cellsByPos.get(entry.anchorCell());
        if (anchor != null) {
            return anchor.shell();
        }
        for (Cell aff : entry.affectedCells()) {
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
                : liveCfg.transformedBounds(liveCfg.model().bounds());
        return shiftBoxToCentered(localBox, cell);
    }

    private float[] effectiveStickerOffset(StickerEntry entry) {
        float[] ov = stickerOverrides.get(entry.id());
        if (ov != null) return new float[]{ov[0], ov[1]};
        if (entry.mode() == StickerMode.WINDOW) {
            return new float[]{entry.window().offsetU(), entry.window().offsetV()};
        }
        return new float[]{entry.decal().offsetU(), entry.decal().offsetV()};
    }

    private float[] effectiveFreePlaceOffset(Cell cell, FreePlaceConfig cfg) {
        float[] ov = freePlaceOverrides.get(cell);
        if (ov != null) return new float[]{ov[0], ov[1], ov[2]};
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
        if (!Double.isFinite(t)) {
            return null;
        }
        Vec hit = rayOrigin.add(rayDir.scale(t));
        Vec rel = hit.subtract(planeOrigin);
        double u = rel.dot(axisU);
        double v = rel.dot(axisV);
        return (Double.isFinite(u) && Double.isFinite(v)) ? new StickerPlaneMath.UV(u, v) : null;
    }

    /** Exact IEEE-safe slab ray-AABB intersection; returns entry distance {@code t >= 0} or {@code -1} on miss. */
    private static double intersectRayAabb(Vec origin, Vec dir, AABB box) {
        double tMin = 0.0;
        double tMax = Double.POSITIVE_INFINITY;

        double[] o = {origin.x(), origin.y(), origin.z()};
        double[] d = {dir.x(), dir.y(), dir.z()};
        double[] bMin = {box.minX(), box.minY(), box.minZ()};
        double[] bMax = {box.maxX(), box.maxY(), box.maxZ()};

        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(d[axis]) < 1e-12) {
                if (o[axis] < bMin[axis] || o[axis] > bMax[axis]) {
                    return -1.0;
                }
            } else {
                double inv = 1.0 / d[axis];
                double t1 = (bMin[axis] - o[axis]) * inv;
                double t2 = (bMax[axis] - o[axis]) * inv;
                if (t1 > t2) {
                    double tmp = t1;
                    t1 = t2;
                    t2 = tmp;
                }
                if (t1 > tMin) tMin = t1;
                if (t2 < tMax) tMax = t2;
                if (tMin > tMax) {
                    return -1.0;
                }
            }
        }
        return tMax >= 0.0 ? Math.max(0.0, tMin) : -1.0;
    }

    private static int appendColoredBox(
            List<ProceduralMeshSpec.Tri> out, int faceId,
            double x0, double y0, double z0,
            double x1, double y1, double z1,
            int topArgb, int sideArgb) {
        appendQuad(out, faceId++, x0, y1, z0, x0, y1, z1, x1, y1, z1, x1, y1, z0, 0, 1, 0, topArgb);
        appendQuad(out, faceId++, x0, y0, z1, x0, y0, z0, x1, y0, z0, x1, y0, z1, 0, -1, 0, sideArgb);
        appendQuad(out, faceId++, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1, 0, 0, sideArgb);
        appendQuad(out, faceId++, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1, 0, 0, sideArgb);
        appendQuad(out, faceId++, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0, 0, 1, sideArgb);
        appendQuad(out, faceId++, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, 0, 0, -1, sideArgb);
        return faceId;
    }

    private static void appendQuad(
            List<ProceduralMeshSpec.Tri> out, int faceId,
            double ax, double ay, double az,
            double bx, double by, double bz,
            double cx, double cy, double cz,
            double dx, double dy, double dz,
            double nx, double ny, double nz,
            int argb) {
        out.add(new ProceduralMeshSpec.Tri(faceId,
                ax, ay, az, nx, ny, nz, 0.0, 0.0,
                bx, by, bz, nx, ny, nz, 1.0, 0.0,
                cx, cy, cz, nx, ny, nz, 1.0, 1.0,
                "solid", argb, false));
        out.add(new ProceduralMeshSpec.Tri(faceId,
                ax, ay, az, nx, ny, nz, 0.0, 0.0,
                cx, cy, cz, nx, ny, nz, 1.0, 1.0,
                dx, dy, dz, nx, ny, nz, 0.0, 1.0,
                "solid", argb, false));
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

    private static String resolveFreePlaceGeometryId(StageCell cell, FreePlaceConfig cfg) {
        FreePlaceModel model = cfg.model();
        if (model != null) {
            return "block:" + model.blockId();
        }
        String raw = cell.geometryId();
        if (!raw.isEmpty() && !isFreePlaceHostGeometry(raw)) {
            return raw;
        }
        return "block:hexie:free_place";
    }

    private static boolean isFreePlaceHostGeometry(String geomId) {
        String lower = geomId.toLowerCase(Locale.ROOT);
        return lower.equals("block:hexie:free_place")
                || lower.startsWith("block:hexie:free_place_")
                || lower.startsWith("blockstate:hexie:free_place[")
                || lower.startsWith("blockstate:hexie:free_place_")
                || lower.equals("hexie:free_place")
                || lower.startsWith("hexie:free_place_");
    }

    private static boolean isFreePlaceBlockPath(String path) {
        if (path == null) return false;
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.equals("free_place") || lower.startsWith("free_place_");
    }

    private static boolean isAppearanceBlockPath(String path) {
        if (path == null) return false;
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.equals("panel25z_original_mid")
                || lower.equals("window25z_level")
                || lower.equals("ss7d_side_carport");
    }

    private static boolean isStandaloneBogeyPath(String path) {
        if (path == null) return false;
        String lower = path.toLowerCase(Locale.ROOT);
        return lower.endsWith("_bogey") || lower.contains("bogey");
    }

    private static boolean isForbiddenTrackBlockId(String geometryId) {
        String lower = geometryId.toLowerCase(Locale.ROOT);
        return lower.contains("create_ballastless_track")
                || lower.contains("create_standard_track")
                || lower.equals("minecraft:rail")
                || lower.startsWith("block:minecraft:rail")
                || lower.startsWith("blockstate:minecraft:rail");
    }

    private static PanelDisplayLayout resolveDisplayMount(Map<String, String> props) {
        if (props == null || props.isEmpty()) return PanelDisplayLayout.NONE;
        String raw = props.get("display_mount");
        if (raw == null) raw = props.get("mount");
        return PanelDisplayLayout.fromName(raw);
    }

    private static SignageSurfaceEmitter.PanelLabelData toPanelLabelData(SignageCellData.PanelTextRecord rec) {
        if (rec == null || rec.text().isEmpty()) {
            return new SignageSurfaceEmitter.PanelLabelData(
                    "", 2.0f, 0, 0, SignageCellData.PanelTextRecord.DEFAULT_FONT, 0);
        }
        return new SignageSurfaceEmitter.PanelLabelData(
                rec.text(), rec.size(), rec.x(), rec.y(), rec.font(), rec.spacing());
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

    private static InstanceParams tintParams(float alpha) {
        int a = MathClamp.clamp(Math.round(alpha * 255.0f), 0, 255);
        return a >= 255 ? InstanceParams.DEFAULT : InstanceParams.DEFAULT.withTint((a << 24) | 0xFFFFFF);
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
