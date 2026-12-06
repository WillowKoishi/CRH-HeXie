package willow.train.hexie.vehicle.runtime;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import willow.train.hexie.bridge.railway.TrackGeometryView.Vector;
import willow.train.hexie.bridge.vehicle.CouplingBridge.CouplingEndpointFacing;
import willow.train.hexie.core.api.vehicle.HuntingFrame;
import willow.train.hexie.core.api.vehicle.Point3;
import willow.train.hexie.vehicle.kinematics.VehicleConstraintSolver;
import willow.train.hexie.vehicle.kinematics.VehicleConstraintSolver.BodyPose;
import willow.train.hexie.vehicle.kinematics.VehicleConstraintSolver.Solution;

/**
 * Reduced, server-owned suspension animation. This is deliberately not a wheel/rail stability model.
 * All forces are accumulated from one old state before any car advances: coupling is reciprocal,
 * independent of entity ticking order and of the client's loaded carriage subset.
 */
final class VehicleHuntingMotion {
    static final double MAX_LATERAL = .08;
    static final double MAX_YAW = Math.toRadians(.15);
    static final double MAX_ROLL = Math.toRadians(1);
    static final double MAX_LONGITUDINAL = .05;
    static final double MAX_PITCH = Math.toRadians(.35);
    private static final double BODY_OMEGA = 2 * Math.PI;
    private static final double BOGEY_HZ = 3.4;
    private static final double BODY_HZ = .9;
    private static final double BASE_WAVELENGTH = 36;
    private static final double PITCH_HEIGHT = 1.5;
    private final VehicleRuntime runtime;
    private final Map<UUID, Car> cars = new LinkedHashMap<>();
    private final Map<List<UUID>, Reference> references = new HashMap<>();
    private final Map<UUID, HuntingFrame> frames = new HashMap<>();
    private Solution presentation, presentationBase;
    private double animationIntensity = 1;

    VehicleHuntingMotion(VehicleRuntime runtime) { this.runtime = runtime; }

    /** Transient state is carried through live route copies, never persisted into a world save. */
    record SavedBogey(double phase, double secondaryPhase, double lateral, double yaw,
                        double lateralSign, double travelSign, double rate, double basePhase, double baseRate) {}
    record SavedCar(double lateral, double yaw, double roll, double lateralVelocity, double yawVelocity,
                    double rollVelocity, double strength, CarriageDefinition definition, double reference, double outputScale,
                     Point3 common, List<SavedBogey> bogeys, double baseStrength, double longitudinal, double pitch,
                     double longitudinalVelocity, double pitchVelocity, double previousSpeed, double acceleration,
                     boolean speedInitialized) {}
    record CouplingImpact(Map<UUID, Vector> velocities) {
        CouplingImpact { velocities = Map.copyOf(velocities); }
    }
    record Snapshot(Map<UUID, SavedCar> cars, double intensity) {
        static final Snapshot EMPTY = new Snapshot(Map.of(), 1);
        Snapshot { cars = Map.copyOf(cars); }
    }

    private static final class Bogey {
        double phase, secondaryPhase, previousDistance, deltaPhase, deltaSecondary;
        double lateral, yaw, rate, lateralSign = 1, travelSign = 1;
        double basePhase, deltaBase, baseRate;
    }
    private static final class Car {
        CarriageDefinition definition;
        Point3 pivot;
        Point3 common = new Point3(0, 0, 0);
        final List<Bogey> bogeys = new ArrayList<>();
        double y, yaw, roll, vy, vyaw, vroll, fy, tyaw, troll, strength;
        double longitudinal, pitch, vlongitudinal, vpitch, flongitudinal, tpitch, baseStrength;
        double previousSpeed, acceleration;
        boolean speedInitialized;
        double mass, yawInertia, rollInertia, pitchInertia, reference, outputScale = 1;
    }
    private record Reference(List<CarriageDefinition> definitions, List<Double> powers, double fallback, double speed) {}
    private record Group(List<Car> cars, List<VehicleRuntime.Connection> links, double reference) {}

    static double envelope(double ratio) {
        if (!Double.isFinite(ratio) || ratio <= .4) return 0;
        if (ratio < .5) return .25 * smooth((ratio - .4) / .1);
        if (ratio < .75) return .25 + .35 * smooth((ratio - .5) / .25);
        return .6 + .4 * smooth(Math.clamp((ratio - .75) / .25, 0, 1));
    }

    private static double smooth(double value) { return value * value * (3 - 2 * value); }

