package willow.train.hexie.running.runtime;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.DoubleUnaryOperator;
import java.util.function.Predicate;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.BogeyMount;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.ConsistCapabilities;
import willow.train.hexie.consist.model.ConsistReadings;
import willow.train.hexie.consist.model.CouplerAdapter;
import willow.train.hexie.consist.model.CouplingApproach;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.DriveMode;
import willow.train.hexie.consist.model.TrainCommand;
import willow.train.hexie.running.kinematics.CouplerAngles;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.BodyPose;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;
import willow.train.hexie.running.runtime.VehicleRuntimeDynamics.Force;
import willow.train.hexie.running.runtime.VehicleRuntimeDynamics.Prediction;
import willow.train.hexie.running.runtime.VehicleRuntimeDynamics.TickMotion;
import willow.train.hexie.track.graph.TrackGeometry;
import willow.train.hexie.track.graph.TrackPath;

/**
 * A server-owned route domain. Only put carriages on the same comparable route
 * in one runtime. Independently solved bogey positions and rigid body poses are authoritative.
 * One block equals one metre. Each bogey contributes its registered supported mass and forces.
 * Linked cars share momentum; touching unlinked cars exchange a non-rebounding contact impulse
 * without becoming linked.
 */
public final class VehicleRuntime {
    private final VehicleRouteTransfers transfers = new VehicleRouteTransfers(this);
    private final VehicleRuntimeCheckpoints checkpoints = new VehicleRuntimeCheckpoints(this);
    private final VehicleRuntimeCouplings couplings = new VehicleRuntimeCouplings(this);
    private final VehicleRuntimeConsistOps consistOps = new VehicleRuntimeConsistOps(this);
    final VehicleRuntimeDynamics dynamics = new VehicleRuntimeDynamics(this);
    static final double EPSILON = 1e-8;
    static final double PLACEMENT_TOLERANCE = 1e-5;

    final Map<UUID, Car> cars = new LinkedHashMap<>();
    final Map<UUID, UUID> bogeyOwners = new HashMap<>();
    final Map<UUID, UUID> endpointOwners = new HashMap<>();
    final List<CouplingConnection> connections = new ArrayList<>();
    final List<CouplingApproach> approaches = new ArrayList<>();
    final List<CouplingControlReset> couplingControlResets = new ArrayList<>();
    final Map<UUID, Double> bogeySpeeds = new LinkedHashMap<>();
    final Map<UUID, Double> motionDistances = new LinkedHashMap<>();
    final Map<UUID, Double> failedTravel = new LinkedHashMap<>();
    final TrackPath path;
    final VehicleConstraintSolver solver;
    Solution placement = new Solution(Map.of(), Map.of(), Map.of());
    String constraintFailure;

    long consistRevision;

    private long capabilityRevision = -1;
    private final Map<UUID, ConsistCapabilities> capabilities = new HashMap<>();
    private long groupsCacheRevision = Long.MIN_VALUE;
    private int groupsCacheCarCount = -1;
    private int groupsCacheConnCount = -1;
    private List<Group> cachedGroups = List.of();
    private final Map<UUID, Group> cachedGroupByCar = new HashMap<>();

    public VehicleRuntime() { this(TrackPath.straight()); }

    public VehicleRuntime(TrackPath path) {
        this.path = Objects.requireNonNull(path);
        this.solver = new VehicleConstraintSolver(path);
    }

    public TrackPath path() { return path; }
    public Solution placement() { return placement; }
    public CarriageDefinition definition(UUID id) { return car(id).definition; }
    public List<CouplingConnection> connections() { return List.copyOf(connections); }
    public List<CouplingApproach> approaches() { return List.copyOf(approaches); }

    public void captureCouplerVisual(UUID id, CouplingEndpoint.Visual visual) {
        couplings.captureCouplerVisual(id, visual);
    }

    public boolean updateCouplerVisual(UUID id, CouplingEndpoint.Visual visual) {
        return couplings.updateCouplerVisual(id, visual);
    }

