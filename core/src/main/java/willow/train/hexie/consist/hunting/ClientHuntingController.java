package willow.train.hexie.consist.hunting;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import willow.train.hexie.base.math.Point3;
import willow.train.hexie.consist.hunting.VehicleHuntingMotion.BodyPose;
import willow.train.hexie.consist.hunting.VehicleHuntingMotion.CouplingImpact;
import willow.train.hexie.consist.hunting.VehicleHuntingMotion.EndpointPose;
import willow.train.hexie.consist.model.BogeyDefinition;
import willow.train.hexie.consist.model.BogeyGeometry;
import willow.train.hexie.consist.model.BogeyMount;
import willow.train.hexie.consist.model.BogeyParameters;
import willow.train.hexie.consist.model.CarriageDefinition;
import willow.train.hexie.consist.model.CouplingConnection;
import willow.train.hexie.consist.model.CouplingEndpoint;
import willow.train.hexie.consist.model.CouplingFacing;
import willow.train.hexie.consist.model.CouplingKind;
import willow.train.hexie.consist.model.MountType;
import willow.train.hexie.consist.sync.TrainComposition;
import willow.train.hexie.track.graph.TrackGeometry.Vector;

/**
 * Pure-Java client-local hunting &amp; suspension controller driven exclusively by local client carriage poses
 * and consist compositions (zero server hunting sync bytes).
 *
 * <p>Aligns reversed carriages into a common route-forward frame before feeding {@link VehicleHuntingMotion},
 * integrates continuous bogey rail distance, resolves registered coupling pivots for multi-car consists,
 * detects local consist merges (coupling impact) and teleports/snaps, and transforms resulting
 * {@link HuntingFrame}s back into each carriage's rendered local coordinate frame.
 */
public final class ClientHuntingController {
    private static final long NORTH_EP_SALT = 0x484E544E525448L;
    private static final long SOUTH_EP_SALT = 0x484E54534F5554L;
    private static final double DEFAULT_END_MARGIN = 2.0;

    /** Bogey physical specification resolved from the client bogey registry. */
    public record BogeySpec(BogeyGeometry geometry, BogeyParameters parameters, MountType mountType, double lateralLimit) {
        public static final BogeySpec DEFAULT = new BogeySpec(
                new BogeyGeometry(0.43, List.of(-1.25, 1.25)),
                new BogeyParameters(22_000.0, 0.0, 30_000.0, 500.0, 0.43, 1.0, 0.0, 0.0, 0.0),
                MountType.BOLSTERED,
                0.0);

        public BogeySpec {
            Objects.requireNonNull(geometry, "geometry");
            Objects.requireNonNull(parameters, "parameters");
            Objects.requireNonNull(mountType, "mountType");
        }
    }

    /** Per-bogey client pose sample for one tick. */
    public record BogeyInput(
            UUID bogeyId,
            String modelId,
            Point3 position,
            Point3 tangent,
            Point3 bodyMount,
            boolean reversed,
            double routeDistanceM) {
        public BogeyInput(UUID bogeyId, String modelId, Point3 position, Point3 tangent, Point3 bodyMount,
                          boolean reversed) {
            this(bogeyId, modelId, position, tangent, bodyMount, reversed, Double.NaN);
        }
    }

    /** Per-carriage client pose sample for one tick. */
    public record CarriageInput(
            UUID trainId,
            UUID carriageId,
            boolean reversed,
            boolean derailed,
            boolean snapped,
            double speedMps,
            BodyPose bodyPose,
            List<BogeyInput> bogeys,
            List<CouplingEndpoint> couplers) {
        public CarriageInput(UUID trainId, UUID carriageId, boolean reversed, boolean derailed, boolean snapped,
                             double speedMps, BodyPose bodyPose, List<BogeyInput> bogeys) {
            this(trainId, carriageId, reversed, derailed, snapped, speedMps, bodyPose, bogeys, List.of());
        }

        public CarriageInput {
            couplers = List.copyOf(couplers);
        }
    }

    private final Function<String, BogeySpec> bogeySpecLookup;
    private final LocalRuntimeAccess runtimeAccess = new LocalRuntimeAccess();
    private final VehicleHuntingMotion motion = new VehicleHuntingMotion(runtimeAccess);

