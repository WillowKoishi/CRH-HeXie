package willow.train.hexie.consist.hunting;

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
import willow.train.hexie.base.math.MathClamp;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.base.math.Quat;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.track.graph.TrackGeometry.Vector;

/**
 * Suspension and hunting animation based on the model in revision {@code 9495a724},
 * driven locally on the client via {@link ClientHuntingController}.
 *
 * <p>Deliberately presentation-only (does not alter authoritative wheel/rail kinematics). All forces
 * are accumulated from one old state before any car advances so coupling is reciprocal and
 * independent of tick ordering:
 * <ul>
 *   <li>Low-speed gentle lateral sway continuously linked to travel distance ({@code BASE_WAVELENGTH = 36m});</li>
 *   <li>High-speed hunting lateral oscillation, yaw, body roll, and bogey waves ({@code 0.9 Hz} / {@code 3.4 Hz});</li>
 *   <li>Acceleration/braking longitudinal sway &amp; body pitch about {@code PITCH_HEIGHT = 1.5m};</li>
 *   <li>Coupling impact longitudinal compression &amp; rebound from pre-coupling velocity delta (without false braking);</li>
 *   <li>Speed history reset on teleport/relocation/spawn/rearrange so instant jumps never trigger false surge/pitch.</li>
 * </ul>
 */
public final class VehicleHuntingMotion {
    public static final double MAX_LATERAL = 0.08;
    public static final double MAX_YAW = Math.toRadians(0.15);
    public static final double MAX_ROLL = Math.toRadians(1.0);
    public static final double MAX_LONGITUDINAL = 0.05;
    public static final double MAX_PITCH = Math.toRadians(0.35);
    private static final double BODY_OMEGA = 2.0 * Math.PI;
    private static final double BOGEY_HZ = 3.4;
    private static final double BODY_HZ = 0.9;
    private static final double BASE_WAVELENGTH = 36.0;
    private static final double PITCH_HEIGHT = 1.5;

    /** R_y(yaw) * R_x(pitch) * R_z(roll) body pose matching {@code VehicleConstraintSolver.BodyPose}. */
    public record BodyPose(Vector position, double yaw, double pitch, double roll) {
        public Vector rotate(Point3 point) {
            double cr = Math.cos(roll), sr = Math.sin(roll);
            double cp = Math.cos(pitch), sp = Math.sin(pitch);
            double cy = Math.cos(yaw), sy = Math.sin(yaw);
            double x = cr * point.x() - sr * point.y();
            double y = sr * point.x() + cr * point.y();
            double z = sp * y + cp * point.z();
            y = cp * y - sp * point.z();
            return new Vector(cy * x + sy * z, y, -sy * x + cy * z);
        }

        public Vector transform(Point3 point) {
            return add(position, rotate(point));
        }
    }

    /** World-space coupler endpoint geometry for presentation reach checks. */
    public record EndpointPose(Vector pivot, Vector start, Vector complete) {}

    /** Read-only runtime adapter keeping {@code consist.hunting} strictly independent of {@code running.*}. */
    public interface RuntimeAccess {
        Set<UUID> carriageIds();
        CarriageDefinition definition(UUID carriageId);
        double speed(UUID carriageId);
        double motionDistance(UUID bogeyId);
        double wheelPowerMultiplier(UUID carriageId);
        BodyPose bodyPose(UUID carriageId);
        Vector bogeyTangent(UUID bogeyId);
        EndpointPose endpointPose(UUID endpointId);
        List<List<UUID>> consistGroups();
        List<CouplingConnection> connections();
        UUID endpointOwner(UUID endpointId);
        CouplingEndpoint endpoint(UUID endpointId);
    }

    /** Transient state carried through live route transfers, never persisted into world saves. */
    public record SavedBogey(
            double phase, double secondaryPhase, double lateral, double yaw,
            double lateralSign, double travelSign, double rate, double basePhase, double baseRate) {}

    public record SavedCar(
            double lateral, double yaw, double roll, double lateralVelocity, double yawVelocity,
            double rollVelocity, double strength, CarriageDefinition definition, double reference, double outputScale,
            Point3 common, List<SavedBogey> bogeys, double baseStrength, double longitudinal, double pitch,
            double longitudinalVelocity, double pitchVelocity, double previousSpeed, double acceleration,
            boolean speedInitialized) {
        public SavedCar {
            bogeys = List.copyOf(bogeys);
        }
    }

    public record CouplingImpact(Map<UUID, Vector> velocities) {
        public CouplingImpact {
            velocities = Map.copyOf(velocities);
        }
    }

    public record Snapshot(Map<UUID, SavedCar> cars, double intensity) {
        public static final Snapshot EMPTY = new Snapshot(Map.of(), 1.0);

        public Snapshot {
            cars = Map.copyOf(cars);
        }
    }

    private static final class Bogey {
        double phase, secondaryPhase, previousDistance, deltaPhase, deltaSecondary;
        double lateral, yaw, rate, lateralSign = 1.0, travelSign = 1.0;
        double basePhase, deltaBase, baseRate;
    }

    private static final class Car {
        CarriageDefinition definition;
        Point3 pivot;
        Point3 common = new Point3(0.0, 0.0, 0.0);
        final List<Bogey> bogeys = new ArrayList<>();
        double y, yaw, roll, vy, vyaw, vroll, fy, tyaw, troll, strength;
        double longitudinal, pitch, vlongitudinal, vpitch, flongitudinal, tpitch, baseStrength;
        double previousSpeed, acceleration;
        boolean speedInitialized;
        double mass, yawInertia, rollInertia, pitchInertia, reference, outputScale = 1.0;
    }

    private record Reference(List<CarriageDefinition> definitions, List<Double> powers, double fallback, double speed) {}
    private record Group(List<Car> cars, List<CouplingConnection> links, double reference) {}

