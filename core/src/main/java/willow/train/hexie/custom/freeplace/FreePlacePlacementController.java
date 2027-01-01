package willow.train.hexie.custom.freeplace;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.paint.FreePaintRoofGeometry;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.RenderPose;

/** Resolves surfaces, placement, grid lines and HUD values for 随心放 without a game client. */
public final class FreePlacePlacementController {
    public static final String DEFAULT_GIZMO_CHANNEL_ID = "hexie:freeplace_grid";
    public static final int GRID_STEPS = 16;

    /** Exact surface outward bias for 16×16 grid lines and perimeter ({@code FreePlacePreviewRenderer:106}). */
    public static final double GRID_SURFACE_BIAS = 0.008;
    /** Exact additional outward bias for the snapped 1/16 crosshair ({@code FreePlacePreviewRenderer:134-137}). */
    public static final double CROSSHAIR_EXTRA_BIAS = 0.003;
    /** Exact half-arm length of the snapped 1/16 crosshair ({@code FreePlacePreviewRenderer:133}). */
    public static final double CROSSHAIR_ARM_LENGTH = 0.05;

    /** Exact ray direction epsilon squared ({@code FreePlaceClientController:136}). */
    public static final double RAY_DIRECTION_EPSILON_SQ = 1e-10;
    /** Exact selection ray extension past block interaction range ({@code FreePlaceClientController:138}). */
    public static final double RAY_EXTEND_EPSILON = 1e-3;
    private static final double BOX_CLIP_EPSILON = 1e-7;
    private static final int[] RACK_LEVELS = {0, -1, 1};
    // Minecraft allows 64 blocks. Include the rounding error in the float view vector.
    private static final double MAX_ROOF_SEGMENT = 64.0 + RAY_EXTEND_EPSILON;

    /** Exact ARGB colors from {@code FreePlacePreviewRenderer}. */
    public static final int COLOR_GRID_MAJOR = 0xCC66D9FF;
    public static final int COLOR_GRID_MINOR = 0x55FFFFFF;
    public static final int COLOR_CROSSHAIR = 0xFFFFEE44;
    /** Exact ghost model tint matching {@code GhostVertexConsumer(0.80f, 0.94f, 1.00f, 0.58f)}. */
    public static final int GHOST_TINT_ARGB = 0x94CCF0FF;
    public static final int HUD_COLOR_GRID_SNAP = 0xFF8CE6FF;
    public static final int HUD_COLOR_PREVIEW = 0xFFA8F0B8;
    public static final int HUD_BG_COLOR = 0xBB12161E;

    /** API-6 Channel E line widths for the 16×16 grid, collision-edge outline, and snap crosshair. */
    public static final float GRID_LINE_WIDTH = 1.5f;
    public static final float PERIMETER_LINE_WIDTH = 2.0f;
    public static final float CROSSHAIR_LINE_WIDTH = 2.5f;

    /** Crosshair HUD translation keys matching the platform localization table. */
    public static final String HUD_KEY_GRID_SNAP = "hud.hexie.free_place.grid_snap";
    public static final String HUD_KEY_PREVIEW = "hud.hexie.free_place.preview";

    public FreePlacePlacementController() {}

    /**
     * Solved Free Place placement preview on an actual stepped/inset or overhanging collision surface.
     *
     * @param placeCell    replaceable cell where the {@code FreePlace} block will be placed
     * @param surfaceFace  face normal of the supporting collision patch
     * @param hitPos       world-space ray intersection point on the supporting surface
     * @param surfacePatch world-space 2D bounds of the selected collision-face patch
     * @param config       solved {@link FreePlaceConfig} (model, initial yaw, and sub-block offset)
     * @param fineGrid     {@code true} when Ctrl 16×16 fine-grid snapping is active
     */
    public record PlacementPreview(
            Cell placeCell,
            Face surfaceFace,
            Vec hitPos,
            AABB surfacePatch,
            FreePlaceConfig config,
            boolean fineGrid
    ) {
        public PlacementPreview {
            Objects.requireNonNull(placeCell, "placeCell");
            Objects.requireNonNull(surfaceFace, "surfaceFace");
            Objects.requireNonNull(hitPos, "hitPos");
            Objects.requireNonNull(surfacePatch, "surfacePatch");
            Objects.requireNonNull(config, "config");
            if (!isFinite(hitPos)) {
                throw new IllegalArgumentException("Non-finite hitPos: " + hitPos);
            }
            if (!isFiniteBox(surfacePatch)) {
                throw new IllegalArgumentException("Non-finite surfacePatch: " + surfacePatch);
            }
        }

        /** Reconstructs the {@link FreePlaceSurfaceMath} surface handle for this preview. */
        public FreePlaceSurfaceMath surface() {
            return new FreePlaceSurfaceMath(surfacePatch, surfaceFace, hitPos);
        }

        private Cell gridCell() {
            if (config.model() != FreePlaceModel.LUGGAGE_RACK || surfaceFace.dy() != 0) return placeCell;
            // At a curved eave the rack may be stored one cell below the visible grid.
            return new Cell(placeCell.x(), (int) Math.floor(surface().center().y()), placeCell.z());
        }

        /** Snapped horizontal 1/16 grid coordinate {@code su = round((u + 0.5) * 16)}. */
        public int gridU() {
            FreePlaceSurfaceMath surf = surface();
            StickerPlaneMath.UV uv = surf.project(gridCell(), surf.placementPoint(fineGrid));
            return (int) Math.round((uv.u() + 0.5) * GRID_STEPS);
        }

        /** Snapped vertical 1/16 grid coordinate {@code sv = round((v + 0.5) * 16)}. */
        public int gridV() {
            FreePlaceSurfaceMath surf = surface();
            StickerPlaneMath.UV uv = surf.project(gridCell(), surf.placementPoint(fineGrid));
            return (int) Math.round((uv.v() + 0.5) * GRID_STEPS);
        }

        /** Alias for {@link #fineGrid()} matching original {@code PlacementPreview.gridSnap()}. */
        public boolean gridSnap() {
            return fineGrid;
        }
    }

