package willow.train.hexie.running.runtime;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.CouplingApproach;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;
import willow.train.hexie.running.runtime.VehicleRuntime.Car;
import willow.train.hexie.running.runtime.VehicleRuntime.Checkpoint;
import willow.train.hexie.running.runtime.VehicleRuntime.RouteMismatchException;
import willow.train.hexie.running.runtime.VehicleRuntime.SavedCarriage;
import willow.train.hexie.track.graph.TrackGeometry;
import willow.train.hexie.track.graph.TrackPath;

final class VehicleRuntimeCheckpoints {
    private final VehicleRuntime runtime;

    VehicleRuntimeCheckpoints(VehicleRuntime runtime) {
        this.runtime = runtime;
    }

    Checkpoint checkpoint() {
        return new Checkpoint(runtime.cars.values().stream().map(c -> new SavedCarriage(c.definition,
                c.distance, c.speed, c.controls)).toList(), runtime.connections, runtime.approaches,
                runtime.placement, runtime.bogeySpeeds, runtime.motionDistances);
    }

    static Checkpoint subsetCheckpoint(Checkpoint source, Set<UUID> carriageIds) {
        Set<UUID> selected = Set.copyOf(carriageIds);
        var carIds = new HashSet<UUID>();
        var endpointOwners = new HashMap<UUID, UUID>();
        for (SavedCarriage saved : source.carriages()) {
            if (!carIds.add(saved.definition().id())) {
                throw new IllegalArgumentException("Duplicate checkpoint carriage");
            }
            for (CouplingEndpoint endpoint : saved.definition().couplings()) {
                if (endpointOwners.putIfAbsent(endpoint.id(), saved.definition().id()) != null) {
                    throw new IllegalArgumentException("Duplicate checkpoint endpoint");
                }
            }
        }
        if (!carIds.containsAll(selected)) throw new IllegalArgumentException("Unknown subset carriage");
        for (CouplingConnection connection : source.connections()) {
            UUID first = Objects.requireNonNull(endpointOwners.get(connection.first()), "Unknown connected endpoint");
            UUID second = Objects.requireNonNull(endpointOwners.get(connection.second()), "Unknown connected endpoint");
            if (selected.contains(first) != selected.contains(second)) {
                throw new IllegalArgumentException("Subset cannot cut a connected consist");
            }
        }
        for (CouplingApproach approach : source.approaches()) {
            Objects.requireNonNull(endpointOwners.get(approach.first()), "Unknown approach endpoint");
            Objects.requireNonNull(endpointOwners.get(approach.second()), "Unknown approach endpoint");
        }
        var selectedCars = source.carriages().stream().filter(car -> selected.contains(car.definition().id())).toList();
        var selectedConnections = source.connections().stream()
                .filter(c -> selected.contains(endpointOwners.get(c.first()))).toList();
        var selectedApproaches = source.approaches().stream()
                .filter(a -> selected.contains(endpointOwners.get(a.first()))
                        && selected.contains(endpointOwners.get(a.second()))).toList();
        var bodies = new LinkedHashMap<UUID, VehicleConstraintSolver.BodyPose>();
        var bogeys = new LinkedHashMap<UUID, VehicleConstraintSolver.BogeyPosition>();
        var endpoints = new LinkedHashMap<UUID, VehicleConstraintSolver.EndpointPose>();
        var speeds = new LinkedHashMap<UUID, Double>();
        var cursors = new LinkedHashMap<UUID, Double>();
        for (SavedCarriage car : selectedCars) {
            bodies.put(car.definition().id(), source.placement().bodyPoses().get(car.definition().id()));
            for (BogeyDefinition bogey : car.definition().bogeys()) {
                bogeys.put(bogey.id(), source.placement().bogeyPositions().get(bogey.id()));
                speeds.put(bogey.id(), source.bogeySpeeds().get(bogey.id()));
                cursors.put(bogey.id(), source.motionDistances().get(bogey.id()));
            }
            for (CouplingEndpoint endpoint : car.definition().couplings()) {
                endpoints.put(endpoint.id(), source.placement().endpointPoses().get(endpoint.id()));
            }
        }
        return new Checkpoint(selectedCars, selectedConnections, selectedApproaches,
                new Solution(bodies, bogeys, endpoints), speeds, cursors, source.legacyCouplerAxes());
    }

    static VehicleRuntime restore(Checkpoint checkpoint) {
        return restore(checkpoint, TrackPath.straight());
    }

    static VehicleRuntime restore(Checkpoint checkpoint, TrackPath path) {
        return restore(checkpoint, path, checkpoint.legacyCouplerAxes());
    }

    static VehicleRuntime restoreLegacyPlacement(Checkpoint checkpoint, TrackPath path) {
        return restore(checkpoint, path, true);
    }

    static VehicleRuntime restore(Checkpoint checkpoint, TrackPath path, boolean upgradePlacement) {
        var runtime = restoreSavedState(checkpoint, path);
        var savedDistances = VehicleRuntime.distances(runtime.placement);
        try {
            for (var saved : runtime.placement.bogeyPositions().values()) {
                // A coupled plate carries its seat's frame, not a sample from this route.
                if (saved.seatDriven()) continue;
                var current = path.sample(saved.distance());
                close(saved.track().position(), current.position());
                close(saved.track().tangent(), current.tangent());
                close(saved.track().normal(), current.normal());
                close(saved.track().cantRadians(), current.cantRadians());
            }
        } catch (RuntimeException failure) {
            throw new RouteMismatchException(failure);
        }
        if (upgradePlacement) {
            var validated = runtime.solver.solve(runtime.definitions(), runtime.connections, savedDistances,
                    runtime.pins(savedDistances), runtime.placement);
            if (!validated.brokenConnections().isEmpty()) {
                throw new IllegalArgumentException(checkpoint.legacyCouplerAxes()
                        ? "Legacy coupling cannot be restored on its vertical axes"
                        : "Saved coupling could not close on the supplied route");
            }
            runtime.commit(validated);
        } else {
            validateSavedPlacement(runtime, path);
        }
        return runtime;
    }