    private final RuntimeAccess runtime;
    private final Map<UUID, Car> cars = new LinkedHashMap<>();
    private final Map<List<UUID>, Reference> references = new HashMap<>();
    private final Map<UUID, HuntingFrame> frames = new HashMap<>();
    private double animationIntensity = 1.0;

    public VehicleHuntingMotion(RuntimeAccess runtime) {
        this.runtime = Objects.requireNonNull(runtime, "runtime");
    }

    public static double envelope(double ratio) {
        if (!Double.isFinite(ratio) || ratio <= 0.4) return 0.0;
        if (ratio < 0.5) return 0.25 * smooth((ratio - 0.4) / 0.1);
        if (ratio < 0.75) return 0.25 + 0.35 * smooth((ratio - 0.5) / 0.25);
        return 0.6 + 0.4 * smooth(MathClamp.clamp((ratio - 0.75) / 0.25, 0.0, 1.0));
    }

    private static double smooth(double value) {
        return value * value * (3.0 - 2.0 * value);
    }

    /** Capture before the authoritative velocity merge, without changing animation or topology. */
    public CouplingImpact captureImpact(UUID firstEndpoint, UUID secondEndpoint, List<UUID> groupA, List<UUID> groupB) {
        UUID ownerA = runtime.endpointOwner(firstEndpoint);
        UUID ownerB = runtime.endpointOwner(secondEndpoint);
        BodyPose poseA = runtime.bodyPose(ownerA);
        if (poseA == null) return null;
        Vector normal = poseA.rotate(runtime.endpoint(firstEndpoint).rotated(new Point3(0.0, 0.0, -1.0)));
        if (worldVelocity(ownerA).subtract(worldVelocity(ownerB)).dot(normal) <= 1e-4) return null;
        var velocities = new LinkedHashMap<UUID, Vector>();
        for (UUID id : groupA) {
            velocities.put(id, worldVelocity(id));
        }
        for (UUID id : groupB) {
            velocities.put(id, worldVelocity(id));
        }
        return new CouplingImpact(velocities);
    }

    /**
     * The rail solver merges both consist velocities instantly. Retain the bodies' prior world
     * velocities relative to the new rail frame so the new reciprocal joint compresses and rebounds,
     * while resetting speed history so the velocity jump is never interpreted as braking/traction.
     */
    public void coupled(CouplingImpact impact, List<UUID> joinedCarriages) {
        double largest = 0.0;
        var deltas = new HashMap<UUID, Double>();
        if (impact != null) {
            for (UUID id : joinedCarriages) {
                Vector old = impact.velocities.get(id);
                BodyPose pose = runtime.bodyPose(id);
                if (old == null || pose == null) continue;
                Vector axis = pose.rotate(new Point3(0.0, 0.0, 1.0));
                double delta = old.subtract(worldVelocity(id)).dot(axis);
                deltas.put(id, delta);
                largest = Math.max(largest, Math.abs(delta));
            }
        }
        double scale = animationIntensity * Math.min(1.0, 0.6 / Math.max(0.6, largest));
        for (UUID id : joinedCarriages) {
            Car car = cars.get(id);
            if (scale > 0.0 && deltas.containsKey(id)) {
                car = prepare(runtime.definition(id), car == null ? 160.0 / 3.6 : car.reference);
                car.vlongitudinal += deltas.get(id) * scale;
            }
            if (car != null) {
                car.previousSpeed = localSpeed(id);
                car.speedInitialized = true;
            }
        }
    }

    /** Relocation / spawn / rearrange may replace rail speed without a physical traction/braking step. */
    public void resetSpeedHistory() {
        for (UUID id : runtime.carriageIds()) {
            resetSpeedHistory(id);
        }
    }

    /** Resets speed history for a single carriage after teleport, snap, or orientation flip. */
    public void resetSpeedHistory(UUID carriageId) {
        if (carriageId == null) return;
        Car car = cars.get(carriageId);
        if (car != null) {
            car.previousSpeed = localSpeed(carriageId);
            car.speedInitialized = true;
        }
    }

    void clear() {
        cars.clear();
        references.clear();
        frames.clear();
    }

    void removeCarriage(UUID id) {
        cars.remove(id);
        frames.remove(id);
        references.keySet().removeIf(ids -> ids.contains(id));
    }

    public void tick(double seconds, boolean enabled, double intensity, double fallbackMps, Set<UUID> suppressed) {
        tick(seconds, enabled, intensity, fallbackMps, suppressed, runtime.carriageIds());
    }