    /** Pure-Java ray intersection against a block's cell-local collision or outline boxes. */
    public record BlockRayHit(Cell cell, Face face, Vec hitPos, double distanceSquared) {
        public BlockRayHit {
            Objects.requireNonNull(cell, "cell");
            Objects.requireNonNull(face, "face");
            Objects.requireNonNull(hitPos, "hitPos");
        }
    }

    /** Structured crosshair HUD status pill preserving exact original strings, translation keys, and colors. */
    public record HudStatus(
            String text,
            String translationKey,
            int textColorArgb,
            int backgroundColorArgb,
            boolean fineGrid,
            int gridU,
            int gridV
    ) {
        public HudStatus {
            Objects.requireNonNull(text, "text");
            Objects.requireNonNull(translationKey, "translationKey");
        }
    }

    /** Largest cell distance at which an overhanging roof anchor can affect this reach. */
    public static int overhangingRoofSearchRadius(double blockInteractionRange) {
        if (!Double.isFinite(blockInteractionRange) || blockInteractionRange <= 0.0) {
            return 1;
        }
        return (int) Math.floor(blockInteractionRange + FreePaintRoofGeometry.COLLISION_ENVELOPE.maxY()
                + BOX_CLIP_EPSILON);
    }

    /**
     * Returns {@code true} when aiming at an already-placed {@code FreePlace} block without sneaking,
     * in which case right-click opens the live editor instead of placing a new block
     *.
     */
    public boolean shouldSuppressPreviewForEdit(boolean sneaking, boolean targetIsFreePlaceBlock) {
        return !sneaking && targetIsFreePlaceBlock;
    }

    /** Extend the selected half by one model width, even when the player hits the underside. */
    public Optional<PlacementPreview> extendRack(Cell source, FreePlaceConfig pose, Face face, Vec hit,
                                                 Predicate<Cell> replaceable) {
        if (source == null || pose == null || pose.model() != FreePlaceModel.LUGGAGE_RACK
                || face == null || !isFinite(hit) || replaceable == null) return Optional.empty();
        Vec relative = hit.sub(new Vec(source.x(), source.y(), source.z()));
        int side = LuggageRack.leftAt(pose, relative) ? 1 : -1;
        Vec step = pose.rotationQuat().rotate(new Vec(side, 0, 0));
        Face along = nearestOppositeFace(-step.x(), -step.y(), -step.z());
        Cell target = offsetCell(source, along);
        if (target == null || !replaceable.test(target)) return Optional.empty();
        FreePlaceConfig next = joinedRack(source, pose, step, target);
        if (next == null) return Optional.empty();
        var patch = FreePlaceSurfaceMath.find(List.of(pose.selectionBounds()), source, face, hit);
        return Optional.of(new PlacementPreview(target, face, hit, patch.bounds(), next, false));
    }

    public FreePlaceConfig snapToAdjacentRack(PlacementPreview preview, Function<Cell, FreePlaceConfig> lookup) {
        return snapToAdjacentRack(preview, lookup, preview::config);
    }