    private static void validateSavedPlacement(VehicleRuntime runtime, TrackPath path) {
        for (Car car : runtime.cars.values()) {
            var body = runtime.placement.bodyPoses().get(car.definition.id());
            for (BogeyDefinition bogey : car.definition.bogeys()) {
                var saved = runtime.placement.bogeyPositions().get(bogey.id());
                if (!saved.seatDriven() && !path.allowsBogeyTravel(bogey.modelId(), saved.distance(), saved.distance())) {
                    throw new VehicleConstraintSolver.ConstraintFailure("Bogey model " + bogey.modelId()
                            + " is not allowed on the travelled railway. No position was committed.");
                }
                close(body.transform(bogey.mount().bodyPoint()), saved.attachment());
            }
            for (CouplingEndpoint endpoint : car.definition.couplings()) {
                var saved = runtime.placement.endpointPoses().get(endpoint.id());
                close(body.transform(endpoint.localPivot()), saved.pivot());
            }
        }
    }

    static VehicleRuntime restoreSavedState(Checkpoint checkpoint, TrackPath path) {
        var runtime = new VehicleRuntime(path);
        for (SavedCarriage saved : checkpoint.carriages()) {
            runtime.installCarriage(saved.definition(), saved.distance(), saved.speed());
            Car car = runtime.car(saved.definition().id());
            if (!saved.controls().keySet().equals(car.controls.keySet())) {
                throw new IllegalArgumentException("Checkpoint bogey controls do not match its carriage");
            }
            saved.controls().forEach((id, control) -> car.controls.put(id, Objects.requireNonNull(control)));
        }
        runtime.placement = checkpoint.placement();
        if (!runtime.placement.bodyPoses().keySet().equals(runtime.cars.keySet())
                || !runtime.placement.bogeyPositions().keySet().equals(runtime.bogeyOwners.keySet())
                || !runtime.placement.endpointPoses().keySet().equals(runtime.endpointOwners.keySet())
                || !checkpoint.bogeySpeeds().keySet().equals(runtime.bogeyOwners.keySet())
                || !checkpoint.motionDistances().keySet().equals(runtime.bogeyOwners.keySet())) {
            throw new IllegalArgumentException("Checkpoint placement does not match its definitions");
        }
        checkpoint.bogeySpeeds().forEach((id, speed) -> {
            VehicleRuntime.finite(speed, "bogey speed");
            runtime.bogeySpeeds.put(id, speed);
        });
        checkpoint.motionDistances().forEach((id, distance) -> {
            VehicleRuntime.finite(distance, "motion distance");
            runtime.motionDistances.put(id, distance);
        });
        runtime.installConnections(checkpoint.connections());
        // Subsets and route transfers preserve the saved geometry verbatim. Only an
        // engaged plate can carry a synthetic frame across that boundary.
        var driven = CarriageDefinition.linkedPlateIds(runtime.definitions(), runtime.connections);
        runtime.placement.bogeyPositions().forEach((id, support) -> {
            if (support.seatDriven() != driven.contains(id)) {
                throw new IllegalArgumentException("Checkpoint plate support does not match its connection");
            }
        });
        for (CouplingConnection connection : checkpoint.connections()) {
            double firstSpeed = runtime.car(runtime.owner(connection.first())).speed;
            double secondSpeed = runtime.car(runtime.owner(connection.second())).speed;
            if (Math.abs(firstSpeed - secondSpeed) > VehicleRuntime.EPSILON) {
                throw new IllegalArgumentException("Connected checkpoint carriages have different velocities");
            }
            if (VehicleRuntime.endpointGap(runtime.placement, connection.first(), connection.second())
                    > VehicleConstraintSolver.allowedCouplerGap(
                            runtime.endpoint(connection.first()), runtime.endpoint(connection.second()))
                    + VehicleRuntime.PLACEMENT_TOLERANCE) {
                throw new IllegalArgumentException("Checkpoint connected endpoints exceed their extension range");
            }
        }
        for (Car car : runtime.cars.values()) {
            var reference = car.definition.bogeys().get(0);
            close(car.distance, runtime.placement.bogeyPositions().get(reference.id()).distance()
                    - reference.offset() - reference.mount().trackPivot().z());
        }
        for (CouplingApproach approach : checkpoint.approaches()) {
            runtime.validatePair(approach.first(), approach.second());
            runtime.validateApproachParticipants(approach.first(), approach.second());
            runtime.approaches.add(approach);
        }
        return runtime;
    }

    private static void close(TrackGeometry.Vector first, TrackGeometry.Vector second) {
        var difference = first.subtract(second);
        close(Math.sqrt(difference.dot(difference)), 0);
    }

    private static void close(double first, double second) {
        if (!Double.isFinite(first) || !Double.isFinite(second) || Math.abs(first - second) > VehicleRuntime.PLACEMENT_TOLERANCE) {
            throw new IllegalArgumentException("Checkpoint or connection would displace the solved geometry");
        }
    }
}