    public double bogeySpeed(UUID id) { return Objects.requireNonNull(bogeySpeeds.get(id), "Unknown bogey"); }
    public double motionDistance(UUID bogey) { return Objects.requireNonNull(motionDistances.get(bogey), "Unknown bogey"); }
    public Optional<String> constraintFailure() { return Optional.ofNullable(constraintFailure); }
    public boolean collisionEnabled() { return dynamics.collisionEnabled(); }

    public void dynamicsMultipliers(double acceleration, double braking) {
        dynamics.dynamicsMultipliers(acceleration, braking);
    }

    public double brakingMultiplier() { return dynamics.brakingMultiplier(); }

    public void poweredCarriages(Set<UUID> carriages, double multiplier) {
        dynamics.poweredCarriages(carriages, multiplier);
    }

    double wheelPowerMultiplier(UUID carriage) { return dynamics.wheelPowerMultiplier(carriage); }

    public void collisionEnabled(boolean enabled) { dynamics.collisionEnabled(enabled); }
    public ConstraintFailurePolicy constraintFailurePolicy() { return dynamics.constraintFailurePolicy(); }
    public void constraintFailurePolicy(ConstraintFailurePolicy policy) { dynamics.constraintFailurePolicy(policy); }
    public long consistRevision() { return consistRevision; }

    public UUID couplingPartner(UUID endpoint) { return couplings.couplingPartner(endpoint); }

    public static final class RouteMismatchException extends RuntimeException {
        RouteMismatchException(RuntimeException cause) {
            super("Saved track geometry no longer matches its route", cause);
        }
    }

    public enum ConstraintFailurePolicy { STOP_ALL, RETRY_CONSIST }

    public record BogeyState(UUID id, String modelId, double distance, double supportedMassKg,
                             double tractionForceN, double brakeForceN, double resistanceForceN,
                             double wheelRpm, double driveRpm, double load, DriveMode mode) {
        public double netForceN() { return tractionForceN + brakeForceN + resistanceForceN; }
    }

    public record CarriageState(UUID id, double distance, double speed, double massKg,
                                List<BogeyState> bogeys, List<UUID> consist) {
        public CarriageState { bogeys = List.copyOf(bogeys); consist = List.copyOf(consist); }
    }

    public record CouplingState(UUID first, UUID second, double progress, boolean connected,
                                CouplingKind kind, double extension,
                                CouplerAngles firstAngles, CouplerAngles secondAngles) {
        public CouplingState(UUID first, UUID second, double progress, boolean connected, CouplingKind kind) {
            this(first, second, progress, connected, kind, 0, CouplerAngles.ZERO, CouplerAngles.ZERO);
        }
    }

    public record SavedCarriage(CarriageDefinition definition, double distance, double speed,
                                Map<UUID, TrainCommand> controls) {
        public SavedCarriage { Objects.requireNonNull(definition); controls = Map.copyOf(controls); }
    }

    public record Checkpoint(List<SavedCarriage> carriages, List<CouplingConnection> connections,
                             List<CouplingApproach> approaches, Solution placement, Map<UUID, Double> bogeySpeeds,
                             Map<UUID, Double> motionDistances, boolean legacyCouplerAxes) {
        public Checkpoint(List<SavedCarriage> carriages, List<CouplingConnection> connections,
                          List<CouplingApproach> approaches, Solution placement, Map<UUID, Double> bogeySpeeds,
                          Map<UUID, Double> motionDistances) {
            this(carriages, connections, approaches, placement, bogeySpeeds, motionDistances, false);
        }

        public Checkpoint(List<SavedCarriage> carriages, List<CouplingConnection> connections,
                          List<CouplingApproach> approaches, Solution placement, Map<UUID, Double> bogeySpeeds) {
            this(carriages, connections, approaches, placement, bogeySpeeds, distances(placement));
        }

        public Checkpoint {
            carriages = List.copyOf(carriages);
            connections = List.copyOf(connections);
            approaches = List.copyOf(approaches);
            Objects.requireNonNull(placement);
            bogeySpeeds = Map.copyOf(bogeySpeeds);
            motionDistances = Map.copyOf(motionDistances);
        }
    }