    /** A joined rail already has its final pose. Only fit a loose placement to the wall
     * (including a copied item), otherwise the fit would erase the row's wall clearance. */
    public FreePlaceConfig snapToAdjacentRack(PlacementPreview preview, Function<Cell, FreePlaceConfig> lookup,
                                               Supplier<FreePlaceConfig> loosePlacement) {
        FreePlaceConfig initial = preview.config();
        Face wall = preview.surfaceFace();
        if (initial.model() != FreePlaceModel.LUGGAGE_RACK || preview.fineGrid() || wall.dy() != 0)
            return loosePlacement.get();
        Cell target = preview.placeCell();
        Vec aim = RackMount.rear(target, initial);
        FreePlaceConfig best = null;
        double closest = Double.POSITIVE_INFINITY;
        // A fractional station can cross a cell boundary. Pro and eaves can also
        // store a rail one level above or below its neighbour. Stay in the wall column.
        for (int side = -1; side <= 1; side += 2) {
            Face towardSource = nearestOppositeFace(-wall.dz() * side, 0, wall.dx() * side);
            Cell column = target;
            for (int span = 1; span <= 2; span++) {
                column = offsetCell(column, towardSource);
                if (column == null) break;
                boolean rowPresent = false;
                for (int dy : RACK_LEVELS) {
                    Cell source = dy == 0 ? column : offsetCell(column, dy < 0 ? Face.DOWN : Face.UP);
                    FreePlaceConfig pose = source == null ? null : lookup.apply(source);
                    if (pose == null || pose.model() != FreePlaceModel.LUGGAGE_RACK
                            || RackMount.front(pose) != wall) continue;
                    Vec step = pose.rotationQuat().rotate(new Vec(side, 0, 0));
                    Vec delta = RackMount.rear(source, pose).add(step).sub(aim);
                    // The cursor is on the skin. A deliberate gap (up to Pro's 1 m)
                    // must not consume the half-section snap radius in the wall plane.
                    double depth = delta.x() * wall.dx() + delta.z() * wall.dz();
                    double along = delta.x() * wall.dz() - delta.z() * wall.dx();
                    if (Math.abs(depth) > 1 + BOX_CLIP_EPSILON || Math.abs(delta.y()) > .5 + BOX_CLIP_EPSILON) continue;
                    rowPresent = true;
                    double distance = along * along + delta.y() * delta.y();
                    if (distance > .25 + BOX_CLIP_EPSILON || distance >= closest) continue;
                    FreePlaceConfig next = joinedRack(source, pose, step, target);
                    if (next == null) continue;
                    closest = distance;
                    best = next;
                }
                // A farther member of the same row would extend back onto this one.
                if (rowPresent) break;
            }
        }
        return best != null ? best : loosePlacement.get();
    }

    private static FreePlaceConfig joinedRack(Cell source, FreePlaceConfig pose, Vec step, Cell target) {
        // Advance by one rotated model width and express that pose in the actual target cell.
        float x = (float) (pose.offsetX() + step.x() + (source.x() - target.x()));
        float y = (float) (pose.offsetY() + step.y() + (source.y() - target.y()));
        float z = (float) (pose.offsetZ() + step.z() + (source.z() - target.z()));
        if (Math.abs(x) > FreePlaceConfig.MAX_OFFSET || Math.abs(y) > FreePlaceConfig.MAX_OFFSET
                || Math.abs(z) > FreePlaceConfig.MAX_OFFSET) return null;
        return pose.withOffset(x, y, z);
    }

    /**
     * Solves a placement preview directly from a known targeted face, world hit point, and cell-local
     * collision/outline boxes (assuming a solid clicked cell and replaceable adjacent {@code placeCell}).
     */
    public Optional<PlacementPreview> solvePreview(
            String modelId,
            Cell clickedCell,
            Face clickedFace,
            Vec hitPos,
            List<AABB> clickedCellBoxes,
            Face playerFacing,
            boolean ctrlHeld
    ) {
        return solvePreview(
                modelId, clickedCell, clickedFace, hitPos, clickedCellBoxes,
                false, true, playerFacing, ctrlHeld);
    }

    /**
     * Solves a placement preview with explicit replaceability flags for the clicked cell and target
     * placement cell.
     */
    public Optional<PlacementPreview> solvePreview(
            String modelId,
            Cell clickedCell,
            Face clickedFace,
            Vec hitPos,
            List<AABB> clickedCellBoxes,
            boolean clickedCellReplaceable,
            boolean placeCellReplaceable,
            Face playerFacing,
            boolean ctrlHeld
    ) {
        if (clickedCell == null || clickedFace == null || hitPos == null || !isFinite(hitPos)) {
            return Optional.empty();
        }
        List<AABB> validBoxes = filterFiniteBoxes(clickedCellBoxes);
        if (validBoxes.isEmpty()) {
            return Optional.empty();
        }
        FreePlaceSurfaceMath surface = FreePlaceSurfaceMath.find(validBoxes, clickedCell, clickedFace, hitPos);
        return finalizePreview(modelId, clickedCell, surface, clickedCellReplaceable,
                ignored -> placeCellReplaceable, playerFacing, ctrlHeld);
    }

