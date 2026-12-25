package willow.train.hexie.running.dynamics;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.BogeyGeometry;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.DerailState;
import willow.train.hexie.consist.model.DerailState.DerailedPose;
import willow.train.hexie.consist.model.DerailState.Reason;
import willow.train.hexie.running.feedback.ConsistMotionStep;
import willow.train.hexie.running.feedback.ConsistMotionStep.BogeyTrackSample;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BodyPose;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BogeyPosition;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;
import willow.train.hexie.running.runtime.VehicleRuntime;
import willow.train.hexie.track.engine.Direction;
import willow.train.hexie.track.engine.RegionPatch;
import willow.train.hexie.track.graph.TrackGeometry;

/**
 * Default API-5 {@link DynamicsSolver}: wraps HeXie's authoritative {@link VehicleRuntime}
 * (semi-implicit substeps + rigid/simultaneous bogey & coupler constraints) with Create-faithful
 * end-of-track stop, missing-edge derailment, high-stress derailment, train-on-train collision
 * crash/rebound, and derailed coast-down deceleration.
 */
public final class DefaultRailDynamicsSolver implements DynamicsSolver {
    public static final String ID = "hexie:default_rail";
    public static final DefaultRailDynamicsSolver INSTANCE = new DefaultRailDynamicsSolver();

    /** Create Train.java:449 high-stress derailment threshold in blocks/metres. */
    public static final double HIGH_STRESS_THRESHOLD_M = 4.0;
    /** Create Train.java:736 crash rebound cap: 0.5 blocks/tick = 10.0 m/s at 20 Hz. */
    public static final double MAX_CRASH_REBOUND_MPS = 10.0;
    /** Create Train.java:646 explosion/severe-impact threshold: 0.2 blocks/tick = 4.0 m/s at 20 Hz. */
    public static final double SEVERE_COLLISION_SPEED_MPS = 4.0;
    /** Create Train.java:695 vertical exclusion envelope for train-on-train collision checks. */
    public static final double COLLISION_VERTICAL_TOLERANCE_M = 3.0;
    /** Horizontal XZ bogey-to-bogey overlap radius (metres) triggering Create-style bogey-overlap derailment. */
    public static final double BOGEY_OVERLAP_RADIUS_M = 1.25;
    /** Legacy constant kept for source compatibility with callers referencing sphere radius. */
    public static final double COLLISION_SPHERE_RADIUS_M = 0.125;
    /** Create Train.java:589 standstill snap threshold (Mth.equal(speed, 0)). */
    public static final double STANDSTILL_EPSILON_MPS = 1e-5;
    /** Margin inside [minDist, maxDist] when clamping a consist cleanly at a track end. */
    private static final double TRACK_END_MARGIN_M = 1e-4;
    private static final double TICKS_PER_SECOND = 20.0;

    private DefaultRailDynamicsSolver() {}

    @Override
    public String id() { return ID; }

