package willow.train.hexie.consist;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import willow.train.hexie.base.collision.AabbCollisionSolver;
import willow.train.hexie.base.picking.CarriagePickVolume;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.picking.PickableTarget;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.BogeyAttachmentPayload;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.spatial.BoxRay;
import willow.train.hexie.base.spatial.BoxRay.BoxHit;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.running.bogey.BogeySupportResolver;
import willow.train.hexie.running.bogey.BogeyTuning;
import willow.train.hexie.running.bogey.BuiltinBogeyModel;

/**
 * Z0 {@link PickableTarget} ({@link Category#CARRIAGE_BODY}) raycasting live carriages managed by
 * {@link ConsistManager} in carriage-local oriented space (works identically for {@code ON_TRACK},
 * {@code AT_TRACK_END}, and {@code DERAILED} carriages), returning exact cell &amp; face hits.
 *
 * <p>The rigid inverse transform keeps distances in world units.
 * Every world ray is transformed into each carriage's local rigid frame via {@link SurfaceRay#local(Pose)},
 * closer hits progressively tighten the remaining world reach across both cells and carriages, and
 * cross-dimension consists are strictly excluded whenever {@link Query#dimensionId()} is non-blank.
 */
public final class ConsistPickTarget implements PickableTarget {
    private static final double PARALLEL_EPSILON = 1e-12;
    private static final double UNIT_TOLERANCE = 1e-12;

    public record HitPayload(
            UUID trainId,
            UUID carriageId,
            Cell localCell,
            Face hitFace,
            Vec localPoint,
            PickSubPart subPart) {
        public HitPayload {
            Objects.requireNonNull(trainId, "trainId");
            Objects.requireNonNull(carriageId, "carriageId");
            Objects.requireNonNull(localCell, "localCell");
            Objects.requireNonNull(hitFace, "hitFace");
            Objects.requireNonNull(localPoint, "localPoint");
            Objects.requireNonNull(subPart, "subPart");
            if (!isFiniteVec(localPoint)) {
                throw new IllegalArgumentException("localPoint must be finite");
            }
        }

        public HitPayload(UUID trainId, UUID carriageId, Cell localCell, Face hitFace, Vec localPoint) {
            this(trainId, carriageId, localCell, hitFace, localPoint, PickSubPart.DEFAULT);
        }

        public HitPayload(UUID trainId, UUID carriageId, Cell localCell, Vec localPoint) {
            this(trainId, carriageId, localCell, Face.UP, localPoint, PickSubPart.DEFAULT);
        }
    }

    /**
     * Snapshot of one pickable carriage (pose, dimension, and local cell map) for pure-Java
     * multi-carriage picking outside {@link ConsistManager} (e.g., interpolated client poses).
     */
    public record CarriageCandidate(
            UUID trainId,
            UUID carriageId,
            String dimensionId,
            Pose worldPose,
            Map<Cell, BlockStateData> cells
    ) {
        public CarriageCandidate {
            Objects.requireNonNull(trainId, "trainId");
            Objects.requireNonNull(carriageId, "carriageId");
            dimensionId = dimensionId == null ? "" : dimensionId.trim();
            Objects.requireNonNull(worldPose, "worldPose");
            Objects.requireNonNull(cells, "cells");
        }

        /** Returns {@code true} iff this candidate has a non-blank dimension matching {@code otherDimensionId}. */
        public boolean isInDimension(String otherDimensionId) {
            return otherDimensionId != null && !dimensionId.isEmpty()
                    && dimensionId.equals(otherDimensionId.trim());
        }
    }

    private record CellHit(double t, Cell cell, Face face, BlockStateData state) {}

    private final ConsistManager consists;

    public ConsistPickTarget(ConsistManager consists) {
        this.consists = Objects.requireNonNull(consists, "consists");
    }

    @Override
    public Category category() {
        return Category.CARRIAGE_BODY;
    }

    @Override
    public Optional<Hit> raycast(Query query, double maxDistance) {
        return raycast(query, maxDistance, null);
    }

