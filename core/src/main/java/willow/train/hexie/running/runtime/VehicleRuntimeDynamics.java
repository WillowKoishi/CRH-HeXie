package willow.train.hexie.running.runtime;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.BogeyParameters;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.CouplingApproach;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.DriveMode;
import willow.train.hexie.consist.model.TrainCommand;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver;
import willow.train.hexie.running.kinematics.VehicleConstraintSolver.Solution;
import willow.train.hexie.running.runtime.VehicleRuntime.Car;
import willow.train.hexie.running.runtime.VehicleRuntime.ConstraintFailurePolicy;
import willow.train.hexie.running.runtime.VehicleRuntime.Group;

final class VehicleRuntimeDynamics {
    private final VehicleRuntime runtime;

    VehicleRuntimeDynamics(VehicleRuntime runtime) {
        this.runtime = runtime;
    }

    private static final double MAX_STEP = 0.05;

    boolean collisionEnabled = true;
    double accelerationMultiplier = 1;
    double brakingMultiplier = 1;

    boolean collisionEnabled() { return collisionEnabled; }

    void dynamicsMultipliers(double acceleration, double braking) {
        if (!Double.isFinite(acceleration) || acceleration <= 0
                || !Double.isFinite(braking) || braking <= 0) {
            throw new IllegalArgumentException("Dynamics multipliers must be finite and positive");
        }
        accelerationMultiplier = acceleration;
        brakingMultiplier = braking;
    }

    double brakingMultiplier() { return brakingMultiplier; }
    private Set<UUID> poweredCarriages = Set.of();
    private double linePowerMultiplier = 1;

    void poweredCarriages(Set<UUID> carriages, double multiplier) {
        if (!Double.isFinite(multiplier) || multiplier < 1) {
            throw new IllegalArgumentException("Invalid wheel power multiplier");
        }
        poweredCarriages = Set.copyOf(carriages);
        linePowerMultiplier = multiplier;
    }

    void copySettingsTo(VehicleRuntimeDynamics target) {
        target.collisionEnabled(collisionEnabled);
        target.runtime.dynamicsMultipliers(accelerationMultiplier, brakingMultiplier);
        if (target.runtime.cars.keySet().containsAll(poweredCarriages)) {
            target.poweredCarriages(poweredCarriages, linePowerMultiplier);
        } else {
            var retained = new HashSet<>(poweredCarriages);
            retained.retainAll(target.runtime.cars.keySet());
            target.poweredCarriages(retained, linePowerMultiplier);
        }
    }

    double wheelPowerMultiplier(UUID carriage) {
        return poweredCarriages.contains(carriage) ? linePowerMultiplier : 1;
    }

    void collisionEnabled(boolean enabled) { collisionEnabled = enabled; }
    ConstraintFailurePolicy constraintFailurePolicy() { return ConstraintFailurePolicy.RETRY_CONSIST; }
    void constraintFailurePolicy(ConstraintFailurePolicy policy) { Objects.requireNonNull(policy); }
    double failedTravel(UUID carriage) { return runtime.failedTravel.getOrDefault(carriage, 0.0); }

    void speedForConsist(UUID carriage, double speed) {
        VehicleRuntime.finite(speed, "consist speed");
        Group group = runtime.group(carriage);
        group.velocity(speed);
        for (Car member : group.cars()) {
            for (BogeyDefinition bogey : member.definition.bogeys()) {
                runtime.bogeySpeeds.put(bogey.id(), speed);
            }
        }
    }

