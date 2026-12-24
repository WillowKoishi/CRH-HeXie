package willow.train.hexie.running.runtime;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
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
import willow.train.hexie.consist.model.BogeyMount;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.CouplingRules;
import willow.train.hexie.consist.model.TrainCommand;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;
import willow.train.hexie.running.runtime.VehicleRuntime.Car;
import willow.train.hexie.running.runtime.VehicleRuntime.CouplingControlReset;
import willow.train.hexie.running.runtime.VehicleRuntime.Group;

/**
 * Atomic consist-level structural operations (reordering and 180-degree carriage flipping)
 * inside a stopped connected consist, preserving all unaffected consists in the same route domain.
 */
final class VehicleRuntimeConsistOps {
    static final double MAX_STOPPED_SPEED_MPS = 0.05;
    private static final double ROUTE_MARGIN = 1e-3;
    private static final double OVERLAP_TOLERANCE = 0.05;

    private final VehicleRuntime runtime;

    VehicleRuntimeConsistOps(VehicleRuntime runtime) {
        this.runtime = runtime;
    }

    /** Solve a detached set of carriages first. A failed installation must not clear a live route. */
    void install(List<CarriageDefinition> definitions, double[] distances, double speed, List<CouplingConnection> links) {
        var added = solve(definitions, distances, speed, links);
        append(runtime, added);
        runtime.consistRevision++;
    }

    private VehicleRuntime solve(List<CarriageDefinition> definitions, double[] distances, double speed,
                                 List<CouplingConnection> links) {
        var added = new VehicleRuntime(runtime.path);
        var proposed = new LinkedHashMap<UUID, Double>();
        for (int i = 0; i < definitions.size(); i++) {
            var def = definitions.get(i);
            added.installCarriage(def, distances[i], speed);
            for (var bogey : def.bogeys()) {
                proposed.put(bogey.id(), cursor(distances[i], bogey));
                added.bogeySpeeds.put(bogey.id(), speed);
            }
        }
        added.installConnections(links);
        UUID anchor = definitions.get(0).referenceBogey().id();
        Solution solved = added.solver.solve(definitions, links, proposed, Map.of(anchor, proposed.get(anchor)), null);
        if (!solved.brokenConnections().isEmpty()) throw new IllegalStateException("COUPLER_OVERREACH");
        added.commit(solved);
        return added;
    }

    private static void append(VehicleRuntime target, VehicleRuntime added) {
        if (!target.cars.isEmpty() && (!Collections.disjoint(added.cars.keySet(), target.cars.keySet())
                || !Collections.disjoint(added.bogeyOwners.keySet(), target.bogeyOwners.keySet())
                || !Collections.disjoint(added.endpointOwners.keySet(), target.endpointOwners.keySet()))) {
            throw new IllegalArgumentException("Duplicate carriage, bogey or endpoint UUID");
        }
        var placement = target.cars.isEmpty() ? added.placement : VehicleRuntime.overlay(target.placement, added.placement);
        target.cars.putAll(added.cars);
        target.bogeyOwners.putAll(added.bogeyOwners);
        target.endpointOwners.putAll(added.endpointOwners);
        target.connections.addAll(added.connections);
        target.bogeySpeeds.putAll(added.bogeySpeeds);
        target.motionDistances.putAll(added.motionDistances);
        target.placement = placement;
    }

    VehicleRuntime rearrangeConsist(List<UUID> orderedHighToLow, Set<UUID> flippedCarriages) {
        var ids = validateTarget(orderedHighToLow, flippedCarriages);
        var group = runtime.group(orderedHighToLow.get(0));
        var definitions = new ArrayList<CarriageDefinition>(ids.size());
        for (UUID id : orderedHighToLow) {
            var def = runtime.definition(id);
            definitions.add(flippedCarriages.contains(id) ? flipDefinition180(def) : def);
        }
        double[] distances = new double[ids.size()];
        var links = planConnections(definitions, distances);
        centerOnTrack(definitions, distances, links);
        rejectOverlaps(ids, definitions, distances);

        VehicleRuntime target;
        try {
            target = solve(definitions, distances, 0, links);
        } catch (VehicleConstraintSolver.ConstraintFailure failure) {
            throw new IllegalStateException("SOLVER_FAILED|" + failure.getMessage(), failure);
        }
        double brake = group.cars().stream().flatMap(car -> car.controls.values().stream())
                .mapToDouble(TrainCommand::brake).max().orElse(0.0);
        var safe = new TrainCommand(0.0, brake);
        target.cars.values().forEach(car -> car.controls.replaceAll((id, previous) -> safe));

        var result = withUnchangedCars(ids, target);
        runtime.copySettingsTo(result);
        result.couplingControlResets.addAll(runtime.couplingControlResets);
        result.couplingControlResets.add(new CouplingControlReset(orderedHighToLow, brake));
        result.consistRevision = runtime.consistRevision + 1;
        return result;
    }