    /**
     * Tests live carriages in the requested dimension, including bogey mounts on unfiltered picks.
     *
     * <p>When {@code interactive} is non-null, every non-air block narrows the remaining reach across
     * all carriages in the matching dimension; if the closest hit block fails
     * {@code interactive.test(state)}, it occludes any further interactive blocks behind it and yields
     * {@link Optional#empty()}.
     *
     * <p>When {@code interactive} is {@code null}, any hit cell (or envelope fallback when a carriage's
     * cell map is empty) is returned as a {@link Category#CARRIAGE_BODY} hit.
     */
    public Optional<Hit> raycast(Query query, double maxDistance, Predicate<BlockStateData> interactive) {
        if (query == null || !Double.isFinite(maxDistance)) return Optional.empty();
        double reach = Math.min(maxDistance, query.reach());
        var ray = worldRay(query.eye(), query.unitDirection(), reach);
        if (ray == null) return Optional.empty();
        var pick = new BodyPick(ray, reach, interactive);
        var trains = query.dimensionId().isBlank()
                ? consists.allConsists() : consists.consistsInDimension(query.dimensionId());
        for (var train : trains) {
            for (UUID carId : train.orderedCarriages()) {
                var space = consists.blockSpace(carId).orElse(null);
                var def = train.definition(carId);
                if (space != null && def != null) pick.live(train.trainId(), space, def);
            }
        }
        return Optional.ofNullable(pick.best);
    }

    /**
     * Picks snapshot cells with the same dimension, reach and occlusion rules as live carriages.
     */
    public static Optional<Hit> pickCarriages(
            Iterable<CarriageCandidate> candidates,
            Vec worldEye,
            Vec worldDirection,
            double maxDistance,
            String dimensionId,
            Predicate<BlockStateData> interactive) {
        var ray = worldRay(worldEye, worldDirection, maxDistance);
        if (candidates == null || ray == null) return Optional.empty();
        var pick = new BodyPick(ray, maxDistance, interactive);
        boolean filter = dimensionId != null && !dimensionId.isBlank();
        for (var candidate : candidates) {
            if (candidate == null || (filter && !candidate.isInDimension(dimensionId))) continue;
            var local = localRay(ray, candidate.worldPose());
            if (local == null) continue;
            var cells = candidate.cells();
            var hit = pickNearestCell(local, cells.keySet(), cells, pick.reach, interactive);
            pick.accept(candidate.trainId(), candidate.carriageId(), local, hit);
        }
        return Optional.ofNullable(pick.best);
    }

    /** Both live and interpolated carriages narrow one world ray. A solid blocker wins a distance tie. */
    private static final class BodyPick {
        final SurfaceRay world;
        final Predicate<BlockStateData> interactive;
        double reach;
        boolean found;
        Hit best;

        BodyPick(SurfaceRay world, double reach, Predicate<BlockStateData> interactive) {
            this.world = world;
            this.reach = reach;
            this.interactive = interactive;
        }

        void live(UUID trainId, CarriageBlockSpace space, CarriageDefinition definition) {
            var ray = localRay(world, space.worldPose());
            if (ray == null) return;
            AABB bounds = space.occupiedCellBounds().orElse(null);
            CellHit hit = null;
            if (bounds == null) {
                if (interactive != null) return;
                var envelope = definitionEnvelopeBounds(definition);
                if (envelope != null) hit = fallback(ray, ray.intersect(envelope, reach));
            } else {
                if (ray.intersect(bounds, reach) != null) {
                    var cells = space.cells();
                    hit = pickNearestCell(ray, cells.keySet(), cells, reach, interactive);
                }
                if (interactive == null) hit = pickBogeys(ray, space, definition, reach, hit);
            }
            accept(trainId, space.spaceId(), ray, hit);
        }

        void accept(UUID trainId, UUID carId, BoxRay ray, CellHit hit) {
            if (hit == null || hit.t > reach) return;
            boolean allowed = interactive == null || (hit.state != null && interactive.test(hit.state));
            if (found && hit.t == reach && (best == null || allowed)) return;
            Vec local = ray.point(hit.t);
            Vec point = world.origin().add(world.direction().scale(hit.t));
            if (!isFiniteVec(local) || !isFiniteVec(point)) return;
            found = true;
            reach = hit.t;
            best = allowed ? new Hit(Category.CARRIAGE_BODY, carId, trainId.toString(), hit.t, point, false,
                    new HitPayload(trainId, carId, hit.cell, hit.face, local)) : null;
        }
    }

