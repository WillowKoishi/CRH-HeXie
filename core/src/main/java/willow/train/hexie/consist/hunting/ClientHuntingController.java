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

    private final Map<UUID, Point3> prevBogeyPos = new HashMap<>();
    private record CachedHuntingDef(long signature, CarriageDefinition definition, CouplingEndpoint northEp, CouplingEndpoint southEp) {}
    private final Map<UUID, CachedHuntingDef> cachedDefinitions = new HashMap<>();

    private final Map<UUID, Double> bogeyDistance = new HashMap<>();
    private final Map<UUID, UUID> prevTrainByCarriage = new HashMap<>();
    private final Map<UUID, Boolean> prevReversedByCarriage = new HashMap<>();
    private final Map<UUID, Vector> prevWorldVelByCarriage = new HashMap<>();
    private final Map<UUID, HuntingFrame> prevFrames = new HashMap<>();
    private final Map<UUID, HuntingFrame> currFrames = new HashMap<>();

    public ClientHuntingController(Function<String, BogeySpec> bogeySpecLookup) {
        this.bogeySpecLookup = bogeySpecLookup != null ? bogeySpecLookup : id -> BogeySpec.DEFAULT;
    }

    /** Called on actual removal, never merely for leaving the nearby animation radius. */
    public void removeCarriage(UUID id) {
        CachedHuntingDef old = cachedDefinitions.remove(id);
        if (old != null) forgetBogeys(old);
        motion.removeCarriage(id);
        prevFrames.remove(id);
        currFrames.remove(id);
        prevTrainByCarriage.remove(id);
        prevReversedByCarriage.remove(id);
        prevWorldVelByCarriage.remove(id);
    }

    private void forgetBogeys(CachedHuntingDef old) {
        for (var bogey : old.definition().bogeys()) {
            prevBogeyPos.remove(bogey.id());
            bogeyDistance.remove(bogey.id());
        }
    }

    public void clear() {
        cachedDefinitions.clear();
        motion.clear();
        prevBogeyPos.clear();
        bogeyDistance.clear();
        prevTrainByCarriage.clear();
        prevReversedByCarriage.clear();
        prevWorldVelByCarriage.clear();
        prevFrames.clear();
        currFrames.clear();
        runtimeAccess.clear();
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
        prevFrames.clear();
        prevFrames.putAll(currFrames);
        currFrames.clear();

        if (inputs == null || inputs.isEmpty()) {
            // The next visible sample supplies a new position anchor. Preserve
            // accumulated travel and suspension even if every car is distant.
            prevBogeyPos.clear();
            runtimeAccess.clear();
            if (!enabled || intensity <= 0) motion.clear();
            return;
        }

        double safeDt = (Double.isFinite(dtSeconds) && dtSeconds > 0.0 && dtSeconds <= 1.0) ? dtSeconds : 0.05;
        double safeIntensity = Double.isFinite(intensity) ? Math.max(0.0, Math.min(2.0, intensity)) : 1.0;
        double safeFallback = (Double.isFinite(fallbackSpeedMps) && fallbackSpeedMps > 0.0)
                ? fallbackSpeedMps : (160.0 / 3.6);

        runtimeAccess.clear();

        Set<UUID> liveBogeyIds = new HashSet<>();
        Set<UUID> suppressed = new HashSet<>();
        List<UUID> resetSpeedIds = new ArrayList<>();
        Map<UUID, CarriageInput> activeInputs = new LinkedHashMap<>(inputs.size() * 2);

        for (CarriageInput in : inputs.values()) {
            if (in == null || in.carriageId() == null || in.bodyPose() == null || in.bogeys() == null || in.bogeys().isEmpty()) {
                continue;
            }
            UUID carId = in.carriageId();
            activeInputs.put(carId, in);
            if (in.derailed()) {
                suppressed.add(carId);
            }

            BodyPose alignedPose = in.reversed() ? unreverseBodyPose(in.bodyPose()) : in.bodyPose();
            double tanSign = in.reversed() ? -1.0 : 1.0;
            double maxJump = Math.max(8.0, Math.abs(in.speedMps()) * safeDt * 3.0);

            long defSig = (in.reversed() ? 1L : 0L) * 31L + in.couplers().hashCode();
            for (BogeyInput b : in.bogeys()) {
                liveBogeyIds.add(b.bogeyId());
                Point3 alignedMount = in.reversed()
                        ? new Point3(-b.bodyMount().x(), b.bodyMount().y(), -b.bodyMount().z())
                        : b.bodyMount();
                Vector routeTan = normalizeTangent(
                        b.tangent().x() * tanSign,
                        b.tangent().y() * tanSign,
                        b.tangent().z() * tanSign);
                runtimeAccess.bogeyTangents.put(b.bogeyId(), routeTan);

                // Seed phase from the synchronized rail sample on entry. Route windows may
                // rebase, so thereafter advance by actual travel and preserve phase across snaps.
                Double accumulated = bogeyDistance.get(b.bogeyId());
                double dist = accumulated != null ? accumulated
                        : Double.isFinite(b.routeDistanceM()) ? b.routeDistanceM() : 0.0;
                Point3 prevPos = prevBogeyPos.get(b.bogeyId());
                if (prevPos != null && !in.snapped()) {
                    double dx = b.position().x() - prevPos.x();
                    double dy = b.position().y() - prevPos.y();
                    double dz = b.position().z() - prevPos.z();
                    double stepSq = dx * dx + dy * dy + dz * dz;
                    if (stepSq <= maxJump * maxJump) {
                        dist += dx * routeTan.x() + dy * routeTan.y() + dz * routeTan.z();
                    }
                }
                bogeyDistance.put(b.bogeyId(), dist);
                prevBogeyPos.put(b.bogeyId(), b.position());
                runtimeAccess.bogeyDistances.put(b.bogeyId(), dist);

                defSig = defSig * 31L + b.bogeyId().hashCode();
                defSig = defSig * 31L + (b.modelId() != null ? b.modelId().hashCode() : 0);
                defSig = defSig * 31L + (b.reversed() ? 1231 : 1237);
                defSig = defSig * 31L + alignedMount.hashCode();
            }

            CachedHuntingDef cachedDef = cachedDefinitions.get(carId);
            if (cachedDef == null || cachedDef.signature() != defSig) {
                if (cachedDef != null) {
                    for (var old : cachedDef.definition().bogeys()) {
                        if (!liveBogeyIds.contains(old.id())) bogeyDistance.remove(old.id());
                    }
                }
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
                            new Point3(0.0, 0.0, 0.0),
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
                CarriageDefinition def = new CarriageDefinition(
                        carId, bogeyDefs, List.of(northEp, southEp), rearExtent, frontExtent);
                cachedDef = new CachedHuntingDef(defSig, def, northEp, southEp);
                cachedDefinitions.put(carId, cachedDef);
            }

            runtimeAccess.definitions.put(carId, cachedDef.definition());
            runtimeAccess.speeds.put(carId, in.speedMps());
            runtimeAccess.bodyPoses.put(carId, alignedPose);
            runtimeAccess.registerEndpoint(carId, cachedDef.northEp(), alignedPose);
            runtimeAccess.registerEndpoint(carId, cachedDef.southEp(), alignedPose);

            Boolean prevRev = prevReversedByCarriage.get(carId);
            if (in.snapped() || prevRev == null || prevRev.booleanValue() != in.reversed()) {
                resetSpeedIds.add(carId);
            }
        }

        // Prune departed bogeys
        prevBogeyPos.keySet().retainAll(liveBogeyIds);

        // Build consist groups & synthetic inter-carriage coupling links from client compositions
        Map<UUID, List<UUID>> trainOrder = new LinkedHashMap<>();
        if (compositions != null) {
            for (TrainComposition tc : compositions) {
                if (tc == null || tc.orderedCarriages().isEmpty()) continue;
                List<UUID> liveMembers = new ArrayList<>(tc.orderedCarriages().size());
                for (UUID cid : tc.orderedCarriages()) {
                    if (activeInputs.containsKey(cid)) {
                        liveMembers.add(cid);
                    }
                }
                if (!liveMembers.isEmpty()) {
                    trainOrder.put(tc.trainId(), liveMembers);
                }
            }
        }
        Set<UUID> assigned = new HashSet<>();
        for (List<UUID> members : trainOrder.values()) {
            assigned.addAll(members);
        }
        for (CarriageInput in : activeInputs.values()) {
            if (!assigned.contains(in.carriageId())) {
                trainOrder.computeIfAbsent(in.trainId(), k -> new ArrayList<>()).add(in.carriageId());
            }
        }

        for (List<UUID> group : trainOrder.values()) {
            runtimeAccess.groups.add(List.copyOf(group));
            for (int i = 0; i + 1 < group.size(); i++) {
                UUID carA = group.get(i);
                UUID carB = group.get(i + 1);
                BodyPose poseA = runtimeAccess.bodyPoses.get(carA);
                BodyPose poseB = runtimeAccess.bodyPoses.get(carB);
                if (poseA == null || poseB == null) continue;
                CouplingEndpoint epA = chooseFacingEndpoint(carA, poseA, poseB.position());
                CouplingEndpoint epB = chooseFacingEndpoint(carB, poseB, poseA.position());
                if (epA != null && epB != null) {
                    runtimeAccess.connections.add(new CouplingConnection(epA.id(), epB.id()));
                }
            }
        }

        // Detect local consist merges (coupling impact) purely from client consist membership + prior velocities
        Set<UUID> coupledHandled = new HashSet<>();
        if (enabled && safeIntensity > 0.0) {
            for (List<UUID> group : runtimeAccess.groups) {
                if (group.size() < 2) continue;
                Set<UUID> priorTrains = new HashSet<>();
                boolean anySnapped = false;
                for (UUID cid : group) {
                    CarriageInput in = activeInputs.get(cid);
                    if (in != null && in.snapped()) {
                        anySnapped = true;
                        break;
                    }
                    UUID prior = prevTrainByCarriage.get(cid);
                    if (prior != null) {
                        priorTrains.add(prior);
                    }
                }
                if (!anySnapped && priorTrains.size() >= 2) {
                    Map<UUID, Vector> oldVels = new LinkedHashMap<>();
                    boolean hasVelocityDelta = false;
                    Vector firstVel = null;
                    for (UUID cid : group) {
                        Vector prevV = prevWorldVelByCarriage.get(cid);
                        if (prevV != null) {
                            oldVels.put(cid, prevV);
                            if (firstVel == null) {
                                firstVel = prevV;
                            } else {
                                Vector diff = prevV.subtract(firstVel);
                                if (diff.dot(diff) > 1e-6) {
                                    hasVelocityDelta = true;
                                }
                            }
                        }
                    }
                    if (hasVelocityDelta) {
                        motion.coupled(new CouplingImpact(oldVels), group);
                        coupledHandled.addAll(group);
                    }
                }
            }
        }

        for (UUID cid : resetSpeedIds) {
            if (!coupledHandled.contains(cid)) {
                motion.resetSpeedHistory(cid);
            }
        }

        motion.tick(safeDt, enabled, safeIntensity, safeFallback, suppressed, cachedDefinitions.keySet());

        // Extract rendered frames (re-applying carriage reversal where needed) & update history
        for (CarriageInput in : activeInputs.values()) {
            UUID cid = in.carriageId();
            HuntingFrame raw = motion.frame(cid);
            HuntingFrame effective = (raw.isZero() || !in.reversed()) ? raw : raw.reversed();
            currFrames.put(cid, effective);
            prevTrainByCarriage.put(cid, in.trainId());
            prevReversedByCarriage.put(cid, in.reversed());
            prevWorldVelByCarriage.put(cid, computeWorldVelocity(cid, in.speedMps()));
        }

    }

    private BogeySpec lookupSpec(String modelId) {
        if (modelId == null || modelId.isBlank()) return BogeySpec.DEFAULT;
        BogeySpec resolved = bogeySpecLookup.apply(modelId);
        return resolved != null ? resolved : BogeySpec.DEFAULT;
    }

    private CouplingEndpoint chooseFacingEndpoint(UUID carId, BodyPose pose, Vector targetPos) {
        CarriageDefinition def = runtimeAccess.definitions.get(carId);
        if (def == null || def.baseCouplings().size() < 2) return null;
        Vector northDir = pose.rotate(new Point3(0.0, 0.0, -1.0));
        Vector toTarget = targetPos.subtract(pose.position());
        return northDir.dot(toTarget) >= 0.0 ? def.baseCouplings().get(0) : def.baseCouplings().get(1);
    }

    private Vector computeWorldVelocity(UUID carId, double speedMps) {
        CarriageDefinition def = runtimeAccess.definitions.get(carId);
        if (def == null || def.bogeys().isEmpty()) return new Vector(0.0, 0.0, 0.0);
        double x = 0.0, y = 0.0, z = 0.0;
        for (BogeyDefinition b : def.bogeys()) {
            Vector t = runtimeAccess.bogeyTangents.get(b.id());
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
        final Map<UUID, CarriageDefinition> definitions = new LinkedHashMap<>();
        final Map<UUID, Double> speeds = new HashMap<>();
        final Map<UUID, Double> bogeyDistances = new HashMap<>();
        final Map<UUID, BodyPose> bodyPoses = new HashMap<>();
        final Map<UUID, Vector> bogeyTangents = new HashMap<>();
        final Map<UUID, EndpointPose> endpointPoses = new HashMap<>();
        final Map<UUID, UUID> endpointOwners = new HashMap<>();
        final Map<UUID, CouplingEndpoint> endpoints = new HashMap<>();
        final List<List<UUID>> groups = new ArrayList<>();
        final List<CouplingConnection> connections = new ArrayList<>();

        void clear() {
            definitions.clear();
            speeds.clear();
            bogeyDistances.clear();
            bodyPoses.clear();
            bogeyTangents.clear();
            endpointPoses.clear();
            endpointOwners.clear();
            endpoints.clear();
            groups.clear();
            connections.clear();
        }

        void registerEndpoint(UUID ownerId, CouplingEndpoint ep, BodyPose body) {
            endpoints.put(ep.id(), ep);
            endpointOwners.put(ep.id(), ownerId);
            endpointPoses.put(ep.id(), new EndpointPose(
                    body.transform(ep.localPivot()),
                    body.transform(ep.localStart()),
                    body.transform(ep.localComplete())));
        }

        @Override
        public Set<UUID> carriageIds() {
            return definitions.keySet();
        }

        @Override
        public CarriageDefinition definition(UUID carriageId) {
            return definitions.get(carriageId);
        }

        @Override
        public double speed(UUID carriageId) {
            return speeds.getOrDefault(carriageId, 0.0);
        }

        @Override
        public double motionDistance(UUID bogeyId) {
            return bogeyDistances.getOrDefault(bogeyId, 0.0);
        }

        @Override
        public double wheelPowerMultiplier(UUID carriageId) {
            return 1.0;
        }

        @Override
        public BodyPose bodyPose(UUID carriageId) {
            return bodyPoses.get(carriageId);
        }

        @Override
        public Vector bogeyTangent(UUID bogeyId) {
            return bogeyTangents.get(bogeyId);
        }

        @Override
        public EndpointPose endpointPose(UUID endpointId) {
            return endpointPoses.get(endpointId);
        }

        @Override
        public List<List<UUID>> consistGroups() {
            return groups;
        }

        @Override
        public List<CouplingConnection> connections() {
            return connections;
        }

        @Override
        public UUID endpointOwner(UUID endpointId) {
            return endpointOwners.get(endpointId);
        }

        @Override
        public CouplingEndpoint endpoint(UUID endpointId) {
            return endpoints.get(endpointId);
        }
    }
}