    /**
     * Full placement preview solver with collision-first ray clipping and outline/fallback resolution,
     * using the same surface and placement checks as the direct preview.
     * <ol>
     *   <li>Follows the exact selection ray {@code dir = |hit - eye|^2 > 1e-10 ? norm(hit - eye) : viewDir}
     *       extended to {@code blockInteractionRange + 1e-3}.</li>
     *   <li>Clips {@code collisionBoxes} first, falling back to {@code outlineBoxes}, then to
     *       {@code (hitLocation, fallbackFace)} when a non-empty shape exists.</li>
     *   <li>Resolves the exact stepped/inset collision face via {@link FreePlaceSurfaceMath#find},
     *       verifies {@code isReplaceable.test(placeCell)}, rejects offsets exceeding
     *       {@link FreePlaceConfig#MAX_OFFSET}, and computes initial facing yaw and optional
     *       Ctrl 16×16 fine-grid offset.</li>
     * </ol>
     */
    public Optional<PlacementPreview> solvePreviewWithRay(
            String modelId,
            Vec eyePos,
            Vec viewDir,
            double blockInteractionRange,
            Cell clickedCell,
            Face fallbackFace,
            Vec hitLocation,
            List<AABB> collisionBoxes,
            List<AABB> outlineBoxes,
            boolean clickedCellReplaceable,
            Predicate<Cell> isReplaceable,
            Face playerFacing,
            boolean ctrlHeld
    ) {
        if (eyePos == null || viewDir == null || clickedCell == null || hitLocation == null
                || isReplaceable == null
                || !isFinite(eyePos) || !isFinite(viewDir) || !isFinite(hitLocation)
                || !Double.isFinite(blockInteractionRange)) {
            return Optional.empty();
        }
        Vec delta = hitLocation.sub(eyePos);
        if (!isFinite(delta)) {
            return Optional.empty();
        }
        double deltaLenSq = delta.lengthSquared();
        Vec dir = (Double.isFinite(deltaLenSq) && deltaLenSq > RAY_DIRECTION_EPSILON_SQ)
                ? normalize(delta) : viewDir;
        Vec end = eyePos.add(dir.scale(Math.max(0.0, blockInteractionRange) + RAY_EXTEND_EPSILON));
        if (!isFinite(dir) || !isFinite(end)) {
            return Optional.empty();
        }

        List<AABB> activeBoxes = filterFiniteBoxes(collisionBoxes);
        BlockRayHit hit = clipBoxes(eyePos, end, clickedCell, activeBoxes).orElse(null);
        if (hit == null) {
            List<AABB> outline = filterFiniteBoxes(outlineBoxes);
            if (!outline.isEmpty()) {
                activeBoxes = outline;
                hit = clipBoxes(eyePos, end, clickedCell, outline).orElse(null);
            }
        }
        Face face = hit == null ? fallbackFace : hit.face();
        if (face == null || activeBoxes.isEmpty()) return Optional.empty();
        FreePlaceSurfaceMath surface = FreePlaceSurfaceMath.find(
                activeBoxes, clickedCell, face, hit == null ? hitLocation : hit.hitPos());
        return finalizePreview(modelId, clickedCell, surface, clickedCellReplaceable, isReplaceable, playerFacing, ctrlHeld);
    }