    /** Shared exact cell raycast helper usable by client-side carriage preview pickers too. */
    public static Optional<HitPayload> raycastCarriageCells(UUID trainId, UUID carriageId, Pose worldPose,
                                                            Iterable<Cell> occupiedCells,
                                                            Vec worldEye, Vec worldUnitDir, double maxDistance) {
        if (trainId == null || carriageId == null || occupiedCells == null) return Optional.empty();
        BoxRay ray = localRay(worldRay(worldEye, worldUnitDir, maxDistance), worldPose);
        if (ray == null) return Optional.empty();
        var hit = pickNearestCell(ray, occupiedCells, null, maxDistance, null);
        if (hit == null) return Optional.empty();
        Vec point = ray.point(hit.t);
        if (!isFiniteVec(point)) return Optional.empty();
        return Optional.of(new HitPayload(trainId, carriageId, hit.cell, hit.face, point));
    }

    /**
     * Unified pure-client range-based carriage volume raycast using {@link CarriagePickVolumes#build(Map)}.
     * Transforms the world ray into carriage-local rigid space and returns the nearest valid hit with
     * its owning cell, struck face, carriage-local hit point, and {@link PickSubPart}.
     */
    public static Optional<HitPayload> raycastCarriageVolumes(
            UUID trainId,
            UUID carriageId,
            Pose worldPose,
            Map<Cell, BlockStateData> cells,
            Vec worldEye,
            Vec worldUnitDir,
            double maxDistance) {
        if (trainId == null || carriageId == null || cells == null || cells.isEmpty()) {
            return Optional.empty();
        }
        return raycastVolumes(
                trainId, carriageId, worldPose,
                CarriagePickVolumes.build(cells),
                worldEye, worldUnitDir, maxDistance);
    }

    /** Live carriage-local coupler pose supplied to {@link #raycastVolumes} for exact triangle-mesh clipping. */
    public record LiveCouplerPose(
            double floorOffset,
            float coverProgress,
            double armYawRadians,
            float rescueKnuckleProgress) {}

    @FunctionalInterface
    public interface CouplerPoseLookup {
        LiveCouplerPose resolve(Cell cell, BlockStateData state);
    }

    /**
     * Raycasts an explicit carriage-local {@link CarriagePickVolume} list in carriage-local rigid space,
     * honoring {@link CarriagePickVolume#occludesBehind()} so open/pass-through volumes never block
     * occluding targets behind them.
     */
    public static Optional<HitPayload> raycastVolumes(
            UUID trainId,
            UUID carriageId,
            Pose worldPose,
            List<CarriagePickVolume> volumes,
            Vec worldEye,
            Vec worldUnitDir,
            double maxDistance) {
        return raycastVolumes(trainId, carriageId, worldPose, volumes, null, null, worldEye, worldUnitDir, maxDistance);
    }