    public void addCarriage(CarriageDefinition definition, double distance, double speed) {
        installCarriage(definition, distance, speed);
        var proposed = distances(placement);
        for (BogeyDefinition bogey : definition.bogeys()) {
            proposed.put(bogey.id(), distance + bogey.offset() + bogey.mount().trackPivot().z());
        }
        try {
            commit(solver.solve(definitions(), connections, proposed, pins(proposed), placement));
            definition.bogeys().forEach(b -> bogeySpeeds.put(b.id(), speed));
            consistRevision++;
        } catch (RuntimeException failure) {
            cars.remove(definition.id());
            definition.bogeys().forEach(b -> bogeyOwners.remove(b.id()));
            definition.couplings().forEach(e -> endpointOwners.remove(e.id()));
            throw failure;
        }
    }

    /**
     * Installs an entire multi-carriage consist and its coupling connections atomically, then runs a single
     * constraint solve anchored on carriage 0's reference bogey so coupled carriages are pulled into exact
     * 3D coupler closure along curves and slopes (matching {@link VehicleRuntimeConsistOps#rearrangeConsist}).
     */
    public boolean installConsistAtomic(
            List<CarriageDefinition> defs,
            double[] carDistances,
            double speed,
            List<CouplingConnection> conns) {
        if (defs == null || defs.isEmpty() || carDistances == null || carDistances.length != defs.size()) {
            return false;
        }
        var proposed = new LinkedHashMap<UUID, Double>();
        var validConns = new ArrayList<CouplingConnection>();
        try {
            for (int i = 0; i < defs.size(); i++) {
                CarriageDefinition def = defs.get(i);
                double dist = carDistances[i];
                installCarriage(def, dist, speed);
                for (BogeyDefinition bogey : def.bogeys()) {
                    double bDist = dist + bogey.offset() + bogey.mount().trackPivot().z();
                    proposed.put(bogey.id(), bDist);
                    bogeySpeeds.put(bogey.id(), speed);
                }
            }
            if (conns != null) {
                for (CouplingConnection conn : conns) {
                    if (conn == null) continue;
                    if (!endpointOwners.containsKey(conn.first()) || !endpointOwners.containsKey(conn.second())) {
                        continue;
                    }
                    UUID o1 = endpointOwners.get(conn.first());
                    UUID o2 = endpointOwners.get(conn.second());
                    if (o1 == null || o2 == null || o1.equals(o2)) continue;
                    validConns.add(conn);
                }
            }
            connections.addAll(validConns);
            UUID anchorBogey = defs.get(0).referenceBogey().id();
            Solution solved = solver.solve(
                    definitions(),
                    connections,
                    proposed,
                    Map.of(anchorBogey, proposed.get(anchorBogey)),
                    null);
            if (!solved.brokenConnections().isEmpty()) {
                throw new IllegalStateException("Atomic consist solve reported broken connections");
            }
            commit(solved);
            solved.bogeyPositions().forEach((bId, pos) -> motionDistances.put(bId, pos.distance()));
            consistRevision++;
            return true;
        } catch (RuntimeException failure) {
            connections.clear();
            cars.clear();
            bogeyOwners.clear();
            endpointOwners.clear();
            bogeySpeeds.clear();
            motionDistances.clear();
            placement = new Solution(Map.of(), Map.of(), Map.of());
            return false;
        }
    }