    /**
     * A roof can reach across a horizontal neighbour and over two blocks above its anchor.
     * Intersect the finite segment with each possible X slab, then Y. Only the remaining
     * Z range needs world lookups. Ascending X/Y/Z keeps ties stable at shared edges.
     */
    public Optional<BlockRayHit> findOverhangingRoofHit(
            Vec eye, Vec viewDir, double reach, Function<Cell, List<AABB>> roofCollisionLookup) {
        if (roofCollisionLookup == null || !isFinite(eye) || !isFinite(viewDir)
                || !Double.isFinite(reach) || reach <= 0.0) return Optional.empty();
        Vec end = eye.add(viewDir.scale(reach));
        if (!isFinite(end)) return Optional.empty();
        Vec delta = end.sub(eye);
        if (delta.lengthSquared() > MAX_ROOF_SEGMENT * MAX_ROOF_SEGMENT) return Optional.empty();

        AABB bounds = FreePaintRoofGeometry.COLLISION_ENVELOPE;
        BlockRayHit best = null;
        RayWindow ray = new RayWindow(0.0, 1.0);
        long minX = ray.first(eye.x(), delta.x(), bounds.maxX());
        long maxX = ray.last(eye.x(), delta.x(), bounds.minX());
        for (long x = minX; x <= maxX; x++) {
            RayWindow xs = ray.clip(eye.x(), delta.x(), x + bounds.minX(), x + bounds.maxX());
            if (xs == null) continue;
            long minY = xs.first(eye.y(), delta.y(), bounds.maxY());
            long maxY = xs.last(eye.y(), delta.y(), bounds.minY());
            for (long y = minY; y <= maxY; y++) {
                RayWindow ys = xs.clip(eye.y(), delta.y(), y + bounds.minY(), y + bounds.maxY());
                if (ys == null) continue;
                long minZ = ys.first(eye.z(), delta.z(), bounds.maxZ());
                long maxZ = ys.last(eye.z(), delta.z(), bounds.minZ());
                for (long z = minZ; z <= maxZ; z++) {
                    Cell anchor = new Cell((int) x, (int) y, (int) z);
                    List<AABB> boxes = roofCollisionLookup.apply(anchor);
                    if (boxes == null || boxes.isEmpty()) continue;
                    var hit = clipBoxes(eye, end, anchor, boxes).orElse(null);
                    if (hit != null && (best == null || hit.distanceSquared() < best.distanceSquared())) best = hit;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    private record RayWindow(double from, double to) {
        long first(double origin, double delta, double high) {
            double lowEdge = origin + (delta < 0 ? to : from) * delta;
            return Math.max(Integer.MIN_VALUE, (long) Math.ceil(lowEdge - high - BOX_CLIP_EPSILON));
        }

        long last(double origin, double delta, double low) {
            double highEdge = origin + (delta < 0 ? from : to) * delta;
            return Math.min(Integer.MAX_VALUE, (long) Math.floor(highEdge - low + BOX_CLIP_EPSILON));
        }

        RayWindow clip(double origin, double delta, double low, double high) {
            if (delta == 0) return this;
            double a = (low - origin - BOX_CLIP_EPSILON) / delta;
            double b = (high - origin + BOX_CLIP_EPSILON) / delta;
            double start = Math.max(from, Math.min(a, b));
            double end = Math.min(to, Math.max(a, b));
            return start > end ? null : new RayWindow(start, end);
        }
    }

    /**
     * Clips a world-space ray segment {@code [rayStart, rayEnd]} against a cell's local AABB list
     * (including overhanging boxes outside {@code [0, 1]^3}), matching Minecraft {@code VoxelShape.clip}.
     */
    public static Optional<BlockRayHit> clipBoxes(Vec rayStart, Vec rayEnd, Cell cell, List<AABB> localBoxes) {
        if (rayStart == null || rayEnd == null || cell == null
                || !isFinite(rayStart) || !isFinite(rayEnd)
                || localBoxes == null || localBoxes.isEmpty()) {
            return Optional.empty();
        }
        double sx = rayStart.x() - cell.x();
        double sy = rayStart.y() - cell.y();
        double sz = rayStart.z() - cell.z();
        double dx = rayEnd.x() - rayStart.x();
        double dy = rayEnd.y() - rayStart.y();
        double dz = rayEnd.z() - rayStart.z();
        if (!Double.isFinite(sx) || !Double.isFinite(sy) || !Double.isFinite(sz)
                || !Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)) {
            return Optional.empty();
        }

        double bestT = 1.0;
        Face bestFace = null;

        for (AABB box : localBoxes) {
            if (!isFiniteBox(box)) {
                continue;
            }
            if (sx > box.minX() && sx < box.maxX()
                    && sy > box.minY() && sy < box.maxY()
                    && sz > box.minZ() && sz < box.maxZ()) {
                return Optional.of(new BlockRayHit(cell, nearestOppositeFace(dx, dy, dz), rayStart, 0.0));
            }
            // Test entering faces in X/Y/Z order. At a corner the first hit wins.
            double tx = entrance(sx, dx, box.minX(), box.maxX());
            if (nearer(tx, bestT, bestFace)
                    && within(sy + tx * dy, box.minY(), box.maxY())
                    && within(sz + tx * dz, box.minZ(), box.maxZ())) {
                bestT = tx;
                bestFace = dx > 0 ? Face.WEST : Face.EAST;
            }
            double ty = entrance(sy, dy, box.minY(), box.maxY());
            if (nearer(ty, bestT, bestFace)
                    && within(sx + ty * dx, box.minX(), box.maxX())
                    && within(sz + ty * dz, box.minZ(), box.maxZ())) {
                bestT = ty;
                bestFace = dy > 0 ? Face.DOWN : Face.UP;
            }
            double tz = entrance(sz, dz, box.minZ(), box.maxZ());
            if (nearer(tz, bestT, bestFace)
                    && within(sx + tz * dx, box.minX(), box.maxX())
                    && within(sy + tz * dy, box.minY(), box.maxY())) {
                bestT = tz;
                bestFace = dz > 0 ? Face.NORTH : Face.SOUTH;
            }
        }

        if (bestFace == null) {
            return Optional.empty();
        }
        double ox = bestT * dx;
        double oy = bestT * dy;
        double oz = bestT * dz;
        double hx = rayStart.x() + ox;
        double hy = rayStart.y() + oy;
        double hz = rayStart.z() + oz;
        double distSq = ox * ox + oy * oy + oz * oz;
        if (!Double.isFinite(hx) || !Double.isFinite(hy) || !Double.isFinite(hz) || !Double.isFinite(distSq)) {
            return Optional.empty();
        }
        return Optional.of(new BlockRayHit(cell, bestFace, new Vec(hx, hy, hz), distSq));
    }

    private static double entrance(double start, double delta, double min, double max) {
        if (Math.abs(delta) <= BOX_CLIP_EPSILON) return Double.POSITIVE_INFINITY;
        return ((delta > 0 ? min : max) - start) / delta;
    }

    private static boolean nearer(double t, double closest, Face face) {
        return t >= 0 && (face == null ? t <= closest : t < closest);
    }

    private static boolean within(double coordinate, double min, double max) {
        return coordinate >= min - BOX_CLIP_EPSILON && coordinate <= max + BOX_CLIP_EPSILON;
    }

    /**
     * Emits the pure API-6 Channel E 16×16 fine-grid lines, 4 cyan collision-edge perimeter lines,
     * and bright yellow snapped 1/16 crosshair on {@link #DEFAULT_GIZMO_CHANNEL_ID}.
     *
     * <p>Returns an empty {@link GizmoOverlaySubmission} when {@code preview == null} or
     * {@code !preview.fineGrid()}, matching {@code FreePlacePreviewRenderer:59-61}.
     */
    public GizmoOverlaySubmission buildGridOverlay(PlacementPreview preview) {
        return buildGridOverlay(DEFAULT_GIZMO_CHANNEL_ID, preview);
    }

    /**
     * Emits the pure API-6 Channel E 16×16 fine-grid overlay on the specified {@code channelId}
     * (verbatim to {@code FreePlacePreviewRenderer.drawGrid16Overlay}, L96-140).
     */
    public GizmoOverlaySubmission buildGridOverlay(String channelId, PlacementPreview preview) {
        String effectiveChannel = (channelId == null || channelId.isBlank()) ? DEFAULT_GIZMO_CHANNEL_ID : channelId;
        if (preview == null || !preview.fineGrid()) {
            return emptyGridOverlay(effectiveChannel);
        }
        Cell refCell = preview.gridCell();
        FreePlaceSurfaceMath surface = preview.surface();
        AABB bounds = surface.bounds();

        StickerPlaneMath.UV corner0 = surface.project(refCell, new Vec(bounds.minX(), bounds.minY(), bounds.minZ()));
        StickerPlaneMath.UV corner1 = surface.project(refCell, new Vec(bounds.maxX(), bounds.maxY(), bounds.maxZ()));
        double minU = Math.min(corner0.u(), corner1.u());
        double maxU = Math.max(corner0.u(), corner1.u());
        double minV = Math.min(corner0.v(), corner1.v());
        double maxV = Math.max(corner0.v(), corner1.v());
        if (!Double.isFinite(minU) || !Double.isFinite(maxU)
                || !Double.isFinite(minV) || !Double.isFinite(maxV)) {
            return emptyGridOverlay(effectiveChannel);
        }

        double uStartD = Math.ceil((minU + 0.5) * GRID_STEPS);
        double uEndD = Math.floor((maxU + 0.5) * GRID_STEPS);
        double vStartD = Math.ceil((minV + 0.5) * GRID_STEPS);
        double vEndD = Math.floor((maxV + 0.5) * GRID_STEPS);
        if (!Double.isFinite(uStartD) || !Double.isFinite(uEndD)
                || !Double.isFinite(vStartD) || !Double.isFinite(vEndD)
                || uStartD < Integer.MIN_VALUE || uEndD >= Integer.MAX_VALUE
                || vStartD < Integer.MIN_VALUE || vEndD >= Integer.MAX_VALUE) {
            return emptyGridOverlay(effectiveChannel);
        }

        List<GizmoOverlaySubmission.GizmoPrimitive> prims = new ArrayList<>(56);
        int uStart = (int) uStartD;
        int uEnd = (int) uEndD;
        for (int i = uStart; i <= uEnd; i++) {
            double c = i / (double) GRID_STEPS - 0.5;
            int col = (i == 0 || i == 8 || i == 16) ? COLOR_GRID_MAJOR : COLOR_GRID_MINOR;
            Vec a = surface.unproject(refCell, c, minV, GRID_SURFACE_BIAS);
            Vec b = surface.unproject(refCell, c, maxV, GRID_SURFACE_BIAS);
            prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(a, b, col, GRID_LINE_WIDTH, true));
        }

        int vStart = (int) vStartD;
        int vEnd = (int) vEndD;
        for (int i = vStart; i <= vEnd; i++) {
            double c = i / (double) GRID_STEPS - 0.5;
            int col = (i == 0 || i == 8 || i == 16) ? COLOR_GRID_MAJOR : COLOR_GRID_MINOR;
            Vec c0 = surface.unproject(refCell, minU, c, GRID_SURFACE_BIAS);
            Vec c1 = surface.unproject(refCell, maxU, c, GRID_SURFACE_BIAS);
            prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(c0, c1, col, GRID_LINE_WIDTH, true));
        }

        // Outline fractional collision edges as well as the one-pixel grid.
        Vec a = surface.unproject(refCell, minU, minV, GRID_SURFACE_BIAS);
        Vec b = surface.unproject(refCell, maxU, minV, GRID_SURFACE_BIAS);
        Vec c = surface.unproject(refCell, maxU, maxV, GRID_SURFACE_BIAS);
        Vec d = surface.unproject(refCell, minU, maxV, GRID_SURFACE_BIAS);
        prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(a, b, COLOR_GRID_MAJOR, PERIMETER_LINE_WIDTH, true));
        prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(b, c, COLOR_GRID_MAJOR, PERIMETER_LINE_WIDTH, true));
        prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(c, d, COLOR_GRID_MAJOR, PERIMETER_LINE_WIDTH, true));
        prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(d, a, COLOR_GRID_MAJOR, PERIMETER_LINE_WIDTH, true));

        // Highlight the snapped 1/16 crosshair point in bright yellow.
        StickerPlaneMath.UV snapped = surface.project(refCell, surface.placementPoint(true));
        double su = snapped.u();
        double sv = snapped.v();
        if (Double.isFinite(su) && Double.isFinite(sv)) {
            double crossBias = GRID_SURFACE_BIAS + CROSSHAIR_EXTRA_BIAS;
            Vec h0 = surface.unproject(refCell, Math.max(minU, su - CROSSHAIR_ARM_LENGTH), sv, crossBias);
            Vec h1 = surface.unproject(refCell, Math.min(maxU, su + CROSSHAIR_ARM_LENGTH), sv, crossBias);
            Vec v0 = surface.unproject(refCell, su, Math.max(minV, sv - CROSSHAIR_ARM_LENGTH), crossBias);
            Vec v1 = surface.unproject(refCell, su, Math.min(maxV, sv + CROSSHAIR_ARM_LENGTH), crossBias);
            prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(h0, h1, COLOR_CROSSHAIR, CROSSHAIR_LINE_WIDTH, true));
            prims.add(GizmoOverlaySubmission.GizmoPrimitive.line(v0, v1, COLOR_CROSSHAIR, CROSSHAIR_LINE_WIDTH, true));
        }

        return new GizmoOverlaySubmission(effectiveChannel, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, prims);
    }

    /** Returns an empty Channel E submission to clear any previously drawn Free Place fine grid. */
    public GizmoOverlaySubmission emptyGridOverlay(String channelId) {
        String effectiveChannel = (channelId == null || channelId.isBlank()) ? DEFAULT_GIZMO_CHANNEL_ID : channelId;
        return new GizmoOverlaySubmission(effectiveChannel, ActionGroupFrame.ROOT_PARENT, RenderPose.IDENTITY, List.of());
    }

    /**
     * Emits the translucent ghost model {@link ActionGroupFrame} for API-6 preview rendering,
     * preserving exact YXZ rotation, sub-block offset, and ghost tint ({@link #GHOST_TINT_ARGB}).
     */
    public ActionGroupFrame buildGhostPreviewFrame(long groupId, long revision, PlacementPreview preview) {
        Objects.requireNonNull(preview, "preview");
        return CustomSceneEmitter.buildFreePlaceGhostFrame(groupId, revision, preview.placeCell(),
                preview.config(), "block:" + preview.config().model().blockId());
    }

    /**
     * Formats the exact crosshair HUD status string (verbatim to {@code FreePlacePreviewRenderer:152-166}).
     */
    public String formatHudStatus(PlacementPreview preview) {
        if (preview == null) {
            return "";
        }
        FreePlaceConfig cfg = preview.config();
        if (preview.fineGrid()) {
            return String.format(Locale.ROOT,
                    "16×16 细分网格 | %s | 朝向 %.0f° | 网格(%d,%d) 偏移(%.3f, %.3f, %.3f)",
                    cfg.model().displayName(),
                    cfg.yaw(),
                    preview.gridU(),
                    preview.gridV(),
                    cfg.offsetX(),
                    cfg.offsetY(),
                    cfg.offsetZ());
        }
        return String.format(Locale.ROOT,
                "随心放预览 | %s | 朝向 %.0f° (按住 Ctrl 开启 16×16 细分网格)",
                cfg.model().displayName(),
                cfg.yaw());
    }

    /**
     * Builds the full crosshair HUD status descriptor (exact text, translation key, colors, and 16×16 coords).
     */
    public Optional<HudStatus> buildHudStatus(PlacementPreview preview) {
        if (preview == null) {
            return Optional.empty();
        }
        boolean fine = preview.fineGrid();
        return Optional.of(new HudStatus(
                formatHudStatus(preview),
                fine ? HUD_KEY_GRID_SNAP : HUD_KEY_PREVIEW,
                fine ? HUD_COLOR_GRID_SNAP : HUD_COLOR_PREVIEW,
                HUD_BG_COLOR,
                fine,
                preview.gridU(),
                preview.gridV()));
    }

    private Optional<PlacementPreview> finalizePreview(
            String modelId,
            Cell clickedCell,
            FreePlaceSurfaceMath surface,
            boolean clickedCellReplaceable,
            Predicate<Cell> isReplaceable,
            Face playerFacing,
            boolean ctrlHeld
    ) {
        if (surface == null || !isFinite(surface.hit()) || !isFiniteBox(surface.bounds())) return Optional.empty();
        Face surfaceFace = surface.face();
        Cell placeCell = clickedCellReplaceable ? clickedCell : offsetCell(clickedCell, surfaceFace);
        if (placeCell == null || !isReplaceable.test(placeCell)) return Optional.empty();
        String resolvedModelId = FreePlaceModel.fromId(modelId).id();
        float yaw = FreePlaceConfig.initialYawForPlacement(surfaceFace, playerFacing);
        Vec offset = surface.offset(placeCell, ctrlHeld);
        if (!isFinite(offset)
                || Math.abs(offset.x()) > FreePlaceConfig.MAX_OFFSET
                || Math.abs(offset.y()) > FreePlaceConfig.MAX_OFFSET
                || Math.abs(offset.z()) > FreePlaceConfig.MAX_OFFSET) {
            return Optional.empty();
        }
        FreePlaceConfig config = new FreePlaceConfig(
                resolvedModelId, yaw, 0f, 0f,
                (float) offset.x(), (float) offset.y(), (float) offset.z());
        return Optional.of(new PlacementPreview(
                placeCell, surfaceFace, surface.hit(), surface.bounds(), config, ctrlHeld));
    }

    private static Cell offsetCell(Cell cell, Face face) {
        try {
            return new Cell(Math.addExact(cell.x(), face.dx()), Math.addExact(cell.y(), face.dy()),
                    Math.addExact(cell.z(), face.dz()));
        } catch (ArithmeticException outsideWorld) {
            return null;
        }
    }

    private static Vec normalize(Vec v) {
        double len = v.length();
        return len > 1e-12 ? v.scale(1.0 / len) : Vec.ZERO;
    }

    private static Face nearestOppositeFace(double dx, double dy, double dz) {
        Face best = Face.NORTH;
        double bestDot = -Double.MAX_VALUE;
        for (Face f : Face.values()) {
            double dot = dx * f.dx() + dy * f.dy() + dz * f.dz();
            if (dot > bestDot) {
                bestDot = dot;
                best = f;
            }
        }
        return best.opposite();
    }

    private static List<AABB> filterFiniteBoxes(List<AABB> boxes) {
        if (boxes == null || boxes.isEmpty()) return List.of();
        for (AABB box : boxes) {
            if (!isFiniteBox(box)) return boxes.stream().filter(FreePlacePlacementController::isFiniteBox).toList();
        }
        return boxes;
    }

    private static boolean isFiniteBox(AABB box) {
        return box != null && isFinite(box.min()) && isFinite(box.max());
    }

    private static boolean isFinite(Vec v) {
        return v != null && Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }
}