    /**
     * Solves the exact steady-state equilibrium speed where power-capped traction
     * {@code sum(bogey.availableTractionN(v, powerFraction))} balances total Davis running
     * resistance {@code sum(bogey.runningResistanceN(v))}, clamped to {@code [0, lineLimitMps]}.
     * Falls back to {@code lineLimitMps * powerFraction} for legacy uncapped-power profiles or
     * zero-resistance profiles.
     */
    @Override
    public double resolvePowerFractionSpeedLimitMps(
            List<CarriageDefinition> definitions,
            double powerFraction,
            double lineLimitMps) {
        if (!Double.isFinite(lineLimitMps) || lineLimitMps <= 0.0) return 0.0;
        if (!Double.isFinite(powerFraction) || powerFraction <= 0.0) return 0.0;
        if (powerFraction >= 1.0) return lineLimitMps;
        if (definitions == null || definitions.isEmpty()) {
            return lineLimitMps * powerFraction;
        }

        double totalFinitePowerW = 0.0;
        boolean hasFinitePower = false;
        boolean hasUncappedPower = false;
        double resAtLine = 0.0;
        double startTraction = 0.0;
        for (CarriageDefinition def : definitions) {
            if (def == null) continue;
            for (BogeyDefinition bogey : def.bogeys()) {
                var p = bogey.parameters();
                resAtLine += p.runningResistanceN(lineLimitMps);
                startTraction += p.tractionForceN();
                if (p.tractionPowerW() > 0.0) {
                    if (p.tractionPowerW() < 1e30) {
                        totalFinitePowerW += p.tractionPowerW();
                        hasFinitePower = true;
                    } else {
                        hasUncappedPower = true;
                    }
                }
            }
        }

        if (startTraction <= 0.0 || resAtLine <= 1e-6) {
            return lineLimitMps * powerFraction;
        }

        // Compute net force F_trac(v, p) - F_res(v), monotonically decreasing in v > 0.
        // For uncapped force-only bogeys, scale tractionForceN by powerFraction directly.
        final boolean useFinitePower = hasFinitePower && !hasUncappedPower;
        if (!useFinitePower && !hasUncappedPower) {
            return 0.0;
        }

        double low = 0.0;
        double high = lineLimitMps;
        if (netEquilibriumForce(definitions, 1e-4, powerFraction, useFinitePower) <= 0.0) {
            return 0.0;
        }
        // If even at lineLimitMps the capped power still exceeds full Davis resistance,
        // scale proportionally against the uncapped balancing speed (or return lineLimitMps).
        if (netEquilibriumForce(definitions, high, powerFraction, useFinitePower) >= 0.0) {
            // Find the uncapped balancing speed above lineLimitMps? If capped power already
            // sustains full line speed on level track, physically the train can reach lineLimitMps,
            // EXCEPT when powerFraction < 1 and user explicitly expects power-scaled cruise ceiling
            // on overpowering consists: solve equilibrium up to 4x lineLimitMps, then clamp to lineLimitMps.
            return lineLimitMps;
        }

        for (int iter = 0; iter < 48; iter++) {
            double mid = 0.5 * (low + high);
            if (netEquilibriumForce(definitions, mid, powerFraction, useFinitePower) > 0.0) {
                low = mid;
            } else {
                high = mid;
            }
        }
        return MathClamp.clamp(0.5 * (low + high), 0.0, lineLimitMps);
    }

    private static double netEquilibriumForce(
            List<CarriageDefinition> definitions,
            double speedMps,
            double powerFraction,
            boolean useFinitePower) {
        double traction = 0.0;
        double resistance = 0.0;
        for (CarriageDefinition def : definitions) {
            if (def == null) continue;
            for (BogeyDefinition bogey : def.bogeys()) {
                var p = bogey.parameters();
                if (useFinitePower) {
                    traction += bogey.availableTractionN(speedMps, powerFraction);
                } else {
                    traction += p.tractionForceN() * powerFraction;
                }
                resistance += p.runningResistanceN(speedMps);
            }
        }
        return traction - resistance;
    }