    /** Capture before the authoritative velocity merge, without changing animation or topology. */
    CouplingImpact captureImpact(UUID first, UUID second, VehicleRuntime.Group a, VehicleRuntime.Group b) {
        var ownerA = runtime.cars.get(runtime.endpointOwners.get(first));
        var ownerB = runtime.cars.get(runtime.endpointOwners.get(second));
        Vector normal = runtime.placement.bodyPoses().get(ownerA.definition.id())
                .rotate(runtime.endpoint(first).rotated(new Point3(0, 0, -1)));
        if (worldVelocity(ownerA).subtract(worldVelocity(ownerB)).dot(normal) <= 1e-4) return null;
        var velocities = new LinkedHashMap<UUID, Vector>();
        for (var group : List.of(a, b)) for (var member : group.cars())
            velocities.put(member.definition.id(), worldVelocity(member));
        return new CouplingImpact(velocities);
    }

    /**
     * The rail solver merges both consist velocities instantly. Keep the bodies' prior world
     * velocities relative to that new rail frame; the new reciprocal joint then compresses and
     * rebounds. Existing offsets/velocities survive and no repeated per-tick impulse is required.
     */
    void coupled(CouplingImpact impact, List<VehicleRuntime.Car> joined) {
        double largest = 0;
        var deltas = new HashMap<UUID, Double>();
        if (impact != null) for (var member : joined) {
            Vector old = impact.velocities.get(member.definition.id());
            if (old == null) continue;
            Vector axis = runtime.placement.bodyPoses().get(member.definition.id()).rotate(new Point3(0, 0, 1));
            double delta = old.subtract(worldVelocity(member)).dot(axis);
            deltas.put(member.definition.id(), delta);
            largest = Math.max(largest, Math.abs(delta));
        }
        double scale = animationIntensity * Math.min(1, .6 / Math.max(.6, largest));
        for (var member : joined) {
            var car = cars.get(member.definition.id());
            if (scale > 0 && deltas.containsKey(member.definition.id())) {
                car = prepare(member.definition, car == null ? 160 / 3.6 : car.reference);
                car.vlongitudinal += deltas.get(member.definition.id()) * scale;
            }
            if (car != null) {
                // Do not also interpret the velocity merge as a braking/traction acceleration.
                car.previousSpeed = localSpeed(member); car.speedInitialized = true;
            }
        }
        presentation = presentationBase = null;
    }

    private Vector travelDirection(VehicleRuntime.Car member) {
        Vector direction = new Vector(0, 0, 0);
        for (var bogey : member.definition.bogeys())
            direction = add(direction, runtime.placement.bogeyPositions().get(bogey.id()).track().tangent());
        if (direction.dot(direction) < 1e-12)
            return runtime.placement.bogeyPositions().get(member.definition.bogeys().getFirst().id()).track().tangent();
        return direction.normalized();
    }

    private Vector worldVelocity(VehicleRuntime.Car member) { return travelDirection(member).scale(member.speed); }

    private double localSpeed(VehicleRuntime.Car member) {
        var axis = runtime.placement.bodyPoses().get(member.definition.id()).rotate(new Point3(0, 0, 1));
        return member.speed * (axis.dot(travelDirection(member)) < 0 ? -1 : 1);
    }

    /** Relocation may explicitly replace rail speed without a real traction/braking step. */
    void resetSpeedHistory() {
        for (var member : runtime.cars.values()) {
            var car = cars.get(member.definition.id());
            if (car != null) { car.previousSpeed = localSpeed(member); car.speedInitialized = true; }
        }
    }