    void installCarriage(CarriageDefinition definition, double distance, double speed) {
        Objects.requireNonNull(definition);
        finite(distance, "distance");
        finite(speed, "speed");
        if (cars.containsKey(definition.id())) throw new IllegalArgumentException("Duplicate carriage UUID");
        for (BogeyDefinition bogey : definition.bogeys()) {
            if (bogeyOwners.containsKey(bogey.id())) throw new IllegalArgumentException("Duplicate bogey UUID");
        }
        for (CouplingEndpoint endpoint : definition.couplings()) {
            if (endpointOwners.containsKey(endpoint.id())) throw new IllegalArgumentException("Duplicate endpoint UUID");
        }
        var car = new Car(definition, distance, speed);
        cars.put(definition.id(), car);
        definition.bogeys().forEach(b -> bogeyOwners.put(b.id(), definition.id()));
        definition.couplings().forEach(e -> endpointOwners.put(e.id(), definition.id()));
    }

    public void removeCarriage(UUID id) {
        Car car = car(id);
        if (group(id).cars().size() != 1 || approaches.stream().anyMatch(a -> involved(a, id))) {
            throw new IllegalStateException("Uncouple and cancel manual coupling before removing a carriage");
        }
        cars.remove(id);
        car.definition.bogeys().forEach(b -> bogeyOwners.remove(b.id()));
        car.definition.couplings().forEach(e -> endpointOwners.remove(e.id()));
        var bodies = new LinkedHashMap<>(placement.bodyPoses());
        var bogeys = new LinkedHashMap<>(placement.bogeyPositions());
        var endpoints = new LinkedHashMap<>(placement.endpointPoses());
        bodies.remove(id);
        car.definition.bogeys().forEach(b -> {
            bogeys.remove(b.id());
            bogeySpeeds.remove(b.id());
            motionDistances.remove(b.id());
        });
        car.definition.couplings().forEach(e -> endpoints.remove(e.id()));
        placement = new Solution(bodies, bogeys, endpoints);
        consistRevision++;
    }

    public List<CarriageDefinition> definitions() { return cars.values().stream().map(c -> c.definition).toList(); }
    public double speed(UUID carriage) { return car(carriage).speed; }

    public ConsistCapabilities capabilities(UUID carriage) {
        if (capabilityRevision != consistRevision) {
            capabilities.clear();
            for (var group : groups()) {
                var defs = group.cars().stream().map(c -> c.definition).toList();
                var value = ConsistCapabilities.fromCarriages(defs, dynamics.brakingMultiplier);
                for (var member : group.cars()) capabilities.put(member.definition.id(), value);
            }
            capabilityRevision = consistRevision;
        }
        return Objects.requireNonNull(capabilities.get(carriage), "Unknown carriage");
    }

    public ConsistReadings consistReadings(UUID carriage) {
        var group = group(carriage);
        var capacity = capabilities(carriage);
        double traction = 0, brake = 0;
        for (Car member : group.cars()) {
            for (BogeyDefinition bogey : member.definition.bogeys()) {
                var control = member.controls.get(bogey.id());
                brake = Math.max(brake, control.brake());
                if (bogey.parameters().availableTractionN(group.speed()) > 0) {
                    traction = Math.max(traction, Math.abs(control.throttle()));
                }
            }
        }
        return new ConsistReadings(group.speed(), capacity.massKg(), capacity.maximumBrakeForceN(),
                traction, brake, dynamics.brakingMultiplier, capacity);
    }

    public double failedTravel(UUID carriage) { return dynamics.failedTravel(carriage); }
    public void speedForConsist(UUID carriage, double speed) { dynamics.speedForConsist(carriage, speed); }

    public double tractionDirection(UUID carriage) {
        double traction = 0;
        var group = group(carriage);
        for (Car member : group.cars()) {
            for (BogeyDefinition bogey : member.definition.bogeys()) {
                TrainCommand control = member.controls.get(bogey.id());
                traction += control.throttle() * bogey.availableTractionN(group.speed(),
                        wheelPowerMultiplier(member.definition.id()));
            }
        }
        return Math.signum(traction);
    }

    public void controlsForConsist(UUID carriage, TrainCommand control) {
        Objects.requireNonNull(control);
        for (Car member : group(carriage).cars()) member.controls.replaceAll((id, previous) -> control);
    }