    // Visibility limits the set of groups we simulate, not the lifetime of their phase.
    void tick(double seconds, boolean enabled, double intensity, double fallbackMps,
              Set<UUID> suppressed, Set<UUID> retainedCars) {
        if (!Double.isFinite(seconds) || seconds <= 0.0 || seconds > 1.0
                || !Double.isFinite(intensity) || intensity < 0.0 || intensity > 2.0
                || !Double.isFinite(fallbackMps) || fallbackMps <= 0.0) {
            throw new IllegalArgumentException("Invalid hunting settings");
        }
        cars.keySet().retainAll(retainedCars);
        frames.clear();
        animationIntensity = enabled ? intensity : 0.0;
        if (!enabled || intensity == 0.0) {
            cars.clear();
            references.clear();
            return;
        }
        Set<UUID> safeSuppressed = suppressed != null ? suppressed : Set.of();
        var groups = new ArrayList<Group>();
        var liveKeys = new HashSet<List<UUID>>();
        List<CouplingConnection> allConnections = runtime.connections();
        for (List<UUID> groupIds : runtime.consistGroups()) {
            if (groupIds.isEmpty()) continue;
            var sortedIds = new ArrayList<>(groupIds);
            sortedIds.sort(Comparator.naturalOrder());
            List<UUID> key = List.copyOf(sortedIds);
            liveKeys.add(key);
            double reference = referenceSpeed(groupIds, key, fallbackMps);
            var members = new ArrayList<Car>(groupIds.size());
            for (UUID carId : groupIds) {
                CarriageDefinition def = runtime.definition(carId);
                double memberSpeed = runtime.speed(carId);
                Car car = prepare(def, reference);
                boolean isSuppressed = safeSuppressed.contains(carId);
                double target = isSuppressed ? 0.0 : envelope(Math.abs(memberSpeed) / reference) * intensity;
                car.strength += (target - car.strength) * -Math.expm1(-seconds / 0.18);
                if (target == 0.0 && car.strength < 1e-5) car.strength = 0.0;

                double baseTarget = isSuppressed ? 0.0 : smooth(Math.min(1.0, Math.abs(memberSpeed) / 1.2)) * intensity;
                car.baseStrength += (baseTarget - car.baseStrength) * -Math.expm1(-seconds / 0.3);
                if (baseTarget == 0.0 && car.baseStrength < 1e-5) car.baseStrength = 0.0;

                double speed = localSpeed(carId);
                double acceleration = car.speedInitialized
                        ? MathClamp.clamp((speed - car.previousSpeed) / seconds, -3.0, 3.0)
                        : 0.0;
                car.acceleration += (acceleration - car.acceleration) * -Math.expm1(-seconds / 0.08);
                if (isSuppressed || Math.abs(car.acceleration) < 1e-5) car.acceleration = 0.0;
                car.previousSpeed = speed;
                car.speedInitialized = true;

                List<BogeyDefinition> bogeyDefs = def.bogeys();
                for (int i = 0; i < car.bogeys.size(); i++) {
                    Bogey b = car.bogeys.get(i);
                    double distance = runtime.motionDistance(bogeyDefs.get(i).id());
                    double travel = distance - b.previousDistance;
                    // Teleports are not a wheel travelling through every intervening rail point.
                    if (Math.abs(travel) > Math.max(8.0, Math.abs(memberSpeed) * seconds * 3.0)) travel = 0.0;
                    double normalizedTravel = MathClamp.clamp(b.travelSign * travel / reference, -seconds, seconds);
                    b.deltaPhase = 2.0 * Math.PI * BODY_HZ * normalizedTravel;
                    b.deltaSecondary = 2.0 * Math.PI * BOGEY_HZ * normalizedTravel;
                    b.deltaBase = 2.0 * Math.PI * b.travelSign * travel / BASE_WAVELENGTH;
                    b.previousDistance = distance;
                }
                members.add(car);
            }
            alignSpatialField(members, seconds, reference);
            Set<UUID> groupSet = new HashSet<>(groupIds);
            var links = new ArrayList<CouplingConnection>();
            for (CouplingConnection link : allConnections) {
                if (groupSet.contains(runtime.endpointOwner(link.first()))) {
                    links.add(link);
                }
            }
            groups.add(new Group(members, links, reference));
        }
        references.keySet().retainAll(liveKeys);

        int steps = Math.max(1, (int) Math.ceil(seconds / 0.01));
        double dt = seconds / steps;
        for (int step = 0; step < steps; step++) {
            double fraction = (step + 1.0) / steps;
            for (Group group : groups) {
                if (allAtRest(group.cars)) continue;
                for (Car car : group.cars) suspension(car, dt, fraction, intensity);
                for (CouplingConnection link : group.links) couple(link);
                for (Car car : group.cars) advance(car, dt, intensity);
            }
        }

        for (Group group : groups) {
            commonTranslation(group);
            double scale = allowedScale(group);
            for (Car car : group.cars) {
                car.outputScale = scale;
                var parts = new ArrayList<HuntingFrame.Bogey>(car.bogeys.size());
                for (Bogey b : car.bogeys) {
                    b.phase = Math.IEEEremainder(b.phase + b.deltaPhase, 2.0 * Math.PI);
                    b.secondaryPhase = Math.IEEEremainder(b.secondaryPhase + b.deltaSecondary, 2.0 * Math.PI);
                    b.basePhase = Math.IEEEremainder(b.basePhase + b.deltaBase, 2.0 * Math.PI);
                    b.rate = b.deltaSecondary / seconds;
                    b.baseRate = b.deltaBase / seconds;
                    parts.add(bogeyFrame(car, b));
                }
                frames.put(car.definition.id(), new HuntingFrame(pose(car, scale), parts, group.reference, car.strength));
            }
        }
    }

    public HuntingFrame frame(UUID carriageId) {
        return carriageId == null ? HuntingFrame.ZERO : frames.getOrDefault(carriageId, HuntingFrame.ZERO);
    }

    public Snapshot snapshot() {
        var saved = new LinkedHashMap<UUID, SavedCar>();
        cars.forEach((id, c) -> {
            var savedBogeys = new ArrayList<SavedBogey>(c.bogeys.size());
            for (Bogey b : c.bogeys) {
                savedBogeys.add(new SavedBogey(
                        b.phase, b.secondaryPhase, b.lateral, b.yaw,
                        b.lateralSign, b.travelSign, b.rate, b.basePhase, b.baseRate));
            }
            saved.put(id, new SavedCar(
                    c.y, c.yaw, c.roll, c.vy, c.vyaw, c.vroll, c.strength, c.definition,
                    c.reference, c.outputScale, c.common, savedBogeys,
                    c.baseStrength, c.longitudinal, c.pitch, c.vlongitudinal, c.vpitch,
                    c.previousSpeed, c.acceleration, c.speedInitialized));
        });
        return new Snapshot(saved, animationIntensity);
    }