    void tick(double seconds, boolean enabled, double intensity, double fallbackMps, Set<UUID> suppressed) {
        if (!Double.isFinite(seconds) || seconds <= 0 || seconds > 1
                || !Double.isFinite(intensity) || intensity < 0 || intensity > 2
                || !Double.isFinite(fallbackMps) || fallbackMps <= 0) throw new IllegalArgumentException("Hunting settings");
        cars.keySet().retainAll(runtime.cars.keySet());
        frames.clear(); presentation = presentationBase = null;
        animationIntensity = enabled ? intensity : 0;
        if (!enabled || intensity == 0) { cars.clear(); references.clear(); return; }
        var groups = new ArrayList<Group>();
        var liveKeys = new java.util.HashSet<List<UUID>>();
        for (var group : runtime.groups()) {
            var ids = group.cars().stream().map(c -> c.definition.id()).sorted().toList();
            liveKeys.add(ids);
            double reference = referenceSpeed(group, ids, fallbackMps);
            var members = new ArrayList<Car>();
            for (var member : group.cars()) {
                var car = prepare(member.definition, reference);
                double target = suppressed.contains(member.definition.id()) ? 0 : envelope(Math.abs(member.speed) / reference) * intensity;
                car.strength += (target - car.strength) * -Math.expm1(-seconds / .18);
                if (target == 0 && car.strength < 1e-5) car.strength = 0;
                double baseTarget = suppressed.contains(member.definition.id()) ? 0 : smooth(Math.min(1, Math.abs(member.speed) / 1.2)) * intensity;
                car.baseStrength += (baseTarget - car.baseStrength) * -Math.expm1(-seconds / .3);
                if (baseTarget == 0 && car.baseStrength < 1e-5) car.baseStrength = 0;
                double speed = localSpeed(member);
                double acceleration = car.speedInitialized ? Math.clamp((speed - car.previousSpeed) / seconds, -3, 3) : 0;
                car.acceleration += (acceleration - car.acceleration) * -Math.expm1(-seconds / .08);
                if (suppressed.contains(member.definition.id()) || Math.abs(car.acceleration) < 1e-5) car.acceleration = 0;
                car.previousSpeed = speed; car.speedInitialized = true;
                for (int i = 0; i < car.bogeys.size(); i++) {
                    var b = car.bogeys.get(i);
                    double distance = runtime.motionDistance(member.definition.bogeys().get(i).id());
                    double travel = distance - b.previousDistance;
                    // Teleports are not a wheel travelling through every intervening rail point.
                    if (Math.abs(travel) > Math.max(8, Math.abs(member.speed) * seconds * 3)) travel = 0;
                    double normalizedTravel = Math.clamp(b.travelSign * travel / reference, -seconds, seconds);
                    b.deltaPhase = 2 * Math.PI * BODY_HZ * normalizedTravel;
                    b.deltaSecondary = 2 * Math.PI * BOGEY_HZ * normalizedTravel;
                    b.deltaBase = 2 * Math.PI * b.travelSign * travel / BASE_WAVELENGTH;
                    b.previousDistance = distance;
                }
                members.add(car);
            }
            alignSpatialField(members, seconds, reference);
            var links = runtime.connections.stream().filter(link -> ids.contains(runtime.endpointOwners.get(link.first()))).toList();
            groups.add(new Group(members, links, reference));
        }
        references.keySet().retainAll(liveKeys);
        int steps = Math.max(1, (int) Math.ceil(seconds / .01));
        double dt = seconds / steps;
        for (int step = 0; step < steps; step++) {
            double fraction = (step + 1.0) / steps;
            for (var group : groups) {
                if (group.cars.stream().allMatch(VehicleHuntingMotion::atRest)) continue;
                for (var car : group.cars) suspension(car, dt, fraction, intensity);
                for (var link : group.links) couple(link);
                for (var car : group.cars) advance(car, dt, intensity);
            }
        }
        for (var group : groups) {
            commonTranslation(group);
            double scale = allowedScale(group);
            for (var car : group.cars) {
                car.outputScale = scale;
                var parts = new ArrayList<HuntingFrame.Bogey>();
                for (var b : car.bogeys) {
                    b.phase = Math.IEEEremainder(b.phase + b.deltaPhase, 2 * Math.PI);
                    b.secondaryPhase = Math.IEEEremainder(b.secondaryPhase + b.deltaSecondary, 2 * Math.PI);
                    b.basePhase = Math.IEEEremainder(b.basePhase + b.deltaBase, 2 * Math.PI);
                    b.rate = b.deltaSecondary / seconds;
                    b.baseRate = b.deltaBase / seconds;
                    parts.add(bogeyFrame(car, b));
                }
                frames.put(car.definition.id(), new HuntingFrame(pose(car, scale), parts, group.reference, car.strength));
            }
        }
    }

    /** Ease newly joined route domains into one spatial field without resetting any visible phase. */
    private static void alignSpatialField(List<Car> members, double seconds, double reference) {
        var anchorCar = members.stream().min(java.util.Comparator.comparing(c -> c.definition.id())).orElseThrow();
        var anchor = anchorCar.bogeys.getFirst();
        double blend = -Math.expm1(-seconds / .8);
        for (var car : members) for (var b : car.bogeys) {
            if (b == anchor) continue;
            if (b.travelSign != anchor.travelSign) {
                b.deltaPhase = -b.deltaPhase; b.deltaSecondary = -b.deltaSecondary; b.travelSign = anchor.travelSign;
            }
            double distance = (b.previousDistance - anchor.previousDistance) * anchor.travelSign / reference;
            b.deltaPhase += Math.clamp(Math.IEEEremainder(anchor.phase + distance * 2 * Math.PI * BODY_HZ - b.phase,
                    2 * Math.PI) * blend, -.05, .05);
            b.deltaSecondary += Math.clamp(Math.IEEEremainder(anchor.secondaryPhase + distance * 2 * Math.PI * BOGEY_HZ - b.secondaryPhase,
                    2 * Math.PI) * blend, -.05, .05);
            b.deltaBase += Math.clamp(Math.IEEEremainder(anchor.basePhase
                    + (b.previousDistance - anchor.previousDistance) * anchor.travelSign / BASE_WAVELENGTH * 2 * Math.PI - b.basePhase,
                    2 * Math.PI) * blend, -.05, .05);
            b.lateralSign += (anchor.lateralSign - b.lateralSign) * blend;
        }
    }