    public boolean connected(UUID first, UUID second) { return couplings.connected(first, second); }

    public void halt(String reason) {
        constraintFailure = Objects.requireNonNull(reason);
        groups().forEach(g -> g.velocity(0));
        cars.values().forEach(car -> car.controls.replaceAll((id, previous) -> TrainCommand.NEUTRAL));
        bogeySpeeds.replaceAll((id, previous) -> 0.0);
    }

    public void controls(UUID carriage, TrainCommand control) {
        Objects.requireNonNull(control);
        car(carriage).controls.replaceAll((id, previous) -> control);
    }

    public void controlBogey(UUID bogey, TrainCommand control) {
        Objects.requireNonNull(control);
        UUID owner = bogeyOwners.get(bogey);
        if (owner == null) throw new IllegalArgumentException("Unknown bogey " + bogey);
        car(owner).controls.put(bogey, control);
    }

    public CarriageState state(UUID id) {
        Car car = car(id);
        Group group = group(id);
        var forces = forces(group);
        var bogeys = new ArrayList<BogeyState>();
        for (BogeyDefinition bogey : car.definition.bogeys()) {
            Force force = forces.get(bogey.id());
            double rpm = bogeySpeeds.get(bogey.id()) * 60 / (2 * Math.PI * bogey.parameters().wheelRadiusM());
            bogeys.add(new BogeyState(bogey.id(), bogey.modelId(), placement.bogeyPositions().get(bogey.id()).distance(),
                    bogey.parameters().loadKg(), force.traction(), force.brake(), force.resistance(),
                    rpm, Math.abs(rpm) * bogey.parameters().driveRatio(), force.load(), force.mode()));
        }
        return new CarriageState(id, car.distance, car.speed, car.definition.massKg(), bogeys,
                group.cars().stream().map(c -> c.definition.id()).toList());
    }

    public List<CarriageState> states() { return cars.keySet().stream().map(this::state).toList(); }

    public record CouplingControlReset(List<UUID> carriages, double brake) {
        public CouplingControlReset { carriages = List.copyOf(carriages); }
    }

    public List<CouplingControlReset> drainCouplingControlResets() { return couplings.drainCouplingControlResets(); }
    public void couplingAvailability(Predicate<CouplingEndpoint> available) { couplings.couplingAvailability(available); }
    public boolean couplingAvailable(CouplingEndpoint endpoint) { return couplings.couplingAvailable(endpoint); }

    public void couple(UUID first, UUID second) { couplings.couple(first, second); }
    public void uncouple(UUID endpoint) { couplings.uncouple(endpoint); }
    public void beginCoupling(UUID first, UUID second, double approachSpeedMps) { couplings.beginCoupling(first, second, approachSpeedMps); }
    void validateApproachParticipants(UUID first, UUID second) { couplings.validateApproachParticipants(first, second); }
    public void cancelCoupling(UUID endpoint) { couplings.cancelCoupling(endpoint); }
    public void releaseCouplingsIf(Predicate<CouplingEndpoint> shouldRelease) { couplings.releaseCouplingsIf(shouldRelease); }
    public void installCouplerAdapter(UUID endpointId, CouplerAdapter adapter) { couplings.installCouplerAdapter(endpointId, adapter); }
    public CouplerAdapter removeCouplerAdapter(UUID endpointId) { return couplings.removeCouplerAdapter(endpointId); }

    public void setFloorOffset(UUID carriageId, double offset) {
        Car car = car(carriageId);
        CarriageDefinition old = car.definition;
        CarriageDefinition adjusted = old.withFloorOffset(offset);
        if (adjusted == old) return;
        var body = placement.bodyPoses().get(carriageId);
        var shift = body.rotate(new Point3(0, offset - old.floorOffset(), 0));
        var bodies = new LinkedHashMap<>(placement.bodyPoses());
        bodies.put(carriageId, new BodyPose(body.position().subtract(shift.scale(-1)),
                body.yaw(), body.pitch(), body.roll()));
        car.definition = adjusted;
        placement = new Solution(bodies, placement.bogeyPositions(), placement.endpointPoses(), placement.brokenConnections());
    }

