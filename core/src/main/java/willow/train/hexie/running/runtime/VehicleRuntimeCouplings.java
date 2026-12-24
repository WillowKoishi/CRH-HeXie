package willow.train.hexie.running.runtime;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.CouplerAdapter;
import willow.train.hexie.consist.model.CouplingApproach;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.CouplingRules;
import willow.train.hexie.consist.model.TrainCommand;
import willow.train.hexie.running.coupler.ArticulatedCouplers;
import willow.train.hexie.running.kinematics.CouplerAngles;
import willow.train.hexie.running.kinematics.CouplingRegion;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;
import willow.train.hexie.running.runtime.VehicleRuntime.Car;
import willow.train.hexie.running.runtime.VehicleRuntime.CouplingControlReset;
import willow.train.hexie.running.runtime.VehicleRuntime.CouplingState;
import willow.train.hexie.running.runtime.VehicleRuntime.Group;
import willow.train.hexie.track.graph.TrackGeometry;

final class VehicleRuntimeCouplings {
    private final VehicleRuntime runtime;

    VehicleRuntimeCouplings(VehicleRuntime runtime) {
        this.runtime = runtime;
    }

    void captureCouplerVisual(UUID id, CouplingEndpoint.Visual visual) {
        Objects.requireNonNull(visual);
        if (endpoint(id).visual() == null) updateCouplerVisual(id, visual);
    }

    boolean updateCouplerVisual(UUID id, CouplingEndpoint.Visual visual) {
        Objects.requireNonNull(visual);
        var carriage = runtime.car(owner(id));
        var old = carriage.definition;
        carriage.definition = old.withCouplingVisual(id, visual);
        return carriage.definition != old;
    }

    boolean connected(UUID first, UUID second) { return runtime.group(first).contains(second); }

    List<CouplingControlReset> drainCouplingControlResets() {
        if (runtime.couplingControlResets.isEmpty()) return List.of();
        var pending = List.copyOf(runtime.couplingControlResets);
        runtime.couplingControlResets.clear();
        return pending;
    }

    private Predicate<CouplingEndpoint> couplingAvailability = ignored -> true;

    void couplingAvailability(Predicate<CouplingEndpoint> available) {
        couplingAvailability = Objects.requireNonNull(available);
    }

    Predicate<CouplingEndpoint> availability() { return couplingAvailability; }

    boolean couplingAvailable(CouplingEndpoint endpoint) { return couplingAvailability.test(endpoint); }

    private void requireAvailable(UUID first, UUID second) {
        if (!couplingAvailable(endpoint(first)) || !couplingAvailable(endpoint(second))) {
            throw new IllegalStateException("车钩尚未完全伸出");
        }
    }

    void couple(UUID first, UUID second) {
        validatePair(first, second);
        requireAvailable(first, second);
        if (!regionsMeet(runtime.placement, first, second, false)) {
            throw new IllegalStateException("Coupling completion regions do not overlap");
        }
        Group a = runtime.group(owner(first)), b = runtime.group(owner(second));
        double velocity = VehicleRuntime.momentumVelocity(a, b);
        runtime.connections.add(new CouplingConnection(first, second));
        Solution connected;
        try {
            var current = VehicleRuntime.distances(runtime.placement);
            connected = runtime.solveGroups(List.of(runtime.group(owner(first))), current);
            if (!connected.brokenConnections().isEmpty()) {
                throw new IllegalStateException("Coupling geometry exceeded allowed extension");
            }
        } catch (RuntimeException failure) {
            runtime.connections.remove(runtime.connections.size() - 1);
            throw failure;
        }
        runtime.commitGroup(connected);
        runtime.approaches.removeIf(p -> a.contains(owner(p.first())) || a.contains(owner(p.second()))
                || b.contains(owner(p.first())) || b.contains(owner(p.second())));
        a.velocity(velocity);
        b.velocity(velocity);
        var joined = new ArrayList<Car>(a.cars());
        joined.addAll(b.cars());
        double brake = joined.stream().flatMap(car -> car.controls.values().stream())
                .mapToDouble(TrainCommand::brake).max().orElse(0);
        var reset = new TrainCommand(0, brake);
        for (Car car : joined) car.controls.replaceAll((id, previous) -> reset);
        runtime.couplingControlResets.add(new CouplingControlReset(joined.stream().map(car -> car.definition.id()).toList(), brake));
        runtime.consistRevision++;
    }