    private static final Point3 ORIGIN = new Point3(0.0, 0.0, 0.0);
    private final Map<UUID, CarState> history = new HashMap<>();
    private Map<UUID, HuntingFrame> prevFrames = new HashMap<>();
    private Map<UUID, HuntingFrame> currFrames = new HashMap<>();

    private static final class CarState {
        CarriageInput input;
        CarriageDefinition definition;
        List<BogeyInput> mounts;
        BodyPose pose;
        UUID lastTrain;
        Vector lastVelocity;

        // Distance, speed and world position change every tick and do not alter a mounting.
        boolean matches(CarriageInput next) {
            if (definition == null || next.reversed() != input.reversed()
                    || !next.couplers().equals(input.couplers()) || mounts.size() != next.bogeys().size()) return false;
            for (int i = 0; i < mounts.size(); i++) {
                BogeyInput a = mounts.get(i);
                BogeyInput b = next.bogeys().get(i);
                if (!a.bogeyId().equals(b.bogeyId()) || a.reversed() != b.reversed()
                        || !a.bodyMount().equals(b.bodyMount()) || !Objects.equals(a.modelId(), b.modelId())) return false;
            }
            return true;
        }

        CouplingEndpoint facing(Vector target) {
            Vector forward = pose.rotate(new Point3(0.0, 0.0, -1.0));
            return definition.baseCouplings().get(forward.dot(target.subtract(pose.position())) >= 0.0 ? 0 : 1);
        }
    }

    /** The synchronized route coordinate seeds the phase once. Thereafter only actual travel advances it. */
    private static final class BogeyMotion {
        long lastTick;
        Point3 position;
        Vector tangent;
        double distance;

        void sample(BogeyInput bogey, long tick, double sign, boolean snapped, double maxJump) {
            Point3 direction = bogey.tangent();
            tangent = normalizeTangent(direction.x() * sign, direction.y() * sign, direction.z() * sign);
            Point3 next = bogey.position();
            if (position == null) {
                distance = Double.isFinite(bogey.routeDistanceM()) ? bogey.routeDistanceM() : 0.0;
            } else if (lastTick == tick - 1 && !snapped) {
                double dx = next.x() - position.x();
                double dy = next.y() - position.y();
                double dz = next.z() - position.z();
                if (dx * dx + dy * dy + dz * dz <= maxJump * maxJump) {
                    distance += dx * tangent.x() + dy * tangent.y() + dz * tangent.z();
                }
            }
            position = next;
            lastTick = tick;
        }
    }

    public ClientHuntingController(Function<String, BogeySpec> bogeySpecLookup) {
        this.bogeySpecLookup = bogeySpecLookup != null ? bogeySpecLookup : id -> BogeySpec.DEFAULT;
    }

    /** Called on actual removal, never merely for leaving the nearby animation radius. */
    public void removeCarriage(UUID id) {
        CarState old = history.remove(id);
        if (old != null) {
            for (var bogey : old.mounts) runtimeAccess.bogeys.remove(bogey.bogeyId());
        }
        motion.removeCarriage(id);
        prevFrames.remove(id);
        currFrames.remove(id);
    }

    public void clear() {
        history.clear();
        motion.clear();
        prevFrames.clear();
        currFrames.clear();
        runtimeAccess.clearTick();
        runtimeAccess.bogeys.clear();
    }

    public HuntingFrame frame(UUID carriageId) {
        return carriageId == null ? HuntingFrame.ZERO : currFrames.getOrDefault(carriageId, HuntingFrame.ZERO);
    }

    public HuntingFrame previousFrame(UUID carriageId) {
        if (carriageId == null) return HuntingFrame.ZERO;
        HuntingFrame prev = prevFrames.get(carriageId);
        return prev != null ? prev : currFrames.getOrDefault(carriageId, HuntingFrame.ZERO);
    }

