package willow.train.hexie.consist;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import willow.train.hexie.base.picking.CarriagePickVolume;
import willow.train.hexie.base.picking.PickSubPart;
import willow.train.hexie.base.picking.PickableTarget;
import willow.train.hexie.base.picking.SurfaceRay;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.spatial.model.AABB;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Pose;
import willow.train.hexie.base.spatial.model.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.carbody.CouplerAdapterRules;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistTopology;
import willow.train.hexie.consist.sync.CarriageBlockSpace;
import willow.train.hexie.running.bogey.BogeySupportResolver;
import willow.train.hexie.running.bogey.BogeyTuning;

/**
 * Z0 {@link PickableTarget} ({@link Category#CARRIAGE_BODY}) raycasting live carriages managed by
 * {@link ConsistManager} in carriage-local oriented space (works identically for {@code ON_TRACK},
 * {@code AT_TRACK_END}, and {@code DERAILED} carriages), returning exact cell &amp; face hits.
 *
 * <p>Preserves verbatim rigid inverse-ray nearest-hit reach narrowing from {@code CarriageBlockPicker}:
 * every world ray is transformed into each carriage's local rigid frame via {@link SurfaceRay#local(Pose)},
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

    private record BoxHit(double t, Face face) {}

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
     * Raycasts live consists with verbatim {@code CarriageBlockPicker} rigid inverse-ray nearest-hit
     * reach narrowing, strict {@link Query#dimensionId()} filtering, finite-coordinate ray safety,
     * and optional obstruction-aware {@code interactive} filtering.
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
        if (query == null) return Optional.empty();
        if (!Double.isFinite(maxDistance) || maxDistance < 0.0) return Optional.empty();
        if (!Double.isFinite(query.reach()) || query.reach() < 0.0) return Optional.empty();
        if (!isFiniteVec(query.eye())) return Optional.empty();
        Vec unitDir = normalizeFiniteDirection(query.unitDirection());
        if (unitDir == null) return Optional.empty();

        double reach = Math.min(maxDistance, query.reach());
        String queryDim = query.dimensionId();
        boolean filterDimension = queryDim != null && !queryDim.isBlank();
        SurfaceRay worldRay = new SurfaceRay(query.eye(), unitDir);

        boolean hasAnyHit = false;
        Hit best = null;
        for (ConsistTopology topology : consists.allConsists()) {
            if (topology == null) continue;
            if (filterDimension && !topology.isInDimension(queryDim)) continue;
            for (UUID carId : topology.orderedCarriages()) {
                CarriageBlockSpace space = consists.blockSpace(carId).orElse(null);
                CarriageDefinition def = topology.definition(carId);
                if (space == null || def == null) continue;

                Pose pose = space.worldPose();
                if (!isFinitePose(pose)) continue;

                SurfaceRay localRay = worldRay.local(pose);
                Vec localOrigin = localRay.origin();
                Vec localDir = localRay.direction();
                if (!isFiniteVec(localOrigin) || !isFiniteVec(localDir)) continue;

                Map<Cell, BlockStateData> cellMap = space.cells();
                AABB localBounds = computeNonAirBounds(cellMap);
                boolean hasCells = localBounds != null;
                if (!hasCells) {
                    if (interactive != null) continue;
                    localBounds = definitionEnvelopeBounds(def);
                    if (localBounds == null) continue;
                } else if (interactive == null) {
                    localBounds = expandBoundsWithBogeyMounts(localBounds, def);
                }

                BoxHit broadHit = intersectRayAabbWithFace(
                        localOrigin.x(), localOrigin.y(), localOrigin.z(),
                        localDir.x(), localDir.y(), localDir.z(),
                        localBounds.minX(), localBounds.minY(), localBounds.minZ(),
                        localBounds.maxX(), localBounds.maxY(), localBounds.maxZ(),
                        reach);
                if (broadHit == null) continue;
                if (hasAnyHit && broadHit.t() > reach) continue;
                if (hasAnyHit && broadHit.t() == reach && (interactive == null || best == null)) continue;

                double hitT;
                Face hitFace;
                Cell hitCell;
                BlockStateData hitState;
                if (hasCells) {
                    boolean strictMaxT = hasAnyHit && (interactive == null || best == null);
                    CellHit cellHit = pickNearestCell(localOrigin, localDir, cellMap, reach, strictMaxT, interactive);
                    MountHit bogeyHit = null;
                    if (interactive == null) {
                        double bogeyMaxT = cellHit != null ? cellHit.t() : reach;
                        bogeyHit = pickNearestBogeyMount(localOrigin, localDir, def, bogeyMaxT);
                    }
                    if (bogeyHit != null && (cellHit == null || bogeyHit.hit().t() < cellHit.t())) {
                        hitT = bogeyHit.hit().t();
                        hitFace = bogeyHit.hit().face();
                        Vec bogeyLocal = localOrigin.add(localDir.scale(hitT));
                        if (!isFiniteVec(bogeyLocal)) continue;
                        hitCell = new Cell(
                                (int) Math.floor(bogeyLocal.x()),
                                (int) Math.floor(bogeyLocal.y()),
                                (int) Math.floor(bogeyLocal.z()));
                        for (var support : BogeySupportResolver.enumerateSupports(space)) {
                            if (BogeySupportResolver.matchBogeyIndex(def, support).orElse(-1) == bogeyHit.index()) {
                                hitCell = support.mountCell();
                                break;
                            }
                        }
                        hitState = null;
                    } else if (cellHit != null) {
                        hitT = cellHit.t();
                        hitFace = cellHit.face();
                        hitCell = cellHit.cell();
                        hitState = cellHit.state();
                    } else {
                        continue;
                    }
                } else {
                    hitT = broadHit.t();
                    hitFace = broadHit.face();
                    Vec fallbackLocal = localOrigin.add(localDir.scale(hitT));
                    if (!isFiniteVec(fallbackLocal)) continue;
                    hitCell = new Cell(
                            (int) Math.floor(fallbackLocal.x()),
                            (int) Math.floor(fallbackLocal.y()),
                            (int) Math.floor(fallbackLocal.z()));
                    hitState = null;
                }

                boolean isInteractive = interactive == null || (hitState != null && interactive.test(hitState));
                boolean winsByDistance = hasAnyHit ? (hitT < reach) : (hitT <= reach);
                boolean occludesOnTie = hasAnyHit && hitT == reach && best != null && !isInteractive;
                if (!winsByDistance && !occludesOnTie) continue;

                Vec localHit = localOrigin.add(localDir.scale(hitT));
                Vec worldHit = query.eye().add(unitDir.scale(hitT));
                if (!isFiniteVec(localHit) || !isFiniteVec(worldHit)) continue;

                hasAnyHit = true;
                reach = hitT;
                if (isInteractive) {
                    best = new Hit(
                            Category.CARRIAGE_BODY,
                            carId,
                            topology.trainId().toString(),
                            hitT,
                            worldHit,
                            false,
                            new HitPayload(topology.trainId(), carId, hitCell, hitFace, localHit));
                } else {
                    best = null;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * Pure-Java 1:1 equivalent of {@code CarriageBlockPicker#pick}: performs rigid inverse-ray picking
     * across candidate carriages with progressive nearest-hit reach narrowing, strict optional
     * {@code dimensionId} filtering, finite-coordinate ray safety, and optional obstruction-aware
     * {@code interactive} filtering.
     */
    public static Optional<Hit> pickCarriages(
            Iterable<CarriageCandidate> candidates,
            Vec worldEye,
            Vec worldDirection,
            double maxDistance,
            String dimensionId,
            Predicate<BlockStateData> interactive) {
        if (candidates == null) return Optional.empty();
        if (!isFiniteVec(worldEye) || !Double.isFinite(maxDistance) || maxDistance < 0.0) {
            return Optional.empty();
        }
        Vec unitDir = normalizeFiniteDirection(worldDirection);
        if (unitDir == null) return Optional.empty();

        double reach = maxDistance;
        boolean filterDimension = dimensionId != null && !dimensionId.isBlank();
        SurfaceRay worldRay = new SurfaceRay(worldEye, unitDir);

        boolean hasAnyHit = false;
        Hit best = null;
        for (CarriageCandidate candidate : candidates) {
            if (candidate == null) continue;
            if (filterDimension && !candidate.isInDimension(dimensionId)) continue;
            Pose pose = candidate.worldPose();
            if (!isFinitePose(pose)) continue;

            Map<Cell, BlockStateData> cellMap = candidate.cells();
            AABB localBounds = computeNonAirBounds(cellMap);
            if (localBounds == null) continue;

            SurfaceRay localRay = worldRay.local(pose);
            Vec localOrigin = localRay.origin();
            Vec localDir = localRay.direction();
            if (!isFiniteVec(localOrigin) || !isFiniteVec(localDir)) continue;

            BoxHit broadHit = intersectRayAabbWithFace(
                    localOrigin.x(), localOrigin.y(), localOrigin.z(),
                    localDir.x(), localDir.y(), localDir.z(),
                    localBounds.minX(), localBounds.minY(), localBounds.minZ(),
                    localBounds.maxX(), localBounds.maxY(), localBounds.maxZ(),
                    reach);
            if (broadHit == null) continue;
            if (hasAnyHit && broadHit.t() > reach) continue;
            if (hasAnyHit && broadHit.t() == reach && (interactive == null || best == null)) continue;

            boolean strictMaxT = hasAnyHit && (interactive == null || best == null);
            CellHit cellHit = pickNearestCell(localOrigin, localDir, cellMap, reach, strictMaxT, interactive);
            if (cellHit == null) continue;

            double hitT = cellHit.t();
            boolean isInteractive = interactive == null || interactive.test(cellHit.state());
            boolean winsByDistance = hasAnyHit ? (hitT < reach) : (hitT <= reach);
            boolean occludesOnTie = hasAnyHit && hitT == reach && best != null && !isInteractive;
            if (!winsByDistance && !occludesOnTie) continue;

            Vec localHit = localOrigin.add(localDir.scale(hitT));
            Vec worldHit = worldEye.add(unitDir.scale(hitT));
            if (!isFiniteVec(localHit) || !isFiniteVec(worldHit)) continue;

            hasAnyHit = true;
            reach = hitT;
            if (isInteractive) {
                best = new Hit(
                        Category.CARRIAGE_BODY,
                        candidate.carriageId(),
                        candidate.trainId().toString(),
                        hitT,
                        worldHit,
                        false,
                        new HitPayload(candidate.trainId(), candidate.carriageId(),
                                cellHit.cell(), cellHit.face(), localHit));
            } else {
                best = null;
            }
        }
        return Optional.ofNullable(best);
    }

    /** Shared exact cell raycast helper usable by client-side carriage preview pickers too. */
    public static Optional<HitPayload> raycastCarriageCells(UUID trainId, UUID carriageId, Pose worldPose,
                                                            Iterable<Cell> occupiedCells,
                                                            Vec worldEye, Vec worldUnitDir, double maxDistance) {
        if (trainId == null || carriageId == null || occupiedCells == null) return Optional.empty();
        if (!isFinitePose(worldPose) || !isFiniteVec(worldEye)
                || !Double.isFinite(maxDistance) || maxDistance < 0.0) {
            return Optional.empty();
        }
        Vec unitDir = normalizeFiniteDirection(worldUnitDir);
        if (unitDir == null) return Optional.empty();

        SurfaceRay localRay = new SurfaceRay(worldEye, unitDir).local(worldPose);
        Vec localOrigin = localRay.origin();
        Vec localDir = localRay.direction();
        if (!isFiniteVec(localOrigin) || !isFiniteVec(localDir)) return Optional.empty();

        double ox = localOrigin.x(), oy = localOrigin.y(), oz = localOrigin.z();
        double dx = localDir.x(), dy = localDir.y(), dz = localDir.z();
        double bestT = maxDistance;
        Cell bestCell = null;
        Face bestFace = Face.UP;
        for (Cell c : occupiedCells) {
            if (c == null) continue;
            BoxHit ch = intersectRayAabbWithFace(
                    ox, oy, oz, dx, dy, dz,
                    c.x(), c.y(), c.z(),
                    c.x() + 1.0, c.y() + 1.0, c.z() + 1.0,
                    bestT);
            if (ch == null) continue;
            if (bestCell == null ? ch.t() <= bestT : ch.t() < bestT) {
                bestT = ch.t();
                bestCell = c;
                bestFace = ch.face();
            }
        }
        if (bestCell == null) return Optional.empty();
        Vec localHit = localOrigin.add(localDir.scale(bestT));
        if (!isFiniteVec(localHit)) return Optional.empty();
        return Optional.of(new HitPayload(trainId, carriageId, bestCell, bestFace, localHit));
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
        if (trainId == null || carriageId == null || volumes == null || volumes.isEmpty()) {
            return Optional.empty();
        }
        if (!isFinitePose(worldPose) || !isFiniteVec(worldEye)
                || !Double.isFinite(maxDistance) || maxDistance < 0.0) {
            return Optional.empty();
        }
        Vec unitDir = normalizeFiniteDirection(worldUnitDir);
        if (unitDir == null) return Optional.empty();

        SurfaceRay localRay = new SurfaceRay(worldEye, unitDir).local(worldPose);
        Vec localOrigin = localRay.origin();
        Vec localDir = localRay.direction();
        if (!isFiniteVec(localOrigin) || !isFiniteVec(localDir)) return Optional.empty();

        double ox = localOrigin.x(), oy = localOrigin.y(), oz = localOrigin.z();
        double dx = localDir.x(), dy = localDir.y(), dz = localDir.z();

        double bestOccludingT = maxDistance;
        Cell bestOccludingCell = null;
        PickSubPart bestOccludingSubPart = PickSubPart.DEFAULT;
        Face bestOccludingFace = Face.UP;
        Vec bestOccludingPoint = null;

        double bestPassThroughT = maxDistance;
        CarriagePickVolume bestPassThroughVol = null;
        Face bestPassThroughFace = Face.UP;

        java.util.HashSet<Cell> exactCouplerCells = null;

        for (CarriagePickVolume vol : volumes) {
            if (vol == null) continue;
            if (cells != null) {
                BlockStateData ownerState = cells.get(vol.ownerCell());
                if (ownerState != null && ownerState.blockId().isHexie()
                        && CouplerAdapterRules.surfaceMeshForBlockPath(ownerState.blockId().path()) != null) {
                    if (exactCouplerCells == null) {
                        exactCouplerCells = new java.util.HashSet<>(4);
                    }
                    exactCouplerCells.add(vol.ownerCell());
                    continue;
                }
            }
            AABB b = vol.localBox();
            double limitT = vol.occludesBehind()
                    ? bestOccludingT
                    : (bestOccludingCell != null ? bestOccludingT : bestPassThroughT);
            BoxHit ch = intersectRayAabbWithFace(
                    ox, oy, oz, dx, dy, dz,
                    b.minX(), b.minY(), b.minZ(),
                    b.maxX(), b.maxY(), b.maxZ(),
                    limitT);
            if (ch == null) continue;
            if (vol.occludesBehind()) {
                if (isBetterSubPartHit(ch.t(), vol.subPart(), bestOccludingT, bestOccludingCell != null ? bestOccludingSubPart : null)) {
                    bestOccludingT = ch.t();
                    bestOccludingCell = vol.ownerCell();
                    bestOccludingSubPart = vol.subPart();
                    bestOccludingFace = ch.face();
                    bestOccludingPoint = null;
                }
            } else {
                if (isBetterVolumeHit(ch.t(), vol, bestPassThroughT, bestPassThroughVol)) {
                    bestPassThroughT = ch.t();
                    bestPassThroughVol = vol;
                    bestPassThroughFace = ch.face();
                }
            }
        }

        if (exactCouplerCells != null) {
            for (Cell couplerCell : exactCouplerCells) {
                BlockStateData state = cells.get(couplerCell);
                if (state == null || !state.blockId().isHexie()) continue;
                String path = state.blockId().path();
                CouplerAdapterRules.CouplerSurfaceMesh mesh = CouplerAdapterRules.surfaceMeshForBlockPath(path);
                if (mesh == null) continue;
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
                Vec localEnd = localOrigin.add(localDir.scale(bestOccludingT));
                CouplerAdapterRules.HitClassification hit = CouplerAdapterRules.clipRunningCarriage(
                        mesh, couplerCell, facing, floorOffset, coverProgress, armYaw,
                        CouplerAdapterRules.baseModelForBlockPath(path), adapterStack, rescueProgress,
                        localOrigin, localEnd);
                if (hit == null) continue;
                double hitT = hit.point().subtract(localOrigin).dot(localDir);
                if (!Double.isFinite(hitT) || hitT < 0.0 || hitT > bestOccludingT) continue;
                PickSubPart hitPart = hit.pickPart(mesh.hasCovers());
                if (isBetterSubPartHit(hitT, hitPart, bestOccludingT, bestOccludingCell != null ? bestOccludingSubPart : null)) {
                    bestOccludingT = hitT;
                    bestOccludingCell = couplerCell;
                    bestOccludingSubPart = hitPart;
                    bestOccludingFace = hit.face();
                    bestOccludingPoint = hit.point();
                }
            }
        }

        if (bestOccludingCell != null) {
            Vec localHit = bestOccludingPoint != null ? bestOccludingPoint : localOrigin.add(localDir.scale(bestOccludingT));
            if (!isFiniteVec(localHit)) return Optional.empty();
            return Optional.of(new HitPayload(
                    trainId, carriageId, bestOccludingCell, bestOccludingFace, localHit, bestOccludingSubPart));
        }
        if (bestPassThroughVol != null) {
            Vec localHit = localOrigin.add(localDir.scale(bestPassThroughT));
            if (!isFiniteVec(localHit)) return Optional.empty();
            return Optional.of(new HitPayload(
                    trainId, carriageId, bestPassThroughVol.ownerCell(), bestPassThroughFace, localHit, bestPassThroughVol.subPart()));
        }
        return Optional.empty();
    }

    private static double restFacingYawRadians(Face facing) {
        return switch (facing == null ? Face.NORTH : facing) {
            case EAST -> -Math.PI * 0.5;
            case SOUTH -> Math.PI;
            case WEST -> Math.PI * 0.5;
            default -> 0.0;
        };
    }

    private static boolean isBetterSubPartHit(
            double candidateT,
            PickSubPart candidatePart,
            double currentBestT,
            PickSubPart currentBestPart) {
        if (currentBestPart == null) {
            return candidateT <= currentBestT;
        }
        if (candidateT < currentBestT - 1e-9) {
            return true;
        }
        if (Math.abs(candidateT - currentBestT) <= 1e-9) {
            return subPartPriority(candidatePart) > subPartPriority(currentBestPart);
        }
        return false;
    }

    private static boolean isBetterVolumeHit(
            double candidateT,
            CarriagePickVolume candidate,
            double currentBestT,
            CarriagePickVolume currentBest) {
        if (currentBest == null) {
            return candidateT <= currentBestT;
        }
        if (candidateT < currentBestT - 1e-9) {
            return true;
        }
        if (Math.abs(candidateT - currentBestT) <= 1e-9) {
            return subPartPriority(candidate.subPart()) > subPartPriority(currentBest.subPart());
        }
        return false;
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

    private static CellHit pickNearestCell(
            Vec localOrigin,
            Vec localDir,
            Map<Cell, BlockStateData> cellMap,
            double maxT,
            boolean strictMaxT,
            Predicate<BlockStateData> interactive) {
        double ox = localOrigin.x(), oy = localOrigin.y(), oz = localOrigin.z();
        double dx = localDir.x(), dy = localDir.y(), dz = localDir.z();
        double bestT = maxT;
        CellHit best = null;
        for (Map.Entry<Cell, BlockStateData> entry : cellMap.entrySet()) {
            Cell c = entry.getKey();
            BlockStateData state = entry.getValue();
            if (c == null || state == null || state.isAir()) continue;
            BoxHit ch = intersectRayAabbWithFace(
                    ox, oy, oz, dx, dy, dz,
                    c.x(), c.y(), c.z(),
                    c.x() + 1.0, c.y() + 1.0, c.z() + 1.0,
                    bestT);
            if (ch == null) continue;
            double t = ch.t();
            if (best == null) {
                if (strictMaxT ? !(t < bestT) : !(t <= bestT)) continue;
                bestT = t;
                best = new CellHit(t, c, ch.face(), state);
            } else if (t < bestT) {
                bestT = t;
                best = new CellHit(t, c, ch.face(), state);
            } else if (t == bestT && interactive != null
                    && interactive.test(best.state()) && !interactive.test(state)) {
                best = new CellHit(t, c, ch.face(), state);
            }
        }
        return best;
    }

    private static AABB computeNonAirBounds(Map<Cell, BlockStateData> cellMap) {
        if (cellMap == null || cellMap.isEmpty()) return null;
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        boolean found = false;
        for (Map.Entry<Cell, BlockStateData> entry : cellMap.entrySet()) {
            Cell c = entry.getKey();
            BlockStateData state = entry.getValue();
            if (c == null || state == null || state.isAir()) continue;
            found = true;
            if (c.x() < minX) minX = c.x();
            if (c.y() < minY) minY = c.y();
            if (c.z() < minZ) minZ = c.z();
            if (c.x() + 1.0 > maxX) maxX = c.x() + 1.0;
            if (c.y() + 1.0 > maxY) maxY = c.y() + 1.0;
            if (c.z() + 1.0 > maxZ) maxZ = c.z() + 1.0;
        }
        return found ? new AABB(minX, minY, minZ, maxX, maxY, maxZ) : null;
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

    private static AABB expandBoundsWithBogeyMounts(AABB base, CarriageDefinition def) {
        double minX = base.minX(), minY = base.minY(), minZ = base.minZ();
        double maxX = base.maxX(), maxY = base.maxY(), maxZ = base.maxZ();
        for (var bogey : def.effectiveBogeys()) {
            var box = bogeyBounds(bogey);
            minX = Math.min(minX, box.minX());
            minY = Math.min(minY, box.minY());
            minZ = Math.min(minZ, box.minZ());
            maxX = Math.max(maxX, box.maxX());
            maxY = Math.max(maxY, box.maxY());
            maxZ = Math.max(maxZ, box.maxZ());
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    private record MountHit(int index, BoxHit hit) {}

    private static MountHit pickNearestBogeyMount(Vec localOrigin, Vec localDir, CarriageDefinition def, double maxT) {
        var bogeys = def.effectiveBogeys();
        double ox = localOrigin.x(), oy = localOrigin.y(), oz = localOrigin.z();
        double dx = localDir.x(), dy = localDir.y(), dz = localDir.z();
        double bestT = maxT;
        MountHit best = null;
        for (int i = 0; i < bogeys.size(); i++) {
            var box = bogeyBounds(bogeys.get(i));
            BoxHit ch = intersectRayAabbWithFace(
                    ox, oy, oz, dx, dy, dz,
                    box.minX(), box.minY(), box.minZ(),
                    box.maxX(), box.maxY(), box.maxZ(),
                    bestT);
            if (ch != null && ch.t() < bestT) {
                bestT = ch.t();
                best = new MountHit(i, ch);
            }
        }
        return best;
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

    private static BoxHit intersectRayAabbWithFace(
            double ox, double oy, double oz,
            double dx, double dy, double dz,
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            double maxT) {
        double tEnter = Double.NEGATIVE_INFINITY;
        double tExit = Double.POSITIVE_INFINITY;
        int enterAxis = -1;
        boolean enterPositive = false;

        // X slab (axis 0: min = WEST, max = EAST)
        if (Math.abs(dx) < PARALLEL_EPSILON) {
            if (ox < minX || ox > maxX) return null;
        } else {
            double inv = 1.0 / dx;
            double t1 = (minX - ox) * inv;
            double t2 = (maxX - ox) * inv;
            if (!Double.isFinite(t1) || !Double.isFinite(t2)) return null;
            boolean enteringMax = false;
            if (t1 > t2) {
                double tmp = t1;
                t1 = t2;
                t2 = tmp;
                enteringMax = true;
            }
            if (t1 > tEnter) {
                tEnter = t1;
                enterAxis = 0;
                enterPositive = enteringMax;
            }
            if (t2 < tExit) {
                tExit = t2;
            }
            if (tEnter > tExit) return null;
        }

        // Y slab (axis 1: min = DOWN, max = UP)
        if (Math.abs(dy) < PARALLEL_EPSILON) {
            if (oy < minY || oy > maxY) return null;
        } else {
            double inv = 1.0 / dy;
            double t1 = (minY - oy) * inv;
            double t2 = (maxY - oy) * inv;
            if (!Double.isFinite(t1) || !Double.isFinite(t2)) return null;
            boolean enteringMax = false;
            if (t1 > t2) {
                double tmp = t1;
                t1 = t2;
                t2 = tmp;
                enteringMax = true;
            }
            if (t1 > tEnter) {
                tEnter = t1;
                enterAxis = 1;
                enterPositive = enteringMax;
            }
            if (t2 < tExit) {
                tExit = t2;
            }
            if (tEnter > tExit) return null;
        }

        // Z slab (axis 2: min = NORTH, max = SOUTH)
        if (Math.abs(dz) < PARALLEL_EPSILON) {
            if (oz < minZ || oz > maxZ) return null;
        } else {
            double inv = 1.0 / dz;
            double t1 = (minZ - oz) * inv;
            double t2 = (maxZ - oz) * inv;
            if (!Double.isFinite(t1) || !Double.isFinite(t2)) return null;
            boolean enteringMax = false;
            if (t1 > t2) {
                double tmp = t1;
                t1 = t2;
                t2 = tmp;
                enteringMax = true;
            }
            if (t1 > tEnter) {
                tEnter = t1;
                enterAxis = 2;
                enterPositive = enteringMax;
            }
            if (t2 < tExit) {
                tExit = t2;
            }
            if (tEnter > tExit) return null;
        }

        if (tExit < 0.0) return null;
        if (tEnter < 0.0 && tExit == 0.0) return null;
        double hitT = Math.max(0.0, tEnter);
        if (!Double.isFinite(hitT) || hitT > maxT) return null;

        Face face;
        if (tEnter >= 0.0 && enterAxis >= 0) {
            face = switch (enterAxis) {
                case 0 -> enterPositive ? Face.EAST : Face.WEST;
                case 1 -> enterPositive ? Face.UP : Face.DOWN;
                default -> enterPositive ? Face.SOUTH : Face.NORTH;
            };
        } else {
            face = faceOpposingDirection(dx, dy, dz);
        }
        return new BoxHit(hitT, face);
    }

    private static Face faceOpposingDirection(double dx, double dy, double dz) {
        double ax = Math.abs(dx);
        double ay = Math.abs(dy);
        double az = Math.abs(dz);
        if (ax >= ay && ax >= az) {
            return dx > 0.0 ? Face.WEST : Face.EAST;
        }
        if (ay >= az) {
            return dy > 0.0 ? Face.DOWN : Face.UP;
        }
        return dz > 0.0 ? Face.NORTH : Face.SOUTH;
    }
}