    /**
     * Unified carriage-local raycast combining {@link CarriagePickVolume} ranges with exact
     * {@link CouplerAdapterRules#clipRunningCarriage} triangle-mesh clipping for authored standalone
     * couplers (covers at body height, base &amp; swung arm + full adapter stack at {@code -floorOffset}).
     */
    public static Optional<HitPayload> raycastVolumes(
            UUID trainId,
            UUID carriageId,
            Pose worldPose,
            List<CarriagePickVolume> volumes,
            Map<Cell, BlockStateData> cells,
            CouplerPoseLookup couplerPoses,
            Vec worldEye,
            Vec worldUnitDir,
            double maxDistance) {
        if (trainId == null || carriageId == null || volumes == null || volumes.isEmpty()) return Optional.empty();
        var ray = localRay(worldRay(worldEye, worldUnitDir, maxDistance), worldPose);
        if (ray == null) return Optional.empty();
        var solid = new VolumePick(maxDistance);
        var passThrough = new VolumePick(maxDistance);
        Set<Cell> couplers = null;
        for (var volume : volumes) {
            if (volume == null) continue;
            Cell cell = volume.ownerCell();
            var state = cells == null ? null : cells.get(cell);
            if (couplerMesh(state) != null) {
                if (couplers == null) couplers = new LinkedHashSet<>();
                couplers.add(cell);
                continue;
            }
            if (!volume.occludesBehind() && solid.found()) continue;
            var pick = volume.occludesBehind() ? solid : passThrough;
            var box = volume.localBox();
            if (couplerPoses != null && state != null && state.blockId().isHexie()
                    && "articulated_seat".equals(state.blockId().path())) {
                var pose = couplerPoses.resolve(cell, state);
                if (pose != null) box = AabbCollisionSolver.translate(box, 0, -pose.floorOffset(), 0);
            }
            var hit = ray.intersect(box, pick.limit());
            if (hit != null) pick.add(hit.t(), cell, hit.face(), volume.subPart(), null);
        }
        if (couplers != null) {
            for (var cell : couplers) clipCoupler(ray, solid, cell, cells.get(cell), couplerPoses);
        }
        return (solid.found() ? solid : passThrough).result(trainId, carriageId, ray);
    }

    private static CouplerAdapterRules.CouplerSurfaceMesh couplerMesh(BlockStateData state) {
        return state != null && state.blockId().isHexie()
                ? CouplerAdapterRules.surfaceMeshForBlockPath(state.blockId().path()) : null;
    }

    private static void clipCoupler(BoxRay ray, VolumePick pick, Cell couplerCell,
                                    BlockStateData state, CouplerPoseLookup couplerPoses) {
        var mesh = couplerMesh(state);
        if (mesh == null) return;
        String path = state.blockId().path();
        Face facing = BlockStateData.parseHorizontalFace(state.propertyOrDefault("facing", "north"));
        LiveCouplerPose live = couplerPoses != null ? couplerPoses.resolve(couplerCell, state) : null;
        double floorOffset = live != null && Double.isFinite(live.floorOffset()) ? live.floorOffset() : 0.0;
        float coverProgress = live != null && Float.isFinite(live.coverProgress())
                ? live.coverProgress()
                : (state.booleanProperty("open", false) ? 1.0f : 0.0f);
        double armYaw = live != null && Double.isFinite(live.armYawRadians())
                ? live.armYawRadians()
                : restFacingYawRadians(facing);
        float rescueProgress = live != null && Float.isFinite(live.rescueKnuckleProgress())
                ? live.rescueKnuckleProgress()
                : 1.0f;
        CouplerCellData.AdapterRecord adapterStack = state.payloadAs(CouplerCellData.class)
                .flatMap(CouplerCellData::adapter).orElse(null);
        // Clip triangles at the actual obstruction. Padding this segment changes its interpolation.
        double limit = pick.nearest;
        var hit = CouplerAdapterRules.clipRunningCarriage(mesh, couplerCell, facing, floorOffset, coverProgress,
                armYaw, CouplerAdapterRules.baseModelForBlockPath(path), adapterStack, rescueProgress,
                ray.origin(), ray.point(limit));
        if (hit == null) return;
        double distance = hit.point().subtract(ray.origin()).dot(ray.direction());
        if (!Double.isFinite(distance) || distance < 0.0 || distance > limit) return;
        pick.add(distance, couplerCell, hit.face(), hit.pickPart(mesh.hasCovers()), hit.point());
    }

    private record VolumeHit(double t, Cell cell, Face face, PickSubPart part, Vec point, VolumeHit previous) {}

    /** Clip against the physical reach and retain the full tie interval for coincident sub-parts. */
    private static final class VolumePick {
        private static final double TOLERANCE = 1e-9;
        private final double reach;
        private double nearest;
        private VolumeHit hits;

        VolumePick(double reach) {
            this.reach = nearest = reach;
        }

        boolean found() { return hits != null; }

        double limit() { return Math.min(reach, nearest + TOLERANCE); }