    public void tick(
            double dtSeconds,
            boolean enabled,
            double intensity,
            double fallbackSpeedMps,
            Collection<TrainComposition> compositions,
            Map<UUID, CarriageInput> inputs) {
        var reusable = prevFrames;
        prevFrames = currFrames;
        currFrames = reusable;
        currFrames.clear();
        runtimeAccess.clearTick();
        if (inputs == null || inputs.isEmpty()) {
            // Keep phase history. A gap invalidates only the next position delta.
            if (!enabled || intensity <= 0) motion.clear();
            return;
        }

        double safeDt = (Double.isFinite(dtSeconds) && dtSeconds > 0.0 && dtSeconds <= 1.0) ? dtSeconds : 0.05;
        double safeIntensity = Double.isFinite(intensity) ? Math.max(0.0, Math.min(2.0, intensity)) : 1.0;
        double safeFallback = (Double.isFinite(fallbackSpeedMps) && fallbackSpeedMps > 0.0)
                ? fallbackSpeedMps : (160.0 / 3.6);

        Set<UUID> suppressed = new HashSet<>();
        Set<UUID> resetSpeed = new HashSet<>();
        for (CarriageInput input : inputs.values()) {
            if (input == null || input.carriageId() == null || input.bodyPose() == null
                    || input.bogeys() == null || input.bogeys().isEmpty()) continue;
            if (input.derailed()) suppressed.add(input.carriageId());
            prepareCarriage(input, safeDt, resetSpeed);
        }
        buildGroups(compositions);
        if (enabled && safeIntensity > 0.0) {
            for (List<UUID> group : runtimeAccess.groups) {
                if (hasMerged(group) && applyImpact(group)) resetSpeed.removeAll(group);
            }
        }
        for (UUID id : resetSpeed) motion.resetSpeedHistory(id);
        motion.tick(safeDt, enabled, safeIntensity, safeFallback, suppressed, history.keySet());
        for (CarState car : runtimeAccess.active.values()) {
            UUID id = car.input.carriageId();
            HuntingFrame raw = motion.frame(id);
            currFrames.put(id, raw.isZero() || !car.input.reversed() ? raw : raw.reversed());
            car.lastTrain = car.input.trainId();
            car.lastVelocity = computeWorldVelocity(car.definition, car.input.speedMps());
        }
    }

    private void prepareCarriage(CarriageInput input, double dt, Set<UUID> resetSpeed) {
        UUID id = input.carriageId();
        CarState car = history.computeIfAbsent(id, ignored -> new CarState());
        if (input.snapped() || car.input == null || car.input.reversed() != input.reversed()) resetSpeed.add(id);

        double sign = input.reversed() ? -1.0 : 1.0;
        double limit = Math.max(8.0, Math.abs(input.speedMps()) * dt * 3.0);
        for (BogeyInput bogey : input.bogeys()) {
            runtimeAccess.bogeys.computeIfAbsent(bogey.bogeyId(), ignored -> new BogeyMotion())
                    .sample(bogey, runtimeAccess.tick, sign, input.snapped(), limit);
        }
        if (!car.matches(input)) {
            if (car.mounts != null) {
                for (BogeyInput old : car.mounts) {
                    var prior = runtimeAccess.bogeys.get(old.bogeyId());
                    if (prior != null && prior.lastTick != runtimeAccess.tick) runtimeAccess.bogeys.remove(old.bogeyId());
                }
            }
            car.definition = buildDefinition(input);
            car.mounts = List.copyOf(input.bogeys());
        }
        car.input = input;
        car.pose = input.reversed() ? unreverseBodyPose(input.bodyPose()) : input.bodyPose();
        runtimeAccess.active.put(id, car);
        for (var endpoint : car.definition.baseCouplings()) runtimeAccess.registerEndpoint(id, endpoint, car.pose);
    }

