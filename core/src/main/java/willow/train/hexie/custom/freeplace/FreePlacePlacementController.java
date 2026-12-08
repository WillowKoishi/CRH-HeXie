package willow.train.hexie.custom.freeplace;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.sticker.StickerPlaneMath;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.GizmoOverlaySubmission;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.RenderPose;

/**
 * Pure-Java Free Place (随心放) placement preview solver, overhanging {@code FreePaintRoof}
 * ray-hit finder, API-6 Channel E 16×16 fine-grid gizmo builder, ghost preview frame builder,
 * and crosshair HUD status formatter.
 *
 * <p>Migrated verbatim from {@code willow.train.hexie.ui.freeplace.FreePlaceClientController} and
 * {@code willow.train.hexie.render.freeplace.FreePlacePreviewRenderer} with zero Minecraft,
 * NeoForge, JOML, or OpenGL dependencies.
 */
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

        /** Snapped horizontal 1/16 grid coordinate {@code su = round((u + 0.5) * 16)}. */
        public int gridU() {
            FreePlaceSurfaceMath surf = surface();
            StickerPlaneMath.UV uv = surf.project(placeCell, surf.placementPoint(fineGrid));
            return (int) Math.round((uv.u() + 0.5) * GRID_STEPS);
        }

        /** Snapped vertical 1/16 grid coordinate {@code sv = round((v + 0.5) * 16)}. */
        public int gridV() {
            FreePlaceSurfaceMath surf = surface();
            StickerPlaneMath.UV uv = surf.project(placeCell, surf.placementPoint(fineGrid));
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

    /**
     * Exact search radius around the player's eye cell for overhanging {@code FreePaintRoof} decks
     * ({@code r = (int) Math.ceil(reach) + 1}, verbatim to {@code FreePlaceClientController:100}).
     */
    public static int overhangingRoofSearchRadius(double blockInteractionRange) {
        if (!Double.isFinite(blockInteractionRange) || blockInteractionRange <= 0.0) {
            return 1;
        }
        return (int) Math.ceil(blockInteractionRange) + 1;
    }

    /**
     * Returns {@code true} when aiming at an already-placed {@code FreePlace} block without sneaking,
     * in which case right-click opens the live editor instead of placing a new block
     * (verbatim to {@code FreePlaceClientController:87-89}).
     */
    public boolean shouldSuppressPreviewForEdit(boolean sneaking, boolean targetIsFreePlaceBlock) {
        return !sneaking && targetIsFreePlaceBlock;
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
     * placement cell, matching {@code FreePlaceClientController:155-175} verbatim.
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
        if (surface == null) {
            return Optional.empty();
        }
        return finalizePreview(modelId, clickedCell, surface, clickedCellReplaceable,
                placeCellReplaceable, playerFacing, ctrlHeld);
    }

    /**
     * Full placement preview solver with collision-first ray clipping and outline/fallback resolution,
     * matching {@code FreePlaceClientController.computePreview} (L127-176) verbatim:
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

        List<AABB> validCollision = filterFiniteBoxes(collisionBoxes);
        List<AABB> validOutline = filterFiniteBoxes(outlineBoxes);

        List<AABB> activeBoxes = validCollision;
        BlockRayHit activeHit = activeBoxes.isEmpty()
                ? null
                : clipBoxes(eyePos, end, clickedCell, activeBoxes).orElse(null);

        if (activeHit == null && !validOutline.isEmpty()) {
            activeBoxes = validOutline;
            activeHit = clipBoxes(eyePos, end, clickedCell, validOutline).orElse(null);
        }
        if (activeHit == null && fallbackFace != null) {
            if (activeBoxes.isEmpty()) {
                activeBoxes = validOutline;
            }
            if (!activeBoxes.isEmpty()) {
                activeHit = new BlockRayHit(
                        clickedCell, fallbackFace, hitLocation, Double.isFinite(deltaLenSq) ? deltaLenSq : 0.0);
            }
        }
        if (activeHit == null || activeBoxes.isEmpty()) {
            return Optional.empty();
        }
        FreePlaceSurfaceMath surface = FreePlaceSurfaceMath.find(
                activeBoxes, clickedCell, activeHit.face(), activeHit.hitPos());
        if (surface == null) {
            return Optional.empty();
        }
        Cell placeCell = clickedCellReplaceable ? clickedCell : offsetCell(clickedCell, surface.face());
        if (!isReplaceable.test(placeCell)) {
            return Optional.empty();
        }
        return finalizePreview(modelId, clickedCell, surface, clickedCellReplaceable, true, playerFacing, ctrlHeld);
    }

    /**
     * Sweeps all cells within {@code r = ceil(blockInteractionRange) + 1} around {@code containingCell(eyePos)}
     * and ray-clips any overhanging {@code FreePaintRoof} collision boxes returned by {@code roofCollisionLookup},
     * returning the closest intersection to {@code eyePos} (verbatim to {@code FreePlaceClientController:94-125}).
     */
    public Optional<BlockRayHit> findOverhangingRoofHit(
            Vec eyePos,
            Vec viewDir,
            double blockInteractionRange,
            Function<Cell, List<AABB>> roofCollisionLookup
    ) {
        if (eyePos == null || viewDir == null || roofCollisionLookup == null
                || !isFinite(eyePos) || !isFinite(viewDir)
                || !Double.isFinite(blockInteractionRange) || blockInteractionRange <= 0.0) {
            return Optional.empty();
        }
        Vec end = eyePos.add(viewDir.scale(blockInteractionRange));
        if (!isFinite(end)) {
            return Optional.empty();
        }
        Cell base = containingCell(eyePos);
        int r = overhangingRoofSearchRadius(blockInteractionRange);

        BlockRayHit best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    Cell p = new Cell(base.x() + dx, base.y() + dy, base.z() + dz);
                    List<AABB> boxes = roofCollisionLookup.apply(p);
                    if (boxes == null || boxes.isEmpty()) {
                        continue;
                    }
                    Optional<BlockRayHit> hitOpt = clipBoxes(eyePos, end, p, boxes);
                    if (hitOpt.isPresent()) {
                        BlockRayHit hit = hitOpt.get();
                        if (hit.distanceSquared() < bestDistSq) {
                            bestDistSq = hit.distanceSquared();
                            best = hit;
                        }
                    }
                }
            }
        }
        return Optional.ofNullable(best);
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
            if (dx > BOX_CLIP_EPSILON) {
                double t = (box.minX() - sx) / dx;
                if (t >= 0.0 && (bestFace == null ? t <= bestT : t < bestT)) {
                    double py = sy + t * dy;
                    double pz = sz + t * dz;
                    if (py >= box.minY() - BOX_CLIP_EPSILON && py <= box.maxY() + BOX_CLIP_EPSILON
                            && pz >= box.minZ() - BOX_CLIP_EPSILON && pz <= box.maxZ() + BOX_CLIP_EPSILON) {
                        bestT = t;
                        bestFace = Face.WEST;
                    }
                }
            } else if (dx < -BOX_CLIP_EPSILON) {
                double t = (box.maxX() - sx) / dx;
                if (t >= 0.0 && (bestFace == null ? t <= bestT : t < bestT)) {
                    double py = sy + t * dy;
                    double pz = sz + t * dz;
                    if (py >= box.minY() - BOX_CLIP_EPSILON && py <= box.maxY() + BOX_CLIP_EPSILON
                            && pz >= box.minZ() - BOX_CLIP_EPSILON && pz <= box.maxZ() + BOX_CLIP_EPSILON) {
                        bestT = t;
                        bestFace = Face.EAST;
                    }
                }
            }

            if (dy > BOX_CLIP_EPSILON) {
                double t = (box.minY() - sy) / dy;
                if (t >= 0.0 && (bestFace == null ? t <= bestT : t < bestT)) {
                    double px = sx + t * dx;
                    double pz = sz + t * dz;
                    if (px >= box.minX() - BOX_CLIP_EPSILON && px <= box.maxX() + BOX_CLIP_EPSILON
                            && pz >= box.minZ() - BOX_CLIP_EPSILON && pz <= box.maxZ() + BOX_CLIP_EPSILON) {
                        bestT = t;
                        bestFace = Face.DOWN;
                    }
                }
            } else if (dy < -BOX_CLIP_EPSILON) {
                double t = (box.maxY() - sy) / dy;
                if (t >= 0.0 && (bestFace == null ? t <= bestT : t < bestT)) {
                    double px = sx + t * dx;
                    double pz = sz + t * dz;
                    if (px >= box.minX() - BOX_CLIP_EPSILON && px <= box.maxX() + BOX_CLIP_EPSILON
                            && pz >= box.minZ() - BOX_CLIP_EPSILON && pz <= box.maxZ() + BOX_CLIP_EPSILON) {
                        bestT = t;
                        bestFace = Face.UP;
                    }
                }
            }

            if (dz > BOX_CLIP_EPSILON) {
                double t = (box.minZ() - sz) / dz;
                if (t >= 0.0 && (bestFace == null ? t <= bestT : t < bestT)) {
                    double px = sx + t * dx;
                    double py = sy + t * dy;
                    if (px >= box.minX() - BOX_CLIP_EPSILON && px <= box.maxX() + BOX_CLIP_EPSILON
                            && py >= box.minY() - BOX_CLIP_EPSILON && py <= box.maxY() + BOX_CLIP_EPSILON) {
                        bestT = t;
                        bestFace = Face.NORTH;
                    }
                }
            } else if (dz < -BOX_CLIP_EPSILON) {
                double t = (box.maxZ() - sz) / dz;
                if (t >= 0.0 && (bestFace == null ? t <= bestT : t < bestT)) {
                    double px = sx + t * dx;
                    double py = sy + t * dy;
                    if (px >= box.minX() - BOX_CLIP_EPSILON && px <= box.maxX() + BOX_CLIP_EPSILON
                            && py >= box.minY() - BOX_CLIP_EPSILON && py <= box.maxY() + BOX_CLIP_EPSILON) {
                        bestT = t;
                        bestFace = Face.SOUTH;
                    }
                }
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
        Cell refCell = preview.placeCell();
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
        FreePlaceConfig cfg = preview.config();
        Cell cell = preview.placeCell();
        Quat rot = cfg.rotationQuat();
        Vec rotCenter = rot.rotate(new Vec(-0.5, -0.5, -0.5));
        Vec translation = new Vec(
                cell.x() + 0.5 + cfg.offsetX() + rotCenter.x(),
                cell.y() + 0.5 + cfg.offsetY() + rotCenter.y(),
                cell.z() + 0.5 + cfg.offsetZ() + rotCenter.z());
        return new ActionGroupFrame(
                groupId,
                ActionGroupFrame.ROOT_PARENT,
                ActionGroupFrame.GroupKind.STATIC_WORLD,
                revision,
                RenderPose.rigid(translation, rot),
                Optional.empty(),
                List.of(ModelPartRef.of("block:" + cfg.model().blockId(), "atlas:blocks")),
                InstanceParams.DEFAULT.withTint(GHOST_TINT_ARGB));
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
            boolean placeCellReplaceable,
            Face playerFacing,
            boolean ctrlHeld
    ) {
        if (!isFinite(surface.hit()) || !isFiniteBox(surface.bounds())) {
            return Optional.empty();
        }
        Face surfaceFace = surface.face();
        Cell placeCell = clickedCellReplaceable ? clickedCell : offsetCell(clickedCell, surfaceFace);
        if (!placeCellReplaceable) {
            return Optional.empty();
        }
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
        return new Cell(cell.x() + face.dx(), cell.y() + face.dy(), cell.z() + face.dz());
    }

    private static Cell containingCell(Vec pos) {
        return new Cell(
                (int) Math.floor(pos.x()),
                (int) Math.floor(pos.y()),
                (int) Math.floor(pos.z()));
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
        if (boxes == null || boxes.isEmpty()) {
            return List.of();
        }
        List<AABB> filtered = new ArrayList<>(boxes.size());
        for (AABB box : boxes) {
            if (isFiniteBox(box)) {
                filtered.add(box);
            }
        }
        return filtered;
    }

    private static boolean isFiniteBox(AABB box) {
        return box != null && isFinite(box.min()) && isFinite(box.max());
    }

    private static boolean isFinite(Vec v) {
        return v != null && Double.isFinite(v.x()) && Double.isFinite(v.y()) && Double.isFinite(v.z());
    }
}