        void add(double t, Cell cell, Face face, PickSubPart part, Vec point) {
            if (t + TOLERANCE < nearest) hits = null;
            nearest = Math.min(nearest, t);
            hits = new VolumeHit(t, cell, face, part, point, hits);
        }

        Optional<HitPayload> result(UUID trainId, UUID carId, BoxRay ray) {
            if (hits == null) return Optional.empty();
            VolumeHit best = hits;
            double limit = limit();
            for (var candidate = hits.previous; candidate != null; candidate = candidate.previous) {
                if (candidate.t <= limit && subPartPriority(candidate.part) >= subPartPriority(best.part)) {
                    best = candidate;
                }
            }
            Vec point = best.point == null ? ray.point(best.t) : best.point;
            if (!isFiniteVec(point)) return Optional.empty();
            return Optional.of(new HitPayload(trainId, carId, best.cell, best.face, point, best.part));
        }
    }

    private static double restFacingYawRadians(Face facing) {
        return switch (facing == null ? Face.NORTH : facing) {
            case EAST -> -Math.PI * 0.5;
            case SOUTH -> Math.PI;
            case WEST -> Math.PI * 0.5;
            default -> 0.0;
        };
    }

    private static int subPartPriority(PickSubPart subPart) {
        return switch (subPart) {
            case COUPLER_ADAPTER -> 5;
            case COUPLER_HEAD -> 4;
            case COUPLER_COVER, COUPLER_FLOOR -> 3;
            case ENDFACE_DOOR, DOOR_LEAF, CONSOLE, SEAT, SIGNAGE_SURFACE -> 2;
            case DEFAULT -> 1;
        };
    }

    /**
     * Returns world Euclidean distance from {@code worldEye} to {@code localHit} transformed by
     * {@code worldPose}, or {@link Double#POSITIVE_INFINITY} if any input is null or non-finite.
     */
    public static double distanceToLocalHit(Pose worldPose, Vec localHit, Vec worldEye) {
        if (!isFinitePose(worldPose) || !isFiniteVec(localHit) || !isFiniteVec(worldEye)) {
            return Double.POSITIVE_INFINITY;
        }
        Vec worldHit = worldPose.transform(localHit);
        if (!isFiniteVec(worldHit)) {
            return Double.POSITIVE_INFINITY;
        }
        double dist = worldHit.subtract(worldEye).length();
        return Double.isFinite(dist) ? dist : Double.POSITIVE_INFINITY;
    }

    private static CellHit pickNearestCell(BoxRay ray, Iterable<Cell> cells, Map<Cell, BlockStateData> states,
                                           double reach, Predicate<BlockStateData> interactive) {
        CellHit best = null;
        for (Cell cell : cells) {
            if (cell == null) continue;
            var hit = ray.intersect(cell, reach);
            if (hit == null) continue;
            var state = states == null ? null : states.get(cell);
            if (states != null && (state == null || state.isAir())) continue;
            if (best != null && hit.t() == reach
                    && (interactive == null || !interactive.test(best.state) || interactive.test(state))) continue;
            best = new CellHit(hit.t(), cell, hit.face(), state);
            reach = hit.t();
        }
        return best;
    }

    private static CellHit fallback(BoxRay ray, BoxHit hit) {
        if (hit == null) return null;
        var point = ray.point(hit.t());
        if (!isFiniteVec(point)) return null;
        var cell = new Cell((int) Math.floor(point.x()), (int) Math.floor(point.y()), (int) Math.floor(point.z()));
        return new CellHit(hit.t(), cell, hit.face(), null);
    }