    void uncouple(UUID endpoint) {
        var hook = endpoint(endpoint);
        var released = runtime.connections.stream()
                .filter(c -> c.first().equals(endpoint) || c.second().equals(endpoint)).toList();
        if (released.isEmpty()) return;
        if (hook.kind() == CouplingKind.ARTICULATED) {
            releaseArticulation(released.get(0));
            return;
        }
        runtime.connections.removeAll(released);
        var endpoints = new LinkedHashMap<>(runtime.placement.endpointPoses());
        for (CouplingConnection link : released) {
            for (UUID id : List.of(link.first(), link.second())) {
                var definition = endpoint(id);
                var body = runtime.placement.bodyPoses().get(owner(id));
                endpoints.put(id, new VehicleConstraintSolver.EndpointPose(body.transform(definition.localPivot()),
                        body.transform(definition.localStart()), body.transform(definition.localComplete())));
            }
        }
        runtime.placement = new Solution(runtime.placement.bodyPoses(), runtime.placement.bogeyPositions(), endpoints);
        runtime.consistRevision++;
    }

    private void releaseArticulation(CouplingConnection link) {
        // Split only the affected group. A following plate's frame is not a rail sample,
        // so neither half can inherit the previous pose as its free placement.
        var joined = runtime.group(owner(link.first()));
        var remaining = new ArrayList<>(runtime.connections);
        remaining.remove(link);
        var split = new ConsistIndex(runtime, remaining, false);
        var groups = List.of(split.group(owner(link.first())), split.group(owner(link.second())));
        var definitions = joined.cars().stream().map(car -> car.definition).toList();
        var links = remaining.stream().filter(c -> joined.contains(owner(c.first()))).toList();
        var proposed = VehicleRuntime.distances(runtime.placement);
        var plate = CouplingRules.isPlate(endpoint(link.first())) ? link.first() : link.second();
        var car = runtime.definition(owner(plate));
        var mount = car.plateMount(endpoint(plate));
        if (mount != null) {
            proposed.computeIfPresent(mount.id(), (id, cursor) ->
                    MathClamp.clamp(cursor, runtime.path.minimumDistance(), runtime.path.maximumDistance()));
        }
        var pins = VehicleRuntime.pins(groups, proposed);
        if (mount != null && pins.containsKey(mount.id())) {
            // The lower end's plate cursor was only an estimate. Keep the opposite
            // wheelset still on a curve when it can anchor the freed carriage.
            var high = car.bogeys().stream().max(Comparator.comparingDouble(BogeyDefinition::offset)).orElseThrow();
            if (!runtime.placement.bogeyPositions().get(high.id()).seatDriven()) {
                pins.remove(mount.id());
                pins.put(high.id(), proposed.get(high.id()));
            }
        }
        var solved = runtime.solver.solve(definitions, links, proposed, pins, null);
        // Commit before removing the junction so a failed solve leaves the old group intact.
        runtime.commitGroup(solved);
        runtime.connections.remove(link);
        runtime.consistRevision++;
    }

    void beginCoupling(UUID first, UUID second, double approachSpeedMps) {
        validatePair(first, second);
        requireAvailable(first, second);
        CouplingApproach approach = new CouplingApproach(first, second, approachSpeedMps);
        validateApproachParticipants(first, second);
        if (regionsMeet(runtime.placement, first, second, false)) {
            couple(first, second);
            return;
        }
        if (endpoint(first).kind() == CouplingKind.ARTICULATED) checkArticulatedApproach(first, second);
        runtime.approaches.add(approach);
    }

    // Preview the first consist on its own rail before starting the motor. A conventional
    // hook can sweep an area, but a plate must be able to pass directly above the seat.
    private void checkArticulatedApproach(UUID first, UUID second) {
        Group moving = runtime.group(owner(first));
        double sign = endpoint(first).facing() == CouplingFacing.NORTH ? 1 : -1;
        var target = runtime.placement.endpointPoses().get(second).complete();
        var pose = runtime.placement;
        var proposed = VehicleRuntime.distances(pose);
        for (int i = 0; i < 6; i++) {
            var gap = target.subtract(pose.endpointPoses().get(first).complete());
            if (ArticulatedCouplers.aligned(gap.x(), gap.y(), gap.z())) return;
            double travel = gap.dot(couplingDirection(pose, first));
            if ((i == 0 && travel <= 0) || Math.abs(travel) < VehicleRuntime.PLACEMENT_TOLERANCE) break;
            for (Car car : moving.cars()) {
                for (var bogey : car.definition.bogeys()) {
                    proposed.merge(bogey.id(), sign * travel, Double::sum);
                }
            }
            try {
                pose = runtime.solveGroups(List.of(moving), proposed);
            } catch (VehicleConstraintSolver.ConstraintFailure impossible) {
                break;
            }
            if (!pose.brokenConnections().isEmpty()) break;
        }
        throw new IllegalArgumentException("铰接盘无法对准铰接座正上方，请检查安装高度和位置");
    }