    private Car prepare(CarriageDefinition definition, double reference) {
        Car car = cars.computeIfAbsent(definition.id(), ignored -> new Car());
        if (car.definition != null && coordinatesReversed(car.definition, definition)) reverse(car);
        car.reference = reference;
        if (car.definition != definition) {
            car.definition = definition;
            car.mass = definition.massKg();
            double length = definition.frontExtent() + definition.rearExtent();
            car.yawInertia = car.mass * Math.max(1, length * length / 12);
            car.rollInertia = car.mass * 1.5;
            car.pitchInertia = car.yawInertia + car.mass * .75;
            car.pivot = new Point3(definition.bogeys().stream().mapToDouble(b -> b.mount().bodyPoint().x()).average().orElse(0),
                    definition.bogeys().stream().mapToDouble(b -> b.mount().bodyPoint().y()).average().orElse(0),
                    definition.bogeys().stream().mapToDouble(b -> b.mount().bodyPoint().z()).average().orElse(0));
        }
        while (car.bogeys.size() > definition.bogeys().size()) car.bogeys.removeLast();
        while (car.bogeys.size() < definition.bogeys().size()) {
            int index = car.bogeys.size();
            var b = new Bogey();
            b.previousDistance = runtime.motionDistance(definition.bogeys().get(index).id());
            // One spatial field for the whole route; no random per-carriage phase offsets.
            b.phase = Math.IEEEremainder(b.previousDistance / reference * 2 * Math.PI * BODY_HZ, 2 * Math.PI);
            b.secondaryPhase = Math.IEEEremainder(b.previousDistance / reference * 2 * Math.PI * BOGEY_HZ, 2 * Math.PI);
            b.basePhase = Math.IEEEremainder(b.previousDistance / BASE_WAVELENGTH * 2 * Math.PI, 2 * Math.PI);
            car.bogeys.add(b);
        }
        return car;
    }

    private void suspension(Car car, double dt, double fraction, double intensity) {
        car.fy = car.tyaw = car.troll = 0;
        double stiffness = car.mass * BODY_OMEGA * BODY_OMEGA / car.bogeys.size();
        double damping = car.mass * 2 * .55 * BODY_OMEGA / car.bogeys.size();
        double response = -Math.expm1(-dt / .12);
        var anchor = car.bogeys.getFirst();
        double centreDistance = car.bogeys.stream().mapToDouble(b -> b.previousDistance).average().orElse(anchor.previousDistance);
        double bodyPhase = anchor.phase + anchor.deltaPhase * fraction
                + (centreDistance - anchor.previousDistance) * anchor.travelSign / car.reference * 2 * Math.PI * BODY_HZ;
        double drive = .10 * car.strength * anchor.lateralSign * Math.sin(bodyPhase);
        double basePhase = anchor.basePhase + anchor.deltaBase * fraction
                + (centreDistance - anchor.previousDistance) * anchor.travelSign / BASE_WAVELENGTH * 2 * Math.PI;
        drive += .006 * car.baseStrength * anchor.lateralSign * Math.sin(basePhase);
        for (int i = 0; i < car.bogeys.size(); i++) {
            var bogey = car.bogeys.get(i);
            Point3 mount = car.definition.bogeys().get(i).mount().bodyPoint();
            double z = mount.z() - car.pivot.z(), h = mount.y() - car.pivot.y();
            double secondary = bogey.secondaryPhase + bogey.deltaSecondary * fraction;
            double track = bogey.lateral + .007 * car.strength * bogey.lateralSign * Math.sin(secondary);
            track += .0025 * car.baseStrength * bogey.lateralSign * Math.sin(bogey.basePhase + bogey.deltaBase * fraction);
            // Equivalent low-frequency suspension excitation; coefficients are animation presets.
            double mountY = car.y + z * car.yaw - h * car.roll;
            double force = stiffness * (track + drive - mountY)
                    - damping * (car.vy + z * car.vyaw - h * car.vroll);
            car.fy += force; car.tyaw += z * force; car.troll -= h * force;
            // Rail-centred bogeys react to their body's suspension load, within a small travel budget.
            double reaction = Math.clamp(-force / (car.mass * 300), -.003, .003);
            bogey.lateral += (reaction - bogey.lateral) * response;
            bogey.yaw += (Math.clamp(car.yaw * .12, -.001, .001) - bogey.yaw) * response;
            if (car.strength == 0 && car.baseStrength == 0 && Math.abs(bogey.lateral) + Math.abs(bogey.yaw) < 1e-7)
                bogey.lateral = bogey.yaw = 0;
        }
        car.tyaw -= car.yawInertia * (BODY_OMEGA * BODY_OMEGA * .08 * car.yaw + .5 * BODY_OMEGA * car.vyaw);
        double rollTarget = -MAX_ROLL * .8 * car.y / MAX_LATERAL;
        car.troll += car.rollInertia * (BODY_OMEGA * BODY_OMEGA * (rollTarget - car.roll)
                - 2 * .7 * BODY_OMEGA * car.vroll);
        double omega = 2 * Math.PI * .9;
        car.flongitudinal = car.mass * (omega * omega * (-.025 * car.acceleration * intensity - car.longitudinal)
                - 2 * .28 * omega * car.vlongitudinal);
        car.tpitch = car.pitchInertia * (omega * omega * (-Math.toRadians(.22) * car.acceleration * intensity - car.pitch)
                - 2 * .24 * omega * car.vpitch);
    }