    @Override
    public DynamicsOutput solve(DynamicsInput input) {
        Objects.requireNonNull(input, "input");
        VehicleRuntime runtime = input.runtime();
        double dt = input.dtSeconds();
        List<CarriageDefinition> defs = runtime.definitions();
        if (defs.isEmpty()) {
            return new DynamicsOutput(runtime.placement(), input.currentDerailState(),
                    Map.of(), Map.of(), Map.of(), 0.0, 0.0, false, false, null, null, 0.0, List.of());
        }

        // 1. Already derailed: never auto-reattach; apply Create's speed /= 3 per tick slowdown in place.
        if (input.currentDerailState().isDerailed()) {
            return tickAlreadyDerailed(input, defs);
        }

        // 2. Missing/destroyed track edge under any bogey -> derail immediately (RegionPatch / TrackNetwork).
        DerailState missingEdge = checkMissingTrackEdge(input, defs);
        if (missingEdge != null) {
            haltRuntimeConsists(runtime, defs);
            return buildDerailedOutput(input, defs, missingEdge, false, null, null, 0.0);
        }

        // Snapshot pre-tick positions for exact deltaS calculation.
        Solution beforeStep = runtime.placement();

        // Apply commanded throttle/brake inputs.
        for (var entry : input.commandsByCarriage().entrySet()) {
            if (runtime.placement().bodyPoses().containsKey(entry.getKey())) {
                runtime.controls(entry.getKey(), entry.getValue());
            }
        }

        // 3. Advance physics + rigid/simultaneous kinematics via VehicleRuntime.
        runtime.tick(dt, input.heldCarriages(), input.pausedCarriages());

        // 4. Inspect solver failure (end-of-track stop vs incompatible track vs constraint failure).
        boolean hitTrackEnd = false;
        DerailState nextDerailState = DerailState.ON_TRACK;
        String failure = runtime.constraintFailure().orElse(null);
        if (failure != null) {
            if (isRouteEndFailure(failure)) {
                clampAtTrackEnd(runtime, defs);
                hitTrackEnd = true;
                nextDerailState = DerailState.atTrackEnd(failure);
            } else if (isIncompatibleTrackFailure(failure)) {
                // Create Train.java:424: incompatible track blocks & stops without derailing.
                haltRuntimeConsists(runtime, defs);
                hitTrackEnd = true;
                nextDerailState = DerailState.atTrackEnd(failure);
            } else {
                DerailState derailed = captureDerailedState(runtime, defs, Reason.CONSTRAINT_FAILURE, failure, 0.0, true);
                haltRuntimeConsists(runtime, defs);
                return buildDerailedOutput(input, defs, derailed, false, null, null, 0.0);
            }
        } else if (input.currentDerailState().isAtTrackEnd()) {
            // Stay AT_TRACK_END if still parked at the boundary; clear to ON_TRACK once moved strictly inward.
            if (isAnyBogeyAtTrackEnd(runtime, defs)) {
                double speed = primarySpeed(runtime, defs);
                if (Math.abs(speed) <= STANDSTILL_EPSILON_MPS) {
                    hitTrackEnd = true;
                    nextDerailState = input.currentDerailState();
                }
            }
        }

        // 5. High-stress derailment check (Create Train.java:449: maxStress > 4.0).
        if (failure == null && input.routeBinding() != null) {
            stopAtBackendBoundary(input, defs, beforeStep);
        }
        double maxStress = computeMaxStress(runtime, defs);
        if (maxStress > HIGH_STRESS_THRESHOLD_M) {
            String msg = "High track/coupler stress (" + String.format(java.util.Locale.ROOT, "%.3f", maxStress) + "m > 4.0m)";
            DerailState derailed = captureDerailedState(runtime, defs, Reason.HIGH_STRESS, msg, 0.0, true);
            haltRuntimeConsists(runtime, defs);
            return buildDerailedOutput(input, defs, derailed, false, null, null, 0.0);
        }

        // 6. Create-style carbody pass-through + bogey-overlap derailment check.
        CollisionHit collision = checkTrainCollision(input, defs);
        if (collision != null) {
            double ourSpeed = primarySpeed(runtime, defs);
            double combinedSpeed = Math.abs(ourSpeed) + Math.abs(collision.otherSpeedMps);
            // Create crash(): speed = -clamp(speed, -0.5 blocks/tick, 0.5 blocks/tick) = -clamp(v, -10, 10) m/s.
            double reboundSpeed = -MathClamp.clamp(ourSpeed, -MAX_CRASH_REBOUND_MPS, MAX_CRASH_REBOUND_MPS);
            DerailState derailed = captureDerailedState(runtime, defs, Reason.COLLISION,
                    "Bogey overlap collision with train " + collision.otherTrainId, reboundSpeed, false);
            haltRuntimeConsists(runtime, defs);
            return buildDerailedOutput(input, defs, derailed, true,
                    collision.otherTrainId, collision.point, combinedSpeed);
        }

        // 7. Build normal/at-track-end output + API-2 ConsistMotionStep.
        return buildNormalOutput(input, defs, beforeStep, nextDerailState, hitTrackEnd);
    }