    void stopAtTrackPoint(UUID member, UUID bogeyId, double exactBogeyDistance) {
        VehicleRuntime.finite(exactBogeyDistance, "signal bogey distance");
        Group group = runtime.group(member);
        UUID bogeyOwner = runtime.bogeyOwners.get(bogeyId);
        if (bogeyOwner == null || !group.contains(bogeyOwner)) {
            throw new IllegalArgumentException("Signal bogey is not in the selected consist");
        }
        if (runtime.placement.bogeyPositions().get(bogeyId).seatDriven()) {
            throw new IllegalArgumentException("A coupled plate cannot be used as a signal stop reference");
        }
        runtime.path.sample(exactBogeyDistance);
        var definitions = group.cars().stream().map(car -> car.definition).toList();
        var links = runtime.connections.stream().filter(c -> group.contains(runtime.owner(c.first()))).toList();
        UUID reference = definitions.stream().map(runtime.placement::railReference)
                .filter(Objects::nonNull).findFirst().orElseThrow().id();
        var current = new LinkedHashMap<UUID, Double>();
        for (var definition : definitions) {
            for (var bogey : definition.bogeys()) {
                current.put(bogey.id(), runtime.placement.bogeyPositions().get(bogey.id()).distance());
            }
        }
        double initialError = current.get(bogeyId) - exactBogeyDistance;
        Solution solved = null;
        if (Math.abs(initialError) > 1e-8) {
            double previousDelta = 0, previousError = initialError;
            double delta = -initialError;
            double maximumCorrection = Math.max(1, Math.abs(initialError) * 4);
            for (int iteration = 0; iteration < 16; iteration++) {
                if (!Double.isFinite(delta) || Math.abs(delta) > maximumCorrection) {
                    throw new VehicleConstraintSolver.ConstraintFailure("Signal stop left its local motion interval");
                }
                var proposed = new LinkedHashMap<UUID, Double>();
                double shift = delta;
                current.forEach((id, distance) -> proposed.put(id, distance + shift));
                solved = runtime.solver.solve(definitions, links, proposed,
                        Map.of(reference, proposed.get(reference)), runtime.placement);
                if (!solved.brokenConnections().isEmpty()) {
                    solved = null;
                    break;
                }
                double error = solved.bogeyPositions().get(bogeyId).distance() - exactBogeyDistance;
                if (Math.abs(error) <= 1e-7) break;
                double denominator = error - previousError;
                if (Math.abs(denominator) < 1e-12) {
                    throw new VehicleConstraintSolver.ConstraintFailure("Signal stop distance did not converge");
                }
                double next = delta - error * (delta - previousDelta) / denominator;
                previousDelta = delta;
                previousError = error;
                delta = next;
                solved = null;
            }
            if (solved == null) {
                throw new VehicleConstraintSolver.ConstraintFailure("Signal stop distance did not converge");
            }
        }
        if (solved != null) {
            runtime.commitGroup(solved);
        } else {
            runtime.motionDistances.putAll(current);
        }
        speedForConsist(member, 0);
    }

    void tick(double seconds) { tick(seconds, Set.of()); }
    void tick(double seconds, Set<UUID> heldCarriages) { tick(seconds, heldCarriages, Set.of()); }

    void tick(double seconds, Set<UUID> heldCarriages, Set<UUID> pausedCarriages) {
        if (!Double.isFinite(seconds) || seconds <= 0 || seconds > 60) {
            throw new IllegalArgumentException("Tick duration must be in (0, 60] seconds");
        }
        Objects.requireNonNull(heldCarriages);
        Objects.requireNonNull(pausedCarriages);
        runtime.failedTravel.clear();
        var motion = new TickMotion(Set.copyOf(pausedCarriages));
        int steps = (int) Math.ceil(seconds / MAX_STEP);
        Map<UUID, Double> before = VehicleRuntime.distances(runtime.placement);
        for (int i = 0; i < steps; i++) {
            step(seconds / steps, heldCarriages, motion);
        }
        runtime.placement.bogeyPositions().forEach((id, position) ->
                runtime.bogeySpeeds.put(id, (position.distance() - before.get(id)) / seconds));
        if (!motion.failures.isEmpty()) {
            runtime.constraintFailure = String.join("; ", new LinkedHashSet<>(motion.failures.values()));
        }
    }

