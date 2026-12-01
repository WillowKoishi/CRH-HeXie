package willow.train.hexie.vehicle.runtime;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.bridge.vehicle.CouplingBridge;
import willow.train.hexie.core.api.traincontrol.TrainCommand;
import willow.train.hexie.core.api.vehicle.Point3;
import willow.train.hexie.vehicle.kinematics.VehicleConstraintSolver;
import willow.train.hexie.vehicle.kinematics.VehicleConstraintSolver.Solution;
import willow.train.hexie.vehicle.runtime.VehicleRuntime.Car;
import willow.train.hexie.vehicle.runtime.VehicleRuntime.Connection;
import willow.train.hexie.vehicle.runtime.VehicleRuntime.CouplingControlReset;
import willow.train.hexie.vehicle.runtime.VehicleRuntime.Group;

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

    VehicleRuntime rearrangeConsist(List<UUID> orderedHighToLow, Set<UUID> flippedCarriages) {
        Objects.requireNonNull(orderedHighToLow, "orderedHighToLow");
        Objects.requireNonNull(flippedCarriages, "flippedCarriages");
        if (orderedHighToLow.isEmpty()) {
            throw new IllegalArgumentException("INVALID_CONSIST:empty");
        }
        Set<UUID> targetIds = new HashSet<>(orderedHighToLow);
        if (targetIds.size() != orderedHighToLow.size()) {
            throw new IllegalArgumentException("INVALID_CONSIST:duplicate");
        }
        for (UUID id : orderedHighToLow) {
            if (!runtime.cars.containsKey(id)) {
                throw new IllegalArgumentException("INVALID_CONSIST:unknown");
            }
        }
        Group targetGroup = runtime.group(orderedHighToLow.getFirst());
        Set<UUID> groupIds = new HashSet<>();
        for (Car c : targetGroup.cars()) groupIds.add(c.definition.id());
        if (!groupIds.equals(targetIds)) {
            throw new IllegalArgumentException("INVALID_CONSIST:membership");
        }
        if (!targetIds.containsAll(flippedCarriages)) {
            throw new IllegalArgumentException("INVALID_CONSIST:flipped_outside");
        }

        // Strict stopped precondition: disallow any consist edit while moving.
        if (Math.abs(targetGroup.speed()) > MAX_STOPPED_SPEED_MPS) {
            throw new IllegalStateException("TRAIN_MOVING");
        }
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

        // Existing connected pairs for tie-breaking when a carriage end has multiple couplers.
        Map<UUID, UUID> existingPartners = new HashMap<>();
        for (Connection c : runtime.connections) {
            existingPartners.put(c.first(), c.second());
            existingPartners.put(c.second(), c.first());
        }

        // Build target CarriageDefinitions (applying halfTurn to flipped carriages).
        int n = orderedHighToLow.size();
        List<CarriageDefinition> targetDefs = new ArrayList<>(n);
        for (UUID id : orderedHighToLow) {
            CarriageDefinition def = runtime.car(id).definition;
            if (flippedCarriages.contains(id)) {
                def = flipDefinition180(def);
            }
            targetDefs.add(def);
        }

        // Select and validate couplers at every adjacent junction (HighCar.SOUTH <-> LowCar.NORTH).
        List<Connection> newTargetConnections = new ArrayList<>(Math.max(0, n - 1));
        List<CouplingEndpoint> junctionHighHooks = new ArrayList<>(Math.max(0, n - 1));
        List<CouplingEndpoint> junctionLowHooks = new ArrayList<>(Math.max(0, n - 1));
        for (int k = 0; k < n - 1; k++) {
            CarriageDefinition highCar = targetDefs.get(k);
            CarriageDefinition lowCar = targetDefs.get(k + 1);
            EndpointPair pair = selectAndValidateJunction(highCar, lowCar, k, existingPartners);
            junctionHighHooks.add(pair.highHook);
            junctionLowHooks.add(pair.lowHook);
            newTargetConnections.add(new Connection(pair.highHook.id(), pair.lowHook.id()));
        }

        // Compute relative carriage reference distances along the route (high -> low).
        double[] relCarDist = new double[n];
        relCarDist[0] = 0.0;
        for (int k = 0; k < n - 1; k++) {
            double highSouthOff = junctionHighHooks.get(k).routeOffset();
            double lowNorthOff = junctionLowHooks.get(k).routeOffset();
            relCarDist[k + 1] = relCarDist[k] + highSouthOff - lowNorthOff;
        }

        // Preserve the consist's existing bogey midpoint along the route.
        double oldMinBogey = Double.POSITIVE_INFINITY;
        double oldMaxBogey = Double.NEGATIVE_INFINITY;
        for (Car c : targetGroup.cars()) {
            for (BogeyDefinition bogey : c.definition.bogeys()) {
                var pos = runtime.placement.bogeyPositions().get(bogey.id());
                if (pos != null) {
                    oldMinBogey = Math.min(oldMinBogey, pos.distance());
                    oldMaxBogey = Math.max(oldMaxBogey, pos.distance());
                }
            }
        }
        double oldMid = (oldMinBogey + oldMaxBogey) * 0.5;

        double newRelMin = Double.POSITIVE_INFINITY;
        double newRelMax = Double.NEGATIVE_INFINITY;
        for (int k = 0; k < n; k++) {
            for (BogeyDefinition bogey : targetDefs.get(k).bogeys()) {
                double rel = relCarDist[k] + bogey.offset() + bogey.mount().trackPivot().z();
                newRelMin = Math.min(newRelMin, rel);
                newRelMax = Math.max(newRelMax, rel);
            }
        }
        double newRelMid = (newRelMin + newRelMax) * 0.5;

        double minTrack = runtime.path.minimumDistance();
        double maxTrack = runtime.path.maximumDistance();
        double minAllowedShift = minTrack + ROUTE_MARGIN - newRelMin;
        double maxAllowedShift = maxTrack - ROUTE_MARGIN - newRelMax;
        if (minAllowedShift > maxAllowedShift) {
            throw new IllegalStateException("OUT_OF_ROUTE");
        }
        double shift = Math.clamp(oldMid - newRelMid, minAllowedShift, maxAllowedShift);

        // Check overlap with other uncoupled consists in the same route domain.
        double newExtentMin = Double.POSITIVE_INFINITY;
        double newExtentMax = Double.NEGATIVE_INFINITY;
        double[] carDist = new double[n];
        for (int k = 0; k < n; k++) {
            carDist[k] = relCarDist[k] + shift;
            newExtentMin = Math.min(newExtentMin, carDist[k] - targetDefs.get(k).rearExtent());
            newExtentMax = Math.max(newExtentMax, carDist[k] + targetDefs.get(k).frontExtent());
        }
        for (Car other : runtime.cars.values()) {
            if (targetIds.contains(other.definition.id())) continue;
            double otherMin = other.distance - other.definition.rearExtent();
            double otherMax = other.distance + other.definition.frontExtent();
            if (newExtentMin < otherMax - OVERLAP_TOLERANCE && newExtentMax > otherMin + OVERLAP_TOLERANCE) {
                throw new IllegalStateException("CONSIST_OVERLAP");
            }
        }

        // Assemble a detached candidate runtime so failures never mutate the live runtime.
        VehicleRuntime candidate = new VehicleRuntime(runtime.path);
        candidate.dynamics.collisionEnabled = runtime.dynamics.collisionEnabled;
        candidate.dynamicsMultipliers(runtime.dynamics.accelerationMultiplier, runtime.dynamics.brakingMultiplier);

        double maxBrake = targetGroup.cars().stream()
                .flatMap(car -> car.controls.values().stream())
                .mapToDouble(TrainCommand::brake)
                .max()
                .orElse(0.0);
        TrainCommand safeReset = new TrainCommand(0.0, maxBrake);

        // Preserve unaffected consists verbatim.
        var baseBodies = new LinkedHashMap<UUID, VehicleConstraintSolver.BodyPose>();
        var baseBogeys = new LinkedHashMap<UUID, VehicleConstraintSolver.BogeyPosition>();
        var baseEndpoints = new LinkedHashMap<UUID, VehicleConstraintSolver.EndpointPose>();

        for (Car other : runtime.cars.values()) {
            UUID id = other.definition.id();
            if (targetIds.contains(id)) continue;
            candidate.installCarriage(other.definition, other.distance, other.speed);
            candidate.car(id).controls.putAll(other.controls);
            baseBodies.put(id, runtime.placement.bodyPoses().get(id));
            for (BogeyDefinition bogey : other.definition.bogeys()) {
                baseBogeys.put(bogey.id(), runtime.placement.bogeyPositions().get(bogey.id()));
                candidate.bogeySpeeds.put(bogey.id(), runtime.bogeySpeeds.get(bogey.id()));
                candidate.motionDistances.put(bogey.id(), runtime.motionDistances.get(bogey.id()));
            }
            for (CouplingEndpoint endpoint : other.definition.couplings()) {
                baseEndpoints.put(endpoint.id(), runtime.placement.endpointPoses().get(endpoint.id()));
            }
        }
        for (Connection conn : runtime.connections) {
            if (!targetIds.contains(runtime.owner(conn.first()))) {
                candidate.connections.add(conn);
            }
        }
        for (VehicleRuntime.Approach approach : runtime.approaches) {
            if (!targetIds.contains(runtime.owner(approach.first()))
                    && !targetIds.contains(runtime.owner(approach.second()))) {
                candidate.approaches.add(approach);
            }
        }

        // Install rearranged target consist and cold-solve its exact track & coupler constraints.
        var proposedTarget = new LinkedHashMap<UUID, Double>();
        for (int k = 0; k < n; k++) {
            CarriageDefinition def = targetDefs.get(k);
            candidate.installCarriage(def, carDist[k], 0.0);
            candidate.car(def.id()).controls.replaceAll((bId, prev) -> safeReset);
            for (BogeyDefinition bogey : def.bogeys()) {
                double cursor = carDist[k] + bogey.offset() + bogey.mount().trackPivot().z();
                runtime.path.sample(cursor);
                proposedTarget.put(bogey.id(), cursor);
                candidate.bogeySpeeds.put(bogey.id(), 0.0);
            }
        }
        for (Connection conn : newTargetConnections) {
            candidate.validatePair(conn.first(), conn.second());
            candidate.connections.add(conn);
        }

        UUID anchorBogey = targetDefs.getFirst().referenceBogey().id();
        Solution solvedTarget;
        try {
            solvedTarget = candidate.solver.solve(
                    targetDefs,
                    newTargetConnections,
                    proposedTarget,
                    Map.of(anchorBogey, proposedTarget.get(anchorBogey)),
                    null);
        } catch (VehicleConstraintSolver.ConstraintFailure failure) {
            throw new IllegalStateException("SOLVER_FAILED|" + failure.getMessage(), failure);
        }
        if (!solvedTarget.brokenConnections().isEmpty()) {
            throw new IllegalStateException("COUPLER_OVERREACH");
        }

        Solution combined = VehicleRuntime.overlay(
                new Solution(baseBodies, baseBogeys, baseEndpoints),
                solvedTarget);
        candidate.commit(combined);
        solvedTarget.bogeyPositions().forEach((bId, pos) -> candidate.motionDistances.put(bId, pos.distance()));
        candidate.couplingControlResets.addAll(runtime.couplingControlResets);
        candidate.couplingControlResets.add(new CouplingControlReset(orderedHighToLow, maxBrake));
        candidate.consistRevision = runtime.consistRevision + 1;
        return candidate;
    }

    private record EndpointPair(CouplingEndpoint highHook, CouplingEndpoint lowHook) {}

    private EndpointPair selectAndValidateJunction(
            CarriageDefinition highCar,
            CarriageDefinition lowCar,
            int junctionIndex,
            Map<UUID, UUID> existingPartners) {
        List<CouplingEndpoint> souths = highCar.couplings().stream()
                .filter(e -> e.facing() == CouplingBridge.CouplingEndpointFacing.SOUTH)
                .sorted(Comparator.comparingDouble(CouplingEndpoint::routeOffset)) // most negative = outermost south
                .toList();
        List<CouplingEndpoint> norths = lowCar.couplings().stream()
                .filter(e -> e.facing() == CouplingBridge.CouplingEndpointFacing.NORTH)
                .sorted(Comparator.comparingDouble(CouplingEndpoint::routeOffset).reversed()) // most positive = outermost north
                .toList();

        if (souths.isEmpty()) {
            throw new IllegalArgumentException("MISSING_HIGH_COUPLER|" + junctionIndex);
        }
        if (norths.isEmpty()) {
            throw new IllegalArgumentException("MISSING_LOW_COUPLER|" + junctionIndex);
        }

        // First prefer an already-connected pair if it remains fully valid.
        for (CouplingEndpoint s : souths) {
            UUID prev = existingPartners.get(s.id());
            if (prev == null) continue;
            for (CouplingEndpoint n : norths) {
                if (n.id().equals(prev) && isEndpointPairLegal(s, n)) {
                    return new EndpointPair(s, n);
                }
            }
        }
        // Next prefer the outermost fully valid pair.
        for (CouplingEndpoint s : souths) {
            for (CouplingEndpoint n : norths) {
                if (isEndpointPairLegal(s, n)) {
                    return new EndpointPair(s, n);
                }
            }
        }

        // Report the exact failure reason of the primary (outermost) pair.
        CouplingEndpoint primaryHigh = souths.getFirst();
        CouplingEndpoint primaryLow = norths.getFirst();
        if (primaryHigh.kind() != CouplingBridge.CouplingEndpointKind.RIGID
                || primaryLow.kind() != CouplingBridge.CouplingEndpointKind.RIGID) {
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
        return highHook.kind() == CouplingBridge.CouplingEndpointKind.RIGID
                && lowHook.kind() == CouplingBridge.CouplingEndpointKind.RIGID
                && highHook.matches(lowHook)
                && runtime.couplingAvailable(highHook)
                && runtime.couplingAvailable(lowHook);
    }

    private static CarriageDefinition flipDefinition180(CarriageDefinition definition) {
        var bogeys = definition.bogeys().stream().map(b -> new BogeyDefinition(
                b.id(),
                b.modelId(),
                -b.offset(),
                b.geometry(),
                b.parameters(),
                new BogeyMount(
                        halfTurn(b.mount().bodyPoint()),
                        halfTurn(b.mount().trackPivot()),
                        b.mount().type(),
                        b.mount().lateralLimit()))).toList();
        var endpoints = definition.couplings().stream().map(e -> new CouplingEndpoint(
                e.id(),
                halfTurn(e.blockCenter()),
                flipFacing(e.facing()),
                e.axis(),
                e.start(),
                e.complete(),
                e.kind(),
                e.maxExtension(),
                e.model(),
                e.adapter(),
                e.visual())).toList();
        return new CarriageDefinition(
                definition.id(),
                bogeys,
                endpoints,
                definition.frontExtent(),
                definition.rearExtent(),
                definition.floorOffset());
    }

    private static Point3 halfTurn(Point3 point) {
        return new Point3(-point.x(), point.y(), -point.z());
    }

    private static CouplingBridge.CouplingEndpointFacing flipFacing(CouplingBridge.CouplingEndpointFacing facing) {
        return switch (facing) {
            case NORTH -> CouplingBridge.CouplingEndpointFacing.SOUTH;
            case EAST -> CouplingBridge.CouplingEndpointFacing.WEST;
            case SOUTH -> CouplingBridge.CouplingEndpointFacing.NORTH;
            case WEST -> CouplingBridge.CouplingEndpointFacing.EAST;
        };
    }
}
