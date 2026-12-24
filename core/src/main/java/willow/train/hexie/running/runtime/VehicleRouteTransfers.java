package willow.train.hexie.running.runtime;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.DoubleUnaryOperator;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.CouplingApproach;
import willow.train.hexie.consist.model.TrainCommand;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;
import willow.train.hexie.running.runtime.VehicleRuntime.Car;
import willow.train.hexie.running.runtime.VehicleRuntime.Checkpoint;
import willow.train.hexie.running.runtime.VehicleRuntime.CouplingControlReset;
import willow.train.hexie.running.runtime.VehicleRuntime.SavedCarriage;
import willow.train.hexie.track.graph.TrackGeometry;
import willow.train.hexie.track.graph.TrackPath;

final class VehicleRouteTransfers {
    private final VehicleRuntime runtime;

    VehicleRouteTransfers(VehicleRuntime runtime) {
        this.runtime = runtime;
    }

    VehicleRuntime rebind(TrackPath target, double distanceOffset) {
        VehicleRuntime.finite(distanceOffset, "route coordinate offset");
        var shiftedCars = runtime.cars.values().stream().map(car -> new SavedCarriage(car.definition,
                car.distance + distanceOffset, car.speed, car.controls)).toList();
        var shiftedBogeys = new LinkedHashMap<UUID, VehicleConstraintSolver.BogeyPosition>();
        runtime.placement.bogeyPositions().forEach((id, p) -> shiftedBogeys.put(id, new VehicleConstraintSolver.BogeyPosition(
                p.distance() + distanceOffset, p.lateral(), p.vertical(), p.track(), p.pivot(), p.attachment(),
                p.position(), p.suspensionLateral(), p.offRailOffset(), p.seatDriven())));
        var rebound = VehicleRuntime.restore(new Checkpoint(shiftedCars, runtime.connections, runtime.approaches,
                new Solution(runtime.placement.bodyPoses(), shiftedBogeys, runtime.placement.endpointPoses()),
                runtime.bogeySpeeds, mapDistances(runtime.motionDistances, distance -> distance + distanceOffset)), target);
        return inherit(rebound);
    }

    VehicleRuntime remapRoute(TrackPath target, DoubleUnaryOperator mapDistance) {
        Objects.requireNonNull(mapDistance);
        var updated = VehicleRuntime.restoreSavedState(runtime.checkpoint(), target);
        var proposed = new LinkedHashMap<UUID, Double>();
        runtime.placement.bogeyPositions().forEach((id, support) -> {
            // A linked plate has no old rail coordinate to map. Its seat supplies
            // the new cursor during the solve, even outside the retained route.
            if (support.seatDriven()) {
                proposed.put(id, support.distance());
                return;
            }
            double mapped = mapDistance.applyAsDouble(support.distance());
            target.sample(mapped);
            proposed.put(id, mapped);
        });
        var remapped = updated.solver.solve(updated.definitions(), updated.connections,
                proposed, updated.pins(proposed), null);
        if (!remapped.brokenConnections().isEmpty()) {
            throw new VehicleConstraintSolver.ConstraintFailure("Coupling broke during route remap");
        }
        updated.commit(remapped);
        return inherit(updated);
    }