    public void shiftBogeyMount(UUID carriageId, int index, Point3 shift) {
        var car = car(carriageId);
        var old = car.definition;
        var bogeys = new ArrayList<>(old.bogeys());
        var previous = bogeys.get(index);
        var mount = previous.mount();
        var point = mount.bodyPoint().plus(shift);
        bogeys.set(index, new BogeyDefinition(previous.id(), previous.modelId(), -point.z(),
                previous.geometry(), previous.parameters(),
                new BogeyMount(point, mount.trackPivot(), mount.type(), mount.lateralLimit()),
                previous.reversed()));
        var updated = new CarriageDefinition(old.id(), bogeys, old.couplings(), old.rearExtent(), old.frontExtent(), old.floorOffset());
        var proposed = distances(placement);
        proposed.compute(previous.id(), (id, distance) -> distance - shift.z());
        car.definition = updated;
        try {
            var solved = solver.solve(definitions(), connections, proposed, pins(proposed), placement);
            if (!solved.brokenConnections().isEmpty()) {
                throw new IllegalArgumentException("Mount adjustment would break a coupling");
            }
            commit(solved);
            motionDistances.clear();
            motionDistances.putAll(distances(solved));
            consistRevision++;
        } catch (RuntimeException failure) {
            car.definition = old;
            throw failure;
        }
    }

    public List<CouplingState> couplingStates() { return couplings.couplingStates(); }
    public Checkpoint checkpoint() { return checkpoints.checkpoint(); }
    public VehicleRuntime rebind(TrackPath target, double distanceOffset) { return transfers.rebind(target, distanceOffset); }
    public VehicleRuntime remapRoute(TrackPath target, DoubleUnaryOperator mapDistance) { return transfers.remapRoute(target, mapDistance); }

    public static VehicleRuntime merge(TrackPath target, Checkpoint first, double firstOffset,
                                       Checkpoint second, double secondOffset, boolean reverseSecond) {
        return VehicleRouteTransfers.merge(target, first, firstOffset, second, secondOffset, reverseSecond);
    }

    /** A tight curve can prevent the constrained solve from converging. Retain the last valid position. */
    public void stopAtBoundary(UUID member, UUID bogeyId, double distance, Solution beforeStep) {
        try {
            stopAtTrackPoint(member, bogeyId, distance);
        } catch (VehicleConstraintSolver.ConstraintFailure failure) {
            commit(beforeStep);
            for (var car : cars.values()) {
                car.speed = 0;
                for (var bogey : car.definition.bogeys()) bogeySpeeds.put(bogey.id(), 0.0);
            }
        }
    }

    public void stopAtTrackPoint(UUID member, UUID bogeyId, double exactBogeyDistance) {
        dynamics.stopAtTrackPoint(member, bogeyId, exactBogeyDistance);
    }

    public VehicleRuntime rebase(TrackPath target, Map<UUID, Double> carriageDistances, boolean stop) {
        return transfers.rebase(target, carriageDistances, stop);
    }

    public VehicleRuntime rebase(TrackPath target, Map<UUID, Double> carriageDistances, double speed) {
        return transfers.rebase(target, carriageDistances, speed);
    }

    public static VehicleRuntime relocateCheckpoint(Checkpoint source, TrackPath target,
                                                    Map<UUID, Double> carriageDistances) {
        return VehicleRouteTransfers.relocateCheckpoint(source, target, carriageDistances);
    }

    public VehicleRuntime subset(Set<UUID> carriageIds) { return transfers.subset(carriageIds); }
    public VehicleRuntime subsetPreservingPlacement(Set<UUID> carriageIds) { return transfers.subsetPreservingPlacement(carriageIds); }
    VehicleRuntime reversedSubset(Set<UUID> carriageIds, TrackPath reversedPath, double offset) {
        return transfers.reversedSubset(carriageIds, reversedPath, offset);
    }