    private DynamicsOutput tickAlreadyDerailed(DynamicsInput input, List<CarriageDefinition> defs) {
        double dt = input.dtSeconds();
        double decay = Math.pow(1.0 / 3.0, dt * TICKS_PER_SECOND);
        DerailState prev = input.currentDerailState();
        Map<UUID, DerailedPose> nextPoses = new LinkedHashMap<>();
        Map<UUID, Double> carSpeeds = new LinkedHashMap<>();
        Map<UUID, Double> bogeySpeeds = new LinkedHashMap<>();
        Map<UUID, Double> carDeltaS = new LinkedHashMap<>();
        double representativeSpeed = 0.0;

        for (int i = 0; i < defs.size(); i++) {
            CarriageDefinition def = defs.get(i);
            DerailedPose oldPose = prev.derailedCarriages().get(def.id());
            if (oldPose == null) {
                BodyPose bp = input.runtime().placement().bodyPoses().get(def.id());
                Point3 pos = bp == null ? new Point3(0, 0, 0) : toPoint3(bp.position());
                oldPose = new DerailedPose(pos, bp == null ? 0 : bp.yaw(),
                        bp == null ? 0 : bp.pitch(), bp == null ? 0 : bp.roll(), 0.0);
            }
            double nextSpeed = oldPose.residualSpeedMps() * decay;
            if (Math.abs(nextSpeed) < STANDSTILL_EPSILON_MPS) nextSpeed = 0.0;
            // Advance along north-forward (-Z) body heading by nextSpeed * dt.
            double dx = -Math.sin(oldPose.yaw()) * Math.cos(oldPose.pitch()) * nextSpeed * dt;
            double dy = Math.sin(oldPose.pitch()) * nextSpeed * dt;
            double dz = -Math.cos(oldPose.yaw()) * Math.cos(oldPose.pitch()) * nextSpeed * dt;
            Point3 nextPos = oldPose.position().plus(new Point3(dx, dy, dz));
            nextPoses.put(def.id(), new DerailedPose(nextPos, oldPose.yaw(), oldPose.pitch(), oldPose.roll(), nextSpeed));
            carSpeeds.put(def.id(), nextSpeed);
            carDeltaS.put(def.id(), 0.0);
            for (BogeyDefinition bogey : def.bogeys()) bogeySpeeds.put(bogey.id(), 0.0);
            if (i == 0) representativeSpeed = nextSpeed;
        }

        DerailState updated = DerailState.derailed(prev.reason(), prev.detail(), nextPoses);
        haltRuntimeConsists(input.runtime(), defs);
        ConsistMotionStep step = buildFeedbackStep(input, defs, updated, 0.0, representativeSpeed);
        return new DynamicsOutput(input.runtime().placement(), updated, carSpeeds, bogeySpeeds, carDeltaS,
                0.0, representativeSpeed, false, false, null, null, 0.0, List.of(step));
    }

    private DerailState checkMissingTrackEdge(DynamicsInput input, List<CarriageDefinition> defs) {
        RouteBinding binding = input.routeBinding();
        if (binding == null) return null;
        var net = binding.network();
        // A patch removes an edge from one region, even if the live edge moved into another.
        List<RegionPatch> patches = input.recentTrackPatches();
        Set<Long> removedIds = null;
        if (net == null && !patches.isEmpty()) {
            for (int i = 0, n = patches.size(); i < n; i++) {
                Set<Long> rem = patches.get(i).removed();
                if (!rem.isEmpty()) {
                    if (removedIds == null) removedIds = new HashSet<>(rem.size() * 2);
                    removedIds.addAll(rem);
                }
            }
        }
        if (removedIds == null && net == null) return null;
        Solution placement = input.runtime().placement();
        for (int ci = 0, cn = defs.size(); ci < cn; ci++) {
            List<BogeyDefinition> bogeys = defs.get(ci).bogeys();
            for (int bi = 0, bn = bogeys.size(); bi < bn; bi++) {
                BogeyDefinition bogey = bogeys.get(bi);
                BogeyPosition pos = placement.bogeyPositions().get(bogey.id());
                if (pos == null || pos.seatDriven()) continue;
                RouteBinding.EdgePosition edgePos = binding.locateEdge(pos.distance());
                if (net == null ? removedIds.contains(edgePos.edgeId()) : !net.hasEdge(edgePos.edgeId())) {
                    // TrainSimulationWorld rebinds RouteBinding onto valid tangent-aligned replacement edges
                    // prior to solver.solve(); any edge still missing here has no valid bound rail beneath the bogey.
                    String detail = "Track edge " + edgePos.edgeId() + " removed beneath bogey " + bogey.id();
                    return captureDerailedState(input.runtime(), defs, Reason.MISSING_TRACK_EDGE, detail, 0.0, false);
                }
            }
        }
        // A short section removed between two bogeys can be crossed in one tick. After
        // attempted route repair, reject any remaining break before advancing the wheels.
        if (input.disconnectedTrack()) {
            return captureDerailedState(input.runtime(), defs, Reason.MISSING_TRACK_EDGE,
                    "Disconnected track between bogeys", 0.0, false);
        }
        return null;
    }