    private void couple(VehicleRuntime.Connection link) {
        var a = cars.get(runtime.endpointOwners.get(link.first()));
        var b = cars.get(runtime.endpointOwners.get(link.second()));
        var ea = runtime.endpoint(link.first()); var eb = runtime.endpoint(link.second());
        var pa = runtime.placement.bodyPoses().get(a.definition.id());
        var pb = runtime.placement.bodyPoses().get(b.definition.id());
        coupleAxis(a, b, ea.localPivot(), eb.localPivot(), pa, pb, new Point3(1, 0, 0),
                BODY_OMEGA * BODY_OMEGA * .12, BODY_OMEGA * .3);
        coupleAxis(a, b, ea.localPivot(), eb.localPivot(), pa, pb, new Point3(0, 0, 1), 85, 3);
    }

    private static void coupleAxis(Car a, Car b, Point3 ea, Point3 eb, BodyPose pa, BodyPose pb,
                                   Point3 axis, double stiffness, double damping) {
        var normal = add(pa.rotate(axis), pb.rotate(axis));
        double length = Math.sqrt(normal.dot(normal));
        if (length < 1e-6) normal = pa.rotate(axis);
        else normal = normal.scale(1 / length);
        double[] ja = jacobian(a, ea, pa, normal);
        double[] jb = jacobian(b, eb, pb, normal);
        double error = value(a, ja, false) - value(b, jb, false);
        double velocity = value(a, ja, true) - value(b, jb, true);
        double mass = (a.mass + b.mass) / 2;
        double force = -mass * (stiffness * error + damping * velocity);
        a.fy += force * ja[0]; a.tyaw += force * ja[1]; a.troll += force * ja[2];
        a.flongitudinal += force * ja[3]; a.tpitch += force * ja[4];
        b.fy -= force * jb[0]; b.tyaw -= force * jb[1]; b.troll -= force * jb[2];
        b.flongitudinal -= force * jb[3]; b.tpitch -= force * jb[4];
    }

    private static double[] jacobian(Car car, Point3 point, BodyPose base, Vector normal) {
        double x = point.x() - car.pivot.x(), y = point.y() - car.pivot.y(), z = point.z() - car.pivot.z();
        return new double[]{base.rotate(new Point3(1, 0, 0)).dot(normal),
                base.rotate(new Point3(z, 0, -x)).dot(normal), base.rotate(new Point3(-y, x, 0)).dot(normal),
                base.rotate(new Point3(0, 0, 1)).dot(normal), base.rotate(new Point3(0, -z, y - PITCH_HEIGHT)).dot(normal)};
    }

    private static double value(Car c, double[] row, boolean velocity) {
        return velocity ? row[0] * c.vy + row[1] * c.vyaw + row[2] * c.vroll + row[3] * c.vlongitudinal + row[4] * c.vpitch
                : row[0] * c.y + row[1] * c.yaw + row[2] * c.roll + row[3] * c.longitudinal + row[4] * c.pitch;
    }