    public void restore(Snapshot snapshot) {
        if (snapshot == null) return;
        animationIntensity = snapshot.intensity;
        Set<UUID> live = runtime.carriageIds();
        frames.keySet().retainAll(live);
        for (var entry : snapshot.cars.entrySet()) {
            if (!live.contains(entry.getKey())) continue;
            CarriageDefinition def = runtime.definition(entry.getKey());
            Car c = prepare(def, 1.0);
            SavedCar s = entry.getValue();
            c.y = s.lateral;
            c.yaw = s.yaw;
            c.roll = s.roll;
            c.vy = s.lateralVelocity;
            c.vyaw = s.yawVelocity;
            c.vroll = s.rollVelocity;
            c.strength = s.strength;
            c.reference = s.reference;
            c.outputScale = s.outputScale;
            c.common = s.common;
            c.baseStrength = s.baseStrength;
            c.longitudinal = s.longitudinal;
            c.pitch = s.pitch;
            c.vlongitudinal = s.longitudinalVelocity;
            c.vpitch = s.pitchVelocity;
            c.previousSpeed = s.previousSpeed;
            c.acceleration = s.acceleration;
            c.speedInitialized = s.speedInitialized;
            int n = Math.min(c.bogeys.size(), s.bogeys.size());
            for (int i = 0; i < n; i++) {
                Bogey b = c.bogeys.get(i);
                SavedBogey old = s.bogeys.get(i);
                b.phase = old.phase;
                b.secondaryPhase = old.secondaryPhase;
                b.lateral = old.lateral;
                b.yaw = old.yaw;
                b.lateralSign = old.lateralSign;
                b.travelSign = old.travelSign;
                b.rate = old.rate;
                b.basePhase = old.basePhase;
                b.baseRate = old.baseRate;
            }
            if (coordinatesReversed(s.definition, c.definition)) {
                reverse(c);
            }
            var parts = new ArrayList<HuntingFrame.Bogey>(c.bogeys.size());
            for (Bogey b : c.bogeys) {
                parts.add(bogeyFrame(c, b));
            }
            frames.put(entry.getKey(), new HuntingFrame(pose(c, c.outputScale), parts, c.reference, c.strength));
        }
    }

    /** Composes a base {@link BodyPose} with a {@link HuntingFrame.Pose} in Euler YXZ coordinates. */
    public static BodyPose presented(BodyPose base, HuntingFrame.Pose pose) {
        if (pose.isZero()) return base;
        Quat combined = Quat.fromEulerYXZ(base.yaw(), base.pitch(), base.roll())
                .mul(Quat.fromEulerYXZ(pose.yaw(), pose.pitch(), pose.roll()))
                .normalize();
        double[] yxz = toEulerYXZ(combined);
        Vector shift = base.rotate(pose.offset());
        return new BodyPose(add(base.position(), shift), yxz[0], yxz[1], yxz[2]);
    }

    /** Exact YXZ Euler extraction matching {@code R_y(yaw) * R_x(pitch) * R_z(roll)}. */
    private static double[] toEulerYXZ(Quat q) {
        Vec colX = q.rotate(new Vec(1.0, 0.0, 0.0));
        Vec colY = q.rotate(new Vec(0.0, 1.0, 0.0));
        Vec colZ = q.rotate(new Vec(0.0, 0.0, 1.0));
        double pitch = Math.asin(MathClamp.clamp(-colZ.y(), -1.0, 1.0));
        double yaw;
        double roll;
        if (Math.cos(pitch) > 1e-6) {
            yaw = Math.atan2(colZ.x(), colZ.z());
            roll = Math.atan2(colX.y(), colY.y());
        } else {
            yaw = Math.atan2(-colX.z(), colX.x());
            roll = 0.0;
        }
        return new double[]{yaw, pitch, roll};
    }

    // ==================== Internal Physics & Solver Helpers ====================

    private Vector travelDirection(UUID carId) {
        CarriageDefinition def = runtime.definition(carId);
        Vector direction = new Vector(0.0, 0.0, 0.0);
        for (BogeyDefinition bogey : def.bogeys()) {
            Vector t = runtime.bogeyTangent(bogey.id());
            if (t != null) direction = add(direction, t);
        }
        if (direction.dot(direction) < 1e-12) {
            Vector first = runtime.bogeyTangent(def.bogeys().get(0).id());
            return first != null ? first : new Vector(0.0, 0.0, -1.0);
        }
        return direction.normalized();
    }

    private Vector worldVelocity(UUID carId) {
        return travelDirection(carId).scale(runtime.speed(carId));
    }

    private double localSpeed(UUID carId) {
        BodyPose pose = runtime.bodyPose(carId);
        if (pose == null) return runtime.speed(carId);
        Vector axis = pose.rotate(new Point3(0.0, 0.0, 1.0));
        return runtime.speed(carId) * (axis.dot(travelDirection(carId)) < 0.0 ? -1.0 : 1.0);
    }

    /** Ease newly joined route domains into one spatial field without resetting any visible phase. */
    private static void alignSpatialField(List<Car> members, double seconds, double reference) {
        Car anchorCar = members.get(0);
        for (int i = 1; i < members.size(); i++) {
            if (members.get(i).definition.id().compareTo(anchorCar.definition.id()) < 0) {
                anchorCar = members.get(i);
            }
        }
        Bogey anchor = anchorCar.bogeys.get(0);
        double blend = -Math.expm1(-seconds / 0.8);
        for (Car car : members) {
            for (Bogey b : car.bogeys) {
                if (b == anchor) continue;
                if (b.travelSign != anchor.travelSign) {
                    b.deltaPhase = -b.deltaPhase;
                    b.deltaSecondary = -b.deltaSecondary;
                    b.travelSign = anchor.travelSign;
                }
                double distance = (b.previousDistance - anchor.previousDistance) * anchor.travelSign / reference;
                b.deltaPhase += MathClamp.clamp(
                        Math.IEEEremainder(anchor.phase + distance * 2.0 * Math.PI * BODY_HZ - b.phase, 2.0 * Math.PI) * blend,
                        -0.05, 0.05);
                b.deltaSecondary += MathClamp.clamp(
                        Math.IEEEremainder(anchor.secondaryPhase + distance * 2.0 * Math.PI * BOGEY_HZ - b.secondaryPhase, 2.0 * Math.PI) * blend,
                        -0.05, 0.05);
                b.deltaBase += MathClamp.clamp(
                        Math.IEEEremainder(anchor.basePhase
                                + (b.previousDistance - anchor.previousDistance) * anchor.travelSign / BASE_WAVELENGTH * 2.0 * Math.PI - b.basePhase,
                                2.0 * Math.PI) * blend,
                        -0.05, 0.05);
                b.lateralSign += (anchor.lateralSign - b.lateralSign) * blend;
            }
        }
    }