    private void step(double dt, Set<UUID> heldCarriages, TickMotion motion) {
        runtime.constraintFailure = null;
        for (Group group : runtime.groups()) {
            if (group.intersects(heldCarriages)) {
                group.velocity(0);
                continue;
            }
            if (motion.paused(group)) continue;
            var forces = forces(group);
            double traction = 0.0;
            double opposition = 0.0;
            double net = 0.0;
            for (Force f : forces.values()) {
                traction += f.traction();
                opposition += Math.abs(f.brake()) + Math.abs(f.resistance());
                net += f.net();
            }
            double mass = group.mass();
            double previous = group.speed(), next = previous + net / mass * dt;
            if (previous != 0 && Math.signum(previous) != Math.signum(next)) {
                double afterStop = Math.max(0, dt - Math.abs(previous * mass / net));
                next = Math.abs(traction) > opposition
                        ? Math.signum(traction) * (Math.abs(traction) - opposition) / mass * afterStop : 0;
            }
            group.velocity(next);
        }
        for (var iterator = runtime.approaches.iterator(); iterator.hasNext();) {
            CouplingApproach approach = iterator.next();
            Group source = runtime.group(runtime.owner(approach.first()));
            Group target = runtime.group(runtime.owner(approach.second()));
            if (source.intersects(heldCarriages) || target.intersects(heldCarriages)) continue;
            if (motion.paused(source) || motion.paused(target)) continue;
            // A moving target can reach a different bend or grade after the alignment preview.
            // Stop closing if the pin has passed its target without meeting the other face.
            if (runtime.endpoint(approach.first()).kind() == CouplingKind.ARTICULATED
                    && !runtime.regionsMeet(runtime.placement, approach.first(), approach.second(), false)
                    && VehicleRuntime.separation(runtime.placement, new CouplingConnection(approach.first(), approach.second()),
                    runtime.couplingDirection(runtime.placement, approach.first())) < 0) {
                iterator.remove();
                source.velocity(target.speed());
                continue;
            }
            double direction = runtime.endpoint(approach.first()).facing() == CouplingFacing.NORTH ? 1 : -1;
            source.velocity(target.speed() + direction * approach.speedMps());
        }
        if (runtime.approaches.isEmpty() && runtime.cars.values().stream().allMatch(car -> car.speed == 0)) return;
        double remaining = dt;
        int eventsLeft = Math.max(32, runtime.cars.size() * runtime.cars.size() * 4);
        while (remaining > VehicleRuntime.EPSILON) {
            List<Group> groups = runtime.groups();
            Prediction end = predicted(groups, remaining, motion);
            TickMotion events = motion.withFailures(end.failures());
            Event event = firstEvent(groups, end.placement(), remaining, events);
            double travelTime = event == null ? remaining : event.time();
            runtime.commit(travelTime == remaining ? end : predicted(groups, travelTime, motion), motion, groups, travelTime);
            remaining -= travelTime;
            if (event == null) break;
            if (--eventsLeft == 0) {
                failEvent(motion, event, "Contact solver did not converge");
                runtime.commit(predicted(runtime.groups(), remaining, motion), motion, runtime.groups(), remaining);
                break;
            }
            if (event.coupling() != null) {
                if (!runtime.regionsMeet(runtime.placement, event.coupling().first(), event.coupling().second(), false)) {
                    failEvent(motion, event, "Coupling completion regions do not overlap");
                    continue;
                }
                try {
                    runtime.couple(event.coupling().first(), event.coupling().second());
                } catch (RuntimeException failure) {
                    if (runtime.endpoint(event.coupling().first()).kind() == CouplingKind.ARTICULATED) {
                        runtime.cancelCoupling(event.coupling().first());
                        runtime.group(runtime.owner(event.coupling().first())).velocity(
                                runtime.group(runtime.owner(event.coupling().second())).speed());
                    }
                    failEvent(motion, event, failureMessage(failure));
                }
            } else {
                resolveContact(event.first(), event.second(), motion);
            }
        }
    }

    private void resolveContact(Group first, Group second, TickMotion motion) {
        var touching = new ArrayList<Group>();
        touching.add(first);
        touching.add(second);
        List<Group> all = runtime.groups();
        double speed = contactSpeed(touching);
        boolean added;
        do {
            added = false;
            for (Group candidate : all) {
                if (motion.failed(candidate) || touching.contains(candidate)) continue;
                if (compressed(candidate, touching, speed)) {
                    touching.add(candidate);
                    added = true;
                    speed = contactSpeed(touching);
                }
            }
        } while (added);
        for (Group group : touching) group.velocity(speed);
    }

    private static double contactSpeed(List<Group> touching) {
        double mass = touching.stream().mapToDouble(Group::mass).sum();
        return touching.stream().mapToDouble(g -> g.mass() * g.speed()).sum() / mass;
    }