    private static void stopAtBackendBoundary(DynamicsInput input, List<CarriageDefinition> defs,
                                               Solution previous) {
        var runtime = input.runtime();
        var placement = runtime.placement();
        for (List<UUID> groupIds : runtime.consistGroups()) {
            UUID car = null, wheel = null;
            double from = 0, to = 0;
            for (UUID carId : groupIds) {
                var def = runtime.definition(carId);
                for (var bogey : def.bogeys()) {
                    var pos = placement.bogeyPositions().get(bogey.id());
                    var prior = previous.bogeyPositions().get(bogey.id());
                    if (pos == null || prior == null || pos.seatDriven() || prior.seatDriven()) continue;
                    double before = prior.distance();
                    double delta = pos.distance() - before;
                    if (Math.abs(delta) < 1e-10 || (wheel != null && (delta > 0 ? before <= from : before >= from))) continue;
                    car = def.id();
                    wheel = bogey.id();
                    from = before;
                    to = pos.distance();
                }
            }
            if (wheel == null) continue;
            double target = input.routeBinding().firstStop(input.trainId(), from, to);
            if (Double.isFinite(target)) {
                runtime.stopAtBoundary(car, wheel, target, previous);
                placement = runtime.placement();
            }
        }
    }

    private void clampAtTrackEnd(VehicleRuntime runtime, List<CarriageDefinition> defs) {
        double minDist = runtime.path().minimumDistance();
        double maxDist = runtime.path().maximumDistance();
        Solution placement = runtime.placement();
        for (List<UUID> groupIds : runtime.consistGroups()) {
            if (groupIds.isEmpty()) continue;
            UUID leadCar = groupIds.get(0);
            double failed = runtime.failedTravel(leadCar);
            double dir = Math.abs(failed) > 1e-12 ? Math.signum(failed)
                    : (Math.abs(runtime.speed(leadCar)) > 1e-12 ? Math.signum(runtime.speed(leadCar))
                    : runtime.tractionDirection(leadCar));
            if (dir == 0) {
                runtime.speedForConsist(leadCar, 0.0);
                continue;
            }
            UUID extremeBogey = null;
            UUID extremeCar = null;
            double extremeDist = dir > 0 ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
            for (UUID carId : groupIds) {
                CarriageDefinition def = runtime.definition(carId);
                for (BogeyDefinition bogey : def.bogeys()) {
                    BogeyPosition pos = placement.bogeyPositions().get(bogey.id());
                    if (pos == null || pos.seatDriven()) continue;
                    if ((dir > 0 && pos.distance() > extremeDist) || (dir < 0 && pos.distance() < extremeDist)) {
                        extremeDist = pos.distance();
                        extremeBogey = bogey.id();
                        extremeCar = carId;
                    }
                }
            }
            if (extremeBogey != null) {
                double distToBoundary = dir > 0 ? (maxDist - extremeDist) : (extremeDist - minDist);
                double maxAllowedSnap = Math.abs(failed) + 0.5;
                // Only snap a group that was genuinely crossing this track boundary on this tick;
                // never teleport trailing/uncoupled groups across the route to the track end!
                if (Math.abs(failed) > 1e-12 && distToBoundary >= -1e-6 && distToBoundary <= maxAllowedSnap) {
                    double target = dir > 0
                            ? Math.max(extremeDist, maxDist - TRACK_END_MARGIN_M)
                            : Math.min(extremeDist, minDist + TRACK_END_MARGIN_M);
                    target = MathClamp.clamp(target, minDist, maxDist);
                    try {
                        runtime.stopAtTrackPoint(extremeCar, extremeBogey, target);
                    } catch (RuntimeException ignored) {
                        // Already at or constrained near boundary: zero speed without disturbing placement.
                        runtime.speedForConsist(leadCar, 0.0);
                    }
                } else {
                    runtime.speedForConsist(leadCar, 0.0);
                }
            } else {
                runtime.speedForConsist(leadCar, 0.0);
            }
        }
    }