    private Car prepare(CarriageDefinition definition, double reference) {
        Car car = cars.computeIfAbsent(definition.id(), ignored -> new Car());
        if (car.definition != null && coordinatesReversed(car.definition, definition)) {
            reverse(car);
        }
        car.reference = reference;
        if (car.definition != definition) {
            car.definition = definition;
            car.mass = definition.massKg();
            double length = definition.frontExtent() + definition.rearExtent();
            car.yawInertia = car.mass * Math.max(1.0, length * length / 12.0);
            car.rollInertia = car.mass * 1.5;
            car.pitchInertia = car.yawInertia + car.mass * 0.75;
            List<BogeyDefinition> bogeys = definition.bogeys();
            double sx = 0.0, sy = 0.0, sz = 0.0;
            for (BogeyDefinition bd : bogeys) {
                Point3 p = bd.mount().bodyPoint();
                sx += p.x();
                sy += p.y();
                sz += p.z();
            }
            double inv = bogeys.isEmpty() ? 0.0 : 1.0 / bogeys.size();
            car.pivot = new Point3(sx * inv, sy * inv, sz * inv);
        }
        List<BogeyDefinition> bogeys = definition.bogeys();
        while (car.bogeys.size() > bogeys.size()) {
            car.bogeys.remove(car.bogeys.size() - 1);
        }
        while (car.bogeys.size() < bogeys.size()) {
            int index = car.bogeys.size();
            Bogey b = new Bogey();
            b.previousDistance = runtime.motionDistance(bogeys.get(index).id());
            b.phase = Math.IEEEremainder(b.previousDistance / reference * 2.0 * Math.PI * BODY_HZ, 2.0 * Math.PI);
            b.secondaryPhase = Math.IEEEremainder(b.previousDistance / reference * 2.0 * Math.PI * BOGEY_HZ, 2.0 * Math.PI);
            b.basePhase = Math.IEEEremainder(b.previousDistance / BASE_WAVELENGTH * 2.0 * Math.PI, 2.0 * Math.PI);
            car.bogeys.add(b);
        }
        return car;
    }

    private void suspension(Car car, double dt, double fraction, double intensity) {
        car.fy = car.tyaw = car.troll = 0.0;
        int bogeyCount = car.bogeys.size();
        double stiffness = car.mass * BODY_OMEGA * BODY_OMEGA / bogeyCount;
        double damping = car.mass * 2.0 * 0.55 * BODY_OMEGA / bogeyCount;
        double response = -Math.expm1(-dt / 0.12);
        Bogey anchor = car.bogeys.get(0);
        double distSum = 0.0;
        for (Bogey b : car.bogeys) distSum += b.previousDistance;
        double centreDistance = bogeyCount > 0 ? distSum / bogeyCount : anchor.previousDistance;

        double bodyPhase = anchor.phase + anchor.deltaPhase * fraction
                + (centreDistance - anchor.previousDistance) * anchor.travelSign / car.reference * 2.0 * Math.PI * BODY_HZ;
        double drive = 0.10 * car.strength * anchor.lateralSign * Math.sin(bodyPhase);
        double basePhase = anchor.basePhase + anchor.deltaBase * fraction
                + (centreDistance - anchor.previousDistance) * anchor.travelSign / BASE_WAVELENGTH * 2.0 * Math.PI;
        drive += 0.006 * car.baseStrength * anchor.lateralSign * Math.sin(basePhase);

        List<BogeyDefinition> bogeyDefs = car.definition.bogeys();
        for (int i = 0; i < bogeyCount; i++) {
            Bogey bogey = car.bogeys.get(i);
            Point3 mount = bogeyDefs.get(i).mount().bodyPoint();
            double z = mount.z() - car.pivot.z();
            double h = mount.y() - car.pivot.y();
            double secondary = bogey.secondaryPhase + bogey.deltaSecondary * fraction;
            double track = bogey.lateral + 0.007 * car.strength * bogey.lateralSign * Math.sin(secondary);
            track += 0.0025 * car.baseStrength * bogey.lateralSign * Math.sin(bogey.basePhase + bogey.deltaBase * fraction);

            double mountY = car.y + z * car.yaw - h * car.roll;
            double force = stiffness * (track + drive - mountY)
                    - damping * (car.vy + z * car.vyaw - h * car.vroll);
            car.fy += force;
            car.tyaw += z * force;
            car.troll -= h * force;

            double reaction = MathClamp.clamp(-force / (car.mass * 300.0), -0.003, 0.003);
            bogey.lateral += (reaction - bogey.lateral) * response;
            bogey.yaw += (MathClamp.clamp(car.yaw * 0.12, -0.001, 0.001) - bogey.yaw) * response;
            if (car.strength == 0.0 && car.baseStrength == 0.0 && Math.abs(bogey.lateral) + Math.abs(bogey.yaw) < 1e-7) {
                bogey.lateral = bogey.yaw = 0.0;
            }
        }
        car.tyaw -= car.yawInertia * (BODY_OMEGA * BODY_OMEGA * 0.08 * car.yaw + 0.5 * BODY_OMEGA * car.vyaw);
        double rollTarget = -MAX_ROLL * 0.8 * car.y / MAX_LATERAL;
        car.troll += car.rollInertia * (BODY_OMEGA * BODY_OMEGA * (rollTarget - car.roll)
                - 2.0 * 0.7 * BODY_OMEGA * car.vroll);

        double omega = 2.0 * Math.PI * 0.9;
        car.flongitudinal = car.mass * (omega * omega * (-0.025 * car.acceleration * intensity - car.longitudinal)
                - 2.0 * 0.28 * omega * car.vlongitudinal);
        car.tpitch = car.pitchInertia * (omega * omega * (-Math.toRadians(0.22) * car.acceleration * intensity - car.pitch)
                - 2.0 * 0.24 * omega * car.vpitch);
    }