    private Set<UUID> validateTarget(List<UUID> orderedHighToLow, Set<UUID> flippedCarriages) {
        Objects.requireNonNull(orderedHighToLow, "orderedHighToLow");
        Objects.requireNonNull(flippedCarriages, "flippedCarriages");
        if (orderedHighToLow.isEmpty()) throw new IllegalArgumentException("INVALID_CONSIST:empty");
        Set<UUID> targetIds = new HashSet<>(orderedHighToLow);
        if (targetIds.size() != orderedHighToLow.size()) throw new IllegalArgumentException("INVALID_CONSIST:duplicate");
        for (UUID id : orderedHighToLow) {
            if (!runtime.cars.containsKey(id)) throw new IllegalArgumentException("INVALID_CONSIST:unknown");
        }
        Group targetGroup = runtime.group(orderedHighToLow.get(0));
        if (targetGroup.cars().size() != targetIds.size()
                || targetGroup.cars().stream().anyMatch(c -> !targetIds.contains(c.definition.id()))) {
            throw new IllegalArgumentException("INVALID_CONSIST:membership");
        }
        if (!targetIds.containsAll(flippedCarriages)) throw new IllegalArgumentException("INVALID_CONSIST:flipped_outside");

        if (Math.abs(targetGroup.speed()) > MAX_STOPPED_SPEED_MPS) throw new IllegalStateException("TRAIN_MOVING");
        for (Car c : targetGroup.cars()) {
            for (BogeyDefinition bogey : c.definition.bogeys()) {
                Double bSpeed = runtime.bogeySpeeds.get(bogey.id());
                if (bSpeed != null && Math.abs(bSpeed) > MAX_STOPPED_SPEED_MPS) {
                    throw new IllegalStateException("TRAIN_MOVING");
                }
            }
        }
        if (runtime.approaches.stream().anyMatch(a ->
                targetIds.contains(runtime.owner(a.first())) || targetIds.contains(runtime.owner(a.second())))) {
            throw new IllegalStateException("ACTIVE_APPROACH");
        }
        return targetIds;
    }

    private List<CouplingConnection> planConnections(List<CarriageDefinition> cars, double[] distances) {
        var connections = new ArrayList<CouplingConnection>(cars.size() - 1);
        for (int i = 0; i + 1 < cars.size(); i++) {
            var pair = selectAndValidateJunction(cars.get(i), cars.get(i + 1), i);
            connections.add(new CouplingConnection(pair.highHook.id(), pair.lowHook.id()));
            distances[i + 1] = distances[i] + pair.highHook.routeOffset() - pair.lowHook.routeOffset();
        }
        return connections;
    }

    private static double cursor(double center, BogeyDefinition bogey) {
        return center + bogey.offset() + bogey.mount().trackPivot().z();
    }