    static VehicleRuntime merge(TrackPath target, Checkpoint first, double firstOffset,
                                Checkpoint second, double secondOffset, boolean reverseSecond) {
        Objects.requireNonNull(target);
        Objects.requireNonNull(first);
        Objects.requireNonNull(second);
        VehicleRuntime.finite(firstOffset, "first route offset");
        VehicleRuntime.finite(secondOffset, "second route offset");
        VehicleRuntime.restoreSavedState(first, target);
        VehicleRuntime.restoreSavedState(second, target);
        Checkpoint a = remapCheckpoint(first, target, firstOffset, false);
        Checkpoint b = remapCheckpoint(second, target, secondOffset, reverseSecond);
        var carriages = new ArrayList<>(a.carriages());
        carriages.addAll(b.carriages());
        var links = new ArrayList<>(a.connections());
        links.addAll(b.connections());
        var pending = new ArrayList<>(a.approaches());
        pending.addAll(b.approaches());
        var bodies = new LinkedHashMap<>(a.placement().bodyPoses());
        bodies.putAll(b.placement().bodyPoses());
        var bogeys = new LinkedHashMap<>(a.placement().bogeyPositions());
        bogeys.putAll(b.placement().bogeyPositions());
        var endpoints = new LinkedHashMap<>(a.placement().endpointPoses());
        endpoints.putAll(b.placement().endpointPoses());
        var speeds = new LinkedHashMap<>(a.bogeySpeeds());
        speeds.putAll(b.bogeySpeeds());
        var cursors = new LinkedHashMap<>(a.motionDistances());
        cursors.putAll(b.motionDistances());
        return VehicleRuntime.restore(new Checkpoint(carriages, links, pending,
                new Solution(bodies, bogeys, endpoints), speeds, cursors), target);
    }

    private static Checkpoint remapCheckpoint(Checkpoint source, TrackPath target, double offset, boolean reverse) {
        double sign = reverse ? -1 : 1;
        double min = target.minimumDistance();
        double max = target.maximumDistance();
        DoubleUnaryOperator mapDistance = distance -> {
            double mapped = sign * distance + offset;
            // Absorb endpoint roundoff only. Real overruns must still fail route validation.
            double bounded = MathClamp.clamp(mapped, min, max);
            return Math.abs(mapped - bounded) <= VehicleRuntime.EPSILON ? bounded : mapped;
        };
        var carriages = new ArrayList<SavedCarriage>();
        for (SavedCarriage saved : source.carriages()) {
            CarriageDefinition definition = reverse
                    ? VehicleRuntimeConsistOps.flipDefinition180(saved.definition()) : saved.definition();
            var controls = new LinkedHashMap<UUID, TrainCommand>();
            saved.controls().forEach((id, control) -> controls.put(id, reverse
                    ? new TrainCommand(-control.throttle(), control.brake()) : control));
            carriages.add(new SavedCarriage(definition, mapDistance.applyAsDouble(saved.distance()),
                    sign * saved.speed(), controls));
        }
        var bodies = new LinkedHashMap<UUID, VehicleConstraintSolver.BodyPose>();
        source.placement().bodyPoses().forEach((id, pose) -> bodies.put(id, reverse
                ? new VehicleConstraintSolver.BodyPose(pose.position(), pose.yaw() + Math.PI, -pose.pitch(), -pose.roll())
                : pose));
        var bogeys = new LinkedHashMap<UUID, VehicleConstraintSolver.BogeyPosition>();
        source.placement().bogeyPositions().forEach((id, support) -> {
            var sample = support.track();
            if (reverse) {
                sample = TrackGeometry.Sample.restoreNormalized(sample.position(), sample.tangent().scale(-1),
                        sample.normal(), -sample.cantRadians());
            }
            bogeys.put(id, new VehicleConstraintSolver.BogeyPosition(mapDistance.applyAsDouble(support.distance()),
                    sign * support.lateral(), support.vertical(), sample, support.pivot(), support.attachment(),
                    support.position(), sign * support.suspensionLateral(), support.offRailOffset(), support.seatDriven()));
        });
        var speeds = new LinkedHashMap<UUID, Double>();
        source.bogeySpeeds().forEach((id, speed) -> speeds.put(id, sign * speed));
        return new Checkpoint(carriages, source.connections(), source.approaches(),
                new Solution(bodies, bogeys, source.placement().endpointPoses()), speeds,
                mapDistances(source.motionDistances(), mapDistance), source.legacyCouplerAxes());
    }

    VehicleRuntime rebase(TrackPath target, Map<UUID, Double> carriageDistances, boolean stop) {
        return rebase(target, carriageDistances, stop ? 0.0 : null, stop);
    }

    VehicleRuntime rebase(TrackPath target, Map<UUID, Double> carriageDistances, double speed) {
        VehicleRuntime.finite(speed, "relocation speed");
        return rebase(target, carriageDistances, speed, true);
    }