    private void couple(CouplingConnection link) {
        Car a = cars.get(runtime.endpointOwner(link.first()));
        Car b = cars.get(runtime.endpointOwner(link.second()));
        if (a == null || b == null) return;
        CouplingEndpoint ea = runtime.endpoint(link.first());
        CouplingEndpoint eb = runtime.endpoint(link.second());
        BodyPose pa = runtime.bodyPose(a.definition.id());
        BodyPose pb = runtime.bodyPose(b.definition.id());
        if (pa == null || pb == null) return;
        coupleAxis(a, b, ea.localPivot(), eb.localPivot(), pa, pb, new Point3(1.0, 0.0, 0.0),
                BODY_OMEGA * BODY_OMEGA * 0.12, BODY_OMEGA * 0.3);
        coupleAxis(a, b, ea.localPivot(), eb.localPivot(), pa, pb, new Point3(0.0, 0.0, 1.0), 85.0, 3.0);
    }

    private static void coupleAxis(Car a, Car b, Point3 ea, Point3 eb, BodyPose pa, BodyPose pb,
                                   Point3 axis, double stiffness, double damping) {
        Vector normal = add(pa.rotate(axis), pb.rotate(axis));
        double length = Math.sqrt(normal.dot(normal));
        if (length < 1e-6) normal = pa.rotate(axis);
        else normal = normal.scale(1.0 / length);
        double[] ja = jacobian(a, ea, pa, normal);
        double[] jb = jacobian(b, eb, pb, normal);
        double error = value(a, ja, false) - value(b, jb, false);
        double velocity = value(a, ja, true) - value(b, jb, true);
        double mass = (a.mass + b.mass) * 0.5;
        double force = -mass * (stiffness * error + damping * velocity);
        a.fy += force * ja[0];
        a.tyaw += force * ja[1];
        a.troll += force * ja[2];
        a.flongitudinal += force * ja[3];
        a.tpitch += force * ja[4];
        b.fy -= force * jb[0];
        b.tyaw -= force * jb[1];
        b.troll -= force * jb[2];
        b.flongitudinal -= force * jb[3];
        b.tpitch -= force * jb[4];
    }

    private static double[] jacobian(Car car, Point3 point, BodyPose base, Vector normal) {
        double x = point.x() - car.pivot.x();
        double y = point.y() - car.pivot.y();
        double z = point.z() - car.pivot.z();
        return new double[]{
                base.rotate(new Point3(1.0, 0.0, 0.0)).dot(normal),
                base.rotate(new Point3(z, 0.0, -x)).dot(normal),
                base.rotate(new Point3(-y, x, 0.0)).dot(normal),
                base.rotate(new Point3(0.0, 0.0, 1.0)).dot(normal),
                base.rotate(new Point3(0.0, -z, y - PITCH_HEIGHT)).dot(normal)
        };
    }

    private static double value(Car c, double[] row, boolean velocity) {
        return velocity
                ? row[0] * c.vy + row[1] * c.vyaw + row[2] * c.vroll + row[3] * c.vlongitudinal + row[4] * c.vpitch
                : row[0] * c.y + row[1] * c.yaw + row[2] * c.roll + row[3] * c.longitudinal + row[4] * c.pitch;
    }

    private static void advance(Car c, double dt, double intensity) {
        c.vy += c.fy / c.mass * dt;
        c.vyaw += c.tyaw / c.yawInertia * dt;
        c.vroll += c.troll / c.rollInertia * dt;
        c.vlongitudinal += c.flongitudinal / c.mass * dt;
        c.vpitch += c.tpitch / c.pitchInertia * dt;

        c.y += c.vy * dt;
        c.yaw += c.vyaw * dt;
        c.roll += c.vroll * dt;
        c.longitudinal += c.vlongitudinal * dt;
        c.pitch += c.vpitch * dt;

        double limit = MAX_LATERAL * intensity;
        if (Math.abs(c.y) > limit) { c.y = Math.copySign(limit, c.y); if (c.y * c.vy > 0.0) c.vy = 0.0; }
        limit = MAX_YAW * intensity;
        if (Math.abs(c.yaw) > limit) { c.yaw = Math.copySign(limit, c.yaw); if (c.yaw * c.vyaw > 0.0) c.vyaw = 0.0; }
        limit = MAX_ROLL * intensity;
        if (Math.abs(c.roll) > limit) { c.roll = Math.copySign(limit, c.roll); if (c.roll * c.vroll > 0.0) c.vroll = 0.0; }
        limit = MAX_LONGITUDINAL * intensity;
        if (Math.abs(c.longitudinal) > limit) { c.longitudinal = Math.copySign(limit, c.longitudinal); if (c.longitudinal * c.vlongitudinal > 0.0) c.vlongitudinal = 0.0; }
        limit = MAX_PITCH * intensity;
        if (Math.abs(c.pitch) > limit) { c.pitch = Math.copySign(limit, c.pitch); if (c.pitch * c.vpitch > 0.0) c.vpitch = 0.0; }

        if (c.strength == 0.0 && c.baseStrength == 0.0 && c.acceleration == 0.0
                && Math.abs(c.y) + Math.abs(c.yaw) + Math.abs(c.roll) + Math.abs(c.longitudinal) + Math.abs(c.pitch)
                + Math.abs(c.vy) + Math.abs(c.vyaw) + Math.abs(c.vroll) + Math.abs(c.vlongitudinal) + Math.abs(c.vpitch) < 1e-5) {
            c.y = c.yaw = c.roll = c.vy = c.vyaw = c.vroll = c.longitudinal = c.pitch = c.vlongitudinal = c.vpitch = 0.0;
        }
    }

    private static boolean allAtRest(List<Car> list) {
        for (Car c : list) {
            if (!atRest(c)) return false;
        }
        return true;
    }