    /** Preserve the midpoint of the extreme wheel contacts unless an end of the route limits it. */
    private void centerOnTrack(List<CarriageDefinition> defs, double[] distances, List<CouplingConnection> links) {
        var driven = CarriageDefinition.linkedPlateIds(defs, links);
        double oldMin = Double.POSITIVE_INFINITY, oldMax = Double.NEGATIVE_INFINITY;
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < defs.size(); i++) {
            for (var bogey : defs.get(i).bogeys()) {
                var old = runtime.placement.bogeyPositions().get(bogey.id());
                if (!old.seatDriven()) {
                    oldMin = Math.min(oldMin, old.distance());
                    oldMax = Math.max(oldMax, old.distance());
                }
                if (driven.contains(bogey.id())) continue;
                double next = cursor(distances[i], bogey);
                min = Math.min(min, next);
                max = Math.max(max, next);
            }
        }
        if (!Double.isFinite(oldMin) || !Double.isFinite(min)) throw new IllegalStateException("OUT_OF_ROUTE");
        double lower = runtime.path.minimumDistance() + ROUTE_MARGIN - min;
        double upper = runtime.path.maximumDistance() - ROUTE_MARGIN - max;
        if (lower > upper) throw new IllegalStateException("OUT_OF_ROUTE");
        double shift = MathClamp.clamp((oldMin + oldMax) * .5 - (min + max) * .5, lower, upper);
        for (int i = 0; i < distances.length; i++) {
            distances[i] += shift;
            for (var bogey : defs.get(i).bogeys()) {
                if (!driven.contains(bogey.id())) runtime.path.sample(cursor(distances[i], bogey));
            }
        }
    }

    private void rejectOverlaps(Set<UUID> targetIds, List<CarriageDefinition> defs, double[] distances) {
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < defs.size(); i++) {
            min = Math.min(min, distances[i] - defs.get(i).rearExtent());
            max = Math.max(max, distances[i] + defs.get(i).frontExtent());
        }
        for (Car other : runtime.cars.values()) {
            if (targetIds.contains(other.definition.id())) continue;
            double otherMin = other.distance - other.definition.rearExtent();
            double otherMax = other.distance + other.definition.frontExtent();
            if (min < otherMax - OVERLAP_TOLERANCE && max > otherMin + OVERLAP_TOLERANCE) {
                throw new IllegalStateException("CONSIST_OVERLAP");
            }
        }
    }

    private VehicleRuntime withUnchangedCars(Set<UUID> ids, VehicleRuntime target) {
        if (ids.size() == runtime.cars.size()) return target;
        var rest = new HashSet<>(runtime.cars.keySet());
        rest.removeAll(ids);
        // These cars already have an authoritative placement and may be moving or approaching.
        var saved = VehicleRuntime.subsetCheckpoint(runtime.checkpoint(), rest);
        var result = VehicleRuntime.restoreSavedState(saved, runtime.path);
        append(result, target);
        return result;
    }

    private record EndpointPair(CouplingEndpoint highHook, CouplingEndpoint lowHook) {}

    private EndpointPair selectAndValidateJunction(CarriageDefinition highCar, CarriageDefinition lowCar,
                                                   int junctionIndex) {
        List<CouplingEndpoint> souths = highCar.couplings().stream()
                .filter(e -> e.facing() == CouplingFacing.SOUTH)
                .sorted(Comparator.comparingDouble(CouplingEndpoint::routeOffset))
                .toList();
        List<CouplingEndpoint> norths = lowCar.couplings().stream()
                .filter(e -> e.facing() == CouplingFacing.NORTH)
                .sorted(Comparator.comparingDouble(CouplingEndpoint::routeOffset).reversed())
                .toList();

        if (souths.isEmpty()) throw new IllegalArgumentException("MISSING_HIGH_COUPLER|" + junctionIndex);
        if (norths.isEmpty()) throw new IllegalArgumentException("MISSING_LOW_COUPLER|" + junctionIndex);

        for (CouplingEndpoint s : souths) {
            UUID prev = runtime.couplingPartner(s.id());
            if (prev == null) continue;
            for (CouplingEndpoint n : norths) {
                if (n.id().equals(prev) && isEndpointPairLegal(s, n)) return new EndpointPair(s, n);
            }
        }
        for (CouplingEndpoint s : souths) {
            for (CouplingEndpoint n : norths) {
                if (isEndpointPairLegal(s, n)) return new EndpointPair(s, n);
            }
        }

        CouplingEndpoint primaryHigh = souths.get(0);
        CouplingEndpoint primaryLow = norths.get(0);
        if (primaryHigh.kind() != CouplingKind.RIGID || primaryLow.kind() != CouplingKind.RIGID) {
            throw new IllegalArgumentException("NON_RIGID|" + junctionIndex);
        }
        if (!runtime.couplingAvailable(primaryHigh) || !runtime.couplingAvailable(primaryLow)) {
            throw new IllegalStateException("NOT_READY|" + junctionIndex);
        }
        if (CouplingRules.isDirectOnly(primaryHigh.model()) || CouplingRules.isDirectOnly(primaryLow.model())
                || CouplingRules.isDirectOnly(primaryHigh.effectiveModel())
                || CouplingRules.isDirectOnly(primaryLow.effectiveModel())) {
            if (primaryHigh.adapter() != null || primaryLow.adapter() != null) {
                throw new IllegalArgumentException("DIRECT_ONLY_ADAPTER|" + junctionIndex);
            }
        }
        throw new IllegalArgumentException("MODEL_MISMATCH|" + junctionIndex
                + "|" + primaryHigh.effectiveModel() + "|" + primaryLow.effectiveModel());
    }

    private boolean isEndpointPairLegal(CouplingEndpoint highHook, CouplingEndpoint lowHook) {
        return CouplingRules.canCouple(highHook, lowHook)
                && runtime.couplingAvailable(highHook)
                && runtime.couplingAvailable(lowHook);
    }

    /** All runtime reversals start from the canonical unshifted parts and preserve the floor height. */
    static CarriageDefinition flipDefinition180(CarriageDefinition definition) {
        var bogeys = definition.baseBogeys().stream().map(b -> new BogeyDefinition(
                b.id(), b.modelId(), -b.offset(), b.geometry(), b.parameters(),
                new BogeyMount(halfTurn(b.mount().bodyPoint()), halfTurn(b.mount().trackPivot()),
                        b.mount().type(), b.mount().lateralLimit()),
                !b.reversed())).toList();
        var endpoints = definition.baseCouplings().stream().map(e -> new CouplingEndpoint(
                e.id(), halfTurn(e.blockCenter()), e.facing().opposite(), e.axis(),
                e.start(), e.complete(), e.kind(), e.maxExtension(), e.model(), e.adapter(), e.visual())).toList();
        return new CarriageDefinition(definition.id(), bogeys, endpoints,
                definition.frontExtent(), definition.rearExtent(), definition.floorHeight());
    }

    static Point3 halfTurn(Point3 point) {
        return new Point3(-point.x(), point.y(), -point.z());
    }
}