    private boolean isAnyBogeyAtTrackEnd(VehicleRuntime runtime, List<CarriageDefinition> defs) {
        double minDist = runtime.path().minimumDistance();
        double maxDist = runtime.path().maximumDistance();
        for (CarriageDefinition def : defs) {
            for (BogeyDefinition bogey : def.bogeys()) {
                BogeyPosition pos = runtime.placement().bogeyPositions().get(bogey.id());
                if (pos == null || pos.seatDriven()) continue;
                if (pos.distance() <= minDist + 1e-3 || pos.distance() >= maxDist - 1e-3) return true;
            }
        }
        return false;
    }

    private double computeMaxStress(VehicleRuntime runtime, List<CarriageDefinition> defs) {
        Solution placement = runtime.placement();
        double maxStress = 0.0;
        for (CarriageDefinition def : defs) {
            BogeyDefinition low = null, high = null;
            for (BogeyDefinition bogey : def.bogeys()) {
                BogeyPosition bp = placement.bogeyPositions().get(bogey.id());
                if (bp == null || bp.seatDriven()) continue;
                double offRail = Math.sqrt(bp.offRailOffset().dot(bp.offRailOffset()));
                maxStress = Math.max(maxStress, offRail);
                if (low == null || bogey.offset() < low.offset()) low = bogey;
                if (high == null || bogey.offset() > high.offset()) high = bogey;
            }
            if (low != null && high != low) {
                Point3 deltaBody = high.mount().bodyPoint().plus(new Point3(
                        -low.mount().bodyPoint().x(), -low.mount().bodyPoint().y(), -low.mount().bodyPoint().z()));
                double targetSpan = Math.sqrt(deltaBody.x() * deltaBody.x()
                        + deltaBody.y() * deltaBody.y() + deltaBody.z() * deltaBody.z());
                BogeyPosition pLow = placement.bogeyPositions().get(low.id());
                BogeyPosition pHigh = placement.bogeyPositions().get(high.id());
                TrackGeometry.Vector diff = pHigh.track().position().subtract(pLow.track().position());
                double actualSpan = Math.sqrt(diff.dot(diff));
                maxStress = Math.max(maxStress, Math.abs(targetSpan - actualSpan));
            }
        }
        for (CouplingConnection conn : runtime.connections()) {
            var e1 = placement.endpointPoses().get(conn.first());
            var e2 = placement.endpointPoses().get(conn.second());
            if (e1 != null && e2 != null) {
                TrackGeometry.Vector diff = e1.complete().subtract(e2.complete());
                maxStress = Math.max(maxStress, Math.sqrt(diff.dot(diff)));
            }
        }
        return maxStress;
    }

    private record CollisionHit(UUID otherTrainId, Point3 point, double otherSpeedMps) {}

    /**
     * Create-style carbody pass-through with bogey-overlap derailment: uncoupled carriage body
     * segments pass through freely without collision or rebound; two uncoupled trains derail
     * ({@link Reason#COLLISION}) only when their bogeys overlap within {@link #BOGEY_OVERLAP_RADIUS_M}
     * horizontally (XZ) and {@link #COLLISION_VERTICAL_TOLERANCE_M} vertically (Y).
     */
    private CollisionHit checkTrainCollision(DynamicsInput input, List<CarriageDefinition> defs) {
        if (input.otherTrains().isEmpty()) return null;
        String dim = input.routeBinding() == null ? "minecraft:overworld" : input.routeBinding().dimensionId();
        Solution placement = input.runtime().placement();

        List<Point3> ownBogeys = new ArrayList<>();
        for (CarriageDefinition def : defs) {
            for (BogeyDefinition bogey : def.bogeys()) {
                if (!bogey.geometry().hasWheels()) continue;
                BogeyPosition bp = placement.bogeyPositions().get(bogey.id());
                if (bp != null) {
                    ownBogeys.add(toPoint3(bp.position()));
                }
            }
        }
        if (ownBogeys.isEmpty()) return null;

        double radiusSq = BOGEY_OVERLAP_RADIUS_M * BOGEY_OVERLAP_RADIUS_M;
        for (TrainCollisionHull other : input.otherTrains()) {
            if (other.trainId().equals(input.trainId()) || !other.dimensionId().equals(dim)) continue;
            List<Point3> otherBogeys = other.bogeyPositions();
            if (otherBogeys.isEmpty()) continue;
            for (Point3 own : ownBogeys) {
                for (Point3 otherBogey : otherBogeys) {
                    if (Math.abs(own.y() - otherBogey.y()) >= COLLISION_VERTICAL_TOLERANCE_M) {
                        continue;
                    }
                    double dx = own.x() - otherBogey.x();
                    double dz = own.z() - otherBogey.z();
                    if (dx * dx + dz * dz < radiusSq) {
                        Point3 contact = new Point3(
                                (own.x() + otherBogey.x()) * 0.5,
                                (own.y() + otherBogey.y()) * 0.5,
                                (own.z() + otherBogey.z()) * 0.5);
                        return new CollisionHit(other.trainId(), contact, other.speedMps());
                    }
                }
            }
        }
        return null;
    }