    private static boolean atRest(Car c) {
        if (c.strength != 0.0 || c.baseStrength != 0.0 || c.acceleration != 0.0
                || c.y != 0.0 || c.yaw != 0.0 || c.roll != 0.0
                || c.vy != 0.0 || c.vyaw != 0.0 || c.vroll != 0.0
                || c.longitudinal != 0.0 || c.pitch != 0.0
                || c.vlongitudinal != 0.0 || c.vpitch != 0.0) {
            return false;
        }
        for (Bogey b : c.bogeys) {
            if (b.lateral != 0.0 || b.yaw != 0.0) return false;
        }
        return true;
    }

    private void commonTranslation(Group group) {
        Vector mean = new Vector(0.0, 0.0, 0.0);
        double mass = 0.0;
        for (Car car : group.cars) {
            BodyPose base = runtime.bodyPose(car.definition.id());
            if (base == null) continue;
            mean = add(mean, base.rotate(new Point3(car.y, 0.0, car.longitudinal)).scale(car.mass));
            mass += car.mass;
        }
        if (mass <= 0.0) return;
        mean = mean.scale(1.0 / mass);
        Vec meanVec = new Vec(mean.x(), mean.y(), mean.z());
        for (Car car : group.cars) {
            BodyPose base = runtime.bodyPose(car.definition.id());
            if (base == null) continue;
            Vec local = Quat.fromEulerYXZ(base.yaw(), base.pitch(), base.roll()).conjugate().rotate(meanVec);
            car.common = new Point3(local.x(), local.y(), local.z());
        }
    }

    /** Limit relative motion as one system, preserving admissible common sway even at a tight joint. */
    private double allowedScale(Group group) {
        if (group.links.isEmpty() || reachable(group, 1.0)) return 1.0;
        double low = 0.0, high = 1.0;
        for (int i = 0; i < 14; i++) {
            double middle = (low + high) * 0.5;
            if (reachable(group, middle)) low = middle;
            else high = middle;
        }
        return low;
    }

    private boolean reachable(Group group, double scale) {
        for (CouplingConnection link : group.links) {
            CouplingEndpoint a = runtime.endpoint(link.first());
            CouplingEndpoint b = runtime.endpoint(link.second());
            Car ca = cars.get(runtime.endpointOwner(link.first()));
            Car cb = cars.get(runtime.endpointOwner(link.second()));
            if (ca == null || cb == null) continue;
            BodyPose basePoseA = runtime.bodyPose(ca.definition.id());
            BodyPose basePoseB = runtime.bodyPose(cb.definition.id());
            EndpointPose oldA = runtime.endpointPose(a.id());
            EndpointPose oldB = runtime.endpointPose(b.id());
            if (basePoseA == null || basePoseB == null || oldA == null || oldB == null) continue;

            BodyPose pa = presented(basePoseA, pose(ca, scale));
            BodyPose pb = presented(basePoseB, pose(cb, scale));
            List<EndpointPose> pair = presentationCouplers(a, pa, b, pb);
            double gap = distance(pair.get(0).complete(), pair.get(1).complete());
            double allowance = Math.max(CouplingEndpoint.allowedGap(a, b),
                    distance(oldA.complete(), oldB.complete()));
            if (gap > allowance + 1e-5) return false;

            Vector baseA = basePoseA.transform(a.localPivot());
            Vector baseB = basePoseB.transform(b.localPivot());
            Vector delta = pb.transform(b.localPivot()).subtract(pa.transform(a.localPivot()));
            if (delta.dot(baseB.subtract(baseA)) < 0.0) return false;
        }
        return true;
    }

    public static List<EndpointPose> presentationCouplers(CouplingEndpoint a, BodyPose pa, CouplingEndpoint b, BodyPose pb) {
        EndpointPose first = endpointPose(a, pa);
        EndpointPose second = endpointPose(b, pb);
        Vector direction = second.pivot().subtract(first.pivot());
        if (length(direction) > 1e-12) {
            first = orientedEndpoint(first, direction, pa);
            second = orientedEndpoint(second, direction.scale(-1.0), pb);
        }
        return List.of(first, second);
    }

    private static EndpointPose endpointPose(CouplingEndpoint hook, BodyPose body) {
        return new EndpointPose(
                body.transform(hook.localPivot()),
                body.transform(hook.localStart()),
                body.transform(hook.localComplete()));
    }

    private static EndpointPose orientedEndpoint(EndpointPose old, Vector direction, BodyPose body) {
        Vector arm = old.complete().subtract(old.pivot());
        Vector start = old.start().subtract(old.pivot());
        Vector up = body.rotate(new Point3(0.0, 1.0, 0.0)).normalized();
        Vector from = arm.subtract(up.scale(arm.dot(up)));
        Vector to = direction.subtract(up.scale(direction.dot(up)));
        if (length(from) < 1e-12 || length(to) < 1e-12) return old;
        from = from.normalized();
        to = to.normalized();
        double cosine = MathClamp.clamp(from.dot(to), -1.0, 1.0);
        double sine = MathClamp.clamp(up.dot(cross(from, to)), -1.0, 1.0);
        return new EndpointPose(
                old.pivot(),
                add(old.pivot(), rotateAroundAxis(start, up, sine, cosine)),
                add(old.pivot(), rotateAroundAxis(arm, up, sine, cosine)));
    }

    private static Vector rotateAroundAxis(Vector value, Vector axis, double sine, double cosine) {
        return add(add(value.scale(cosine), cross(axis, value).scale(sine)),
                axis.scale(axis.dot(value) * (1.0 - cosine)));
    }