    private static CellHit pickBogeys(BoxRay ray, CarriageBlockSpace space, CarriageDefinition def,
                                      double reach, CellHit cell) {
        var bogeys = def.effectiveBogeys();
        double limit = cell == null ? reach : cell.t;
        int mount = -1;
        BoxHit best = null;
        boolean hasBolsters = false;
        for (int i = 0; i < bogeys.size(); i++) {
            var bogey = bogeys.get(i);
            if (!bogey.geometry().hasWheels()) {
                hasBolsters = true;
                continue;
            }
            var hit = ray.intersect(bogeyBounds(bogey), limit);
            if (hit == null || (hit.t() == limit && (cell != null || best != null))) continue;
            mount = i;
            best = hit;
            limit = hit.t();
        }
        if (hasBolsters) {
            for (var attachment : space.allAttachments()) {
                if (!(attachment.payload() instanceof BogeyAttachmentPayload plate)
                        || !BuiltinBogeyModel.isArticulatedPlate(plate.bogey().bogeyTypeId())) continue;
                for (var part : CarriagePickVolumes.articulatedPlate(plate.anchorCell(), plate)) {
                    var hit = ray.intersect(part.localBox(), limit);
                    if (hit == null || (hit.t() == limit && (cell != null || best != null))) continue;
                    cell = new CellHit(hit.t(), part.ownerCell(), hit.face(), null);
                    best = null;
                    limit = hit.t();
                }
            }
        }
        if (best == null) return cell;
        for (var support : BogeySupportResolver.enumerateSupports(space)) {
            if (BogeySupportResolver.matchBogeyIndex(def, support).orElse(-1) == mount)
                return new CellHit(best.t(), support.mountCell(), best.face(), null);
        }
        return fallback(ray, best);
    }

    private static AABB definitionEnvelopeBounds(CarriageDefinition def) {
        double front = def.frontExtent();
        double rear = def.rearExtent();
        if (!Double.isFinite(front) || !Double.isFinite(rear) || front < 0.0 || rear < 0.0) {
            return null;
        }
        return new AABB(-1.6, 0.0, -front, 1.6, 3.8, rear);
    }

    /** Server-side body picks have no meshes. Include the outer wheels in both ray tests. */
    private static AABB bogeyBounds(BogeyDefinition bogey) {
        var p = bogey.mount().bodyPoint();
        var axles = bogey.geometry().axlePositions();
        double radius = bogey.geometry().wheelRadius();
        double length = Math.max(1.25, Math.max(-axles.get(0), axles.get(axles.size() - 1)) + radius);
        double depth = Math.max(0.9, BogeyTuning.RAIL_SURFACE_HEIGHT + radius);
        return new AABB(p.x() - 1.1, p.y() - depth, p.z() - length,
                p.x() + 1.1, p.y() + 0.5, p.z() + length);
    }

    private static boolean isFiniteVec(Vec v) {
        return v != null
                && Double.isFinite(v.x())
                && Double.isFinite(v.y())
                && Double.isFinite(v.z());
    }

    private static boolean isFiniteQuat(Quat q) {
        if (q == null) return false;
        if (!Double.isFinite(q.x()) || !Double.isFinite(q.y())
                || !Double.isFinite(q.z()) || !Double.isFinite(q.w())) {
            return false;
        }
        double norm = Math.hypot(Math.hypot(q.x(), q.y()), Math.hypot(q.z(), q.w()));
        return norm > PARALLEL_EPSILON && Double.isFinite(norm);
    }

    private static boolean isFinitePose(Pose pose) {
        return pose != null && isFiniteVec(pose.position()) && isFiniteQuat(pose.rotation());
    }

    private static Vec normalizeFiniteDirection(Vec dir) {
        if (!isFiniteVec(dir)) return null;
        double len = dir.length();
        if (!(len > PARALLEL_EPSILON) || !Double.isFinite(len)) return null;
        if (Math.abs(len - 1.0) <= UNIT_TOLERANCE) return dir;
        Vec unit = dir.scale(1.0 / len);
        return isFiniteVec(unit) ? unit : null;
    }

    private static SurfaceRay worldRay(Vec eye, Vec direction, double reach) {
        if (!isFiniteVec(eye) || !Double.isFinite(reach) || reach < 0.0) return null;
        Vec unit = normalizeFiniteDirection(direction);
        return unit == null ? null : new SurfaceRay(eye, unit);
    }

    private static BoxRay localRay(SurfaceRay world, Pose pose) {
        if (world == null || !isFinitePose(pose)) return null;
        var local = world.local(pose);
        if (!isFiniteVec(local.origin()) || !isFiniteVec(local.direction())) return null;
        return new BoxRay(local.origin(), local.direction());
    }
}