    void validateApproachParticipants(UUID first, UUID second) {
        Set<UUID> affected = new HashSet<>();
        runtime.group(owner(first)).cars().forEach(c -> affected.add(c.definition.id()));
        runtime.group(owner(second)).cars().forEach(c -> affected.add(c.definition.id()));
        if (runtime.approaches.stream().anyMatch(
                a -> affected.contains(owner(a.first())) || affected.contains(owner(a.second())))) {
            throw new IllegalStateException("A consist already participates in manual coupling");
        }
    }

    void cancelCoupling(UUID endpoint) {
        endpoint(endpoint);
        runtime.approaches.removeIf(a -> a.first().equals(endpoint) || a.second().equals(endpoint));
    }

    void releaseCouplingsIf(Predicate<CouplingEndpoint> shouldRelease) {
        Objects.requireNonNull(shouldRelease);
        if (runtime.connections.isEmpty() && runtime.approaches.isEmpty()) return;
        var released = new LinkedHashSet<UUID>();
        for (var connection : runtime.connections) {
            if (shouldRelease.test(endpoint(connection.first()))) released.add(connection.first());
            if (shouldRelease.test(endpoint(connection.second()))) released.add(connection.second());
        }
        for (var approach : runtime.approaches) {
            if (shouldRelease.test(endpoint(approach.first()))) released.add(approach.first());
            if (shouldRelease.test(endpoint(approach.second()))) released.add(approach.second());
        }
        for (UUID id : released) {
            uncouple(id);
            cancelCoupling(id);
        }
    }

    void installCouplerAdapter(UUID endpointId, CouplerAdapter adapter) {
        Objects.requireNonNull(adapter, "adapter");
        CouplingEndpoint previous = endpoint(endpointId);
        replaceCouplerAdapter(endpointId, CouplerAdapter.append(previous.model(), previous.adapter(), adapter));
    }

    CouplerAdapter removeCouplerAdapter(UUID endpointId) {
        var previous = endpoint(endpointId);
        if (previous.adapter() == null) return null;
        var removed = previous.adapter().outer();
        replaceCouplerAdapter(endpointId, previous.adapter().withoutOuter(previous.model()));
        return removed;
    }

    void replaceCouplerAdapter(UUID endpointId, CouplerAdapter adapter) {
        if (runtime.couplingPartner(endpointId) != null || runtime.isCouplingInProgress(endpointId)) {
            throw new IllegalStateException("Release the coupling before changing adapters");
        }
        Car car = runtime.car(owner(endpointId));
        car.definition = car.definition.withCouplingAdapter(endpointId, adapter);
        CouplingEndpoint updated = car.definition.coupling(endpointId);
        var endpoints = new LinkedHashMap<>(runtime.placement.endpointPoses());
        var body = runtime.placement.bodyPoses().get(car.definition.id());
        endpoints.put(endpointId, new VehicleConstraintSolver.EndpointPose(body.transform(updated.localPivot()),
                body.transform(updated.localStart()), body.transform(updated.localComplete())));
        runtime.placement = new Solution(runtime.placement.bodyPoses(), runtime.placement.bogeyPositions(),
                endpoints, runtime.placement.brokenConnections());
        runtime.consistRevision++;
    }

    List<CouplingState> couplingStates() {
        var result = new ArrayList<CouplingState>();
        for (CouplingConnection connection : runtime.connections) {
            result.add(couplingState(connection.first(), connection.second(), 1, true));
        }
        for (CouplingApproach approach : runtime.approaches) {
            double distance = Math.max(0, separation(runtime.placement,
                    new CouplingConnection(approach.first(), approach.second()),
                    couplingDirection(runtime.placement, approach.first())));
            double stroke = endpoint(approach.first()).engagementLength() + endpoint(approach.second()).engagementLength();
            double progress = !regionsMeet(runtime.placement, approach.first(), approach.second(), true) ? 0
                    : stroke > VehicleRuntime.EPSILON ? MathClamp.clamp(1 - distance / stroke, 0, 1)
                    : distance <= VehicleRuntime.EPSILON ? 1 : 0;
            result.add(couplingState(approach.first(), approach.second(), progress, false));
        }
        return List.copyOf(result);
    }