    private static void advance(Car c, double dt, double intensity) {
        c.vy += c.fy / c.mass * dt; c.vyaw += c.tyaw / c.yawInertia * dt; c.vroll += c.troll / c.rollInertia * dt;
        c.vlongitudinal += c.flongitudinal / c.mass * dt; c.vpitch += c.tpitch / c.pitchInertia * dt;
        c.y += c.vy * dt; c.yaw += c.vyaw * dt; c.roll += c.vroll * dt;
        c.longitudinal += c.vlongitudinal * dt; c.pitch += c.vpitch * dt;
        double limit = MAX_LATERAL * intensity;
        if (Math.abs(c.y) > limit) { c.y = Math.copySign(limit, c.y); if (c.y * c.vy > 0) c.vy = 0; }
        limit = MAX_YAW * intensity;
        if (Math.abs(c.yaw) > limit) { c.yaw = Math.copySign(limit, c.yaw); if (c.yaw * c.vyaw > 0) c.vyaw = 0; }
        limit = MAX_ROLL * intensity;
        if (Math.abs(c.roll) > limit) { c.roll = Math.copySign(limit, c.roll); if (c.roll * c.vroll > 0) c.vroll = 0; }
        limit = MAX_LONGITUDINAL * intensity;
        if (Math.abs(c.longitudinal) > limit) { c.longitudinal = Math.copySign(limit, c.longitudinal); if (c.longitudinal * c.vlongitudinal > 0) c.vlongitudinal = 0; }
        limit = MAX_PITCH * intensity;
        if (Math.abs(c.pitch) > limit) { c.pitch = Math.copySign(limit, c.pitch); if (c.pitch * c.vpitch > 0) c.vpitch = 0; }
        if (c.strength == 0 && c.baseStrength == 0 && c.acceleration == 0
                && Math.abs(c.y) + Math.abs(c.yaw) + Math.abs(c.roll) + Math.abs(c.longitudinal) + Math.abs(c.pitch)
                + Math.abs(c.vy) + Math.abs(c.vyaw) + Math.abs(c.vroll) + Math.abs(c.vlongitudinal) + Math.abs(c.vpitch) < 1e-5)
            c.y = c.yaw = c.roll = c.vy = c.vyaw = c.vroll = c.longitudinal = c.pitch = c.vlongitudinal = c.vpitch = 0;
    }

    private static boolean atRest(Car c) {
        return c.strength == 0 && c.baseStrength == 0 && c.acceleration == 0
                && c.y == 0 && c.yaw == 0 && c.roll == 0 && c.vy == 0 && c.vyaw == 0 && c.vroll == 0
                && c.longitudinal == 0 && c.pitch == 0 && c.vlongitudinal == 0 && c.vpitch == 0
                && c.bogeys.stream().allMatch(b -> b.lateral == 0 && b.yaw == 0);
    }

    private void commonTranslation(Group group) {
        Vector mean = new Vector(0, 0, 0);
        double mass = 0;
        for (var car : group.cars) {
            var base = runtime.placement.bodyPoses().get(car.definition.id());
            mean = add(mean, base.rotate(new Point3(car.y, 0, car.longitudinal)).scale(car.mass)); mass += car.mass;
        }
        mean = mean.scale(1 / mass);
        for (var car : group.cars) {
            var base = runtime.placement.bodyPoses().get(car.definition.id());
            var local = new Quaterniond().rotationY(base.yaw()).rotateX(base.pitch()).rotateZ(base.roll()).conjugate()
                    .transform(new Vector3d(mean.x(), mean.y(), mean.z()));
            car.common = new Point3(local.x, local.y, local.z);
        }
    }

    /** Limit relative motion as one system, preserving the admissible common sway even at a tight joint. */
    private double allowedScale(Group group) {
        if (reachable(group, 1)) return 1;
        double low = 0, high = 1;
        for (int i = 0; i < 14; i++) {
            double middle = (low + high) / 2;
            if (reachable(group, middle)) low = middle; else high = middle;
        }
        return low;
    }

    private boolean reachable(Group group, double scale) {
        for (var link : group.links) {
            var a = runtime.endpoint(link.first()); var b = runtime.endpoint(link.second());
            var ca = cars.get(runtime.endpointOwners.get(link.first())); var cb = cars.get(runtime.endpointOwners.get(link.second()));
            BodyPose pa = presented(runtime.placement.bodyPoses().get(ca.definition.id()), pose(ca, scale));
            BodyPose pb = presented(runtime.placement.bodyPoses().get(cb.definition.id()), pose(cb, scale));
            var pair = VehicleConstraintSolver.presentationCouplers(a, pa, b, pb);
            double gap = distance(pair.get(0).complete(), pair.get(1).complete());
            var oldA = runtime.placement.endpointPoses().get(a.id()); var oldB = runtime.placement.endpointPoses().get(b.id());
            double allowance = Math.max(a.maxExtension() + b.maxExtension(), distance(oldA.complete(), oldB.complete()));
            if (gap > allowance + 1e-5) return false;
            // Keep the two registered body mounts on their original longitudinal sides.
            var baseA = runtime.placement.bodyPoses().get(ca.definition.id()).transform(a.localPivot());
            var baseB = runtime.placement.bodyPoses().get(cb.definition.id()).transform(b.localPivot());
            var delta = pb.transform(b.localPivot()).subtract(pa.transform(a.localPivot()));
            if (delta.dot(baseB.subtract(baseA)) < 0) return false;
        }
        return true;
    }