    private CarriageDefinition buildDefinition(CarriageInput in) {
        List<BogeyDefinition> bogeyDefs = new ArrayList<>(in.bogeys().size());
        double minMountZ = Double.POSITIVE_INFINITY;
        double maxMountZ = Double.NEGATIVE_INFINITY;
        for (BogeyInput b : in.bogeys()) {
            Point3 alignedMount = in.reversed()
                    ? new Point3(-b.bodyMount().x(), b.bodyMount().y(), -b.bodyMount().z())
                    : b.bodyMount();
            BogeySpec spec = lookupSpec(b.modelId());
            BogeyMount mount = new BogeyMount(
                    alignedMount,
                    ORIGIN,
                    spec.mountType(),
                    spec.lateralLimit());
            String safeModelId = (b.modelId() != null && !b.modelId().isBlank()) ? b.modelId() : "hexie:cw2";
            bogeyDefs.add(new BogeyDefinition(
                    b.bogeyId(),
                    safeModelId,
                    -alignedMount.z(),
                    spec.geometry(),
                    spec.parameters(),
                    mount,
                    b.reversed() ^ in.reversed()));
            minMountZ = Math.min(minMountZ, alignedMount.z());
            maxMountZ = Math.max(maxMountZ, alignedMount.z());
        }
        double frontExtent = Math.max(1.5, -minMountZ + DEFAULT_END_MARGIN);
        double rearExtent = Math.max(1.5, maxMountZ + DEFAULT_END_MARGIN);
        CouplingEndpoint northEp = endpoint(in, CouplingFacing.NORTH, -frontExtent);
        CouplingEndpoint southEp = endpoint(in, CouplingFacing.SOUTH, rearExtent);
        return new CarriageDefinition(in.carriageId(), bogeyDefs, List.of(northEp, southEp), rearExtent, frontExtent);
    }

    private void buildGroups(Collection<TrainComposition> compositions) {
        Map<UUID, List<UUID>> order = new LinkedHashMap<>();
        Set<UUID> assigned = new HashSet<>();
        if (compositions != null) {
            for (TrainComposition train : compositions) {
                if (train == null) continue;
                for (UUID id : train.orderedCarriages()) {
                    if (runtimeAccess.active.containsKey(id)) {
                        order.computeIfAbsent(train.trainId(), ignored -> new ArrayList<>()).add(id);
                        assigned.add(id);
                    }
                }
            }
        }
        for (CarState car : runtimeAccess.active.values()) {
            UUID id = car.input.carriageId();
            if (!assigned.contains(id)) order.computeIfAbsent(car.input.trainId(), ignored -> new ArrayList<>()).add(id);
        }

        for (List<UUID> group : order.values()) {
            runtimeAccess.groups.add(List.copyOf(group));
            for (int i = 1; i < group.size(); i++) {
                CarState a = runtimeAccess.active.get(group.get(i - 1));
                CarState b = runtimeAccess.active.get(group.get(i));
                runtimeAccess.connections.add(new CouplingConnection(
                        a.facing(b.pose.position()).id(), b.facing(a.pose.position()).id()));
            }
        }
    }

    private boolean hasMerged(List<UUID> group) {
        if (group.size() < 2) return false;
        UUID first = null;
        boolean merged = false;
        for (UUID id : group) {
            CarState car = runtimeAccess.active.get(id);
            if (car.input.snapped()) return false;
            if (first == null) first = car.lastTrain;
            else if (car.lastTrain != null && !first.equals(car.lastTrain)) merged = true;
        }
        return merged;
    }

    private boolean applyImpact(List<UUID> group) {
        Map<UUID, Vector> velocities = new LinkedHashMap<>();
        Vector first = null;
        boolean different = false;
        for (UUID id : group) {
            Vector velocity = runtimeAccess.active.get(id).lastVelocity;
            if (velocity == null) continue;
            velocities.put(id, velocity);
            if (first == null) first = velocity;
            else if (!different) {
                Vector diff = velocity.subtract(first);
                different = diff.dot(diff) > 1e-6;
            }
        }
        if (different) motion.coupled(new CouplingImpact(velocities), group);
        return different;
    }

    private BogeySpec lookupSpec(String modelId) {
        if (modelId == null || modelId.isBlank()) return BogeySpec.DEFAULT;
        BogeySpec resolved = bogeySpecLookup.apply(modelId);
        return resolved != null ? resolved : BogeySpec.DEFAULT;
    }

    private Vector computeWorldVelocity(CarriageDefinition def, double speedMps) {
        double x = 0.0, y = 0.0, z = 0.0;
        for (BogeyDefinition b : def.bogeys()) {
            Vector t = runtimeAccess.bogeyTangent(b.id());
            if (t != null) {
                x += t.x();
                y += t.y();
                z += t.z();
            }
        }
        double len = Math.sqrt(x * x + y * y + z * z);
        if (len < 1e-9) return new Vector(0.0, 0.0, 0.0);
        double inv = speedMps / len;
        return new Vector(x * inv, y * inv, z * inv);
    }