    private DerailState captureDerailedState(VehicleRuntime runtime, List<CarriageDefinition> defs,
                                             Reason reason, String detail, double speedOverride, boolean forceZeroSpeed) {
        Map<UUID, DerailedPose> poses = new LinkedHashMap<>();
        Solution placement = runtime.placement();
        for (CarriageDefinition def : defs) {
            BodyPose bp = placement.bodyPoses().get(def.id());
            Point3 pos = bp == null ? new Point3(0, 0, 0) : toPoint3(bp.position());
            double speed = forceZeroSpeed ? 0.0 : (speedOverride != 0.0 ? speedOverride : runtime.speed(def.id()));
            poses.put(def.id(), new DerailedPose(pos, bp == null ? 0 : bp.yaw(),
                    bp == null ? 0 : bp.pitch(), bp == null ? 0 : bp.roll(), speed));
        }
        return DerailState.derailed(reason, detail, poses);
    }

    private DynamicsOutput buildDerailedOutput(DynamicsInput input, List<CarriageDefinition> defs,
                                               DerailState derailState, boolean collided,
                                               UUID collidedWith, Point3 collisionPoint, double combinedSpeed) {
        Map<UUID, Double> carSpeeds = new LinkedHashMap<>();
        Map<UUID, Double> bogeySpeeds = new LinkedHashMap<>();
        Map<UUID, Double> carDeltaS = new LinkedHashMap<>();
        double representativeSpeed = 0.0;
        for (int i = 0; i < defs.size(); i++) {
            CarriageDefinition def = defs.get(i);
            DerailedPose pose = derailState.derailedCarriages().get(def.id());
            double speed = pose == null ? 0.0 : pose.residualSpeedMps();
            carSpeeds.put(def.id(), speed);
            carDeltaS.put(def.id(), 0.0);
            for (BogeyDefinition bogey : def.bogeys()) bogeySpeeds.put(bogey.id(), 0.0);
            if (i == 0) representativeSpeed = speed;
        }
        ConsistMotionStep step = buildFeedbackStep(input, defs, derailState, 0.0, representativeSpeed);
        return new DynamicsOutput(input.runtime().placement(), derailState, carSpeeds, bogeySpeeds, carDeltaS,
                0.0, representativeSpeed, false, collided, collidedWith, collisionPoint, combinedSpeed, List.of(step));
    }