    private double referenceSpeed(VehicleRuntime.Group group, List<UUID> key, double fallback) {
        var definitions = group.cars().stream().map(c -> c.definition).toList();
        var powers = group.cars().stream().map(c -> runtime.wheelPowerMultiplier(c.definition.id())).toList();
        var old = references.get(key);
        if (old != null && old.definitions.equals(definitions) && old.powers.equals(powers) && old.fallback == fallback) return old.speed;
        double result = fallback;
        if (netForce(group, 0) > 0) {
            double upper = 1;
            while (upper < 4096 && netForce(group, upper) > 0) upper *= 2;
            if (netForce(group, upper) <= 0) {
                double lower = 0;
                for (int i = 0; i < 48; i++) {
                    double middle = (lower + upper) / 2;
                    if (netForce(group, middle) > 0) lower = middle; else upper = middle;
                }
                if (upper > .1) result = upper;
            }
        }
        references.put(key, new Reference(definitions, powers, fallback, result));
        return result;
    }

    private double netForce(VehicleRuntime.Group group, double speed) {
        double result = 0;
        for (var car : group.cars()) for (var b : car.definition.bogeys())
            result += b.availableTractionN(speed, runtime.wheelPowerMultiplier(car.definition.id())) - b.parameters().runningResistanceN(speed);
        return result;
    }

    HuntingFrame frame(UUID id) { return frames.getOrDefault(id, HuntingFrame.NONE); }

    Solution placement() {
        if (presentation != null && presentationBase == runtime.placement) return presentation;
        presentationBase = runtime.placement;
        var bodies = new LinkedHashMap<>(runtime.placement.bodyPoses());
        boolean changed = false;
        for (var entry : frames.entrySet()) if (!entry.getValue().body().equals(HuntingFrame.Pose.ZERO)) {
            var base = bodies.get(entry.getKey());
            if (base != null) { bodies.put(entry.getKey(), presented(base, entry.getValue().body())); changed = true; }
        }
        return presentation = changed ? VehicleConstraintSolver.presentation(runtime.placement, runtime.definitions(), runtime.connections, bodies) : runtime.placement;
    }

    private static HuntingFrame.Pose pose(Car car, double scale) {
        if (car.y == 0 && car.yaw == 0 && car.roll == 0 && car.longitudinal == 0 && car.pitch == 0
                && car.common.x() == 0 && car.common.y() == 0 && car.common.z() == 0)
            return HuntingFrame.Pose.ZERO;
        double yaw = car.yaw * scale, roll = car.roll * scale, pitch = car.pitch * scale;
        var rotation = new BodyPose(new Vector(0, 0, 0), yaw, pitch, roll);
        var rotated = rotation.rotate(car.pivot);
        // Pitch about the approximate body mass centre, retaining the existing yaw/roll support pivot.
        var height = new BodyPose(new Vector(0, 0, 0), yaw, pitch, 0).rotate(new Point3(0, PITCH_HEIGHT, 0));
        return new HuntingFrame.Pose(new Point3(car.pivot.x() + car.y * scale - rotated.x() - height.x() + car.common.x() * (1 - scale),
                car.pivot.y() - rotated.y() + PITCH_HEIGHT - height.y() + car.common.y() * (1 - scale),
                car.pivot.z() + car.longitudinal * scale - rotated.z() - height.z() + car.common.z() * (1 - scale)), yaw, pitch, roll);
    }

    static BodyPose presented(BodyPose base, HuntingFrame.Pose pose) {
        var rotation = new Quaterniond().rotationY(base.yaw()).rotateX(base.pitch()).rotateZ(base.roll())
                .rotateY(pose.yaw()).rotateX(pose.pitch()).rotateZ(pose.roll());
        var angles = rotation.getEulerAnglesYXZ(new Vector3d());
        var shift = base.rotate(pose.offset());
        return new BodyPose(add(base.position(), shift), angles.y, angles.x, angles.z);
    }

    private static HuntingFrame.Bogey bogeyFrame(Car car, Bogey b) {
        return new HuntingFrame.Bogey(b.lateral, b.yaw, .007 * car.strength * b.lateralSign,
                Math.toRadians(.4) * car.strength, b.secondaryPhase, b.rate,
                .0025 * car.baseStrength * b.lateralSign, Math.toRadians(.04) * car.baseStrength, b.basePhase, b.baseRate);
    }