    static VehicleRuntime relocateCheckpoint(Checkpoint source, TrackPath target,
                                             Map<UUID, Double> carriageDistances) {
        Objects.requireNonNull(carriageDistances);
        VehicleRuntime.restoreSavedState(source, target);
        var selected = VehicleRuntime.subsetCheckpoint(source, carriageDistances.keySet());
        return VehicleRuntime.restoreSavedState(selected, target).rebase(target, carriageDistances, true);
    }

    private VehicleRuntime rebase(TrackPath target, Map<UUID, Double> carriageDistances,
                                  Double speedOverride, boolean clearControls) {
        Objects.requireNonNull(carriageDistances);
        if (!carriageDistances.keySet().equals(runtime.cars.keySet())) {
            throw new IllegalArgumentException("Rebase requires a distance for every carriage in the route domain");
        }
        var moved = new VehicleRuntime(target);
        var proposed = new LinkedHashMap<UUID, Double>();
        for (Car car : runtime.cars.values()) {
            double distance = Objects.requireNonNull(carriageDistances.get(car.definition.id()));
            double speed = speedOverride == null ? car.speed : speedOverride;
            moved.installCarriage(car.definition, distance, speed);
            if (!clearControls) moved.car(car.definition.id()).controls.putAll(car.controls);
            for (BogeyDefinition bogey : car.definition.bogeys()) {
                double cursor = distance + bogey.offset() + bogey.mount().trackPivot().z();
                if (!runtime.placement.bogeyPositions().get(bogey.id()).seatDriven()) target.sample(cursor);
                proposed.put(bogey.id(), cursor);
                moved.bogeySpeeds.put(bogey.id(), speedOverride == null ? runtime.bogeySpeeds.get(bogey.id()) : speed);
            }
        }
        moved.installConnections(runtime.connections);
        var rebased = moved.solver.solve(moved.definitions(), moved.connections, proposed, moved.pins(proposed), null);
        if (!rebased.brokenConnections().isEmpty()) {
            throw new VehicleConstraintSolver.ConstraintFailure("Coupling broke during route rebase");
        }
        moved.commit(rebased);
        for (CouplingApproach approach : runtime.approaches) {
            moved.validatePair(approach.first(), approach.second());
            moved.validateApproachParticipants(approach.first(), approach.second());
            moved.approaches.add(approach);
        }
        return inherit(moved);
    }

    VehicleRuntime subset(Set<UUID> carriageIds) {
        var subset = VehicleRuntime.subsetCheckpoint(runtime.checkpoint(), carriageIds);
        return inherit(VehicleRuntime.restore(subset, runtime.path));
    }

    VehicleRuntime subsetPreservingPlacement(Set<UUID> carriageIds) {
        return restoreSubset(VehicleRuntime.subsetCheckpoint(runtime.checkpoint(), carriageIds), runtime.path);
    }

    VehicleRuntime reversedSubset(Set<UUID> carriageIds, TrackPath reversedPath, double offset) {
        var subset = VehicleRuntime.subsetCheckpoint(runtime.checkpoint(), carriageIds);
        return restoreSubset(remapCheckpoint(subset, reversedPath, offset, true), reversedPath);
    }

    private VehicleRuntime restoreSubset(Checkpoint subset, TrackPath path) {
        return inherit(VehicleRuntime.restoreSavedState(subset, path));
    }

    private VehicleRuntime inherit(VehicleRuntime target) {
        runtime.copySettingsTo(target);
        target.consistRevision += runtime.consistRevision;
        for (var reset : runtime.couplingControlResets) {
            var retained = reset.carriages().stream().filter(target.cars::containsKey).toList();
            if (!retained.isEmpty()) target.couplingControlResets.add(new CouplingControlReset(retained, reset.brake()));
        }
        return target;
    }

    private static Map<UUID, Double> mapDistances(Map<UUID, Double> source, DoubleUnaryOperator mapper) {
        var result = new LinkedHashMap<UUID, Double>();
        source.forEach((id, value) -> result.put(id, mapper.applyAsDouble(value)));
        return result;
    }
}