    private CouplingState couplingState(UUID first, UUID second, double progress, boolean connected) {
        return new CouplingState(first, second, progress, connected, endpoint(first).kind(),
                connected ? endpointGap(runtime.placement, first, second) : 0,
                CouplerAngles.from(endpoint(first), runtime.placement.bodyPoses().get(owner(first)),
                        runtime.placement.endpointPoses().get(first)),
                CouplerAngles.from(endpoint(second), runtime.placement.bodyPoses().get(owner(second)),
                        runtime.placement.endpointPoses().get(second)));
    }

    TrackGeometry.Vector couplingDirection(Solution solution, UUID id) {
        return solution.bodyPoses().get(owner(id)).rotate(endpoint(id).rotated(new Point3(0, 0, -1)));
    }

    boolean regionsMeet(Solution solution, UUID first, UUID second, boolean engagement) {
        if (endpoint(first).kind() == CouplingKind.ARTICULATED) {
            var gap = solution.endpointPoses().get(first).complete().subtract(solution.endpointPoses().get(second).complete());
            return ArticulatedCouplers.aligned(gap.x(), gap.y(), gap.z());
        }
        CarriageDefinition a = runtime.car(owner(first)).definition, b = runtime.car(owner(second)).definition;
        return CouplingRegion.of(endpoint(first), solution.bodyPoses().get(a.id()), a.floorOffset(), engagement)
                .intersects(CouplingRegion.of(endpoint(second), solution.bodyPoses().get(b.id()), b.floorOffset(), engagement),
                        VehicleRuntime.PLACEMENT_TOLERANCE);
    }

    static double separation(Solution solution, CouplingConnection coupling, TrackGeometry.Vector direction) {
        return solution.endpointPoses().get(coupling.second()).complete()
                .subtract(solution.endpointPoses().get(coupling.first()).complete()).dot(direction);
    }

    static double endpointGap(Solution solution, UUID first, UUID second) {
        var delta = solution.endpointPoses().get(first).complete().subtract(solution.endpointPoses().get(second).complete());
        return Math.sqrt(delta.dot(delta));
    }

    void validatePair(UUID first, UUID second) {
        validatePair(endpoint(first), endpoint(second), runtime.group(owner(first)) == runtime.group(owner(second)),
                runtime.couplingPartner(first) != null || runtime.couplingPartner(second) != null);
    }

    static void validatePair(CouplingEndpoint a, CouplingEndpoint b, boolean sameGroup, boolean occupied) {
        if (sameGroup) throw new IllegalArgumentException("Coupling endpoints must belong to separate consists");
        if (occupied) throw new IllegalStateException("Occupied coupling endpoint");
        if (!CouplingRules.canCouple(a, b)) throw new IllegalArgumentException("Coupler models do not match");
        if (!opposing(a, b)) throw new IllegalArgumentException("Endpoints are not aligned in this route frame");
    }

    static boolean opposing(CouplingEndpoint a, CouplingEndpoint b) {
        return a.facing() == CouplingFacing.NORTH && b.facing() == CouplingFacing.SOUTH
                || a.facing() == CouplingFacing.SOUTH && b.facing() == CouplingFacing.NORTH;
    }

    boolean manualPair(Group a, Group b) {
        for (var approach : runtime.approaches) {
            UUID first = owner(approach.first()), second = owner(approach.second());
            if (a.contains(first) && b.contains(second) || a.contains(second) && b.contains(first)) return true;
        }
        return false;
    }

    boolean involved(CouplingApproach approach, UUID car) {
        return runtime.group(owner(approach.first())).contains(car) || runtime.group(owner(approach.second())).contains(car);
    }

    UUID owner(UUID endpoint) {
        UUID id = runtime.endpointOwners.get(endpoint);
        if (id == null) throw new IllegalArgumentException("Unknown coupling endpoint " + endpoint);
        return id;
    }

    CouplingEndpoint endpoint(UUID id) {
        CouplingEndpoint endpoint = runtime.car(owner(id)).definition.coupling(id);
        if (endpoint == null) throw new NoSuchElementException("Missing coupling endpoint " + id);
        return endpoint;
    }
}