    private double referenceSpeed(List<UUID> groupIds, List<UUID> key, double fallback) {
        var definitions = new ArrayList<CarriageDefinition>(groupIds.size());
        var powers = new ArrayList<Double>(groupIds.size());
        for (UUID id : groupIds) {
            definitions.add(runtime.definition(id));
            powers.add(runtime.wheelPowerMultiplier(id));
        }
        Reference old = references.get(key);
        if (old != null && old.definitions.equals(definitions) && old.powers.equals(powers) && old.fallback == fallback) {
            return old.speed;
        }
        double result = fallback;
        if (netForce(groupIds, 0.0) > 0.0) {
            double upper = 1.0;
            while (upper < 4096.0 && netForce(groupIds, upper) > 0.0) upper *= 2.0;
            if (netForce(groupIds, upper) <= 0.0) {
                double lower = 0.0;
                for (int i = 0; i < 48; i++) {
                    double middle = (lower + upper) * 0.5;
                    if (netForce(groupIds, middle) > 0.0) lower = middle;
                    else upper = middle;
                }
                if (upper > 0.1) result = upper;
            }
        }
        references.put(key, new Reference(definitions, powers, fallback, result));
        return result;
    }

    private double netForce(List<UUID> groupIds, double speed) {
        double result = 0.0;
        for (UUID id : groupIds) {
            double mult = runtime.wheelPowerMultiplier(id);
            for (BogeyDefinition b : runtime.definition(id).bogeys()) {
                result += b.availableTractionN(speed, mult) - b.parameters().runningResistanceN(speed);
            }
        }
        return result;
    }

    private static HuntingFrame.Pose pose(Car car, double scale) {
        if (car.y == 0.0 && car.yaw == 0.0 && car.roll == 0.0 && car.longitudinal == 0.0 && car.pitch == 0.0
                && car.common.x() == 0.0 && car.common.y() == 0.0 && car.common.z() == 0.0) {
            return HuntingFrame.Pose.ZERO;
        }
        double yaw = car.yaw * scale;
        double roll = car.roll * scale;
        double pitch = car.pitch * scale;
        BodyPose rotation = new BodyPose(new Vector(0.0, 0.0, 0.0), yaw, pitch, roll);
        Vector rotated = rotation.rotate(car.pivot);
        // Pitch about approximate body mass centre while retaining yaw/roll support pivot.
        Vector height = new BodyPose(new Vector(0.0, 0.0, 0.0), yaw, pitch, 0.0).rotate(new Point3(0.0, PITCH_HEIGHT, 0.0));
        return new HuntingFrame.Pose(
                new Point3(
                        car.pivot.x() + car.y * scale - rotated.x() - height.x() + car.common.x() * (1.0 - scale),
                        car.pivot.y() - rotated.y() + PITCH_HEIGHT - height.y() + car.common.y() * (1.0 - scale),
                        car.pivot.z() + car.longitudinal * scale - rotated.z() - height.z() + car.common.z() * (1.0 - scale)),
                yaw, pitch, roll);
    }

    private static HuntingFrame.Bogey bogeyFrame(Car car, Bogey b) {
        return new HuntingFrame.Bogey(
                b.lateral, b.yaw,
                0.007 * car.strength * b.lateralSign,
                Math.toRadians(0.4) * car.strength,
                b.secondaryPhase, b.rate,
                0.0025 * car.baseStrength * b.lateralSign,
                Math.toRadians(0.04) * car.baseStrength,
                b.basePhase, b.baseRate);
    }

    private static void reverse(Car c) {
        c.y = -c.y;
        c.vy = -c.vy;
        c.roll = -c.roll;
        c.vroll = -c.vroll;
        c.longitudinal = -c.longitudinal;
        c.vlongitudinal = -c.vlongitudinal;
        c.pitch = -c.pitch;
        c.vpitch = -c.vpitch;
        c.previousSpeed = -c.previousSpeed;
        c.acceleration = -c.acceleration;
        c.common = new Point3(-c.common.x(), c.common.y(), -c.common.z());
        for (Bogey b : c.bogeys) {
            b.lateral = -b.lateral;
            b.lateralSign = -b.lateralSign;
            b.travelSign = -b.travelSign;
        }
    }

    private static boolean coordinatesReversed(CarriageDefinition before, CarriageDefinition after) {
        if (before == after || before.bogeys().size() != after.bogeys().size()) return false;
        boolean marker = false;
        List<BogeyDefinition> prevBogeys = before.bogeys();
        List<BogeyDefinition> nextBogeys = after.bogeys();
        for (int i = 0; i < prevBogeys.size(); i++) {
            BogeyDefinition a = prevBogeys.get(i);
            BogeyDefinition b = nextBogeys.get(i);
            if (!a.id().equals(b.id())) return false;
            Point3 p = a.mount().bodyPoint();
            Point3 q = b.mount().bodyPoint();
            if (Math.abs(p.x() + q.x()) + Math.abs(p.z() + q.z()) > 1e-6) return false;
            marker |= Math.abs(p.x()) + Math.abs(p.z()) > 1e-6;
        }
        if (marker) return true;
        for (CouplingEndpoint a : before.couplings()) {
            for (CouplingEndpoint b : after.couplings()) {
                if (a.id().equals(b.id())) {
                    boolean opposite = switch (a.facing()) {
                        case NORTH -> b.facing() == CouplingFacing.SOUTH;
                        case SOUTH -> b.facing() == CouplingFacing.NORTH;
                        case EAST -> b.facing() == CouplingFacing.WEST;
                        case WEST -> b.facing() == CouplingFacing.EAST;
                    };
                    if (opposite) return true;
                }
            }
        }
        return false;
    }

    private static Vector add(Vector a, Vector b) {
        return new Vector(a.x() + b.x(), a.y() + b.y(), a.z() + b.z());
    }

    private static double length(Vector v) {
        return Math.sqrt(v.dot(v));
    }

    private static double distance(Vector a, Vector b) {
        Vector d = a.subtract(b);
        return Math.sqrt(d.dot(d));
    }

    private static Vector cross(Vector a, Vector b) {
        return new Vector(
                a.y() * b.z() - a.z() * b.y(),
                a.z() * b.x() - a.x() * b.z(),
                a.x() * b.y() - a.y() * b.x());
    }
}