    public VehicleRuntime rearrangeConsist(List<UUID> orderedHighToLow, Set<UUID> flippedCarriages) {
        return consistOps.rearrangeConsist(orderedHighToLow, flippedCarriages);
    }

    public static Checkpoint subsetCheckpoint(Checkpoint source, Set<UUID> carriageIds) {
        return VehicleRuntimeCheckpoints.subsetCheckpoint(source, carriageIds);
    }

    public static VehicleRuntime restore(Checkpoint checkpoint) { return VehicleRuntimeCheckpoints.restore(checkpoint); }
    public static VehicleRuntime restore(Checkpoint checkpoint, TrackPath path) { return VehicleRuntimeCheckpoints.restore(checkpoint, path); }
    public static VehicleRuntime restoreLegacyPlacement(Checkpoint checkpoint, TrackPath path) { return VehicleRuntimeCheckpoints.restoreLegacyPlacement(checkpoint, path); }
    static VehicleRuntime restore(Checkpoint checkpoint, TrackPath path, boolean upgradePlacement) { return VehicleRuntimeCheckpoints.restore(checkpoint, path, upgradePlacement); }
    static VehicleRuntime restoreSavedState(Checkpoint checkpoint, TrackPath path) { return VehicleRuntimeCheckpoints.restoreSavedState(checkpoint, path); }

    public void tick(double seconds) { dynamics.tick(seconds); }
    public void tick(double seconds, Set<UUID> heldCarriages) { dynamics.tick(seconds, heldCarriages); }
    public void tick(double seconds, Set<UUID> heldCarriages, Set<UUID> pausedCarriages) { dynamics.tick(seconds, heldCarriages, pausedCarriages); }

    TrackGeometry.Vector couplingDirection(Solution solution, UUID id) { return couplings.couplingDirection(solution, id); }
    boolean regionsMeet(Solution solution, UUID first, UUID second, boolean engagement) { return couplings.regionsMeet(solution, first, second, engagement); }
    static double separation(Solution solution, CouplingConnection coupling, TrackGeometry.Vector direction) { return VehicleRuntimeCouplings.separation(solution, coupling, direction); }
    void commit(Prediction prediction, TickMotion motion, List<Group> groups, double seconds) { dynamics.commit(prediction, motion, groups, seconds); }
    Solution solveGroups(List<Group> selected, Map<UUID, Double> proposed) { return dynamics.solveGroups(selected, proposed); }
    static Solution overlay(Solution base, Solution update) { return VehicleRuntimeDynamics.overlay(base, update); }

    Map<UUID, Double> pins(Map<UUID, Double> proposed) {
        var pins = new LinkedHashMap<UUID, Double>();
        for (Group group : groups()) {
            UUID reference = group.cars().get(0).definition.referenceBogey().id();
            pins.put(reference, proposed.get(reference));
        }
        return pins;
    }

    void commit(Solution solved) {
        if (!solved.brokenConnections().isEmpty()) {
            if (connections.removeAll(solved.brokenConnections())) consistRevision++;
            placement = new Solution(solved.bodyPoses(), solved.bogeyPositions(), solved.endpointPoses());
        } else placement = solved;
        solved.bogeyPositions().forEach((id, position) -> motionDistances.put(id, position.distance()));
        for (Car car : cars.values()) {
            var reference = car.definition.bogeys().get(0);
            car.distance = solved.bogeyPositions().get(reference.id()).distance() - reference.offset()
                    - reference.mount().trackPivot().z();
        }
        constraintFailure = null;
    }

    static Map<UUID, Double> distances(Solution solution) {
        var result = new LinkedHashMap<UUID, Double>();
        solution.bogeyPositions().forEach((id, position) -> result.put(id, position.distance()));
        return result;
    }