    private boolean compressed(Group candidate, List<Group> touching, double speed) {
        for (Group contact : touching) {
            if (runtime.manualPair(candidate, contact)) continue;
            for (Car a : contact.cars()) {
                for (Car b : candidate.cars()) {
                    if (a.distance <= b.distance) {
                        if (speed >= b.speed && gap(a, b) <= VehicleRuntime.EPSILON) return true;
                    } else if (b.speed >= speed && gap(b, a) <= VehicleRuntime.EPSILON) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static double gap(Car behind, Car ahead) {
        return ahead.distance - ahead.definition.rearExtent() - behind.distance - behind.definition.frontExtent();
    }

    private Event firstEvent(List<Group> groups, Solution end, double duration, TickMotion motion) {
        Event event = null;
        for (CouplingApproach approach : runtime.approaches) {
            if (!runtime.couplingAvailable(runtime.endpoint(approach.first()))
                    || !runtime.couplingAvailable(runtime.endpoint(approach.second()))) continue;
            if (motion.failed(runtime.group(runtime.owner(approach.first())))
                    || motion.failed(runtime.group(runtime.owner(approach.second())))) continue;
            var coupling = new CouplingConnection(approach.first(), approach.second());
            event = couplingEvent(event, coupling, groups, end, duration, false, motion);
        }
        if (groups.size() < 2) return event;
        var free = new ArrayList<List<CouplingEndpoint>>(groups.size());
        for (Group group : groups) free.add(freeEndpoints(group, motion));
        for (int i = 0; i < free.size(); i++) {
            for (int j = i + 1; j < free.size(); j++) {
                for (CouplingEndpoint a : free.get(i)) {
                    for (CouplingEndpoint b : free.get(j)) {
                        if (!VehicleRuntimeCouplings.opposing(a, b) || !a.matches(b)) continue;
                        var coupling = new CouplingConnection(a.id(), b.id());
                        event = couplingEvent(event, coupling, groups, end, duration, true, motion);
                    }
                }
            }
        }
        if (!collisionEnabled) return event;
        for (int i = 0; i < groups.size(); i++) {
            for (int j = i + 1; j < groups.size(); j++) {
                Group a = groups.get(i), b = groups.get(j);
                if (runtime.manualPair(a, b) || motion.failed(a) || motion.failed(b)) continue;
                boolean pausedA = motion.paused(a), pausedB = motion.paused(b);
                for (Car ca : a.cars()) {
                    for (Car cb : b.cars()) {
                        boolean aBehind = ca.distance <= cb.distance;
                        double va = pausedA ? 0 : ca.speed;
                        double vb = pausedB ? 0 : cb.speed;
                        double closing = aBehind ? va - vb : vb - va;
                        if (closing <= VehicleRuntime.EPSILON) continue;
                        double space = aBehind ? gap(ca, cb) : gap(cb, ca);
                        double time = Math.max(0, space / closing);
                        if (time <= duration && (event == null || time < event.time())) {
                            event = new Event(time, a, b, null);
                        }
                    }
                }
            }
        }
        return event;
    }

    private List<CouplingEndpoint> freeEndpoints(Group group, TickMotion motion) {
        if (motion.failed(group)) return List.of();
        for (var approach : runtime.approaches) {
            if (group.contains(runtime.owner(approach.first())) || group.contains(runtime.owner(approach.second()))) {
                return List.of();
            }
        }
        var free = new ArrayList<CouplingEndpoint>();
        for (Car car : group.cars()) {
            for (var endpoint : car.definition.couplings()) {
                if (endpoint.kind() == CouplingKind.RIGID && runtime.couplingPartner(endpoint.id()) == null
                        && runtime.couplingAvailable(endpoint)) free.add(endpoint);
            }
        }
        return free;
    }

    private Event couplingEvent(Event previous, CouplingConnection link, List<Group> groups, Solution end,
                                double duration, boolean natural, TickMotion motion) {
        double time = couplingContactTime(link, groups, end, duration, natural, motion);
        // Keep the earlier candidate on ties. Manual approaches precede automatic couplers and body contacts.
        return time >= 0 && time <= duration && (previous == null || time < previous.time())
                ? new Event(time, null, null, link) : previous;
    }

    private double couplingContactTime(CouplingConnection coupling, List<Group> groups, Solution end, double duration,
                                       boolean natural, TickMotion motion) {
        boolean contact = runtime.regionsMeet(runtime.placement, coupling.first(), coupling.second(), false);
        if (!natural && contact) return 0;
        var direction = runtime.couplingDirection(runtime.placement, coupling.first());
        double before = VehicleRuntime.separation(runtime.placement, coupling, direction);
        double after = VehicleRuntime.separation(end, coupling, direction);
        if (natural && after >= before - VehicleRuntime.EPSILON) return Double.NaN;
        if (contact) return 0;
        if (before < -VehicleRuntime.PLACEMENT_TOLERANCE || after > 0) return Double.NaN;
        double low = 0, high = duration;
        Solution candidate = end;
        for (int i = 0; i < 40; i++) {
            double middle = (low + high) * .5;
            Prediction prediction = predicted(groups, middle, motion);
            if (prediction.failures().containsKey(runtime.owner(coupling.first()))
                    || prediction.failures().containsKey(runtime.owner(coupling.second()))) return Double.NaN;
            candidate = prediction.placement();
            if (VehicleRuntime.separation(candidate, coupling, direction) > 0) low = middle;
            else high = middle;
        }
        if (!runtime.regionsMeet(candidate, coupling.first(), coupling.second(), false)) return Double.NaN;
        return (low + high) * .5;
    }

    private Prediction predicted(List<Group> groups, double seconds, TickMotion motion) {
        var carriedFailures = new LinkedHashMap<UUID, String>();
        var active = new ArrayList<Group>(groups.size());
        for (Group group : groups) {
            if (motion.paused(group)) continue;
            if (!motion.failed(group)) {
                active.add(group);
                continue;
            }
            for (UUID id : group.ids()) {
                String reason = motion.failures.get(id);
                if (reason != null) carriedFailures.put(id, reason);
            }
        }
        if (active.isEmpty()) return new Prediction(runtime.placement, carriedFailures);
        var proposed = VehicleRuntime.distances(runtime.placement);
        for (Group group : active) {
            double delta = group.speed() * seconds;
            for (Car car : group.cars()) {
                for (BogeyDefinition bogey : car.definition.bogeys()) {
                    if (runtime.placement.bogeyPositions().get(bogey.id()).seatDriven()) continue;
                    proposed.put(bogey.id(), proposed.get(bogey.id()) + delta);
                }
            }
        }
        try {
            Solution solved = active.size() == groups.size()
                    ? runtime.solver.solve(runtime.definitions(), runtime.connections, proposed, runtime.pins(proposed), runtime.placement)
                    : overlay(runtime.placement, solveGroups(active, proposed));
            return new Prediction(solved, carriedFailures);
        } catch (RuntimeException failure) {
            Solution result = runtime.placement;
            var failed = new LinkedHashMap<>(carriedFailures);
            if (active.size() == 1) {
                carriageIds(active).forEach(id -> failed.put(id, failureMessage(failure)));
                return new Prediction(result, failed);
            }
            for (Group group : active) {
                try {
                    result = overlay(result, solveGroups(List.of(group), proposed));
                } catch (RuntimeException componentFailure) {
                    carriageIds(List.of(group)).forEach(id -> failed.put(id, failureMessage(componentFailure)));
                }
            }
            return new Prediction(result, failed);
        }
    }

    void commit(Prediction prediction, TickMotion motion, List<Group> groups, double seconds) {
        runtime.commit(prediction.placement());
        if (prediction.failures().isEmpty()) return;
        motion.failures.putAll(prediction.failures());
        for (Group group : groups) {
            for (Car car : group.cars()) {
                if (prediction.failures().containsKey(car.definition.id())) {
                    runtime.failedTravel.merge(car.definition.id(), group.speed() * seconds, Double::sum);
                }
            }
        }
    }

    Solution solveGroups(List<Group> selected, Map<UUID, Double> proposed) {
        Set<UUID> selectedIds = carriageIds(selected);
        List<CarriageDefinition> definitions = selected.stream().flatMap(group -> group.cars().stream())
                .map(car -> car.definition).toList();
        List<CouplingConnection> links = runtime.connections.stream()
                .filter(link -> selectedIds.contains(runtime.owner(link.first()))).toList();
        return runtime.solver.solve(definitions, links, proposed, VehicleRuntime.pins(selected, proposed), runtime.placement);
    }

    static Solution overlay(Solution base, Solution update) {
        var bodies = new LinkedHashMap<>(base.bodyPoses());
        bodies.putAll(update.bodyPoses());
        var bogeys = new LinkedHashMap<>(base.bogeyPositions());
        bogeys.putAll(update.bogeyPositions());
        var endpoints = new LinkedHashMap<>(base.endpointPoses());
        endpoints.putAll(update.endpointPoses());
        var broken = new ArrayList<>(base.brokenConnections());
        broken.addAll(update.brokenConnections());
        return new Solution(bodies, bogeys, endpoints, broken);
    }

    private static Set<UUID> carriageIds(List<Group> groups) {
        var ids = new HashSet<UUID>();
        for (Group group : groups) ids.addAll(group.ids());
        return ids;
    }

    private void failEvent(TickMotion motion, Event event, String reason) {
        var affected = event.coupling() == null ? List.of(event.first(), event.second())
                : List.of(runtime.group(runtime.owner(event.coupling().first())),
                runtime.group(runtime.owner(event.coupling().second())));
        motion.fail(carriageIds(affected), reason);
    }

    private static String failureMessage(RuntimeException failure) {
        return failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
    }

    Map<UUID, Force> forces(Group group) {
        double traction = 0, opposition = 0;
        boolean braking = false;
        for (Car car : group.cars()) {
            for (BogeyDefinition bogey : car.definition.bogeys()) {
                if (!bogey.geometry().hasWheels()) continue;
                TrainCommand control = car.controls.get(bogey.id());
                braking |= control.brake() > 0;
                traction += control.throttle() * bogey.availableTractionN(group.speed(),
                        wheelPowerMultiplier(car.definition.id()));
                opposition += control.brake() * bogey.parameters().brakeForceN()
                        + bogey.parameters().runningResistanceN(group.speed());
            }
        }
        double direction = Math.signum(group.speed() == 0 ? traction : group.speed());
        double scale = group.speed() == 0 && opposition > 0 ? Math.min(1, Math.abs(traction) / opposition) : 1;
        double multiplier = braking ? brakingMultiplier : traction != 0 ? accelerationMultiplier : 1;
        var result = new HashMap<UUID, Force>();
        for (Car car : group.cars()) {
            for (BogeyDefinition bogey : car.definition.bogeys()) {
                if (!bogey.geometry().hasWheels()) {
                    result.put(bogey.id(), new Force(0, 0, 0, 0, DriveMode.COASTING));
                    continue;
                }
                BogeyParameters parameters = bogey.parameters();
                TrainCommand control = car.controls.get(bogey.id());
                double drive = control.throttle() * bogey.availableTractionN(group.speed(),
                        wheelPowerMultiplier(car.definition.id()));
                double brake = -direction * control.brake() * parameters.brakeForceN() * scale;
                double resistance = -direction * parameters.runningResistanceN(group.speed()) * scale;
                DriveMode mode = control.brake() > 0 ? DriveMode.BRAKING
                        : drive != 0 ? DriveMode.TRACTION : DriveMode.COASTING;
                result.put(bogey.id(), new Force(drive * multiplier, brake * multiplier, resistance * multiplier,
                        mode == DriveMode.BRAKING ? control.brake()
                                : mode == DriveMode.TRACTION ? Math.abs(control.throttle()) : 0, mode));
            }
        }
        return result;
    }

    static double momentumVelocity(Group a, Group b) {
        return (a.mass() * a.speed() + b.mass() * b.speed()) / (a.mass() + b.mass());
    }

    record Force(double traction, double brake, double resistance, double load, DriveMode mode) {
        double net() { return traction + brake + resistance; }
    }

    record Event(double time, Group first, Group second, CouplingConnection coupling) {}
    record Prediction(Solution placement, Map<UUID, String> failures) {}

    static final class TickMotion {
        final Set<UUID> paused;
        final Map<UUID, String> failures = new LinkedHashMap<>();

        TickMotion(Set<UUID> paused) { this.paused = paused; }

        boolean paused(Group group) {
            return group.intersects(paused);
        }

        boolean failed(Group group) {
            return !failures.isEmpty() && group.intersects(failures.keySet());
        }

        void fail(Set<UUID> carriages, String reason) { carriages.forEach(id -> failures.putIfAbsent(id, reason)); }

        TickMotion withFailures(Map<UUID, String> additional) {
            if (additional.isEmpty()) return this;
            var result = new TickMotion(paused);
            result.failures.putAll(failures);
            result.failures.putAll(additional);
            return result;
        }
    }
}