    Snapshot snapshot() {
        var saved = new LinkedHashMap<UUID, SavedCar>();
        cars.forEach((id, c) -> saved.put(id, new SavedCar(c.y, c.yaw, c.roll, c.vy, c.vyaw, c.vroll, c.strength, c.definition,
                c.reference, c.outputScale, c.common, c.bogeys.stream().map(b -> new SavedBogey(b.phase, b.secondaryPhase, b.lateral,
                        b.yaw, b.lateralSign, b.travelSign, b.rate, b.basePhase, b.baseRate)).toList(),
                c.baseStrength, c.longitudinal, c.pitch, c.vlongitudinal, c.vpitch, c.previousSpeed, c.acceleration, c.speedInitialized)));
        return new Snapshot(saved, animationIntensity);
    }

    void restore(Snapshot snapshot) {
        animationIntensity = snapshot.intensity;
        frames.keySet().retainAll(runtime.cars.keySet());
        presentation = presentationBase = null;
        for (var entry : snapshot.cars.entrySet()) {
            var definition = runtime.cars.get(entry.getKey());
            if (definition == null) continue;
            var c = prepare(definition.definition, 1);
            var s = entry.getValue();
            c.y = s.lateral; c.yaw = s.yaw; c.roll = s.roll;
            c.vy = s.lateralVelocity; c.vyaw = s.yawVelocity; c.vroll = s.rollVelocity; c.strength = s.strength;
            c.reference = s.reference; c.outputScale = s.outputScale;
            c.common = s.common;
            c.baseStrength = s.baseStrength; c.longitudinal = s.longitudinal; c.pitch = s.pitch;
            c.vlongitudinal = s.longitudinalVelocity; c.vpitch = s.pitchVelocity;
            c.previousSpeed = s.previousSpeed; c.acceleration = s.acceleration; c.speedInitialized = s.speedInitialized;
            for (int i = 0; i < Math.min(c.bogeys.size(), s.bogeys.size()); i++) {
                var b = c.bogeys.get(i); var old = s.bogeys.get(i);
                b.phase = old.phase; b.secondaryPhase = old.secondaryPhase; b.lateral = old.lateral; b.yaw = old.yaw;
                b.lateralSign = old.lateralSign; b.travelSign = old.travelSign;
                b.rate = old.rate;
                b.basePhase = old.basePhase; b.baseRate = old.baseRate;
            }
            if (coordinatesReversed(s.definition, c.definition)) reverse(c);
            frames.put(entry.getKey(), new HuntingFrame(pose(c, c.outputScale), c.bogeys.stream().map(b -> bogeyFrame(c, b)).toList(), c.reference, c.strength));
        }
    }

    private static void reverse(Car c) {
        c.y = -c.y; c.vy = -c.vy; c.roll = -c.roll; c.vroll = -c.vroll;
        c.longitudinal = -c.longitudinal; c.vlongitudinal = -c.vlongitudinal; c.pitch = -c.pitch; c.vpitch = -c.vpitch;
        c.previousSpeed = -c.previousSpeed; c.acceleration = -c.acceleration;
        c.common = new Point3(-c.common.x(), c.common.y(), -c.common.z());
        for (var b : c.bogeys) { b.lateral = -b.lateral; b.lateralSign = -b.lateralSign; b.travelSign = -b.travelSign; }
    }
    private static boolean coordinatesReversed(CarriageDefinition before, CarriageDefinition after) {
        if (before == after || before.bogeys().size() != after.bogeys().size()) return false;
        boolean marker = false;
        for (int i = 0; i < before.bogeys().size(); i++) {
            var a = before.bogeys().get(i); var b = after.bogeys().get(i);
            if (!a.id().equals(b.id())) return false;
            var p = a.mount().bodyPoint(); var q = b.mount().bodyPoint();
            if (Math.abs(p.x() + q.x()) + Math.abs(p.z() + q.z()) > 1e-6) return false;
            marker |= Math.abs(p.x()) + Math.abs(p.z()) > 1e-6;
        }
        if (marker) return true;
        for (var a : before.couplings()) for (var b : after.couplings()) if (a.id().equals(b.id())) {
            boolean opposite = switch (a.facing()) {
                case NORTH -> b.facing() == CouplingEndpointFacing.SOUTH;
                case SOUTH -> b.facing() == CouplingEndpointFacing.NORTH;
                case EAST -> b.facing() == CouplingEndpointFacing.WEST;
                case WEST -> b.facing() == CouplingEndpointFacing.EAST;
            };
            if (opposite) return true;
        }
        return false;
    }
    private static Vector add(Vector a, Vector b) { return new Vector(a.x() + b.x(), a.y() + b.y(), a.z() + b.z()); }
    private static double distance(Vector a, Vector b) { var d = a.subtract(b); return Math.sqrt(d.dot(d)); }
}