    private static BodyPose unreverseBodyPose(BodyPose pose) {
        return new BodyPose(
                pose.position(),
                Math.IEEEremainder(pose.yaw() + Math.PI, 2.0 * Math.PI),
                -pose.pitch(),
                -pose.roll());
    }

    private static Vector normalizeTangent(double x, double y, double z) {
        double len = Math.sqrt(x * x + y * y + z * z);
        if (!Double.isFinite(len) || len < 1e-9) {
            return new Vector(0.0, 0.0, -1.0);
        }
        return new Vector(x / len, y / len, z / len);
    }

    static CouplingEndpoint endpoint(CarriageInput input, CouplingFacing facing, double fallbackZ) {
        CouplingFacing localFacing = input.reversed() ? facing.opposite() : facing;
        CouplingEndpoint best = null;
        for (var candidate : input.couplers()) {
            if (candidate.facing() != localFacing) continue;
            if (best == null || (localFacing == CouplingFacing.NORTH
                    ? candidate.localComplete().z() < best.localComplete().z()
                    : candidate.localComplete().z() > best.localComplete().z())) {
                best = candidate;
            }
        }
        if (best != null) {
            if (!input.reversed()) return best;
            Point3 p = best.blockCenter();
            return new CouplingEndpoint(best.id(), new Point3(-p.x(), p.y(), -p.z()), facing,
                    best.axis(), best.start(), best.complete(), best.kind(), best.maxExtension(), best.model(), best.adapter());
        }
        // Body and pose streams can arrive in either order, and not all custom cars declare hooks.
        UUID carId = input.carriageId();
        long salt = facing == CouplingFacing.NORTH ? NORTH_EP_SALT : SOUTH_EP_SALT;
        UUID id = new UUID(carId.getMostSignificantBits() ^ salt, carId.getLeastSignificantBits());
        Point3 blockCenter = new Point3(0, 0, fallbackZ);
        return new CouplingEndpoint(
                id,
                blockCenter,
                facing,
                new CouplingEndpoint.Axis(0.0, 0.35),
                new Point3(0.0, 0.0, -0.35),
                new Point3(0.0, 0.0, -0.5),
                CouplingKind.RIGID,
                CouplingEndpoint.DEFAULT_MAX_EXTENSION);
    }

    private static final class LocalRuntimeAccess implements VehicleHuntingMotion.RuntimeAccess {
        private record Endpoint(UUID owner, CouplingEndpoint definition, EndpointPose pose) {}

        long tick;
        final Map<UUID, BogeyMotion> bogeys = new HashMap<>();
        final Map<UUID, CarState> active = new LinkedHashMap<>();
        final Map<UUID, Endpoint> endpoints = new HashMap<>();
        final List<List<UUID>> groups = new ArrayList<>();
        final List<CouplingConnection> connections = new ArrayList<>();

        void clearTick() {
            tick++;
            active.clear();
            endpoints.clear();
            groups.clear();
            connections.clear();
        }

        void registerEndpoint(UUID owner, CouplingEndpoint ep, BodyPose body) {
            var pose = new EndpointPose(body.transform(ep.localPivot()), body.transform(ep.localStart()),
                    body.transform(ep.localComplete()));
            endpoints.put(ep.id(), new Endpoint(owner, ep, pose));
        }

        @Override public Set<UUID> carriageIds() { return active.keySet(); }
        @Override public CarriageDefinition definition(UUID id) { return active.get(id).definition; }
        @Override public double speed(UUID id) { return active.get(id).input.speedMps(); }
        @Override public double motionDistance(UUID id) { return bogeys.get(id).distance; }
        @Override public double wheelPowerMultiplier(UUID id) { return 1.0; }
        @Override public BodyPose bodyPose(UUID id) { return active.get(id).pose; }
        @Override public Vector bogeyTangent(UUID id) { return bogeys.get(id).tangent; }
        @Override public EndpointPose endpointPose(UUID id) { return endpoints.get(id).pose(); }
        @Override public List<List<UUID>> consistGroups() { return groups; }
        @Override public List<CouplingConnection> connections() { return connections; }
        @Override public UUID endpointOwner(UUID id) { return endpoints.get(id).owner(); }
        @Override public CouplingEndpoint endpoint(UUID id) { return endpoints.get(id).definition(); }
    }
}