    static double endpointGap(Solution solution, UUID first, UUID second) { return VehicleRuntimeCouplings.endpointGap(solution, first, second); }
    Map<UUID, Force> forces(Group group) { return dynamics.forces(group); }
    void validatePair(UUID first, UUID second) { couplings.validatePair(first, second); }
    boolean manualPair(Group a, Group b) { return couplings.manualPair(a, b); }
    boolean involved(CouplingApproach approach, UUID car) { return couplings.involved(approach, car); }

    private void ensureGroupsCache() {
        if (groupsCacheRevision == consistRevision
                && groupsCacheCarCount == cars.size()
                && groupsCacheConnCount == connections.size()) {
            return;
        }
        cachedGroupByCar.clear();
        if (cars.isEmpty()) {
            cachedGroups = List.of();
        } else if (connections.isEmpty()) {
            List<Group> list = new ArrayList<>(cars.size());
            for (Car c : cars.values()) {
                Group g = new Group(List.of(c));
                list.add(g);
                cachedGroupByCar.put(c.definition.id(), g);
            }
            cachedGroups = List.copyOf(list);
        } else {
            var result = new ArrayList<Group>();
            var assigned = new HashSet<UUID>(cars.size() * 2);
            for (UUID id : cars.keySet()) {
                if (assigned.contains(id)) continue;
                Group group = computeGroup(id);
                for (Car c : group.cars()) {
                    UUID cid = c.definition.id();
                    assigned.add(cid);
                    cachedGroupByCar.put(cid, group);
                }
                result.add(group);
            }
            cachedGroups = List.copyOf(result);
        }
        groupsCacheRevision = consistRevision;
        groupsCacheCarCount = cars.size();
        groupsCacheConnCount = connections.size();
    }

    List<Group> groups() {
        ensureGroupsCache();
        return cachedGroups;
    }

    Group group(UUID id) {
        car(id);
        ensureGroupsCache();
        Group g = cachedGroupByCar.get(id);
        return g != null ? g : computeGroup(id);
    }

    private Group computeGroup(UUID id) {
        Set<UUID> ids = new HashSet<>();
        ids.add(id);
        boolean changed;
        do {
            changed = false;
            for (CouplingConnection c : connections) {
                UUID first = owner(c.first()), second = owner(c.second());
                if (ids.contains(first) || ids.contains(second)) {
                    changed |= ids.add(first);
                    changed |= ids.add(second);
                }
            }
        } while (changed);
        List<Car> members = new ArrayList<>(ids.size());
        for (Car c : cars.values()) {
            if (ids.contains(c.definition.id())) {
                members.add(c);
            }
        }
        return new Group(List.copyOf(members));
    }

    public List<List<UUID>> consistGroups() {
        return groups().stream().map(g -> g.cars().stream().map(c -> c.definition.id()).toList()).toList();
    }

    UUID owner(UUID endpoint) { return couplings.owner(endpoint); }
    CouplingEndpoint endpoint(UUID id) { return couplings.endpoint(id); }

    Car car(UUID id) {
        Car car = cars.get(id);
        if (car == null) throw new IllegalArgumentException("Unknown carriage " + id);
        return car;
    }

    static double momentumVelocity(Group a, Group b) { return VehicleRuntimeDynamics.momentumVelocity(a, b); }

    static void finite(double value, String name) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException(name);
    }

    record Group(List<Car> cars) {
        double mass() { return cars.stream().mapToDouble(c -> c.definition.massKg()).sum(); }
        double speed() { return cars.get(0).speed; }
        void velocity(double velocity) { cars.forEach(c -> c.speed = velocity); }
        boolean contains(UUID id) { return cars.stream().anyMatch(c -> c.definition.id().equals(id)); }
    }

    static final class Car {
        CarriageDefinition definition;
        final Map<UUID, TrainCommand> controls = new LinkedHashMap<>();
        double distance, speed;

        Car(CarriageDefinition definition, double distance, double speed) {
            this.definition = definition;
            this.distance = distance;
            this.speed = speed;
            definition.bogeys().forEach(b -> controls.put(b.id(), TrainCommand.NEUTRAL));
        }
    }
}