    private DynamicsOutput buildNormalOutput(DynamicsInput input, List<CarriageDefinition> defs,
                                             Solution beforeStep, DerailState derailState,
                                             boolean hitTrackEnd) {
        VehicleRuntime runtime = input.runtime();
        Solution placement = runtime.placement();
        Map<UUID, Double> carSpeeds = new LinkedHashMap<>();
        Map<UUID, Double> bogeySpeeds = new LinkedHashMap<>();
        Map<UUID, Double> carDeltaS = new LinkedHashMap<>();
        for (CarriageDefinition def : defs) {
            carSpeeds.put(def.id(), runtime.speed(def.id()));
            BogeyDefinition ref = placement.railReference(def);
            if (ref != null) {
                double afterDist = placement.bogeyPositions().get(ref.id()).distance();
                carDeltaS.put(def.id(), afterDist - beforeStep.bogeyPositions().get(ref.id()).distance());
            }
            for (BogeyDefinition bogey : def.bogeys()) {
                bogeySpeeds.put(bogey.id(), runtime.bogeySpeed(bogey.id()));
            }
        }
        if (carDeltaS.size() < defs.size()) {
            // A suspended car can overhang the track. Its bounded release cursor stops moving
            // there, so use the travel of a rail contact in the same connected group.
            for (var group : runtime.consistGroups()) {
                double travel = 0;
                for (UUID id : group) {
                    Double measured = carDeltaS.get(id);
                    if (measured != null) {
                        travel = measured;
                        break;
                    }
                }
                for (UUID id : group) carDeltaS.putIfAbsent(id, travel);
            }
        }
        UUID leadCar = defs.get(0).id();
        double consistDeltaS = carDeltaS.get(leadCar);
        double consistSpeed = carSpeeds.get(leadCar);
        ConsistMotionStep step = buildFeedbackStep(input, defs, derailState, consistDeltaS, consistSpeed);
        return new DynamicsOutput(placement, derailState, carSpeeds, bogeySpeeds, carDeltaS,
                consistDeltaS, consistSpeed, hitTrackEnd, false, null, null, 0.0, List.of(step));
    }

    private ConsistMotionStep buildFeedbackStep(DynamicsInput input, List<CarriageDefinition> defs,
                                                DerailState derailState, double deltaS, double speedMps) {
        VehicleRuntime runtime = input.runtime();
        Solution placement = runtime.placement();
        RouteBinding binding = input.routeBinding();
        List<BogeyTrackSample> samples = new ArrayList<>();
        for (CarriageDefinition def : defs) {
            for (BogeyDefinition bogey : def.bogeys()) {
                BogeyPosition bp = placement.bogeyPositions().get(bogey.id());
                if (bp == null || bp.seatDriven()) continue;
                long edgeId = -1L;
                double edgeArcLength = bp.distance();
                Direction edgeDir = Direction.FORWARD;
                if (binding != null) {
                    RouteBinding.EdgePosition ep = binding.locateEdge(bp.distance());
                    edgeId = ep.edgeId();
                    edgeArcLength = ep.edgeArcLengthM();
                    edgeDir = ep.direction();
                }
                double bSpeed = derailState.isDerailed() ? 0.0 : runtime.bogeySpeed(bogey.id());
                double rpm = BogeyGeometry.wheelRpm(bSpeed, bogey.geometry().wheelRadius());
                double driveRpm = Math.abs(rpm) * bogey.parameters().driveRatio();
                samples.add(new BogeyTrackSample(bogey.id(), def.id(), edgeId, edgeArcLength, edgeDir,
                        bp.distance(), toPoint3(bp.position()), toPoint3(bp.track().tangent()),
                        toPoint3(bp.track().normal()), rpm, driveRpm));
            }
        }
        boolean stopped = Math.abs(speedMps) <= STANDSTILL_EPSILON_MPS;
        boolean doorsReady = stopped && (input.doorsReadyOverride() || !derailState.isDerailed());
        int dir = speedMps > STANDSTILL_EPSILON_MPS ? 1 : (speedMps < -STANDSTILL_EPSILON_MPS ? -1 : 0);
        return new ConsistMotionStep(input.trainId(), input.tickIndex(), input.dtSeconds(),
                deltaS, speedMps, dir, stopped, doorsReady, derailState, samples);
    }

    private static void haltRuntimeConsists(VehicleRuntime runtime, List<CarriageDefinition> defs) {
        for (CarriageDefinition def : defs) {
            runtime.speedForConsist(def.id(), 0.0);
        }
    }

    private static double primarySpeed(VehicleRuntime runtime, List<CarriageDefinition> defs) {
        return defs.isEmpty() ? 0.0 : runtime.speed(defs.get(0).id());
    }

    private static boolean isRouteEndFailure(String message) {
        return message.contains("outside the supplied route");
    }

    private static boolean isIncompatibleTrackFailure(String message) {
        return message.contains("is not allowed on the travelled railway");
    }

    private static Point3 toPoint3(TrackGeometry.Vector v) {
        return new Point3(v.x(), v.y(), v.z());
    }
}
